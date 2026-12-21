package com.djjproject.a11ymcp;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.RemoteInput;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

public class McpNotificationListenerService extends NotificationListenerService {
    public enum ListenerState {
        CONNECTED("connected"),
        GRANTED_UNBOUND("granted_unbound"),
        NOT_GRANTED("not_granted");

        public final String value;

        ListenerState(String value) {
            this.value = value;
        }
    }

    private static volatile McpNotificationListenerService instance;
    private static volatile boolean listenerConnected = false;
    private static final Object NOTIFY_LOCK = new Object();
    private static final java.util.concurrent.ExecutorService TRIGGER_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "notif-trigger-worker"));
    private static volatile StatusBarNotification lastPostedSbn = null;
    private static volatile long postSeq = 0L;

    public static McpNotificationListenerService getInstance() {
        return instance;
    }

    public static boolean isRunning() {
        return listenerConnected && instance != null;
    }

    public static boolean isGranted(Context ctx) {
        if (ctx == null) return false;
        ComponentName cn = new ComponentName(ctx.getApplicationContext(), McpNotificationListenerService.class);
        if (Build.VERSION.SDK_INT >= 27) {
            try {
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    return nm.isNotificationListenerAccessGranted(cn);
                }
            } catch (Throwable ignored) {
            }
        }
        String flat = Settings.Secure.getString(
                ctx.getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(cn.flattenToString());
    }

    public static ListenerState getListenerState(Context ctx) {
        if (!isGranted(ctx)) {
            return ListenerState.NOT_GRANTED;
        }
        return (listenerConnected && instance != null)
                ? ListenerState.CONNECTED
                : ListenerState.GRANTED_UNBOUND;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
        listenerConnected = true;
    }

    @Override
    public void onListenerDisconnected() {
        listenerConnected = false;
        if (instance == this) {
            instance = null;
        }
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        listenerConnected = false;
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        super.onNotificationPosted(sbn);
        if (sbn != null) {
            WebhookDispatcher.enqueueNotification(this, sbn);
            try {
                final JSONObject notifJson = sbnToJson(sbn);
                final Context appCtx = getApplicationContext();
                TRIGGER_EXEC.execute(() -> {
                    try {
                        NotificationTriggerStore.onNotificationPosted(appCtx, notifJson);
                    } catch (Throwable ignored) {
                    }
                });
            } catch (Throwable ignored) {
            }
            synchronized (NOTIFY_LOCK) {
                lastPostedSbn = sbn;
                postSeq++;
                NOTIFY_LOCK.notifyAll();
            }
        }
    }

    private JSONObject sbnToJson(StatusBarNotification sbn) throws Exception {
        String pkg = sbn.getPackageName() != null ? sbn.getPackageName() : "";
        Notification n = sbn.getNotification();
        Bundle extras = n != null ? n.extras : null;
        JSONObject obj = new JSONObject();
        obj.put("key", sbn.getKey() != null ? sbn.getKey() : "");
        obj.put("id", sbn.getId());
        obj.put("tag", sbn.getTag() != null ? sbn.getTag() : "");
        obj.put("package", pkg);
        obj.put("post_time", sbn.getPostTime());
        obj.put("title", charSeq(extras, Notification.EXTRA_TITLE));
        obj.put("text", charSeq(extras, Notification.EXTRA_TEXT));
        obj.put("big_text", charSeq(extras, Notification.EXTRA_BIG_TEXT));
        obj.put("sub_text", charSeq(extras, Notification.EXTRA_SUB_TEXT));
        obj.put("summary_text", charSeq(extras, Notification.EXTRA_SUMMARY_TEXT));
        obj.put("conversation_title", charSeq(extras, Notification.EXTRA_CONVERSATION_TITLE));
        obj.put("ticker_text", n != null && n.tickerText != null ? n.tickerText.toString() : "");
        obj.put("category", n != null && n.category != null ? n.category : "");
        obj.put("is_ongoing", sbn.isOngoing());
        obj.put("is_clearable", sbn.isClearable());
        obj.put("has_content_intent", n != null && n.contentIntent != null);
        JSONArray actionsArr = new JSONArray();
        if (n != null && n.actions != null) {
            for (int i = 0; i < n.actions.length; i++) {
                Notification.Action a = n.actions[i];
                if (a == null) continue;
                JSONObject ao = new JSONObject();
                ao.put("index", i);
                ao.put("title", a.title != null ? a.title.toString() : "");
                RemoteInput[] ris = a.getRemoteInputs();
                ao.put("has_remote_input", ris != null && ris.length > 0);
                actionsArr.put(ao);
            }
        }
        obj.put("actions", actionsArr);
        return obj;
    }

    private static boolean matchesField(String value, String filter, boolean useRegex) {
        if (filter == null || filter.isEmpty()) return true;
        String val = value != null ? value : "";
        boolean regexMode = useRegex;
        String patternStr = filter;
        if (!regexMode && patternStr.length() >= 2 && patternStr.startsWith("/") && patternStr.endsWith("/")) {
            regexMode = true;
            patternStr = patternStr.substring(1, patternStr.length() - 1);
        } else if (!regexMode && patternStr.regionMatches(true, 0, "regex:", 0, 6)) {
            regexMode = true;
            patternStr = patternStr.substring(6);
        }
        if (regexMode) {
            if (patternStr.isEmpty()) return true;
            try {
                java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                        patternStr,
                        java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);
                return p.matcher(val).find();
            } catch (java.util.regex.PatternSyntaxException e) {
                return false;
            }
        }
        return val.toLowerCase(java.util.Locale.ROOT)
                .contains(patternStr.toLowerCase(java.util.Locale.ROOT));
    }

    static boolean matchesNotification(
            JSONObject obj, String pkgFilter, String titleFilter, String textFilter) {
        return matchesNotification(obj, pkgFilter, titleFilter, textFilter, false);
    }

    static boolean matchesNotification(
            JSONObject obj, String pkgFilter, String titleFilter, String textFilter, boolean useRegex) {
        return matchesNotification(obj, pkgFilter, titleFilter, textFilter, useRegex, false);
    }

    static boolean matchesNotification(
            JSONObject obj, String pkgFilter, String titleFilter, String textFilter, boolean useRegex, boolean matchOr) {
        if (obj == null) return false;
        String pkg = pkgFilter != null ? pkgFilter.trim() : "";
        String tFilter = titleFilter != null ? titleFilter.trim() : "";
        String xFilter = textFilter != null ? textFilter.trim() : "";
        if (!pkg.isEmpty() && !pkg.equals(obj.optString("package", ""))) {
            return false;
        }
        boolean hasT = !tFilter.isEmpty();
        boolean hasX = !xFilter.isEmpty();
        if (!hasT && !hasX) return true;
        String title = obj.optString("title", "");
        String text = obj.optString("text", "");
        String big = obj.optString("big_text", "");
        boolean tOk = !hasT || matchesField(title, tFilter, useRegex);
        boolean xOk = !hasX || (matchesField(title, xFilter, useRegex)
                || matchesField(text, xFilter, useRegex)
                || matchesField(big, xFilter, useRegex));
        if (matchOr && hasT && hasX) {
            return tOk || xOk;
        }
        return tOk && xOk;
    }

    public JSONObject waitForNotification(
            String packageFilter,
            String textFilter,
            String titleFilter,
            long timeoutMs,
            boolean includeExisting) throws Exception {
        String pkg = packageFilter != null ? packageFilter.trim() : "";
        String txt = textFilter != null ? textFilter.trim().toLowerCase(java.util.Locale.ROOT) : "";
        String ttl = titleFilter != null ? titleFilter.trim().toLowerCase(java.util.Locale.ROOT) : "";
        long clampedTimeout = Math.max(500L, Math.min(300_000L, timeoutMs > 0 ? timeoutMs : 10_000L));

        if (includeExisting) {
            JSONArray active = getActiveNotificationsJson(pkg, 50);
            for (int i = 0; i < active.length(); i++) {
                JSONObject item = active.optJSONObject(i);
                if (matchesNotification(item, pkg, ttl, txt)) {
                    JSONObject res = new JSONObject();
                    res.put("found", true);
                    res.put("matched_existing", true);
                    res.put("notification", item);
                    return res;
                }
            }
        }

        long deadline = System.currentTimeMillis() + clampedTimeout;
        synchronized (NOTIFY_LOCK) {
            long seenSeq = postSeq;
            while (true) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0L) {
                    break;
                }
                NOTIFY_LOCK.wait(remaining);
                if (postSeq != seenSeq) {
                    seenSeq = postSeq;
                    StatusBarNotification sbn = lastPostedSbn;
                    if (sbn != null) {
                        JSONObject item = sbnToJson(sbn);
                        if (matchesNotification(item, pkg, ttl, txt)) {
                            JSONObject res = new JSONObject();
                            res.put("found", true);
                            res.put("matched_existing", false);
                            res.put("notification", item);
                            return res;
                        }
                    }
                }
            }
        }

        JSONObject res = new JSONObject();
        res.put("found", false);
        res.put("timeout_ms", clampedTimeout);
        return res;
    }

    public JSONObject clickNotification(String key, boolean dismiss) throws Exception {
        JSONObject out = new JSONObject();
        if (key == null || key.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "key_required");
            return out;
        }
        StatusBarNotification[] list = getActiveNotifications();
        StatusBarNotification target = null;
        if (list != null) {
            for (StatusBarNotification sbn : list) {
                if (sbn != null && key.equals(sbn.getKey())) {
                    target = sbn;
                    break;
                }
            }
        }
        if (target == null) {
            out.put("ok", false);
            out.put("error", "notification_not_found");
            return out;
        }
        Notification n = target.getNotification();
        if (n == null || n.contentIntent == null) {
            out.put("ok", false);
            out.put("error", "notification_has_no_content_intent");
            return out;
        }
        if (Build.VERSION.SDK_INT >= 34) {
            android.app.ActivityOptions opts = android.app.ActivityOptions.makeBasic();
            opts.setPendingIntentBackgroundActivityStartMode(
                    android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            n.contentIntent.send(this, 0, null, null, null, null, opts.toBundle());
        } else {
            n.contentIntent.send();
        }
        boolean dismissed = false;
        if (dismiss && target.isClearable()) {
            cancelNotification(key);
            dismissed = true;
        }
        out.put("ok", true);
        out.put("key", key);
        out.put("package", target.getPackageName() != null ? target.getPackageName() : "");
        out.put("dismissed", dismissed);
        return out;
    }

    public JSONArray getActiveNotificationsJson(String packageFilter, int limit) throws Exception {
        StatusBarNotification[] list = getActiveNotifications();
        JSONArray arr = new JSONArray();
        if (list == null) {
            return arr;
        }
        Arrays.sort(list, (a, b) -> Long.compare(b.getPostTime(), a.getPostTime()));
        String pkgFilter = packageFilter != null ? packageFilter.trim() : "";
        int maxItems = limit > 0 ? limit : 50;

        for (StatusBarNotification sbn : list) {
            if (arr.length() >= maxItems) {
                break;
            }
            String pkg = sbn.getPackageName() != null ? sbn.getPackageName() : "";
            if (!pkgFilter.isEmpty() && !pkg.equals(pkgFilter)) {
                continue;
            }
            arr.put(sbnToJson(sbn));
        }
        return arr;
    }

    public JSONObject performNotificationAction(String key, int actionIndex, String actionTitle, String replyText) throws Exception {
        JSONObject res = new JSONObject();
        if (key == null || key.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "key is required");
            return res;
        }
        StatusBarNotification[] list = getActiveNotifications();
        if (list == null) {
            res.put("ok", false);
            res.put("error", "No active notifications");
            return res;
        }
        StatusBarNotification targetSbn = null;
        for (StatusBarNotification sbn : list) {
            if (key.equals(sbn.getKey())) {
                targetSbn = sbn;
                break;
            }
        }
        if (targetSbn == null || targetSbn.getNotification() == null) {
            res.put("ok", false);
            res.put("error", "Notification not found for key");
            return res;
        }
        Notification.Action[] actions = targetSbn.getNotification().actions;
        if (actions == null || actions.length == 0) {
            res.put("ok", false);
            res.put("error", "Notification has no actions");
            return res;
        }
        Notification.Action chosen = null;
        String titleFilter = actionTitle != null ? actionTitle.trim() : "";
        if (!titleFilter.isEmpty()) {
            for (Notification.Action a : actions) {
                if (a != null && a.title != null && a.title.toString().contains(titleFilter)) {
                    chosen = a;
                    break;
                }
            }
        } else if (replyText != null && !replyText.isEmpty() && actionIndex < 0) {
            for (Notification.Action a : actions) {
                if (a != null && a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) {
                    chosen = a;
                    break;
                }
            }
        }
        if (chosen == null) {
            int idx = actionIndex >= 0 ? actionIndex : 0;
            if (idx < actions.length) {
                chosen = actions[idx];
            }
        }
        if (chosen == null || chosen.actionIntent == null) {
            res.put("ok", false);
            res.put("error", "Matching notification action not found");
            return res;
        }
        RemoteInput[] ris = chosen.getRemoteInputs();
        if (replyText != null && !replyText.isEmpty() && ris != null && ris.length > 0) {
            Intent fillIn = new Intent();
            Bundle bundle = new Bundle();
            for (RemoteInput ri : ris) {
                bundle.putCharSequence(ri.getResultKey(), replyText);
            }
            RemoteInput.addResultsToIntent(ris, fillIn, bundle);
            chosen.actionIntent.send(this, 0, fillIn);
            res.put("replied", true);
        } else {
            chosen.actionIntent.send();
            res.put("replied", false);
        }
        res.put("ok", true);
        res.put("action_title", chosen.title != null ? chosen.title.toString() : "");
        return res;
    }

    public JSONObject cancelNotificationByKey(String key, boolean cancelAll) throws Exception {
        JSONObject res = new JSONObject();
        if (cancelAll) {
            cancelAllNotifications();
            res.put("ok", true);
            res.put("canceled_all", true);
            return res;
        }
        if (key == null || key.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "key or all=true is required");
            return res;
        }
        cancelNotification(key.trim());
        res.put("ok", true);
        res.put("key", key.trim());
        return res;
    }

    private static String charSeq(Bundle extras, String key) {
        if (extras == null) return "";
        CharSequence cs = extras.getCharSequence(key);
        return cs != null ? cs.toString() : "";
    }
}
