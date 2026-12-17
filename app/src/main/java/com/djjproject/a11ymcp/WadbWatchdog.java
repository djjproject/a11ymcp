package com.djjproject.a11ymcp;

import android.content.Context;

/**
 * Watches local _adb-tls-connect._tcp. mDNS service and updates WadbClient endpoint
 * so EmbeddedWadbBackend stays connected across Wi-Fi / port changes.
 */
public final class WadbWatchdog {
    private static final WadbWatchdog INSTANCE = new WadbWatchdog();

    private WadbDiscovery discovery;
    private volatile boolean started = false;

    private WadbWatchdog() {
    }

    public static WadbWatchdog getInstance() {
        return INSTANCE;
    }

    public synchronized void start(Context ctx) {
        if (ctx == null || started) return;
        started = true;
        final Context appCtx = ctx.getApplicationContext();
        discovery = new WadbDiscovery(appCtx);
        discovery.startConnectDiscovery((type, host, port) -> {
            WadbClient.saveConnectEndpoint(appCtx, host, port);
            if (!ShizukuBridge.hasPermission() && WadbClient.isPaired(appCtx)) {
                ShellBackendRegistry.set(new EmbeddedWadbBackend());
                BackgroundMuteManager.getInstance().restoreAllIfVdClosed(appCtx);
            }
        });
    }

    public synchronized void stop() {
        started = false;
        if (discovery != null) {
            discovery.stopPairingDiscovery();
            discovery.stopConnectDiscovery();
            discovery = null;
        }
    }

    public void startPairingFlow(Context ctx) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        if (discovery == null) {
            discovery = new WadbDiscovery(appCtx);
        }
        discovery.startPairingDiscovery((type, host, port) -> {
            WadbPairReceiver.postPairingNotification(appCtx, host, port);
        });
    }
}
