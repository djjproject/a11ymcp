package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.pm.PackageInfo;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Backup/restore (.zip) and single-item export/share/import (.a11ymcp) helper
 * for standalone automation routines, scheduled tasks, and optional script variables.
 */
public final class AutomationBackupHelper {
    public static final String FORMAT_BUNDLE = "a11ymcp_automation_bundle";
    public static final String FORMAT_ZIP = "a11ymcp_backup_zip";
    public static final int MAX_INPUT_BYTES = 10 * 1024 * 1024; // 10 MB

    private AutomationBackupHelper() {
    }

    public static final class ParsedBundle {
        public boolean isFullZip = false;
        public String exportedAt = "";
        public String appVersion = "";
        public List<AutomationStore.Routine> routines = new ArrayList<>();
        public List<ScheduledTaskStore.Task> scheduledTasks = new ArrayList<>();
        public List<NotificationTriggerStore.Trigger> notificationTriggers = new ArrayList<>();
        public JSONObject scriptVars = null;
    }

    public static final class ImportResult {
        public int routinesAdded = 0;
        public int routinesUpdated = 0;
        public int tasksAdded = 0;
        public int tasksUpdated = 0;
        public int triggersAdded = 0;
        public int triggersUpdated = 0;
        public int varsCount = 0;
    }

    public static String sanitizeFileName(String name, String fallbackId) {
        String s = name == null ? "" : name.trim();
        s = s.replaceAll("\\s+", "_");
        s = s.replaceAll("[\\\\/:*?\"<>|]", "");
        if (s.length() > 32) {
            s = s.substring(0, 32);
        }
        if (s.isEmpty()) {
            s = (fallbackId != null && !fallbackId.trim().isEmpty()) ? fallbackId.trim() : "item";
        }
        return s;
    }

    public static String makeSingleRoutineFileName(AutomationStore.Routine r) {
        String name = r != null ? r.name : "";
        String id = r != null ? r.id : "routine";
        return "routine_" + sanitizeFileName(name, id) + ".a11ymcp";
    }

    public static String makeSingleTaskFileName(ScheduledTaskStore.Task t) {
        String name = t != null ? t.name : "";
        String id = t != null ? t.id : "task";
        return "task_" + sanitizeFileName(name, id) + ".a11ymcp";
    }

    public static String makeSingleTriggerFileName(NotificationTriggerStore.Trigger tr) {
        String name = tr != null ? tr.name : "";
        String id = tr != null ? tr.id : "trigger";
        return "trigger_" + sanitizeFileName(name, id) + ".a11ymcp";
    }

    public static String makeBundleFileName(String prefix, String name, String fallbackId, int extraCount) {
        String base = prefix + "_" + sanitizeFileName(name, fallbackId);
        if (extraCount > 0) {
            base = base + "_plus" + extraCount;
        }
        return base + ".a11ymcp";
    }

    public static List<ScheduledTaskStore.Task> findLinkedTasks(Context ctx, String routineId) {
        List<ScheduledTaskStore.Task> out = new ArrayList<>();
        if (ctx == null || routineId == null || routineId.trim().isEmpty()) return out;
        for (ScheduledTaskStore.Task t : ScheduledTaskStore.list(ctx)) {
            if (t != null && routineId.equals(t.automationId)) {
                out.add(t);
            }
        }
        return out;
    }

    public static List<NotificationTriggerStore.Trigger> findLinkedTriggers(Context ctx, String routineId) {
        List<NotificationTriggerStore.Trigger> out = new ArrayList<>();
        if (ctx == null || routineId == null || routineId.trim().isEmpty()) return out;
        for (NotificationTriggerStore.Trigger tr : NotificationTriggerStore.list(ctx)) {
            if (tr != null && routineId.equals(tr.automationId)) {
                out.add(tr);
            }
        }
        return out;
    }

    public static String exportBundle(
            Context ctx,
            List<AutomationStore.Routine> routines,
            List<ScheduledTaskStore.Task> tasks,
            List<NotificationTriggerStore.Trigger> triggers) throws Exception {
        long now = System.currentTimeMillis();
        int rCnt = routines != null ? routines.size() : 0;
        int tCnt = tasks != null ? tasks.size() : 0;
        int trCnt = triggers != null ? triggers.size() : 0;
        String type = "bundle";
        if (rCnt == 1 && tCnt == 0 && trCnt == 0) type = "routine";
        else if (rCnt == 0 && tCnt == 1 && trCnt == 0) type = "scheduled_task";
        else if (rCnt == 0 && tCnt == 0 && trCnt == 1) type = "notification_trigger";

        JSONObject root = new JSONObject();
        root.put("format", FORMAT_BUNDLE);
        root.put("version", 1);
        root.put("type", type);
        root.put("exported_at", formatExportedAt(now));
        root.put("exported_at_ms", now);
        root.put("app_version", getAppVersionName(ctx));

        JSONArray rArr = new JSONArray();
        if (routines != null) {
            for (AutomationStore.Routine r : routines) {
                if (r != null) rArr.put(cleanRoutineJson(r));
            }
        }
        JSONArray tArr = new JSONArray();
        if (tasks != null) {
            for (ScheduledTaskStore.Task t : tasks) {
                if (t != null) tArr.put(cleanTaskJson(t));
            }
        }
        JSONArray trArr = new JSONArray();
        if (triggers != null) {
            for (NotificationTriggerStore.Trigger tr : triggers) {
                if (tr != null) trArr.put(cleanTriggerJson(tr));
            }
        }
        root.put("routines", rArr);
        root.put("scheduled_tasks", tArr);
        root.put("notification_triggers", trArr);
        return root.toString(2);
    }

    public static String makeBackupZipName() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        return "a11ymcp_backup_" + sdf.format(new Date()) + ".zip";
    }

    private static String getAppVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String formatExportedAt(long nowMs) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(nowMs));
    }

    private static JSONObject cleanRoutineJson(AutomationStore.Routine r) throws Exception {
        JSONObject o = r.toJson(true);
        o.put("last_run_ms", 0L);
        o.put("last_duration_ms", 0L);
        o.put("last_status", "대기 중");
        o.put("last_logs", new JSONArray());
        return o;
    }

    private static JSONObject cleanTaskJson(ScheduledTaskStore.Task t) throws Exception {
        JSONObject o = t.toJson();
        o.put("last_run_ms", 0L);
        o.put("last_status", "대기 중");
        return o;
    }

    private static JSONObject cleanTriggerJson(NotificationTriggerStore.Trigger tr) throws Exception {
        JSONObject o = tr.toJson();
        o.put("last_triggered_ms", 0L);
        o.put("last_triggered_date", "");
        o.put("trigger_count", 0);
        return o;
    }

    public static String exportSingleRoutine(Context ctx, String routineId) throws Exception {
        AutomationStore.Routine r = AutomationStore.getById(ctx, routineId);
        if (r == null) {
            throw new IllegalArgumentException("Routine not found: " + routineId);
        }
        long now = System.currentTimeMillis();
        JSONObject root = new JSONObject();
        root.put("format", FORMAT_BUNDLE);
        root.put("version", 1);
        root.put("type", "routine");
        root.put("exported_at", formatExportedAt(now));
        root.put("exported_at_ms", now);
        root.put("app_version", getAppVersionName(ctx));
        JSONArray routines = new JSONArray();
        routines.put(cleanRoutineJson(r));
        root.put("routines", routines);
        root.put("scheduled_tasks", new JSONArray());
        return root.toString(2);
    }

    public static String exportSingleTask(Context ctx, String taskId) throws Exception {
        ScheduledTaskStore.Task t = ScheduledTaskStore.getById(ctx, taskId);
        if (t == null) {
            throw new IllegalArgumentException("Scheduled task not found: " + taskId);
        }
        long now = System.currentTimeMillis();
        JSONObject root = new JSONObject();
        root.put("format", FORMAT_BUNDLE);
        root.put("version", 1);
        root.put("type", "scheduled_task");
        root.put("exported_at", formatExportedAt(now));
        root.put("exported_at_ms", now);
        root.put("app_version", getAppVersionName(ctx));

        root.put("routines", new JSONArray());
        JSONArray tasks = new JSONArray();
        tasks.put(cleanTaskJson(t));
        root.put("scheduled_tasks", tasks);
        root.put("notification_triggers", new JSONArray());
        return root.toString(2);
    }

    public static String exportSingleTrigger(Context ctx, String triggerId) throws Exception {
        NotificationTriggerStore.Trigger tr = NotificationTriggerStore.getById(ctx, triggerId);
        if (tr == null) {
            throw new IllegalArgumentException("Notification trigger not found: " + triggerId);
        }
        long now = System.currentTimeMillis();
        JSONObject root = new JSONObject();
        root.put("format", FORMAT_BUNDLE);
        root.put("version", 1);
        root.put("type", "notification_trigger");
        root.put("exported_at", formatExportedAt(now));
        root.put("exported_at_ms", now);
        root.put("app_version", getAppVersionName(ctx));
        root.put("routines", new JSONArray());
        root.put("scheduled_tasks", new JSONArray());
        JSONArray triggers = new JSONArray();
        triggers.put(cleanTriggerJson(tr));
        root.put("notification_triggers", triggers);
        return root.toString(2);
    }

    public static void writeFullBackupZip(Context ctx, OutputStream out, boolean includeScriptVars) throws Exception {
        List<AutomationStore.Routine> routines = AutomationStore.list(ctx);
        List<ScheduledTaskStore.Task> tasks = ScheduledTaskStore.list(ctx);
        List<NotificationTriggerStore.Trigger> triggers = NotificationTriggerStore.list(ctx);
        JSONObject vars = includeScriptVars ? ScriptVarStore.loadAll(ctx) : null;
        long now = System.currentTimeMillis();
        String exportedAt = formatExportedAt(now);
        String appVer = getAppVersionName(ctx);

        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            JSONObject manifest = new JSONObject();
            manifest.put("format", FORMAT_ZIP);
            manifest.put("version", 1);
            manifest.put("exported_at", exportedAt);
            manifest.put("exported_at_ms", now);
            manifest.put("app_version", appVer);
            manifest.put("routine_count", routines.size());
            manifest.put("task_count", tasks.size());
            manifest.put("trigger_count", triggers.size());
            manifest.put("has_script_vars", vars != null && vars.length() > 0);
            writeZipEntry(zos, "manifest.json", manifest.toString(2).getBytes(StandardCharsets.UTF_8));

            for (AutomationStore.Routine r : routines) {
                JSONObject bundle = new JSONObject();
                bundle.put("format", FORMAT_BUNDLE);
                bundle.put("version", 1);
                bundle.put("type", "routine");
                bundle.put("exported_at", exportedAt);
                bundle.put("exported_at_ms", now);
                bundle.put("app_version", appVer);
                JSONArray rArr = new JSONArray();
                rArr.put(cleanRoutineJson(r));
                bundle.put("routines", rArr);
                bundle.put("scheduled_tasks", new JSONArray());
                String entryName = "routines/" + r.id + "_" + sanitizeFileName(r.name, r.id) + ".a11ymcp";
                writeZipEntry(zos, entryName, bundle.toString(2).getBytes(StandardCharsets.UTF_8));
            }

            for (ScheduledTaskStore.Task t : tasks) {
                JSONObject bundle = new JSONObject();
                bundle.put("format", FORMAT_BUNDLE);
                bundle.put("version", 1);
                bundle.put("type", "scheduled_task");
                bundle.put("exported_at", exportedAt);
                bundle.put("exported_at_ms", now);
                bundle.put("app_version", appVer);
                bundle.put("routines", new JSONArray());
                JSONArray tArr = new JSONArray();
                tArr.put(cleanTaskJson(t));
                bundle.put("scheduled_tasks", tArr);
                String entryName = "scheduled_tasks/" + t.id + "_" + sanitizeFileName(t.name, t.id) + ".a11ymcp";
                writeZipEntry(zos, entryName, bundle.toString(2).getBytes(StandardCharsets.UTF_8));
            }

            if (includeScriptVars && vars != null) {
                writeZipEntry(zos, "script_vars.json", vars.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            for (NotificationTriggerStore.Trigger tr : triggers) {
                JSONObject bundle = new JSONObject();
                bundle.put("format", FORMAT_BUNDLE);
                bundle.put("version", 1);
                bundle.put("type", "notification_trigger");
                bundle.put("exported_at", exportedAt);
                bundle.put("exported_at_ms", now);
                bundle.put("app_version", appVer);
                bundle.put("routines", new JSONArray());
                bundle.put("scheduled_tasks", new JSONArray());
                JSONArray trigArr = new JSONArray();
                trigArr.put(cleanTriggerJson(tr));
                bundle.put("notification_triggers", trigArr);
                String entryName = "triggers/" + tr.id + "_" + sanitizeFileName(tr.name, tr.id) + ".a11ymcp";
                writeZipEntry(zos, entryName, bundle.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            zos.finish();
        }
    }

    private static void writeZipEntry(ZipOutputStream zos, String name, byte[] data) throws Exception {
        ZipEntry entry = new ZipEntry(name);
        zos.putNextEntry(entry);
        zos.write(data);
        zos.closeEntry();
    }

    public static ParsedBundle parseBytes(byte[] raw) throws Exception {
        if (raw == null || raw.length == 0) {
            throw new IllegalArgumentException("Empty input");
        }
        if (raw.length > MAX_INPUT_BYTES) {
            throw new IllegalArgumentException("File exceeds 10MB limit");
        }
        if (raw.length >= 2 && raw[0] == 0x50 && raw[1] == 0x4B) {
            return parseZipBytes(raw);
        }
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        JSONObject obj = new JSONObject(text);
        if (!FORMAT_BUNDLE.equals(obj.optString("format", ""))) {
            throw new IllegalArgumentException("Invalid .a11ymcp format");
        }
        ParsedBundle bundle = new ParsedBundle();
        bundle.isFullZip = false;
        bundle.exportedAt = obj.optString("exported_at", "");
        bundle.appVersion = obj.optString("app_version", "");
        collectFromBundleJson(obj, bundle, new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>());
        if (obj.has("script_vars") && obj.optJSONObject("script_vars") != null) {
            bundle.scriptVars = obj.optJSONObject("script_vars");
        }
        return bundle;
    }

    private static ParsedBundle parseZipBytes(byte[] raw) throws Exception {
        ParsedBundle bundle = new ParsedBundle();
        bundle.isFullZip = true;
        Map<String, AutomationStore.Routine> routineMap = new LinkedHashMap<>();
        Map<String, ScheduledTaskStore.Task> taskMap = new LinkedHashMap<>();
        Map<String, NotificationTriggerStore.Trigger> triggerMap = new LinkedHashMap<>();
        long totalRead = 0L;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(raw))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null || name.startsWith("/") || name.contains("..")) {
                    throw new SecurityException("Blocked unsafe ZIP entry: " + name);
                }
                if (entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                int n;
                while ((n = zis.read(buf)) > 0) {
                    totalRead += n;
                    if (totalRead > MAX_INPUT_BYTES) {
                        throw new IllegalArgumentException("ZIP uncompressed size exceeds 10MB limit");
                    }
                    baos.write(buf, 0, n);
                }
                zis.closeEntry();
                String content = new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
                if ("manifest.json".equals(name)) {
                    JSONObject m = new JSONObject(content);
                    bundle.exportedAt = m.optString("exported_at", "");
                    bundle.appVersion = m.optString("app_version", "");
                } else if ("script_vars.json".equals(name)) {
                    if (!content.isEmpty()) {
                        bundle.scriptVars = new JSONObject(content);
                    }
                } else if ("notification_triggers.json".equals(name)) {
                    if (!content.isEmpty()) {
                        JSONArray tArr = new JSONArray(content);
                        for (int i = 0; i < tArr.length(); i++) {
                            NotificationTriggerStore.Trigger tr = NotificationTriggerStore.Trigger.fromJson(tArr.optJSONObject(i));
                            if (tr != null && !tr.id.isEmpty()) {
                                triggerMap.put(tr.id, tr);
                            }
                        }
                    }
                } else if ((name.startsWith("routines/") || name.startsWith("scheduled_tasks/") || name.startsWith("triggers/"))
                        && name.endsWith(".a11ymcp")) {
                    JSONObject obj = new JSONObject(content);
                    collectFromBundleJson(obj, bundle, routineMap, taskMap, triggerMap);
                }
            }
        }
        bundle.routines.addAll(routineMap.values());
        bundle.scheduledTasks.addAll(taskMap.values());
        bundle.notificationTriggers.addAll(triggerMap.values());
        return bundle;
    }

    private static void collectFromBundleJson(
            JSONObject obj,
            ParsedBundle bundle,
            Map<String, AutomationStore.Routine> routineMap,
            Map<String, ScheduledTaskStore.Task> taskMap,
            Map<String, NotificationTriggerStore.Trigger> triggerMap) {
        JSONArray rArr = obj.optJSONArray("routines");
        if (rArr != null) {
            for (int i = 0; i < rArr.length(); i++) {
                AutomationStore.Routine r = AutomationStore.Routine.fromJson(rArr.optJSONObject(i));
                if (r != null && !r.id.isEmpty()) {
                    if (bundle.isFullZip) {
                        routineMap.put(r.id, r);
                    } else {
                        bundle.routines.add(r);
                    }
                }
            }
        }
        JSONArray tArr = obj.optJSONArray("scheduled_tasks");
        if (tArr != null) {
            for (int i = 0; i < tArr.length(); i++) {
                ScheduledTaskStore.Task t = ScheduledTaskStore.Task.fromJson(tArr.optJSONObject(i));
                if (t != null && !t.id.isEmpty()) {
                    if (bundle.isFullZip) {
                        taskMap.put(t.id, t);
                    } else {
                        bundle.scheduledTasks.add(t);
                    }
                }
            }
        }
        JSONArray trArr = obj.optJSONArray("notification_triggers");
        if (trArr != null) {
            for (int i = 0; i < trArr.length(); i++) {
                NotificationTriggerStore.Trigger tr = NotificationTriggerStore.Trigger.fromJson(trArr.optJSONObject(i));
                if (tr != null && !tr.id.isEmpty()) {
                    if (bundle.isFullZip) {
                        triggerMap.put(tr.id, tr);
                    } else {
                        bundle.notificationTriggers.add(tr);
                    }
                }
            }
        }
    }

    public static ImportResult importBundle(Context ctx, ParsedBundle bundle, boolean replaceAll) {
        return importBundle(ctx, bundle, replaceAll, false);
    }

    public static ImportResult importBundle(
            Context ctx, ParsedBundle bundle, boolean replaceAll, boolean duplicateOnConflict) {
        ImportResult res = new ImportResult();
        if (ctx == null || bundle == null) return res;

        boolean doReplace = replaceAll && bundle.isFullZip;
        if (doReplace) {
            for (ScheduledTaskStore.Task oldTask : ScheduledTaskStore.list(ctx)) {
                ScheduledTaskScheduler.cancel(ctx, oldTask.id);
            }
            AutomationStore.replaceAll(ctx, bundle.routines);
            res.routinesAdded = bundle.routines.size();

            ScheduledTaskStore.replaceAll(ctx, bundle.scheduledTasks);
            res.tasksAdded = bundle.scheduledTasks.size();

            NotificationTriggerStore.replaceAll(ctx, bundle.notificationTriggers);
            res.triggersAdded = bundle.notificationTriggers.size();

            if (bundle.scriptVars != null) {
                ScriptVarStore.clearAll(ctx);
                ScriptVarStore.applyPatch(ctx, bundle.scriptVars);
                res.varsCount = bundle.scriptVars.length();
            }
        } else {
            Map<String, String> remappedRoutineIds = new LinkedHashMap<>();
            for (AutomationStore.Routine r : bundle.routines) {
                AutomationStore.Routine copy = AutomationStore.Routine.fromJson(r.toJson(true));
                if (copy == null) continue;
                if (duplicateOnConflict && AutomationStore.getById(ctx, copy.id) != null) {
                    String oldId = copy.id;
                    copy.id = AutomationStore.newRoutineId();
                    remappedRoutineIds.put(oldId, copy.id);
                }
                if (AutomationStore.upsertImported(ctx, copy)) {
                    res.routinesUpdated++;
                } else {
                    res.routinesAdded++;
                }
            }
            for (ScheduledTaskStore.Task t : bundle.scheduledTasks) {
                ScheduledTaskStore.Task copy = ScheduledTaskStore.Task.fromJson(t.toJson());
                if (copy == null) continue;
                if (remappedRoutineIds.containsKey(copy.automationId)) {
                    copy.automationId = remappedRoutineIds.get(copy.automationId);
                }
                if (duplicateOnConflict && ScheduledTaskStore.getById(ctx, copy.id) != null) {
                    copy.id = ScheduledTaskStore.newTaskId();
                }
                if (ScheduledTaskStore.upsertImported(ctx, copy)) {
                    res.tasksUpdated++;
                } else {
                    res.tasksAdded++;
                }
            }
            for (NotificationTriggerStore.Trigger tr : bundle.notificationTriggers) {
                NotificationTriggerStore.Trigger copy = NotificationTriggerStore.Trigger.fromJson(tr.toJson());
                if (copy == null) continue;
                if (remappedRoutineIds.containsKey(copy.automationId)) {
                    copy.automationId = remappedRoutineIds.get(copy.automationId);
                }
                if (duplicateOnConflict) {
                    for (NotificationTriggerStore.Trigger existing : NotificationTriggerStore.list(ctx)) {
                        if (copy.id.equals(existing.id)) {
                            copy.id = "ntrig_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
                            break;
                        }
                    }
                }
                if (NotificationTriggerStore.upsertImported(ctx, copy)) {
                    res.triggersUpdated++;
                } else {
                    res.triggersAdded++;
                }
            }
            if (bundle.scriptVars != null) {
                ScriptVarStore.applyPatch(ctx, bundle.scriptVars);
                res.varsCount = bundle.scriptVars.length();
            }
        }

        ScheduledTaskScheduler.syncAll(ctx);
        return res;
    }
}
