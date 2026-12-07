package com.djjproject.a11ymcp;

import android.app.Notification;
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
            arr.put(obj);
        }
        return arr;
    }

    private static String charSeq(Bundle extras, String key) {
        if (extras == null) return "";
        CharSequence cs = extras.getCharSequence(key);
        return cs != null ? cs.toString() : "";
    }
}
