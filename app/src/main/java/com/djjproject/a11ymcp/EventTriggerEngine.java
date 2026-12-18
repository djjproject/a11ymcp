package com.djjproject.a11ymcp;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.BatteryManager;
import android.os.Build;
import android.util.Log;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Event-driven runtime engine for unified automation triggers:
 * - app_foreground (via McpAccessibilityService TYPE_WINDOW_STATE_CHANGED)
 * - screen (USER_PRESENT, SCREEN_ON, SCREEN_OFF)
 * - power (ACTION_POWER_CONNECTED, ACTION_POWER_DISCONNECTED)
 * - battery (ACTION_BATTERY_CHANGED with edge-triggered threshold crossing)
 * - wifi (ConnectivityManager.NetworkCallback on Wi-Fi transport)
 * - bluetooth (BluetoothDevice.ACTION_ACL_CONNECTED / DISCONNECTED)
 */
public final class EventTriggerEngine {
    private static final String TAG = "EventTriggerEngine";

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "event-trigger-engine");
        t.setDaemon(true);
        return t;
    });

    private static volatile boolean started = false;
    private static volatile String lastForegroundPkg = "";
    private static volatile int lastBatteryPct = -1;
    private static volatile String lastWifiSsid = "";
    private static BroadcastReceiver systemReceiver = null;
    private static ConnectivityManager.NetworkCallback wifiCallback = null;

    private EventTriggerEngine() {
    }

    public static synchronized void start(Context ctx) {
        if (ctx == null || started) return;
        Context app = ctx.getApplicationContext();
        started = true;
        registerSystemReceiver(app);
        registerWifiCallback(app);
        Log.i(TAG, "EventTriggerEngine started");
    }

    public static synchronized void stop(Context ctx) {
        if (!started) return;
        started = false;
        Context app = ctx != null ? ctx.getApplicationContext() : null;
        if (app != null && systemReceiver != null) {
            try {
                app.unregisterReceiver(systemReceiver);
            } catch (Throwable ignored) {
            }
        }
        systemReceiver = null;
        if (app != null && wifiCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    cm.unregisterNetworkCallback(wifiCallback);
                }
            } catch (Throwable ignored) {
            }
        }
        wifiCallback = null;
        Log.i(TAG, "EventTriggerEngine stopped");
    }

    /**
     * Called from McpAccessibilityService on TYPE_WINDOW_STATE_CHANGED.
     */
    public static void onWindowPackageChanged(Context ctx, CharSequence pkgSeq) {
        if (ctx == null || pkgSeq == null) return;
        final String pkg = pkgSeq.toString().trim();
        if (pkg.isEmpty() || pkg.equals(lastForegroundPkg)) return;
        final String prev = lastForegroundPkg;
        lastForegroundPkg = pkg;
        final Context app = ctx.getApplicationContext();
        EXEC.execute(() -> {
            try {
                if (!prev.isEmpty()) {
                    JSONObject exitEv = new JSONObject();
                    exitEv.put("event", "exit");
                    exitEv.put("package_name", prev);
                    exitEv.put("next_package", pkg);
                    NotificationTriggerStore.dispatchTriggers(
                            app,
                            NotificationTriggerStore.TYPE_APP_FOREGROUND,
                            t -> matchesAppForeground(t, prev, "exit"),
                            exitEv);
                }
                JSONObject enterEv = new JSONObject();
                enterEv.put("event", "enter");
                enterEv.put("package_name", pkg);
                enterEv.put("previous_package", prev);
                NotificationTriggerStore.dispatchTriggers(
                        app,
                        NotificationTriggerStore.TYPE_APP_FOREGROUND,
                        t -> matchesAppForeground(t, pkg, "enter"),
                        enterEv);
            } catch (Throwable ignored) {
            }
        });
    }

    private static boolean matchesAppForeground(NotificationTriggerStore.Trigger t, String pkg, String evType) {
        JSONObject cfg = t.getConfig();
        String wantEvent = cfg.optString("event", "enter").trim().toLowerCase(Locale.ROOT);
        if (!wantEvent.equals(evType)) return false;
        String wantPkg = cfg.optString("package_name", t.packageName).trim();
        if (wantPkg.isEmpty()) return true;
        return wantPkg.equalsIgnoreCase(pkg);
    }

    private static void registerSystemReceiver(Context app) {
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);

        systemReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                final String action = intent.getAction();
                final Context appCtx = context.getApplicationContext();
                if (Intent.ACTION_USER_PRESENT.equals(action)
                        || Intent.ACTION_SCREEN_ON.equals(action)
                        || Intent.ACTION_SCREEN_OFF.equals(action)) {
                    final String scEv = Intent.ACTION_USER_PRESENT.equals(action)
                            ? "unlock"
                            : (Intent.ACTION_SCREEN_ON.equals(action) ? "on" : "off");
                    EXEC.execute(() -> handleScreenEvent(appCtx, scEv));
                } else if (Intent.ACTION_POWER_CONNECTED.equals(action)
                        || Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
                    final String pwEv = Intent.ACTION_POWER_CONNECTED.equals(action) ? "connected" : "disconnected";
                    EXEC.execute(() -> handlePowerEvent(appCtx, pwEv));
                } else if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                    int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                    if (level >= 0 && scale > 0) {
                        final int pct = (level * 100) / scale;
                        final int prevPct = lastBatteryPct;
                        lastBatteryPct = pct;
                        if (prevPct >= 0 && pct != prevPct) {
                            EXEC.execute(() -> handleBatteryChanged(appCtx, prevPct, pct, plugged != 0));
                        }
                    }
                } else if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)
                        || BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                    final String btEv = BluetoothDevice.ACTION_ACL_CONNECTED.equals(action) ? "connected" : "disconnected";
                    String devName = "";
                    String devMac = "";
                    try {
                        @SuppressWarnings("deprecation")
                        BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                        if (dev != null) {
                            try {
                                String n = dev.getName();
                                if (n != null) devName = n.trim();
                            } catch (SecurityException ignored) {
                            }
                            try {
                                String m = dev.getAddress();
                                if (m != null) devMac = m.trim();
                            } catch (SecurityException ignored) {
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    final String fName = devName;
                    final String fMac = devMac;
                    EXEC.execute(() -> handleBluetoothEvent(appCtx, btEv, fName, fMac));
                }
            }
        };

        try {
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(systemReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                app.registerReceiver(systemReceiver, filter);
            }
        } catch (Throwable e) {
            Log.w(TAG, "registerSystemReceiver failed: " + e.getMessage());
        }
    }

    private static void handleScreenEvent(Context app, String scEv) {
        try {
            JSONObject ev = new JSONObject();
            ev.put("screen_event", scEv);
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_SCREEN,
                    t -> {
                        String want = t.getConfig().optString("screen_event", "unlock").trim().toLowerCase(Locale.ROOT);
                        return want.equals(scEv);
                    },
                    ev);
        } catch (Throwable ignored) {
        }
    }

    private static void handlePowerEvent(Context app, String pwEv) {
        try {
            JSONObject ev = new JSONObject();
            ev.put("power_event", pwEv);
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_POWER,
                    t -> {
                        String want = t.getConfig().optString("power_event", "connected").trim().toLowerCase(Locale.ROOT);
                        return want.equals(pwEv);
                    },
                    ev);
        } catch (Throwable ignored) {
        }
    }

    private static void handleBatteryChanged(Context app, int prevPct, int curPct, boolean charging) {
        try {
            JSONObject ev = new JSONObject();
            ev.put("battery_level", curPct);
            ev.put("previous_level", prevPct);
            ev.put("charging", charging);
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_BATTERY,
                    t -> {
                        JSONObject cfg = t.getConfig();
                        String op = cfg.optString("battery_op", "lte").trim().toLowerCase(Locale.ROOT);
                        int threshold = cfg.optInt("battery_level", 20);
                        if ("gte".equals(op)) {
                            return prevPct < threshold && curPct >= threshold;
                        } else {
                            return prevPct > threshold && curPct <= threshold;
                        }
                    },
                    ev);
        } catch (Throwable ignored) {
        }
    }

    private static void handleBluetoothEvent(Context app, String btEv, String devName, String devMac) {
        try {
            JSONObject ev = new JSONObject();
            ev.put("bt_event", btEv);
            ev.put("device_name", devName);
            ev.put("mac", devMac);
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_BLUETOOTH,
                    t -> {
                        JSONObject cfg = t.getConfig();
                        String wantEv = cfg.optString("bt_event", "connected").trim().toLowerCase(Locale.ROOT);
                        if (!wantEv.equals(btEv)) return false;
                        String wantName = cfg.optString("device_name", "").trim().toLowerCase(Locale.ROOT);
                        if (!wantName.isEmpty() && !devName.toLowerCase(Locale.ROOT).contains(wantName)) {
                            return false;
                        }
                        String wantMac = cfg.optString("mac", "").trim();
                        if (!wantMac.isEmpty() && !wantMac.equalsIgnoreCase(devMac)) {
                            return false;
                        }
                        return true;
                    },
                    ev);
        } catch (Throwable ignored) {
        }
    }

    private static void registerWifiCallback(Context app) {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build();
            wifiCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    EXEC.execute(() -> {
                        String ssid = NotificationTriggerStore.getCurrentWifiSsid(app);
                        lastWifiSsid = ssid;
                        handleWifiEvent(app, "connected", ssid);
                    });
                }

                @Override
                public void onLost(Network network) {
                    EXEC.execute(() -> {
                        String prev = lastWifiSsid;
                        lastWifiSsid = "";
                        handleWifiEvent(app, "disconnected", prev);
                    });
                }
            };
            cm.registerNetworkCallback(req, wifiCallback);
        } catch (Throwable e) {
            Log.w(TAG, "registerWifiCallback failed: " + e.getMessage());
        }
    }

    private static void handleWifiEvent(Context app, String wifiEv, String ssid) {
        try {
            JSONObject ev = new JSONObject();
            ev.put("wifi_event", wifiEv);
            ev.put("ssid", ssid != null ? ssid : "");
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_WIFI,
                    t -> {
                        JSONObject cfg = t.getConfig();
                        String wantEv = cfg.optString("wifi_event", "connected").trim().toLowerCase(Locale.ROOT);
                        if (!wantEv.equals(wifiEv)) return false;
                        String wantSsid = cfg.optString("ssid", "").trim();
                        if (wantSsid.isEmpty() || "*".equals(wantSsid)) return true;
                        return ssid != null && ssid.equalsIgnoreCase(wantSsid);
                    },
                    ev);
        } catch (Throwable ignored) {
        }
    }
}
