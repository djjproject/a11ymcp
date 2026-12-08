package com.djjproject.a11ymcp;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

public class McpNotificationListenerService extends NotificationListenerService {
    private static volatile McpNotificationListenerService instance;

    public static McpNotificationListenerService getInstance() {
        return instance;
    }

    public static boolean isRunning() {
        return instance != null;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
    }

    @Override
    public void onListenerDisconnected() {
        if (instance == this) {
            instance = null;
        }
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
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
            Notification n = sbn.getNotification();
            Bundle extras = n != null ? n.extras : null;
            JSONObject obj = new JSONObject();
            obj.put("key", sbn.getKey() != null ? sbn.getKey() : "");
            obj.put("package", pkg);
            obj.put("post_time", sbn.getPostTime());
            obj.put("title", charSeq(extras, Notification.EXTRA_TITLE));
            obj.put("text", charSeq(extras, Notification.EXTRA_TEXT));
            obj.put("big_text", charSeq(extras, Notification.EXTRA_BIG_TEXT));
            obj.put("sub_text", charSeq(extras, Notification.EXTRA_SUB_TEXT));
            obj.put("category", n != null && n.category != null ? n.category : "");
            obj.put("is_ongoing", sbn.isOngoing());
            obj.put("is_clearable", sbn.isClearable());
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
            arr.put(obj);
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
