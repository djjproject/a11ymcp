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
    private static final String KEY_FAVORITE_ORDER = "favorite_order_json";
    public static final int MAX_ROUTINES = 500;
    private static final int MAX_LOG_LINES = 50;
    private static final int MAX_RUN_HISTORY = 10;

    public static final class RunRecord {
        public long runMs = 0L;
        public long durationMs = 0L;
        public String status = "";
        public List<String> logs = new ArrayList<>();

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("run_ms", runMs);
                o.put("duration_ms", durationMs);
                o.put("status", status != null ? status : "");
                JSONArray lArr = new JSONArray();
                for (String l : logs) lArr.put(l);
                o.put("logs", lArr);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static RunRecord fromJson(JSONObject o) {
            if (o == null) return null;
            RunRecord rec = new RunRecord();
            rec.runMs = o.optLong("run_ms", 0L);
            rec.durationMs = o.optLong("duration_ms", 0L);
            rec.status = o.optString("status", "");
            JSONArray lArr = o.optJSONArray("logs");
            if (lArr != null) {
                for (int i = 0; i < lArr.length() && i < MAX_LOG_LINES; i++) {
                    rec.logs.add(lArr.optString(i, ""));
                }
            }
            return rec;
        }
    }
    private static final SecureRandom RNG = new SecureRandom();

    public static final class Routine {
        public String id = "";
        public String name = "";
        public String description = "";
        public String code = "";
        public int timeoutSec = 0;
        public String displayMode = "default"; // default | virtual | desktop | main | headless | headless_desktop
        public boolean favorite = false;
        public List<String> tags = new ArrayList<>();
        public String storeId = "";
        public int storeVersion = 0;
        public String forkedFrom = "";
        public String forkedFromAuthor = "";
        public long createdMs = 0L;
        public long updatedMs = 0L;
        public long lastRunMs = 0L;
        public String lastStatus = "대기 중";
        public long lastDurationMs = 0L;
        public List<String> lastLogs = new ArrayList<>();
        public List<RunRecord> runHistory = new ArrayList<>();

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
                o.put("favorite", favorite);
                JSONArray tArr = new JSONArray();
                for (String t : tags) tArr.put(t);
                o.put("tags", tArr);
                if (storeId != null && !storeId.isEmpty()) {
                    o.put("store_id", storeId);
                    o.put("store_version", storeVersion);
                }
                if (forkedFrom != null && !forkedFrom.isEmpty()) {
                    o.put("forked_from", forkedFrom);
                }
                if (forkedFromAuthor != null && !forkedFromAuthor.isEmpty()) {
                    o.put("forked_from_author", forkedFromAuthor);
                }
                o.put("created_ms", createdMs);
                o.put("updated_ms", updatedMs);
                o.put("last_run_ms", lastRunMs);
                o.put("last_status", lastStatus != null ? lastStatus : "대기 중");
                o.put("last_duration_ms", lastDurationMs);
                if (includeCode) {
                    JSONArray lArr = new JSONArray();
                    for (String l : lastLogs) lArr.put(l);
                    o.put("last_logs", lArr);
                    JSONArray hArr = new JSONArray();
                    for (RunRecord rec : runHistory) {
                        if (rec != null) hArr.put(rec.toJson());
                    }
                    o.put("run_history", hArr);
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
            r.favorite = o.optBoolean("favorite", false);
            JSONArray tArr = o.optJSONArray("tags");
            if (tArr != null) {
                for (int i = 0; i < tArr.length(); i++) {
                    String s = tArr.optString(i, "").trim();
                    if (!s.isEmpty()) r.tags.add(s);
                }
            }
            r.storeId = o.optString("store_id", "");
            r.storeVersion = o.optInt("store_version", 0);
            r.forkedFrom = o.optString("forked_from", "").trim();
            r.forkedFromAuthor = o.optString("forked_from_author", "").trim();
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
            JSONArray hArr = o.optJSONArray("run_history");
            if (hArr != null) {
                for (int i = 0; i < hArr.length() && i < MAX_RUN_HISTORY; i++) {
                    RunRecord rec = RunRecord.fromJson(hArr.optJSONObject(i));
                    if (rec != null) r.runHistory.add(rec);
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

    public static synchronized Routine findByStoreId(Context ctx, String storeId) {
        if (ctx == null || storeId == null || storeId.trim().isEmpty()) return null;
        String key = storeId.trim();
        List<Routine> all = list(ctx);
        for (Routine r : all) {
            if (r.storeId != null && key.equalsIgnoreCase(r.storeId)) {
                return r;
            }
        }
        for (Routine r : all) {
            if (r.id != null && !r.id.isEmpty()) {
                String safeId = r.id.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9_-]", "_");
                if (key.equalsIgnoreCase(r.id) || key.equalsIgnoreCase(safeId)) {
                    return r;
                }
            }
        }
        return null;
    }

    public static synchronized Routine upsertFromStore(Context ctx, Routine incoming) {
        if (ctx == null || incoming == null || incoming.name == null || incoming.name.trim().isEmpty()) {
            return null;
        }
        List<Routine> all = list(ctx);
        long now = System.currentTimeMillis();
        Routine existing = null;
        if (incoming.storeId != null && !incoming.storeId.isEmpty()) {
            for (Routine r : all) {
                if (r.storeId != null && incoming.storeId.equalsIgnoreCase(r.storeId)) {
                    existing = r;
                    break;
                }
            }
            if (existing == null) {
                for (Routine r : all) {
                    if (r.id != null && !r.id.isEmpty()) {
                        String safeId = r.id.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9_-]", "_");
                        if (incoming.storeId.equalsIgnoreCase(r.id) || incoming.storeId.equalsIgnoreCase(safeId)) {
                            existing = r;
                            break;
                        }
                    }
                }
            }
        }
        if (existing != null) {
            existing.name = incoming.name.trim();
            existing.description = incoming.description != null ? incoming.description.trim() : "";
            existing.code = incoming.code != null ? incoming.code : "";
            existing.timeoutSec = incoming.timeoutSec;
            existing.displayMode = normalizeDisplayMode(incoming.displayMode);
            existing.tags = new ArrayList<>(incoming.tags);
            existing.storeId = incoming.storeId;
            existing.storeVersion = incoming.storeVersion;
            if (incoming.forkedFrom != null && !incoming.forkedFrom.isEmpty()) {
                existing.forkedFrom = incoming.forkedFrom;
            }
            if (incoming.forkedFromAuthor != null && !incoming.forkedFromAuthor.isEmpty()) {
                existing.forkedFromAuthor = incoming.forkedFromAuthor;
            }
            existing.updatedMs = now;
            saveAll(ctx, all);
            return existing;
        }
        if (all.size() >= MAX_ROUTINES) return null;
        if (incoming.id == null || incoming.id.trim().isEmpty()) {
            incoming.id = newRoutineId();
        }
        incoming.displayMode = normalizeDisplayMode(incoming.displayMode);
        incoming.createdMs = now;
        incoming.updatedMs = now;
        all.add(0, incoming);
        saveAll(ctx, all);
        return incoming;
    }

    public static synchronized Routine insertNewFromStore(Context ctx, Routine incoming) {
        if (ctx == null || incoming == null || incoming.name == null || incoming.name.trim().isEmpty()) {
            return null;
        }
        List<Routine> all = list(ctx);
        if (all.size() >= MAX_ROUTINES) return null;
        long now = System.currentTimeMillis();
        incoming.id = newRoutineId();
        incoming.displayMode = normalizeDisplayMode(incoming.displayMode);
        incoming.createdMs = now;
        incoming.updatedMs = now;
        all.add(0, incoming);
        saveAll(ctx, all);
        return incoming;
    }

    public static synchronized void markUploadedToStore(Context ctx, String localId, String storeId, int newStoreVersion) {
        if (ctx == null || localId == null || localId.isEmpty()) return;
        List<Routine> all = list(ctx);
        for (Routine r : all) {
            if (localId.equals(r.id)) {
                if (storeId != null && !storeId.isEmpty()) r.storeId = storeId;
                r.storeVersion = Math.max(1, newStoreVersion);
                saveAll(ctx, all);
                return;
            }
        }
    }

    public static synchronized void reorder(Context ctx, List<String> orderedIds) {
        if (ctx == null || orderedIds == null || orderedIds.isEmpty()) return;
        List<Routine> all = list(ctx);
        if (all.size() <= 1) return;
        java.util.LinkedHashMap<String, Routine> map = new java.util.LinkedHashMap<>();
        for (Routine r : all) {
            if (r != null && r.id != null) map.put(r.id, r);
        }
        List<Routine> reordered = new ArrayList<>(all.size());
        for (String id : orderedIds) {
            Routine r = map.remove(id);
            if (r != null) reordered.add(r);
        }
        reordered.addAll(map.values());
        saveAll(ctx, reordered);
    }

    public static synchronized List<String> getFavoriteOrder(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        String raw = ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_FAVORITE_ORDER, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String id = arr.optString(i, "").trim();
                if (!id.isEmpty() && !out.contains(id)) out.add(id);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static synchronized void setFavoriteOrder(Context ctx, List<String> orderedIds) {
        if (ctx == null) return;
        List<String> existing = getFavoriteOrder(ctx);
        java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>();
        if (orderedIds != null) {
            for (String id : orderedIds) {
                if (id != null && !id.trim().isEmpty()) merged.add(id.trim());
            }
        }
        for (String id : existing) {
            if (id != null && !id.trim().isEmpty()) merged.add(id.trim());
        }
        JSONArray arr = new JSONArray();
        for (String id : merged) arr.put(id);
        ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_FAVORITE_ORDER, arr.toString())
                .apply();
    }

    public static synchronized List<Routine> listFavorites(Context ctx) {
        List<Routine> all = list(ctx);
        java.util.LinkedHashMap<String, Routine> favMap = new java.util.LinkedHashMap<>();
        for (Routine r : all) {
            if (r != null && r.favorite && r.id != null) {
                favMap.put(r.id, r);
            }
        }
        List<Routine> ordered = new ArrayList<>(favMap.size());
        for (String id : getFavoriteOrder(ctx)) {
            Routine r = favMap.remove(id);
            if (r != null) ordered.add(r);
        }
        ordered.addAll(favMap.values());
        return ordered;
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
        if ("virtual".equals(m) || "desktop".equals(m) || "main".equals(m)
                || "headless".equals(m) || "headless_desktop".equals(m)) {
            return m;
        }
        return "default";
    }

    public static boolean isHeadlessDisplayMode(String mode) {
        String m = normalizeDisplayMode(mode);
        return "headless".equals(m) || "headless_desktop".equals(m);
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
        if (code.getBytes(StandardCharsets.UTF_8).length > 512 * 1024) {
            res.put("ok", false);
            res.put("error", "code exceeds 512KB limit");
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
        List<Routine> next = new ArrayList<>();
        if (items != null) {
            for (Routine r : items) {
                if (r != null && !r.id.isEmpty()) {
                    next.add(r);
                }
            }
        }
        saveAll(ctx, next);
    }

    /** Returns true if updated an existing routine by ID, false if inserted new. */
    public static synchronized boolean upsertImported(Context ctx, Routine incoming) {
        if (ctx == null || incoming == null || incoming.id.isEmpty()) return false;
        List<Routine> all = list(ctx);
        for (int i = 0; i < all.size(); i++) {
            if (incoming.id.equals(all.get(i).id)) {
                Routine prev = all.get(i);
                if ((incoming.forkedFrom == null || incoming.forkedFrom.isEmpty())
                        && prev.forkedFrom != null && !prev.forkedFrom.isEmpty()) {
                    incoming.forkedFrom = prev.forkedFrom;
                }
                if ((incoming.forkedFromAuthor == null || incoming.forkedFromAuthor.isEmpty())
                        && prev.forkedFromAuthor != null && !prev.forkedFromAuthor.isEmpty()) {
                    incoming.forkedFromAuthor = prev.forkedFromAuthor;
                }
                if ((incoming.storeId == null || incoming.storeId.isEmpty())
                        && prev.storeId != null && !prev.storeId.isEmpty()) {
                    incoming.storeId = prev.storeId;
                    incoming.storeVersion = prev.storeVersion;
                }
                all.set(i, incoming);
                saveAll(ctx, all);
                return true;
            }
        }
        all.add(0, incoming);
        saveAll(ctx, all);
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

    public static synchronized boolean clearLogs(Context ctx, String id) {
        if (ctx == null || id == null || id.trim().isEmpty()) return false;
        List<Routine> all = list(ctx);
        for (Routine r : all) {
            if (id.equals(r.id)) {
                r.lastRunMs = 0L;
                r.lastDurationMs = 0L;
                r.lastStatus = "대기 중";
                if (r.lastLogs != null) r.lastLogs.clear();
                if (r.runHistory != null) r.runHistory.clear();
                saveAll(ctx, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized boolean setFavorite(Context ctx, String id, boolean favorite) {
        if (ctx == null || id == null || id.trim().isEmpty()) return false;
        List<Routine> all = list(ctx);
        for (Routine r : all) {
            if (id.equals(r.id)) {
                r.favorite = favorite;
                saveAll(ctx, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized void recordRun(
            Context ctx, String id, boolean ok, long durationMs, String err, JSONArray logsArr) {
        List<Routine> all = list(ctx);
        for (Routine r : all) {
            if (id.equals(r.id)) {
                long nowMs = System.currentTimeMillis();
                Context lctx = AppLanguage.wrap(ctx);
                String statusStr = ok ? lctx.getString(R.string.auto_status_success) : lctx.getString(R.string.auto_status_err_fmt, (err != null && !err.isEmpty() ? err : lctx.getString(R.string.common_failed)));
                r.lastRunMs = nowMs;
                r.lastDurationMs = durationMs;
                r.lastStatus = statusStr;
                r.lastLogs.clear();
                if (logsArr != null) {
                    int start = Math.max(0, logsArr.length() - MAX_LOG_LINES);
                    for (int i = start; i < logsArr.length(); i++) {
                        r.lastLogs.add(logsArr.optString(i, ""));
                    }
                }
                RunRecord rec = new RunRecord();
                rec.runMs = nowMs;
                rec.durationMs = durationMs;
                rec.status = statusStr;
                rec.logs.addAll(r.lastLogs);
                r.runHistory.add(0, rec);
                while (r.runHistory.size() > MAX_RUN_HISTORY) {
                    r.runHistory.remove(r.runHistory.size() - 1);
                }
                saveAll(ctx, all);
                break;
            }
        }
    }

    public static JSONObject runById(Context ctx, String id, JSONObject args, String source) throws Exception {
        return runById(ctx, id, args, source, null);
    }

    public static JSONObject runById(Context ctx, String id, JSONObject args, String source, String callerClientId) throws Exception {
        JSONObject out = new JSONObject();
        Routine r = getById(ctx, id);
        if (r == null) {
            out.put("ok", false);
            out.put("error", "Automation routine not found: " + id);
            return out;
        }
        String mode = normalizeDisplayMode(r.displayMode);
        JSONObject res = ScriptRunner.run(
                ctx, McpBridgeService.getServerPort(ctx), r.code, r.timeoutSec, args, source, r.id, callerClientId, mode);
        boolean ok = res.optBoolean("ok", false);
        boolean skipped = res.optBoolean("skipped", false);
        long dur = res.optLong("duration_ms", 0L);
        String err = res.optString("error", "");
        if (skipped && !ok) {
            Context lctx = AppLanguage.wrap(ctx);
            recordRun(ctx, r.id, false, dur, lctx.getString(R.string.auto_status_skipped_fmt, !err.isEmpty() ? err : lctx.getString(R.string.auto_err_screen_in_use)), res.optJSONArray("logs"));
        } else {
            recordRun(ctx, r.id, ok, dur, err, res.optJSONArray("logs"));
        }
        res.put("automation_id", r.id);
        res.put("automation_name", r.name);
        res.put("display_mode", mode);
        return res;
    }
}
