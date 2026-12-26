package com.djjproject.a11ymcp;

import android.content.Context;
import android.util.Log;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * Periodically checks (every 3 seconds) whether the target app running on a Virtual Display
 * has drifted onto Display 0, and moves it back to the Virtual Display automatically.
 */
public final class VdDriftWatchdog {
    private static final String TAG = "VdDriftWatchdog";
    private static final VdDriftWatchdog INSTANCE = new VdDriftWatchdog();
    private static final Pattern TOP_RESUMED_PKG_PATTERN =
            Pattern.compile("topResumedActivity=ActivityRecord\\{[^ ]+ u(\\d+) ([^/\\s]+)/");

    private ScheduledExecutorService exec;
    private volatile Context appCtx;
    private volatile int targetDisplayId = -1;
    private volatile String targetPackage = "";
    private volatile int targetUserId = -1;
    private volatile String pausedPackage = "";
    private volatile int consecutiveFailures = 0;
    private volatile long windowStartMs = 0L;
    private volatile int windowRecoveries = 0;
    private final AtomicInteger totalRecoveries = new AtomicInteger(0);

    private VdDriftWatchdog() {
    }

    public static VdDriftWatchdog getInstance() {
        return INSTANCE;
    }

    public int getRecoveryCount() {
        return totalRecoveries.get();
    }

    public synchronized void start(Context ctx, int displayId, String pkg) {
        start(ctx, displayId, pkg, -1);
    }

    public synchronized void start(Context ctx, int displayId, String pkg, int userId) {
        if (ctx == null || displayId <= 0) return;
        this.appCtx = ctx.getApplicationContext();
        this.targetDisplayId = displayId;
        updateTargetPackage(pkg, userId);
        if (!ShizukuBridge.isVdDriftRecoveryEnabled(this.appCtx)) {
            return;
        }
        if (exec != null && !exec.isShutdown()) {
            return;
        }
        exec = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "vd-drift-watchdog"));
        exec.scheduleWithFixedDelay(this::checkAndRecover, 3L, 3L, TimeUnit.SECONDS);
    }

    public synchronized void updateTargetPackage(String pkg) {
        updateTargetPackage(pkg, -1);
    }

    public synchronized void updateTargetPackage(String pkg, int userId) {
        String clean = pkg != null ? pkg.trim() : "";
        if (!clean.equals(this.targetPackage) || userId != this.targetUserId) {
            this.consecutiveFailures = 0;
            this.windowStartMs = 0L;
            this.windowRecoveries = 0;
            this.pausedPackage = "";
        }
        this.targetPackage = clean;
        this.targetUserId = userId;
    }

    public synchronized void clearTargetPackage() {
        this.targetPackage = "";
        this.targetUserId = -1;
        this.pausedPackage = "";
        this.consecutiveFailures = 0;
    }

    public synchronized void stop() {
        this.targetDisplayId = -1;
        clearTargetPackage();
        if (exec != null) {
            exec.shutdownNow();
            exec = null;
        }
    }

    private static boolean isExcludedPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if ("com.android.systemui".equals(pkg) || "com.djjproject.a11ymcp".equals(pkg)) return true;
        return pkg.contains("launcher") || pkg.endsWith(".home");
    }

    private void checkAndRecover() {
        Context ctx = this.appCtx;
        int vdId = this.targetDisplayId;
        String pkg = this.targetPackage;
        if (ctx == null || vdId <= 0 || pkg == null || pkg.isEmpty()) return;
        if (!ShizukuBridge.isVdDriftRecoveryEnabled(ctx) || !VirtualDisplayOverlay.isOpen()) {
            return;
        }
        if (isExcludedPackage(pkg) || pkg.equals(pausedPackage)) {
            return;
        }
        try {
            String out = ShellBackendRegistry.get().execShell(
                    ctx, "dumpsys activity activities | grep -E 'Display #|topResumedActivity='");
            String stdout = new JSONObject(out).optString("stdout", "");
            if (stdout.isEmpty()) return;

            String topMain = "";
            int topMainUserId = -1;
            String topVd = "";
            int topVdUserId = -1;
            int curDisp = -1;
            for (String line : stdout.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("Display #")) {
                    int idx = trimmed.indexOf("Display #") + 9;
                    int end = idx;
                    while (end < trimmed.length() && Character.isDigit(trimmed.charAt(end))) end++;
                    if (end > idx) {
                        curDisp = Integer.parseInt(trimmed.substring(idx, end));
                    }
                } else if (curDisp >= 0) {
                    Matcher m = TOP_RESUMED_PKG_PATTERN.matcher(trimmed);
                    if (m.find()) {
                        int uid = -1;
                        try {
                            uid = Integer.parseInt(m.group(1));
                        } catch (NumberFormatException ignored) {
                        }
                        if (curDisp == 0) {
                            topMainUserId = uid;
                            topMain = m.group(2);
                        } else if (curDisp == vdId) {
                            topVdUserId = uid;
                            topVd = m.group(2);
                        }
                    }
                }
            }

            if (pkg.equals(topMain)) {
                int effUid = this.targetUserId >= 0 ? this.targetUserId : (pkg.equals(topVd) ? topVdUserId : -1);
                if (effUid >= 0 && topMainUserId >= 0 && topMainUserId != effUid) {
                    return;
                }
                long now = System.currentTimeMillis();
                if (windowStartMs == 0L || now - windowStartMs > 60_000L) {
                    windowStartMs = now;
                    windowRecoveries = 0;
                }
                if (windowRecoveries >= 5) {
                    pausedPackage = pkg;
                    Log.w(TAG, "Pausing drift recovery for " + pkg + " (>=5 recoveries in 60s)");
                    return;
                }
                int recoverUid = effUid >= 0 ? effUid : topMainUserId;
                String mvOut = ShellBackendRegistry.get().moveTaskToVirtualDisplay(
                        ctx, ShizukuBridge.encodePkgWithUser(pkg, recoverUid), vdId);
                boolean ok = new JSONObject(mvOut).optBoolean("ok", false);
                if (ok) {
                    consecutiveFailures = 0;
                    windowRecoveries++;
                    totalRecoveries.incrementAndGet();
                    Log.i(TAG, "Recovered drifted app " + pkg + " back to display " + vdId);
                } else {
                    consecutiveFailures++;
                    if (consecutiveFailures >= 2) {
                        pausedPackage = pkg;
                        Log.w(TAG, "Pausing drift recovery for " + pkg + " after 2 consecutive failures");
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
