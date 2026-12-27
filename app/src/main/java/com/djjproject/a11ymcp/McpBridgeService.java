package com.djjproject.a11ymcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.widget.Toast;
import java.io.IOException;
import java.net.BindException;
import java.net.Inet6Address;
import java.util.Collections;
import java.util.List;

public class McpBridgeService extends Service {
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    public static final String ACTION_START = "com.djjproject.a11ymcp.START";
    public static final String ACTION_STOP = "com.djjproject.a11ymcp.STOP";
    public static final String ACTION_START_TSNET = "com.djjproject.a11ymcp.START_TSNET";
    public static final String ACTION_STOP_TSNET = "com.djjproject.a11ymcp.STOP_TSNET";
    public static final String ACTION_SYNC_WAKELOCK = "com.djjproject.a11ymcp.SYNC_WAKELOCK";
    public static final String ACTION_RUN_AUTOMATION = "com.djjproject.a11ymcp.RUN_AUTOMATION";
    public static final String ACTION_RUN_SCHEDULED_TASK = "com.djjproject.a11ymcp.RUN_SCHEDULED_TASK";
    public static final String EXTRA_AUTOMATION_ID = "extra_automation_id";
    public static final String EXTRA_SCHEDULED_TASK_ID = "extra_scheduled_task_id";
    public static final String EXTRA_AUTOMATION_ARGS = "extra_automation_args";
    public static final String EXTRA_AUTOMATION_SOURCE = "extra_automation_source";
    public static final String EXTRA_MCP_PORT = "mcp_port";
    public static final String EXTRA_HOSTNAME = "hostname";
    public static final String EXTRA_AUTH_KEY = "auth_key";
    public static final String EXTRA_USE_FUNNEL = "use_funnel";

    private static final String TAG = "McpBridgeService";
    private static final String CHANNEL_ID = "a11y_mcp_bridge";
    private static final int NOTIF_ID = 1001;
    private static final int NOTIF_SHIZUKU_WARN_ID = 1002;
    private static final int NOTIF_DISCONNECT_ALERT_ID = 1003;
    private static final int NOTIF_RECOVER_ALERT_ID = 1004;
    private static final String ALERT_CHANNEL_ID = "a11ymcp_alerts";
    private static final String PREF_REMOTE_PAUSED = "remote_paused";
    private static final String PREF_DISCONNECT_ALERT = "disconnect_alert_enabled";
    private static final long HEALTH_CHECK_INTERVAL_MS = 15_000L;
    private static final long DISCONNECT_THRESHOLD_MS = 30_000L;

    private volatile long lastNotifRebindAttemptMs = 0L;
    private volatile long connectionLostSinceElapsed = 0L;
    private volatile boolean connectionLostAlerted = false;

    public static boolean isDisconnectAlertEnabled(Context ctx) {
        if (ctx == null) return true;
        return ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_DISCONNECT_ALERT, true);
    }

    public static void setDisconnectAlertEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_DISCONNECT_ALERT, enabled)
                .apply();
    }

    public static boolean isPaused(Context ctx) {
        if (ctx == null) return McpHttpServer.isPaused();
        boolean p = ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_REMOTE_PAUSED, false);
        McpHttpServer.setPaused(p);
        return p;
    }

    public static void setPaused(Context ctx, boolean paused) {
        if (ctx != null) {
            ctx.getApplicationContext()
                    .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_REMOTE_PAUSED, paused)
                    .apply();
        }
        McpHttpServer.setPaused(paused);
        if (paused) {
            ScriptRunner.stopCurrent("paused_by_user");
        }
        McpBridgeService svc = activeService;
        if (svc != null) {
            svc.mainHandler.post(svc::updateNotification);
        }
    }
    private static final long TSNET_RECONNECT_DEBOUNCE_MS = 2000L;
    private static final long TSNET_WATCHDOG_INTERVAL_MS = 60_000L;
    private static final String SVC_PREFS = "a11y_mcp_service";
    private static final String PREF_MCP_PORT = "mcp_port";
    private static final String PREF_SERVER_DESIRED = "server_desired";
    private static final String PREF_TSNET_DESIRED = "tsnet_desired";
    private static final String PREF_TSNET_HOST = "tsnet_host";
    private static final String PREF_TSNET_FUNNEL = "tsnet_funnel";

    private static volatile McpHttpServer server;
    private static volatile McpBridgeService activeService;
    private static volatile boolean isControlling = false;
    private static volatile String lastServerError = "";
    private PowerManager.WakeLock screenOffWakeLock;
    private WifiManager.WifiLock wifiLock;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final long CONTROL_NOTIF_TTL_MS = 5_000L;
    private static volatile String controllingClient = "";
    private final Runnable controlExpiryTask = () -> {
        isControlling = false;
        controllingClient = "";
        updateNotification();
    };
    private final java.util.concurrent.ExecutorService tsnetExec =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "tsnet-worker"));
    private final java.util.concurrent.ExecutorService watchdogExec =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "bridge-watchdog"));
    private volatile boolean tsnetDesired = false;
    private volatile String tsnetHost = "a11y-mcp";
    private volatile String tsnetKey = "";
    private volatile boolean tsnetFunnel = true;
    private volatile long tsnetLastStartMs = 0L;
    private volatile int tsnetUnhealthyCount = 0;
    private volatile String lastNetworkFingerprint = null;
    private ConnectivityManager.NetworkCallback networkCallback;
    private final Runnable tsnetReconnectTask = () -> {
        if (!tsnetDesired) return;
        final String host = tsnetHost;
        final String key = tsnetKey;
        final boolean funnel = tsnetFunnel;
        tsnetLastStartMs = System.currentTimeMillis();
        tsnetUnhealthyCount = 0;
        new Thread(() -> {
            if (!tsnetDesired) return;
            Log.i(TAG, "Network/VPN change detected; restarting tsnet (host=" + host + ", funnel=" + funnel + ")");
            TsnetBridge.start(getApplicationContext(), host, key, funnel);
        }, "tsnet-net-reconnect").start();
    };
    private final Runnable tsnetWatchdogTask = new Runnable() {
        @Override
        public void run() {
            if (!tsnetDesired) return;
            watchdogExec.execute(() -> {
                if (!tsnetDesired) return;
                try {
                    if (ShizukuBridge.getRemoteBinder() != null || ShizukuBridge.hasPermission()
                            || ShellBackendRegistry.get().hasPermission()) {
                        cancelShizukuDisconnectNotification();
                    }
                    if (!McpAccessibilityService.isRunning() && ShizukuBridge.hasPermission()) {
                        new Thread(() -> ShizukuBridge.ensureAccessibilityEnabled(getApplicationContext()),
                                "a11y-watchdog-restore").start();
                    }
                    if (!McpToolConfig.isLiteFlavor(McpBridgeService.this)
                            && ShizukuBridge.hasPermission()
                            && McpNotificationListenerService.getListenerState(McpBridgeService.this)
                                    == McpNotificationListenerService.ListenerState.GRANTED_UNBOUND) {
                        long nowMs = System.currentTimeMillis();
                        if (nowMs - lastNotifRebindAttemptMs >= 120_000L) {
                            lastNotifRebindAttemptMs = nowMs;
                            new Thread(() -> {
                                String comp = getPackageName() + "/.McpNotificationListenerService";
                                ShizukuBridge.execShell(getApplicationContext(),
                                        "cmd notification disallow_listener " + comp
                                                + " && sleep 0.5 && cmd notification allow_listener " + comp);
                            }, "notif-rebind-restore").start();
                        }
                    }
                    long elapsed = System.currentTimeMillis() - tsnetLastStartMs;
                    if (elapsed >= 30_000L) {
                        TsnetBridge.Status st = TsnetBridge.getStatus();
                        boolean hasErr = st.error != null && !st.error.trim().isEmpty();
                        boolean healthy = st.running && "Running".equalsIgnoreCase(st.state) && !hasErr;
                        boolean needsLogin = st.running && "NeedsLogin".equalsIgnoreCase(st.state);
                        if (healthy || needsLogin) {
                            tsnetUnhealthyCount = 0;
                        } else {
                            tsnetUnhealthyCount++;
                            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                            boolean hasNet = cm != null && cm.getActiveNetwork() != null;
                            if (hasNet && tsnetUnhealthyCount >= 2) {
                                tsnetUnhealthyCount = 0;
                                tsnetLastStartMs = System.currentTimeMillis();
                                final String host = tsnetHost;
                                final String key = tsnetKey;
                                final boolean funnel = tsnetFunnel;
                                new Thread(() -> {
                                    if (!tsnetDesired) return;
                                    Log.w(TAG, "Watchdog: tsnet unhealthy (running=" + st.running
                                            + ", state=" + st.state + ", err=" + st.error + "); restarting");
                                    TsnetBridge.start(getApplicationContext(), host, key, funnel);
                                }, "tsnet-watchdog-restart").start();
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            });
            if (tsnetDesired) {
                mainHandler.postDelayed(this, TSNET_WATCHDOG_INTERVAL_MS);
            }
        }
    };

    public static boolean isServerRunning() {
        return server != null && server.isRunning();
    }

    // Zero means allowed. Keep local service defaults unavailable even when no process is listening.
    static int portErrorRes(int port) {
        if (port < 1024 || port > 65535) return R.string.mcp_port_invalid;
        return switch (port) {
            // Databases, caches and search
            case 1433, 1521, 3306, 5432, 5984, 6379, 9200, 9300, 11211, 27017,
                 // Web servers, development tools and proxies
                 1080, 3000, 3128, 5000, 5173, 8000, 8008, 8080, 8081, 8443, 8888, 9000, 9090,
                 // Remote access, ADB, containers, orchestration and messaging
                 2049, 2181, 2375, 2376, 2379, 2380, 3389, 5037, 5555, 5671, 5672, 5900,
                 6443, 9092, 15672 -> R.string.mcp_port_common;
            default -> 0;
        };
    }

    static int getServerPort(Context ctx) {
        McpHttpServer current = server;
        if (current != null && current.isRunning()) return current.getPort();
        int saved = ctx.getSharedPreferences(SVC_PREFS, MODE_PRIVATE)
                .getInt(PREF_MCP_PORT, McpHttpServer.DEFAULT_PORT);
        return portErrorRes(saved) == 0 ? saved : McpHttpServer.DEFAULT_PORT;
    }

    static String localBaseUrl(Context ctx) {
        return "http://127.0.0.1:" + getServerPort(ctx);
    }

    public static String getLastServerError() {
        return lastServerError != null ? lastServerError : "";
    }

    public static List<String> getRecentLogs(Context ctx) {
        if (server != null) return server.getRecentLogs();
        return McpHttpServer.readTailFromDisk(ctx, 200);
    }

    public static List<String> getSchedLogs(Context ctx) {
        return McpHttpServer.getTagLogs(ctx != null ? ctx.getApplicationContext() : null, "SCHED");
    }

    public static List<String> getTriggerLogs(Context ctx) {
        return McpHttpServer.getTagLogs(ctx != null ? ctx.getApplicationContext() : null, "TRIGGER");
    }

    public static void clearLogs(Context ctx) {
        clearLogs(ctx, 0);
    }

    public static void clearLogs(Context ctx, int filterMode) {
        if ((filterMode == 0 || filterMode == 1) && server != null) {
            server.clearMemoryLogs();
        }
        McpHttpServer.clearDiskLogsForFilter(ctx, filterMode);
    }

    public static void appendLog(Context ctx, String tag, String msg) {
        try {
            String line = McpHttpServer.appendExternalLog(ctx != null ? ctx.getApplicationContext() : null, tag, msg);
            McpHttpServer srv = server;
            if (srv != null) {
                srv.appendMemoryLine(line);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean isLiteFlavor = McpToolConfig.isLiteFlavor(this);
        ShizukuBridge.setLiteDisabled(isLiteFlavor);
        ShellBackendRegistry.setLiteMode(isLiteFlavor);
        McpHttpServer.setPaused(isPaused(this));
        if (WadbClient.isPaired(this)) {
            WadbWatchdog.getInstance().start(this);
        }
        ScheduledTaskScheduler.syncAll(this);
        EventTriggerEngine.start(getApplicationContext());
        BackgroundMuteManager.getInstance().restoreAllIfVdClosed(this);
        ShizukuBridge.setShellListener(new ShizukuBridge.ShellListener() {
            @Override
            public void onShizukuConnected() {
                cancelShizukuDisconnectNotification();
                BackgroundMuteManager.getInstance().restoreAllIfVdClosed(McpBridgeService.this);
            }

            @Override
            public void onShizukuDisconnected() {
                if (!ShizukuBridge.isEverConnected() || McpToolConfig.isLiteFlavor(McpBridgeService.this)) {
                    return;
                }
                new Thread(() -> {
                    boolean recovered = ShellBackendRegistry.get().ensureBoundBeforeAction(
                            getApplicationContext(), 2500L);
                    if (recovered || ShellBackendRegistry.get().hasPermission()) {
                        cancelShizukuDisconnectNotification();
                    } else {
                        postShizukuDisconnectNotification();
                    }
                }, "shizuku-reconnect").start();
            }
        });
        if (ShizukuBridge.getRemoteBinder() != null || ShizukuBridge.hasPermission()
                || ShellBackendRegistry.get().hasPermission()) {
            cancelShizukuDisconnectNotification();
        }
        if (!McpAccessibilityService.isRunning() && ShizukuBridge.hasPermission()) {
            new Thread(() -> ShizukuBridge.ensureAccessibilityEnabled(getApplicationContext()),
                    "a11y-start-restore").start();
        }
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_RUN_SCHEDULED_TASK.equals(action) && intent != null) {
            activeService = this;
            ensureForeground();
            ensureHttpServer(getServerPort(this));
            final String taskId = intent.getStringExtra(EXTRA_SCHEDULED_TASK_ID);
            if (taskId != null && !taskId.trim().isEmpty()) {
                new Thread(() -> {
                    try {
                        ScheduledTaskExecutor.runTaskById(getApplicationContext(), taskId.trim(), false);
                    } catch (Throwable t) {
                        Log.w(TAG, "Scheduled task run error: " + t.getMessage());
                    }
                }, "sched-task-exec").start();
            }
            return START_STICKY;
        }
        if (ACTION_RUN_AUTOMATION.equals(action) && intent != null) {
            activeService = this;
            ensureForeground();
            final String autoId = intent.getStringExtra(EXTRA_AUTOMATION_ID);
            final String rawArgs = intent.getStringExtra(EXTRA_AUTOMATION_ARGS);
            final String rawSource = intent.getStringExtra(EXTRA_AUTOMATION_SOURCE);
            final String srcInitial = (rawSource != null && !rawSource.isEmpty()) ? rawSource : "user";
            if (!ensureHttpServer(getServerPort(this))) {
                if ("user".equals(srcInitial)) {
                    showErrorToast(getString(R.string.bridge_start_local_server_failed));
                }
                return START_STICKY;
            }
            if (autoId != null && !autoId.trim().isEmpty()) {
                new Thread(() -> {
                    PowerManager.WakeLock wl = null;
                    try {
                        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                        if (pm != null) {
                            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "a11ymcp:auto_routine");
                            wl.acquire(310_000L);
                        }
                        org.json.JSONObject parsedArgs = null;
                        if (rawArgs != null && !rawArgs.isEmpty()) {
                            try { parsedArgs = new org.json.JSONObject(rawArgs); } catch (Throwable ignored) {}
                        }
                        String src = srcInitial;
                        org.json.JSONObject out = AutomationStore.runById(getApplicationContext(), autoId.trim(), parsedArgs, src);
                        boolean ok = out != null && out.optBoolean("ok", false);
                        long dur = out != null ? out.optLong("duration_ms", 0L) : 0L;
                        String err = out != null ? out.optString("error", "") : "";
                        if (src.startsWith("trigger:")) {
                            AutomationStore.Routine r = AutomationStore.getById(getApplicationContext(), autoId.trim());
                            String rName = (r != null && r.name != null && !r.name.isEmpty()) ? r.name : autoId.trim();
                            String durSec = String.format(java.util.Locale.US, "%.1f", dur / 1000.0);
                            appendLog(getApplicationContext(), "TRIGGER",
                                    getString(ok ? R.string.bridge_log_trigger_done_fmt : R.string.bridge_log_trigger_failed_fmt, rName, src, durSec)
                                            + (!ok && !err.isEmpty() ? (" — " + err) : ""));
                        } else if ("user".equals(src) && !ok) {
                            AutomationStore.Routine r = AutomationStore.getById(getApplicationContext(), autoId.trim());
                            String rName = (r != null && r.name != null && !r.name.isEmpty()) ? r.name : autoId.trim();
                            String reason = "paused".equals(err)
                                    ? getString(R.string.bridge_paused_guidance)
                                    : (!err.isEmpty() ? err : getString(R.string.bridge_unknown_error));
                            showErrorToast(getString(R.string.bridge_routine_failed_fmt, rName, reason));
                        }
                    } catch (Throwable t) {
                        if (srcInitial.startsWith("trigger:")) {
                            appendLog(getApplicationContext(), "TRIGGER", getString(R.string.bridge_log_trigger_err_fmt, autoId, String.valueOf(t.getMessage())));
                        } else if ("user".equals(srcInitial)) {
                            showErrorToast(getString(R.string.bridge_routine_error_fmt, t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
                        }
                        Log.w(TAG, "Automation run error: " + t.getMessage());
                    } finally {
                        if (wl != null && wl.isHeld()) {
                            try { wl.release(); } catch (Throwable ignored) {}
                        }
                    }
                }, "auto-routine-run").start();
            }
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            lastServerError = "";
            tsnetDesired = false;
            isControlling = false;
            mainHandler.removeCallbacks(controlExpiryTask);
            saveServerDesired(false);
            saveTsnetPrefs(false, tsnetHost, tsnetFunnel);
            mainHandler.removeCallbacks(tsnetReconnectTask);
            mainHandler.removeCallbacks(tsnetWatchdogTask);
            unregisterNetworkCallback();
            releaseScreenOffWakeLock();
            releaseWifiLock();
            tsnetExec.execute(TsnetBridge::stop);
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
            tsnetDesired = false;
            saveServerDesired(false);
            saveTsnetPrefs(false, tsnetHost, tsnetFunnel);
            mainHandler.removeCallbacks(tsnetReconnectTask);
            mainHandler.removeCallbacks(tsnetWatchdogTask);
            unregisterNetworkCallback();
            releaseWifiLock();
            syncScreenOffWakeLock();
            tsnetExec.execute(TsnetBridge::stop);
            return START_STICKY;
        }

        activeService = this;
        ensureForeground();
        int port = getServerPort(this);
        if (ACTION_START.equals(action) && intent != null) {
            port = intent.getIntExtra(EXTRA_MCP_PORT, port);
        }
        if (!ensureHttpServer(port)) {
            if (!TsnetBridge.getStatus().running) {
                stopForeground(true);
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        saveServerDesired(true);

        if (ACTION_START_TSNET.equals(action) && intent != null) {
            String host = intent.getStringExtra(EXTRA_HOSTNAME);
            String key = intent.getStringExtra(EXTRA_AUTH_KEY);
            boolean funnel = intent.getBooleanExtra(EXTRA_USE_FUNNEL, true);
            tsnetHost = (host != null && !host.isEmpty()) ? host : "a11y-mcp";
            tsnetKey = key != null ? key : "";
            tsnetFunnel = funnel;
            tsnetDesired = true;
            tsnetLastStartMs = System.currentTimeMillis();
            tsnetUnhealthyCount = 0;
            saveTsnetPrefs(true, tsnetHost, tsnetFunnel);
            lastNetworkFingerprint = computeCurrentNetworkFingerprint();
            registerNetworkCallback();
            startWatchdog();
            final String h = tsnetHost;
            final String k = tsnetKey;
            final boolean f = tsnetFunnel;
            tsnetExec.execute(() -> {
                if (!tsnetDesired) return;
                TsnetBridge.start(getApplicationContext(), h, k, f);
            });
        } else if (intent == null) {
            // System restarted the service via START_STICKY after process death; restore Tailscale Funnel if it was running.
            SharedPreferences sp = getSharedPreferences(SVC_PREFS, MODE_PRIVATE);
            if (sp.getBoolean(PREF_TSNET_DESIRED, false)) {
                tsnetHost = sp.getString(PREF_TSNET_HOST, "a11y-mcp");
                tsnetKey = "";
                tsnetFunnel = sp.getBoolean(PREF_TSNET_FUNNEL, true);
                tsnetDesired = true;
                tsnetLastStartMs = System.currentTimeMillis();
                tsnetUnhealthyCount = 0;
                lastNetworkFingerprint = computeCurrentNetworkFingerprint();
                registerNetworkCallback();
                startWatchdog();
                final String h = tsnetHost;
                final boolean f = tsnetFunnel;
                tsnetExec.execute(() -> {
                    if (!tsnetDesired) return;
                    if (!TsnetBridge.getStatus().running) {
                        Log.i(TAG, "START_STICKY restore: restarting tsnet (host=" + h + ", funnel=" + f + ")");
                        TsnetBridge.start(getApplicationContext(), h, "", f);
                    }
                });
            }
        }
        syncScreenOffWakeLock();
        return START_STICKY;
    }

    public static void pulseControlling(Context ctx) {
        pulseControlling(ctx, null);
    }

    public static void pulseControlling(Context ctx, String clientName) {
        McpBridgeService svc = activeService;
        if (svc == null) return;
        final String formatted = clientName != null ? OtpAuthManager.formatFriendlyClientName(clientName) : "";
        svc.mainHandler.post(() -> {
            boolean wasControlling = isControlling;
            String prevClient = controllingClient;
            isControlling = true;
            if (!formatted.isEmpty() && !"MCP Client".equals(formatted)) {
                controllingClient = formatted;
            }
            svc.mainHandler.removeCallbacks(svc.controlExpiryTask);
            svc.mainHandler.postDelayed(svc.controlExpiryTask, CONTROL_NOTIF_TTL_MS);
            if (!wasControlling || !controllingClient.equals(prevClient)) {
                svc.updateNotification();
            }
        });
    }

    public static void clearControlling() {
        McpBridgeService svc = activeService;
        if (svc == null) {
            isControlling = false;
            controllingClient = "";
            return;
        }
        svc.mainHandler.post(() -> {
            svc.mainHandler.removeCallbacks(svc.controlExpiryTask);
            if (isControlling || !controllingClient.isEmpty()) {
                isControlling = false;
                controllingClient = "";
                svc.updateNotification();
            }
        });
    }

    private Notification buildBridgeNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);

        boolean paused = McpHttpServer.isPaused();
        String who = controllingClient;
        String title = paused ? getString(R.string.bridge_notification_paused_title)
                : (isControlling
                ? (who.isEmpty() ? getString(R.string.bridge_notification_control_title) : getString(R.string.bridge_notification_control_title_client_fmt, who))
                : getString(R.string.bridge_notification_running_title));
        String body = paused
                ? getString(R.string.bridge_notification_paused_body)
                : (isControlling
                ? (who.isEmpty() ? getString(R.string.bridge_notification_agent_body) : getString(R.string.bridge_notification_agent_client_body_fmt, who))
                : getString(R.string.bridge_notification_server_body_fmt, getServerPort(this)));

        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(body)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .setOngoing(true);
        if (Build.VERSION.SDK_INT >= 36 && (paused || isControlling)) {
            String chipText = paused ? getString(R.string.bridge_chip_paused)
                    : (!who.isEmpty() && who.length() <= 8 ? getString(R.string.bridge_chip_control_fmt, who) : getString(R.string.bridge_chip_controlling));
            applyLiveUpdateIfSupported(builder, chipText, isControlling);
        }
        return builder.build();
    }

    private void applyLiveUpdateIfSupported(Notification.Builder builder, String shortText, boolean active) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;
            java.lang.reflect.Method canPost = nm.getClass().getMethod("canPostPromotedNotifications");
            Object allowed = canPost.invoke(nm);
            if (!Boolean.TRUE.equals(allowed)) return;

            try {
                builder.getClass().getMethod("setRequestPromotedOngoing", boolean.class)
                        .invoke(builder, true);
            } catch (Throwable ignored) {
            }
            try {
                builder.getClass().getMethod("setShortCriticalText", CharSequence.class)
                        .invoke(builder, shortText);
            } catch (Throwable ignored) {
            }
            try {
                Class<?> progressStyleCls = Class.forName("android.app.Notification$ProgressStyle");
                Object style = progressStyleCls.getDeclaredConstructor().newInstance();
                progressStyleCls.getMethod("setStyledByProgress", boolean.class).invoke(style, false);
                if (active) {
                    progressStyleCls.getMethod("setProgressIndeterminate", boolean.class).invoke(style, true);
                }
                builder.setStyle((Notification.Style) style);
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    private void updateNotification() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildBridgeNotification());
            }
        } catch (Throwable ignored) {
        }
    }

    private void postShizukuDisconnectNotification() {
        try {
            createChannel();
            Intent openIntent = new Intent(this, MainActivity.class);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                    this, 102, openIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            Notification notif = new Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle(getString(R.string.bridge_shizuku_disconnected_title))
                    .setContentText(getString(R.string.bridge_shizuku_disconnected_body))
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(NOTIF_SHIZUKU_WARN_ID, notif);
            }
        } catch (Throwable ignored) {
        }
    }

    private void cancelShizukuDisconnectNotification() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.cancel(NOTIF_SHIZUKU_WARN_ID);
            }
        } catch (Throwable ignored) {
        }
    }

    private void ensureForeground() {
        createChannel();
        Notification notif = buildBridgeNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private boolean ensureHttpServer(int port) {
        if (isServerRunning()) {
            if (server.getPort() != port) {
                showErrorToast(AppLanguage.wrap(this).getString(R.string.mcp_port_stop_first));
            }
            return true;
        }
        // Reject an invalid explicit request instead of silently starting on the saved port.
        int errorRes = portErrorRes(port);
        if (errorRes != 0) {
            lastServerError = AppLanguage.wrap(this).getString(errorRes, port);
            showErrorToast(lastServerError);
            return false;
        }
        // A previous bind may have failed. Only publish and remember a working listener.
        McpHttpServer next = new McpHttpServer(this, port);
        try {
            next.start();
        } catch (BindException e) {
            lastServerError = AppLanguage.wrap(this).getString(R.string.mcp_port_busy, port);
            showErrorToast(lastServerError);
            return false;
        } catch (IOException e) {
            String msg = e.getMessage();
            lastServerError = AppLanguage.wrap(this).getString(R.string.mcp_start_failed, port,
                    msg != null && !msg.isEmpty() ? msg : e.getClass().getSimpleName());
            showErrorToast(lastServerError);
            return false;
        }
        server = next;
        lastServerError = "";
        getSharedPreferences(SVC_PREFS, MODE_PRIVATE).edit().putInt(PREF_MCP_PORT, port).apply();
        updateNotification();
        return true;
    }

    private void showErrorToast(String msg) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show());
    }

    private void saveServerDesired(boolean desired) {
        try {
            getSharedPreferences(SVC_PREFS, MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_SERVER_DESIRED, desired)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void startOnBootIfDesired(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(SVC_PREFS, MODE_PRIVATE);
            boolean serverDesired = sp.getBoolean(PREF_SERVER_DESIRED, false);
            boolean tsnetDesired = sp.getBoolean(PREF_TSNET_DESIRED, false);
            if (!serverDesired && !tsnetDesired) return;

            Intent svc = new Intent(ctx, McpBridgeService.class);
            if (tsnetDesired) {
                String host = sp.getString(PREF_TSNET_HOST, "a11y-mcp");
                boolean funnel = sp.getBoolean(PREF_TSNET_FUNNEL, true);
                svc.setAction(ACTION_START_TSNET);
                svc.putExtra(EXTRA_HOSTNAME, (host != null && !host.isEmpty()) ? host : "a11y-mcp");
                svc.putExtra(EXTRA_AUTH_KEY, "");
                svc.putExtra(EXTRA_USE_FUNNEL, funnel);
            } else {
                svc.setAction(ACTION_START);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(svc);
            } else {
                ctx.startService(svc);
            }
            Log.i(TAG, "Boot auto-start triggered (server=" + serverDesired + ", tsnet=" + tsnetDesired + ")");
        } catch (Throwable t) {
            Log.w(TAG, "Boot auto-start failed: " + t.getMessage());
        }
    }

    private void saveTsnetPrefs(boolean desired, String host, boolean funnel) {
        try {
            getSharedPreferences(SVC_PREFS, MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_TSNET_DESIRED, desired)
                    .putString(PREF_TSNET_HOST, host != null && !host.isEmpty() ? host : "a11y-mcp")
                    .putBoolean(PREF_TSNET_FUNNEL, funnel)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    private final Runnable healthCheckTask = new Runnable() {
        @Override
        public void run() {
            if (!tsnetDesired) {
                connectionLostSinceElapsed = 0L;
                connectionLostAlerted = false;
                return;
            }
            try {
                checkConnectionHealth();
            } finally {
                mainHandler.postDelayed(this, HEALTH_CHECK_INTERVAL_MS);
            }
        }
    };

    private void checkConnectionHealth() {
        if (!isDisconnectAlertEnabled(this) || McpHttpServer.isPaused() || !tsnetDesired) {
            connectionLostSinceElapsed = 0L;
            connectionLostAlerted = false;
            return;
        }
        TsnetBridge.Status st = TsnetBridge.getStatus();
        boolean needsLogin = st.authUrl != null && !st.authUrl.trim().isEmpty();
        if (needsLogin) {
            connectionLostSinceElapsed = 0L;
            return;
        }
        boolean hasErr = st.error != null && !st.error.trim().isEmpty();
        boolean online = st.running && "Running".equalsIgnoreCase(st.state) && !hasErr
                && (!tsnetFunnel || (st.funnelUrl != null && !st.funnelUrl.trim().isEmpty()));
        long now = android.os.SystemClock.elapsedRealtime();
        if (!online) {
            if (connectionLostSinceElapsed == 0L) {
                connectionLostSinceElapsed = now;
            } else if (!connectionLostAlerted && (now - connectionLostSinceElapsed) >= DISCONNECT_THRESHOLD_MS) {
                connectionLostAlerted = true;
                postAlertNotification(NOTIF_DISCONNECT_ALERT_ID,
                        getString(R.string.bridge_connection_lost_title),
                        getString(R.string.bridge_connection_lost_body));
            }
        } else {
            connectionLostSinceElapsed = 0L;
            if (connectionLostAlerted) {
                connectionLostAlerted = false;
                cancelAlertNotification(NOTIF_DISCONNECT_ALERT_ID);
                postAlertNotification(NOTIF_RECOVER_ALERT_ID,
                        getString(R.string.bridge_connection_restored_title),
                        getString(R.string.bridge_connection_restored_body));
            }
        }
    }

    private void postAlertNotification(int id, String title, String body) {
        try {
            createChannel();
            Intent openIntent = new Intent(this, MainActivity.class);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(
                    this, id, openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notif = new Notification.Builder(this, ALERT_CHANNEL_ID)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(id, notif);
            }
        } catch (Throwable ignored) {
        }
    }

    private void cancelAlertNotification(int id) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.cancel(id);
            }
        } catch (Throwable ignored) {
        }
    }

    private void startWatchdog() {
        mainHandler.removeCallbacks(tsnetWatchdogTask);
        mainHandler.postDelayed(tsnetWatchdogTask, TSNET_WATCHDOG_INTERVAL_MS);
        mainHandler.removeCallbacks(healthCheckTask);
        mainHandler.postDelayed(healthCheckTask, HEALTH_CHECK_INTERVAL_MS);
    }

    private void syncScreenOffWakeLock() {
        boolean vdScreenOff = !McpToolConfig.isLiteFlavor(this) && ShizukuBridge.isVdScreenOffRun(this);
        boolean wantCpu = vdScreenOff || tsnetDesired;
        if (wantCpu) {
            acquireScreenOffWakeLock();
            if (tsnetDesired) {
                acquireWifiLock();
            }
            if (!McpToolConfig.isLiteFlavor(this) && ShizukuBridge.hasPermission()) {
                new Thread(() -> ShizukuBridge.execShell(
                        getApplicationContext(),
                        "dumpsys deviceidle whitelist +" + getPackageName() + " >/dev/null 2>&1 || true"),
                        "a11ymcp-doze-wl").start();
            }
        } else {
            releaseScreenOffWakeLock();
            releaseWifiLock();
        }
    }

    @SuppressWarnings("deprecation")
    private void acquireWifiLock() {
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                            ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                            : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                    wifiLock = wm.createWifiLock(mode, "a11ymcp:wifi_keepalive");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null && !wifiLock.isHeld()) {
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWifiLock() {
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Throwable ignored) {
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

    private String computeNetworkFingerprint(ConnectivityManager cm, Network network, NetworkCapabilities nc, LinkProperties lp) {
        if (network == null) return "none";
        boolean vpn = nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        boolean wifi = nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        boolean cell = nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
        String iface = lp != null && lp.getInterfaceName() != null ? lp.getInterfaceName() : "";
        boolean hasIpv6Blackhole = false;
        if (lp != null) {
            for (RouteInfo r : lp.getRoutes()) {
                if (r.isDefaultRoute()
                        && r.getDestination() != null
                        && r.getDestination().getAddress() instanceof Inet6Address
                        && !r.hasGateway()
                        && (r.getInterface() == null || r.getInterface().isEmpty())) {
                    hasIpv6Blackhole = true;
                    break;
                }
            }
        }
        return network.toString() + "|vpn=" + vpn + "|wifi=" + wifi + "|cell=" + cell
                + "|if=" + iface + "|v6bh=" + hasIpv6Blackhole;
    }

    private String computeCurrentNetworkFingerprint() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return "none";
            Network active = cm.getActiveNetwork();
            if (active == null) return "none";
            return computeNetworkFingerprint(cm, active, cm.getNetworkCapabilities(active), cm.getLinkProperties(active));
        } catch (Throwable t) {
            return "err";
        }
    }

    private void onNetworkTopologyMaybeChanged(Network network, NetworkCapabilities nc, LinkProperties lp) {
        TsnetBridge.updateSystemDns(this);
        if (!tsnetDesired) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            Network active = network != null ? network : cm.getActiveNetwork();
            NetworkCapabilities caps = nc != null ? nc : (active != null ? cm.getNetworkCapabilities(active) : null);
            LinkProperties props = lp != null ? lp : (active != null ? cm.getLinkProperties(active) : null);
            String fp = computeNetworkFingerprint(cm, active, caps, props);
            if (fp.equals(lastNetworkFingerprint)) {
                return;
            }
            Log.i(TAG, "Network fingerprint changed: " + lastNetworkFingerprint + " -> " + fp);
            lastNetworkFingerprint = fp;
            mainHandler.removeCallbacks(tsnetReconnectTask);
            mainHandler.postDelayed(tsnetReconnectTask, TSNET_RECONNECT_DEBOUNCE_MS);
        } catch (Throwable ignored) {
        }
    }

    private void registerNetworkCallback() {
        if (networkCallback != null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    onNetworkTopologyMaybeChanged(network, null, null);
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    onNetworkTopologyMaybeChanged(network, caps, null);
                }

                @Override
                public void onLinkPropertiesChanged(Network network, LinkProperties linkProperties) {
                    onNetworkTopologyMaybeChanged(network, null, linkProperties);
                }

                @Override
                public void onLost(Network network) {
                    onNetworkTopologyMaybeChanged(null, null, null);
                }
            };
            cm.registerDefaultNetworkCallback(networkCallback);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to register NetworkCallback: " + t.getMessage());
            networkCallback = null;
        }
    }

    private void unregisterNetworkCallback() {
        if (networkCallback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm != null) {
                cm.unregisterNetworkCallback(networkCallback);
            }
        } catch (Throwable ignored) {
        }
        networkCallback = null;
    }

    @Override
    public void onDestroy() {
        EventTriggerEngine.stop(getApplicationContext());
        BackgroundMuteManager.getInstance().restoreAll(this);
        activeService = null;
        isControlling = false;
        tsnetDesired = false;
        mainHandler.removeCallbacks(controlExpiryTask);
        mainHandler.removeCallbacks(tsnetReconnectTask);
        mainHandler.removeCallbacks(tsnetWatchdogTask);
        mainHandler.removeCallbacks(healthCheckTask);
        unregisterNetworkCallback();
        releaseScreenOffWakeLock();
        releaseWifiLock();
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
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "A11y MCP Bridge", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
            NotificationChannel alertCh = new NotificationChannel(
                    ALERT_CHANNEL_ID, getString(R.string.bridge_channel_name), NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(alertCh);
        }
    }
}
