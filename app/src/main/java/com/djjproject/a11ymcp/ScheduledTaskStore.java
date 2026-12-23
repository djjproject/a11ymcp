package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persistent store (SharedPreferences, max 30 tasks) and schedule calculator for
 * automated local batch and webhook-triggered tasks.
 */
public final class ScheduledTaskStore {
    private static final String PREFS = "a11ymcp_scheduled_tasks";
    private static final String KEY_TASKS = "tasks_json";
    public static final int MAX_TASKS = 30;
    private static final SecureRandom RNG = new SecureRandom();

    public static final class Task {
        public String id = "";
        public String name = "";
        public boolean enabled = true;
        public String mode = "batch"; // batch | webhook | automation | script
        public String automationId = "";
        public String scriptCode = "";
        public String scheduleType = "daily"; // once | daily | weekly | interval_min
        public int hour = 9;
        public int minute = 0;
        public List<Integer> daysOfWeek = new ArrayList<>(); // 1=Mon .. 7=Sun
        public int intervalMinutes = 60;
        public long runAtMs = 0L;
        public JSONArray batchSteps = new JSONArray();
        public boolean stopOnError = true;
        public String webhookUrl = "";
        public String webhookPrompt = "";
        public JSONObject webhookPayload = new JSONObject();
        public long nextRunMs = 0L;
        public long lastRunMs = 0L;
        public String lastStatus = "대기 중";

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("enabled", enabled);
                o.put("mode", mode);
                o.put("automation_id", automationId != null ? automationId : "");
                o.put("script_code", scriptCode != null ? scriptCode : "");
                o.put("schedule_type", scheduleType);
                o.put("hour", hour);
                o.put("minute", minute);
                JSONArray dArr = new JSONArray();
                for (int d : daysOfWeek) dArr.put(d);
                o.put("days_of_week", dArr);
                o.put("interval_minutes", intervalMinutes);
                o.put("run_at_ms", runAtMs);
                o.put("batch_steps", batchSteps != null ? batchSteps : new JSONArray());
                o.put("stop_on_error", stopOnError);
                o.put("webhook_url", webhookUrl != null ? webhookUrl : "");
                o.put("webhook_prompt", webhookPrompt != null ? webhookPrompt : "");
                o.put("webhook_payload", webhookPayload != null ? webhookPayload : new JSONObject());
                o.put("next_run_ms", nextRunMs);
                o.put("last_run_ms", lastRunMs);
                o.put("last_status", lastStatus != null ? lastStatus : "대기 중");
            } catch (Exception ignored) {
            }
            return o;
        }

        public static Task fromJson(JSONObject o) {
            if (o == null) return null;
            Task t = new Task();
            t.id = o.optString("id", "");
            t.name = o.optString("name", "");
            t.enabled = o.optBoolean("enabled", true);
            String m = o.optString("mode", "batch");
            t.mode = ("webhook".equals(m) || "automation".equals(m) || "script".equals(m)) ? m : "batch";
            t.automationId = o.optString("automation_id", "");
            t.scriptCode = o.optString("script_code", "");
            String st = o.optString("schedule_type", "daily");
            t.scheduleType = ("once".equals(st) || "weekly".equals(st) || "interval_min".equals(st)) ? st : "daily";
            t.hour = Math.max(0, Math.min(23, o.optInt("hour", 9)));
            t.minute = Math.max(0, Math.min(59, o.optInt("minute", 0)));
            JSONArray dArr = o.optJSONArray("days_of_week");
            if (dArr != null) {
                for (int i = 0; i < dArr.length(); i++) {
                    int d = dArr.optInt(i, 0);
                    if (d >= 1 && d <= 7 && !t.daysOfWeek.contains(d)) {
                        t.daysOfWeek.add(d);
                    }
                }
            }
            t.intervalMinutes = Math.max(0, o.optInt("interval_minutes", 0));
            t.runAtMs = Math.max(0L, o.optLong("run_at_ms", 0L));
            JSONArray steps = o.optJSONArray("batch_steps");
            t.batchSteps = steps != null ? steps : new JSONArray();
            t.stopOnError = o.optBoolean("stop_on_error", true);
            t.webhookUrl = o.optString("webhook_url", "");
            t.webhookPrompt = o.optString("webhook_prompt", "");
            JSONObject wp = o.optJSONObject("webhook_payload");
            t.webhookPayload = wp != null ? wp : new JSONObject();
            t.nextRunMs = Math.max(0L, o.optLong("next_run_ms", 0L));
            t.lastRunMs = Math.max(0L, o.optLong("last_run_ms", 0L));
            t.lastStatus = o.optString("last_status", "대기 중");
            return t;
        }
    }

    private ScheduledTaskStore() {
    }

    public static String newTaskId() {
        byte[] b = new byte[4];
        RNG.nextBytes(b);
        return String.format(Locale.US, "sched_%02x%02x%02x%02x",
                b[0] & 0xff, b[1] & 0xff, b[2] & 0xff, b[3] & 0xff);
    }

    public static synchronized List<Task> list(Context ctx) {
        List<Task> out = new ArrayList<>();
        if (ctx == null) return out;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_TASKS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                Task t = Task.fromJson(arr.optJSONObject(i));
                if (t != null && !t.id.isEmpty()) {
                    out.add(t);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static synchronized void saveAll(Context ctx, List<Task> tasks) {
        if (ctx == null) return;
        JSONArray arr = new JSONArray();
        for (Task t : tasks) {
            arr.put(t.toJson());
        }
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TASKS, arr.toString())
                .commit();
    }

    public static synchronized void reorder(Context ctx, List<String> orderedIds) {
        if (ctx == null || orderedIds == null || orderedIds.isEmpty()) return;
        List<Task> all = list(ctx);
        if (all.size() <= 1) return;
        java.util.LinkedHashMap<String, Task> map = new java.util.LinkedHashMap<>();
        for (Task t : all) {
            if (t != null && t.id != null) map.put(t.id, t);
        }
        List<Task> reordered = new ArrayList<>(all.size());
        for (String id : orderedIds) {
            Task t = map.remove(id);
            if (t != null) reordered.add(t);
        }
        reordered.addAll(map.values());
        saveAll(ctx, reordered);
    }

    public static synchronized Task getById(Context ctx, String id) {
        if (id == null || id.isEmpty()) return null;
        for (Task t : list(ctx)) {
            if (id.equals(t.id)) return t;
        }
        return null;
    }

    public static synchronized boolean add(Context ctx, Task task) {
        List<Task> all = list(ctx);
        all.add(task);
        saveAll(ctx, all);
        return true;
    }

    public static synchronized boolean rename(Context ctx, String id, String name) {
        if (ctx == null || id == null || id.isEmpty()) return false;
        String cleanName = name != null ? name.trim() : "";
        if (cleanName.isEmpty()) return false;
        List<Task> all = list(ctx);
        for (Task t : all) {
            if (id.equals(t.id)) {
                t.name = cleanName;
                saveAll(ctx, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized boolean update(Context ctx, Task updated) {
        if (updated == null || updated.id.isEmpty()) return false;
        List<Task> all = list(ctx);
        for (int i = 0; i < all.size(); i++) {
            if (updated.id.equals(all.get(i).id)) {
                all.set(i, updated);
                saveAll(ctx, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized void replaceAll(Context ctx, List<Task> items) {
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        List<Task> next = new ArrayList<>();
        if (items != null) {
            for (Task t : items) {
                if (t != null && !t.id.isEmpty()) {
                    t.nextRunMs = computeNextRunMs(t, now);
                    next.add(t);
                }
            }
        }
        saveAll(ctx, next);
    }

    /** Returns true if updated an existing task by ID, false if inserted new. */
    public static synchronized boolean upsertImported(Context ctx, Task incoming) {
        if (ctx == null || incoming == null || incoming.id.isEmpty()) return false;
        incoming.nextRunMs = computeNextRunMs(incoming, System.currentTimeMillis());
        List<Task> all = list(ctx);
        for (int i = 0; i < all.size(); i++) {
            if (incoming.id.equals(all.get(i).id)) {
                all.set(i, incoming);
                saveAll(ctx, all);
                return true;
            }
        }
        all.add(incoming);
        saveAll(ctx, all);
        return false;
    }

    public static synchronized boolean delete(Context ctx, String id) {
        if (id == null || id.isEmpty()) return false;
        List<Task> all = list(ctx);
        boolean removed = false;
        for (int i = all.size() - 1; i >= 0; i--) {
            if (id.equals(all.get(i).id)) {
                all.remove(i);
                removed = true;
            }
        }
        if (removed) saveAll(ctx, all);
        return removed;
    }

    /**
     * Re-arms a completed/past {@code once} task for its next upcoming occurrence
     * of the same clock time (today if still ahead, otherwise tomorrow).
     */
    public static long rearmOnceRunAtMs(Task t, long nowMs) {
        if (t == null) return 0L;
        int targetHour = t.hour;
        int targetMinute = t.minute;
        if (t.runAtMs > 0L) {
            Calendar prev = Calendar.getInstance();
            prev.setTimeInMillis(t.runAtMs);
            targetHour = prev.get(Calendar.HOUR_OF_DAY);
            targetMinute = prev.get(Calendar.MINUTE);
            t.hour = targetHour;
            t.minute = targetMinute;
        }
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.set(Calendar.HOUR_OF_DAY, targetHour);
        cal.set(Calendar.MINUTE, targetMinute);
        if (cal.getTimeInMillis() <= nowMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        t.runAtMs = cal.getTimeInMillis();
        return t.runAtMs;
    }

    public static long computeNextRunMs(Task t, long nowMs) {
        if (t == null || !t.enabled) return 0L;
        if ("once".equals(t.scheduleType)) {
            return t.runAtMs > nowMs ? t.runAtMs : 0L;
        }
        if ("interval_min".equals(t.scheduleType)) {
            int mins = Math.max(1, t.intervalMinutes);
            return nowMs + mins * 60_000L;
        }
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.set(Calendar.HOUR_OF_DAY, t.hour);
        cal.set(Calendar.MINUTE, t.minute);

        if ("daily".equals(t.scheduleType)) {
            if (cal.getTimeInMillis() <= nowMs) {
                cal.add(Calendar.DAY_OF_YEAR, 1);
            }
            return cal.getTimeInMillis();
        }

        // weekly: 1=Mon..7=Sun
        if (t.daysOfWeek.isEmpty()) {
            if (cal.getTimeInMillis() <= nowMs) {
                cal.add(Calendar.DAY_OF_YEAR, 1);
            }
            return cal.getTimeInMillis();
        }
        for (int offset = 0; offset <= 7; offset++) {
            Calendar cand = (Calendar) cal.clone();
            cand.add(Calendar.DAY_OF_YEAR, offset);
            if (cand.getTimeInMillis() <= nowMs) continue;
            int calDow = cand.get(Calendar.DAY_OF_WEEK);
            int isoDow = (calDow == Calendar.SUNDAY) ? 7 : (calDow - 1);
            if (t.daysOfWeek.contains(isoDow)) {
                return cand.getTimeInMillis();
            }
        }
        return 0L;
    }
}
