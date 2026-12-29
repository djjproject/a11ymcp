package com.djjproject.a11ymcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Lightweight Foreground Service (foregroundServiceType="microphone") that keeps
 * AudioRecord + LocalWhisperStt continuous VAD listening alive across all apps on Android 14+.
 */
public final class VoiceListenService extends Service {

    private static final String CHANNEL_ID = "a11ymcp_voice_listen";
    private static final int NOTIF_ID = 9301;
    public static final String ACTION_STOP = "com.djjproject.a11ymcp.ACTION_STOP_VOICE_LISTEN";

    public static void start(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        Intent i = new Intent(app, VoiceListenService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                app.startForegroundService(i);
            } else {
                app.startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void stop(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.getApplicationContext().stopService(new Intent(ctx.getApplicationContext(), VoiceListenService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            VoiceCommandManager.stopAll();
            stopSelf();
            return START_NOT_STICKY;
        }
        ensureChannel();
        Notification notif = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Throwable ignored) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Local Voice Listening", NotificationManager.IMPORTANCE_LOW);
                ch.setSound(null, null);
                ch.enableVibration(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        Intent stopIntent = new Intent(this, VoiceListenService.class);
        stopIntent.setAction(ACTION_STOP);
        int piFlags = Build.VERSION.SDK_INT >= 23
                ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent stopPi = PendingIntent.getService(this, 1, stopIntent, piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("A11yMCP 로컬 음성 상시 대기")
                .setContentText("Whisper VAD가 명령을 듣고 있습니다")
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(0, "중지", stopPi).build());
        return b.build();
    }
}
