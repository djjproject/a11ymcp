package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persistent store for notification-driven automation triggers.
 * Fires an automation routine only when a matching notification arrives,
 * without holding ScriptRunner EXEC_LOCK or ScreenLeaseManager while waiting.
 */
public final class NotificationTriggerStore {
    private static final String PREFS = "a11y_notification_triggers";
    private static final String KEY_ITEMS = "triggers_json";

    public static final class Trigger {
        public String id = "";
        public String name = "";
        public String description = "";
        public String automationId = "";
        public String packageName = "";
        public String titleFilter = "";
        public String textFilter = "";
        public boolean oneShot = false;
        public boolean enabled = true;
        public long createdMs = 0L;
        public long lastTriggeredMs = 0L;
        public int triggerCount = 0;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("description", description != null ? description : "");
                o.put("automation_id", automationId);
                o.put("package_name", packageName);
                o.put("title", titleFilter);
                o.put("text", textFilter);
                o.put("one_shot", oneShot);
                o.put("enabled", enabled);
                o.put("created_ms", createdMs);
                o.put("last_triggered_ms", lastTriggeredMs);
                o.put("trigger_count", triggerCount);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static Trigger fromJson(JSONObject o) {
            if (o == null) return null;
            Trigger t = new Trigger();
            t.id = o.optString("id", "");
            t.name = o.optString("name", "");
            t.description = o.optString("description", "");
            t.automationId = o.optString("automation_id", "");
            t.packageName = o.optString("package_name", "");
            t.titleFilter = o.optString("title", "");
            t.textFilter = o.optString("text", "");
            t.oneShot = o.optBoolean("one_shot", false);
            t.enabled = o.optBoolean("enabled", true);
            t.createdMs = o.optLong("created_ms", 0L);
            t.lastTriggeredMs = o.optLong("last_triggered_ms", 0L);
            t.triggerCount = o.optInt("trigger_count", 0);
            return t;
        }
    }

    private NotificationTriggerStore() {
    }

    public static synchronized Trigger getById(Context ctx, String id) {
        if (ctx == null || id == null || id.isEmpty()) return null;
        for (Trigger t : list(ctx)) {
            if (id.equals(t.id)) return t;
        }
        return null;
    }

    public static synchronized List<Trigger> list(Context ctx) {
        List<Trigger> out = new ArrayList<>();
        if (ctx == null) return out;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_ITEMS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                Trigger t = Trigger.fromJson(arr.optJSONObject(i));
                if (t != null && !t.id.isEmpty()) {
                    out.add(t);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static synchronized void saveAll(Context ctx, List<Trigger> items) {
        JSONArray arr = new JSONArray();
        for (Trigger t : items) {
            arr.put(t.toJson());
        }
        ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ITEMS, arr.toString())
                .apply();
    }

    public static synchronized JSONObject saveTrigger(
            Context ctx,
            String id,
            String name,
            String automationId,
            String packageName,
            String titleFilter,
            String textFilter,
            boolean oneShot,
            boolean enabled) throws Exception {
        JSONObject res = new JSONObject();
        if (automationId == null || automationId.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "automation_id is required");
            return res;
        }
        List<Trigger> all = list(ctx);
        long now = System.currentTimeMillis();
        Trigger target = null;
        if (id != null && !id.trim().isEmpty()) {
            for (Trigger t : all) {
                if (id.trim().equals(t.id)) {
                    target = t;
                    break;
                }
            }
        }
        boolean created = false;
        if (target == null) {
            target = new Trigger();
            target.id = (id != null && !id.trim().isEmpty())
                    ? id.trim()
                    : "ntrig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
            target.createdMs = now;
            all.add(0, target);
            created = true;
        }
        target.name = (name != null && !name.trim().isEmpty()) ? name.trim() : target.id;
        target.automationId = automationId.trim();
        target.packageName = packageName != null ? packageName.trim() : "";
        target.titleFilter = titleFilter != null ? titleFilter.trim() : "";
        target.textFilter = textFilter != null ? textFilter.trim() : "";
        target.oneShot = oneShot;
        target.enabled = enabled;
        saveAll(ctx, all);
        res.put("ok", true);
        res.put("created", created);
        res.put("trigger", target.toJson());
        return res;
    }

    public static synchronized boolean setEnabled(Context ctx, String id, boolean enabled) {
        if (ctx == null || id == null || id.isEmpty()) return false;
        List<Trigger> all = list(ctx);
        for (Trigger t : all) {
            if (id.equals(t.id)) {
                t.enabled = enabled;
                saveAll(ctx, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized boolean updateMeta(Context ctx, String id, String name, String description) {
        if (ctx == null || id == null || id.isEmpty()) return false;
        String cleanName = name != null ? name.trim() : "";
        if (cleanName.isEmpty()) return false;
        String cleanDesc = description != null ? description.trim() : "";
        List<Trigger> all = list(ctx);
        for (Trigger t : all) {
            if (id.equals(t.id)) {
                t.name = cleanName;
                t.description = cleanDesc;
                saveAll(ctx, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized void replaceAll(Context ctx, List<Trigger> items) {
        if (ctx == null) return;
        List<Trigger> next = new ArrayList<>();
        if (items != null) {
            for (Trigger t : items) {
                if (t != null && !t.id.isEmpty()) {
                    next.add(t);
                }
            }
        }
        saveAll(ctx, next);
    }

    public static synchronized boolean upsertImported(Context ctx, Trigger incoming) {
        if (ctx == null || incoming == null || incoming.id.isEmpty()) return false;
        List<Trigger> all = list(ctx);
        for (int i = 0; i < all.size(); i++) {
            if (incoming.id.equals(all.get(i).id)) {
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
        if (ctx == null || id == null || id.isEmpty()) return false;
        List<Trigger> all = list(ctx);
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

    public static synchronized void onNotificationPosted(Context ctx, JSONObject notifJson) {
        if (ctx == null || notifJson == null) return;
        List<Trigger> all = list(ctx);
        if (all.isEmpty()) return;
        boolean changed = false;
        long now = System.currentTimeMillis();
        List<Trigger> toFire = new ArrayList<>();
        for (Trigger t : all) {
            if (!t.enabled || t.automationId.isEmpty()) continue;
            if (McpNotificationListenerService.matchesNotification(
                    notifJson,
                    t.packageName,
                    t.titleFilter.toLowerCase(java.util.Locale.ROOT),
                    t.textFilter.toLowerCase(java.util.Locale.ROOT))) {
                t.lastTriggeredMs = now;
                t.triggerCount++;
                if (t.oneShot) {
                    t.enabled = false;
                }
                changed = true;
                toFire.add(t);
            }
        }
        if (changed) {
            saveAll(ctx, all);
        }
        for (Trigger t : toFire) {
            try {
                JSONObject args = new JSONObject();
                args.put("notification", notifJson);
                args.put("trigger_id", t.id);
                Intent svc = new Intent(ctx, McpBridgeService.class);
                svc.setAction(McpBridgeService.ACTION_RUN_AUTOMATION);
                svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_ID, t.automationId);
                svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_ARGS, args.toString());
                svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_SOURCE, "notification_trigger");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(svc);
                } else {
                    ctx.startService(svc);
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
