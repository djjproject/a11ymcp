package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Mutes only the active Virtual Display package via PLAY_AUDIO AppOp while
 * preserving and restoring each app's prior audio mode on switch, close, or crash recovery.
 */
public final class BackgroundMuteManager {
    private static final String TAG = "BackgroundMuteManager";
    public static final String PREF_VD_AUTO_MUTE = "vd_auto_mute_enabled";
    public static final String PREF_MUTED_PACKAGES_JSON = "vd_muted_packages_prev_modes";

    private static final BackgroundMuteManager INSTANCE = new BackgroundMuteManager();

    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> new Thread(r, "vd-auto-mute"));
    private volatile String activeMutedPackage = null;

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
        if (lower.contains("play_audio: allow")) return "allow";
        if (lower.contains("play_audio: ignore")) return "ignore";
        if (lower.contains("play_audio: deny")) return "deny";
        if (lower.contains("play_audio: default")) return "default";
        return "unknown";
    }

    public void onActiveVdPackageChanged(Context rawCtx, String nextPackage) {
        if (rawCtx == null) return;
        final Context appCtx = rawCtx.getApplicationContext();
        final String cleanNext = nextPackage != null ? nextPackage.trim() : "";
        exec.execute(() -> handlePackageChangedLocked(appCtx, cleanNext));
    }

    public boolean isPackageMuted(Context rawCtx, String pkg) {
        if (rawCtx == null || pkg == null) return false;
        String cleanPkg = pkg.trim();
        if (cleanPkg.isEmpty()) return false;
        if (cleanPkg.equals(activeMutedPackage)) return true;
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
        if (cleanPkg.isEmpty()) return;
        final Context appCtx = rawCtx.getApplicationContext();
        if (!isPackageMuted(appCtx, cleanPkg)) return;
        exec.execute(() -> {
            restorePackageInternal(appCtx, cleanPkg);
            if (cleanPkg.equals(activeMutedPackage)) {
                activeMutedPackage = null;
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
                restoreAllInternal(appCtx);
            }
        });
    }

    private void handlePackageChangedLocked(Context ctx, String nextPackage) {
        if (nextPackage.equals(activeMutedPackage)) {
            return;
        }
        if (activeMutedPackage != null) {
            restorePackageInternal(ctx, activeMutedPackage);
            activeMutedPackage = null;
        }
        if (!isEnabled(ctx) || nextPackage.isEmpty() || "com.djjproject.a11ymcp".equals(nextPackage)) {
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
            activeMutedPackage = nextPackage;
            Log.i(TAG, "Muted VD package " + nextPackage + " (prev=" + prevMode + ")");
        } else {
            removePrevMode(ctx, nextPackage);
            Log.w(TAG, "Failed to mute VD package " + nextPackage);
        }
    }

    private void restorePackageInternal(Context ctx, String pkg) {
        JSONObject map = loadPrevModes(ctx);
        String prevMode = map.optString(pkg, "");
        if (prevMode.isEmpty()) return;
        boolean ok = ShellBackendRegistry.get().setPlayAudioOpMode(ctx, pkg, prevMode);
        if (ok) {
            map.remove(pkg);
            commitPrevModes(ctx, map);
            Log.i(TAG, "Restored PLAY_AUDIO for " + pkg + " -> " + prevMode);
        }
    }

    private void restoreAllInternal(Context ctx) {
        JSONObject map = loadPrevModes(ctx);
        if (map.length() == 0) {
            activeMutedPackage = null;
            return;
        }
        JSONObject remaining = new JSONObject();
        Iterator<String> keys = map.keys();
        while (keys.hasNext()) {
            String pkg = keys.next();
            String prevMode = map.optString(pkg, "");
            if (prevMode.isEmpty()) continue;
            boolean ok = ShellBackendRegistry.get().setPlayAudioOpMode(ctx, pkg, prevMode);
            if (!ok) {
                try {
                    remaining.put(pkg, prevMode);
                } catch (Exception ignored) {
                }
            } else {
                Log.i(TAG, "Restored PLAY_AUDIO for " + pkg + " -> " + prevMode);
            }
        }
        commitPrevModes(ctx, remaining);
        activeMutedPackage = null;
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
        map.remove(pkg);
        commitPrevModes(ctx, map);
    }

    private static void commitPrevModes(Context ctx, JSONObject map) {
        ctx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_MUTED_PACKAGES_JSON, map.toString())
                .commit();
    }
}
