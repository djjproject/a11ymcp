package com.djjproject.a11ymcp;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Parcel;
import android.view.Surface;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;
import rikka.shizuku.Shizuku;

public class ShizukuBridge {
    public static final String UI_PREFS = "a11y_mcp_ui";
    public static final String PREF_LAUNCH_MODE = "launch_display_mode";
    public static final String PREF_PREFER_VIRTUAL_DISPLAY = "prefer_virtual_display";
    public static final String PREF_VD_DESKTOP_MODE = "vd_desktop_mode";
    public static final String PREF_VD_ISOLATE_FOCUS = "vd_isolate_focus";
    public static final String PREF_VD_SCREEN_OFF_RUN = "vd_screen_off_run";
    public static final String PREF_VD_SHOW_WINDOW = "vd_show_window";
    public static final String PREF_VD_WINDOW_MODE = "vd_window_mode";
    public static final String VD_WIN_ON = "on";
    public static final String VD_WIN_PILL = "pill";
    public static final String VD_WIN_BUBBLE = "bubble";
    public static final String VD_WIN_OFF = "off";
    public static final String PREF_VD_BACKEND = "vd_backend_mode";
    public static final String PREF_VD_DRIFT_RECOVERY = "vd_drift_recovery_enabled";
    public static final String PREF_SHIZUKU_AUTH_TOKEN = "shizuku_auth_token";
    public static final String MODE_MAIN = "main";
    public static final String MODE_VIRTUAL = "virtual";
    public static final String MODE_DESKTOP = "desktop";
    public static final String VD_BACKEND_AUTO = "auto";
    public static final String VD_BACKEND_LEGACY = "legacy";
    public static final String VD_BACKEND_VDM = "vdm";
    private static volatile String lastVdBackendActive = VD_BACKEND_LEGACY;
    private static volatile boolean initialized = false;
    private static final Object INIT_LOCK = new Object();
    private static final Object BIND_LOCK = new Object();
    private static final Object READY_WAIT_LOCK = new Object();
    private static final Object VD_READY_LOCK = new Object();

    public static void notifyVirtualDisplayReady() {
        synchronized (VD_READY_LOCK) {
            VD_READY_LOCK.notifyAll();
        }
    }

    public static int awaitVirtualDisplayReady(long timeoutMs) {
        int vd = getVirtualDisplayId();
        if (vd > 0) return vd;
        long deadline = android.os.SystemClock.uptimeMillis() + Math.max(0L, timeoutMs);
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            long rem = deadline - android.os.SystemClock.uptimeMillis();
            if (rem <= 0L) break;
            synchronized (VD_READY_LOCK) {
                try {
                    VD_READY_LOCK.wait(Math.min(120L, rem));
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            vd = getVirtualDisplayId();
            if (vd > 0) return vd;
        }
        return getVirtualDisplayId();
    }
    private static volatile IBinder remoteBinder = null;
    private static volatile IBinder cachedVdBinder = null;
    private static volatile int cachedVirtualDisplayId = -1;
    private static volatile long cachedVdVerifiedAtMs = 0L;

    public static void invalidateVirtualDisplayCache() {
        cachedVirtualDisplayId = -1;
        cachedVdBinder = null;
        cachedVdVerifiedAtMs = 0L;
    }
    private static volatile String lastVdFailureReason = "";

    public static void setLastVdFailureReason(String reason) {
        String r = reason != null ? reason.trim() : "";
        lastVdFailureReason = r;
        if (!r.isEmpty()) {
            android.util.Log.w("A11yMCP-VD", r);
        }
    }

    public static String getLastVdFailureReason() {
        return lastVdFailureReason;
    }
    private static volatile CountDownLatch bindLatch = null;
    private static volatile String activeVdPackage = "";
    private static volatile int activeVdUserId = -1;

    public static String encodePkgWithUser(String pkg, int userId) {
        if (pkg == null) return "";
        String clean = pkg.trim();
        if (clean.isEmpty()) return "";
        return userId >= 0 ? (userId + ":" + clean) : clean;
    }

    public static int getActiveVdUserId() {
        return activeVdUserId;
    }
    private static final java.util.concurrent.ConcurrentHashMap<String, String> LAUNCH_COMPONENT_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ExecutorService BG_LAUNCH_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static volatile boolean everConnected = false;
    private static volatile long lastBindAttemptMs = 0L;
    private static volatile ShellListener shellListener = null;

    public interface ShellListener {
        void onShizukuConnected();
        void onShizukuDisconnected();
    }

    public static void setShellListener(ShellListener listener) {
        shellListener = listener;
    }

    public static boolean isEverConnected() {
        return everConnected;
    }

    public static IBinder getRemoteBinder() {
        return remoteBinder;
    }

    private static volatile long lastA11yRestoreAttemptMs = 0L;
    private static final Object A11Y_RESTORE_LOCK = new Object();

    public static String getLaunchMode(Context ctx) {
        if (ctx == null) return MODE_VIRTUAL;
        if (McpToolConfig.isLiteFlavor(ctx)) {
            return MODE_MAIN;
        }
        android.content.SharedPreferences sp = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE);
        String m = sp.getString(PREF_LAUNCH_MODE, "");
        if (MODE_MAIN.equals(m) || MODE_VIRTUAL.equals(m) || MODE_DESKTOP.equals(m)) {
            return m;
        }
        if (!sp.getBoolean(PREF_PREFER_VIRTUAL_DISPLAY, true)) {
            return MODE_MAIN;
        }
        return sp.getBoolean(PREF_VD_DESKTOP_MODE, false) ? MODE_DESKTOP : MODE_VIRTUAL;
    }

    public static void setLaunchMode(Context ctx, String mode) {
        if (ctx == null) return;
        String norm = MODE_MAIN.equals(mode) ? MODE_MAIN
                : (MODE_DESKTOP.equals(mode) ? MODE_DESKTOP : MODE_VIRTUAL);
        boolean useVirtual = !MODE_MAIN.equals(norm);
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_LAUNCH_MODE, norm)
                .putBoolean(PREF_PREFER_VIRTUAL_DISPLAY, useVirtual)
                .putBoolean(PREF_VD_DESKTOP_MODE, MODE_DESKTOP.equals(norm))
                .putBoolean(PREF_VD_ISOLATE_FOCUS, useVirtual)
                .apply();
        if (!useVirtual) {
            clearActiveVdPackage();
            BackgroundMuteManager.getInstance().restoreAll(ctx);
        }
    }

    public static String getEffectiveLaunchMode(Context ctx) {
        String configured = getLaunchMode(ctx);
        if (MODE_MAIN.equals(configured)) {
            return MODE_MAIN;
        }
        if (!ShellBackendRegistry.get().hasPermission() && !hasPermission()) {
            return MODE_MAIN;
        }
        return configured;
    }

    public static boolean isUsingVirtualDisplay(Context ctx) {
        return !MODE_MAIN.equals(getLaunchMode(ctx));
    }

    public static boolean isDesktopVirtualDisplay(Context ctx) {
        return MODE_DESKTOP.equals(getLaunchMode(ctx));
    }

    public static boolean isVdIsolateFocus(Context ctx) {
        if (ctx == null) return true;
        if (MODE_MAIN.equals(getLaunchMode(ctx))) {
            return false;
        }
        return ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_VD_ISOLATE_FOCUS, true);
    }

    public static void setVdIsolateFocus(Context ctx, boolean isolate) {
        if (ctx == null) return;
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_VD_ISOLATE_FOCUS, isolate)
                .apply();
    }

    public static boolean isVdScreenOffRun(Context ctx) {
        if (ctx == null || McpToolConfig.isLiteFlavor(ctx)) return false;
        return ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_VD_SCREEN_OFF_RUN, true);
    }

    public static void setVdScreenOffRun(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_VD_SCREEN_OFF_RUN, enabled)
                .apply();
    }

    public static String getVdWindowMode(Context ctx) {
        if (ctx == null) return VD_WIN_PILL;
        android.content.SharedPreferences sp = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE);
        String m = sp.getString(PREF_VD_WINDOW_MODE, null);
        if (VD_WIN_ON.equals(m) || VD_WIN_PILL.equals(m) || VD_WIN_BUBBLE.equals(m) || VD_WIN_OFF.equals(m)) {
            return m;
        }
        return VD_WIN_PILL;
    }

    public static void setVdWindowMode(Context ctx, String mode) {
        if (ctx == null) return;
        String norm = (VD_WIN_ON.equals(mode) || VD_WIN_PILL.equals(mode)
                || VD_WIN_BUBBLE.equals(mode) || VD_WIN_OFF.equals(mode))
                ? mode
                : VD_WIN_PILL;
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_VD_WINDOW_MODE, norm)
                .putBoolean(PREF_VD_SHOW_WINDOW, VD_WIN_ON.equals(norm))
                .apply();
    }

    public static boolean isVdShowWindow(Context ctx) {
        return VD_WIN_ON.equals(getVdWindowMode(ctx));
    }

    public static void setVdShowWindow(Context ctx, boolean show) {
        setVdWindowMode(ctx, show ? VD_WIN_ON : VD_WIN_PILL);
    }

    public static String getVdBackendMode(Context ctx) {
        if (ctx == null) return VD_BACKEND_AUTO;
        String m = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getString(PREF_VD_BACKEND, VD_BACKEND_AUTO);
        if (VD_BACKEND_LEGACY.equals(m) || VD_BACKEND_VDM.equals(m)) {
            return m;
        }
        return VD_BACKEND_AUTO;
    }

    public static void setVdBackendMode(Context ctx, String mode) {
        if (ctx == null) return;
        String norm = VD_BACKEND_LEGACY.equals(mode) ? VD_BACKEND_LEGACY
                : (VD_BACKEND_VDM.equals(mode) ? VD_BACKEND_VDM : VD_BACKEND_AUTO);
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_VD_BACKEND, norm)
                .apply();
    }

    public static String getLastVdBackendActive() {
        return lastVdBackendActive;
    }

    public static boolean isVdDriftRecoveryEnabled(Context ctx) {
        if (ctx == null || McpToolConfig.isLiteFlavor(ctx)) return false;
        return ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_VD_DRIFT_RECOVERY, true);
    }

    public static void setVdDriftRecoveryEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_VD_DRIFT_RECOVERY, enabled)
                .apply();
    }

    public static String getShizukuAuthToken(Context ctx) {
        if (ctx == null) return "";
        String t = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getString(PREF_SHIZUKU_AUTH_TOKEN, "");
        return t != null ? t.trim() : "";
    }

    public static void setShizukuAuthToken(Context ctx, String token) {
        if (ctx == null) return;
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_SHIZUKU_AUTH_TOKEN, token != null ? token.trim() : "")
                .apply();
    }

    /**
     * When screen-off/locked VD execution is enabled and the physical display is currently
     * Dozing/OFF (!isInteractive), briefly wake the display group at dim brightness WITHOUT
     * unlocking the keyguard so the VirtualDisplay transitions to STATE_ON and AccessibilityService
     * can read/interact with its UI tree.
     */
    public static boolean isDisplayStrictlyOn(Context ctx, int displayId) {
        if (ctx == null || displayId < 0) return false;
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                android.view.Display d = dm.getDisplay(displayId);
                if (d != null) {
                    return d.getState() == android.view.Display.STATE_ON;
                }
            }
            if (displayId == android.view.Display.DEFAULT_DISPLAY) {
                android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                return pm != null && pm.isInteractive();
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static boolean isMainScreenStrictlyOn(Context ctx) {
        return isDisplayStrictlyOn(ctx, android.view.Display.DEFAULT_DISPLAY);
    }

    public static void ensureDisplayAwakeForDisplay(Context ctx, int displayId) {
        if (ctx == null || displayId <= 0 || !isVdScreenOffRun(ctx)) {
            return;
        }
        try {
            if (isDisplayStrictlyOn(ctx, displayId)) {
                return;
            }
            // Wake ONLY the target Virtual Display group without waking Display 0.
            if (hasPermission()) {
                execShell(ctx, "input -d " + displayId + " keyevent 224 >/dev/null 2>&1 || true");
            }
        } catch (Throwable ignored) {
        }
    }

    public static void ensureDisplayAwakeForVd(Context ctx) {
        if (ctx == null || !isVdScreenOffRun(ctx) || !isUsingVirtualDisplay(ctx)) {
            return;
        }
        int vdId = getVirtualDisplayId();
        if (vdId > 0) {
            ensureDisplayAwakeForDisplay(ctx, vdId);
        }
    }

    public static void setDesktopVirtualDisplay(Context ctx, boolean desktop) {
        setLaunchMode(ctx, desktop ? MODE_DESKTOP : MODE_VIRTUAL);
    }

    public static boolean isPreferVirtualDisplay(Context ctx) {
        return !MODE_MAIN.equals(getLaunchMode(ctx));
    }

    public static void setPreferVirtualDisplay(Context ctx, boolean preferVirtual) {
        if (!preferVirtual) {
            setLaunchMode(ctx, MODE_MAIN);
        } else {
            setLaunchMode(ctx, isDesktopVirtualDisplay(ctx) ? MODE_DESKTOP : MODE_VIRTUAL);
        }
    }

    public static String getActiveVdPackage() {
        return activeVdPackage;
    }

    public static void setActiveVdPackage(String pkg) {
        setActiveVdPackage(pkg, -1);
    }

    public static void setActiveVdPackage(String pkg, int userId) {
        String clean = pkg != null ? pkg.trim() : "";
        int uid = userId;
        int colon = clean.indexOf(':');
        if (colon > 0 && uid < 0) {
            try {
                uid = Integer.parseInt(clean.substring(0, colon).trim());
                clean = clean.substring(colon + 1).trim();
            } catch (NumberFormatException ignored) {
            }
        }
        activeVdPackage = clean;
        activeVdUserId = uid;
        syncActiveVdPkgToShizuku(encodePkgWithUser(clean, uid));
    }

    public static void clearActiveVdPackage() {
        activeVdPackage = "";
        activeVdUserId = -1;
        syncActiveVdPkgToShizuku("");
    }

    private static void syncActiveVdPkgToShizuku(String pkg) {
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(pkg != null ? pkg : "");
            b.transact(ShizukuControlService.TX_SET_ACTIVE_VD_PKG, data, reply, 0);
            reply.readException();
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            remoteBinder = service;
            everConnected = true;
            lastBindAttemptMs = 0L;
            ShellBackendRegistry.preferShizukuIfAvailable();
            CountDownLatch l = bindLatch;
            if (l != null) l.countDown();
            synchronized (READY_WAIT_LOCK) {
                READY_WAIT_LOCK.notifyAll();
            }
            ShellListener sl = shellListener;
            if (sl != null) {
                sl.onShizukuConnected();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            remoteBinder = null;
            lastBindAttemptMs = 0L;
            invalidateVirtualDisplayCache();
            VirtualDisplayOverlay.onShizukuDisconnected();
            ShellListener sl = shellListener;
            if (sl != null) {
                sl.onShizukuDisconnected();
            }
        }
    };

    public static void init() {
        if (initialized) return;
        synchronized (INIT_LOCK) {
            if (initialized) return;
            initialized = true;
            Shizuku.addBinderReceivedListener(() -> {
                lastBindAttemptMs = 0L;
                if (hasPermission()) {
                    ShellBackendRegistry.preferShizukuIfAvailable();
                    ShellListener sl = shellListener;
                    if (sl != null) {
                        sl.onShizukuConnected();
                    }
                }
            });
            Shizuku.addBinderDeadListener(() -> {
                remoteBinder = null;
                lastBindAttemptMs = 0L;
                invalidateVirtualDisplayCache();
                VirtualDisplayOverlay.onShizukuDisconnected();
                ShellListener sl = shellListener;
                if (sl != null) {
                    sl.onShizukuDisconnected();
                }
            });
        }
    }

    private static volatile boolean liteDisabled = false;

    public static void setLiteDisabled(boolean disabled) {
        liteDisabled = disabled;
    }

    public static boolean isAvailable() {
        if (liteDisabled) return false;
        init();
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        if (liteDisabled || !isAvailable()) return false;
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static JSONObject controlShizuku(Context ctx, String action, int waitMs) throws Exception {
        return controlShizuku(ctx, action, waitMs, false);
    }

    private static android.content.pm.ResolveInfo findExportedReceiver(
            PackageManager pm, String pkg, String... actions) {
        if (pm == null || pkg == null || pkg.isEmpty()) return null;
        for (String act : actions) {
            if (act == null || act.isEmpty()) continue;
            android.content.Intent probe = new android.content.Intent(act).setPackage(pkg);
            java.util.List<android.content.pm.ResolveInfo> list = pm.queryBroadcastReceivers(probe, 0);
            if (list != null) {
                for (android.content.pm.ResolveInfo ri : list) {
                    if (ri != null && ri.activityInfo != null && ri.activityInfo.exported) {
                        return ri;
                    }
                }
            }
        }
        return null;
    }

    private static String findInstalledShizukuPackage(PackageManager pm) {
        if (pm == null) return "";
        String[] known = new String[] { "moe.shizuku.privileged.api" };
        for (String k : known) {
            try {
                pm.getPackageInfo(k, 0);
                return k;
            } catch (Throwable ignored) {
            }
        }
        try {
            java.util.List<android.content.pm.PackageInfo> pkgs = pm.getInstalledPackages(0);
            if (pkgs != null) {
                for (android.content.pm.PackageInfo pi : pkgs) {
                    if (pi != null && pi.packageName != null
                            && pi.packageName.toLowerCase(java.util.Locale.ROOT).contains("shizuku")) {
                        return pi.packageName;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static JSONObject controlShizuku(Context ctx, String action, int waitMs, boolean openAppFallback) throws Exception {
        return controlShizuku(ctx, action, waitMs, openAppFallback, "");
    }

    public static JSONObject controlShizuku(
            Context ctx, String action, int waitMs, boolean openAppFallback, String authTokenOverride) throws Exception {
        JSONObject res = new JSONObject();
        String act = action != null ? action.trim().toLowerCase(java.util.Locale.ROOT) : "status";
        if (McpToolConfig.isLiteFlavor(ctx)) {
            res.put("ok", false);
            res.put("error", "Shizuku control is only supported in Full build");
            return res;
        }
        PackageManager pm = ctx.getPackageManager();
        String pkg = findInstalledShizukuPackage(pm);
        boolean installed = !pkg.isEmpty();
        String verName = "";
        if (installed) {
            try {
                android.content.pm.PackageInfo pi = pm.getPackageInfo(pkg, 0);
                if (pi != null && pi.versionName != null) verName = pi.versionName;
            } catch (Throwable ignored) {
            }
        }

        android.content.pm.ResolveInfo startRecv = installed
                ? findExportedReceiver(pm, pkg, pkg + ".START", "moe.shizuku.privileged.api.START")
                : null;
        android.content.pm.ResolveInfo stopRecv = installed
                ? findExportedReceiver(pm, pkg, pkg + ".STOP", "moe.shizuku.privileged.api.STOP")
                : null;

        String effectiveToken = (authTokenOverride != null && !authTokenOverride.trim().isEmpty())
                ? authTokenOverride.trim()
                : getShizukuAuthToken(ctx);

        res.put("shizuku_installed", installed);
        res.put("shizuku_package", pkg);
        res.put("shizuku_version", verName);
        res.put("supports_start_broadcast", startRecv != null);
        res.put("supports_stop_broadcast", stopRecv != null);
        res.put("auth_token_configured", !effectiveToken.isEmpty());

        int maxWait = waitMs > 0 ? Math.min(waitMs, 15000) : ("start".equals(act) ? 5000 : 3000);
        if ("start".equals(act)) {
            if (!installed) {
                res.put("ok", false);
                res.put("error", "Shizuku app is not installed");
            } else if (startRecv == null) {
                res.put("ok", false);
                res.put("supports_broadcast_control", false);
                res.put("error", "Installed Shizuku (" + verName + ") does not export a START broadcast receiver. Recommend Shizuku v13.7.0-thedjchi.");
                if (openAppFallback) {
                    res.put("opened_shizuku_app", launchOnMainDisplay(ctx, pkg, ""));
                }
            } else if (effectiveToken.isEmpty()) {
                res.put("ok", false);
                res.put("error", "Shizuku auth token is not set. Copy the auth token from Shizuku app and save it in A11yMCP Auth tab (or pass auth_token).");
                if (openAppFallback) {
                    res.put("opened_shizuku_app", launchOnMainDisplay(ctx, pkg, ""));
                }
            } else {
                String sendAction = pkg + ".START";
                android.content.Intent intent = new android.content.Intent(sendAction);
                intent.setPackage(startRecv.activityInfo.packageName);
                intent.setComponent(new ComponentName(startRecv.activityInfo.packageName, startRecv.activityInfo.name));
                intent.putExtra("auth", effectiveToken);
                ctx.sendBroadcast(intent);
                long deadline = System.currentTimeMillis() + maxWait;
                while (System.currentTimeMillis() < deadline) {
                    if (isAvailable() && hasPermission()) {
                        break;
                    }
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                boolean started = isAvailable();
                res.put("ok", started);
                if (!started) {
                    res.put("error", "Shizuku did not start within timeout (invalid auth token or Shizuku busy)");
                }
                res.put("broadcast_sent", sendAction);
                res.put("receiver_component", startRecv.activityInfo.packageName + "/" + startRecv.activityInfo.name);
            }
        } else if ("stop".equals(act)) {
            if (!installed) {
                res.put("ok", false);
                res.put("error", "Shizuku app is not installed");
            } else if (stopRecv == null) {
                res.put("ok", false);
                res.put("supports_broadcast_control", false);
                res.put("error", "Installed Shizuku (" + verName + ") does not export a STOP broadcast receiver. Recommend Shizuku v13.7.0-thedjchi.");
                if (openAppFallback) {
                    res.put("opened_shizuku_app", launchOnMainDisplay(ctx, pkg, ""));
                }
            } else if (effectiveToken.isEmpty()) {
                res.put("ok", false);
                res.put("error", "Shizuku auth token is not set. Copy the auth token from Shizuku app and save it in A11yMCP Auth tab (or pass auth_token).");
                if (openAppFallback) {
                    res.put("opened_shizuku_app", launchOnMainDisplay(ctx, pkg, ""));
                }
            } else {
                VirtualDisplayOverlay.close(ctx);
                String sendAction = pkg + ".STOP";
                android.content.Intent intent = new android.content.Intent(sendAction);
                intent.setPackage(stopRecv.activityInfo.packageName);
                intent.setComponent(new ComponentName(stopRecv.activityInfo.packageName, stopRecv.activityInfo.name));
                intent.putExtra("auth", effectiveToken);
                ctx.sendBroadcast(intent);
                long deadline = System.currentTimeMillis() + maxWait;
                while (System.currentTimeMillis() < deadline) {
                    if (!isAvailable()) {
                        break;
                    }
                    try {
                        Thread.sleep(200L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                boolean stopped = !isAvailable();
                res.put("ok", stopped);
                if (!stopped) {
                    res.put("error", "Shizuku did not stop within timeout (invalid auth token or Shizuku busy)");
                }
                res.put("broadcast_sent", sendAction);
                res.put("receiver_component", stopRecv.activityInfo.packageName + "/" + stopRecv.activityInfo.name);
            }
        } else if ("status".equals(act)) {
            res.put("ok", true);
        } else {
            res.put("ok", false);
            res.put("error", "Unsupported action: " + act + " (use start, stop, or status)");
            return res;
        }
        res.put("action", act);
        res.put("shizuku_available", isAvailable());
        res.put("shizuku_permission", hasPermission());
        res.put("effective_display_mode", getEffectiveLaunchMode(ctx));
        res.put("lite_fallback", !hasPermission());
        return res;
    }

    public static void requestPermission(int requestCode) {
        if (!isAvailable()) return;
        try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(requestCode);
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean isUserServiceBound() {
        return remoteBinder != null && remoteBinder.pingBinder();
    }

    public static boolean ensureBoundBeforeAction(Context ctx, long timeoutMs) {
        if (liteDisabled || ctx == null || McpToolConfig.isLiteFlavor(ctx)) return false;
        if (isUserServiceBound()) return true;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return false;
        }
        if (!hasPermission()) return false;
        long now = System.currentTimeMillis();
        if (now - lastBindAttemptMs >= 2500L) {
            lastBindAttemptMs = now;
            if (ensureService(ctx) != null) {
                return true;
            }
        }
        long deadline = System.currentTimeMillis() + Math.max(200L, timeoutMs);
        synchronized (READY_WAIT_LOCK) {
            while (!isUserServiceBound()) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) break;
                try {
                    READY_WAIT_LOCK.wait(rem);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return isUserServiceBound();
    }

    public static IBinder ensureService(Context ctx) {
        if (liteDisabled || McpToolConfig.isLiteFlavor(ctx)) return null;
        if (isUserServiceBound()) return remoteBinder;
        if (!hasPermission()) return null;
        synchronized (BIND_LOCK) {
            if (isUserServiceBound()) return remoteBinder;
            if (remoteBinder != null) {
                remoteBinder = null;
                invalidateVirtualDisplayCache();
            }
            if (!hasPermission()) return null;
            bindLatch = new CountDownLatch(1);
            try {
                Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                        new ComponentName(ctx.getPackageName(), ShizukuControlService.class.getName()))
                        .daemon(false)
                        .processNameSuffix("shizuku")
                        .debuggable(false)
                        .version(1);
                Shizuku.bindUserService(args, conn);
                bindLatch.await(5, TimeUnit.SECONDS);
            } catch (Throwable ignored) {
            }
            return remoteBinder;
        }
    }

    public static String execShell(Context ctx, String cmd) {
        IBinder b = ensureService(ctx);
        if (b == null) return "{\"exit\":-1,\"stderr\":\"Shizuku unavailable or permission denied\"}";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(cmd);
            b.transact(ShizukuControlService.TX_EXEC, data, reply, 0);
            reply.readException();
            return reply.readString();
        } catch (Exception e) {
            return "{\"exit\":-1,\"stderr\":\"" + e.toString().replace("\"", "'") + "\"}";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String createVirtualDisplay(Context ctx, int width, int height, int dpi, Surface surface) {
        if (surface == null || !surface.isValid()) {
            setLastVdFailureReason("createVirtualDisplay: surface is null or invalid");
            return "{\"ok\":false,\"error\":\"VirtualDisplay surface invalid\"}";
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            IBinder b = ensureService(ctx);
            if (b == null) {
                setLastVdFailureReason("createVirtualDisplay: ensureService returned null (avail="
                        + isAvailable() + ", perm=" + hasPermission() + ", attempt=" + attempt + ")");
                return "{\"ok\":false,\"error\":\"Shizuku unavailable or permission denied\"}";
            }
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
                data.writeInt(width);
                data.writeInt(height);
                data.writeInt(dpi);
                data.writeInt(1);
                surface.writeToParcel(data, 0);
                data.writeInt(isVdIsolateFocus(ctx) ? 1 : 0);
                data.writeInt(isVdScreenOffRun(ctx) ? 1 : 0);
                data.writeString(getVdBackendMode(ctx));
                b.transact(ShizukuControlService.TX_CREATE_VD, data, reply, 0);
                reply.readException();
                String res = reply.readString();
                try {
                    JSONObject jo = new JSONObject(res);
                    String bName = jo.optString("backend", "");
                    if (!bName.isEmpty()) {
                        lastVdBackendActive = bName;
                    }
                    if (jo.optBoolean("ok", false)) {
                        int did = jo.optInt("display_id", -1);
                        if (did > 0) {
                            cachedVirtualDisplayId = did;
                            cachedVdBinder = b;
                            cachedVdVerifiedAtMs = android.os.SystemClock.uptimeMillis();
                            lastVdFailureReason = "";
                        }
                        notifyVirtualDisplayReady();
                    } else {
                        setLastVdFailureReason("createVirtualDisplay failed: " + jo.optString("error", res));
                    }
                } catch (Exception ignored) {
                }
                return res;
            } catch (android.os.DeadObjectException doe) {
                remoteBinder = null;
                lastBindAttemptMs = 0L;
                invalidateVirtualDisplayCache();
                if (attempt == 0) {
                    continue;
                }
                setLastVdFailureReason("createVirtualDisplay DeadObjectException after retry: " + doe);
                return "{\"ok\":false,\"error\":\"" + doe.toString().replace("\"", "'") + "\"}";
            } catch (Exception e) {
                if (!b.pingBinder()) {
                    remoteBinder = null;
                    lastBindAttemptMs = 0L;
                    invalidateVirtualDisplayCache();
                    if (attempt == 0) {
                        continue;
                    }
                }
                setLastVdFailureReason("createVirtualDisplay exception: " + e);
                return "{\"ok\":false,\"error\":\"" + e.toString().replace("\"", "'") + "\"}";
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        return "{\"ok\":false,\"error\":\"createVirtualDisplay retry exhausted\"}";
    }

    public static boolean setSurface(Context ctx, Surface surface) {
        IBinder b = ensureService(ctx);
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            if (surface != null) {
                data.writeInt(1);
                surface.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            b.transact(ShizukuControlService.TX_SET_SURFACE, data, reply, 0);
            reply.readException();
            return reply.readInt() == 1;
        } catch (Exception e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static final int MAX_EXTRA_VIRTUAL_DISPLAYS = ShizukuControlService.MAX_EXTRA_VDS;
    public static final String PREF_MAX_EXTRA_VDS = "vd_max_extra_count";

    public static int getMaxExtraVirtualDisplays(Context ctx) {
        if (ctx == null) return MAX_EXTRA_VIRTUAL_DISPLAYS;
        int v = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getInt(PREF_MAX_EXTRA_VDS, MAX_EXTRA_VIRTUAL_DISPLAYS);
        return Math.max(1, Math.min(v, 8));
    }

    public static void setMaxExtraVirtualDisplays(Context ctx, int count) {
        if (ctx == null) return;
        int clamped = Math.max(1, Math.min(count, 8));
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(PREF_MAX_EXTRA_VDS, clamped)
                .apply();
    }

    public static final String PREF_EXTRA_VD_IDLE_TIMEOUT_MIN = "vd_extra_idle_timeout_min";
    public static final int DEFAULT_EXTRA_VD_IDLE_TIMEOUT_MIN = 30;

    public static int getExtraVdIdleTimeoutMin(Context ctx) {
        if (ctx == null) return DEFAULT_EXTRA_VD_IDLE_TIMEOUT_MIN;
        int v = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getInt(PREF_EXTRA_VD_IDLE_TIMEOUT_MIN, DEFAULT_EXTRA_VD_IDLE_TIMEOUT_MIN);
        return Math.max(0, Math.min(v, 240));
    }

    public static void setExtraVdIdleTimeoutMin(Context ctx, int minutes) {
        if (ctx == null) return;
        int clamped = Math.max(0, Math.min(minutes, 240));
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(PREF_EXTRA_VD_IDLE_TIMEOUT_MIN, clamped)
                .apply();
        syncExtraVdIdleTimeoutToShizuku(clamped);
    }

    public static void syncExtraVdIdleTimeoutToShizuku(int minutes) {
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(minutes);
            b.transact(ShizukuControlService.TX_SET_EXTRA_VD_IDLE_TIMEOUT, data, reply, 0);
            reply.readException();
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static void touchExtraVdActivity(int displayId) {
        if (displayId <= 0 || displayId == getVirtualDisplayId()) return;
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            b.transact(ShizukuControlService.TX_TOUCH_EXTRA_VD_ACTIVITY, data, reply, 0);
            reply.readException();
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static int[] getDeviceDisplayMetrics(Context ctx) {
        int w = 1080;
        int h = 2400;
        int dpi = 420;
        if (ctx != null) {
            try {
                android.view.WindowManager wm = (android.view.WindowManager)
                        ctx.getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
                if (wm != null && wm.getDefaultDisplay() != null) {
                    android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                    wm.getDefaultDisplay().getRealMetrics(dm);
                    int sw = Math.min(dm.widthPixels, dm.heightPixels);
                    int sh = Math.max(dm.widthPixels, dm.heightPixels);
                    if (sw > 0 && sh > 0) {
                        w = sw;
                        h = sh;
                    }
                    if (dm.densityDpi >= 120) {
                        dpi = Math.max(160, dm.densityDpi);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return new int[]{w, h, dpi};
    }

    public static String createExtraVirtualDisplay(
            Context ctx,
            int width,
            int height,
            int dpi,
            String label,
            boolean desktopMode) {
        IBinder b = ensureService(ctx);
        if (b == null) {
            return "{\"ok\":false,\"error\":\"Shizuku unavailable\"}";
        }
        int effW = width;
        int effH = height;
        int effDpi = dpi;
        if (desktopMode) {
            if (effW <= 0) effW = 1920;
            if (effH <= 0) effH = 1080;
            if (effDpi <= 0) effDpi = 240;
        } else if (effW <= 0 || effH <= 0 || effDpi <= 0) {
            int[] dev = getDeviceDisplayMetrics(ctx);
            if (effW <= 0) effW = dev[0];
            if (effH <= 0) effH = dev[1];
            if (effDpi <= 0) effDpi = dev[2];
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(effW);
            data.writeInt(effH);
            data.writeInt(effDpi);
            data.writeString(label != null ? label : "");
            data.writeInt(isVdIsolateFocus(ctx) ? 1 : 0);
            data.writeInt(isVdScreenOffRun(ctx) ? 1 : 0);
            data.writeInt(desktopMode ? 1 : 0);
            data.writeInt(getMaxExtraVirtualDisplays(ctx));
            data.writeInt(getExtraVdIdleTimeoutMin(ctx));
            b.transact(ShizukuControlService.TX_CREATE_EXTRA_VD, data, reply, 0);
            reply.readException();
            String res = reply.readString();
            if (res != null && isVdScreenOffRun(ctx)) {
                try {
                    JSONObject jo = new JSONObject(res);
                    int createdDid = jo.optInt("display_id", -1);
                    if (jo.optBoolean("ok", false) && createdDid > 0) {
                        ensureDisplayAwakeForDisplay(ctx, createdDid);
                    }
                } catch (Exception ignored) {
                }
            }
            return res != null ? res : "{\"ok\":false,\"error\":\"empty_response\"}";
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + e.toString().replace("\"", "'") + "\"}";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static org.json.JSONArray listVirtualDisplaysOrNull() {
        return listVirtualDisplaysOrNull(null);
    }

    public static org.json.JSONArray listVirtualDisplaysOrNull(Context ctx) {
        boolean canRebind = ctx != null
                && android.os.Looper.myLooper() != android.os.Looper.getMainLooper();
        for (int attempt = 0; attempt < 2; attempt++) {
            IBinder b = remoteBinder;
            if (b == null || !b.pingBinder()) {
                if (canRebind) {
                    b = ensureService(ctx);
                }
                if (b == null || !b.pingBinder()) {
                    return null;
                }
            }
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
                boolean ok = b.transact(ShizukuControlService.TX_LIST_VDS, data, reply, 0);
                if (!ok) {
                    if (canRebind && attempt == 0 && !b.pingBinder()) {
                        remoteBinder = null;
                        lastBindAttemptMs = 0L;
                        continue;
                    }
                    return null;
                }
                reply.readException();
                String raw = reply.readString();
                return (raw != null && !raw.isEmpty()) ? new org.json.JSONArray(raw) : new org.json.JSONArray();
            } catch (android.os.DeadObjectException doe) {
                remoteBinder = null;
                lastBindAttemptMs = 0L;
                invalidateVirtualDisplayCache();
                if (canRebind && attempt == 0) {
                    continue;
                }
                return null;
            } catch (Exception ignored) {
                if (canRebind && attempt == 0 && !b.pingBinder()) {
                    remoteBinder = null;
                    lastBindAttemptMs = 0L;
                    continue;
                }
                return null;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        return null;
    }

    public static org.json.JSONArray listVirtualDisplays() {
        org.json.JSONArray arr = listVirtualDisplaysOrNull();
        return arr != null ? arr : new org.json.JSONArray();
    }

    public static boolean destroyExtraVirtualDisplay(int displayId) {
        return destroyExtraVirtualDisplay(null, displayId);
    }

    public static boolean destroyExtraVirtualDisplay(Context ctx, int displayId) {
        if (ctx != null && displayId > 0) {
            BackgroundMuteManager.getInstance().onVdClosed(ctx, displayId);
        }
        if (displayId <= 0) {
            return false;
        }
        IBinder b = remoteBinder;
        if ((b == null || !b.pingBinder())
                && ctx != null
                && android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            b = ensureService(ctx);
        }
        if (b == null || !b.pingBinder()) {
            return false;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            boolean ok = b.transact(ShizukuControlService.TX_DESTROY_EXTRA_VD, data, reply, 0);
            if (!ok) return false;
            reply.readException();
            return reply.readInt() != 0;
        } catch (Exception ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean setExtraVdSurface(int displayId, Surface surface) {
        if (displayId <= 0) return false;
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            if (surface != null && surface.isValid()) {
                data.writeInt(1);
                surface.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            boolean ok = b.transact(ShizukuControlService.TX_SET_EXTRA_VD_SURFACE, data, reply, 0);
            if (!ok) return false;
            reply.readException();
            return reply.readInt() == 1;
        } catch (Exception ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static byte[] captureExtraVdThumbnail(int displayId, int maxWidth) {
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder() || displayId <= 0) {
            return null;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            data.writeInt(maxWidth);
            boolean ok = b.transact(ShizukuControlService.TX_CAPTURE_EXTRA_VD_THUMB, data, reply, 0);
            if (!ok) return null;
            reply.readException();
            return reply.createByteArray();
        } catch (Exception ignored) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String moveExtraVdToMain(Context ctx, int displayId, String pkgFilter) {
        IBinder b = ensureService(ctx);
        if (b == null || displayId <= 0) {
            return "{\"ok\":false,\"error\":\"Shizuku unavailable\"}";
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            data.writeString(pkgFilter != null ? pkgFilter : "");
            boolean txOk = b.transact(ShizukuControlService.TX_MOVE_EXTRA_VD_TO_MAIN, data, reply, 0);
            if (!txOk) {
                return "{\"ok\":false,\"error\":\"transact_failed\"}";
            }
            reply.readException();
            String res = reply.readString();
            if (res != null && ctx != null) {
                try {
                    JSONObject jo = new JSONObject(res);
                    if (jo.optBoolean("ok", false)) {
                        String movedPkg = jo.optString("package", "");
                        BackgroundMuteManager.getInstance().onVdClosed(ctx, displayId);
                        if (!movedPkg.isEmpty()) {
                            BackgroundMuteManager.getInstance().onMainDisplayForeground(ctx, movedPkg);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            return res != null ? res : "{\"ok\":false,\"error\":\"empty_response\"}";
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + e.toString().replace("\"", "'") + "\"}";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean pushAppBackToExtraVd(Context ctx, int displayId, String pkg, int userId) {
        if (ctx == null || displayId <= 0 || pkg == null || pkg.trim().isEmpty()) {
            return false;
        }
        return launchOnSpecificVirtualDisplay(ctx, displayId, pkg.trim(), "", userId);
    }

    public static int destroyAllExtraVirtualDisplays(Context ctx) {
        org.json.JSONArray arr = listVirtualDisplaysOrNull(ctx);
        if (arr == null) return -1;
        int closed = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null || item.optBoolean("is_primary", false)) continue;
            int did = item.optInt("display_id", -1);
            if (did > 0 && destroyExtraVirtualDisplay(ctx, did)) {
                closed++;
            }
        }
        return closed;
    }

    public static int destroyAllVirtualDisplays(Context ctx) {
        clearActiveVdPackage();
        invalidateVirtualDisplayCache();
        BackgroundMuteManager.getInstance().restoreAll(ctx);
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) {
            return -1;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            boolean ok = b.transact(ShizukuControlService.TX_DESTROY_ALL_VDS, data, reply, 0);
            if (!ok) return -1;
            reply.readException();
            return reply.readInt();
        } catch (Exception ignored) {
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean isManagedVirtualDisplay(int displayId) {
        return isManagedVirtualDisplay(null, displayId);
    }

    public static boolean isManagedVirtualDisplay(Context ctx, int displayId) {
        if (displayId <= 0) return false;
        if (getVirtualDisplayId() == displayId) return true;
        org.json.JSONArray arr = listVirtualDisplaysOrNull(ctx);
        if (arr == null) return false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item != null && item.optInt("display_id", -1) == displayId) {
                return true;
            }
        }
        return false;
    }

    public static void setExtraVdPackage(int displayId, String pkg, int userId) {
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder() || displayId <= 0) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            data.writeString(encodePkgWithUser(pkg, userId));
            b.transact(ShizukuControlService.TX_SET_EXTRA_VD_PKG, data, reply, 0);
            reply.readException();
        } catch (Exception ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static final Pattern SAFE_PKG_PATTERN = Pattern.compile("^[A-Za-z0-9._]+$");
    private static final Pattern SAFE_COMP_PATTERN = Pattern.compile("^[A-Za-z0-9._$/]+$");

    public static boolean launchOnSpecificVirtualDisplay(Context ctx, int displayId, String pkg, String activity, int userId) {
        if (displayId <= 0 || pkg == null || pkg.trim().isEmpty()) return false;
        String cleanPkg = pkg.trim();
        if (!SAFE_PKG_PATTERN.matcher(cleanPkg).matches()) {
            return false;
        }
        if (displayId == getVirtualDisplayId()) {
            return launchOnVirtualDisplay(ctx, cleanPkg, activity, userId);
        }
        boolean explicitAct = (activity != null && !activity.trim().isEmpty());
        String explicitComp = explicitAct ? formatExplicitComponent(cleanPkg, activity) : null;
        String resolvedComp = explicitAct ? explicitComp : resolveLauncherComponentFast(ctx, cleanPkg, userId);
        if (resolvedComp != null && !resolvedComp.isEmpty() && !SAFE_COMP_PATTERN.matcher(resolvedComp).matches()) {
            return false;
        }
        ensureDisplayAwakeForDisplay(ctx, displayId);
        setExtraVdPackage(displayId, cleanPkg, userId);
        BackgroundMuteManager.getInstance().onActiveVdPackageChanged(ctx, displayId, cleanPkg);
        movePkgStackToDisplay(ctx, cleanPkg, displayId, userId);
        String userFlag = userId >= 0 ? (" --user " + userId) : "";
        String target = (resolvedComp != null && resolvedComp.contains("/"))
                ? "am start" + userFlag + " --display " + displayId + " -n " + resolvedComp
                : "am start" + userFlag + " --display " + displayId + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + cleanPkg;
        String out = execShell(ctx, target);
        try {
            return new JSONObject(out).optInt("exit", -1) == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static void destroyVirtualDisplay(Context ctx) {
        clearActiveVdPackage();
        invalidateVirtualDisplayCache();
        BackgroundMuteManager.getInstance().restoreAll(ctx);
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            b.transact(ShizukuControlService.TX_DESTROY_VD, data, reply, 0);
            reply.readException();
        } catch (Exception ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static int getVirtualDisplayId() {
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) {
            invalidateVirtualDisplayCache();
            return -1;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (cachedVdBinder == b && cachedVirtualDisplayId > 0 && (now - cachedVdVerifiedAtMs) < 1000L) {
            return cachedVirtualDisplayId;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            b.transact(ShizukuControlService.TX_GET_VD_ID, data, reply, 0);
            reply.readException();
            int id = reply.readInt();
            cachedVirtualDisplayId = id;
            cachedVdBinder = b;
            cachedVdVerifiedAtMs = now;
            return id;
        } catch (android.os.DeadObjectException doe) {
            remoteBinder = null;
            lastBindAttemptMs = 0L;
            invalidateVirtualDisplayCache();
            return -1;
        } catch (Exception e) {
            if (!b.pingBinder()) {
                remoteBinder = null;
                lastBindAttemptMs = 0L;
            }
            invalidateVirtualDisplayCache();
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String moveToMainDisplay(Context ctx, String pkgFilter) {
        return moveToMainDisplay(ctx, pkgFilter, false);
    }

    public static String moveToMainDisplay(Context ctx, String pkgFilter, boolean destroyVdAfter) {
        clearActiveVdPackage();
        VdDriftWatchdog.getInstance().clearTargetPackage();
        BackgroundMuteManager.getInstance().restoreAll(ctx);
        IBinder b = ensureService(ctx);
        if (b == null) return "{\"ok\":false,\"error\":\"Shizuku unavailable\"}";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(pkgFilter != null ? pkgFilter : "");
            data.writeInt(destroyVdAfter ? 1 : 0);
            b.transact(ShizukuControlService.TX_MOVE_TO_MAIN, data, reply, 0);
            reply.readException();
            if (destroyVdAfter) {
                cachedVirtualDisplayId = -1;
            }
            return reply.readString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + e.toString().replace("\"", "'") + "\"}";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String moveTaskToVirtualDisplay(Context ctx, String pkgFilter, int targetDisplayId) {
        IBinder b = ensureService(ctx);
        if (b == null) return "{\"ok\":false,\"error\":\"Shizuku unavailable\"}";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(pkgFilter != null ? pkgFilter : "");
            data.writeInt(targetDisplayId);
            b.transact(ShizukuControlService.TX_MOVE_TO_VD, data, reply, 0);
            reply.readException();
            return reply.readString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + e.toString().replace("\"", "'") + "\"}";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String getPlayAudioOpMode(Context ctx, String packageName) {
        IBinder b = ensureService(ctx);
        if (b == null || packageName == null || packageName.trim().isEmpty()) return "unknown";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(packageName.trim());
            b.transact(ShizukuControlService.TX_GET_PLAY_AUDIO_OP, data, reply, 0);
            reply.readException();
            String res = reply.readString();
            return res != null ? res : "unknown";
        } catch (Exception e) {
            return "unknown";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean setPlayAudioOpMode(Context ctx, String packageName, String mode) {
        IBinder b = ensureService(ctx);
        if (b == null || packageName == null || packageName.trim().isEmpty() || mode == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(packageName.trim());
            data.writeString(mode);
            b.transact(ShizukuControlService.TX_SET_PLAY_AUDIO_OP, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Exception e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static JSONObject getClipboard(Context ctx) {
        if (!hasPermission()) return null;
        IBinder b = ensureService(ctx);
        if (b == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            b.transact(ShizukuControlService.TX_GET_CLIPBOARD, data, reply, 0);
            reply.readException();
            String raw = reply.readString();
            if (raw != null && raw.startsWith("{")) {
                return new JSONObject(raw);
            }
        } catch (Exception ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return null;
    }

    public static boolean setClipboard(Context ctx, String text) {
        if (!hasPermission()) return false;
        IBinder b = ensureService(ctx);
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(text != null ? text : "");
            b.transact(ShizukuControlService.TX_SET_CLIPBOARD, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Exception ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean sendBackToVirtualDisplay(Context ctx) {
        return sendBackToVirtualDisplay(ctx, -1);
    }

    public static boolean sendBackToVirtualDisplay(Context ctx, int displayId) {
        IBinder b = ensureService(ctx);
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            if (displayId > 0) {
                data.writeInt(displayId);
            }
            b.transact(ShizukuControlService.TX_BACK_VD, data, reply, 0);
            reply.readException();
            return reply.readInt() == 1;
        } catch (Exception e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean sendTouchToDisplay(Context ctx, int displayId, float x1, float y1, float x2, float y2, long durationMs) {
        IBinder b = ensureService(ctx);
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            data.writeFloat(x1);
            data.writeFloat(y1);
            data.writeFloat(x2);
            data.writeFloat(y2);
            data.writeLong(durationMs);
            b.transact(ShizukuControlService.TX_TOUCH_DISPLAY, data, reply, 0);
            reply.readException();
            return reply.readInt() == 1;
        } catch (Exception e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean sendPinchToDisplay(Context ctx, int displayId, float cx, float cy, float startHalf, float endHalf, long durationMs) {
        IBinder b = ensureService(ctx);
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            data.writeFloat(cx);
            data.writeFloat(cy);
            data.writeFloat(startHalf);
            data.writeFloat(endHalf);
            data.writeLong(durationMs);
            b.transact(ShizukuControlService.TX_PINCH_DISPLAY, data, reply, 0);
            reply.readException();
            return reply.readInt() == 1;
        } catch (Exception e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean sendKeyToDisplay(Context ctx, int displayId, int keyCode) {
        IBinder b = ensureService(ctx);
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(displayId);
            data.writeInt(keyCode);
            b.transact(ShizukuControlService.TX_KEY_DISPLAY, data, reply, 0);
            reply.readException();
            return reply.readInt() == 1;
        } catch (Exception e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean launchOnVirtualDisplay(Context ctx, String pkg, String activity) {
        return launchOnVirtualDisplay(ctx, pkg, activity, -1);
    }

    public static boolean launchOnVirtualDisplay(Context ctx, String pkg, String activity, int userId) {
        int vd = getVirtualDisplayId();
        if (vd <= 0 || pkg == null || pkg.trim().isEmpty()) return false;
        String cleanPkg = pkg.trim();
        setActiveVdPackage(cleanPkg, userId);
        VdDriftWatchdog.getInstance().start(ctx, vd, cleanPkg, userId);
        BackgroundMuteManager.getInstance().onActiveVdPackageChanged(ctx, cleanPkg);

        // 1. If pkg already has a stack for this exact userId on another display (e.g. Display 0), move it to vd first.
        // Do NOT return early without am start: force-stopped apps keep a dead task in `am stack list`,
        // so moving the dead stack alone never spawns the process.
        boolean movedExisting = movePkgStackToDisplay(ctx, cleanPkg, vd, userId);

        String userFlag = userId >= 0 ? (" --user " + userId) : "";
        boolean explicitAct = (activity != null && !activity.trim().isEmpty());
        String explicitComp = explicitAct ? formatExplicitComponent(cleanPkg, activity) : null;
        String resolvedComp = explicitAct ? explicitComp : resolveLauncherComponentFast(ctx, cleanPkg, userId);
        String target = (resolvedComp != null && resolvedComp.contains("/"))
                ? "am start" + userFlag + " --display " + vd + " -n " + resolvedComp
                : "am start" + userFlag + " --display " + vd + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + cleanPkg;
        String out = execShell(ctx, target);
        boolean ok = false;
        String stderr = "";
        try {
            JSONObject jo = new JSONObject(out);
            ok = jo.optInt("exit", -1) == 0;
            stderr = jo.optString("stderr", "") + "\n" + jo.optString("stdout", "");
        } catch (Exception ignored) {
        }
        if ((!ok || stderr.contains("Error type 3") || stderr.contains("does not exist")) && !explicitAct) {
            LAUNCH_COMPONENT_CACHE.remove(launcherCacheKey(cleanPkg, userId));
            String freshComp = resolveLauncherComponentFast(ctx, cleanPkg, userId);
            String retryCmd = (freshComp != null && freshComp.contains("/"))
                    ? "am start" + userFlag + " --display " + vd + " -n " + freshComp
                    : "am start" + userFlag + " --display " + vd + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + cleanPkg;
            String retryOut = execShell(ctx, retryCmd);
            try {
                ok = new JSONObject(retryOut).optInt("exit", -1) == 0;
            } catch (Exception ignored) {
            }
        }
        if (!ok && movedExisting) {
            ok = true;
        }

        // 2. Trampoline SplashActivity apps (e.g. KakaoTalk) may jump to Display 0; check asynchronously so launch returns immediately.
        if (ok) {
            final Context appCtx = ctx != null ? ctx.getApplicationContext() : null;
            final int targetVd = vd;
            BG_LAUNCH_EXEC.execute(() -> {
                try {
                    Thread.sleep(700L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (appCtx != null && getVirtualDisplayId() == targetVd) {
                    movePkgStackToDisplay(appCtx, cleanPkg, targetVd, userId);
                }
            });
        }
        return ok;
    }

    public static boolean launchOnMainDisplay(Context ctx, String pkg, String activity) {
        return launchOnMainDisplay(ctx, pkg, activity, -1);
    }

    public static boolean launchOnMainDisplay(Context ctx, String pkg, String activity, int userId) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        String cleanPkg = pkg.trim();
        activeVdPackage = "";
        if (hasPermission()) {
            boolean explicitAct = (activity != null && !activity.trim().isEmpty());
            String resolvedComp = explicitAct
                    ? formatExplicitComponent(cleanPkg, activity)
                    : resolveLauncherComponentFast(ctx, cleanPkg, userId);
            if (!explicitAct && movePkgStackToDisplay(ctx, cleanPkg, 0, userId)) {
                if (resolvedComp != null && resolvedComp.contains("/")) {
                    // Use explicit component (-n) so Android never opens ResolverActivity ("Open with...")
                    execShell(ctx, "am start --display 0 -f 0x10200000 -n " + resolvedComp + " >/dev/null 2>&1 || true");
                    return true;
                }
                // Fallback to PackageManager explicit launch intent if component lookup failed
                McpAccessibilityService svcExisting = McpAccessibilityService.getInstance();
                if (svcExisting != null && svcExisting.launchApp(cleanPkg, null)) {
                    return true;
                }
                return true;
            }
            String userFlag = userId >= 0 ? (" --user " + userId) : "";
            String target = null;
            if (resolvedComp != null && resolvedComp.contains("/")) {
                target = "am start" + userFlag + " --display 0 -n " + resolvedComp;
            } else if (userId >= 0) {
                target = "am start" + userFlag + " --display 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + cleanPkg;
            }
            if (target != null) {
                String out = execShell(ctx, target);
                boolean ok = false;
                String stderr = "";
                try {
                    JSONObject jo = new JSONObject(out);
                    ok = jo.optInt("exit", -1) == 0;
                    stderr = jo.optString("stderr", "") + "\n" + jo.optString("stdout", "");
                } catch (Exception ignored) {
                }
                if (ok && !stderr.contains("Error type 3") && !stderr.contains("does not exist")) {
                    return true;
                }
                if (!explicitAct && (stderr.contains("Error type 3") || stderr.contains("does not exist"))) {
                    LAUNCH_COMPONENT_CACHE.remove(launcherCacheKey(cleanPkg, userId));
                    String freshComp = resolveLauncherComponentFast(ctx, cleanPkg, userId);
                    if (freshComp != null && freshComp.contains("/")) {
                        String retryOut = execShell(ctx, "am start" + userFlag + " --display 0 -n " + freshComp);
                        try {
                            if (new JSONObject(retryOut).optInt("exit", -1) == 0) {
                                return true;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        }
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        return svc != null && svc.launchApp(cleanPkg, activity);
    }

    public static boolean openUrlOnDisplay(Context ctx, String url, String pkg, int displayId) {
        if (url == null || url.trim().isEmpty()) return false;
        String cleanUrl = url.trim();
        String cleanPkg = pkg != null ? pkg.trim() : "";
        if (displayId > 0 && !cleanPkg.isEmpty()) {
            activeVdPackage = cleanPkg;
        }
        if (hasPermission()) {
            StringBuilder cmd = new StringBuilder("am start --display ")
                    .append(Math.max(0, displayId))
                    .append(" -a android.intent.action.VIEW -d ")
                    .append(shellQuote(cleanUrl));
            if (!cleanPkg.isEmpty()) {
                cmd.append(" -p ").append(shellQuote(cleanPkg));
            }
            String out = execShell(ctx, cmd.toString());
            try {
                boolean ok = new JSONObject(out).optInt("exit", -1) == 0;
                if (ok && displayId > 0 && !cleanPkg.isEmpty()) {
                    final Context appCtx = ctx != null ? ctx.getApplicationContext() : null;
                    final int targetVd = displayId;
                    BG_LAUNCH_EXEC.execute(() -> {
                        try {
                            Thread.sleep(600L);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        if (appCtx != null && getVirtualDisplayId() == targetVd) {
                            movePkgStackToDisplay(appCtx, cleanPkg, targetVd);
                        }
                    });
                }
                return ok;
            } catch (Exception ignored) {
                return false;
            }
        }
        if (displayId != 0) {
            return false;
        }
        try {
            android.content.Intent intent = new android.content.Intent(
                    android.content.Intent.ACTION_VIEW, android.net.Uri.parse(cleanUrl));
            if (!cleanPkg.isEmpty()) {
                intent.setPackage(cleanPkg);
            }
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    private static String launcherCacheKey(String cleanPkg, int userId) {
        return userId >= 0 ? (userId + ":" + cleanPkg) : cleanPkg;
    }

    private static String formatExplicitComponent(String cleanPkg, String activity) {
        String act = activity == null ? "" : activity.trim();
        if (act.isEmpty()) return null;
        if (act.contains("/")) return act;
        if (!act.startsWith(".") && !act.contains(".")) {
            return cleanPkg + "/." + act;
        }
        return cleanPkg + "/" + act;
    }

    private static boolean isConcretePkgComponent(String comp, String cleanPkg) {
        if (comp == null || cleanPkg == null || cleanPkg.isEmpty()) return false;
        String t = comp.trim();
        if (!t.startsWith(cleanPkg + "/")) return false;
        if (t.contains("ResolverActivity") || t.contains("ChooserActivity")) return false;
        return t.length() > cleanPkg.length() + 1;
    }

    private static String extractConcreteComponentFromStdout(String stdout, String cleanPkg) {
        if (stdout == null || stdout.isEmpty()) return null;
        String[] lines = stdout.split("\r?\n");
        for (String line : lines) {
            String t = line.trim();
            if (isConcretePkgComponent(t, cleanPkg)) {
                return t;
            }
        }
        return null;
    }

    private static String resolveLauncherComponentFast(Context ctx, String cleanPkg) {
        return resolveLauncherComponentFast(ctx, cleanPkg, -1);
    }

    private static String resolveLauncherComponentFast(Context ctx, String cleanPkg, int userId) {
        if (cleanPkg == null || cleanPkg.isEmpty()) return null;
        String cacheKey = launcherCacheKey(cleanPkg, userId);
        String cached = LAUNCH_COMPONENT_CACHE.get(cacheKey);
        if (isConcretePkgComponent(cached, cleanPkg)) {
            return cached;
        }
        if (userId < 0 && ctx != null) {
            try {
                android.content.pm.PackageManager pm = ctx.getPackageManager();
                android.content.Intent li = pm.getLaunchIntentForPackage(cleanPkg);
                if (li != null && li.getComponent() != null) {
                    String comp = li.getComponent().flattenToShortString();
                    if (isConcretePkgComponent(comp, cleanPkg)) {
                        LAUNCH_COMPONENT_CACHE.put(cacheKey, comp);
                        return comp;
                    }
                }
                android.content.Intent mainLauncher = new android.content.Intent(android.content.Intent.ACTION_MAIN);
                mainLauncher.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
                mainLauncher.setPackage(cleanPkg);
                java.util.List<android.content.pm.ResolveInfo> infos = pm.queryIntentActivities(mainLauncher, 0);
                if (infos != null) {
                    for (android.content.pm.ResolveInfo ri : infos) {
                        if (ri != null && ri.activityInfo != null && ri.activityInfo.name != null) {
                            String comp = new android.content.ComponentName(
                                    ri.activityInfo.packageName, ri.activityInfo.name).flattenToShortString();
                            if (isConcretePkgComponent(comp, cleanPkg)) {
                                LAUNCH_COMPONENT_CACHE.put(cacheKey, comp);
                                return comp;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        String userFlag = userId >= 0 ? (" --user " + userId) : "";
        String[] cmds = new String[] {
                "cmd package resolve-activity --brief" + userFlag + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " + cleanPkg,
                "cmd package query-activities --brief" + userFlag + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " + cleanPkg
        };
        for (String cmd : cmds) {
            String res = execShell(ctx, cmd);
            try {
                String comp = extractConcreteComponentFromStdout(new JSONObject(res).optString("stdout", ""), cleanPkg);
                if (isConcretePkgComponent(comp, cleanPkg)) {
                    LAUNCH_COMPONENT_CACHE.put(cacheKey, comp);
                    return comp;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    public static void ensureActivePkgOnVirtualDisplay(Context ctx) {
        if (!isPreferVirtualDisplay(ctx)) {
            return;
        }
        int vd = getVirtualDisplayId();
        if (vd <= 0) {
            return;
        }
        String pkg = activeVdPackage;
        int uid = activeVdUserId;
        if (pkg != null && !pkg.isEmpty()) {
            // Do not skip when activePkgs already contains pkg on VD: a newly opened menu/WebView
            // task of the same package can escape to Display 0 while the root task remains on VD.
            if (movePkgStackToDisplay(ctx, pkg, vd, uid)) {
                BackgroundMuteManager.getInstance().onActiveVdPackageChanged(ctx, pkg);
            }
        }
        // Also guard the package currently visible on VD (handles cross-app switches like Chrome -> NaverPay
        // where activeVdPackage might still point to the originating app).
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc != null) {
            String vdTopPkg = svc.getForegroundPackageOnDisplay(vd);
            if (vdTopPkg != null && !vdTopPkg.isEmpty() && !vdTopPkg.equals(pkg)
                    && !"com.android.systemui".equals(vdTopPkg)
                    && !"com.djjproject.a11ymcp".equals(vdTopPkg)) {
                movePkgStackToDisplay(ctx, vdTopPkg, vd, -1);
            }
        }
    }

    private static final Pattern TOP_RESUMED_PKG_PAT =
            Pattern.compile("topResumedActivity=ActivityRecord\\{[^ ]+ u(\\d+) ([^/\\s]+)/");
    private static final Pattern LAUNCHED_FROM_PKG_PAT =
            Pattern.compile("launchedFromPackage=([^\\s]+)");

    /**
     * Verifies via ActivityTaskManager whether {@code candidatePkg} on Display 0 was genuinely launched
     * by an app running on the Virtual Display ({@code originA} or {@code originB}).
     * Prevents user-opened apps on the main display from ever being pulled into the Virtual Display.
     */
    public static boolean verifyAndRecoverCrossAppOnMain(
            Context ctx, String candidatePkg, String originA, String originB, int targetVdId) {
        if (ctx == null || candidatePkg == null || candidatePkg.isEmpty() || targetVdId <= 0) {
            return false;
        }
        if (!isPreferVirtualDisplay(ctx) || getVirtualDisplayId() != targetVdId || !VirtualDisplayOverlay.isOpen()) {
            return false;
        }
        boolean hasA = originA != null && !originA.isEmpty();
        boolean hasB = originB != null && !originB.isEmpty();
        if (!hasA && !hasB) {
            return false;
        }
        try {
            String out = ShellBackendRegistry.get().execShell(
                    ctx, "dumpsys activity activities | grep -E 'Display #|topResumedActivity=|launchedFromPackage=|packageName='");
            String stdout = new JSONObject(out).optString("stdout", "");
            if (stdout.isEmpty()) {
                return false;
            }
            int curDisp = -1;
            String topMainPkg = "";
            int topMainUserId = -1;
            String matchedLaunchedFrom = "";
            boolean sawCandidatePkgRecord = false;
            for (String line : stdout.split("\n")) {
                String t = line.trim();
                if (t.startsWith("Display #")) {
                    int idx = t.indexOf("Display #") + 9;
                    int end = idx;
                    while (end < t.length() && Character.isDigit(t.charAt(end))) end++;
                    if (end > idx) {
                        curDisp = Integer.parseInt(t.substring(idx, end));
                    }
                    if (curDisp != 0 && !topMainPkg.isEmpty()) {
                        break;
                    }
                } else if (curDisp == 0) {
                    if (topMainPkg.isEmpty()) {
                        Matcher m = TOP_RESUMED_PKG_PAT.matcher(t);
                        if (m.find()) {
                            try {
                                topMainUserId = Integer.parseInt(m.group(1));
                            } catch (NumberFormatException ignored) {
                            }
                            topMainPkg = m.group(2);
                            if (!candidatePkg.equals(topMainPkg)) {
                                return false;
                            }
                        }
                    } else if (!sawCandidatePkgRecord && t.contains("packageName=" + candidatePkg)) {
                        sawCandidatePkgRecord = true;
                    } else if (sawCandidatePkgRecord) {
                        Matcher lm = LAUNCHED_FROM_PKG_PAT.matcher(t);
                        if (lm.find()) {
                            matchedLaunchedFrom = lm.group(1);
                            break;
                        }
                    }
                }
            }
            if (!candidatePkg.equals(topMainPkg) || matchedLaunchedFrom.isEmpty()) {
                return false;
            }
            boolean launchedByVd = (hasA && originA.equals(matchedLaunchedFrom))
                    || (hasB && originB.equals(matchedLaunchedFrom));
            if (!launchedByVd) {
                return false;
            }
            setActiveVdPackage(candidatePkg, topMainUserId);
            VdDriftWatchdog.getInstance().updateTargetPackage(candidatePkg, topMainUserId);
            return movePkgStackToDisplay(ctx, candidatePkg, targetVdId, topMainUserId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final Pattern ROOT_TASK_PAT = Pattern.compile("RootTask id=(\\d+).*displayId=(\\d+)");
    private static final Pattern STACK_USER_PAT = Pattern.compile("(?:userId=|\\bu)(\\d+)\\b");

    private static boolean movePkgStackToDisplay(Context ctx, String pkg, int targetDisplayId) {
        return movePkgStackToDisplay(ctx, pkg, targetDisplayId, -1);
    }

    private static boolean movePkgStackToDisplay(Context ctx, String pkg, int targetDisplayId, int userId) {
        if (pkg == null || pkg.isEmpty()) {
            return false;
        }
        try {
            if (targetDisplayId > 0) {
                // Run Binder IActivityTaskManager.getAllRootTaskInfosOnDisplay(0) + moveRootTaskToDisplay
                // FIRST so we never bail out early when `am stack list` is empty/deprecated on Android 14-16.
                try {
                    String binderRes = moveTaskToVirtualDisplay(ctx, encodePkgWithUser(pkg, userId), targetDisplayId);
                    if (new JSONObject(binderRes).optBoolean("ok", false)) {
                        return true;
                    }
                } catch (Exception ignored) {
                }
            }
            String out = execShell(ctx, "am stack list");
            String stackDump = new JSONObject(out).optString("stdout", "");
            if (stackDump.isEmpty()) {
                return false;
            }
            int effUserId = userId;
            String pkgPrefix = " " + pkg + "/";
            String topPrefix = "ComponentInfo{" + pkg + "/";
            // Multi-user guard in fallback: if userId is unspecified and pkg already exists on targetDisplayId
            // with a specific userId (e.g. TwinnDroid u10), lock effUserId to that userId so u0 is never dragged in.
            if (effUserId < 0 && targetDisplayId > 0) {
                int scanDisp = -1;
                for (String line : stackDump.split("\n")) {
                    Matcher rm = ROOT_TASK_PAT.matcher(line);
                    if (rm.find()) {
                        scanDisp = Integer.parseInt(rm.group(2));
                        continue;
                    }
                    if (scanDisp == targetDisplayId && (line.contains(pkgPrefix) || line.contains(topPrefix))) {
                        Matcher um = STACK_USER_PAT.matcher(line);
                        if (um.find()) {
                            try {
                                effUserId = Integer.parseInt(um.group(1));
                                break;
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                }
            }
            Set<Integer> toMove = new LinkedHashSet<>();
            boolean alreadyOnTarget = false;
            int curStack = -1;
            int curDisplay = -1;
            for (String line : stackDump.split("\n")) {
                Matcher rm = ROOT_TASK_PAT.matcher(line);
                if (rm.find()) {
                    curStack = Integer.parseInt(rm.group(1));
                    curDisplay = Integer.parseInt(rm.group(2));
                    continue;
                }
                if (curStack > 0 && (line.contains(pkgPrefix) || line.contains(topPrefix))) {
                    int lineUid = -1;
                    Matcher um = STACK_USER_PAT.matcher(line);
                    if (um.find()) {
                        try {
                            lineUid = Integer.parseInt(um.group(1));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    if (effUserId >= 0 && lineUid >= 0 && lineUid != effUserId) {
                        continue;
                    }
                    if (curDisplay != targetDisplayId) {
                        toMove.add(curStack);
                    } else {
                        alreadyOnTarget = true;
                    }
                }
            }
            boolean movedAny = false;
            // If the escaped stack is currently mid-trampoline (SchemeActivity / DeepLink), give it a moment to finish routing.
            if (!toMove.isEmpty() && targetDisplayId > 0) {
                String lowerDump = stackDump.toLowerCase();
                if (lowerDump.contains("schemeactivity") || lowerDump.contains("deeplinkactivity") || lowerDump.contains("redirectactivity")) {
                    try { Thread.sleep(500L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }
            }
            // Fallback: sort ascending so the newest escaped stack is moved last and ends up on top.
            java.util.List<Integer> sortedStacks = new java.util.ArrayList<>(toMove);
            java.util.Collections.sort(sortedStacks);
            int lastMovedStack = -1;
            for (int stackId : sortedStacks) {
                String mvOut = execShell(ctx, "am display move-stack " + stackId + " " + targetDisplayId);
                if (new JSONObject(mvOut).optInt("exit", -1) == 0) {
                    movedAny = true;
                    lastMovedStack = stackId;
                }
            }
            if (lastMovedStack > 0 && targetDisplayId > 0) {
                execShell(ctx, "am task focus " + lastMovedStack + " >/dev/null 2>&1 || true");
            }
            return movedAny || alreadyOnTarget;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Auto-restores McpAccessibilityService via Shizuku when Android/OEM OS drops or unbinds it.
     * Preserves all other enabled accessibility services in Settings.Secure.
     */
    public static boolean ensureAccessibilityEnabled(Context ctx) {
        if (ctx == null || McpToolConfig.isLiteFlavor(ctx)) {
            return false;
        }
        if (McpAccessibilityService.isRunning()) {
            return true;
        }
        if (!hasPermission()) {
            return false;
        }
        synchronized (A11Y_RESTORE_LOCK) {
            if (McpAccessibilityService.isRunning()) {
                return true;
            }
            long now = System.currentTimeMillis();
            if (now - lastA11yRestoreAttemptMs < 15_000L) {
                return false;
            }
            lastA11yRestoreAttemptMs = now;
            try {
                ComponentName cn = new ComponentName(ctx.getPackageName(), McpAccessibilityService.class.getName());
                String fullComp = cn.flattenToString();
                String shortComp = cn.flattenToShortString();
                String raw = android.provider.Settings.Secure.getString(
                        ctx.getContentResolver(),
                        android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                java.util.List<String> others = new java.util.ArrayList<>();
                boolean alreadyListed = false;
                if (raw != null && !raw.trim().isEmpty()) {
                    for (String part : raw.split(":")) {
                        String trimmed = part != null ? part.trim() : "";
                        if (trimmed.isEmpty()) continue;
                        if (fullComp.equals(trimmed) || shortComp.equals(trimmed)) {
                            alreadyListed = true;
                        } else {
                            others.add(trimmed);
                        }
                    }
                }
                String withoutMe = String.join(":", others);
                String withMe = withoutMe.isEmpty() ? fullComp : (withoutMe + ":" + fullComp);
                String safeWithout = withoutMe.replace("'", "'\\''");
                String safeWith = withMe.replace("'", "'\\''");
                // If already listed but unbound by OS, toggling off then on forces AccessibilityManagerService to rebind.
                String cmd = alreadyListed
                        ? ("settings put secure enabled_accessibility_services '" + safeWithout
                                + "' && sleep 0.15 && settings put secure enabled_accessibility_services '" + safeWith
                                + "' && settings put secure accessibility_enabled 1")
                        : ("settings put secure enabled_accessibility_services '" + safeWith
                                + "' && settings put secure accessibility_enabled 1");
                execShell(ctx, cmd);
                for (int i = 0; i < 8; i++) {
                    if (McpAccessibilityService.isRunning()) {
                        return true;
                    }
                    try {
                        Thread.sleep(100L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                return McpAccessibilityService.isRunning();
            } catch (Throwable t) {
                return false;
            }
        }
    }
}
