package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persistent store for unified event-driven automation triggers
 * (notification, app_foreground, screen, power, battery, wifi, bluetooth,
 * webhook, broadcast, call, file_watch, quick_tile).
 * Preserves 100% backward compatibility with legacy notification triggers.
 */
public final class NotificationTriggerStore {
    private static final String PREFS = "a11y_notification_triggers";
    private static final String KEY_ITEMS = "triggers_json";

    public static final String TYPE_NOTIFICATION = "notification";
    public static final String TYPE_APP_FOREGROUND = "app_foreground";
    public static final String TYPE_SCREEN = "screen";
    public static final String TYPE_POWER = "power";
    public static final String TYPE_BATTERY = "battery";
    public static final String TYPE_WIFI = "wifi";
    public static final String TYPE_BLUETOOTH = "bluetooth";
    public static final String TYPE_WEBHOOK = "webhook";
    public static final String TYPE_BROADCAST = "broadcast";
    public static final String TYPE_CALL = "call";
    public static final String TYPE_FILE_WATCH = "file_watch";
    public static final String TYPE_QUICK_TILE = "quick_tile";
    public static final String TYPE_LOCATION = "location";

    public static final String[] ALL_TYPES = new String[]{
            TYPE_NOTIFICATION,
            TYPE_APP_FOREGROUND,
            TYPE_SCREEN,
            TYPE_POWER,
            TYPE_BATTERY,
            TYPE_WIFI,
            TYPE_BLUETOOTH,
            TYPE_WEBHOOK,
            TYPE_BROADCAST,
            TYPE_CALL,
            TYPE_FILE_WATCH,
            TYPE_QUICK_TILE,
            TYPE_LOCATION
    };

    public interface TriggerMatcher {
        boolean matches(Trigger t);
    }

    public interface OnTriggersChangedListener {
        void onTriggersChanged(Context ctx);
    }

    private static volatile OnTriggersChangedListener changeListener = null;

    public static void setOnTriggersChangedListener(OnTriggersChangedListener listener) {
        changeListener = listener;
    }

    private static void notifyChanged(Context ctx) {
        OnTriggersChangedListener l = changeListener;
        if (l != null && ctx != null) {
            try {
                l.onTriggersChanged(ctx.getApplicationContext());
            } catch (Throwable ignored) {
            }
        }
    }

    public static String normalizeType(String raw) {
        if (raw == null || raw.trim().isEmpty()) return TYPE_NOTIFICATION;
        String t = raw.trim().toLowerCase(Locale.ROOT);
        for (String known : ALL_TYPES) {
            if (known.equals(t)) return known;
        }
        return TYPE_NOTIFICATION;
    }

    public static String generateWebhookSecret() {
        byte[] buf = new byte[16];
        new SecureRandom().nextBytes(buf);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : buf) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    public static final class Trigger {
        public String id = "";
        public String name = "";
        public String description = "";
        public String triggerType = TYPE_NOTIFICATION;
        public String automationId = "";
        public String packageName = "";
        public String titleFilter = "";
        public String textFilter = "";
        public JSONObject config = new JSONObject();
        public boolean oneShot = false;
        public boolean enabled = true;
        public long cooldownSec = 0L;
        public boolean oncePerDay = false;
        public String lastTriggeredDate = "";
        public String activeDays = "";
        public String timeStart = "";
        public String timeEnd = "";
        public boolean requireCharging = false;
        public String requireWifiSsid = "";
        public JSONArray triggers = new JSONArray();
        public String conditionMode = "and"; // "and" | "or"
        public JSONArray conditions = new JSONArray();
        public long createdMs = 0L;
        public long lastTriggeredMs = 0L;
        public int triggerCount = 0;

        public String getEffectiveType() {
            return normalizeType(triggerType);
        }

        public JSONObject getConfig() {
            return config != null ? config : new JSONObject();
        }

        public JSONArray getEffectiveTriggers() {
            if (triggers != null && triggers.length() > 0) {
                return triggers;
            }
            JSONArray arr = new JSONArray();
            try {
                JSONObject item = new JSONObject();
                String tType = getEffectiveType();
                item.put("type", tType);
                JSONObject cfg = config != null ? new JSONObject(config.toString()) : new JSONObject();
                if (TYPE_NOTIFICATION.equals(tType)) {
                    if (!cfg.has("package_name")) cfg.put("package_name", packageName != null ? packageName : "");
                    if (!cfg.has("title")) cfg.put("title", titleFilter != null ? titleFilter : "");
                    if (!cfg.has("text")) cfg.put("text", textFilter != null ? textFilter : "");
                }
                item.put("config", cfg);
                arr.put(item);
            } catch (Exception ignored) {
            }
            return arr;
        }

        public boolean hasTriggerType(String wantType) {
            if (wantType == null) return false;
            String norm = normalizeType(wantType);
            JSONArray arr = getEffectiveTriggers();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it != null && norm.equals(normalizeType(it.optString("type", TYPE_NOTIFICATION)))) {
                    return true;
                }
            }
            return false;
        }

        public JSONArray getEffectiveConditions() {
            if (conditions != null && conditions.length() > 0) {
                return conditions;
            }
            JSONArray arr = new JSONArray();
            try {
                if (activeDays != null && !activeDays.trim().isEmpty()) {
                    JSONObject c = new JSONObject();
                    c.put("type", "days");
                    c.put("days", activeDays.trim());
                    arr.put(c);
                }
                if (timeStart != null && !timeStart.trim().isEmpty()
                        && timeEnd != null && !timeEnd.trim().isEmpty()) {
                    JSONObject c = new JSONObject();
                    c.put("type", "time");
                    c.put("start", timeStart.trim());
                    c.put("end", timeEnd.trim());
                    arr.put(c);
                }
                if (requireCharging) {
                    JSONObject c = new JSONObject();
                    c.put("type", "charging");
                    c.put("state", "charging");
                    arr.put(c);
                }
                if (requireWifiSsid != null && !requireWifiSsid.trim().isEmpty()) {
                    JSONObject c = new JSONObject();
                    c.put("type", "wifi");
                    c.put("state", "connected");
                    c.put("ssid", requireWifiSsid.trim());
                    arr.put(c);
                }
                if (cooldownSec > 0L) {
                    JSONObject c = new JSONObject();
                    c.put("type", "cooldown");
                    c.put("sec", cooldownSec);
                    arr.put(c);
                }
                if (oncePerDay) {
                    JSONObject c = new JSONObject();
                    c.put("type", "once_per_day");
                    arr.put(c);
                }
            } catch (Exception ignored) {
            }
            return arr;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("description", description != null ? description : "");
                o.put("trigger_type", getEffectiveType());
                o.put("automation_id", automationId);
                o.put("package_name", packageName != null ? packageName : "");
                o.put("title", titleFilter != null ? titleFilter : "");
                o.put("text", textFilter != null ? textFilter : "");
                o.put("config", config != null ? new JSONObject(config.toString()) : new JSONObject());
                o.put("one_shot", oneShot);
                o.put("enabled", enabled);
                o.put("cooldown_sec", Math.max(0L, cooldownSec));
                o.put("once_per_day", oncePerDay);
                o.put("last_triggered_date", lastTriggeredDate != null ? lastTriggeredDate : "");
                o.put("active_days", activeDays != null ? activeDays : "");
                o.put("time_start", timeStart != null ? timeStart : "");
                o.put("time_end", timeEnd != null ? timeEnd : "");
                o.put("require_charging", requireCharging);
                o.put("require_wifi_ssid", requireWifiSsid != null ? requireWifiSsid : "");
                o.put("triggers", triggers != null ? new JSONArray(triggers.toString()) : new JSONArray());
                o.put("condition_mode", "or".equalsIgnoreCase(conditionMode) ? "or" : "and");
                o.put("conditions", conditions != null ? new JSONArray(conditions.toString()) : new JSONArray());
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
            t.triggerType = normalizeType(o.optString("trigger_type", TYPE_NOTIFICATION));
            t.automationId = o.optString("automation_id", "");
            t.packageName = o.optString("package_name", "");
            t.titleFilter = o.optString("title", "");
            t.textFilter = o.optString("text", "");
            JSONObject cfg = o.optJSONObject("config");
            if (cfg != null) {
                try {
                    t.config = new JSONObject(cfg.toString());
                } catch (Exception ignored) {
                    t.config = new JSONObject();
                }
            } else {
                t.config = new JSONObject();
            }
            t.oneShot = o.optBoolean("one_shot", false);
            t.enabled = o.optBoolean("enabled", true);
            t.cooldownSec = Math.max(0L, o.optLong("cooldown_sec", 0L));
            t.oncePerDay = o.optBoolean("once_per_day", false);
            t.lastTriggeredDate = o.optString("last_triggered_date", "");
            t.activeDays = o.optString("active_days", "");
            t.timeStart = o.optString("time_start", "");
            t.timeEnd = o.optString("time_end", "");
            t.requireCharging = o.optBoolean("require_charging", false);
            t.requireWifiSsid = o.optString("require_wifi_ssid", "");
            JSONArray trArr = o.optJSONArray("triggers");
            if (trArr != null) {
                try { t.triggers = new JSONArray(trArr.toString()); } catch (Exception ignored) { t.triggers = new JSONArray(); }
            }
            t.conditionMode = "or".equalsIgnoreCase(o.optString("condition_mode", "and")) ? "or" : "and";
            JSONArray condArr = o.optJSONArray("conditions");
            if (condArr != null) {
                try { t.conditions = new JSONArray(condArr.toString()); } catch (Exception ignored) { t.conditions = new JSONArray(); }
            }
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

    public static synchronized List<Trigger> listByType(Context ctx, String triggerType) {
        List<Trigger> out = new ArrayList<>();
        String want = (triggerType != null && !triggerType.trim().isEmpty())
                ? normalizeType(triggerType) : null;
        for (Trigger t : list(ctx)) {
            if (want == null || t.hasTriggerType(want)) {
                out.add(t);
            }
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

    public static synchronized void reorder(Context ctx, List<String> orderedIds) {
        if (ctx == null || orderedIds == null || orderedIds.isEmpty()) return;
        List<Trigger> all = list(ctx);
        if (all.size() <= 1) return;
        java.util.LinkedHashMap<String, Trigger> map = new java.util.LinkedHashMap<>();
        for (Trigger t : all) {
            if (t != null && t.id != null) map.put(t.id, t);
        }
        List<Trigger> reordered = new ArrayList<>(all.size());
        for (String id : orderedIds) {
            Trigger t = map.remove(id);
            if (t != null) reordered.add(t);
        }
        reordered.addAll(map.values());
        saveAll(ctx, reordered);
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
        JSONObject spec = new JSONObject();
        spec.put("id", id != null ? id : "");
        spec.put("name", name != null ? name : "");
        spec.put("trigger_type", TYPE_NOTIFICATION);
        spec.put("automation_id", automationId != null ? automationId : "");
        spec.put("package_name", packageName != null ? packageName : "");
        spec.put("title", titleFilter != null ? titleFilter : "");
        spec.put("text", textFilter != null ? textFilter : "");
        spec.put("one_shot", oneShot);
        spec.put("enabled", enabled);
        return saveUnifiedTrigger(ctx, spec);
    }

    public static synchronized JSONObject saveUnifiedTrigger(Context ctx, JSONObject spec) throws Exception {
        JSONObject res = new JSONObject();
        if (ctx == null || spec == null) {
            res.put("ok", false);
            res.put("error", "invalid arguments");
            return res;
        }
        String automationId = spec.optString("automation_id", "").trim();
        if (automationId.isEmpty()) {
            res.put("ok", false);
            res.put("error", "automation_id is required");
            return res;
        }
        String reqId = spec.optString("id", "").trim();
        List<Trigger> all = list(ctx);
        long now = System.currentTimeMillis();
        Trigger target = null;
        if (!reqId.isEmpty()) {
            for (Trigger t : all) {
                if (reqId.equals(t.id)) {
                    target = t;
                    break;
                }
            }
        }
        boolean created = false;
        String type = spec.has("trigger_type")
                ? normalizeType(spec.optString("trigger_type", TYPE_NOTIFICATION))
                : (target != null ? target.getEffectiveType() : TYPE_NOTIFICATION);

        if (target == null) {
            target = new Trigger();
            String prefix = TYPE_NOTIFICATION.equals(type) ? "ntrig_" : "trig_";
            target.id = !reqId.isEmpty()
                    ? reqId
                    : prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
            target.createdMs = now;
            all.add(0, target);
            created = true;
        }

        String name = spec.optString("name", "").trim();
        if (!name.isEmpty()) {
            target.name = name;
        } else if (target.name == null || target.name.isEmpty()) {
            target.name = target.id;
        }
        if (spec.has("description")) {
            target.description = spec.optString("description", "").trim();
        }
        target.triggerType = type;
        target.automationId = automationId;

        if (spec.has("package_name")) target.packageName = spec.optString("package_name", "").trim();
        if (spec.has("title")) target.titleFilter = spec.optString("title", "").trim();
        if (spec.has("text")) target.textFilter = spec.optString("text", "").trim();

        JSONObject prevCfg = target.config != null ? target.config : new JSONObject();
        if (spec.has("config") && spec.optJSONObject("config") != null) {
            JSONObject incomingCfg = new JSONObject(spec.optJSONObject("config").toString());
            if (TYPE_WEBHOOK.equals(type)) {
                String sec = incomingCfg.optString("webhook_secret", "").trim();
                if (sec.isEmpty()) {
                    sec = prevCfg.optString("webhook_secret", "").trim();
                }
                if (sec.isEmpty()) {
                    sec = generateWebhookSecret();
                }
                incomingCfg.put("webhook_secret", sec);
            }
            target.config = incomingCfg;
        } else {
            if (TYPE_WEBHOOK.equals(type)) {
                String sec = prevCfg.optString("webhook_secret", "").trim();
                if (sec.isEmpty()) {
                    prevCfg.put("webhook_secret", generateWebhookSecret());
                }
            }
            target.config = prevCfg;
        }

        if (spec.has("one_shot")) target.oneShot = spec.optBoolean("one_shot", false);
        if (spec.has("enabled")) target.enabled = spec.optBoolean("enabled", true);
        if (spec.has("cooldown_sec")) target.cooldownSec = Math.max(0L, spec.optLong("cooldown_sec", 0L));
        if (spec.has("once_per_day")) target.oncePerDay = spec.optBoolean("once_per_day", false);
        if (spec.has("active_days")) target.activeDays = spec.optString("active_days", "").trim();
        if (spec.has("time_start")) target.timeStart = spec.optString("time_start", "").trim();
        if (spec.has("time_end")) target.timeEnd = spec.optString("time_end", "").trim();
        if (spec.has("require_charging")) target.requireCharging = spec.optBoolean("require_charging", false);
        if (spec.has("require_wifi_ssid")) target.requireWifiSsid = spec.optString("require_wifi_ssid", "").trim();

        if (spec.has("triggers")) {
            JSONArray inTr = spec.optJSONArray("triggers");
            JSONArray cleanTr = new JSONArray();
            if (inTr != null) {
                for (int i = 0; i < inTr.length(); i++) {
                    JSONObject it = inTr.optJSONObject(i);
                    if (it == null) continue;
                    String itType = normalizeType(it.optString("type", it.optString("trigger_type", TYPE_NOTIFICATION)));
                    JSONObject itCfg = it.optJSONObject("config");
                    itCfg = itCfg != null ? new JSONObject(itCfg.toString()) : new JSONObject();
                    // Allow flat shorthand fields directly on trigger item for AI convenience
                    for (String k : new String[]{"package_name", "title", "text", "use_regex", "match_mode",
                            "event", "screen_event", "power_event", "battery_op", "battery_level",
                            "wifi_event", "ssid", "bt_event", "device_name", "mac", "webhook_secret",
                            "broadcast_action", "extra_key", "extra_value", "call_event", "phone_filter",
                            "watch_path", "file_pattern", "tile_slot"}) {
                        if (it.has(k) && !itCfg.has(k)) {
                            itCfg.put(k, it.get(k));
                        }
                    }
                    if (TYPE_WEBHOOK.equals(itType) && itCfg.optString("webhook_secret", "").trim().isEmpty()) {
                        itCfg.put("webhook_secret", generateWebhookSecret());
                    }
                    JSONObject normItem = new JSONObject();
                    normItem.put("type", itType);
                    normItem.put("config", itCfg);
                    cleanTr.put(normItem);
                }
            }
            target.triggers = cleanTr;
            if (cleanTr.length() > 0) {
                JSONObject first = cleanTr.optJSONObject(0);
                if (first != null) {
                    target.triggerType = normalizeType(first.optString("type", TYPE_NOTIFICATION));
                    JSONObject fCfg = first.optJSONObject("config");
                    target.config = fCfg != null ? new JSONObject(fCfg.toString()) : new JSONObject();
                    if (TYPE_NOTIFICATION.equals(target.triggerType)) {
                        target.packageName = target.config.optString("package_name", "").trim();
                        target.titleFilter = target.config.optString("title", "").trim();
                        target.textFilter = target.config.optString("text", "").trim();
                    }
                }
            }
        }
        if (spec.has("condition_mode")) {
            target.conditionMode = "or".equalsIgnoreCase(spec.optString("condition_mode", "and")) ? "or" : "and";
        }
        if (spec.has("conditions")) {
            JSONArray inCond = spec.optJSONArray("conditions");
            target.conditions = inCond != null ? new JSONArray(inCond.toString()) : new JSONArray();
            // Clear legacy guard fields when explicit conditions[] is saved so empty conditions[] truly clears guards
            target.activeDays = "";
            target.timeStart = "";
            target.timeEnd = "";
            target.requireCharging = false;
            target.requireWifiSsid = "";
            target.cooldownSec = 0L;
            target.oncePerDay = false;
        }

        saveAll(ctx, all);
        notifyChanged(ctx);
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
                notifyChanged(ctx);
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
                notifyChanged(ctx);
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
        notifyChanged(ctx);
    }

    public static synchronized boolean upsertImported(Context ctx, Trigger incoming) {
        if (ctx == null || incoming == null || incoming.id.isEmpty()) return false;
        if (TYPE_WEBHOOK.equals(incoming.getEffectiveType())) {
            JSONObject cfg = incoming.getConfig();
            if (cfg.optString("webhook_secret", "").trim().isEmpty()) {
                try {
                    cfg.put("webhook_secret", generateWebhookSecret());
                    incoming.config = cfg;
                } catch (Exception ignored) {
                }
            }
        }
        List<Trigger> all = list(ctx);
        for (int i = 0; i < all.size(); i++) {
            if (incoming.id.equals(all.get(i).id)) {
                all.set(i, incoming);
                saveAll(ctx, all);
                notifyChanged(ctx);
                return true;
            }
        }
        all.add(0, incoming);
        saveAll(ctx, all);
        notifyChanged(ctx);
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
        if (removed) {
            saveAll(ctx, all);
            notifyChanged(ctx);
        }
        return removed;
    }

    private static String todayDateStr(long nowMs) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(nowMs));
    }

    private static int parseMinutesOfDay(String hhmm) {
        if (hhmm == null) return -1;
        String[] parts = hhmm.trim().split(":");
        if (parts.length != 2) return -1;
        try {
            int h = Integer.parseInt(parts[0].trim());
            int m = Integer.parseInt(parts[1].trim());
            if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
            return h * 60 + m;
        } catch (Exception ignored) {
            return -1;
        }
    }

    public static boolean isDeviceCharging(Context ctx) {
        if (ctx == null) return false;
        try {
            Intent bat = ctx.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat == null) return false;
            int plugged = bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            return plugged != 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int getBatteryPercent(Context ctx) {
        if (ctx == null) return -1;
        try {
            Intent bat = ctx.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat == null) return -1;
            int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level < 0 || scale <= 0) return -1;
            return Math.max(0, Math.min(100, (level * 100) / scale));
        } catch (Throwable ignored) {
            return -1;
        }
    }

    public static boolean isScreenInteractive(Context ctx) {
        if (ctx == null) return false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) ctx.getApplicationContext()
                    .getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isInteractive();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isWifiConnectedMatching(Context ctx, String expectedSsid) {
        if (ctx == null) return false;
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return false;
            }
            if (expectedSsid == null || expectedSsid.trim().isEmpty() || "*".equals(expectedSsid.trim())) {
                return true;
            }
            String curSsid = getCurrentWifiSsid(ctx);
            return !curSsid.isEmpty() && curSsid.equalsIgnoreCase(expectedSsid.trim());
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    public static String getCurrentWifiSsid(Context ctx) {
        if (ctx == null) return "";
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return "";
            WifiInfo info = wm.getConnectionInfo();
            if (info == null) return "";
            String ssid = info.getSSID();
            if (ssid == null || ssid.isEmpty() || "<unknown ssid>".equalsIgnoreCase(ssid)) return "";
            if (ssid.startsWith("\"") && ssid.endsWith("\"") && ssid.length() >= 2) {
                ssid = ssid.substring(1, ssid.length() - 1);
            }
            return ssid.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String evaluateSingleCondition(Context ctx, Trigger t, JSONObject c, long nowMs) {
        if (c == null) return null;
        String type = c.optString("type", "").trim().toLowerCase(Locale.ROOT);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        if ("days".equals(type)) {
            String days = c.optString("days", "").trim();
            if (days.isEmpty()) return null;
            int calDow = cal.get(Calendar.DAY_OF_WEEK);
            int isoDow = (calDow == Calendar.SUNDAY) ? 7 : (calDow - 1);
            for (String tok : days.split(",")) {
                if (String.valueOf(isoDow).equals(tok.trim())) return null;
            }
            return AppLanguage.wrap(ctx).getString(R.string.trig_guard_days_fmt, days);
        } else if ("time".equals(type)) {
            String ts = c.optString("start", "").trim();
            String te = c.optString("end", "").trim();
            int startMin = parseMinutesOfDay(ts);
            int endMin = parseMinutesOfDay(te);
            if (startMin < 0 || endMin < 0) return null;
            int curMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
            boolean inRange = (startMin <= endMin)
                    ? (curMin >= startMin && curMin <= endMin)
                    : (curMin >= startMin || curMin <= endMin);
            return inRange ? null : AppLanguage.wrap(ctx).getString(R.string.trig_guard_time_fmt, ts, te);
        } else if ("battery".equals(type)) {
            int pct = getBatteryPercent(ctx);
            if (pct < 0) return null;
            String op = c.optString("op", "lte").trim().toLowerCase(Locale.ROOT);
            int level = Math.max(1, Math.min(100, c.optInt("level", 20)));
            boolean ok = "gte".equals(op) ? (pct >= level) : (pct <= level);
            return ok ? null : AppLanguage.wrap(ctx).getString(R.string.trig_guard_battery_fmt, pct, "gte".equals(op) ? ">=" : "<=", level);
        } else if ("charging".equals(type)) {
            boolean chg = isDeviceCharging(ctx);
            String want = c.optString("state", "charging").trim().toLowerCase(Locale.ROOT);
            boolean wantChg = !"not_charging".equals(want);
            return (chg == wantChg) ? null : AppLanguage.wrap(ctx).getString(wantChg ? R.string.trig_guard_not_charging : R.string.trig_guard_charging);
        } else if ("wifi".equals(type)) {
            String want = c.optString("state", "connected").trim().toLowerCase(Locale.ROOT);
            String ssid = c.optString("ssid", "").trim();
            boolean conn = isWifiConnectedMatching(ctx, ssid);
            if ("disconnected".equals(want)) {
                return !conn ? null : (AppLanguage.wrap(ctx).getString(R.string.trig_guard_wifi_connected) + (!ssid.isEmpty() ? (" (" + ssid + ")") : ""));
            }
            return conn ? null : (AppLanguage.wrap(ctx).getString(R.string.trig_guard_wifi_mismatch) + (!ssid.isEmpty() ? (" (" + ssid + ")") : ""));
        } else if ("screen".equals(type)) {
            boolean on = isScreenInteractive(ctx);
            String want = c.optString("state", "on").trim().toLowerCase(Locale.ROOT);
            boolean wantOn = !"off".equals(want);
            return (on == wantOn) ? null : AppLanguage.wrap(ctx).getString(wantOn ? R.string.trig_guard_screen_off : R.string.trig_guard_screen_on);
        }
        return null;
    }

    public static String getGuardBlockReason(Context ctx, Trigger t, long nowMs) {
        final Context lctx = AppLanguage.wrap(ctx);
        if (t == null || !t.enabled) return lctx.getString(R.string.trig_guard_disabled);
        if (t.automationId == null || t.automationId.isEmpty()) return lctx.getString(R.string.trig_guard_no_routine);
        JSONArray conds = t.getEffectiveConditions();
        String today = todayDateStr(nowMs);
        List<JSONObject> stateConds = new ArrayList<>();
        for (int i = 0; i < conds.length(); i++) {
            JSONObject c = conds.optJSONObject(i);
            if (c == null) continue;
            String ct = c.optString("type", "").trim().toLowerCase(Locale.ROOT);
            if ("cooldown".equals(ct)) {
                long cd = Math.max(0L, c.optLong("sec", 0L));
                if (cd > 0L && t.lastTriggeredMs > 0L) {
                    long remSec = ((cd * 1000L) - (nowMs - t.lastTriggeredMs) + 999L) / 1000L;
                    if (remSec > 0L) return lctx.getString(R.string.trig_guard_cooldown_fmt, remSec);
                }
            } else if ("once_per_day".equals(ct)) {
                if (today.equals(t.lastTriggeredDate)) return lctx.getString(R.string.trig_guard_once_per_day);
            } else {
                stateConds.add(c);
            }
        }
        if (stateConds.isEmpty()) return null;
        boolean orMode = "or".equalsIgnoreCase(t.conditionMode);
        if (orMode) {
            List<String> reasons = new ArrayList<>();
            for (JSONObject c : stateConds) {
                String r = evaluateSingleCondition(ctx, t, c, nowMs);
                if (r == null) return null; // OR: at least one condition passed!
                reasons.add(r);
            }
            return lctx.getString(R.string.trig_guard_or_unmet_fmt, String.join(", ", reasons));
        } else {
            for (JSONObject c : stateConds) {
                String r = evaluateSingleCondition(ctx, t, c, nowMs);
                if (r != null) return r; // AND: first failing condition blocks
            }
            return null;
        }
    }

    public static boolean passesGuards(Context ctx, Trigger t, long nowMs) {
        return getGuardBlockReason(ctx, t, nowMs) == null;
    }

    private static void launchRoutineForTrigger(Context ctx, Trigger t, JSONObject eventPayload) {
        try {
            JSONObject args = new JSONObject();
            args.put("trigger_id", t.id);
            args.put("trigger_type", t.getEffectiveType());
            if (eventPayload != null) {
                args.put("event", eventPayload);
                if (TYPE_NOTIFICATION.equals(t.getEffectiveType())) {
                    args.put("notification", eventPayload);
                }
            }
            Intent svc = new Intent(ctx, McpBridgeService.class);
            svc.setAction(McpBridgeService.ACTION_RUN_AUTOMATION);
            svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_ID, t.automationId);
            svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_ARGS, args.toString());
            svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_SOURCE, "trigger:" + t.getEffectiveType());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(svc);
            } else {
                ctx.startService(svc);
            }
        } catch (Throwable ignored) {
        }
    }

    public static synchronized int dispatchTriggers(
            Context ctx, String triggerType, TriggerMatcher matcher, JSONObject eventPayload) {
        if (ctx == null || triggerType == null) return 0;
        String normType = normalizeType(triggerType);
        List<Trigger> all = list(ctx);
        if (all.isEmpty()) return 0;
        long now = System.currentTimeMillis();
        String today = todayDateStr(now);
        boolean changed = false;
        List<Trigger> toFire = new ArrayList<>();
        for (Trigger t : all) {
            if (!t.enabled || t.automationId == null || t.automationId.isEmpty()) continue;
            JSONArray effTriggers = t.getEffectiveTriggers();
            boolean anyMatched = false;
            for (int i = 0; i < effTriggers.length(); i++) {
                JSONObject item = effTriggers.optJSONObject(i);
                if (item == null) continue;
                String itemType = normalizeType(item.optString("type", TYPE_NOTIFICATION));
                if (!normType.equals(itemType)) continue;
                if (matcher == null) {
                    anyMatched = true;
                    break;
                }
                Trigger view = new Trigger();
                view.id = t.id;
                view.name = t.name;
                view.triggerType = itemType;
                JSONObject iCfg = item.optJSONObject("config");
                view.config = iCfg != null ? iCfg : new JSONObject();
                if (TYPE_NOTIFICATION.equals(itemType)) {
                    view.packageName = view.config.optString("package_name", t.packageName);
                    view.titleFilter = view.config.optString("title", t.titleFilter);
                    view.textFilter = view.config.optString("text", t.textFilter);
                }
                if (matcher.matches(view)) {
                    anyMatched = true;
                    break;
                }
            }
            if (!anyMatched) continue;
            String blockReason = getGuardBlockReason(ctx, t, now);
            if (blockReason != null) {
                String tLabel = (t.name != null && !t.name.isEmpty()) ? t.name : t.id;
                McpBridgeService.appendLog(ctx, "TRIGGER",
                        AppLanguage.wrap(ctx).getString(R.string.trig_log_guard_blocked_fmt, tLabel, normType, blockReason));
                continue;
            }
            AutomationStore.Routine targetRoutine = AutomationStore.getById(ctx, t.automationId);
            if (targetRoutine != null
                    && ScriptRunner.requiresScreenLease(targetRoutine.code, targetRoutine.displayMode)
                    && ScreenLeaseManager.getInstance().isHeld()) {
                String tLabel = (t.name != null && !t.name.isEmpty()) ? t.name : t.id;
                String holder = ScreenLeaseManager.getInstance().getHolderName();
                McpBridgeService.appendLog(ctx, "TRIGGER",
                        AppLanguage.wrap(ctx).getString(R.string.trig_log_skipped_busy_fmt, tLabel, normType)
                                + (!holder.isEmpty() ? (" (" + holder + ")") : ""));
                continue;
            }
            t.lastTriggeredMs = now;
            t.lastTriggeredDate = today;
            t.triggerCount++;
            if (t.oneShot) {
                t.enabled = false;
            }
            changed = true;
            toFire.add(t);
        }
        if (changed) {
            saveAll(ctx, all);
        }
        for (Trigger t : toFire) {
            logTriggerFired(ctx, t, eventPayload);
            launchRoutineForTrigger(ctx, t, eventPayload);
        }
        return toFire.size();
    }

    private static void logTriggerFired(Context ctx, Trigger t, JSONObject eventPayload) {
        String tLabel = (t.name != null && !t.name.isEmpty()) ? t.name : t.id;
        AutomationStore.Routine r = AutomationStore.getById(ctx, t.automationId);
        String rName = (r != null && r.name != null && !r.name.isEmpty()) ? r.name : t.automationId;
        String extra = "";
        if (eventPayload != null) {
            if (TYPE_NOTIFICATION.equals(t.getEffectiveType())) {
                String pkg = eventPayload.optString("package", "");
                String title = eventPayload.optString("title", "");
                if (!pkg.isEmpty() || !title.isEmpty()) {
                    extra = " [" + pkg + (!title.isEmpty() ? (": " + title) : "") + "]";
                }
            } else {
                String ev = eventPayload.optString("event",
                        eventPayload.optString("action",
                                eventPayload.optString("ssid",
                                        eventPayload.optString("file", ""))));
                if (!ev.isEmpty()) {
                    extra = " [" + ev + "]";
                }
            }
        }
        McpBridgeService.appendLog(ctx, "TRIGGER",
                AppLanguage.wrap(ctx).getString(R.string.trig_log_fired_fmt, tLabel, t.getEffectiveType(), rName, t.triggerCount) + extra);
    }

    public static synchronized boolean fireById(Context ctx, String triggerId, JSONObject eventPayload, boolean ignoreGuards) {
        if (ctx == null || triggerId == null || triggerId.isEmpty()) return false;
        List<Trigger> all = list(ctx);
        long now = System.currentTimeMillis();
        String today = todayDateStr(now);
        for (Trigger t : all) {
            if (!triggerId.equals(t.id)) continue;
            if (!t.enabled || t.automationId == null || t.automationId.isEmpty()) return false;
            if (!ignoreGuards) {
                String blockReason = getGuardBlockReason(ctx, t, now);
                if (blockReason != null) {
                    String tLabel = (t.name != null && !t.name.isEmpty()) ? t.name : t.id;
                    McpBridgeService.appendLog(ctx, "TRIGGER",
                            AppLanguage.wrap(ctx).getString(R.string.trig_log_guard_blocked_fmt, tLabel, t.getEffectiveType(), blockReason));
                    return false;
                }
                AutomationStore.Routine targetRoutine = AutomationStore.getById(ctx, t.automationId);
                if (targetRoutine != null
                        && ScriptRunner.requiresScreenLease(targetRoutine.code, targetRoutine.displayMode)
                        && ScreenLeaseManager.getInstance().isHeld()) {
                    String tLabel = (t.name != null && !t.name.isEmpty()) ? t.name : t.id;
                    String holder = ScreenLeaseManager.getInstance().getHolderName();
                    McpBridgeService.appendLog(ctx, "TRIGGER",
                            AppLanguage.wrap(ctx).getString(R.string.trig_log_skipped_busy_fmt, tLabel, t.getEffectiveType())
                                    + (!holder.isEmpty() ? (" (" + holder + ")") : ""));
                    return false;
                }
            }
            t.lastTriggeredMs = now;
            t.lastTriggeredDate = today;
            t.triggerCount++;
            if (t.oneShot) {
                t.enabled = false;
            }
            saveAll(ctx, all);
            logTriggerFired(ctx, t, eventPayload);
            launchRoutineForTrigger(ctx, t, eventPayload);
            return true;
        }
        return false;
    }

    public static synchronized void onNotificationPosted(Context ctx, JSONObject notifJson) {
        if (ctx == null || notifJson == null) return;
        dispatchTriggers(ctx, TYPE_NOTIFICATION, t -> {
            JSONObject cfg = t.getConfig();
            boolean useRegex = cfg.optBoolean("use_regex", false);
            boolean matchOr = "or".equalsIgnoreCase(cfg.optString("match_mode", "and"));
            return McpNotificationListenerService.matchesNotification(
                    notifJson,
                    t.packageName,
                    t.titleFilter,
                    t.textFilter,
                    useRegex,
                    matchOr);
        }, notifJson);
    }
}
