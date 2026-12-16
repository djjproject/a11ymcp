package com.djjproject.a11ymcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import org.json.JSONObject;

/**
 * Receives 6-digit Wireless Debugging pairing code from an inline notification
 * RemoteInput so the user does not have to leave the Developer Options dialog.
 */
public class WadbPairReceiver extends BroadcastReceiver {
    public static final String ACTION_SUBMIT_CODE = "com.djjproject.a11ymcp.WADB_PAIR_CODE";
    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_PORT = "port";
    public static final String KEY_REMOTE_INPUT = "wadb_pairing_code";
    private static final String CHANNEL_ID = "a11ymcp_wadb";
    private static final int NOTIF_ID = 1010;

    public static void postPairingNotification(Context ctx, String host, int port) {
        if (ctx == null) return;
        ensureChannel(ctx);
        RemoteInput remoteInput = new RemoteInput.Builder(KEY_REMOTE_INPUT)
                .setLabel("6자리 페어링 코드 입력")
                .build();

        Intent intent = new Intent(ctx, WadbPairReceiver.class);
        intent.setAction(ACTION_SUBMIT_CODE);
        intent.putExtra(EXTRA_HOST, host);
        intent.putExtra(EXTRA_PORT, port);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 201, intent, flags);

        Notification.Action action = new Notification.Action.Builder(
                android.R.drawable.ic_menu_send, "코드 입력", pi)
                .addRemoteInput(remoteInput)
                .build();

        Notification notif = new Notification.Builder(ctx, CHANNEL_ID)
                .setContentTitle("무선 디버깅 페어링 포트 감지됨 (:" + port + ")")
                .setContentText("화면에 표시된 6자리 페어링 코드를 여기에 입력하세요.")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .addAction(action)
                .setAutoCancel(true)
                .build();

        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIF_ID, notif);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_SUBMIT_CODE.equals(intent.getAction())) return;
        Bundle results = RemoteInput.getResultsFromIntent(intent);
        if (results == null) return;
        CharSequence cs = results.getCharSequence(KEY_REMOTE_INPUT);
        String code = cs != null ? cs.toString().trim() : "";
        String host = intent.getStringExtra(EXTRA_HOST);
        if (host == null || host.isEmpty()) host = "127.0.0.1";
        int port = intent.getIntExtra(EXTRA_PORT, 0);
        if (code.isEmpty() || port <= 0) return;

        final PendingResult pr = goAsync();
        final Context appCtx = context.getApplicationContext();
        final String finalHost = host;
        new Thread(() -> {
            try {
                JSONObject res = WadbClient.pair(appCtx, finalHost, port, code);
                boolean ok = res.optBoolean("ok", false);
                postResultNotification(appCtx, ok, res.optString("error", ""));
                if (ok) {
                    WadbWatchdog.getInstance().start(appCtx);
                }
            } finally {
                pr.finish();
            }
        }, "wadb-pair").start();
    }

    private static void postResultNotification(Context ctx, boolean ok, String err) {
        ensureChannel(ctx);
        Notification notif = new Notification.Builder(ctx, CHANNEL_ID)
                .setContentTitle(ok ? "무선 디버깅 페어링 성공" : "무선 디버깅 페어링 실패")
                .setContentText(ok ? "내장 WADB 셸이 활성화되었습니다." : ("오류: " + err))
                .setSmallIcon(ok ? android.R.drawable.stat_sys_data_bluetooth : android.R.drawable.stat_notify_error)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIF_ID, notif);
        }
    }

    private static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "A11yMCP WADB 페어링", NotificationManager.IMPORTANCE_HIGH);
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }
}
