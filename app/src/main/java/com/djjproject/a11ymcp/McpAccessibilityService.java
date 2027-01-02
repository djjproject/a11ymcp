package com.djjproject.a11ymcp;

import android.content.Context;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.SparseArray;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

public class McpAccessibilityService extends AccessibilityService {
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    public static final class NodeRef {
        public final int nodeId;
        public final int generation;
        public final String pkg;
        public final String cls;
        public final String resId;
        public final String text;
        public final String desc;
        public final Rect bounds;

        NodeRef(int nodeId, int generation, String pkg, String cls, String resId,
                String text, String desc, Rect bounds) {
            this.nodeId = nodeId;
            this.generation = generation;
            this.pkg = pkg;
            this.cls = cls;
            this.resId = resId;
            this.text = text;
            this.desc = desc;
            this.bounds = new Rect(bounds);
        }
    }

    public static final class NodeActionResult {
        public final boolean ok;
        public final boolean stale;
        public final String errorCode;
        public final String errorMessage;

        private NodeActionResult(boolean ok, boolean stale, String errorCode, String errorMessage) {
            this.ok = ok;
            this.stale = stale;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
        }

        public static NodeActionResult ok() {
            return new NodeActionResult(true, false, "", "");
        }

        public static NodeActionResult stale(String msg) {
            return new NodeActionResult(false, true, "stale_node", msg);
        }

        public static NodeActionResult fail(String code, String msg) {
            return new NodeActionResult(false, false, code, msg);
        }
    }

    private static volatile McpAccessibilityService instance;
    private final AtomicInteger treeGeneration = new AtomicInteger(1);
    private final ConcurrentHashMap<Integer, NodeRef> nodeRefs = new ConcurrentHashMap<>();
    private volatile boolean mutationSinceLastDump = true;
    private volatile String lastWinSig = "";
    private volatile String lastDumpPkg = "";
    private volatile int lastDumpDisplayId = -1;
    private volatile ImeEditor imeEditor = null;
    private final ExecutorService vdGuardExec = Executors.newSingleThreadExecutor();
    private final ExecutorService eventTriggerExec = Executors.newSingleThreadExecutor(r -> new Thread(r, "a11y-event-trigger"));
    private final Handler vdGuardHandler = new Handler(Looper.getMainLooper());
    private final VolumePause volumePause = new VolumePause();
    private final AtomicLong lastVdGuardMs = new AtomicLong(0L);
    private static final Object UI_EVENT_LOCK = new Object();
    private static final AtomicLong uiEventSeq = new AtomicLong(0L);
    private static volatile long lastUiEventUptimeMs = 0L;

    public static long getUiEventSeq() {
        return uiEventSeq.get();
    }

    public static boolean awaitUiEvent(long afterSeq, long maxWaitMs) {
        if (uiEventSeq.get() > afterSeq) {
            return true;
        }
        if (maxWaitMs <= 0L) {
            return false;
        }
        long deadline = android.os.SystemClock.uptimeMillis() + maxWaitMs;
        synchronized (UI_EVENT_LOCK) {
            while (uiEventSeq.get() <= afterSeq) {
                long rem = deadline - android.os.SystemClock.uptimeMillis();
                if (rem <= 0L) {
                    return false;
                }
                try {
                    UI_EVENT_LOCK.wait(rem);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * Event-driven UI settle wait:
     * 1) Wait up to initialWaitMs for the first UI event after beforeSeq.
     * 2) Once an event arrives, wait for a quiet window of quietMs (no new events),
     *    capped at maxWaitMs total. Returns elapsed milliseconds.
     */
    public static long waitForUiSettle(long beforeSeq, long initialWaitMs, long quietMs, long maxWaitMs) {
        long start = android.os.SystemClock.uptimeMillis();
        long maxTotal = Math.max(0L, maxWaitMs);
        if (maxTotal == 0L) {
            return 0L;
        }
        long deadline = start + maxTotal;
        long firstWait = Math.min(Math.max(0L, initialWaitMs), maxTotal);
        if (!awaitUiEvent(beforeSeq, firstWait)) {
            return android.os.SystemClock.uptimeMillis() - start;
        }
        long quiet = Math.max(20L, quietMs);
        while (true) {
            long now = android.os.SystemClock.uptimeMillis();
            long rem = deadline - now;
            if (rem <= 0L) {
                return now - start;
            }
            long curSeq = uiEventSeq.get();
            long stepWait = Math.min(quiet, rem);
            boolean gotMore = awaitUiEvent(curSeq, stepWait);
            if (!gotMore) {
                return android.os.SystemClock.uptimeMillis() - start;
            }
        }
    }
    private volatile long lastVdInteractionMs = 0L;
    private volatile String preInteractionMainPkg = "";
    private final Runnable vdGuardTask = () -> vdGuardExec.execute(() -> {
        ShizukuBridge.ensureActivePkgOnVirtualDisplay(getApplicationContext());
    });

    private void recordVdInteraction(int displayId) {
        if (displayId <= 0) return;
        String mainPkg = getForegroundPackageOnDisplay(Display.DEFAULT_DISPLAY);
        if (mainPkg != null) {
            preInteractionMainPkg = mainPkg;
        }
        lastVdInteractionMs = android.os.SystemClock.uptimeMillis();
    }

    private static boolean isOverlayUtilityPkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if ("com.android.systemui".equals(pkg)
                || "com.samsung.android.sidegesturepad".equals(pkg)
                || "com.samsung.android.app.cocktailbarservice".equals(pkg)
                || "com.samsung.android.edgepanel".equals(pkg)) {
            return true;
        }
        String lower = pkg.toLowerCase(java.util.Locale.US);
        return lower.contains("sidegesturepad") || lower.contains("cocktailbarservice");
    }

    private static boolean isSystemOrLauncherPkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if ("com.android.systemui".equals(pkg) || "com.djjproject.a11ymcp".equals(pkg)
                || "android".equals(pkg)) return true;
        String lower = pkg.toLowerCase(java.util.Locale.US);
        return lower.contains("launcher") || lower.endsWith(".home") || lower.contains("inputmethod");
    }

    public String getForegroundPackageOnDisplay(int displayId) {
        if (displayId < 0) {
            return "";
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
                List<AccessibilityWindowInfo> wins = all != null ? all.get(displayId) : null;
                if (wins != null && !wins.isEmpty()) {
                    String bestPkg = "";
                    long bestScore = Long.MIN_VALUE;
                    Rect bounds = new Rect();
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null) continue;
                        if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                        if (isOwnOverlayWindow(w)) continue;
                        w.getBoundsInScreen(bounds);
                        if (bounds.width() < 240 || bounds.height() < 240) continue;
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r == null) continue;
                        try {
                            CharSequence p = r.getPackageName();
                            if (p == null || p.length() == 0) continue;
                            String ps = p.toString();
                            if (isOverlayUtilityPkg(ps)) continue;
                            long areaBonus = Math.min(200000L, ((long) bounds.width() * (long) bounds.height()) / 10L);
                            long score = (w.isFocused() ? 1000000L : 0L)
                                    + (w.isActive() ? 500000L : 0L)
                                    + (long) w.getLayer() * 1000L
                                    + areaBonus;
                            if (!isSystemOrLauncherPkg(ps)) {
                                score += 500L;
                            }
                            if (score > bestScore) {
                                bestScore = score;
                                bestPkg = ps;
                            }
                        } finally {
                            r.recycle();
                        }
                    }
                    if (!bestPkg.isEmpty()) {
                        return bestPkg;
                    }
                }
            }
            if (displayId == Display.DEFAULT_DISPLAY) {
                AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
                if (activeRoot != null) {
                    try {
                        CharSequence p = activeRoot.getPackageName();
                        if (p != null && p.length() > 0) {
                            return p.toString();
                        }
                    } finally {
                        activeRoot.recycle();
                    }
                }
            }
            return "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static McpAccessibilityService getInstance() {
        return instance;
    }

    public static boolean isRunning() {
        return instance != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        updateHardwarePause();
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                AccessibilityServiceInfo info = getServiceInfo();
                if (info != null) {
                    info.flags |= 0x00008000; // FLAG_INPUT_METHOD_EDITOR
                    setServiceInfo(info);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public android.accessibilityservice.InputMethod onCreateInputMethod() {
        if (Build.VERSION.SDK_INT >= 33) {
            imeEditor = new ImeEditor(this);
            return imeEditor;
        }
        return super.onCreateInputMethod();
    }

    public static void syncHardwarePause() {
        McpAccessibilityService svc = instance;
        if (svc != null) {
            svc.updateHardwarePause();
        }
    }

    public void updateHardwarePause() {
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) return;
            boolean enabled = VolumePause.isKillswitchEnabled(this);
            if (enabled) {
                info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            } else {
                info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
                volumePause.reset();
            }
            setServiceInfo(info);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (!VolumePause.isKillswitchEnabled(this)
                || event == null
                || event.getKeyCode() != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false;
        }
        if (volumePause.onKeyEvent(event) && !McpBridgeService.isPaused(this)) {
            McpBridgeService.setPaused(this, true);
            EdgeLightingOverlay.hide();
            try {
                DeviceControlHelper.vibrate(this, 200L);
            } catch (Throwable ignored) {
            }
            vdGuardHandler.post(() -> android.widget.Toast.makeText(
                    this,
                    getString(R.string.accessibility_killswitch),
                    android.widget.Toast.LENGTH_SHORT).show());
        }
        return false;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }
        int eventType = event.getEventType();
        CharSequence evPkgCsTop = event.getPackageName();
        String evPkgTop = evPkgCsTop != null ? evPkgCsTop.toString() : "";
        String evClsTop = event.getClassName() != null ? event.getClassName().toString() : "";
        boolean isOwnOverlayEvent = false;
        if (getPackageName().equals(evPkgTop)) {
            // Classify own overlay window events vs actual MainActivity/dialog windows
            if (evClsTop.contains("EdgeLighting")
                    || evClsTop.contains("VirtualDisplayOverlay")
                    || evClsTop.contains("UserGuideOverlay")
                    || evClsTop.contains("VoiceCommandOverlay")
                    || evClsTop.contains("VisionFeedbackOverlay")
                    || evClsTop.contains("FrameLayout")
                    || evClsTop.contains("LinearLayout")
                    || evClsTop.contains("TextView")
                    || evClsTop.contains("ImageView")
                    || evClsTop.isEmpty()) {
                isOwnOverlayEvent = true;
            }
        }
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && !evPkgTop.isEmpty()
                && !isSystemOverlayPackage(evPkgTop)
                && !isOwnOverlayEvent) {
            lastWindowStatePkg = evPkgTop;
            lastWindowStateClass = evClsTop;
            lastWindowStateUptimeMs = android.os.SystemClock.uptimeMillis();
        }
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                || eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                || eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            boolean shouldSignal = true;
            if (isOwnOverlayEvent || isSystemOverlayPackage(evPkgTop)) {
                shouldSignal = false;
            } else if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                    || eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                if (ShizukuBridge.isPreferVirtualDisplay(this)
                        && ShizukuBridge.getVirtualDisplayId() > 0) {
                    String vdPkg = ShizukuBridge.getActiveVdPackage();
                    if (vdPkg != null && !vdPkg.isEmpty() && !vdPkg.equals(evPkgTop)) {
                        String ownPkg = getPackageName();
                        if (ownPkg.equals(evPkgTop) || evPkgTop.contains("launcher")) {
                            shouldSignal = false;
                        }
                    }
                }
            }
            if (shouldSignal) {
                lastUiEventUptimeMs = android.os.SystemClock.uptimeMillis();
                uiEventSeq.incrementAndGet();
                synchronized (UI_EVENT_LOCK) {
                    UI_EVENT_LOCK.notifyAll();
                }
            }
        }
        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            final android.content.Context appCtxWin = getApplicationContext();
            if (BackgroundMuteManager.getInstance().shouldCheckMainDisplayForeground(appCtxWin)) {
                String mainTop = getForegroundPackageOnDisplay(Display.DEFAULT_DISPLAY);
                maybeUnmuteMainDisplayForeground(appCtxWin, mainTop);
            }
            return;
        }
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return;
        }
        final CharSequence evWinPkg = event.getPackageName();
        final android.content.Context appCtxForEv = getApplicationContext();
        eventTriggerExec.execute(() -> {
            try {
                EventTriggerEngine.onWindowPackageChanged(appCtxForEv, evWinPkg);
            } catch (Throwable ignored) {
            }
        });
        final String mainEvPkg = evWinPkg != null ? evWinPkg.toString().trim() : "";
        if (BackgroundMuteManager.getInstance().shouldCheckMainDisplayForeground(appCtxForEv)) {
            String candidateMainPkg = mainEvPkg;
            if (candidateMainPkg.isEmpty()
                    || isSystemOrLauncherPkg(candidateMainPkg)
                    || isOverlayUtilityPkg(candidateMainPkg)
                    || !isPackageVisibleOnMainDisplay(candidateMainPkg)) {
                candidateMainPkg = getForegroundPackageOnDisplay(Display.DEFAULT_DISPLAY);
            }
            maybeUnmuteMainDisplayForeground(appCtxForEv, candidateMainPkg);
        }
        if (!ShizukuBridge.isPreferVirtualDisplay(this)) {
            return;
        }
        int vd = ShizukuBridge.getVirtualDisplayId();
        if (vd <= 0 || !VirtualDisplayOverlay.isOpen()) {
            return;
        }
        CharSequence evPkg = event.getPackageName();
        if (evPkg == null || evPkg.length() == 0) {
            return;
        }
        String evPkgStr = evPkg.toString();
        if (isSystemOrLauncherPkg(evPkgStr)) {
            return;
        }
        String activePkg = ShizukuBridge.getActiveVdPackage();
        String vdTopPkg = getForegroundPackageOnDisplay(vd);
        boolean matchesActive = (activePkg != null && activePkg.equals(evPkgStr))
                || (vdTopPkg != null && vdTopPkg.equals(evPkgStr));
        // Only intervene if evPkgStr actually appeared on Display 0 (not when already on VD)
        if (!isPackageVisibleOnMainDisplay(evPkgStr)) {
            return;
        }
        String cls = event.getClassName() != null ? event.getClassName().toString().toLowerCase() : "";
        boolean isTrampoline = cls.contains("scheme") || cls.contains("deeplink")
                || cls.contains("redirect") || cls.contains("bridge") || cls.contains("splash");
        long delayMs = isTrampoline ? 900L : 650L;
        if (!matchesActive) {
            long sinceVdTap = android.os.SystemClock.uptimeMillis() - lastVdInteractionMs;
            // Never blindly hijack Display 0 apps just because the user switched apps on the main display.
            // Only verify asynchronously via ActivityTaskManager launchedFromPackage whether the VD app
            // actually launched evPkgStr (e.g. Chrome on VD -> NaverPay deep link).
            boolean hasVdOrigin = (activePkg != null && !activePkg.isEmpty())
                    || (vdTopPkg != null && !vdTopPkg.isEmpty());
            if (!hasVdOrigin || sinceVdTap < 0L || sinceVdTap > 2500L || evPkgStr.equals(preInteractionMainPkg)) {
                return;
            }
            long now = android.os.SystemClock.uptimeMillis();
            long prev = lastVdGuardMs.get();
            if (now - prev < 350L || !lastVdGuardMs.compareAndSet(prev, now)) {
                return;
            }
            final String originA = activePkg != null ? activePkg : "";
            final String originB = vdTopPkg != null ? vdTopPkg : "";
            final int targetVd = vd;
            vdGuardHandler.postDelayed(() -> vdGuardExec.execute(() -> {
                ShizukuBridge.verifyAndRecoverCrossAppOnMain(
                        getApplicationContext(), evPkgStr, originA, originB, targetVd);
            }), delayMs);
            return;
        }
        if ((activePkg == null || activePkg.isEmpty()) && vdTopPkg != null && vdTopPkg.equals(evPkgStr)) {
            ShizukuBridge.setActiveVdPackage(evPkgStr);
            VdDriftWatchdog.getInstance().updateTargetPackage(evPkgStr);
        }
        long now = android.os.SystemClock.uptimeMillis();
        long prev = lastVdGuardMs.get();
        if (now - prev < 350L || !lastVdGuardMs.compareAndSet(prev, now)) {
            return;
        }
        // Debounce so SchemeActivity/WebViewActivity trampolines finish routing before moving stack back to VD
        vdGuardHandler.removeCallbacks(vdGuardTask);
        vdGuardHandler.postDelayed(vdGuardTask, delayMs);
    }

    private void maybeUnmuteMainDisplayForeground(android.content.Context appCtx, String pkg) {
        if (appCtx == null || pkg == null) return;
        String cleanPkg = pkg.trim();
        if (cleanPkg.isEmpty() || isSystemOrLauncherPkg(cleanPkg) || isOverlayUtilityPkg(cleanPkg)) {
            return;
        }
        if (!isPackageVisibleOnMainDisplay(cleanPkg)) {
            return;
        }
        int curVd = ShizukuBridge.getVirtualDisplayId();
        String curVdTop = (curVd > 0) ? getForegroundPackageOnDisplay(curVd) : null;
        long sinceVdTap = android.os.SystemClock.uptimeMillis() - lastVdInteractionMs;
        // Only suppress unmuting during an active VD interaction drift window while the app is still top on VD.
        // If the user directly opens the app on the main display, unmute it immediately even if VD is still open.
        boolean activeVdDrift = ShizukuBridge.isPreferVirtualDisplay(this)
                && curVd > 0
                && VirtualDisplayOverlay.isOpen()
                && cleanPkg.equals(curVdTop)
                && sinceVdTap >= 0L && sinceVdTap <= 2500L;
        if (!activeVdDrift) {
            BackgroundMuteManager.getInstance().onMainDisplayForeground(appCtx, cleanPkg);
        }
    }

    private boolean isPackageVisibleOnMainDisplay(String pkg) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return true;
        }
        try {
            SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
            if (all == null) return false;
            List<AccessibilityWindowInfo> mainWins = all.get(Display.DEFAULT_DISPLAY);
            if (mainWins == null) return false;
            for (AccessibilityWindowInfo w : mainWins) {
                if (w == null) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null) {
                    try {
                        CharSequence p = r.getPackageName();
                        if (p != null && pkg.equals(p.toString())) {
                            return true;
                        }
                    } finally {
                        r.recycle();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    @Override
    public void onInterrupt() {
        volumePause.reset();
    }

    @Override
    public void onDestroy() {
        volumePause.reset();
        if (instance == this) {
            instance = null;
        }
        vdGuardHandler.removeCallbacks(vdGuardTask);
        vdGuardExec.shutdownNow();
        super.onDestroy();
    }

    private static final ThreadLocal<Integer> TARGET_DISPLAY_OVERRIDE = new ThreadLocal<>();

    public static Integer getTargetDisplayOverride() {
        return TARGET_DISPLAY_OVERRIDE.get();
    }

    public static Integer setTargetDisplayOverride(int displayId) {
        Integer prev = TARGET_DISPLAY_OVERRIDE.get();
        if (displayId >= 0) {
            TARGET_DISPLAY_OVERRIDE.set(displayId);
        } else {
            TARGET_DISPLAY_OVERRIDE.remove();
        }
        return prev;
    }

    public static void restoreTargetDisplayOverride(Integer previous) {
        if (previous != null && previous >= 0) {
            TARGET_DISPLAY_OVERRIDE.set(previous);
        } else {
            TARGET_DISPLAY_OVERRIDE.remove();
        }
    }

    public static void clearTargetDisplayOverride() {
        TARGET_DISPLAY_OVERRIDE.remove();
    }

    public static int getTargetDisplayId() {
        Integer override = TARGET_DISPLAY_OVERRIDE.get();
        if (override != null && override >= 0) {
            return override;
        }
        McpAccessibilityService svc = instance;
        if (svc != null && !ShizukuBridge.isUsingVirtualDisplay(svc)) {
            return Display.DEFAULT_DISPLAY;
        }
        int vd = ShizukuBridge.getVirtualDisplayId();
        if (vd <= 0) {
            vd = ShellBackendRegistry.get().getVirtualDisplayId();
        }
        if (VirtualDisplayOverlay.isOpen() && vd > 0) {
            return vd;
        }
        return vd > 0 ? vd : -1;
    }

    public boolean hasTextOnTargetDisplay(String needle) {
        if (needle == null) return false;
        String q = needle.trim().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) return false;
        int targetDisplay = getTargetDisplayId();
        String ownPkg = getPackageName();
        if (containsTextInDisplay(targetDisplay, q, ownPkg, false)) {
            return true;
        }
        if (targetDisplay > 0) {
            // System BiometricPrompt / permission dialogs may appear on Display 0 even when targeting VD
            if (containsTextInDisplay(Display.DEFAULT_DISPLAY, q, ownPkg, true)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsTextInDisplay(int displayId, String needleLower, String ownPkg, boolean systemDialogsOnly) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
                if (all != null) {
                    List<AccessibilityWindowInfo> wins = all.get(displayId);
                    if (wins != null) {
                        for (AccessibilityWindowInfo w : wins) {
                            if (w == null) continue;
                            if (isOwnOverlayWindow(w)) {
                                continue;
                            }
                            AccessibilityNodeInfo root = w.getRoot();
                            if (root == null) continue;
                            CharSequence rPkg = root.getPackageName();
                            if (rPkg != null && ownPkg != null && ownPkg.contentEquals(rPkg)) {
                                continue;
                            }
                            if (systemDialogsOnly) {
                                String ps = rPkg != null ? rPkg.toString() : "";
                                if (!"com.android.systemui".equals(ps) && !"android".equals(ps)) {
                                    continue;
                                }
                            }
                            if (nodeTreeContainsText(root, needleLower, 0)) {
                                return true;
                            }
                        }
                        return false;
                    }
                }
            }
            if (!systemDialogsOnly) {
                List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
                for (AccessibilityNodeInfo root : roots) {
                    if (root == null) continue;
                    CharSequence rPkg = root.getPackageName();
                    if (rPkg != null && ownPkg != null && ownPkg.contentEquals(rPkg)) continue;
                    if (nodeTreeContainsText(root, needleLower, 0)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean nodeTreeContainsText(AccessibilityNodeInfo node, String needleLower, int depth) {
        if (node == null || depth > 40) return false;
        CharSequence t = node.getText();
        if (t != null && t.toString().toLowerCase(java.util.Locale.ROOT).contains(needleLower)) {
            return true;
        }
        CharSequence cd = node.getContentDescription();
        if (cd != null && cd.toString().toLowerCase(java.util.Locale.ROOT).contains(needleLower)) {
            return true;
        }
        int cnt = node.getChildCount();
        for (int i = 0; i < cnt; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch != null && nodeTreeContainsText(ch, needleLower, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private boolean isOwnOverlayWindow(AccessibilityWindowInfo w) {
        if (w == null) return true;
        int wType = w.getType();
        if (wType == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
            return true;
        }
        CharSequence title = w.getTitle();
        if (title != null) {
            String ts = title.toString();
            if (EdgeLightingOverlay.WINDOW_TITLE.equals(ts)
                    || VoiceCommandOverlay.WINDOW_TITLE.equals(ts)
                    || VisionFeedbackOverlay.WINDOW_TITLE.equals(ts)
                    || UserGuideOverlay.WINDOW_TITLE.equals(ts)
                    || ts.startsWith("A11yMCP ")) {
                return true;
            }
        }
        if (wType != AccessibilityWindowInfo.TYPE_APPLICATION) {
            AccessibilityNodeInfo r = null;
            try {
                r = w.getRoot();
                if (r != null) {
                    CharSequence rPkg = r.getPackageName();
                    if (rPkg != null && getPackageName().contentEquals(rPkg)) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (r != null) {
                    try { r.recycle(); } catch (Throwable ignored) {}
                }
            }
        }
        return false;
    }

    private List<AccessibilityNodeInfo> getRootsForDisplay(int displayId) {
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
            if (all != null) {
                List<AccessibilityWindowInfo> wins = all.get(displayId);
                if (wins != null && !wins.isEmpty()) {
                    // Sort windows so topmost active/focused TYPE_APPLICATION comes first,
                    // preventing status bar or background windows from consuming max_nodes.
                    List<AccessibilityWindowInfo> sorted = new ArrayList<>();
                    Rect wb = new Rect();
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null || isOwnOverlayWindow(w)) continue;
                        w.getBoundsInScreen(wb);
                        if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                                && (wb.width() < 200 || wb.height() < 200)) {
                            continue;
                        }
                        sorted.add(w);
                    }
                    sorted.sort((a, b) -> {
                        int pa = windowPriority(a);
                        int pb = windowPriority(b);
                        if (pa != pb) return Integer.compare(pb, pa);
                        return Integer.compare(b.getLayer(), a.getLayer());
                    });
                    for (AccessibilityWindowInfo w : sorted) {
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r != null) {
                            CharSequence rp = r.getPackageName();
                            if (rp != null && isOverlayUtilityPkg(rp.toString())
                                    && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                                r.recycle();
                                continue;
                            }
                            roots.add(r);
                        }
                    }
                }
            }
        }
        if (roots.isEmpty() && displayId == Display.DEFAULT_DISPLAY) {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null) {
                roots.add(r);
            }
        }
        return roots;
    }

    private static int windowPriority(AccessibilityWindowInfo w) {
        int type = w.getType();
        if (type == AccessibilityWindowInfo.TYPE_APPLICATION) {
            if (w.isFocused() && w.isActive()) return 50;
            if (w.isActive() || w.isFocused()) return 40;
            return 30;
        }
        if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return 20;
        if (type == AccessibilityWindowInfo.TYPE_SYSTEM) return 10;
        return 5;
    }

    private volatile long lastCachedCompactSeq = -1L;
    private volatile int lastCachedCompactDisplayId = -99;
    private volatile boolean lastCachedCompactInteractiveOnly = false;
    private volatile String lastCachedCompactPackageFilter = "";
    private volatile boolean lastCachedCompactExcludeSystemUi = false;
    private volatile boolean lastCachedCompactUltraSlim = false;
    private volatile ScreenDiffCache.ScreenSnapshot lastCachedCompactSnapshot = null;

    public void markUiMutated() {
        mutationSinceLastDump = true;
        lastCachedCompactSnapshot = null;
    }

    public String getWindowSignature(int displayId) {
        String fg = getForegroundPackageOnDisplay(displayId);
        return (fg != null ? fg : "") + "#" + computeWindowSignature(displayId);
    }

    private String computeWindowSignature(int displayId) {
        StringBuilder sb = new StringBuilder();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
                List<AccessibilityWindowInfo> wins = all != null ? all.get(displayId) : null;
                if (wins != null) {
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null) continue;
                        CharSequence title = w.getTitle();
                        if (isOwnOverlayWindow(w)) continue;
                        Rect b = new Rect();
                        w.getBoundsInScreen(b);
                        sb.append(w.getType()).append('|')
                                .append(title != null ? title : "").append('|')
                                .append(b.toShortString()).append('|')
                                .append(w.isActive()).append(';');
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return sb.toString();
    }

    private synchronized int prepareDumpGeneration(int displayId, String fgPkg, String winSig) {
        boolean sameScreen = !mutationSinceLastDump
                && displayId == lastDumpDisplayId
                && fgPkg.equals(lastDumpPkg)
                && winSig.equals(lastWinSig)
                && !nodeRefs.isEmpty();
        int gen;
        if (sameScreen) {
            gen = treeGeneration.get();
        } else {
            gen = treeGeneration.incrementAndGet();
            nodeRefs.clear();
            lastDumpDisplayId = displayId;
            lastDumpPkg = fgPkg;
            lastWinSig = winSig;
            mutationSinceLastDump = false;
        }
        return gen;
    }

    private static final class DisplayWindowSnapshot {
        final List<AccessibilityNodeInfo> roots;
        final String fgPkg;
        final String winSig;
        final boolean activeAppUnreadable;
        final boolean rootsEmpty;
        final boolean windowOffDisplay;
        DisplayWindowSnapshot(List<AccessibilityNodeInfo> roots, String fgPkg, String winSig,
                              boolean activeAppUnreadable, boolean rootsEmpty, boolean windowOffDisplay) {
            this.roots = roots;
            this.fgPkg = fgPkg != null ? fgPkg : "";
            this.winSig = winSig != null ? winSig : "";
            this.activeAppUnreadable = activeAppUnreadable;
            this.rootsEmpty = rootsEmpty;
            this.windowOffDisplay = windowOffDisplay;
        }
    }

    private volatile String lastWindowStatePkg = "";
    private volatile String lastWindowStateClass = "";
    private volatile long lastWindowStateUptimeMs = 0L;
    private volatile boolean lastDiagUnreadable = false;
    private volatile boolean lastDiagRootsEmpty = false;
    private volatile boolean lastDiagWindowOffDisplay = false;
    private volatile String lastScreenshotErrorCode = "";
    private volatile String lastScreenshotErrorMessage = "";

    public String getLastScreenshotErrorCode() {
        return lastScreenshotErrorCode != null ? lastScreenshotErrorCode : "";
    }

    public String getLastScreenshotErrorMessage() {
        return lastScreenshotErrorMessage != null ? lastScreenshotErrorMessage : "";
    }

    public JSONObject captureLastDumpDiagnostics(boolean truncated) {
        if (!lastDiagUnreadable && !lastDiagRootsEmpty && !lastDiagWindowOffDisplay && !truncated) {
            return null;
        }
        try {
            JSONObject d = new JSONObject();
            if (lastDiagUnreadable) d.put("active_application_unreadable", true);
            if (lastDiagRootsEmpty) d.put("roots_empty", true);
            if (lastDiagWindowOffDisplay) d.put("window_off_display", true);
            if (truncated) d.put("hierarchy_truncated", true);
            return d;
        } catch (Exception ignored) {
            return null;
        }
    }

    public JSONObject captureMinimalFocus() {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return null;
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        AccessibilityNodeInfo focused = null;
        for (AccessibilityNodeInfo r : roots) {
            try {
                if (focused == null && r != null) {
                    focused = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                }
            } catch (Throwable ignored) {
            } finally {
                if (r != null) {
                    try { r.recycle(); } catch (Throwable ignored) {}
                }
            }
        }
        if (focused == null) return null;
        try {
            JSONObject f = new JSONObject();
            CharSequence pkg = focused.getPackageName();
            CharSequence cls = focused.getClassName();
            String resId = focused.getViewIdResourceName();
            boolean isPwd = focused.isPassword();
            boolean editable = focused.isEditable();
            if (pkg != null) f.put("package_name", pkg.toString());
            if (cls != null) f.put("class_name", cls.toString());
            if (resId != null && !resId.isEmpty()) f.put("resource_id", resId);
            f.put("editable", editable);
            if (isPwd) {
                f.put("password", true);
                f.put("text", "[PASSWORD]");
            } else {
                CharSequence txt = focused.getText();
                if (txt != null && txt.length() > 0) {
                    String s = txt.toString();
                    if (s.length() > 120) {
                        f.put("text", s.substring(0, 120));
                        f.put("text_clipped", true);
                    } else {
                        f.put("text", s);
                    }
                }
            }
            return f;
        } catch (Exception ignored) {
            return null;
        } finally {
            try { focused.recycle(); } catch (Throwable ignored) {}
        }
    }

    public static boolean isSplashOrGatewayClass(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        String low = cls.toLowerCase(java.util.Locale.US);
        return low.contains("splash")
                || low.contains("gateway")
                || low.contains("launcher")
                || low.contains("router")
                || low.contains("intro");
    }

    public String waitForSplashPass(String targetPkg, int maxWaitMs) {
        if (maxWaitMs <= 0) return "not_splash";
        String pkg = targetPkg != null ? targetPkg.trim() : "";
        String cls = lastWindowStateClass;
        String curPkg = lastWindowStatePkg;
        boolean matchesPkg = pkg.isEmpty() || pkg.equals(curPkg);
        if (!matchesPkg || !isSplashOrGatewayClass(cls)) {
            return "not_splash";
        }
        long deadline = android.os.SystemClock.uptimeMillis() + maxWaitMs;
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            long seq = getUiEventSeq();
            long rem = deadline - android.os.SystemClock.uptimeMillis();
            if (rem <= 0L) break;
            awaitUiEvent(seq, Math.min(200L, rem));
            if (Thread.currentThread().isInterrupted()) break;
            String nowCls = lastWindowStateClass;
            if (!isSplashOrGatewayClass(nowCls)) {
                return "settled";
            }
        }
        return "splash_capped";
    }

    public boolean hasActiveProgressBar() {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return false;
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        boolean found = false;
        for (AccessibilityNodeInfo r : roots) {
            try {
                if (!found && r != null) {
                    found = findVisibleProgressBar(r, 0);
                }
            } catch (Throwable ignored) {
            } finally {
                if (r != null) {
                    try { r.recycle(); } catch (Throwable ignored) {}
                }
            }
        }
        return found;
    }

    private boolean findVisibleProgressBar(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 20) return false;
        CharSequence cls = node.getClassName();
        if (cls != null && "android.widget.ProgressBar".contentEquals(cls) && node.isVisibleToUser()) {
            Rect b = new Rect();
            node.getBoundsInScreen(b);
            if (!b.isEmpty() && b.width() >= 8 && b.height() >= 8) {
                return true;
            }
        }
        int cnt = node.getChildCount();
        for (int i = 0; i < cnt; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch != null) {
                try {
                    if (findVisibleProgressBar(ch, depth + 1)) return true;
                } finally {
                    try { ch.recycle(); } catch (Throwable ignored) {}
                }
            }
        }
        return false;
    }

    public String waitForProgressBarClear(int maxWaitMs) {
        if (maxWaitMs <= 0 || !hasActiveProgressBar()) return "none";
        long deadline = android.os.SystemClock.uptimeMillis() + maxWaitMs;
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            long seq = getUiEventSeq();
            long rem = deadline - android.os.SystemClock.uptimeMillis();
            if (rem <= 0L) break;
            awaitUiEvent(seq, Math.min(200L, rem));
            if (Thread.currentThread().isInterrupted()) break;
            if (!hasActiveProgressBar()) {
                return "cleared";
            }
        }
        return "capped";
    }

    private Rect getMainAppWindowBounds(int displayId) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || displayId < 0) return null;
        try {
            SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
            List<AccessibilityWindowInfo> wins = all != null ? all.get(displayId) : null;
            if (wins == null) return null;
            for (AccessibilityWindowInfo w : wins) {
                if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                CharSequence title = w.getTitle();
                if (isOwnOverlayWindow(w)) continue;
                Rect b = new Rect();
                w.getBoundsInScreen(b);
                if (!b.isEmpty()) return b;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public void waitForWindowStill(int displayId, int maxWaitMs) {
        if (displayId < 0 || maxWaitMs <= 0) return;
        // Zero overhead on static screens: only sample if a UI event happened very recently
        long sinceLast = android.os.SystemClock.uptimeMillis() - lastUiEventUptimeMs;
        if (sinceLast > 120L) return;
        Rect prev = getMainAppWindowBounds(displayId);
        if (prev == null) return;
        long deadline = android.os.SystemClock.uptimeMillis() + Math.min(300, maxWaitMs);
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            try { Thread.sleep(55L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
            Rect cur = getMainAppWindowBounds(displayId);
            if (cur == null || cur.equals(prev)) {
                return;
            }
            prev = cur;
        }
    }

    private DisplayWindowSnapshot captureDisplayWindowSnapshot(int displayId) {
        waitForWindowStill(displayId, 300);
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        StringBuilder sigSb = new StringBuilder();
        String fgPkg = "";
        boolean activeAppUnreadable = false;
        boolean windowOffDisplay = false;
        Rect screenRect = getTargetScreenRect(displayId);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
                List<AccessibilityWindowInfo> wins = all != null ? all.get(displayId) : null;
                if (wins != null && !wins.isEmpty()) {
                    List<AccessibilityWindowInfo> sortedWins = new ArrayList<>();
                    for (AccessibilityWindowInfo w : wins) {
                        if (w != null && !isOwnOverlayWindow(w)) {
                            sortedWins.add(w);
                        }
                    }
                    sortedWins.sort((a, b2) -> {
                        int pa = windowPriority(a);
                        int pb = windowPriority(b2);
                        if (pa != pb) return Integer.compare(pb, pa);
                        return Integer.compare(b2.getLayer(), a.getLayer());
                    });
                    for (AccessibilityWindowInfo w : sortedWins) {
                        CharSequence title = w.getTitle();
                        Rect b = new Rect();
                        w.getBoundsInScreen(b);
                        boolean isTinyEdgeStrip = (w.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD)
                                && (b.width() < 200 || b.height() < 200);
                        AccessibilityNodeInfo root = w.getRoot();
                        String rootPkg = (root != null && root.getPackageName() != null)
                                ? root.getPackageName().toString() : "";
                        if (!rootPkg.isEmpty() && isSystemOverlayPackage(rootPkg)) {
                            if (root != null) root.recycle();
                            continue;
                        }
                        if (isTinyEdgeStrip) {
                            if (root != null) root.recycle();
                            continue;
                        }
                        sigSb.append(w.getType()).append('|')
                                .append(title != null ? title : "").append('|')
                                .append(b.left).append(',').append(b.top).append(',')
                                .append(b.right).append(',').append(b.bottom).append(';');
                        if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                            if (root == null) {
                                activeAppUnreadable = true;
                            }
                            if (screenRect != null && !screenRect.isEmpty() && !b.isEmpty()
                                    && !Rect.intersects(screenRect, b)) {
                                windowOffDisplay = true;
                            }
                        }
                        if (root != null) {
                            roots.add(root);
                            if (fgPkg.isEmpty() && !rootPkg.isEmpty() && !isSystemOverlayPackage(rootPkg)) {
                                fgPkg = rootPkg;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (roots.isEmpty()) {
            roots = getRootsForDisplay(displayId);
            if (sigSb.length() == 0) {
                sigSb.append(computeWindowSignature(displayId));
            }
            for (AccessibilityNodeInfo r : roots) {
                if (r != null && r.getPackageName() != null) {
                    String p = r.getPackageName().toString();
                    if (!p.isEmpty() && !isSystemOverlayPackage(p)) {
                        fgPkg = p;
                        break;
                    }
                }
            }
            if (fgPkg.isEmpty() && !roots.isEmpty() && roots.get(0).getPackageName() != null) {
                fgPkg = roots.get(0).getPackageName().toString();
            }
        }
        boolean rootsEmpty = roots.isEmpty();
        lastDiagUnreadable = activeAppUnreadable;
        lastDiagRootsEmpty = rootsEmpty;
        lastDiagWindowOffDisplay = windowOffDisplay;
        return new DisplayWindowSnapshot(roots, fgPkg, sigSb.toString(), activeAppUnreadable, rootsEmpty, windowOffDisplay);
    }

    private static boolean isSystemOverlayPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if ("com.android.systemui".equals(pkg)
                || "com.samsung.android.sidegesturepad".equals(pkg)
                || "com.samsung.android.app.cocktailbarservice".equals(pkg)
                || "com.samsung.android.app.appsedge".equals(pkg)
                || "com.samsung.android.app.taskedge".equals(pkg)
                || "com.samsung.android.app.clipboardedge".equals(pkg)
                || "com.samsung.android.app.aodservice".equals(pkg)
                || "com.samsung.android.edgepanel".equals(pkg)) {
            return true;
        }
        String lower = pkg.toLowerCase(java.util.Locale.US);
        return lower.contains("sidegesturepad") || lower.contains("cocktailbarservice");
    }

    private static boolean shouldIncludeRootPackage(
            AccessibilityNodeInfo root, String packageFilter, boolean excludeSystemUi, String fgPkg) {
        if (root == null) return false;
        String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
        String pf = packageFilter != null ? packageFilter.trim() : "";
        if (!pf.isEmpty()) {
            if ("foreground".equalsIgnoreCase(pf) || "app".equalsIgnoreCase(pf)) {
                if (fgPkg != null && !fgPkg.isEmpty()) {
                    return fgPkg.equals(rootPkg);
                }
                return !isSystemOverlayPackage(rootPkg);
            }
            if (rootPkg.equalsIgnoreCase(pf)) return true;
            return rootPkg.toLowerCase(java.util.Locale.US).contains(pf.toLowerCase(java.util.Locale.US));
        }
        if (excludeSystemUi && isSystemOverlayPackage(rootPkg)) {
            return false;
        }
        return true;
    }

    public JSONArray dumpUiTree() throws Exception {
        return dumpUiTree(null, false);
    }

    public JSONArray dumpUiTree(String packageFilter, boolean excludeSystemUi) throws Exception {
        int displayId = getTargetDisplayId();
        JSONArray arr = new JSONArray();
        if (displayId < 0) {
            return arr;
        }
        DisplayWindowSnapshot dws = captureDisplayWindowSnapshot(displayId);
        int gen = prepareDumpGeneration(displayId, dws.fgPkg, dws.winSig);
        Rect screenRect = getTargetScreenRect(displayId);
        int[] counter = new int[]{0};
        java.util.HashMap<String, Integer> sigCounts = new java.util.HashMap<>();
        boolean ignoreVis = (displayId > 0 && !VirtualDisplayOverlay.isWindowVisible());
        for (AccessibilityNodeInfo root : dws.roots) {
            try {
                if (!shouldIncludeRootPackage(root, packageFilter, excludeSystemUi, dws.fgPkg)) {
                    continue;
                }
                collectNodes(root, arr, null, counter, 0, gen, screenRect, false, sigCounts, false, ignoreVis);
            } finally {
                root.recycle();
            }
        }
        return arr;
    }

    public ScreenDiffCache.ScreenSnapshot dumpUiCompactSnapshot() {
        return dumpUiCompactSnapshot(false, null, false);
    }

    public ScreenDiffCache.ScreenSnapshot dumpUiCompactSnapshot(boolean interactiveOnly) {
        return dumpUiCompactSnapshot(interactiveOnly, null, false);
    }

    public ScreenDiffCache.ScreenSnapshot dumpUiCompactSnapshot(
            boolean interactiveOnly, String packageFilter, boolean excludeSystemUi) {
        return dumpUiCompactSnapshot(interactiveOnly, packageFilter, excludeSystemUi, false);
    }

    public ScreenDiffCache.ScreenSnapshot dumpUiCompactSnapshot(
            boolean interactiveOnly, String packageFilter, boolean excludeSystemUi, boolean ultraSlim) {
        int displayId = getTargetDisplayId();
        List<String> lines = new ArrayList<>();
        if (displayId < 0) {
            return new ScreenDiffCache.ScreenSnapshot("", "", treeGeneration.get(), lines);
        }
        String normFilter = packageFilter != null ? packageFilter.trim() : "";
        long seqBefore = getUiEventSeq();
        ScreenDiffCache.ScreenSnapshot cached = lastCachedCompactSnapshot;
        if (!mutationSinceLastDump
                && cached != null
                && lastCachedCompactSeq == seqBefore
                && lastCachedCompactDisplayId == displayId
                && lastCachedCompactInteractiveOnly == interactiveOnly
                && normFilter.equals(lastCachedCompactPackageFilter)
                && lastCachedCompactExcludeSystemUi == excludeSystemUi
                && lastCachedCompactUltraSlim == ultraSlim
                && !nodeRefs.isEmpty()) {
            return cached;
        }
        DisplayWindowSnapshot dws = captureDisplayWindowSnapshot(displayId);
        int gen = prepareDumpGeneration(displayId, dws.fgPkg, dws.winSig);
        Rect screenRect = getTargetScreenRect(displayId);
        int[] counter = new int[]{0};
        java.util.HashMap<String, Integer> sigCounts = new java.util.HashMap<>();
        boolean ignoreVis = (displayId > 0 && !VirtualDisplayOverlay.isWindowVisible());
        for (AccessibilityNodeInfo root : dws.roots) {
            try {
                if (!shouldIncludeRootPackage(root, normFilter, excludeSystemUi, dws.fgPkg)) {
                    continue;
                }
                collectNodes(root, null, lines, counter, 0, gen, screenRect, interactiveOnly, sigCounts, ultraSlim, ignoreVis);
            } catch (Exception ignored) {
            } finally {
                root.recycle();
            }
        }
        ScreenDiffCache.ScreenSnapshot snap = new ScreenDiffCache.ScreenSnapshot(dws.fgPkg, dws.winSig, gen, lines);
        if (getUiEventSeq() == seqBefore) {
            lastCachedCompactSeq = seqBefore;
            lastCachedCompactDisplayId = displayId;
            lastCachedCompactInteractiveOnly = interactiveOnly;
            lastCachedCompactPackageFilter = normFilter;
            lastCachedCompactExcludeSystemUi = excludeSystemUi;
            lastCachedCompactUltraSlim = ultraSlim;
            lastCachedCompactSnapshot = snap;
        }
        return snap;
    }

    private Rect getTargetScreenRect(int displayId) {
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (dm != null) {
                Display d = dm.getDisplay(displayId >= 0 ? displayId : Display.DEFAULT_DISPLAY);
                if (d != null) {
                    android.graphics.Point sz = new android.graphics.Point();
                    d.getRealSize(sz);
                    if (sz.x > 0 && sz.y > 0) {
                        return new Rect(0, 0, sz.x, sz.y);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return new Rect(0, 0, Math.max(1080, dm.widthPixels), Math.max(1920, dm.heightPixels));
    }

    public static String computeStableKey(String pkg, String cls, String resId, String text, String desc, int occIdx) {
        String base = computeBaseSig(pkg, cls, resId, text, desc) + "|" + occIdx;
        int h = 0x811c9dc5;
        for (int i = 0; i < base.length(); i++) {
            h ^= base.charAt(i);
            h *= 0x01000193;
        }
        return String.format(java.util.Locale.US, "%08x", h);
    }

    private static String computeBaseSig(String pkg, String cls, String resId, String text, String desc) {
        String shortCls = cls != null ? cls : "";
        int dot = shortCls.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < shortCls.length()) shortCls = shortCls.substring(dot + 1);
        String shortId = resId != null ? resId : "";
        int slash = shortId.indexOf('/');
        if (slash >= 0 && slash + 1 < shortId.length()) shortId = shortId.substring(slash + 1);
        String t = text != null ? text.trim() : "";
        if (t.length() > 48) t = t.substring(0, 48);
        String ds = desc != null ? desc.trim() : "";
        if (ds.length() > 48) ds = ds.substring(0, 48);
        return (pkg != null ? pkg : "") + "|" + shortCls + "|" + shortId + "|" + t + "|" + ds;
    }

    private void collectNodes(AccessibilityNodeInfo node, JSONArray out, List<String> compactOut,
                              int[] counter, int depth, int gen, Rect screenRect,
                              boolean interactiveOnly, java.util.Map<String, Integer> sigCounts) throws Exception {
        collectNodes(node, out, compactOut, counter, depth, gen, screenRect, interactiveOnly, sigCounts, false, false);
    }

    private void collectNodes(AccessibilityNodeInfo node, JSONArray out, List<String> compactOut,
                              int[] counter, int depth, int gen, Rect screenRect,
                              boolean interactiveOnly, java.util.Map<String, Integer> sigCounts,
                              boolean ultraSlim) throws Exception {
        collectNodes(node, out, compactOut, counter, depth, gen, screenRect, interactiveOnly, sigCounts, ultraSlim, false);
    }

    private void collectNodes(AccessibilityNodeInfo node, JSONArray out, List<String> compactOut,
                              int[] counter, int depth, int gen, Rect screenRect,
                              boolean interactiveOnly, java.util.Map<String, Integer> sigCounts,
                              boolean ultraSlim, boolean ignoreVisibility) throws Exception {
        if (node == null) return;
        Rect rect = new Rect();
        node.getBoundsInScreen(rect);
        if (rect.width() > 0 && rect.height() > 0 && screenRect != null && !Rect.intersects(rect, screenRect)) {
            return;
        }
        boolean visible = rect.width() > 0 && rect.height() > 0 && (ignoreVisibility || node.isVisibleToUser());

        CharSequence textCs = node.getText();
        CharSequence descCs = node.getContentDescription();
        String text = RiskGuard.stripInvisible(textCs != null ? textCs.toString() : "");
        if (node.isPassword() && !text.isEmpty()) {
            text = "••••";
        }
        String desc = RiskGuard.stripInvisible(descCs != null ? descCs.toString() : "");
        String resId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
        String cls = node.getClassName() != null ? node.getClassName().toString() : "";
        String pkg = node.getPackageName() != null ? node.getPackageName().toString() : "";
        boolean isInteractive = node.isClickable() || node.isEditable() || node.isScrollable() || node.isCheckable();
        boolean hasLabel = !text.isEmpty() || !desc.isEmpty();

        boolean include;
        if (interactiveOnly) {
            include = visible && isInteractive;
        } else if (compactOut != null && out == null) {
            // Compact mode: drop empty non-interactive layout wrappers that only carry a resource_id
            include = visible && (hasLabel || isInteractive);
        } else {
            include = visible && (hasLabel || !resId.isEmpty() || isInteractive);
        }

        if (include) {
            String effectiveText = text;
            if (interactiveOnly && !hasLabel && (node.isClickable() || node.isCheckable())) {
                String agg = collectDescendantCardLabel(node, 5, 120);
                if (!agg.isEmpty()) {
                    effectiveText = agg;
                }
            }
            int idx = counter[0]++;
            int nodeId = gen * 1000 + idx + 1;
            String baseSig = computeBaseSig(pkg, cls, resId, effectiveText, desc);
            int occ = sigCounts.getOrDefault(baseSig, 0);
            sigCounts.put(baseSig, occ + 1);
            String stableKey = computeStableKey(pkg, cls, resId, effectiveText, desc, occ);
            nodeRefs.put(nodeId, new NodeRef(nodeId, gen, pkg, cls, resId, effectiveText, desc, rect));

            if (out != null) {
                JSONObject obj = new JSONObject();
                obj.put("node_id", nodeId);
                obj.put("stable_key", stableKey);
                obj.put("index", idx);
                obj.put("depth", depth);
                obj.put("text", text);
                obj.put("desc", desc);
                obj.put("resource_id", resId);
                obj.put("class", cls);
                obj.put("package", pkg);
                obj.put("clickable", node.isClickable());
                obj.put("editable", node.isEditable());
                if (node.isPassword()) {
                    obj.put("password", true);
                }
                obj.put("scrollable", node.isScrollable());
                obj.put("checked", node.isChecked());
                obj.put("focused", node.isFocused());
                obj.put("bounds", "[" + rect.left + "," + rect.top + "][" + rect.right + "," + rect.bottom + "]");
                obj.put("center_x", rect.centerX());
                obj.put("center_y", rect.centerY());
                out.put(obj);
            }

            if (compactOut != null) {
                compactOut.add(ultraSlim
                        ? formatUltraSlimLine(nodeId, effectiveText, desc, resId, node)
                        : formatCompactLine(nodeId, stableKey, cls, effectiveText, desc, resId, node, rect));
            }
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    collectNodes(child, out, compactOut, counter, depth + 1, gen, screenRect, interactiveOnly, sigCounts, ultraSlim, ignoreVisibility);
                } finally {
                    child.recycle();
                }
            }
        }
    }

    private static String collectDescendantCardLabel(AccessibilityNodeInfo container, int maxDepth, int maxChars) {
        if (container == null || maxDepth <= 0 || maxChars <= 0) return "";
        java.util.List<String> parts = new ArrayList<>();
        int[] totalLen = new int[]{0};
        collectDescendantTextRec(container, 0, maxDepth, maxChars, parts, totalLen);
        if (parts.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(" | ");
            sb.append(parts.get(i));
        }
        String joined = sb.toString();
        return joined.length() > maxChars ? joined.substring(0, maxChars - 1) + "…" : joined;
    }

    private static void collectDescendantTextRec(
            AccessibilityNodeInfo node, int depth, int maxDepth, int maxChars,
            java.util.List<String> parts, int[] totalLen) {
        if (node == null || depth >= maxDepth || totalLen[0] >= maxChars || parts.size() >= 6) return;
        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            if (totalLen[0] >= maxChars || parts.size() >= 6) break;
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                if (!child.isVisibleToUser()) continue;
                // Stop at nested independent interactive controls so we don't duplicate child buttons
                if (child.isClickable() || child.isEditable() || child.isCheckable()) continue;
                CharSequence tCs = child.getText();
                CharSequence dCs = child.getContentDescription();
                String t = RiskGuard.stripInvisible(tCs != null ? tCs.toString() : "").replace("\n", " ").trim();
                String d = RiskGuard.stripInvisible(dCs != null ? dCs.toString() : "").replace("\n", " ").trim();
                String piece = !t.isEmpty() ? t : d;
                if (!piece.isEmpty() && !parts.contains(piece)) {
                    parts.add(piece);
                    totalLen[0] += piece.length() + 3;
                }
                collectDescendantTextRec(child, depth + 1, maxDepth, maxChars, parts, totalLen);
            } finally {
                child.recycle();
            }
        }
    }

    private static String formatUltraSlimLine(int nodeId, String text, String desc,
                                              String resId, AccessibilityNodeInfo node) {
        StringBuilder sb = new StringBuilder();
        sb.append(nodeId);
        StringBuilder flags = new StringBuilder();
        if (node.isClickable()) flags.append('C');
        if (node.isEditable()) flags.append('E');
        if (node.isScrollable()) flags.append('S');
        if (node.isChecked()) flags.append('K');
        if (node.isFocused()) flags.append('F');
        if (flags.length() > 0) {
            sb.append(':').append(flags);
        }
        String label = !text.isEmpty() ? text : desc;
        if (!label.isEmpty()) {
            String clipped = label.length() > 120 ? label.substring(0, 120) + "…" : label;
            sb.append(" \"").append(clipped.replace("\n", " ")).append('"');
        } else if (!resId.isEmpty()) {
            int slash = resId.indexOf('/');
            String shortId = (slash >= 0 && slash + 1 < resId.length()) ? resId.substring(slash + 1) : resId;
            sb.append(" #").append(shortId);
        }
        return sb.toString();
    }

    private static String formatCompactLine(int nodeId, String stableKey, String cls, String text, String desc,
                                            String resId, AccessibilityNodeInfo node, Rect rect) {
        String shortCls = cls;
        int dot = cls.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < cls.length()) {
            shortCls = cls.substring(dot + 1);
        }
        StringBuilder sb = new StringBuilder();
        sb.append('[').append(nodeId).append("] @").append(stableKey).append(' ').append(shortCls);
        String label = !text.isEmpty() ? text : desc;
        if (!label.isEmpty()) {
            String clipped = label.length() > 80 ? label.substring(0, 80) + "…" : label;
            sb.append(" \"").append(clipped.replace("\n", " ")).append('"');
        }
        if (!resId.isEmpty()) {
            int slash = resId.indexOf('/');
            String shortId = (slash >= 0 && slash + 1 < resId.length()) ? resId.substring(slash + 1) : resId;
            sb.append(" #").append(shortId);
        }
        StringBuilder flags = new StringBuilder();
        if (node.isClickable()) flags.append('C');
        if (node.isEditable()) flags.append('E');
        if (node.isScrollable()) flags.append('S');
        if (node.isChecked()) flags.append('K');
        if (node.isFocused()) flags.append('F');
        if (flags.length() > 0) {
            sb.append(" <").append(flags).append('>');
        }
        sb.append(" [").append(rect.left).append(',').append(rect.top)
                .append(',').append(rect.right).append(',').append(rect.bottom).append(']');
        return sb.toString();
    }

    public String checkRiskAtPoint(int x, int y) {
        if (!RiskGuard.isEnabled(this)) return null;
        int displayId = getTargetDisplayId();
        if (displayId < 0) return null;
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            AccessibilityNodeInfo best = null;
            long bestArea = Long.MAX_VALUE;
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo cand = findSmallestNodeAt(root, x, y);
                if (cand != null) {
                    Rect r = new Rect();
                    cand.getBoundsInScreen(r);
                    long area = (long) r.width() * r.height();
                    if (area < bestArea) {
                        if (best != null) best.recycle();
                        best = cand;
                        bestArea = area;
                    } else {
                        cand.recycle();
                    }
                }
            }
            if (best == null) return null;
            try {
                String hit = checkNodeAndClickableAncestorRisk(best);
                if (hit != null) return hit;
            } finally {
                best.recycle();
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) r.recycle();
        }
        return null;
    }

    public String getNodeLabelForConfirm(int nodeId) {
        NodeRef ref = nodeRefs.get(nodeId);
        if (ref == null) return "";
        StringBuilder sb = new StringBuilder();
        if (ref.text != null && !ref.text.isEmpty()) sb.append(ref.text);
        if (ref.desc != null && !ref.desc.isEmpty()) {
            if (sb.length() > 0) sb.append(" ");
            sb.append(ref.desc);
        }
        return sb.toString().trim();
    }

    public String checkRiskForNodeId(int nodeId) {
        if (!RiskGuard.isEnabled(this)) return null;
        NodeRef ref = nodeRefs.get(nodeId);
        if (ref == null) return null;
        String hit = RiskGuard.classifyText(ref.text);
        if (hit != null) return hit;
        hit = RiskGuard.classifyText(ref.desc);
        if (hit != null) return hit;
        return RiskGuard.classifyResId(ref.resId);
    }

    public String checkRiskForQuery(String text, String desc, String resourceId) {
        if (!RiskGuard.isEnabled(this)) return null;
        String hit = RiskGuard.classifyText(text);
        if (hit != null) return hit;
        hit = RiskGuard.classifyText(desc);
        if (hit != null) return hit;
        hit = RiskGuard.classifyResId(resourceId);
        if (hit != null) return hit;
        int displayId = getTargetDisplayId();
        if (displayId < 0) return null;
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo target = findMatchingNode(root, text, desc, resourceId);
                if (target != null) {
                    try {
                        String h = checkNodeAndClickableAncestorRisk(target);
                        if (h != null) return h;
                    } finally {
                        target.recycle();
                    }
                }
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) r.recycle();
        }
        return null;
    }

    private AccessibilityNodeInfo findSmallestNodeAt(AccessibilityNodeInfo node, int x, int y) {
        if (node == null) return null;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.width() > 0 && r.height() > 0 && !r.contains(x, y)) return null;
        boolean selfHit = r.contains(x, y) && node.isVisibleToUser();
        AccessibilityNodeInfo best = selfHit ? AccessibilityNodeInfo.obtain(node) : null;
        long bestArea = selfHit ? (long) r.width() * r.height() : Long.MAX_VALUE;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) {
                try {
                    AccessibilityNodeInfo sub = findSmallestNodeAt(c, x, y);
                    if (sub != null) {
                        Rect sr = new Rect();
                        sub.getBoundsInScreen(sr);
                        long sArea = (long) sr.width() * sr.height();
                        if (best == null || sArea <= bestArea) {
                            if (best != null) best.recycle();
                            best = sub;
                            bestArea = sArea;
                        } else {
                            sub.recycle();
                        }
                    }
                } finally {
                    c.recycle();
                }
            }
        }
        return best;
    }

    private String checkNodeAndClickableAncestorRisk(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = AccessibilityNodeInfo.obtain(node);
        for (int depth = 0; depth < 6 && cur != null; depth++) {
            String t = cur.getText() != null ? cur.getText().toString() : "";
            String d = cur.getContentDescription() != null ? cur.getContentDescription().toString() : "";
            String id = cur.getViewIdResourceName() != null ? cur.getViewIdResourceName() : "";
            String hit = RiskGuard.classifyText(t);
            if (hit != null) { cur.recycle(); return hit; }
            hit = RiskGuard.classifyText(d);
            if (hit != null) { cur.recycle(); return hit; }
            hit = RiskGuard.classifyResId(id);
            if (hit != null) { cur.recycle(); return hit; }
            if (cur.isClickable()) {
                cur.recycle();
                break;
            }
            AccessibilityNodeInfo parent = cur.getParent();
            cur.recycle();
            cur = parent;
        }
        return null;
    }

    private boolean isMainKeyboardVisible() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
                if (all != null) {
                    List<AccessibilityWindowInfo> mainWins = all.get(Display.DEFAULT_DISPLAY);
                    if (mainWins != null) {
                        for (AccessibilityWindowInfo w : mainWins) {
                            if (w != null && w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                                return true;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private boolean shouldBlockLegacyTouchForMainKeyboard(int displayId) {
        return Build.VERSION.SDK_INT <= 33
                && displayId > 0
                && ShizukuBridge.isVdIsolateFocus(this)
                && isMainKeyboardVisible();
    }

    private boolean tryAccessibilityActionAt(int displayId, float x, float y, int action) {
        int ix = Math.round(x);
        int iy = Math.round(y);
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        for (int i = roots.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo hit = findSmallestNodeAt(roots.get(i), ix, iy);
            AccessibilityNodeInfo cur = hit;
            for (int depth = 0; depth < 8 && cur != null; depth++) {
                boolean eligible = (action == AccessibilityNodeInfo.ACTION_LONG_CLICK)
                        ? cur.isLongClickable()
                        : cur.isClickable();
                if (eligible && cur.performAction(action)) {
                    return true;
                }
                cur = cur.getParent();
            }
        }
        return false;
    }

    private boolean tryAccessibilityScrollForSwipe(int displayId, float x1, float y1, float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        if (Math.abs(dx) < 60f && Math.abs(dy) < 60f) return false;
        int action = (Math.abs(dy) >= Math.abs(dx))
                ? (dy < 0 ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                : (dx < 0 ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        int ix = Math.round(x1);
        int iy = Math.round(y1);
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        for (int i = roots.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo cur = findSmallestNodeAt(roots.get(i), ix, iy);
            for (int depth = 0; depth < 10 && cur != null; depth++) {
                if (cur.isScrollable() && cur.performAction(action)) {
                    return true;
                }
                cur = cur.getParent();
            }
        }
        return false;
    }

    public boolean tap(float x, float y) {
        markUiMutated();
        int displayId = getTargetDisplayId();
        if (Build.VERSION.SDK_INT <= 33 && displayId > 0) {
            if (tryAccessibilityActionAt(displayId, x, y, AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
            if (shouldBlockLegacyTouchForMainKeyboard(displayId)) {
                return false;
            }
        }
        return swipe(x, y, x, y, 50L);
    }

    public boolean doubleTap(float x, float y, long intervalMs) {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return false;
        long gap = Math.max(30L, Math.min(300L, intervalMs > 0 ? intervalMs : 80L));
        if (displayId > 0) {
            if (shouldBlockLegacyTouchForMainKeyboard(displayId)) {
                return tryAccessibilityActionAt(displayId, x, y, AccessibilityNodeInfo.ACTION_CLICK);
            }
            int ix = Math.round(x);
            int iy = Math.round(y);
            String cmd = "input -d " + displayId + " tap " + ix + " " + iy
                    + " && sleep " + String.format(java.util.Locale.US, "%.3f", gap / 1000.0)
                    + " && input -d " + displayId + " tap " + ix + " " + iy;
            try {
                String out = ShizukuBridge.execShell(this, cmd);
                return new JSONObject(out).optInt("exit", -1) == 0;
            } catch (Exception e) {
                return false;
            }
        }
        boolean ok1 = tap(x, y);
        if (!ok1) return false;
        try {
            Thread.sleep(gap);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return tap(x, y);
    }

    public int multiTap(float x, float y, int count, long intervalMs) {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return 0;
        int n = Math.max(1, Math.min(100, count > 0 ? count : 1));
        long gap = intervalMs < 0 ? 80L : Math.min(2000L, intervalMs);
        if (displayId > 0) {
            if (Build.VERSION.SDK_INT <= 33 && shouldBlockLegacyTouchForMainKeyboard(displayId)) {
                int done = 0;
                for (int i = 0; i < n; i++) {
                    if (!tryAccessibilityActionAt(displayId, x, y, AccessibilityNodeInfo.ACTION_CLICK)) break;
                    done++;
                    if (gap > 0 && i + 1 < n) {
                        try { Thread.sleep(gap); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                    }
                }
                return done;
            }
            int ix = Math.round(x);
            int iy = Math.round(y);
            String sleepPart = gap > 0
                    ? "; if [ $i -lt " + n + " ]; then sleep "
                            + String.format(java.util.Locale.US, "%.3f", gap / 1000.0) + "; fi"
                    : "";
            String cmd = "i=0; while [ $i -lt " + n + " ]; do input -d " + displayId + " tap " + ix + " " + iy
                    + " || exit 1; i=$((i+1))" + sleepPart + "; done";
            try {
                String out = ShizukuBridge.execShell(this, cmd);
                return new JSONObject(out).optInt("exit", -1) == 0 ? n : 0;
            } catch (Exception e) {
                return 0;
            }
        }
        int done = 0;
        for (int i = 0; i < n; i++) {
            if (!tap(x, y)) {
                break;
            }
            done++;
            if (gap > 0 && i + 1 < n) {
                try {
                    Thread.sleep(gap);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return done;
    }

    public int tapSequence(JSONArray steps) {
        int displayId = getTargetDisplayId();
        if (displayId < 0 || steps == null || steps.length() == 0) return 0;
        int len = Math.min(100, steps.length());
        final long defaultWaitMs = 150L;
        if (displayId > 0) {
            if (Build.VERSION.SDK_INT <= 33 && shouldBlockLegacyTouchForMainKeyboard(displayId)) {
                int done = 0;
                for (int i = 0; i < len; i++) {
                    JSONObject st = steps.optJSONObject(i);
                    if (st == null || !st.has("x") || !st.has("y")) continue;
                    if (!tryAccessibilityActionAt(displayId, (float) st.optDouble("x", 0), (float) st.optDouble("y", 0),
                            AccessibilityNodeInfo.ACTION_CLICK)) {
                        break;
                    }
                    done++;
                    long waitMs = st.optLong("wait_ms", defaultWaitMs);
                    if (waitMs > 0 && i + 1 < len) {
                        try { Thread.sleep(Math.min(10_000L, waitMs)); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                    }
                }
                return done;
            }
            StringBuilder cmd = new StringBuilder();
            int validSteps = 0;
            for (int i = 0; i < len; i++) {
                JSONObject st = steps.optJSONObject(i);
                if (st == null || !st.has("x") || !st.has("y")) continue;
                int ix = Math.round((float) st.optDouble("x", 0));
                int iy = Math.round((float) st.optDouble("y", 0));
                boolean hasExplicitWait = st.has("wait_ms") && !st.isNull("wait_ms");
                long waitMs = hasExplicitWait
                        ? Math.max(0L, Math.min(10_000L, st.optLong("wait_ms", defaultWaitMs)))
                        : defaultWaitMs;
                if (cmd.length() > 0) cmd.append(" && ");
                cmd.append("input -d ").append(displayId).append(" tap ").append(ix).append(" ").append(iy);
                if (waitMs > 0 && (i + 1 < len || hasExplicitWait)) {
                    cmd.append(" && sleep ").append(String.format(java.util.Locale.US, "%.3f", waitMs / 1000.0));
                }
                validSteps++;
            }
            if (validSteps == 0) return 0;
            try {
                String out = ShizukuBridge.execShell(this, cmd.toString());
                return new JSONObject(out).optInt("exit", -1) == 0 ? validSteps : 0;
            } catch (Exception e) {
                return 0;
            }
        }
        int done = 0;
        for (int i = 0; i < len; i++) {
            JSONObject st = steps.optJSONObject(i);
            if (st == null || !st.has("x") || !st.has("y")) continue;
            float x = (float) st.optDouble("x", 0);
            float y = (float) st.optDouble("y", 0);
            boolean hasExplicitWait = st.has("wait_ms") && !st.isNull("wait_ms");
            long waitMs = hasExplicitWait
                    ? Math.max(0L, Math.min(10_000L, st.optLong("wait_ms", defaultWaitMs)))
                    : defaultWaitMs;
            if (!tap(x, y)) break;
            done++;
            if (waitMs > 0 && (i + 1 < len || hasExplicitWait)) {
                try {
                    Thread.sleep(waitMs);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return done;
    }

    public boolean pinchZoom(float cx, float cy, float scale, float distancePx, long durationMs) {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return false;
        long dur = Math.max(150L, Math.min(2000L, durationMs > 0 ? durationMs : 350L));
        float dist = Math.max(80f, Math.min(800f, distancePx > 0 ? distancePx : 260f));
        float sc = scale > 0f ? scale : 1.5f;
        float startHalf;
        float endHalf;
        if (sc >= 1.0f) {
            startHalf = Math.max(40f, dist * 0.35f);
            endHalf = Math.min(600f, startHalf * Math.min(sc, 4.0f));
        } else {
            startHalf = Math.min(500f, Math.max(100f, dist));
            endHalf = Math.max(30f, startHalf * Math.max(sc, 0.2f));
        }
        if (displayId > 0) {
            return ShizukuBridge.sendPinchToDisplay(this, displayId, cx, cy, startHalf, endHalf, dur);
        }
        Path p1 = new Path();
        p1.moveTo(Math.max(1f, cx - startHalf), cy);
        p1.lineTo(Math.max(1f, cx - endHalf), cy);
        Path p2 = new Path();
        p2.moveTo(cx + startHalf, cy);
        p2.lineTo(cx + endHalf, cy);

        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p1, 0L, dur))
                .addStroke(new GestureDescription.StrokeDescription(p2, 0L, dur))
                .build();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        EdgeLightingOverlay.setTouchPassthrough(true);
        try {
            boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    ok.set(true);
                    latch.countDown();
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    ok.set(false);
                    latch.countDown();
                }
            }, null);
            if (!dispatched) return false;
            try {
                latch.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return ok.get();
        } finally {
            EdgeLightingOverlay.setTouchPassthrough(false);
        }
    }

    public boolean longPress(float x, float y, long durationMs) {
        long dur = Math.max(300L, Math.min(5000L, durationMs > 0 ? durationMs : 700L));
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return false;
        }
        if (displayId > 0) {
            recordVdInteraction(displayId);
            if (Build.VERSION.SDK_INT <= 33) {
                if (tryAccessibilityActionAt(displayId, x, y, AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                    return true;
                }
                if (shouldBlockLegacyTouchForMainKeyboard(displayId)) {
                    return false;
                }
            }
            int ix = Math.round(x);
            int iy = Math.round(y);
            String cmd = "input -d " + displayId + " swipe " + ix + " " + iy + " " + ix + " " + iy + " " + dur;
            try {
                String out = ShizukuBridge.execShell(this, cmd);
                return new JSONObject(out).optInt("exit", -1) == 0;
            } catch (Exception e) {
                return false;
            }
        }
        return swipe(x, y, x, y, dur);
    }

    public boolean swipe(float x1, float y1, float x2, float y2, long durationMs) {
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return false;
        }
        if (displayId > 0) {
            if (Build.VERSION.SDK_INT <= 33) {
                if (tryAccessibilityScrollForSwipe(displayId, x1, y1, x2, y2)) {
                    return true;
                }
                if (shouldBlockLegacyTouchForMainKeyboard(displayId)) {
                    return false;
                }
            }
            // Prefer direct InputManagerGlobal.injectInputEvent over Shizuku Binder (zero shell-process overhead,
            // avoids synchronous WAIT_FOR_FINISH backlog on WebView onDraw loops).
            if (ShizukuBridge.sendTouchToDisplay(this, displayId, x1, y1, x2, y2, durationMs)) {
                return true;
            }
            int ix1 = Math.round(x1);
            int iy1 = Math.round(y1);
            int ix2 = Math.round(x2);
            int iy2 = Math.round(y2);
            String cmd = (ix1 == ix2 && iy1 == iy2)
                    ? "input -d " + displayId + " tap " + ix1 + " " + iy1
                    : "input -d " + displayId + " swipe " + ix1 + " " + iy1 + " " + ix2 + " " + iy2 + " " + Math.max(10L, durationMs);
            try {
                String out = ShizukuBridge.execShell(this, cmd);
                return new JSONObject(out).optInt("exit", -1) == 0;
            } catch (Exception e) {
                return false;
            }
        }
        Path path = new Path();
        path.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) {
            path.lineTo(x2, y2);
        }
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0L, Math.max(10L, durationMs));
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();

        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        EdgeLightingOverlay.setTouchPassthrough(true);
        try {
            boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    ok.set(true);
                    latch.countDown();
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    ok.set(false);
                    latch.countDown();
                }
            }, null);
            if (!dispatched) return false;
            try {
                latch.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return ok.get();
        } finally {
            EdgeLightingOverlay.setTouchPassthrough(false);
        }
    }

    public static final class ClickMatchResult {
        public final boolean ok;
        public final int matchedCount;
        public final int matchIndex;
        public final boolean outOfRange;
        public final JSONArray candidates;

        ClickMatchResult(boolean ok, int matchedCount, int matchIndex, boolean outOfRange, JSONArray candidates) {
            this.ok = ok;
            this.matchedCount = matchedCount;
            this.matchIndex = matchIndex;
            this.outOfRange = outOfRange;
            this.candidates = candidates;
        }
    }

    public List<Rect> getVisiblePasswordBounds() {
        List<Rect> rects = new ArrayList<>();
        int displayId = getTargetDisplayId();
        if (displayId < 0) return rects;
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo root : roots) {
                collectPasswordBounds(root, rects);
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
        return rects;
    }

    private void collectPasswordBounds(AccessibilityNodeInfo node, List<Rect> out) {
        if (node == null) return;
        if (node.isPassword() && node.isVisibleToUser()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.width() > 0 && r.height() > 0) {
                out.add(r);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    collectPasswordBounds(child, out);
                } finally {
                    child.recycle();
                }
            }
        }
    }

    public boolean isPasswordTarget(int nodeId, String resourceId) {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return false;
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            if (nodeId > 0) {
                NodeRef ref = nodeRefs.get(nodeId);
                if (ref != null) {
                    for (AccessibilityNodeInfo root : roots) {
                        AccessibilityNodeInfo n = findNodeByRef(root, ref);
                        if (n != null) {
                            try {
                                if (n.isPassword()) return true;
                            } finally {
                                n.recycle();
                            }
                        }
                    }
                }
            }
            if (resourceId != null && !resourceId.isEmpty()) {
                for (AccessibilityNodeInfo root : roots) {
                    AccessibilityNodeInfo n = findMatchingNode(root, null, null, resourceId);
                    if (n != null) {
                        try {
                            if (n.isPassword()) return true;
                        } finally {
                            n.recycle();
                        }
                    }
                }
            }
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (focused != null) {
                    try {
                        if (focused.isPassword()) return true;
                    } finally {
                        focused.recycle();
                    }
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    private static boolean isInsideWebView(AccessibilityNodeInfo node) {
        if (node == null) return false;
        CharSequence cls = node.getClassName();
        if (cls != null && cls.toString().contains("WebView")) {
            return true;
        }
        AccessibilityNodeInfo cur = node.getParent();
        for (int depth = 0; depth < 24 && cur != null; depth++) {
            try {
                CharSequence pCls = cur.getClassName();
                if (pCls != null && pCls.toString().contains("WebView")) {
                    return true;
                }
                AccessibilityNodeInfo next = cur.getParent();
                cur.recycle();
                cur = next;
            } catch (Throwable ignored) {
                try { cur.recycle(); } catch (Throwable ignored2) {}
                return false;
            }
        }
        if (cur != null) {
            try { cur.recycle(); } catch (Throwable ignored) {}
        }
        return false;
    }

    private boolean performSmartNodeClick(AccessibilityNodeInfo target, Rect fallbackBounds, boolean fallbackTap) {
        if (target == null) return false;
        int displayId = getTargetDisplayId();
        if (displayId > 0) {
            recordVdInteraction(displayId);
        }
        Rect r = fallbackBounds;
        if (r == null || r.width() <= 0 || r.height() <= 0) {
            r = new Rect();
            target.getBoundsInScreen(r);
        }
        // On Virtual Display, Chromium WebView's ACTION_CLICK often returns true while only shifting focus
        // without granting sticky UserActivation (blocking window.open / custom schemes / SPA touchend).
        // Prefer direct coordinate touch injection on VD WebView nodes when bounds are valid.
        if (displayId > 0 && fallbackTap && r.width() > 0 && r.height() > 0 && isInsideWebView(target)) {
            if (tap(r.centerX(), r.centerY())) {
                return true;
            }
        }
        AccessibilityNodeInfo clickable = findClickableAncestor(target);
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true;
        }
        if (fallbackTap && r.width() > 0 && r.height() > 0) {
            return tap(r.centerX(), r.centerY());
        }
        return false;
    }

    public ClickMatchResult clickNodeWithIndex(String text, String desc, String resourceId, boolean fallbackTap, int matchIndex) {
        markUiMutated();
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return new ClickMatchResult(false, 0, matchIndex, false, null);
        }
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        List<AccessibilityNodeInfo> matches = new ArrayList<>();
        try {
            for (AccessibilityNodeInfo root : roots) {
                collectMatchingNodes(root, text, desc, resourceId, matches);
            }
            int count = matches.size();
            if (count == 0) {
                return new ClickMatchResult(false, 0, matchIndex, false, null);
            }
            if (matchIndex < 0 || matchIndex >= count) {
                JSONArray cands = new JSONArray();
                int limit = Math.min(count, 10);
                for (int i = 0; i < limit; i++) {
                    AccessibilityNodeInfo n = matches.get(i);
                    Rect r = new Rect();
                    n.getBoundsInScreen(r);
                    try {
                        JSONObject o = new JSONObject();
                        o.put("match_index", i);
                        o.put("text", n.getText() != null ? n.getText().toString() : "");
                        o.put("desc", n.getContentDescription() != null ? n.getContentDescription().toString() : "");
                        o.put("cx", r.centerX());
                        o.put("cy", r.centerY());
                        cands.put(o);
                    } catch (Exception ignored) {
                    }
                }
                return new ClickMatchResult(false, count, matchIndex, true, cands);
            }
            AccessibilityNodeInfo target = matches.get(matchIndex);
            boolean clicked = performSmartNodeClick(target, null, fallbackTap);
            return new ClickMatchResult(clicked, count, matchIndex, false, null);
        } finally {
            for (AccessibilityNodeInfo m : matches) {
                m.recycle();
            }
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    private static boolean matchesTextLoose(String haystack, String needle) {
        if (needle == null || needle.isEmpty()) return true;
        if (haystack == null || haystack.isEmpty()) return false;
        if (haystack.contains(needle)) return true;
        String hLow = haystack.toLowerCase(java.util.Locale.ROOT);
        String nLow = needle.toLowerCase(java.util.Locale.ROOT);
        if (hLow.contains(nLow)) return true;
        String hCompact = hLow.replaceAll("\\s+", "");
        String nCompact = nLow.replaceAll("\\s+", "");
        return !nCompact.isEmpty() && hCompact.contains(nCompact);
    }

    private void collectMatchingNodes(AccessibilityNodeInfo node, String text, String desc, String resourceId, List<AccessibilityNodeInfo> out) {
        if (node == null) return;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.width() > 0 && r.height() > 0 && node.isVisibleToUser()) {
            String nText = node.getText() != null ? node.getText().toString() : "";
            String nDesc = node.getContentDescription() != null ? node.getContentDescription().toString() : "";
            String nId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
            boolean ok = true;
            if (text != null && !text.isEmpty()) ok &= matchesTextLoose(nText, text);
            if (desc != null && !desc.isEmpty()) ok &= matchesTextLoose(nDesc, desc);
            if (resourceId != null && !resourceId.isEmpty()) ok &= nId.endsWith(resourceId) || nId.equals(resourceId);
            if (ok && ((text != null && !text.isEmpty()) || (desc != null && !desc.isEmpty()) || (resourceId != null && !resourceId.isEmpty()))) {
                out.add(AccessibilityNodeInfo.obtain(node));
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    collectMatchingNodes(child, text, desc, resourceId, out);
                } finally {
                    child.recycle();
                }
            }
        }
    }

    public boolean clickNode(String text, String desc, String resourceId) {
        return clickNode(text, desc, resourceId, true);
    }

    public boolean clickNode(String text, String desc, String resourceId, boolean fallbackTap) {
        markUiMutated();
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return false;
        }
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo target = findMatchingNode(root, text, desc, resourceId);
                if (target != null) {
                    try {
                        if (performSmartNodeClick(target, null, fallbackTap)) {
                            return true;
                        }
                    } finally {
                        target.recycle();
                    }
                }
            }
            return false;
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    public JSONObject setTextWithFallback(String text, String resourceId, boolean submit,
                                            boolean imeFallback, boolean append) {
        JSONObject out = new JSONObject();
        try {
            if (!append && setText(text, resourceId, submit)) {
                out.put("ok", true);
                out.put("method", "accessibility_action");
                return out;
            }
            if (!imeFallback) {
                out.put("ok", false);
                out.put("error", "No editable node found or ACTION_SET_TEXT failed.");
                return out;
            }
            int targetDid = getTargetDisplayId();
            if (targetDid > 0) {
                // Accessibility InputMethod (imeEditor) is bound to the active editor on Display 0
                // (often A11yMCP's own EditText). Never hijack Display 0 when targeting a Virtual Display.
                out.put("ok", false);
                out.put("error_code", "vd_no_editable_node");
                out.put("display_id", targetDid);
                out.put("error", "No editable node found on virtual display #" + targetDid
                        + ". Click/focus the input box on the virtual display first.");
                return out;
            }
            if (Build.VERSION.SDK_INT < 33) {
                out.put("ok", false);
                out.put("error_code", "unsupported_android_version");
                out.put("error", "ime_fallback requires Android 13+ (API 33).");
                return out;
            }
            if (imeEditor == null) {
                out.put("ok", false);
                out.put("error_code", "ime_editor_not_ready");
                out.put("error", "Accessibility InputMethod session not initialized; re-enable Accessibility Service.");
                return out;
            }
            markUiMutated();
            return imeEditor.setText(text, append, submit);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("error", e.getMessage());
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    public JSONObject readList(JSONObject args) throws Exception {
        JSONObject out = new JSONObject();
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            out.put("ok", false);
            out.put("error", "Target display unavailable");
            return out;
        }
        String direction = args.optString("direction", "down").trim().toLowerCase(java.util.Locale.US);
        boolean scrollUp = "up".equals(direction);
        int maxScrolls = Math.max(0, Math.min(30, args.optInt("max_scrolls", 10)));
        int maxItems = Math.max(1, Math.min(500, args.optInt("max_items", 100)));
        String itemResId = args.optString("item_res_id", "").trim();
        String stopOnText = args.optString("stop_on_text", "");
        String stopRegexStr = args.optString("stop_regex", "");
        java.util.regex.Pattern stopRegex = stopRegexStr.isEmpty() ? null : java.util.regex.Pattern.compile(stopRegexStr);
        String groupSelector = args.optString("group_selector", "").trim();

        String initialPkg = getForegroundPackage();
        if (initialPkg == null) initialPkg = "";
        long deadlineMs = System.currentTimeMillis() + 45_000L;

        java.util.List<String> prevKeys = new java.util.ArrayList<>();
        java.util.List<JSONObject> collected = new java.util.ArrayList<>();
        String currentGroup = "";
        String stoppedBy = "end";
        boolean reachedEnd = false;
        boolean truncated = false;
        int scrollsDone = 0;

        for (int step = 0; step <= maxScrolls; step++) {
            if (McpHttpServer.isPaused()) {
                stoppedBy = "paused";
                break;
            }
            if (System.currentTimeMillis() > deadlineMs) {
                stoppedBy = "budget";
                truncated = true;
                break;
            }
            String curPkg = getForegroundPackage();
            if (curPkg == null) curPkg = "";
            if (!initialPkg.isEmpty() && !curPkg.isEmpty() && !initialPkg.equals(curPkg)) {
                stoppedBy = "app_changed";
                break;
            }
            if (!curPkg.isEmpty() && !AppAccessConfig.isAppAllowed(this, curPkg)) {
                stoppedBy = "blocked_app";
                break;
            }

            java.util.List<JSONObject> pageItems = new java.util.ArrayList<>();
            java.util.List<String> pageKeys = new java.util.ArrayList<>();
            collectListRows(displayId, itemResId, pageItems, pageKeys);

            if (scrollUp) {
                java.util.Collections.reverse(pageItems);
                java.util.Collections.reverse(pageKeys);
            }

            int startIdx = prevKeys.isEmpty() ? 0 : ListMerge.mergeOffset(prevKeys, pageKeys);
            boolean hitStop = false;
            for (int i = startIdx; i < pageItems.size(); i++) {
                JSONObject item = pageItems.get(i);
                String t = item.optString("text", "");
                String d = item.optString("desc", "");
                String rid = item.optString("res_id", "");
                if (!groupSelector.isEmpty() && (rid.endsWith(groupSelector) || t.equals(groupSelector))) {
                    currentGroup = !t.isEmpty() ? t : d;
                    continue;
                }
                if (!currentGroup.isEmpty()) {
                    item.put("group", currentGroup);
                }
                collected.add(item);
                if ((!stopOnText.isEmpty() && (stopOnText.equals(t) || stopOnText.equals(d)))
                        || (stopRegex != null && (stopRegex.matcher(t).find() || stopRegex.matcher(d).find()))) {
                    stoppedBy = "stop_match";
                    hitStop = true;
                    break;
                }
                if (collected.size() >= maxItems) {
                    stoppedBy = "max_items";
                    truncated = true;
                    hitStop = true;
                    break;
                }
            }
            if (hitStop) break;
            prevKeys = pageKeys;

            if (step == maxScrolls) {
                stoppedBy = "max_scrolls";
                truncated = true;
                break;
            }

            long beforeScrollSeq = getUiEventSeq();
            boolean scrolled = scrollLargestContainer(displayId, scrollUp);
            if (!scrolled) {
                reachedEnd = true;
                stoppedBy = "end";
                break;
            }
            scrollsDone++;
            waitForUiSettle(beforeScrollSeq, 180L, 110L, 450L);
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
        }

        if (scrollUp) {
            java.util.Collections.reverse(collected);
        }
        JSONArray itemsArr = new JSONArray();
        for (JSONObject it : collected) {
            itemsArr.put(it);
        }
        out.put("ok", true);
        out.put("items", itemsArr);
        out.put("count", itemsArr.length());
        out.put("scrolls", scrollsDone);
        out.put("reached_end", reachedEnd);
        out.put("stopped_by", stoppedBy);
        out.put("truncated", truncated);
        out.put("package", initialPkg);
        return out;
    }

    private void collectListRows(int displayId, String itemResId,
                                 java.util.List<JSONObject> outItems,
                                 java.util.List<String> outKeys) throws Exception {
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            AccessibilityNodeInfo container = null;
            long bestArea = -1L;
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo cand = findLargestScrollable(root);
                if (cand != null) {
                    Rect r = new Rect();
                    cand.getBoundsInScreen(r);
                    long area = (long) r.width() * r.height();
                    if (area > bestArea) {
                        if (container != null) container.recycle();
                        container = cand;
                        bestArea = area;
                    } else {
                        cand.recycle();
                    }
                }
            }
            if (container != null) {
                try {
                    int count = container.getChildCount();
                    for (int i = 0; i < count; i++) {
                        AccessibilityNodeInfo row = container.getChild(i);
                        if (row == null) continue;
                        try {
                            Rect r = new Rect();
                            row.getBoundsInScreen(r);
                            if (r.width() <= 0 || r.height() <= 0) continue;
                            String rid = row.getViewIdResourceName() != null ? row.getViewIdResourceName() : "";
                            if (!itemResId.isEmpty() && !rid.endsWith(itemResId)) continue;
                            StringBuilder labelSb = new StringBuilder();
                            collectRowText(row, labelSb);
                            String combined = RiskGuard.stripInvisible(labelSb.toString().trim());
                            if (combined.isEmpty()) continue;
                            JSONObject obj = new JSONObject();
                            obj.put("text", combined);
                            obj.put("desc", RiskGuard.stripInvisible(
                                    row.getContentDescription() != null ? row.getContentDescription().toString() : ""));
                            obj.put("res_id", rid);
                            obj.put("class", row.getClassName() != null ? row.getClassName().toString() : "");
                            obj.put("bounds", "[" + r.left + "," + r.top + "][" + r.right + "," + r.bottom + "]");
                            outItems.add(obj);
                            outKeys.add(combined + "|" + rid);
                        } finally {
                            row.recycle();
                        }
                    }
                } finally {
                    container.recycle();
                }
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) r.recycle();
        }
    }

    private AccessibilityNodeInfo findLargestScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        AccessibilityNodeInfo best = null;
        long bestArea = -1L;
        if (node.isScrollable() && node.isVisibleToUser()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            best = AccessibilityNodeInfo.obtain(node);
            bestArea = (long) r.width() * r.height();
        }
        int cCount = node.getChildCount();
        for (int i = 0; i < cCount; i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) {
                try {
                    AccessibilityNodeInfo sub = findLargestScrollable(c);
                    if (sub != null) {
                        Rect r = new Rect();
                        sub.getBoundsInScreen(r);
                        long area = (long) r.width() * r.height();
                        if (area > bestArea) {
                            if (best != null) best.recycle();
                            best = sub;
                            bestArea = area;
                        } else {
                            sub.recycle();
                        }
                    }
                } finally {
                    c.recycle();
                }
            }
        }
        return best;
    }

    private void collectRowText(AccessibilityNodeInfo node, StringBuilder sb) {
        if (node == null) return;
        if (node.isVisibleToUser()) {
            CharSequence t = node.getText();
            if (t != null && t.length() > 0) {
                if (sb.length() > 0) sb.append(" | ");
                sb.append(t);
            } else {
                CharSequence d = node.getContentDescription();
                if (d != null && d.length() > 0) {
                    if (sb.length() > 0) sb.append(" | ");
                    sb.append(d);
                }
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) {
                try {
                    collectRowText(c, sb);
                } finally {
                    c.recycle();
                }
            }
        }
    }

    private boolean scrollLargestContainer(int displayId, boolean scrollUp) {
        markUiMutated();
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            AccessibilityNodeInfo container = null;
            long bestArea = -1L;
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo cand = findLargestScrollable(root);
                if (cand != null) {
                    Rect r = new Rect();
                    cand.getBoundsInScreen(r);
                    long area = (long) r.width() * r.height();
                    if (area > bestArea) {
                        if (container != null) container.recycle();
                        container = cand;
                        bestArea = area;
                    } else {
                        cand.recycle();
                    }
                }
            }
            if (container == null) return false;
            try {
                int action = scrollUp
                        ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                return container.performAction(action);
            } finally {
                container.recycle();
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) r.recycle();
        }
    }

    public boolean setText(String text, String resourceId) {
        return setText(text, resourceId, false);
    }

    public JSONObject describeNodeRef(int nodeId) {
        NodeRef ref = nodeRefs.get(nodeId);
        if (ref == null) return null;
        JSONObject o = new JSONObject();
        try {
            o.put("resource_id", ref.resId != null ? ref.resId : "");
            o.put("text", ref.text != null ? ref.text : "");
            o.put("desc", ref.desc != null ? ref.desc : "");
            if (ref.bounds != null && ref.bounds.width() > 0 && ref.bounds.height() > 0) {
                o.put("cx", ref.bounds.centerX());
                o.put("cy", ref.bounds.centerY());
            }
        } catch (Exception ignored) {
        }
        return o;
    }

    public boolean hasNodeWithStableKey(String stableKey) {
        AccessibilityNodeInfo found = findLiveNodeByStableKey(stableKey);
        if (found != null) {
            found.recycle();
            return true;
        }
        return false;
    }

    public String checkRiskForStableKey(String stableKey) {
        if (!RiskGuard.isEnabled(this)) return null;
        AccessibilityNodeInfo found = findLiveNodeByStableKey(stableKey);
        if (found == null) return null;
        try {
            CharSequence t = found.getText();
            CharSequence d = found.getContentDescription();
            String combined = (t != null ? t.toString() : "") + " " + (d != null ? d.toString() : "");
            return RiskGuard.classifyText(combined);
        } finally {
            found.recycle();
        }
    }

    private AccessibilityNodeInfo findLiveNodeByStableKey(String rawKey) {
        if (rawKey == null) return null;
        String key = rawKey.trim();
        if (key.startsWith("@")) key = key.substring(1);
        if (key.isEmpty()) return null;
        int displayId = getTargetDisplayId();
        if (displayId < 0) return null;
        Rect screenRect = getTargetScreenRect(displayId);
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        java.util.HashMap<String, Integer> sigCounts = new java.util.HashMap<>();
        try {
            for (int pass = 0; pass < 2; pass++) {
                sigCounts.clear();
                boolean interactiveOnly = (pass == 0);
                for (AccessibilityNodeInfo root : roots) {
                    AccessibilityNodeInfo hit = searchStableKeyRecursive(root, key, screenRect, interactiveOnly, sigCounts);
                    if (hit != null) {
                        return hit;
                    }
                }
            }
            return null;
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                try { r.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    private AccessibilityNodeInfo searchStableKeyRecursive(
            AccessibilityNodeInfo node, String targetKey, Rect screenRect,
            boolean interactiveOnly, java.util.Map<String, Integer> sigCounts) {
        if (node == null) return null;
        Rect rect = new Rect();
        node.getBoundsInScreen(rect);
        if (rect.width() > 0 && rect.height() > 0 && screenRect != null && !Rect.intersects(rect, screenRect)) {
            return null;
        }
        boolean visible = rect.width() > 0 && rect.height() > 0 && node.isVisibleToUser();
        CharSequence textCs = node.getText();
        CharSequence descCs = node.getContentDescription();
        String text = RiskGuard.stripInvisible(textCs != null ? textCs.toString() : "");
        if (node.isPassword() && !text.isEmpty()) {
            text = "••••";
        }
        String desc = RiskGuard.stripInvisible(descCs != null ? descCs.toString() : "");
        String resId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
        String cls = node.getClassName() != null ? node.getClassName().toString() : "";
        String pkg = node.getPackageName() != null ? node.getPackageName().toString() : "";
        boolean isInteractive = node.isClickable() || node.isEditable() || node.isScrollable() || node.isCheckable();
        boolean hasLabel = !text.isEmpty() || !desc.isEmpty();
        boolean include = interactiveOnly ? (visible && isInteractive) : (visible && (hasLabel || !resId.isEmpty() || isInteractive));
        if (include) {
            String baseSig = computeBaseSig(pkg, cls, resId, text, desc);
            int occ = sigCounts.getOrDefault(baseSig, 0);
            sigCounts.put(baseSig, occ + 1);
            String sk = computeStableKey(pkg, cls, resId, text, desc, occ);
            if (targetKey.equalsIgnoreCase(sk)) {
                return AccessibilityNodeInfo.obtain(node);
            }
        }
        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    AccessibilityNodeInfo hit = searchStableKeyRecursive(child, targetKey, screenRect, interactiveOnly, sigCounts);
                    if (hit != null) return hit;
                } finally {
                    child.recycle();
                }
            }
        }
        return null;
    }

    public NodeActionResult clickNodeByStableKey(String stableKey, boolean fallbackTap) {
        AccessibilityNodeInfo target = findLiveNodeByStableKey(stableKey);
        if (target == null) {
            return NodeActionResult.fail("node_not_found", "No visible node matched stable_key=" + stableKey);
        }
        markUiMutated();
        try {
            Rect rect = new Rect();
            target.getBoundsInScreen(rect);
            if (performSmartNodeClick(target, rect, fallbackTap)) {
                return NodeActionResult.ok();
            }
            return NodeActionResult.fail("click_failed", "Click failed for stable_key=" + stableKey);
        } finally {
            target.recycle();
        }
    }

    public NodeActionResult setTextByStableKey(String stableKey, String text, boolean submit) {
        AccessibilityNodeInfo target = findLiveNodeByStableKey(stableKey);
        if (target == null) {
            return NodeActionResult.fail("node_not_found", "No visible node matched stable_key=" + stableKey);
        }
        markUiMutated();
        try {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    text != null ? text : "");
            boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            if (!ok) {
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            }
            if (ok && submit) {
                boolean submitted = false;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    submitted = target.performAction(
                            AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                }
                if (!submitted) {
                    ShizukuBridge.sendKeyToDisplay(this, getTargetDisplayId(), KeyEvent.KEYCODE_ENTER);
                }
            }
            return ok ? NodeActionResult.ok()
                    : NodeActionResult.fail("set_text_failed", "ACTION_SET_TEXT failed for stable_key=" + stableKey);
        } finally {
            target.recycle();
        }
    }

    public JSONObject scrollOnce(String direction, String resId, int nodeId, String stableKey) {
        JSONObject out = new JSONObject();
        try {
            int displayId = getTargetDisplayId();
            if (displayId < 0) {
                out.put("ok", false);
                out.put("error", "Target display unavailable");
                return out;
            }
            String dir = direction != null ? direction.trim().toLowerCase(java.util.Locale.US) : "down";
            boolean backward = "up".equals(dir) || "left".equals(dir) || "backward".equals(dir);
            int action = backward
                    ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;

            AccessibilityNodeInfo target = null;
            if (stableKey != null && !stableKey.trim().isEmpty()) {
                target = findLiveNodeByStableKey(stableKey);
            }
            List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
            try {
                if (target == null && nodeId > 0) {
                    NodeRef ref = nodeRefs.get(nodeId);
                    if (ref != null) {
                        for (AccessibilityNodeInfo r : roots) {
                            target = findNodeByRef(r, ref);
                            if (target != null) break;
                        }
                    }
                }
                if (target == null && resId != null && !resId.trim().isEmpty()) {
                    for (AccessibilityNodeInfo r : roots) {
                        target = findScrollableByResId(r, resId.trim());
                        if (target != null) break;
                    }
                }
                if (target != null && !target.isScrollable()) {
                    AccessibilityNodeInfo anc = findScrollableAncestorOrChild(target);
                    if (anc != null) {
                        target.recycle();
                        target = anc;
                    }
                }
                if (target == null) {
                    long bestArea = -1L;
                    for (AccessibilityNodeInfo r : roots) {
                        AccessibilityNodeInfo cand = findLargestScrollable(r);
                        if (cand != null) {
                            Rect br = new Rect();
                            cand.getBoundsInScreen(br);
                            long area = (long) Math.max(0, br.width()) * Math.max(0, br.height());
                            if (area > bestArea) {
                                if (target != null) target.recycle();
                                target = cand;
                                bestArea = area;
                            } else {
                                cand.recycle();
                            }
                        }
                    }
                }
                if (target == null) {
                    out.put("ok", false);
                    out.put("error", "No scrollable container found on screen");
                    return out;
                }
                markUiMutated();
                boolean ok = target.performAction(action);
                out.put("ok", ok);
                out.put("direction", backward ? "up" : "down");
                out.put("action", backward ? "ACTION_SCROLL_BACKWARD" : "ACTION_SCROLL_FORWARD");
                String tRes = target.getViewIdResourceName() != null ? target.getViewIdResourceName() : "";
                if (!tRes.isEmpty()) out.put("container_resource_id", tRes);
                if (!ok) {
                    out.put("error", "Scroll action returned false (may be at end of scroll range)");
                }
                target.recycle();
                return out;
            } finally {
                for (AccessibilityNodeInfo r : roots) {
                    try { r.recycle(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Exception ignored) {}
            return out;
        }
    }

    private static AccessibilityNodeInfo findScrollableByResId(AccessibilityNodeInfo node, String resId) {
        if (node == null) return null;
        String rid = node.getViewIdResourceName();
        if (rid != null && (rid.equals(resId) || rid.endsWith("/" + resId))) {
            return AccessibilityNodeInfo.obtain(node);
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) {
                try {
                    AccessibilityNodeInfo hit = findScrollableByResId(c, resId);
                    if (hit != null) return hit;
                } finally {
                    c.recycle();
                }
            }
        }
        return null;
    }

    private AccessibilityNodeInfo findScrollableAncestorOrChild(AccessibilityNodeInfo node) {
        if (node == null) return null;
        AccessibilityNodeInfo childHit = findLargestScrollable(node);
        if (childHit != null) return childHit;
        AccessibilityNodeInfo cur = node.getParent();
        int depth = 0;
        while (cur != null && depth < 12) {
            if (cur.isScrollable()) return cur;
            AccessibilityNodeInfo next = cur.getParent();
            cur.recycle();
            cur = next;
            depth++;
        }
        if (cur != null) cur.recycle();
        return null;
    }

    public NodeActionResult clickNodeById(int nodeId) {
        return clickNodeById(nodeId, true);
    }

    public NodeActionResult clickNodeById(int nodeId, boolean fallbackTap) {
        int curGen = treeGeneration.get();
        int effId = nodeId;
        NodeRef ref = nodeRefs.get(effId);
        if (ref == null && nodeId > 0 && nodeId < 1000) {
            effId = curGen * 1000 + nodeId;
            ref = nodeRefs.get(effId);
        }
        if (ref == null || (effId / 1000) != curGen) {
            return NodeActionResult.stale("node_id " + nodeId + " is stale (current generation=" + curGen + ")");
        }
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return NodeActionResult.fail("no_display", "Target display unavailable");
        }
        markUiMutated();
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo target = findNodeByRef(root, ref);
                if (target != null) {
                    try {
                        if (performSmartNodeClick(target, ref.bounds, fallbackTap)) {
                            return NodeActionResult.ok();
                        }
                        return NodeActionResult.fail("click_failed", "Click failed for node_id=" + nodeId);
                    } finally {
                        target.recycle();
                    }
                }
            }
            if (fallbackTap && ref.bounds != null && ref.bounds.width() > 0 && ref.bounds.height() > 0) {
                boolean tapped = tap(ref.bounds.centerX(), ref.bounds.centerY());
                if (tapped) {
                    return NodeActionResult.ok();
                }
            }
            return NodeActionResult.stale("node_id " + nodeId + " is no longer present on screen");
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    public NodeActionResult setTextById(int nodeId, String text, boolean submit) {
        int curGen = treeGeneration.get();
        int effId = nodeId;
        NodeRef ref = nodeRefs.get(effId);
        if (ref == null && nodeId > 0 && nodeId < 1000) {
            effId = curGen * 1000 + nodeId;
            ref = nodeRefs.get(effId);
        }
        if (ref == null || (effId / 1000) != curGen) {
            return NodeActionResult.stale("node_id " + nodeId + " is stale (current generation=" + curGen + ")");
        }
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return NodeActionResult.fail("no_display", "Target display unavailable");
        }
        markUiMutated();
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo target = findNodeByRef(root, ref);
                if (target != null) {
                    try {
                        Bundle args = new Bundle();
                        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                text != null ? text : "");
                        boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                        if (!ok) {
                            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                            ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                        }
                        if (!ok) {
                            long seqBeforeClick = getUiEventSeq();
                            boolean clicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            if (!clicked && !ref.bounds.isEmpty()) {
                                tap(ref.bounds.centerX(), ref.bounds.centerY());
                            }
                            awaitUiEvent(seqBeforeClick, 180L);
                            target.refresh();
                            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                            ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                            if (!ok) {
                                // Node may have shifted/re-inflated after focus/IME; retry via resource_id or input focus
                                List<AccessibilityNodeInfo> freshRoots = getRootsForDisplay(displayId);
                                try {
                                    AccessibilityNodeInfo freshTarget = null;
                                    if (ref.resId != null && !ref.resId.isEmpty()) {
                                        for (AccessibilityNodeInfo fr : freshRoots) {
                                            List<AccessibilityNodeInfo> matches = fr.findAccessibilityNodeInfosByViewId(ref.resId);
                                            if (matches != null) {
                                                for (AccessibilityNodeInfo m : matches) {
                                                    if (freshTarget == null && m.isEditable()) {
                                                        freshTarget = m;
                                                    } else {
                                                        m.recycle();
                                                    }
                                                }
                                            }
                                            if (freshTarget != null) break;
                                        }
                                    }
                                    if (freshTarget == null) {
                                        for (AccessibilityNodeInfo fr : freshRoots) {
                                            AccessibilityNodeInfo focused = fr.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                                            if (focused != null) {
                                                freshTarget = focused;
                                                break;
                                            }
                                        }
                                    }
                                    if (freshTarget != null) {
                                        try {
                                            freshTarget.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                                            ok = freshTarget.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                                        } finally {
                                            freshTarget.recycle();
                                        }
                                    }
                                } finally {
                                    for (AccessibilityNodeInfo fr : freshRoots) {
                                        fr.recycle();
                                    }
                                }
                            }
                        }
                        if (ok && submit) {
                            try {
                                Thread.sleep(120L);
                            } catch (InterruptedException ignored) {
                                Thread.currentThread().interrupt();
                            }
                            boolean submitted = false;
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                submitted = target.performAction(
                                        AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                            }
                            if (!submitted) {
                                ShizukuBridge.sendKeyToDisplay(this, displayId, KeyEvent.KEYCODE_ENTER);
                            }
                        }
                        return ok ? NodeActionResult.ok()
                                : NodeActionResult.fail("set_text_failed", "ACTION_SET_TEXT returned false");
                    } finally {
                        target.recycle();
                    }
                }
            }
            return NodeActionResult.stale("node_id " + nodeId + " is no longer present on screen");
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    private AccessibilityNodeInfo findNodeByRef(AccessibilityNodeInfo node, NodeRef ref) {
        if (node == null) return null;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.equals(ref.bounds) && node.isVisibleToUser()) {
            String cls = node.getClassName() != null ? node.getClassName().toString() : "";
            String resId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
            if (cls.equals(ref.cls) && resId.equals(ref.resId)) {
                return AccessibilityNodeInfo.obtain(node);
            }
        }
        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) {
                try {
                    AccessibilityNodeInfo found = findNodeByRef(c, ref);
                    if (found != null) return found;
                } finally {
                    c.recycle();
                }
            }
        }
        return null;
    }

    public boolean setText(String text, String resourceId, boolean submit) {
        markUiMutated();
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return false;
        }
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            AccessibilityNodeInfo target = null;
            for (AccessibilityNodeInfo root : roots) {
                if (resourceId != null && !resourceId.isEmpty()) {
                    target = findMatchingNode(root, null, null, resourceId);
                } else {
                    target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    if (target == null) {
                        target = findFirstEditable(root);
                    }
                }
                if (target != null) {
                    break;
                }
            }
            if (target == null) return false;
            try {
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text != null ? text : "");
                boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                if (!ok && displayId == Display.DEFAULT_DISPLAY) {
                    target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                }
                if (ok && submit) {
                    try {
                        Thread.sleep(120L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    boolean submitted = false;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        submitted = target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                    }
                    if (!submitted) {
                        ShizukuBridge.sendKeyToDisplay(this, displayId, KeyEvent.KEYCODE_ENTER);
                    }
                }
                return ok;
            } finally {
                target.recycle();
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    public static final class VaultTargetInfo {
        public final boolean ok;
        public final String errorCode;
        public final String errorMessage;
        public final String targetPackage;
        public final String targetAppName;
        public final boolean isPassword;
        public final boolean isEditable;
        public final int displayId;

        VaultTargetInfo(boolean ok, String errorCode, String errorMessage,
                        String targetPackage, String targetAppName,
                        boolean isPassword, boolean isEditable, int displayId) {
            this.ok = ok;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.targetAppName = targetAppName != null ? targetAppName : "";
            this.isPassword = isPassword;
            this.isEditable = isEditable;
            this.displayId = displayId;
        }

        static VaultTargetInfo fail(String code, String msg, int displayId) {
            return new VaultTargetInfo(false, code, msg, "", "", false, false, displayId);
        }
    }

    private AccessibilityNodeInfo resolveVaultTargetNode(
            int displayId,
            Integer nodeId,
            String stableKey,
            String resourceId,
            List<AccessibilityNodeInfo> roots,
            String[] outFailCode,
            String[] outFailMsg) {
        if (nodeId != null) {
            int curGen = treeGeneration.get();
            int effId = nodeId.intValue();
            NodeRef ref = nodeRefs.get(effId);
            if (ref == null && effId > 0 && effId < 1000) {
                effId = curGen * 1000 + effId;
                ref = nodeRefs.get(effId);
            }
            if (ref == null || (effId / 1000) != curGen) {
                outFailCode[0] = "stale_node";
                outFailMsg[0] = "node_id " + nodeId + " is stale (current generation=" + curGen + ")";
                return null;
            }
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo hit = findNodeByRef(root, ref);
                if (hit != null) {
                    return hit;
                }
            }
            outFailCode[0] = "node_not_found";
            outFailMsg[0] = "Target node_id is no longer visible.";
            return null;
        }
        if (stableKey != null && !stableKey.isEmpty()) {
            AccessibilityNodeInfo hit = findLiveNodeByStableKey(stableKey);
            if (hit == null) {
                outFailCode[0] = "node_not_found";
                outFailMsg[0] = "No visible node matched stable_key.";
            }
            return hit;
        }
        for (AccessibilityNodeInfo root : roots) {
            AccessibilityNodeInfo target = null;
            if (resourceId != null && !resourceId.isEmpty()) {
                target = findMatchingNode(root, null, null, resourceId);
            } else {
                target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (target == null) {
                    target = findFirstEditable(root);
                }
            }
            if (target != null) {
                return target;
            }
        }
        outFailCode[0] = "node_not_found";
        outFailMsg[0] = "No matching editable node found on the active display.";
        return null;
    }

    private String resolveAppLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence lbl = pm.getApplicationLabel(ai);
            return (lbl != null && lbl.length() > 0) ? lbl.toString() : pkg;
        } catch (Throwable ignored) {
            return pkg;
        }
    }

    public VaultTargetInfo inspectVaultTarget(Integer nodeId, String stableKey, String resourceId) {
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return VaultTargetInfo.fail("virtual_display_inactive", "Target display is inactive.", displayId);
        }
        String blocked = AppAccessConfig.findBlockedPackage(this, getActivePackagesOnTargetDisplay());
        if (blocked != null) {
            return VaultTargetInfo.fail("app_blocked",
                    AppAccessConfig.buildBlockedMessage(this, blocked, true), displayId);
        }
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        AccessibilityNodeInfo target = null;
        try {
            String[] failCode = new String[]{"node_not_found"};
            String[] failMsg = new String[]{"No matching editable node found."};
            target = resolveVaultTargetNode(displayId, nodeId, stableKey, resourceId, roots, failCode, failMsg);
            if (target == null) {
                return VaultTargetInfo.fail(failCode[0], failMsg[0], displayId);
            }
            String targetPkg = target.getPackageName() != null
                    ? target.getPackageName().toString().trim() : "";
            if (targetPkg.isEmpty()) {
                return VaultTargetInfo.fail("unknown_target_package",
                        "Could not verify the target node package.", displayId);
            }
            if (targetPkg.equals(getPackageName())) {
                return VaultTargetInfo.fail("self_package_blocked",
                        "Refusing to inject secrets into A11yMCP itself.", displayId);
            }
            if (!AppAccessConfig.isAppAllowed(this, targetPkg)) {
                return VaultTargetInfo.fail("app_blocked",
                        AppAccessConfig.buildBlockedMessage(this, targetPkg, true), displayId);
            }
            return new VaultTargetInfo(
                    true, "", "",
                    targetPkg,
                    resolveAppLabel(targetPkg),
                    target.isPassword(),
                    target.isEditable(),
                    displayId);
        } finally {
            if (target != null) {
                try { target.recycle(); } catch (Throwable ignored) {}
            }
            for (AccessibilityNodeInfo r : roots) {
                try { r.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    /**
     * Atomically re-checks display, AppAccessConfig, target node package, editability,
     * password-only constraint, and RiskGuard immediately before ACTION_SET_TEXT.
     * Never falls back to coordinate tap, IME input method, submit, or follow-up click.
     */
    public NodeActionResult fillSecretIntoTarget(
            Integer nodeId,
            String stableKey,
            String resourceId,
            String plaintext,
            SecretVaultStore.SecretMeta meta) {
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return NodeActionResult.fail("virtual_display_inactive", "Target display is inactive.");
        }
        if (meta == null) {
            return NodeActionResult.fail("secret_not_found", "Secret metadata unavailable.");
        }
        String blocked = AppAccessConfig.findBlockedPackage(this, getActivePackagesOnTargetDisplay());
        if (blocked != null) {
            return NodeActionResult.fail("app_blocked",
                    AppAccessConfig.buildBlockedMessage(this, blocked, true));
        }
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        AccessibilityNodeInfo target = null;
        try {
            String[] failCode = new String[]{"node_not_found"};
            String[] failMsg = new String[]{"No matching editable node found."};
            target = resolveVaultTargetNode(displayId, nodeId, stableKey, resourceId, roots, failCode, failMsg);
            if (target == null) {
                if ("stale_node".equals(failCode[0])) {
                    return NodeActionResult.stale(failMsg[0]);
                }
                return NodeActionResult.fail(failCode[0], failMsg[0]);
            }
            String targetPkg = target.getPackageName() != null
                    ? target.getPackageName().toString().trim() : "";
            if (targetPkg.isEmpty()) {
                return NodeActionResult.fail("unknown_target_package",
                        "Could not verify the target node package.");
            }
            if (targetPkg.equals(getPackageName())) {
                return NodeActionResult.fail("self_package_blocked",
                        "Refusing to inject secrets into A11yMCP itself.");
            }
            if (!AppAccessConfig.isAppAllowed(this, targetPkg)) {
                return NodeActionResult.fail("app_blocked",
                        AppAccessConfig.buildBlockedMessage(this, targetPkg, true));
            }
            if (!meta.isPackageAllowed(targetPkg)) {
                return NodeActionResult.fail("package_not_allowed",
                        "Target app is not allowed for this secret key.");
            }
            if (!target.isEditable()) {
                return NodeActionResult.fail("target_not_editable",
                        "Target UI node is not editable.");
            }
            if (meta.passwordOnly && !target.isPassword()) {
                return NodeActionResult.fail("target_not_password",
                        "This secret is restricted to password fields only.");
            }
            if (RiskGuard.isEnabled(this)) {
                String riskHit = checkNodeAndClickableAncestorRisk(target);
                if (riskHit != null) {
                    return NodeActionResult.fail("risk_blocked", "Blocked by RiskGuard: " + riskHit);
                }
            }
            markUiMutated();
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    plaintext != null ? plaintext : "");
            boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            if (!ok && displayId == Display.DEFAULT_DISPLAY) {
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            }
            return ok
                    ? NodeActionResult.ok()
                    : NodeActionResult.fail("set_text_failed", "ACTION_SET_TEXT failed on target field.");
        } finally {
            if (target != null) {
                try { target.recycle(); } catch (Throwable ignored) {}
            }
            for (AccessibilityNodeInfo r : roots) {
                try { r.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    private boolean performImeEnterOnDisplay(int displayId) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || displayId < 0) {
            return false;
        }
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            AccessibilityNodeInfo target = null;
            for (AccessibilityNodeInfo root : roots) {
                target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (target == null) {
                    target = findFirstEditable(root);
                }
                if (target != null) break;
            }
            if (target == null) return false;
            try {
                return target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            } finally {
                target.recycle();
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    public boolean performGlobal(String actionName) {
        if (actionName == null) return false;
        String act = actionName.trim().toLowerCase();
        if ("lock_screen".equals(act)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
            }
            return false;
        }
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            return false;
        }
        if ("enter".equals(act) || "search".equals(act)) {
            if (performImeEnterOnDisplay(displayId)) {
                return true;
            }
            if (ShizukuBridge.sendKeyToDisplay(this, displayId, KeyEvent.KEYCODE_ENTER)) {
                return true;
            }
            return "search".equals(act) && ShizukuBridge.sendKeyToDisplay(this, displayId, KeyEvent.KEYCODE_SEARCH);
        }
        if ("tab".equals(act)) {
            return ShizukuBridge.sendKeyToDisplay(this, displayId, KeyEvent.KEYCODE_TAB);
        }
        if ("del".equals(act) || "backspace".equals(act)) {
            return ShizukuBridge.sendKeyToDisplay(this, displayId, KeyEvent.KEYCODE_DEL);
        }
        if (displayId > 0) {
            if ("back".equals(act)) {
                return ShizukuBridge.sendBackToVirtualDisplay(this, displayId);
            }
            if ("home".equals(act)) {
                return ShizukuBridge.sendKeyToDisplay(this, displayId, KeyEvent.KEYCODE_HOME);
            }
            if ("recents".equals(act)) {
                return ShizukuBridge.sendKeyToDisplay(this, displayId, KeyEvent.KEYCODE_APP_SWITCH);
            }
            return false;
        }
        switch (act) {
            case "back":
                return performGlobalAction(GLOBAL_ACTION_BACK);
            case "home":
                return performGlobalAction(GLOBAL_ACTION_HOME);
            case "recents":
                return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case "notifications":
                return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
            case "quick_settings":
                return performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
            default:
                return false;
        }
    }

    public JSONObject waitForNode(String text, String desc, String resourceId, long timeoutMs, long intervalMs) throws Exception {
        long start = android.os.SystemClock.uptimeMillis();
        long maxWait = Math.max(200L, Math.min(30_000L, timeoutMs > 0 ? timeoutMs : 5000L));
        long step = Math.max(100L, Math.min(2000L, intervalMs > 0 ? intervalMs : 300L));
        JSONObject res = new JSONObject();
        while (true) {
            long seqBeforeCheck = getUiEventSeq();
            JSONObject found = findMatchingNodeJson(text, desc, resourceId);
            long elapsed = android.os.SystemClock.uptimeMillis() - start;
            if (found != null) {
                res.put("found", true);
                res.put("elapsed_ms", elapsed);
                res.put("node", found);
                return res;
            }
            if (elapsed >= maxWait) {
                res.put("found", false);
                res.put("elapsed_ms", elapsed);
                return res;
            }
            long waitCap = Math.min(step, maxWait - elapsed);
            awaitUiEvent(seqBeforeCheck, waitCap);
            if (Thread.currentThread().isInterrupted()) {
                res.put("found", false);
                res.put("elapsed_ms", android.os.SystemClock.uptimeMillis() - start);
                return res;
            }
        }
    }

    public JSONObject scrollToNode(String text, String desc, String resourceId, String direction, int maxScrolls) throws Exception {
        String dir = direction != null ? direction.trim().toLowerCase() : "down";
        int limit = Math.max(1, Math.min(20, maxScrolls > 0 ? maxScrolls : 6));
        JSONObject res = new JSONObject();
        JSONObject found = findMatchingNodeJson(text, desc, resourceId);
        if (found != null) {
            res.put("found", true);
            res.put("scrolls", 0);
            res.put("node", found);
            return res;
        }
        int scrolls = 0;
        for (int i = 0; i < limit; i++) {
            long beforeScrollSeq = getUiEventSeq();
            boolean didScroll = performScrollStep(dir);
            scrolls++;
            if (!didScroll) {
                break;
            }
            waitForUiSettle(beforeScrollSeq, 150L, 90L, 350L);
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            found = findMatchingNodeJson(text, desc, resourceId);
            if (found != null) {
                res.put("found", true);
                res.put("scrolls", scrolls);
                res.put("node", found);
                return res;
            }
        }
        res.put("found", false);
        res.put("scrolls", scrolls);
        return res;
    }

    private volatile long lastActivePkgsSeq = -1L;
    private volatile int lastActivePkgsDisplayId = -999;
    private volatile java.util.Set<String> lastActivePkgsCache = null;

    public java.util.Set<String> getActivePackagesOnTargetDisplay() {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return new java.util.LinkedHashSet<>();
        long seqBefore = getUiEventSeq();
        java.util.Set<String> cached = lastActivePkgsCache;
        if (cached != null
                && !cached.isEmpty()
                && lastActivePkgsSeq == seqBefore
                && lastActivePkgsDisplayId == displayId) {
            return cached;
        }
        java.util.Set<String> pkgs = new java.util.LinkedHashSet<>();
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo r : roots) {
                if (r != null && r.getPackageName() != null) {
                    String p = r.getPackageName().toString().trim();
                    if (!p.isEmpty() && !"com.android.systemui".equals(p)) {
                        pkgs.add(p);
                    }
                }
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
        if (!pkgs.isEmpty() && getUiEventSeq() == seqBefore) {
            lastActivePkgsSeq = seqBefore;
            lastActivePkgsDisplayId = displayId;
            lastActivePkgsCache = java.util.Collections.unmodifiableSet(pkgs);
        }
        return pkgs;
    }

    public String getForegroundPackage() {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return "";
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo r : roots) {
                if (r != null && r.getPackageName() != null) {
                    String p = r.getPackageName().toString();
                    if (!p.isEmpty() && !"com.android.systemui".equals(p)) {
                        return p;
                    }
                }
            }
            if (!roots.isEmpty() && roots.get(0).getPackageName() != null) {
                return roots.get(0).getPackageName().toString();
            }
            return "";
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    private JSONObject findMatchingNodeJson(String text, String desc, String resourceId) throws Exception {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return null;
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo target = findMatchingNode(root, text, desc, resourceId);
                if (target != null) {
                    try {
                        Rect rect = new Rect();
                        target.getBoundsInScreen(rect);
                        JSONObject obj = new JSONObject();
                        obj.put("text", target.getText() != null ? target.getText().toString() : "");
                        obj.put("desc", target.getContentDescription() != null ? target.getContentDescription().toString() : "");
                        obj.put("resource_id", target.getViewIdResourceName() != null ? target.getViewIdResourceName() : "");
                        obj.put("class", target.getClassName() != null ? target.getClassName().toString() : "");
                        obj.put("package", target.getPackageName() != null ? target.getPackageName().toString() : "");
                        obj.put("clickable", target.isClickable());
                        obj.put("bounds", "[" + rect.left + "," + rect.top + "][" + rect.right + "," + rect.bottom + "]");
                        obj.put("center_x", rect.centerX());
                        obj.put("center_y", rect.centerY());
                        return obj;
                    } finally {
                        target.recycle();
                    }
                }
            }
            return null;
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
    }

    private boolean performScrollStep(String dir) {
        int displayId = getTargetDisplayId();
        if (displayId < 0) return false;
        boolean forward = "down".equals(dir) || "right".equals(dir);
        Rect fallbackRect = null;
        List<AccessibilityNodeInfo> roots = getRootsForDisplay(displayId);
        try {
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo sc = findFirstScrollable(root);
                if (sc != null) {
                    try {
                        Rect r = new Rect();
                        sc.getBoundsInScreen(r);
                        if (r.width() > 0 && r.height() > 0) {
                            fallbackRect = r;
                        }
                        int action = forward
                                ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                                : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
                        if (sc.performAction(action)) {
                            return true;
                        }
                    } finally {
                        sc.recycle();
                    }
                }
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                r.recycle();
            }
        }
        int cx = fallbackRect != null ? fallbackRect.centerX() : 540;
        int cy = fallbackRect != null ? fallbackRect.centerY() : 1000;
        int dx = fallbackRect != null ? Math.max(120, fallbackRect.width() / 3) : 300;
        int dy = fallbackRect != null ? Math.max(200, fallbackRect.height() / 3) : 500;
        switch (dir) {
            case "up":
                return swipe(cx, cy - dy / 2f, cx, cy + dy / 2f, 320L);
            case "left":
                return swipe(cx - dx / 2f, cy, cx + dx / 2f, cy, 320L);
            case "right":
                return swipe(cx + dx / 2f, cy, cx - dx / 2f, cy, 320L);
            default:
                return swipe(cx, cy + dy / 2f, cx, cy - dy / 2f, 320L);
        }
    }

    private AccessibilityNodeInfo findFirstScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (node.isScrollable() && node.isVisibleToUser() && r.width() > 50 && r.height() > 50) {
            return AccessibilityNodeInfo.obtain(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    AccessibilityNodeInfo found = findFirstScrollable(child);
                    if (found != null) return found;
                } finally {
                    child.recycle();
                }
            }
        }
        return null;
    }

    public boolean launchApp(String packageName, String activityName) {
        if (packageName == null || packageName.trim().isEmpty()) {
            return false;
        }
        String pkg = packageName.trim();
        try {
            Intent intent;
            if (activityName != null && !activityName.trim().isEmpty()) {
                String act = activityName.trim();
                if (act.contains("/")) {
                    int slash = act.indexOf('/');
                    String aPkg = act.substring(0, slash);
                    String aCls = act.substring(slash + 1);
                    if (aCls.startsWith(".")) aCls = aPkg + aCls;
                    intent = new Intent();
                    intent.setComponent(new ComponentName(aPkg, aCls));
                } else {
                    String fullAct = act.startsWith(".") ? (pkg + act) : (!act.contains(".") ? (pkg + "." + act) : act);
                    intent = new Intent();
                    intent.setComponent(new ComponentName(pkg, fullAct));
                }
            } else {
                intent = getPackageManager().getLaunchIntentForPackage(pkg);
                if (intent == null || intent.getComponent() == null) {
                    Intent q = new Intent(Intent.ACTION_MAIN);
                    q.addCategory(Intent.CATEGORY_LAUNCHER);
                    q.setPackage(pkg);
                    java.util.List<android.content.pm.ResolveInfo> ris = getPackageManager().queryIntentActivities(q, 0);
                    if (ris != null) {
                        for (android.content.pm.ResolveInfo ri : ris) {
                            if (ri != null && ri.activityInfo != null && ri.activityInfo.name != null) {
                                intent = new Intent(Intent.ACTION_MAIN);
                                intent.addCategory(Intent.CATEGORY_LAUNCHER);
                                intent.setComponent(new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
                                break;
                            }
                        }
                    }
                }
            }
            if (intent == null) {
                return false;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Bundle opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle();
                startActivity(intent, opts);
            } else {
                startActivity(intent);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public int[] getTargetDisplaySizeAndRotation() {
        int displayId = getTargetDisplayId();
        int w = 1080;
        int h = 1920;
        int rot = android.view.Surface.ROTATION_0;
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (dm != null) {
                Display d = dm.getDisplay(displayId >= 0 ? displayId : Display.DEFAULT_DISPLAY);
                if (d != null) {
                    android.graphics.Point p = new android.graphics.Point();
                    d.getRealSize(p);
                    if (p.x > 0 && p.y > 0) {
                        w = p.x;
                        h = p.y;
                    }
                    rot = d.getRotation();
                }
            }
        } catch (Throwable ignored) {
        }
        return new int[] { w, h, rot };
    }

    public Bitmap takeScreenshotBitmap() {
        int displayId = getTargetDisplayId();
        if (displayId < 0) {
            lastScreenshotErrorCode = "invalid_display";
            lastScreenshotErrorMessage = "Target display is not active.";
            return null;
        }
        return takeScreenshotBitmapOnDisplay(displayId);
    }

    public Bitmap takeScreenshotBitmapOnDisplay(int displayId) {
        lastScreenshotErrorCode = "";
        lastScreenshotErrorMessage = "";
        if (displayId < 0) {
            lastScreenshotErrorCode = "invalid_display";
            lastScreenshotErrorMessage = "Target display is not active.";
            return null;
        }
        if (displayId > 0) {
            Bitmap vdBmp = VirtualDisplayOverlay.captureScreenshotBitmap();
            if (vdBmp != null) {
                return vdBmp;
            }
            String actB64 = VirtualDisplayActivity.captureScreenshotBase64();
            if (actB64 != null && !actB64.isEmpty()) {
                byte[] raw = Base64.decode(actB64, Base64.DEFAULT);
                return android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length);
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            lastScreenshotErrorCode = "unsupported_sdk";
            lastScreenshotErrorMessage = "Screenshot requires Android 11+.";
            return null;
        }
        boolean hidEdge = (displayId == Display.DEFAULT_DISPLAY);
        if (hidEdge) {
            EdgeLightingOverlay.setTemporarilyHidden(true);
            try {
                Thread.sleep(35L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Bitmap> result = new AtomicReference<>(null);
        try {
            takeScreenshot(displayId, getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult screenshot) {
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(screenshot.getHardwareBuffer(), screenshot.getColorSpace());
                        if (hw != null) {
                            Bitmap copy = hw.copy(Bitmap.Config.ARGB_8888, false);
                            result.set(copy);
                            hw.recycle();
                        }
                        screenshot.getHardwareBuffer().close();
                    } catch (Exception ignored) {
                    } finally {
                        latch.countDown();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    switch (errorCode) {
                        case 3: // ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                            lastScreenshotErrorCode = "rate_limited";
                            lastScreenshotErrorMessage = "Screenshot rate-limited by Android OS; retry shortly.";
                            break;
                        case 4: // ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY
                            lastScreenshotErrorCode = "invalid_display";
                            lastScreenshotErrorMessage = "Target display is invalid or unavailable for screenshot.";
                            break;
                        case 2: // ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS
                            lastScreenshotErrorCode = "no_accessibility_access";
                            lastScreenshotErrorMessage = "Accessibility service lacks screenshot permission.";
                            break;
                        case 5: // ERROR_TAKE_SCREENSHOT_INVALID_WINDOW
                            lastScreenshotErrorCode = "invalid_window";
                            lastScreenshotErrorMessage = "Active window cannot be captured.";
                            break;
                        case 6: // ERROR_TAKE_SCREENSHOT_SECURE_WINDOW (Android 14+)
                            lastScreenshotErrorCode = "secure_window";
                            lastScreenshotErrorMessage = "Blocked by FLAG_SECURE (protected banking/DRM screen).";
                            break;
                        default:
                            lastScreenshotErrorCode = "screenshot_failed";
                            lastScreenshotErrorMessage = "Screenshot failed (code=" + errorCode + ").";
                            break;
                    }
                    latch.countDown();
                }
            });
            try {
                if (!latch.await(5, TimeUnit.SECONDS) && lastScreenshotErrorCode.isEmpty()) {
                    lastScreenshotErrorCode = "timeout";
                    lastScreenshotErrorMessage = "Screenshot callback timed out (5s).";
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        } finally {
            if (hidEdge) {
                EdgeLightingOverlay.setTemporarilyHidden(false);
            }
        }
        if (result.get() == null) {
            try {
                String cmd = displayId > 0
                        ? ("screencap -d " + displayId + " -p | base64 -w 0")
                        : "screencap -p | base64 -w 0";
                String out = ShizukuBridge.execShell(this, cmd);
                JSONObject obj = new JSONObject(out);
                if (obj.optInt("exit", -1) == 0) {
                    String b64 = obj.optString("stdout", "").trim();
                    if (!b64.isEmpty()) {
                        byte[] raw = Base64.decode(b64, Base64.DEFAULT);
                        Bitmap shizukuBmp = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length);
                        if (shizukuBmp != null) {
                            lastScreenshotErrorCode = "";
                            lastScreenshotErrorMessage = "";
                            return shizukuBmp;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return result.get();
    }

    public String takeScreenshotBase64() {
        Bitmap bmp = takeScreenshotBitmap();
        if (bmp == null) return null;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 90, baos);
            return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable ignored) {
            return null;
        } finally {
            try {
                bmp.recycle();
            } catch (Exception ignored) {
            }
        }
    }

    private AccessibilityNodeInfo findMatchingNode(AccessibilityNodeInfo node, String text, String desc, String resourceId) {
        if (node == null) return null;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.width() > 0 && r.height() > 0 && node.isVisibleToUser()) {
            String nText = node.getText() != null ? node.getText().toString() : "";
            String nDesc = node.getContentDescription() != null ? node.getContentDescription().toString() : "";
            String nId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";

            boolean ok = true;
            if (text != null && !text.isEmpty()) ok &= matchesTextLoose(nText, text);
            if (desc != null && !desc.isEmpty()) ok &= matchesTextLoose(nDesc, desc);
            if (resourceId != null && !resourceId.isEmpty()) ok &= nId.endsWith(resourceId) || nId.equals(resourceId);
            if (ok && ((text != null && !text.isEmpty()) || (desc != null && !desc.isEmpty()) || (resourceId != null && !resourceId.isEmpty()))) {
                return AccessibilityNodeInfo.obtain(node);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    AccessibilityNodeInfo found = findMatchingNode(child, text, desc, resourceId);
                    if (found != null) return found;
                } finally {
                    child.recycle();
                }
            }
        }
        return null;
    }

    private AccessibilityNodeInfo findFirstEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isVisibleToUser()) {
            return AccessibilityNodeInfo.obtain(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    AccessibilityNodeInfo found = findFirstEditable(child);
                    if (found != null) return found;
                } finally {
                    child.recycle();
                }
            }
        }
        return null;
    }

    private AccessibilityNodeInfo findClickableAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        List<AccessibilityNodeInfo> toRecycle = new ArrayList<>();
        try {
            while (cur != null) {
                if (cur.isClickable()) {
                    return cur;
                }
                AccessibilityNodeInfo p = cur.getParent();
                if (p != null) toRecycle.add(p);
                cur = p;
            }
            return null;
        } finally {
            for (AccessibilityNodeInfo n : toRecycle) {
                if (n != cur) n.recycle();
            }
        }
    }
}
