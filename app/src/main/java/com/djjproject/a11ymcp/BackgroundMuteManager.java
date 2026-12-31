package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Mutes active Virtual Display packages (primary and extra headless VDs) via PLAY_AUDIO AppOp
 * while preserving and restoring each app's prior audio mode on switch, main-display launch,
 * VD close, or crash recovery.
 */
public final class BackgroundMuteManager {
    private static final String TAG = "BackgroundMuteManager";
    public static final String PREF_VD_AUTO_MUTE = "vd_auto_mute_enabled";
    public static final String PREF_MUTED_PACKAGES_JSON = "vd_muted_packages_prev_modes";

    private static final BackgroundMuteManager INSTANCE = new BackgroundMuteManager();

    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> new Thread(r, "vd-auto-mute"));
    private final ConcurrentHashMap<Integer, String> activeMutedByDisplay = new ConcurrentHashMap<>();
    private volatile String lastMainCheckPkg = "";
    private volatile long lastMainCheckUptimeMs = 0L;

    private BackgroundMuteManager() {
    }

    public static BackgroundMuteManager getInstance() {
        return INSTANCE;
    }

    public static boolean isEnabled(Context ctx) {
        if (ctx == null || McpToolConfig.isLiteFlavor(ctx)) return false;
        return ctx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_VD_AUTO_MUTE, false);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_VD_AUTO_MUTE, enabled)
                .apply();
    }

    public static String parseAppOpsModeOutput(String stdout) {
        if (stdout == null) return "unknown";
        String lower = stdout.toLowerCase(java.util.Locale.US);
        if (lower.contains("no operations")) return "default";
        // Check restrictive modes first: Android 11+ may print "Uid mode: PLAY_AUDIO: allow"
        // above a package-level "PLAY_AUDIO: ignore" entry.
        if (lower.contains("play_audio: ignore")) return "ignore";
        if (lower.contains("play_audio: deny")) return "deny";
        if (lower.contains("play_audio: allow")) return "allow";
        if (lower.contains("play_audio: default")) return "default";
        return "unknown";
    }

    public void onActiveVdPackageChanged(Context rawCtx, String nextPackage) {
        onActiveVdPackageChanged(rawCtx, 0, nextPackage);
    }

    public void onActiveVdPackageChanged(Context rawCtx, int displayId, String nextPackage) {
        if (rawCtx == null) return;
        final Context appCtx = rawCtx.getApplicationContext();
        final int displayKey = Math.max(0, displayId);
        final String cleanNext = nextPackage != null ? nextPackage.trim() : "";
        exec.execute(() -> handlePackageChangedLocked(appCtx, displayKey, cleanNext));
    }

    public void onVdClosed(Context rawCtx, int displayId) {
        if (rawCtx == null || displayId <= 0) return;
        final Context appCtx = rawCtx.getApplicationContext();
        exec.execute(() -> {
            String prevPkg = activeMutedByDisplay.remove(displayId);
            if (prevPkg != null && !prevPkg.isEmpty() && !isActiveOnAnyDisplayLocked(prevPkg)) {
                restorePackageInternal(appCtx, prevPkg, true);
            }
        });
    }

    public boolean hasTrackedMutedPackages(Context rawCtx) {
        if (!activeMutedByDisplay.isEmpty()) return true;
        if (rawCtx == null) return false;
        Context appCtx = rawCtx.getApplicationContext();
        SharedPreferences sp = appCtx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(PREF_MUTED_PACKAGES_JSON, "{}");
        return raw != null && raw.length() > 2;
    }

    public boolean shouldCheckMainDisplayForeground(Context rawCtx) {
        return hasTrackedMutedPackages(rawCtx) || isEnabled(rawCtx);
    }

    public boolean isPackageMuted(Context rawCtx, String pkg) {
        if (rawCtx == null || pkg == null) return false;
        String cleanPkg = pkg.trim();
        if (cleanPkg.isEmpty()) return false;
        if (activeMutedByDisplay.containsValue(cleanPkg)) return true;
        Context appCtx = rawCtx.getApplicationContext();
        SharedPreferences sp = appCtx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(PREF_MUTED_PACKAGES_JSON, "{}");
        if (raw == null || raw.length() <= 2 || !raw.contains(cleanPkg)) {
            return false;
        }
        return loadPrevModes(appCtx).has(cleanPkg);
    }

    public void onMainDisplayForeground(Context rawCtx, String pkg) {
        if (rawCtx == null || pkg == null) return;
        final String cleanPkg = pkg.trim();
        if (cleanPkg.isEmpty() || "com.djjproject.a11ymcp".equals(cleanPkg)) return;
        final Context appCtx = rawCtx.getApplicationContext();
        final boolean trackedMuted = isPackageMuted(appCtx, cleanPkg);
        if (!trackedMuted && !isEnabled(appCtx)) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (!trackedMuted && cleanPkg.equals(lastMainCheckPkg) && (now - lastMainCheckUptimeMs) < 1500L) {
            return;
        }
        lastMainCheckPkg = cleanPkg;
        lastMainCheckUptimeMs = now;
        exec.execute(() -> {
            if (trackedMuted || isPackageMuted(appCtx, cleanPkg)) {
                restorePackageInternal(appCtx, cleanPkg, true);
                removePackageFromAllDisplaysLocked(cleanPkg);
                return;
            }
            // Auto-recover packages left stuck in PLAY_AUDIO: ignore from an earlier session
            String curMode = ShellBackendRegistry.get().getPlayAudioOpMode(appCtx, cleanPkg);
            if ("ignore".equals(curMode)) {
                boolean ok = ShellBackendRegistry.get().setPlayAudioOpMode(appCtx, cleanPkg, "allow");
                if (ok) {
                    removePrevMode(appCtx, cleanPkg);
                    removePackageFromAllDisplaysLocked(cleanPkg);
                    Log.i(TAG, "Recovered stuck PLAY_AUDIO ignore on main display for " + cleanPkg);
                }
            }
        });
    }

    public void restoreAll(Context rawCtx) {
        if (rawCtx == null) return;
        final Context appCtx = rawCtx.getApplicationContext();
        exec.execute(() -> restoreAllInternal(appCtx));
    }

    public void restoreAllIfVdClosed(Context rawCtx) {
        if (rawCtx == null) return;
        final Context appCtx = rawCtx.getApplicationContext();
        exec.execute(() -> {
            if (!VirtualDisplayOverlay.isOpen() && ShizukuBridge.getVirtualDisplayId() <= 0) {
                org.json.JSONArray allVds = ShizukuBridge.listVirtualDisplaysOrNull();
                if (allVds == null || allVds.length() == 0) {
                    restoreAllInternal(appCtx);
                }
            }
        });
    }

    private boolean isActiveOnAnyDisplayLocked(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        for (String v : activeMutedByDisplay.values()) {
            if (pkg.equals(v)) return true;
        }
        return false;
    }

    private void removePackageFromAllDisplaysLocked(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        Iterator<Map.Entry<Integer, String>> it = activeMutedByDisplay.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, String> e = it.next();
            if (pkg.equals(e.getValue())) {
                it.remove();
            }
        }
    }

    private void handlePackageChangedLocked(Context ctx, int displayKey, String nextPackage) {
        String prevOnDisplay = activeMutedByDisplay.get(displayKey);
        if (nextPackage.equals(prevOnDisplay)) {
            return;
        }
        if (prevOnDisplay != null) {
            activeMutedByDisplay.remove(displayKey);
            if (!isActiveOnAnyDisplayLocked(prevOnDisplay)) {
                restorePackageInternal(ctx, prevOnDisplay, false);
            }
        }
        if (!isEnabled(ctx) || nextPackage.isEmpty() || "com.djjproject.a11ymcp".equals(nextPackage)) {
            return;
        }
        if (isActiveOnAnyDisplayLocked(nextPackage)) {
            activeMutedByDisplay.put(displayKey, nextPackage);
            return;
        }
        String prevMode = ShellBackendRegistry.get().getPlayAudioOpMode(ctx, nextPackage);
        if ("ignore".equals(prevMode) || "deny".equals(prevMode)) {
            return;
        }
        if ("unknown".equals(prevMode)) {
            Log.w(TAG, "Skipping mute for " + nextPackage + " (PLAY_AUDIO mode unknown)");
            return;
        }
        // Persist-first so crashes/force-stops can restore original mode on next launch
        savePrevMode(ctx, nextPackage, prevMode);
        boolean ok = ShellBackendRegistry.get().setPlayAudioOpMode(ctx, nextPackage, "ignore");
        if (ok) {
            activeMutedByDisplay.put(displayKey, nextPackage);
            Log.i(TAG, "Muted VD#" + displayKey + " package " + nextPackage + " (prev=" + prevMode + ")");
        } else {
            removePrevMode(ctx, nextPackage);
            Log.w(TAG, "Failed to mute VD#" + displayKey + " package " + nextPackage);
        }
    }

    private static String resolveRestoreMode(String prevMode) {
        // Explicit "allow" (MODE_ALLOWED) matches PLAY_AUDIO's Android default and reliably
        // notifies AudioService.PlaybackActivityMonitor to unmute active players on One UI / Android 14+.
        if (prevMode == null || prevMode.isEmpty() || "default".equals(prevMode) || "allow".equals(prevMode)) {
            return "allow";
        }
        return prevMode;
    }

    private void restorePackageInternal(Context ctx, String pkg, boolean forceEvenIfUntracked) {
        JSONObject map = loadPrevModes(ctx);
        String prevMode = map.optString(pkg, "");
        if (prevMode.isEmpty() && !forceEvenIfUntracked) return;
        String targetMode = resolveRestoreMode(prevMode);
        boolean ok = ShellBackendRegistry.get().setPlayAudioOpMode(ctx, pkg, targetMode);
        if (ok && "ignore".equals(ShellBackendRegistry.get().getPlayAudioOpMode(ctx, pkg))) {
            ok = ShellBackendRegistry.get().setPlayAudioOpMode(ctx, pkg, "allow");
        }
        if (ok) {
            if (map.has(pkg)) {
                map.remove(pkg);
                commitPrevModes(ctx, map);
            }
            Log.i(TAG, "Restored PLAY_AUDIO for " + pkg + " -> " + targetMode);
        }
    }

    private void restoreAllInternal(Context ctx) {
        JSONObject map = loadPrevModes(ctx);
        if (map.length() == 0) {
            for (String pkg : activeMutedByDisplay.values()) {
                if (pkg != null && !pkg.isEmpty()) {
                    ShellBackendRegistry.get().setPlayAudioOpMode(ctx, pkg, "allow");
                }
            }
            activeMutedByDisplay.clear();
            return;
        }
        JSONObject remaining = new JSONObject();
        Iterator<String> keys = map.keys();
        while (keys.hasNext()) {
            String pkg = keys.next();
            String prevMode = map.optString(pkg, "");
            if (prevMode.isEmpty()) continue;
            String targetMode = resolveRestoreMode(prevMode);
            boolean ok = ShellBackendRegistry.get().setPlayAudioOpMode(ctx, pkg, targetMode);
            if (ok && "ignore".equals(ShellBackendRegistry.get().getPlayAudioOpMode(ctx, pkg))) {
                ok = ShellBackendRegistry.get().setPlayAudioOpMode(ctx, pkg, "allow");
            }
            if (!ok) {
                try {
                    remaining.put(pkg, prevMode);
                } catch (Exception ignored) {
                }
            } else {
                Log.i(TAG, "Restored PLAY_AUDIO for " + pkg + " -> " + targetMode);
            }
        }
        commitPrevModes(ctx, remaining);
        activeMutedByDisplay.clear();
    }

    private static JSONObject loadPrevModes(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(PREF_MUTED_PACKAGES_JSON, "{}");
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void savePrevMode(Context ctx, String pkg, String mode) {
        JSONObject map = loadPrevModes(ctx);
        try {
            map.put(pkg, mode);
        } catch (Exception ignored) {
        }
        commitPrevModes(ctx, map);
    }

    private static void removePrevMode(Context ctx, String pkg) {
        JSONObject map = loadPrevModes(ctx);
        if (map.has(pkg)) {
            map.remove(pkg);
            commitPrevModes(ctx, map);
        }
    }

    private static void commitPrevModes(Context ctx, JSONObject map) {
        ctx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_MUTED_PACKAGES_JSON, map.toString())
                .commit();
    }
}
