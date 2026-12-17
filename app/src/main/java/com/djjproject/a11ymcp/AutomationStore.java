package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persistent store (SharedPreferences, max 50 routines) and runner for standalone
 * goja JavaScript automation routines.
 */
public final class AutomationStore {
    private static final String PREFS = "a11ymcp_automations";
    private static final String KEY_ROUTINES = "routines_json";
    public static final int MAX_ROUTINES = 500;
    private static final int MAX_LOG_LINES = 50;
    private static final SecureRandom RNG = new SecureRandom();

    public static final class Routine {
        public String id = "";
        public String name = "";
        public String description = "";
        public String code = "";
        public int timeoutSec = 0;
        public String displayMode = "default"; // default | virtual | desktop | main
        public List<String> tags = new ArrayList<>();
        public long createdMs = 0L;
        public long updatedMs = 0L;
        public long lastRunMs = 0L;
        public String lastStatus = "대기 중";
        public long lastDurationMs = 0L;
        public List<String> lastLogs = new ArrayList<>();

        public JSONObject toJson(boolean includeCode) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("description", description != null ? description : "");
                if (includeCode) {
                    o.put("code", code != null ? code : "");
                }
                o.put("timeout_sec", timeoutSec);
                o.put("display_mode", normalizeDisplayMode(displayMode));
                JSONArray tArr = new JSONArray();
                for (String t : tags) tArr.put(t);
                o.put("tags", tArr);
                o.put("created_ms", createdMs);
                o.put("updated_ms", updatedMs);
                o.put("last_run_ms", lastRunMs);
                o.put("last_status", lastStatus != null ? lastStatus : "대기 중");
                o.put("last_duration_ms", lastDurationMs);
                if (includeCode) {
                    JSONArray lArr = new JSONArray();
                    for (String l : lastLogs) lArr.put(l);
                    o.put("last_logs", lArr);
                }
            } catch (Exception ignored) {
            }
            return o;
        }

        public static Routine fromJson(JSONObject o) {
            if (o == null) return null;
            Routine r = new Routine();
            r.id = o.optString("id", "");
            r.name = o.optString("name", "");
            r.description = o.optString("description", "");
            r.code = o.optString("code", "");
            int rawTimeout = o.optInt("timeout_sec", 0);
            r.timeoutSec = rawTimeout <= 0 ? 0 : Math.max(5, rawTimeout);
            r.displayMode = normalizeDisplayMode(o.optString("display_mode", "default"));
            JSONArray tArr = o.optJSONArray("tags");
            if (tArr != null) {
                for (int i = 0; i < tArr.length(); i++) {
                    String s = tArr.optString(i, "").trim();
                    if (!s.isEmpty()) r.tags.add(s);
                }
            }
            r.createdMs = o.optLong("created_ms", 0L);
            r.updatedMs = o.optLong("updated_ms", 0L);
            r.lastRunMs = o.optLong("last_run_ms", 0L);
            r.lastStatus = o.optString("last_status", "대기 중");
            r.lastDurationMs = o.optLong("last_duration_ms", 0L);
            JSONArray lArr = o.optJSONArray("last_logs");
            if (lArr != null) {
                for (int i = 0; i < lArr.length() && i < MAX_LOG_LINES; i++) {
                    r.lastLogs.add(lArr.optString(i, ""));
                }
            }
            return r;
        }
    }

    private AutomationStore() {
    }

    public static String newRoutineId() {
        byte[] b = new byte[4];
        RNG.nextBytes(b);
        return String.format(Locale.US, "auto_%02x%02x%02x%02x",
                b[0] & 0xff, b[1] & 0xff, b[2] & 0xff, b[3] & 0xff);
    }

    public static synchronized List<Routine> list(Context ctx) {
        List<Routine> out = new ArrayList<>();
        if (ctx == null) return out;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_ROUTINES, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                Routine r = Routine.fromJson(arr.optJSONObject(i));
                if (r != null && !r.id.isEmpty()) {
                    out.add(r);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static synchronized void saveAll(Context ctx, List<Routine> items) {
        if (ctx == null) return;
        JSONArray arr = new JSONArray();
        for (Routine r : items) {
            arr.put(r.toJson(true));
        }
        ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ROUTINES, arr.toString())
                .apply();
    }

    public static synchronized Routine getById(Context ctx, String id) {
        if (id == null || id.isEmpty()) return null;
        for (Routine r : list(ctx)) {
            if (id.equals(r.id)) return r;
        }
        return null;
    }

    public static String normalizeDisplayMode(String mode) {
        if (mode == null) return "default";
        String m = mode.trim().toLowerCase(Locale.US);
        if ("virtual".equals(m) || "desktop".equals(m) || "main".equals(m)) {
            return m;
        }
        return "default";
    }

    public static synchronized JSONObject saveRoutine(
            Context ctx, String id, String name, String description,
            String code, int timeoutSec, JSONArray tagsArr, String displayMode) throws Exception {
        JSONObject res = new JSONObject();
        if (name == null || name.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "name is required");
            return res;
        }
        if (code == null || code.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "code is required");
            return res;
        }
        if (code.getBytes(StandardCharsets.UTF_8).length > 64 * 1024) {
            res.put("ok", false);
            res.put("error", "code exceeds 64KB limit");
            return res;
        }

        List<Routine> all = list(ctx);
        long now = System.currentTimeMillis();
        Routine target = null;
        if (id != null && !id.trim().isEmpty()) {
            for (Routine r : all) {
                if (id.trim().equals(r.id)) {
                    target = r;
                    break;
                }
            }
        }
        boolean created = false;
        if (target == null) {
            if (all.size() >= MAX_ROUTINES) {
                res.put("ok", false);
                res.put("error", "Max routines limit reached (" + MAX_ROUTINES + ")");
                return res;
            }
            target = new Routine();
            target.id = (id != null && !id.trim().isEmpty()) ? id.trim() : newRoutineId();
            target.createdMs = now;
            all.add(0, target);
            created = true;
        }
        target.name = name.trim();
        target.description = description != null ? description.trim() : "";
        target.code = code;
        target.timeoutSec = timeoutSec <= 0 ? 0 : Math.max(5, timeoutSec);
        if (displayMode != null) {
            target.displayMode = normalizeDisplayMode(displayMode);
        }
        target.tags.clear();
        if (tagsArr != null) {
            for (int i = 0; i < tagsArr.length(); i++) {
                String tag = tagsArr.optString(i, "").trim();
                if (!tag.isEmpty()) target.tags.add(tag);
            }
        }
        target.updatedMs = now;
        saveAll(ctx, all);

        res.put("ok", true);
        res.put("created", created);
        res.put("routine", target.toJson(false));
        return res;
    }

    public static synchronized boolean updateMeta(Context ctx, String id, String name, String description) {
        if (ctx == null || id == null || id.isEmpty()) return false;
        String cleanName = name != null ? name.trim() : "";
        if (cleanName.isEmpty()) return false;
        String cleanDesc = description != null ? description.trim() : "";
        List<Routine> all = list(ctx);
        for (Routine r : all) {
            if (id.equals(r.id)) {
                r.name = cleanName;
                r.description = cleanDesc;
                r.updatedMs = System.currentTimeMillis();
                saveAll(ctx, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized boolean setDisplayMode(Context ctx, String id, String displayMode) {
        if (ctx == null || id == null || id.isEmpty()) return false;
        String norm = normalizeDisplayMode(displayMode);
        List<Routine> all = list(ctx);
        for (Routine r : all) {
            if (id.equals(r.id)) {
                r.displayMode = norm;
                r.updatedMs = System.currentTimeMillis();
                saveAll(ctx, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized void replaceAll(Context ctx, List<Routine> items) {
        if (ctx == null) return;
        List<Routine> capped = new ArrayList<>();
        if (items != null) {
            for (Routine r : items) {
                if (r != null && !r.id.isEmpty()) {
                    capped.add(r);
                    if (capped.size() >= MAX_ROUTINES) break;
                }
            }
        }
        saveAll(ctx, capped);
    }

    /** Returns true if updated an existing routine by ID, false if inserted new. */
    public static synchronized boolean upsertImported(Context ctx, Routine incoming) {
        if (ctx == null || incoming == null || incoming.id.isEmpty()) return false;
        List<Routine> all = list(ctx);
        for (int i = 0; i < all.size(); i++) {
            if (incoming.id.equals(all.get(i).id)) {
                all.set(i, incoming);
                saveAll(ctx, all);
                return true;
            }
        }
        if (all.size() < MAX_ROUTINES) {
            all.add(0, incoming);
            saveAll(ctx, all);
        }
        return false;
    }

    public static synchronized boolean delete(Context ctx, String id) {
        if (id == null || id.isEmpty()) return false;
        List<Routine> all = list(ctx);
        boolean removed = false;
        for (int i = all.size() - 1; i >= 0; i--) {
            if (id.equals(all.get(i).id)) {
                all.remove(i);
                removed = true;
            }
        }
        if (removed) {
            saveAll(ctx, all);
        }
        return removed;
    }

    public static synchronized void recordRun(
            Context ctx, String id, boolean ok, long durationMs, String err, JSONArray logsArr) {
        List<Routine> all = list(ctx);
        for (Routine r : all) {
            if (id.equals(r.id)) {
                r.lastRunMs = System.currentTimeMillis();
                r.lastDurationMs = durationMs;
                r.lastStatus = ok ? "성공" : ("오류: " + (err != null && !err.isEmpty() ? err : "실패"));
                r.lastLogs.clear();
                if (logsArr != null) {
                    int start = Math.max(0, logsArr.length() - MAX_LOG_LINES);
                    for (int i = start; i < logsArr.length(); i++) {
                        r.lastLogs.add(logsArr.optString(i, ""));
                    }
                }
                saveAll(ctx, all);
                break;
            }
        }
    }

    public static JSONObject runById(Context ctx, String id, JSONObject args, String source) throws Exception {
        JSONObject out = new JSONObject();
        Routine r = getById(ctx, id);
        if (r == null) {
            out.put("ok", false);
            out.put("error", "Automation routine not found: " + id);
            return out;
        }
        String mode = normalizeDisplayMode(r.displayMode);
        String prevMode = null;
        boolean switched = false;
        if (!McpToolConfig.isLiteFlavor(ctx) && !"default".equals(mode)) {
            prevMode = ShizukuBridge.getLaunchMode(ctx);
            if (!mode.equals(prevMode)) {
                ShizukuBridge.setLaunchMode(ctx, mode);
                if (ShizukuBridge.MODE_MAIN.equals(mode) && VirtualDisplayOverlay.isOpen()) {
                    VirtualDisplayOverlay.close(ctx);
                }
                switched = true;
            }
        }
        JSONObject res;
        try {
            res = ScriptRunner.run(
                    ctx, McpBridgeService.getServerPort(ctx), r.code, r.timeoutSec, args, source, r.id);
        } finally {
            if (switched && prevMode != null) {
                ShizukuBridge.setLaunchMode(ctx, prevMode);
                if (ShizukuBridge.MODE_MAIN.equals(prevMode) && VirtualDisplayOverlay.isOpen()) {
                    VirtualDisplayOverlay.close(ctx);
                }
            }
        }
        boolean ok = res.optBoolean("ok", false);
        long dur = res.optLong("duration_ms", 0L);
        String err = res.optString("error", "");
        recordRun(ctx, r.id, ok, dur, err, res.optJSONArray("logs"));
        res.put("automation_id", r.id);
        res.put("automation_name", r.name);
        res.put("display_mode", mode);
        return res;
    }
}
