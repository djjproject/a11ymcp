package com.djjproject.a11ymcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;
import java.io.IOException;
import java.net.BindException;
import java.util.Collections;
import java.util.List;

public class McpBridgeService extends Service {
    public static final String ACTION_START = "com.djjproject.a11ymcp.START";
    public static final String ACTION_STOP = "com.djjproject.a11ymcp.STOP";
    public static final String ACTION_START_TSNET = "com.djjproject.a11ymcp.START_TSNET";
    public static final String ACTION_STOP_TSNET = "com.djjproject.a11ymcp.STOP_TSNET";
    public static final String ACTION_SYNC_WAKELOCK = "com.djjproject.a11ymcp.SYNC_WAKELOCK";
    public static final String EXTRA_HOSTNAME = "hostname";
    public static final String EXTRA_AUTH_KEY = "auth_key";
    public static final String EXTRA_USE_FUNNEL = "use_funnel";

    private static final String CHANNEL_ID = "a11y_mcp_bridge";
    private static final int NOTIF_ID = 1001;

    private static volatile McpHttpServer server;
    private static volatile String lastServerError = "";
    private PowerManager.WakeLock screenOffWakeLock;

    public static boolean isServerRunning() {
        return server != null && server.isRunning();
    }

    public static String getLastServerError() {
        return lastServerError != null ? lastServerError : "";
    }

    public static List<String> getRecentLogs() {
        return server != null ? server.getRecentLogs() : Collections.emptyList();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ShizukuBridge.setLiteDisabled(McpToolConfig.isLiteFlavor(this));
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            lastServerError = "";
            releaseScreenOffWakeLock();
            TsnetBridge.stop();
            if (server != null) server.stop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_SYNC_WAKELOCK.equals(action)) {
            syncScreenOffWakeLock();
            return START_STICKY;
        }
        if (ACTION_STOP_TSNET.equals(action)) {
            TsnetBridge.stop();
            return START_STICKY;
        }

        ensureForeground();
        syncScreenOffWakeLock();
        if (!ensureHttpServer()) {
            if (!TsnetBridge.getStatus().running) {
                stopForeground(true);
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        if (ACTION_START_TSNET.equals(action) && intent != null) {
            String host = intent.getStringExtra(EXTRA_HOSTNAME);
            String key = intent.getStringExtra(EXTRA_AUTH_KEY);
            boolean funnel = intent.getBooleanExtra(EXTRA_USE_FUNNEL, true);
            TsnetBridge.start(this, host != null && !host.isEmpty() ? host : "a11y-mcp", key, funnel);
        }
        return START_STICKY;
    }

    private void ensureForeground() {
        createChannel();
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification notif = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("A11y MCP + Tailscale Bridge 실행 중")
                .setContentText("127.0.0.1:" + McpHttpServer.DEFAULT_PORT + " (OTP 인증 보호)")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        startForeground(NOTIF_ID, notif);
    }

    private boolean ensureHttpServer() {
        if (server == null) {
            server = new McpHttpServer(this, McpHttpServer.DEFAULT_PORT);
        }
        if (!server.isRunning()) {
            try {
                server.start();
                lastServerError = "";
                return true;
            } catch (BindException e) {
                lastServerError = "포트 " + McpHttpServer.DEFAULT_PORT
                        + " 충돌 — 이미 사용 중입니다 (다른 A11yMCP 버전 서버를 먼저 중지하세요)";
                showErrorToast(lastServerError);
                return false;
            } catch (IOException e) {
                String msg = e.getMessage();
                lastServerError = "MCP 서버 시작 실패: "
                        + (msg != null && !msg.isEmpty() ? msg : e.getClass().getSimpleName());
                showErrorToast(lastServerError);
                return false;
            }
        }
        lastServerError = "";
        return true;
    }

    private void showErrorToast(String msg) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show());
    }

    private void syncScreenOffWakeLock() {
        boolean want = !McpToolConfig.isLiteFlavor(this) && ShizukuBridge.isVdScreenOffRun(this);
        if (want) {
            acquireScreenOffWakeLock();
            if (ShizukuBridge.hasPermission()) {
                new Thread(() -> ShizukuBridge.execShell(
                        getApplicationContext(),
                        "dumpsys deviceidle whitelist +" + getPackageName() + " >/dev/null 2>&1 || true"),
                        "a11ymcp-doze-wl").start();
            }
        } else {
            releaseScreenOffWakeLock();
        }
    }

    private void acquireScreenOffWakeLock() {
        try {
            if (screenOffWakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    screenOffWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "a11ymcp:screen_off_vd");
                    screenOffWakeLock.setReferenceCounted(false);
                }
            }
            if (screenOffWakeLock != null && !screenOffWakeLock.isHeld()) {
                screenOffWakeLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseScreenOffWakeLock() {
        try {
            if (screenOffWakeLock != null && screenOffWakeLock.isHeld()) {
                screenOffWakeLock.release();
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        releaseScreenOffWakeLock();
        TsnetBridge.stop();
        if (server != null) {
            server.stop();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "A11y MCP Bridge", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }
}
