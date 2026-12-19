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
import android.os.Bundle;
import android.Manifest;
import android.app.PendingIntent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.FileObserver;
import android.os.Looper;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import android.telephony.TelephonyManager;
import android.util.Log;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
 * - broadcast (dynamic user-defined BroadcastReceiver actions)
 * - call (TelephonyManager.ACTION_PHONE_STATE_CHANGED: ringing/offhook/idle/missed)
 * - file_watch (FileObserver CREATE/CLOSE_WRITE on watched directories)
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
    private static volatile String lastCallState = TelephonyManager.EXTRA_STATE_IDLE;
    private static volatile String lastIncomingNumber = "";
    private static BroadcastReceiver systemReceiver = null;
    private static BroadcastReceiver customBroadcastReceiver = null;
    private static ConnectivityManager.NetworkCallback wifiCallback = null;
    public static final String ACTION_LOCATION_GEOFENCE = "com.djjproject.a11ymcp.ACTION_LOCATION_GEOFENCE";
    public static final String EXTRA_GEOFENCE_TRIGGER_ID = "trigger_id";
    private static final List<FileObserver> activeFileObservers = new ArrayList<>();
    private static final List<PendingIntent> activeGeofenceIntents = new ArrayList<>();
    private static final Map<String, Boolean> lastLocationInside = new ConcurrentHashMap<>();
    private static LocationListener passiveLocationListener = null;

    private EventTriggerEngine() {
    }

    public static synchronized void start(Context ctx) {
        if (ctx == null || started) return;
        Context app = ctx.getApplicationContext();
        started = true;
        registerSystemReceiver(app);
        registerWifiCallback(app);
        NotificationTriggerStore.setOnTriggersChangedListener(EventTriggerEngine::refreshDynamicWatchers);
        refreshDynamicWatchers(app);
        Log.i(TAG, "EventTriggerEngine started");
    }

    public static synchronized void stop(Context ctx) {
        if (!started) return;
        started = false;
        NotificationTriggerStore.setOnTriggersChangedListener(null);
        Context app = ctx != null ? ctx.getApplicationContext() : null;
        if (app != null && systemReceiver != null) {
            try {
                app.unregisterReceiver(systemReceiver);
            } catch (Throwable ignored) {
            }
        }
        systemReceiver = null;
        unregisterCustomBroadcastReceiver(app);
        stopFileObservers();
        stopLocationGeofences(app);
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

    public static synchronized void refreshDynamicWatchers(Context ctx) {
        if (!started || ctx == null) return;
        Context app = ctx.getApplicationContext();
        refreshCustomBroadcastReceiver(app);
        refreshFileObservers(app);
        refreshLocationGeofences(app);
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
        if (!McpToolConfig.isLiteFlavor(app)) {
            filter.addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
        }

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
                } else if (TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(action)) {
                    final String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
                    @SuppressWarnings("deprecation")
                    final String number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
                    if (state != null) {
                        EXEC.execute(() -> handlePhoneStateEvent(appCtx, state, number));
                    }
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

    private static void unregisterCustomBroadcastReceiver(Context app) {
        if (app != null && customBroadcastReceiver != null) {
            try {
                app.unregisterReceiver(customBroadcastReceiver);
            } catch (Throwable ignored) {
            }
        }
        customBroadcastReceiver = null;
    }

    private static void refreshCustomBroadcastReceiver(Context app) {
        unregisterCustomBroadcastReceiver(app);
        Set<String> actions = new LinkedHashSet<>();
        for (NotificationTriggerStore.Trigger t : NotificationTriggerStore.listByType(app, NotificationTriggerStore.TYPE_BROADCAST)) {
            if (!t.enabled) continue;
            String act = t.getConfig().optString("broadcast_action", "").trim();
            if (!act.isEmpty()) {
                actions.add(act);
            }
        }
        if (actions.isEmpty()) return;
        IntentFilter filter = new IntentFilter();
        for (String a : actions) {
            filter.addAction(a);
        }
        customBroadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                final String act = intent.getAction();
                final JSONObject extrasJson = new JSONObject();
                try {
                    Bundle b = intent.getExtras();
                    if (b != null) {
                        for (String k : b.keySet()) {
                            Object val = b.get(k);
                            extrasJson.put(k, val != null ? String.valueOf(val) : "");
                        }
                    }
                } catch (Throwable ignored) {
                }
                final Context appCtx = context.getApplicationContext();
                EXEC.execute(() -> handleCustomBroadcast(appCtx, act, extrasJson));
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(customBroadcastReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                app.registerReceiver(customBroadcastReceiver, filter);
            }
        } catch (Throwable e) {
            Log.w(TAG, "refreshCustomBroadcastReceiver failed: " + e.getMessage());
        }
    }

    private static void handleCustomBroadcast(Context app, String action, JSONObject extrasJson) {
        try {
            JSONObject ev = new JSONObject();
            ev.put("action", action);
            ev.put("extras", extrasJson);
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_BROADCAST,
                    t -> {
                        JSONObject cfg = t.getConfig();
                        String wantAction = cfg.optString("broadcast_action", "").trim();
                        if (!wantAction.equals(action)) return false;
                        String extraKey = cfg.optString("extra_key", "").trim();
                        String extraVal = cfg.optString("extra_value", "").trim();
                        if (!extraKey.isEmpty()) {
                            String got = extrasJson.optString(extraKey, "");
                            if (!extraVal.isEmpty() && !got.contains(extraVal)) return false;
                            if (extraVal.isEmpty() && !extrasJson.has(extraKey)) return false;
                        }
                        return true;
                    },
                    ev);
        } catch (Throwable ignored) {
        }
    }

    private static void handlePhoneStateEvent(Context app, String state, String number) {
        try {
            String prev = lastCallState != null ? lastCallState : TelephonyManager.EXTRA_STATE_IDLE;
            if (number != null && !number.trim().isEmpty()) {
                lastIncomingNumber = number.trim();
            }
            String curNumber = lastIncomingNumber;
            String normalized;
            boolean missed = false;
            if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
                normalized = "ringing";
            } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
                normalized = "offhook";
            } else {
                normalized = "idle";
                if (TelephonyManager.EXTRA_STATE_RINGING.equals(prev)) {
                    missed = true;
                }
            }
            lastCallState = state;
            if ("idle".equals(normalized)) {
                lastIncomingNumber = "";
            }
            final String fNorm = normalized;
            final boolean fMissed = missed;
            final String fNum = curNumber;
            JSONObject ev = new JSONObject();
            ev.put("call_event", fMissed ? "missed" : fNorm);
            ev.put("state", fNorm);
            ev.put("missed", fMissed);
            ev.put("phone_number", fNum);
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_CALL,
                    t -> {
                        JSONObject cfg = t.getConfig();
                        String want = cfg.optString("call_event", "ringing").trim().toLowerCase(Locale.ROOT);
                        boolean evMatch = want.equals(fNorm) || ("missed".equals(want) && fMissed);
                        if (!evMatch) return false;
                        String phoneFilter = cfg.optString("phone_filter", "").trim();
                        if (!phoneFilter.isEmpty()) {
                            String normFilter = phoneFilter.replaceAll("[^0-9+]", "");
                            String normGot = fNum.replaceAll("[^0-9+]", "");
                            return !normGot.isEmpty() && normGot.contains(normFilter);
                        }
                        return true;
                    },
                    ev);
        } catch (Throwable ignored) {
        }
    }

    private static void stopFileObservers() {
        for (FileObserver fo : activeFileObservers) {
            try {
                fo.stopWatching();
            } catch (Throwable ignored) {
            }
        }
        activeFileObservers.clear();
    }

    @SuppressWarnings("deprecation")
    private static void refreshFileObservers(Context app) {
        stopFileObservers();
        if (McpToolConfig.isLiteFlavor(app)) return;
        Set<String> dirs = new LinkedHashSet<>();
        for (NotificationTriggerStore.Trigger t : NotificationTriggerStore.listByType(app, NotificationTriggerStore.TYPE_FILE_WATCH)) {
            if (!t.enabled) continue;
            String dirPath = t.getConfig().optString("watch_path", "").trim();
            if (!dirPath.isEmpty()) {
                File f = new File(dirPath);
                if (f.isDirectory()) {
                    dirs.add(f.getAbsolutePath());
                }
            }
        }
        for (final String dirPath : dirs) {
            try {
                FileObserver obs = new FileObserver(dirPath, FileObserver.CREATE | FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO) {
                    @Override
                    public void onEvent(int event, String path) {
                        if (path == null || path.trim().isEmpty()) return;
                        final String fname = path.trim();
                        final String fullPath = dirPath.endsWith("/") ? (dirPath + fname) : (dirPath + "/" + fname);
                        final int evMask = event & FileObserver.ALL_EVENTS;
                        EXEC.execute(() -> handleFileWatchEvent(app, dirPath, fname, fullPath, evMask));
                    }
                };
                obs.startWatching();
                activeFileObservers.add(obs);
            } catch (Throwable e) {
                Log.w(TAG, "FileObserver failed for " + dirPath + ": " + e.getMessage());
            }
        }
    }

    private static void handleFileWatchEvent(Context app, String dirPath, String fileName, String fullPath, int evMask) {
        try {
            String evName = (evMask == FileObserver.CLOSE_WRITE) ? "close_write"
                    : ((evMask == FileObserver.MOVED_TO) ? "moved_to" : "create");
            JSONObject ev = new JSONObject();
            ev.put("watch_path", dirPath);
            ev.put("file_name", fileName);
            ev.put("file_path", fullPath);
            ev.put("file_event", evName);
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_FILE_WATCH,
                    t -> {
                        JSONObject cfg = t.getConfig();
                        String wantDir = cfg.optString("watch_path", "").trim();
                        if (wantDir.isEmpty()) return false;
                        if (!new File(wantDir).getAbsolutePath().equals(dirPath)) return false;
                        String pattern = cfg.optString("file_pattern", "").trim().toLowerCase(Locale.ROOT);
                        if (!pattern.isEmpty() && !fileName.toLowerCase(Locale.ROOT).contains(pattern)) {
                            return false;
                        }
                        return true;
                    },
                    ev);
        } catch (Throwable ignored) {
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
            handleLocationWifiHint(app, wifiEv, ssid);
        } catch (Throwable ignored) {
        }
    }

    private static void handleLocationWifiHint(Context app, String wifiEv, String ssid) {
        try {
            if (app == null || ssid == null || ssid.trim().isEmpty()) return;
            String cleanSsid = ssid.trim();
            for (NotificationTriggerStore.Trigger t : NotificationTriggerStore.listByType(app, NotificationTriggerStore.TYPE_LOCATION)) {
                if (!t.enabled) continue;
                String rawList = t.getConfig().optString("wifi_ssid", "").trim();
                if (rawList.isEmpty()) continue;
                boolean matched = false;
                for (String part : rawList.split(",")) {
                    String p = part.trim();
                    if (!p.isEmpty() && p.equalsIgnoreCase(cleanSsid)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) continue;
                if ("connected".equals(wifiEv)) {
                    Boolean prev = lastLocationInside.put(t.id, true);
                    if (prev == null || !prev) {
                        LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
                        Location cur = getBestLastKnownLocation(lm);
                        dispatchLocationTransition(app, t.id, true, cur, 0f);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void stopLocationGeofences(Context app) {
        if (app != null) {
            try {
                LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) {
                    for (PendingIntent pi : activeGeofenceIntents) {
                        try {
                            lm.removeProximityAlert(pi);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (passiveLocationListener != null) {
                        try {
                            lm.removeUpdates(passiveLocationListener);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        activeGeofenceIntents.clear();
        passiveLocationListener = null;
    }

    private static boolean hasLocationPermission(Context app) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        return app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static Location getBestLastKnownLocation(LocationManager lm) {
        if (lm == null) return null;
        Location best = null;
        String[] prefs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? new String[]{LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER}
                : new String[]{LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER};
        for (String p : prefs) {
            try {
                Location loc = lm.getLastKnownLocation(p);
                if (loc != null && (best == null || loc.getTime() > best.getTime())) {
                    best = loc;
                }
            } catch (Throwable ignored) {
            }
        }
        return best;
    }

    private static void refreshLocationGeofences(Context app) {
        stopLocationGeofences(app);
        if (app == null) return;
        List<NotificationTriggerStore.Trigger> locTriggers = new ArrayList<>();
        for (NotificationTriggerStore.Trigger t : NotificationTriggerStore.listByType(app, NotificationTriggerStore.TYPE_LOCATION)) {
            if (!t.enabled) continue;
            JSONObject cfg = t.getConfig();
            double lat = cfg.optDouble("latitude", Double.NaN);
            double lng = cfg.optDouble("longitude", Double.NaN);
            if (!Double.isNaN(lat) && !Double.isNaN(lng) && Math.abs(lat) <= 90.0 && Math.abs(lng) <= 180.0) {
                locTriggers.add(t);
            }
        }
        if (locTriggers.isEmpty()) {
            lastLocationInside.clear();
            return;
        }
        if (!hasLocationPermission(app)) {
            Log.w(TAG, "Location triggers configured but location permission not granted");
            return;
        }
        LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;

        // Seed initial inside/outside state from last known Google Fused/Network location to avoid spurious fires
        Location seed = getBestLastKnownLocation(lm);
        Set<String> activeIds = new LinkedHashSet<>();
        for (NotificationTriggerStore.Trigger t : locTriggers) {
            activeIds.add(t.id);
            JSONObject cfg = t.getConfig();
            double lat = cfg.optDouble("latitude", Double.NaN);
            double lng = cfg.optDouble("longitude", Double.NaN);
            float radiusM = (float) Math.max(30, Math.min(50000, cfg.optInt("radius_m", 150)));
            if (seed != null && !lastLocationInside.containsKey(t.id)) {
                float[] dist = new float[1];
                Location.distanceBetween(seed.getLatitude(), seed.getLongitude(), lat, lng, dist);
                lastLocationInside.put(t.id, dist[0] <= radiusM);
            }
            try {
                Intent intent = new Intent(app, ScheduledTaskReceiver.class);
                intent.setAction(ACTION_LOCATION_GEOFENCE);
                intent.putExtra(EXTRA_GEOFENCE_TRIGGER_ID, t.id);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    flags |= PendingIntent.FLAG_MUTABLE;
                }
                int reqCode = ("loc_" + t.id).hashCode();
                PendingIntent pi = PendingIntent.getBroadcast(app, reqCode, intent, flags);
                lm.addProximityAlert(lat, lng, radiusM, -1L, pi);
                activeGeofenceIntents.add(pi);
            } catch (Throwable ex) {
                Log.w(TAG, "addProximityAlert failed for " + t.id + ": " + ex.getMessage());
            }
        }
        lastLocationInside.keySet().retainAll(activeIds);

        // Zero-polling passive listener: only receives locations already computed by Google Play Services / OS
        try {
            if (lm.isProviderEnabled(LocationManager.PASSIVE_PROVIDER)) {
                final Context appRef = app.getApplicationContext();
                passiveLocationListener = new LocationListener() {
                    @Override
                    public void onLocationChanged(Location location) {
                        if (location == null) return;
                        EXEC.execute(() -> handlePassiveLocation(appRef, location));
                    }
                    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
                    @Override public void onProviderEnabled(String provider) {}
                    @Override public void onProviderDisabled(String provider) {}
                };
                lm.requestLocationUpdates(
                        LocationManager.PASSIVE_PROVIDER,
                        30_000L,
                        25f,
                        passiveLocationListener,
                        Looper.getMainLooper());
            }
        } catch (Throwable ex) {
            Log.w(TAG, "PASSIVE_PROVIDER listener failed: " + ex.getMessage());
        }
    }

    private static void handlePassiveLocation(Context app, Location loc) {
        try {
            if (app == null || loc == null) return;
            for (NotificationTriggerStore.Trigger t : NotificationTriggerStore.listByType(app, NotificationTriggerStore.TYPE_LOCATION)) {
                if (!t.enabled) continue;
                JSONObject cfg = t.getConfig();
                double lat = cfg.optDouble("latitude", Double.NaN);
                double lng = cfg.optDouble("longitude", Double.NaN);
                if (Double.isNaN(lat) || Double.isNaN(lng)) continue;
                float radiusM = (float) Math.max(30, Math.min(50000, cfg.optInt("radius_m", 150)));
                float[] dist = new float[1];
                Location.distanceBetween(loc.getLatitude(), loc.getLongitude(), lat, lng, dist);
                float d = dist[0];
                Boolean prev = lastLocationInside.get(t.id);
                if (prev == null) {
                    lastLocationInside.put(t.id, d <= radiusM);
                    continue;
                }
                // Hysteresis: enter at <= radiusM, exit at > radiusM + 15m to avoid boundary jitter
                if (!prev && d <= radiusM) {
                    lastLocationInside.put(t.id, true);
                    dispatchLocationTransition(app, t.id, true, loc, d);
                } else if (prev && d > radiusM + 15f) {
                    lastLocationInside.put(t.id, false);
                    dispatchLocationTransition(app, t.id, false, loc, d);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onGeofenceBroadcast(Context ctx, Intent intent) {
        if (ctx == null || intent == null) return;
        Context app = ctx.getApplicationContext();
        String triggerId = intent.getStringExtra(EXTRA_GEOFENCE_TRIGGER_ID);
        if (triggerId == null || triggerId.trim().isEmpty()) return;
        boolean entering = intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, true);
        Boolean prev = lastLocationInside.put(triggerId, entering);
        if (prev != null && prev == entering) {
            return; // Already handled by passive listener
        }
        LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        Location cur = getBestLastKnownLocation(lm);
        dispatchLocationTransition(app, triggerId, entering, cur, -1f);
    }

    private static void dispatchLocationTransition(Context app, String triggerId, boolean entering, Location loc, float distanceM) {
        try {
            final String evType = entering ? "enter" : "exit";
            JSONObject ev = new JSONObject();
            ev.put("location_event", evType);
            ev.put("entering", entering);
            if (loc != null) {
                ev.put("latitude", loc.getLatitude());
                ev.put("longitude", loc.getLongitude());
                ev.put("accuracy_m", loc.getAccuracy());
                ev.put("provider", loc.getProvider() != null ? loc.getProvider() : "fused");
            }
            if (distanceM >= 0f) {
                ev.put("distance_m", Math.round(distanceM));
            }
            NotificationTriggerStore.dispatchTriggers(
                    app,
                    NotificationTriggerStore.TYPE_LOCATION,
                    t -> {
                        if (!triggerId.equals(t.id)) return false;
                        String want = t.getConfig().optString("location_event", "enter").trim().toLowerCase(Locale.ROOT);
                        return want.equals(evType);
                    },
                    ev);
        } catch (Throwable ignored) {
        }
    }

}
