package com.djjproject.a11ymcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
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
    public static final String ACTION_START = "com.djjproject.a11ymcp.START";
    public static final String ACTION_STOP = "com.djjproject.a11ymcp.STOP";
    public static final String ACTION_START_TSNET = "com.djjproject.a11ymcp.START_TSNET";
    public static final String ACTION_STOP_TSNET = "com.djjproject.a11ymcp.STOP_TSNET";
    public static final String ACTION_SYNC_WAKELOCK = "com.djjproject.a11ymcp.SYNC_WAKELOCK";
    public static final String EXTRA_HOSTNAME = "hostname";
    public static final String EXTRA_AUTH_KEY = "auth_key";
    public static final String EXTRA_USE_FUNNEL = "use_funnel";

    private static final String TAG = "McpBridgeService";
    private static final String CHANNEL_ID = "a11y_mcp_bridge";
    private static final int NOTIF_ID = 1001;
    private static final long TSNET_RECONNECT_DEBOUNCE_MS = 2000L;

    private static volatile McpHttpServer server;
    private static volatile String lastServerError = "";
    private PowerManager.WakeLock screenOffWakeLock;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean tsnetDesired = false;
    private volatile String tsnetHost = "a11y-mcp";
    private volatile String tsnetKey = "";
    private volatile boolean tsnetFunnel = true;
    private volatile String lastNetworkFingerprint = null;
    private ConnectivityManager.NetworkCallback networkCallback;
    private final Runnable tsnetReconnectTask = () -> {
        if (!tsnetDesired) return;
        final String host = tsnetHost;
        final String key = tsnetKey;
        final boolean funnel = tsnetFunnel;
        new Thread(() -> {
            if (!tsnetDesired) return;
            Log.i(TAG, "Network/VPN change detected; restarting tsnet (host=" + host + ", funnel=" + funnel + ")");
            TsnetBridge.start(getApplicationContext(), host, key, funnel);
        }, "tsnet-net-reconnect").start();
    };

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
            tsnetDesired = false;
            mainHandler.removeCallbacks(tsnetReconnectTask);
            unregisterNetworkCallback();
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
            tsnetDesired = false;
            mainHandler.removeCallbacks(tsnetReconnectTask);
            unregisterNetworkCallback();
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
            tsnetHost = (host != null && !host.isEmpty()) ? host : "a11y-mcp";
            tsnetKey = key != null ? key : "";
            tsnetFunnel = funnel;
            tsnetDesired = true;
            lastNetworkFingerprint = computeCurrentNetworkFingerprint();
            registerNetworkCallback();
            TsnetBridge.start(this, tsnetHost, tsnetKey, tsnetFunnel);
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
        tsnetDesired = false;
        mainHandler.removeCallbacks(tsnetReconnectTask);
        unregisterNetworkCallback();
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
