package com.djjproject.a11ymcp;

import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.SweepGradient;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/**
 * Freely resizable floating PiP overlay (pinch-to-zoom + corner drag resize + drag move + bounds memory).
 * Falls back to VirtualDisplayActivity PiP if SYSTEM_ALERT_WINDOW is unavailable.
 */
public class VirtualDisplayOverlay {
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    // Bounded multi-thread daemon pool so a stalled shell/binder call never blocks future VD open/create calls.
    private static final ExecutorService exec = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "a11ymcp-vd-worker");
        t.setDaemon(true);
        return t;
    });
    private static volatile String lastOpenStage = "idle";

    private static WindowManager wm;
    private static WindowManager.LayoutParams lp;
    private static FrameLayout rootView;
    private static TextureView textureView;
    private static ImageView freezeCoverView;
    private static FrameLayout controlsOverlay;
    private static DynamicIslandPillView bubbleView;
    private static CircularNeonBubbleView circleBubbleView;
    private static TextView islandStepTv;
    private static TextView islandAppTv;
    private static GradientDrawable rootBg;
    private static View resizeHandle;
    private static View resizeCornerVisual;
    private static Surface vdSurface;
    private static ImageReader headlessReader;
    private static volatile boolean headlessActive = false;
    private static View returnPipPillView = null;
    private static WindowManager.LayoutParams returnPipPillLp = null;
    private static String lastMovedToMainPkg = "";
    private static boolean lastMovedWasDesktop = false;
    private static int lastReturnExtraVdId = -1;
    private static int lastReturnExtraVdUserId = -1;
    private static String lastReturnExtraVdLabel = "";
    private static final Object headlessFrameLock = new Object();
    private static Bitmap lastHeadlessBitmap = null;
    private static long lastHeadlessCopyMs = 0L;
    private static Bitmap lastGoodFrame = null;
    private static long lastGoodFrameMs = 0L;
    private static long blackFrameStartMs = 0L;
    private static final long BLACK_FREEZE_MAX_MS = 400L;
    private static final long BLACK_RECOVER_DELAY_MS = 2000L;
    private static final long BLACK_RECOVER_COOLDOWN_MS = 5000L;
    private static long lastBlackRecoverMs = 0L;
    private static android.content.BroadcastReceiver screenWakeReceiver = null;
    private static volatile String currentIslandStep = "";
    private static volatile String currentIslandClient = "";
    private static volatile String currentIslandApp = "VD";
    private static volatile android.os.IBinder ownerBinder = null;
    private static final java.util.concurrent.atomic.AtomicLong vdLifecycleGen = new java.util.concurrent.atomic.AtomicLong(0L);
    private static volatile Context appContextRef = null;
    private static volatile boolean firstNonBlackRevealed = false;

    private static boolean isBubbleMode = false;
    private static boolean isCircleBubbleStyle = false;
    private static volatile boolean isHiddenMode = false;
    private static int savedPipX = 0;
    private static int savedPipY = 0;
    private static int savedPipW = 0;
    private static int savedPipH = 0;
    private static int savedBubbleX = -1;
    private static int savedBubbleY = -1;
    private static int savedCircleX = -1;
    private static int savedCircleY = -1;

    private static int vdWidth = 1440;
    private static int vdHeight = 3120;
    private static int vdDpi = 560;
    private static boolean curDesktop = false;
    private static int screenW = 1440;
    private static int screenH = 3120;
    private static float density = 3.5f;

    private static final Runnable hideControlsRunnable = () -> {
        if (controlsOverlay != null && controlsOverlay.getVisibility() == View.VISIBLE) {
            controlsOverlay.animate().alpha(0f).setDuration(180L).withEndAction(() -> {
                if (controlsOverlay != null) {
                    controlsOverlay.setVisibility(View.GONE);
                }
            }).start();
        }
    };

    public static String getDebugState() {
        android.os.IBinder ob = ownerBinder;
        android.os.IBinder cur = ShizukuBridge.getRemoteBinder();
        return "stage=" + lastOpenStage
                + ", root=" + (rootView != null)
                + ", headless=" + headlessActive
                + ", surface=" + (vdSurface != null && vdSurface.isValid())
                + ", ownerMatch=" + (ob != null && ob == cur)
                + ", gen=" + vdLifecycleGen.get();
    }

    public static void onShizukuDisconnected() {
        final long gen = vdLifecycleGen.incrementAndGet();
        lastOpenStage = "shizuku_disconnected";
        ownerBinder = null;
        closeHeadlessReader();
        final Context appCtx = appContextRef;
        mainHandler.post(() -> {
            if (vdLifecycleGen.get() != gen) {
                return;
            }
            if (rootView != null || vdSurface != null) {
                removeOverlayOnMain(appCtx, false);
            }
        });
    }

    public static boolean isOpen() {
        return rootView != null || headlessActive;
    }

    public static boolean isOpenForMode(boolean desktopMode) {
        return (rootView != null || headlessActive) && curDesktop == desktopMode;
    }

    public static boolean isWindowVisible() {
        return rootView != null && !isBubbleMode;
    }

    public static void setWindowVisible(Context rawCtx, boolean visible) {
        setWindowMode(rawCtx, visible ? ShizukuBridge.VD_WIN_ON : ShizukuBridge.VD_WIN_PILL, true);
    }

    public static void setWindowVisible(Context rawCtx, boolean visible, boolean persistPref) {
        setWindowMode(rawCtx, visible ? ShizukuBridge.VD_WIN_ON : ShizukuBridge.VD_WIN_PILL, persistPref);
    }

    public static void setWindowMode(Context rawCtx, String mode) {
        setWindowMode(rawCtx, mode, true);
    }

    public static void setWindowMode(Context rawCtx, String mode, boolean persistPref) {
        final Context appCtx = rawCtx != null ? AppLanguage.wrap(rawCtx.getApplicationContext()) : null;
        final String norm = (ShizukuBridge.VD_WIN_ON.equals(mode)
                || ShizukuBridge.VD_WIN_PILL.equals(mode)
                || ShizukuBridge.VD_WIN_BUBBLE.equals(mode)
                || ShizukuBridge.VD_WIN_OFF.equals(mode))
                ? mode
                : ShizukuBridge.VD_WIN_PILL;
        if (persistPref && appCtx != null) {
            ShizukuBridge.setVdWindowMode(appCtx, norm);
        }
        mainHandler.post(() -> {
            if (ShizukuBridge.VD_WIN_OFF.equals(norm)) {
                if (rootView != null) {
                    if (appCtx != null && isVirtualDisplayAlive(appCtx)) {
                        openHeadless(appCtx, "", curDesktop);
                    }
                    removeOverlayOnMain(appCtx, false);
                }
                return;
            }
            boolean wantPiP = ShizukuBridge.VD_WIN_ON.equals(norm);
            boolean wantCircle = ShizukuBridge.VD_WIN_BUBBLE.equals(norm);
            if (rootView != null && lp != null && wm != null) {
                if (wantPiP) {
                    isHiddenMode = false;
                    exitBubbleMode(appCtx);
                } else {
                    isHiddenMode = true;
                    enterMinimizedMode(appCtx, wantCircle);
                }
            } else if (headlessActive && appCtx != null && !isScreenOffOrLocked(appCtx)) {
                closeHeadlessReader();
                open(appCtx, "", curDesktop, wantPiP ? Boolean.TRUE : Boolean.FALSE);
            }
        });
    }

    private static void applyHiddenStateOnMain(Context appCtx, boolean hide) {
        if (rootView == null || lp == null || wm == null) return;
        isHiddenMode = hide;
        if (hide) {
            boolean wantCircle = appCtx != null && ShizukuBridge.VD_WIN_BUBBLE.equals(ShizukuBridge.getVdWindowMode(appCtx));
            enterMinimizedMode(appCtx, wantCircle);
        } else {
            exitBubbleMode(appCtx);
        }
    }

    private static boolean isScreenOffOrLocked(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) {
                return true;
            }
            KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void closeHeadlessReader() {
        headlessActive = false;
        if (headlessReader != null) {
            try {
                headlessReader.close();
            } catch (Exception ignored) {
            }
            headlessReader = null;
        }
        synchronized (headlessFrameLock) {
            if (lastHeadlessBitmap != null) {
                try {
                    lastHeadlessBitmap.recycle();
                } catch (Exception ignored) {
                }
                lastHeadlessBitmap = null;
            }
            lastHeadlessCopyMs = 0L;
        }
    }

    private static boolean isVirtualDisplayAlive(Context ctx) {
        int vdId = ShizukuBridge.getVirtualDisplayId();
        if (vdId <= 0) return false;
        android.os.IBinder cur = ShizukuBridge.getRemoteBinder();
        if (ownerBinder == null || cur == null || ownerBinder != cur) {
            return false;
        }
        if (ctx != null) {
            try {
                android.hardware.display.DisplayManager dm =
                        (android.hardware.display.DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
                if (dm != null && dm.getDisplay(vdId) == null) {
                    ShizukuBridge.invalidateVirtualDisplayCache();
                    return false;
                }
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    private static boolean isNonBlackBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return false;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w <= 0 || h <= 0) return false;
        for (int gy = 1; gy <= 4; gy++) {
            int y = Math.min(h - 1, (h * gy) / 5);
            for (int gx = 1; gx <= 4; gx++) {
                int x = Math.min(w - 1, (w * gx) / 5);
                int px = bmp.getPixel(x, y);
                int r = (px >> 16) & 0xff;
                int g = (px >> 8) & 0xff;
                int b = px & 0xff;
                if (r > 12 || g > 12 || b > 12) {
                    return true;
                }
            }
        }
        return false;
    }

    public static Bitmap captureScreenshotBitmap() {
        int srcW = vdWidth > 0 ? vdWidth : 1080;
        int srcH = vdHeight > 0 ? vdHeight : 1920;
        float scale = 1.0f;
        int maxDim = Math.max(srcW, srcH);
        if (maxDim > 1280) {
            scale = 1280f / maxDim;
        }
        final int capW = Math.max(1, Math.round(srcW * scale));
        final int capH = Math.max(1, Math.round(srcH * scale));

        if (textureView != null && textureView.isAvailable()) {
            Bitmap bestBmp = null;
            for (int attempt = 0; attempt < 4; attempt++) {
                final CountDownLatch latch = new CountDownLatch(1);
                final AtomicReference<Bitmap> bmpRef = new AtomicReference<>(null);
                Runnable grab = () -> {
                    try {
                        TextureView tv = textureView;
                        if (tv != null && tv.isAvailable()) {
                            bmpRef.set(tv.getBitmap(capW, capH));
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        latch.countDown();
                    }
                };
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    grab.run();
                } else {
                    mainHandler.post(grab);
                    try {
                        latch.await(3, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
                Bitmap cur = bmpRef.get();
                if (cur != null) {
                    if (bestBmp != null) {
                        try {
                            bestBmp.recycle();
                        } catch (Exception ignored) {
                        }
                    }
                    bestBmp = cur;
                    if (isNonBlackBitmap(cur) || Looper.myLooper() == Looper.getMainLooper()) {
                        break;
                    }
                }
                if (attempt < 3) {
                    try {
                        Thread.sleep(100L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            if (bestBmp != null) {
                return bestBmp;
            }
        }

        if (headlessActive) {
            Bitmap copy = null;
            for (int attempt = 0; attempt < 4; attempt++) {
                synchronized (headlessFrameLock) {
                    if (lastHeadlessBitmap != null && !lastHeadlessBitmap.isRecycled()) {
                        if (copy != null) {
                            try {
                                copy.recycle();
                            } catch (Exception ignored) {
                            }
                        }
                        copy = Bitmap.createScaledBitmap(lastHeadlessBitmap, capW, capH, true);
                    }
                }
                if (copy != null && isNonBlackBitmap(copy)) {
                    break;
                }
                if (attempt < 3) {
                    try {
                        Thread.sleep(100L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            if (copy != null) {
                return copy;
            }
        }
        return null;
    }

    public static String captureScreenshotBase64() {
        Bitmap bmp = captureScreenshotBitmap();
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

    public static void openHeadless(Context rawCtx, String launchPkg, boolean desktopMode) {
        final Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        appContextRef = appCtx;
        final long openGen = vdLifecycleGen.incrementAndGet();
        lastOpenStage = "open_headless_queued";
        exec.execute(() -> {
            if (vdLifecycleGen.get() != openGen) {
                return;
            }
            lastOpenStage = "open_headless_running";
            if (headlessActive && curDesktop == desktopMode && isVirtualDisplayAlive(appCtx)) {
                if (launchPkg != null && !launchPkg.isEmpty()) {
                    ShizukuBridge.launchOnVirtualDisplay(appCtx, launchPkg, "");
                }
                return;
            }
            ownerBinder = null;
            WindowManager w = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            int sw = 1440, sh = 3120, sdpi = 560;
            if (w != null) {
                DisplayMetrics dm = new DisplayMetrics();
                w.getDefaultDisplay().getRealMetrics(dm);
                sw = Math.min(dm.widthPixels, dm.heightPixels);
                sh = Math.max(dm.widthPixels, dm.heightPixels);
                sdpi = Math.max(160, dm.densityDpi);
            }
            curDesktop = desktopMode;
            if (desktopMode) {
                vdWidth = 1920;
                vdHeight = 1080;
                vdDpi = 240;
            } else {
                vdWidth = sw > 0 ? sw : 1440;
                vdHeight = sh > 0 ? sh : 3120;
                vdDpi = sdpi;
            }
            closeHeadlessReader();
            ImageReader reader = ImageReader.newInstance(vdWidth, vdHeight, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(r -> {
                try (Image img = r.acquireLatestImage()) {
                    if (img != null) {
                        long now = System.currentTimeMillis();
                        if (now - lastHeadlessCopyMs >= 300L) {
                            Image.Plane[] planes = img.getPlanes();
                            if (planes != null && planes.length > 0) {
                                ByteBuffer buf = planes[0].getBuffer();
                                int pixelStride = planes[0].getPixelStride();
                                int rowStride = planes[0].getRowStride();
                                int imgW = img.getWidth();
                                int imgH = img.getHeight();
                                int rowPadding = rowStride - pixelStride * imgW;
                                Bitmap raw = Bitmap.createBitmap(
                                        imgW + rowPadding / Math.max(1, pixelStride), imgH, Bitmap.Config.ARGB_8888);
                                raw.copyPixelsFromBuffer(buf);
                                Bitmap cropped = (raw.getWidth() == imgW) ? raw : Bitmap.createBitmap(raw, 0, 0, imgW, imgH);
                                if (cropped != raw) {
                                    raw.recycle();
                                }
                                synchronized (headlessFrameLock) {
                                    if (lastHeadlessBitmap != null) {
                                        lastHeadlessBitmap.recycle();
                                    }
                                    lastHeadlessBitmap = cropped;
                                    lastHeadlessCopyMs = now;
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }, mainHandler);
            if (vdLifecycleGen.get() != openGen) {
                try {
                    reader.close();
                } catch (Exception ignored) {
                }
                return;
            }
            headlessReader = reader;
            lastOpenStage = "headless_create_vd";
            String res = ShizukuBridge.createVirtualDisplay(appCtx, vdWidth, vdHeight, vdDpi, reader.getSurface());
            lastOpenStage = "headless_create_vd_done";
            try {
                JSONObject obj = new JSONObject(res);
                boolean ok = obj.optBoolean("ok", false);
                headlessActive = ok;
                if (ok) {
                    ownerBinder = ShizukuBridge.getRemoteBinder();
                    int createdId = obj.optInt("display_id", ShizukuBridge.getVirtualDisplayId());
                    if (launchPkg != null && !launchPkg.isEmpty()) {
                        ShizukuBridge.launchOnVirtualDisplay(appCtx, launchPkg, "");
                    } else if (createdId > 0) {
                        String curPkg = ShizukuBridge.getActiveVdPackage();
                        if (curPkg != null && !curPkg.isEmpty()) {
                            VdDriftWatchdog.getInstance().start(appCtx, createdId, curPkg);
                        }
                    }
                } else {
                    String rawErr = obj.optString("error", "").trim();
                    final String err = rawErr.isEmpty() ? appCtx.getString(R.string.vdo_create_failed) : rawErr;
                    mainHandler.post(() -> Toast.makeText(appCtx, err, Toast.LENGTH_LONG).show());
                }
            } catch (Exception ignored) {
                headlessActive = false;
            }
        });
    }

    public static void open(Context rawCtx, String launchPkg, boolean desktopMode) {
        open(rawCtx, launchPkg, desktopMode, null);
    }

    public static void open(Context rawCtx, String launchPkg, boolean desktopMode, Boolean showWindowOverride) {
        final Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        appContextRef = appCtx;
        final long openGen = vdLifecycleGen.incrementAndGet();
        lastOpenStage = "open_start";
        boolean wantOffHeadless = (showWindowOverride == null || Boolean.FALSE.equals(showWindowOverride))
                && ShizukuBridge.VD_WIN_OFF.equals(ShizukuBridge.getVdWindowMode(appCtx));
        if (wantOffHeadless || isScreenOffOrLocked(appCtx)) {
            if (rootView != null) {
                mainHandler.post(() -> removeOverlayOnMain(appCtx, false));
            }
            openHeadless(appCtx, launchPkg, desktopMode);
            return;
        }
        if (headlessActive) {
            closeHeadlessReader();
        }
        exec.execute(() -> {
            if (vdLifecycleGen.get() != openGen) {
                return;
            }
            lastOpenStage = "open_check_overlay_perm";
            if (!Settings.canDrawOverlays(appCtx) && ShizukuBridge.hasPermission()) {
                ShizukuBridge.execShell(appCtx, "appops set " + appCtx.getPackageName() + " SYSTEM_ALERT_WINDOW allow");
                try {
                    Thread.sleep(150L);
                } catch (InterruptedException ignored) {
                }
            }
            if (vdLifecycleGen.get() != openGen) {
                return;
            }
            boolean canOverlay = Settings.canDrawOverlays(appCtx);
            mainHandler.post(() -> {
                if (vdLifecycleGen.get() != openGen) {
                    return;
                }
                if (!canOverlay) {
                    android.util.Log.w("A11yMCP-VD", "SYSTEM_ALERT_WINDOW unavailable; falling back to headless VD");
                    openHeadless(appCtx, launchPkg, desktopMode);
                    return;
                }
                openOverlayOnMain(appCtx, launchPkg, desktopMode, showWindowOverride, openGen);
            });
        });
    }

    public static void close(Context rawCtx) {
        final Context appCtx = rawCtx != null ? AppLanguage.wrap(rawCtx.getApplicationContext()) : null;
        final long closeGen = vdLifecycleGen.incrementAndGet();
        ShizukuBridge.invalidateVirtualDisplayCache();
        mainHandler.post(() -> {
            if (vdLifecycleGen.get() != closeGen) {
                return;
            }
            removeOverlayOnMain(appCtx, true);
        });
    }

    private static boolean isTextureCurrentlyBlack() {
        TextureView tv = textureView;
        if (tv == null || !tv.isAvailable()) return false;
        try {
            Bitmap sample = tv.getBitmap(64, 64);
            if (sample == null) return false;
            boolean nonBlack = isNonBlackBitmap(sample);
            sample.recycle();
            return !nonBlack;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void maybeRecoverBlackSurfaceOnMain(Context appCtx, boolean force) {
        if (appCtx == null || rootView == null || textureView == null || isBubbleMode) return;
        if (!textureView.isAvailable()) return;
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastBlackRecoverMs < BLACK_RECOVER_COOLDOWN_MS) return;
        if (!force && !isTextureCurrentlyBlack()) return;
        SurfaceTexture st = textureView.getSurfaceTexture();
        if (st == null) return;
        lastBlackRecoverMs = now;
        st.setDefaultBufferSize(vdWidth, vdHeight);
        final Surface newSurface = new Surface(st);
        final Surface oldSurface = vdSurface;
        vdSurface = newSurface;
        exec.execute(() -> {
            try {
                if (ShizukuBridge.getVirtualDisplayId() > 0) {
                    ShizukuBridge.setSurface(appCtx, newSurface);
                }
            } catch (Throwable ignored) {
            } finally {
                if (oldSurface != null && oldSurface != newSurface) {
                    try {
                        oldSurface.release();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    private static void scheduleBlackCheckOnMain(Context appCtx, long delayMs) {
        if (appCtx == null) return;
        mainHandler.postDelayed(() -> {
            if (rootView != null && !isBubbleMode && isTextureCurrentlyBlack()) {
                maybeRecoverBlackSurfaceOnMain(appCtx, false);
            }
        }, delayMs);
    }

    private static void registerScreenWakeReceiver(Context appCtx) {
        if (appCtx == null || screenWakeReceiver != null) return;
        try {
            android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (intent == null) return;
                    String act = intent.getAction();
                    if (Intent.ACTION_SCREEN_ON.equals(act) || Intent.ACTION_USER_PRESENT.equals(act)) {
                        scheduleBlackCheckOnMain(appCtx, 550L);
                    }
                }
            };
            android.content.IntentFilter filter = new android.content.IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                appCtx.registerReceiver(r, filter);
            }
            screenWakeReceiver = r;
        } catch (Throwable ignored) {
        }
    }

    private static void unregisterScreenWakeReceiver(Context appCtx) {
        android.content.BroadcastReceiver r = screenWakeReceiver;
        screenWakeReceiver = null;
        if (r != null && appCtx != null) {
            try {
                appCtx.unregisterReceiver(r);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void removeOverlayOnMain(Context appCtx, boolean destroyVd) {
        mainHandler.removeCallbacks(hideControlsRunnable);
        unregisterScreenWakeReceiver(appCtx);
        if (destroyVd) {
            VdDriftWatchdog.getInstance().stop();
            if (appCtx != null) {
                BackgroundMuteManager.getInstance().restoreAll(appCtx);
            }
        }
        if (rootView != null && wm != null) {
            try {
                wm.removeViewImmediate(rootView);
            } catch (Exception ignored) {
                try {
                    wm.removeView(rootView);
                } catch (Exception ignored2) {
                }
            }
        }
        rootView = null;
        textureView = null;
        freezeCoverView = null;
        controlsOverlay = null;
        if (bubbleView != null) {
            bubbleView.stopGlow();
        }
        bubbleView = null;
        if (circleBubbleView != null) {
            circleBubbleView.stopGlow();
        }
        circleBubbleView = null;
        islandStepTv = null;
        islandAppTv = null;
        rootBg = null;
        resizeHandle = null;
        resizeCornerVisual = null;
        isBubbleMode = false;
        isCircleBubbleStyle = false;
        isHiddenMode = false;
        blackFrameStartMs = 0L;
        lastBlackRecoverMs = 0L;
        lastGoodFrameMs = 0L;
        currentIslandClient = "";
        if (lastGoodFrame != null && !lastGoodFrame.isRecycled()) {
            lastGoodFrame.recycle();
        }
        lastGoodFrame = null;
        if (vdSurface != null) {
            try {
                vdSurface.release();
            } catch (Exception ignored) {
            }
            vdSurface = null;
        }
        lp = null;
        if (destroyVd) {
            final long destroyGen = vdLifecycleGen.get();
            closeHeadlessReader();
            ShizukuBridge.invalidateVirtualDisplayCache();
            if (appCtx != null) {
                exec.execute(() -> {
                    if (vdLifecycleGen.get() != destroyGen) {
                        return;
                    }
                    ShizukuBridge.destroyVirtualDisplay(appCtx);
                });
            }
        }
    }

    private static void openOverlayOnMain(Context appCtx, String launchPkg, boolean desktopMode, Boolean showWindowOverride, final long openGen) {
        lastOpenStage = "open_overlay_main";
        dismissReturnPipPillOnMain();
        boolean wantVisible = showWindowOverride != null ? showWindowOverride : ShizukuBridge.isVdShowWindow(appCtx);
        appContextRef = appCtx;
        if (rootView != null) {
            if (curDesktop == desktopMode && isVirtualDisplayAlive(appCtx)) {
                applyHiddenStateOnMain(appCtx, !wantVisible);
                if (launchPkg != null && !launchPkg.isEmpty()) {
                    exec.execute(() -> ShizukuBridge.launchOnVirtualDisplay(appCtx, launchPkg, ""));
                }
                return;
            }
            android.os.IBinder curBinder = ShizukuBridge.getRemoteBinder();
            boolean sameLiveBinder = ownerBinder != null && curBinder != null && ownerBinder == curBinder && curBinder.pingBinder();
            removeOverlayOnMain(appCtx, sameLiveBinder);
        }

        wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;

        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        screenW = Math.min(dm.widthPixels, dm.heightPixels);
        screenH = Math.max(dm.widthPixels, dm.heightPixels);
        density = dm.density > 0 ? dm.density : 3.0f;

        curDesktop = desktopMode;
        if (desktopMode) {
            vdWidth = 1920;
            vdHeight = 1080;
            vdDpi = 240;
        } else {
            vdWidth = screenW > 0 ? screenW : 1440;
            vdHeight = screenH > 0 ? screenH : 3120;
            vdDpi = Math.max(160, dm.densityDpi);
        }

        String prefPrefix = desktopMode ? "ov_desk_" : "ov_phone_";
        SharedPreferences sp = appCtx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE);
        int defaultW = desktopMode ? Math.round(screenW * 0.72f) : Math.round(screenW * 0.44f);
        int initW = clampWidth(sp.getInt(prefPrefix + "w", defaultW));
        int initH = computeHeightForWidth(initW);
        int defaultX = Math.max(0, screenW - initW - dp(12));
        int defaultY = dp(88);
        int initX = clampX(sp.getInt(prefPrefix + "x", defaultX), initW);
        int initY = clampY(sp.getInt(prefPrefix + "y", defaultY), initH);

        int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        lp = new WindowManager.LayoutParams(
                initW,
                initH,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = initX;
        lp.y = initY;

        final float cornerRadius = dp(16);
        isBubbleMode = !wantVisible;
        isCircleBubbleStyle = isBubbleMode && ShizukuBridge.VD_WIN_BUBBLE.equals(ShizukuBridge.getVdWindowMode(appCtx));
        isHiddenMode = !wantVisible;
        savedPipW = initW;
        savedPipH = initH;
        savedPipX = initX;
        savedPipY = initY;
        if (isBubbleMode) {
            if (isCircleBubbleStyle) {
                int cSize = dp(52);
                lp.width = cSize;
                lp.height = cSize;
                if (savedCircleX >= 0 && savedCircleY >= 0) {
                    lp.x = clampX(savedCircleX, cSize);
                    lp.y = clampY(savedCircleY, cSize);
                } else {
                    lp.x = Math.max(0, screenW - cSize - dp(10));
                    lp.y = clampY(initY, cSize);
                }
            } else {
                int pillW = Math.min(dp(216), Math.max(dp(150), screenW - dp(24)));
                int pillH = dp(36);
                lp.width = pillW;
                lp.height = pillH;
                if (savedBubbleX >= 0 && savedBubbleY >= 0) {
                    lp.x = clampX(savedBubbleX, pillW);
                    lp.y = clampY(savedBubbleY, pillH);
                } else {
                    lp.x = Math.max(0, (screenW - pillW) / 2);
                    lp.y = clampY(dp(30), pillH);
                }
            }
        }
        rootView = new FrameLayout(appCtx);
        rootBg = new GradientDrawable();
        rootBg.setColor(0xFF141414);
        rootBg.setCornerRadius(cornerRadius);
        rootBg.setStroke(dp(1), 0x88FFFFFF);
        rootView.setBackground(rootBg);
        rootView.setClipToOutline(true);
        ViewOutlineProvider roundOutline = new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                if (isBubbleMode) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
                } else {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
                }
            }
        };
        rootView.setOutlineProvider(roundOutline);
        rootView.setElevation(dp(10));

        textureView = new TextureView(appCtx);
        textureView.setClipToOutline(true);
        textureView.setOutlineProvider(roundOutline);
        FrameLayout.LayoutParams svLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        rootView.addView(textureView, svLp);

        freezeCoverView = new ImageView(appCtx);
        freezeCoverView.setScaleType(ImageView.ScaleType.FIT_XY);
        freezeCoverView.setVisibility(View.GONE);
        rootView.addView(freezeCoverView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Native Android PiP-style translucent scrim overlay with 3 clean top icons
        controlsOverlay = new FrameLayout(appCtx);
        controlsOverlay.setBackgroundColor(0x4D000000);
        controlsOverlay.setAlpha(0f);
        controlsOverlay.setVisibility(View.GONE);
        rootView.addView(controlsOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Top bar: 3 official Material PiP icons aligned on the exact same horizontal centerline & visual scale
        LinearLayout topBar = new LinearLayout(appCtx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(6), dp(6), dp(6), 0);

        // Left: Close (path spans 14/24 -> 5dp pad => ~15.2dp visual)
        ImageView btnClose = makePipIconButton(appCtx, R.drawable.ic_pip_close, dp(5));
        btnClose.setOnClickListener(v -> removeOverlayOnMain(appCtx, true));
        topBar.addView(btnClose, new LinearLayout.LayoutParams(dp(36), dp(36)));

        // Left-inner: Minimize to floating bubble
        ImageView btnMinimize = makePipIconButton(appCtx, R.drawable.ic_pip_minimize, dp(7));
        btnMinimize.setOnClickListener(v -> enterBubbleMode(appCtx));
        LinearLayout.LayoutParams minLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        minLp.leftMargin = dp(2);
        topBar.addView(btnMinimize, minLp);

        // Flexible spacer
        View spacer = new View(appCtx);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, dp(1), 1f));

        // Right-inner: Settings (path spans 19.2/24 -> 8dp pad => ~16dp visual)
        ImageView btnSettings = makePipIconButton(appCtx, R.drawable.ic_pip_settings, dp(8));
        btnSettings.setOnClickListener(v -> {
            Intent i = new Intent(appCtx, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(i);
            hideControlsRunnable.run();
        });
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        setLp.rightMargin = dp(2);
        topBar.addView(btnSettings, setLp);

        // Right-outer: Fullscreen/Expand (path spans 18/24 -> 8dp pad => ~15dp visual)
        ImageView btnFull = makePipIconButton(appCtx, R.drawable.ic_pip_fullscreen, dp(8));
        btnFull.setOnClickListener(v -> {
            exec.execute(() -> {
                String livePkg = "";
                try {
                    McpAccessibilityService a11y = McpAccessibilityService.getInstance();
                    if (a11y != null) {
                        String fg = a11y.getForegroundPackage();
                        if (fg != null && !fg.isEmpty() && !appCtx.getPackageName().equals(fg)) {
                            livePkg = fg;
                        }
                    }
                } catch (Throwable ignored) {
                }
                if (livePkg.isEmpty()) {
                    livePkg = ShizukuBridge.getActiveVdPackage();
                }
                final boolean wasDesktop = curDesktop;
                String moveRes = ShizukuBridge.moveToMainDisplay(appCtx, livePkg, true);
                String movedPkg = livePkg;
                try {
                    JSONObject mo = new JSONObject(moveRes);
                    String tc = mo.optString("top_component", "");
                    int slash = tc.indexOf('/');
                    if (slash > 0) {
                        movedPkg = tc.substring(0, slash);
                    }
                } catch (Throwable ignored) {
                }
                final String finalMovedPkg = movedPkg;
                mainHandler.post(() -> {
                    Toast.makeText(appCtx, R.string.vdo_move_fullscreen, Toast.LENGTH_SHORT).show();
                    removeOverlayOnMain(appCtx, false);
                    showReturnPipPillOnMain(appCtx, finalMovedPkg, wasDesktop);
                });
            });
        });
        topBar.addView(btnFull, new LinearLayout.LayoutParams(dp(36), dp(36)));

        controlsOverlay.addView(topBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP));

        // Bottom-right subtle corner bracket indicator (only visible inside controlsOverlay)
        resizeCornerVisual = makeNativeIconBtn(appCtx, dp(28), false, (c, w, h, p) -> {
            float pad = w * 0.25f;
            float r = w * 0.22f;
            c.drawLine(w - pad, h * 0.35f, w - pad, h - pad - r, p);
            c.drawLine(w * 0.35f, h - pad, w - pad - r, h - pad, p);
            c.drawLine(w - pad, h - pad - r, w - pad - r, h - pad, p);
        });
        FrameLayout.LayoutParams rcvLp = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM | Gravity.END);
        rcvLp.rightMargin = dp(4);
        rcvLp.bottomMargin = dp(4);
        controlsOverlay.addView(resizeCornerVisual, rcvLp);

        // Invisible bottom-right 1-finger resize touch target (always active, zero visual clutter)
        resizeHandle = new View(appCtx);
        FrameLayout.LayoutParams rhLp = new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.BOTTOM | Gravity.END);
        rootView.addView(resizeHandle, rhLp);

        // Dynamic Island floating pill view (shown when minimized/bubble, keeps VirtualDisplay alive underneath)
        bubbleView = new DynamicIslandPillView(appCtx);
        LinearLayout pillRow = new LinearLayout(appCtx);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        pillRow.setGravity(Gravity.CENTER_VERTICAL);
        pillRow.setPadding(dp(12), dp(4), dp(12), dp(4));

        islandStepTv = new TextView(appCtx);
        islandStepTv.setText((currentIslandStep == null || currentIslandStep.isEmpty()) ? AppLanguage.wrap(appCtx).getString(R.string.vd_island_idle) : currentIslandStep);
        islandStepTv.setTextColor(0xFFF1F5F9);
        islandStepTv.setTextSize(11f);
        islandStepTv.setSingleLine(true);
        islandStepTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams stepLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stepLp.rightMargin = dp(8);
        pillRow.addView(islandStepTv, stepLp);

        islandAppTv = new TextView(appCtx);
        islandAppTv.setText(currentIslandApp);
        islandAppTv.setTextColor(0xFF93C5FD);
        islandAppTv.setTextSize(11f);
        islandAppTv.setSingleLine(true);
        islandAppTv.setEllipsize(TextUtils.TruncateAt.END);
        islandAppTv.setGravity(Gravity.END);
        islandAppTv.setMaxWidth(dp(84));
        LinearLayout.LayoutParams appLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pillRow.addView(islandAppTv, appLp);

        bubbleView.addView(pillRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        bubbleView.setVisibility(View.GONE);
        rootView.addView(bubbleView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Circular Neon Ring floating bubble view (Design A)
        circleBubbleView = new CircularNeonBubbleView(appCtx);
        circleBubbleView.setVisibility(View.GONE);
        rootView.addView(circleBubbleView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        attachGestures(appCtx, prefPrefix);

        firstNonBlackRevealed = false;
        textureView.setAlpha(0f);
        mainHandler.postDelayed(() -> {
            if (textureView != null && !firstNonBlackRevealed) {
                firstNonBlackRevealed = true;
                if (!isBubbleMode) {
                    textureView.setAlpha(1f);
                }
            }
        }, 300L);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
                lastOpenStage = "surface_available";
                surfaceTexture.setDefaultBufferSize(vdWidth, vdHeight);
                final Surface targetSurface = new Surface(surfaceTexture);
                vdSurface = targetSurface;
                exec.execute(() -> {
                    if (vdLifecycleGen.get() != openGen) {
                        return;
                    }
                    lastOpenStage = "overlay_create_vd";
                    String res = ShizukuBridge.createVirtualDisplay(appCtx, vdWidth, vdHeight, vdDpi, targetSurface);
                    lastOpenStage = "overlay_create_vd_done";
                    try {
                        JSONObject obj = new JSONObject(res);
                        boolean ok = obj.optBoolean("ok", false);
                        if (ok) {
                            ownerBinder = ShizukuBridge.getRemoteBinder();
                            if (obj.optBoolean("reused", false)) {
                                mainHandler.post(() -> scheduleBlackCheckOnMain(appCtx, 1200L));
                            }
                            int createdId = obj.optInt("display_id", ShizukuBridge.getVirtualDisplayId());
                            if (launchPkg != null && !launchPkg.isEmpty()) {
                                ShizukuBridge.launchOnVirtualDisplay(appCtx, launchPkg, "");
                            } else if (createdId > 0) {
                                String curPkg = ShizukuBridge.getActiveVdPackage();
                                if (curPkg != null && !curPkg.isEmpty()) {
                                    VdDriftWatchdog.getInstance().start(appCtx, createdId, curPkg);
                                }
                            }
                        } else {
                            String rawErr = obj.optString("error", "").trim();
                            final String err = rawErr.isEmpty() ? appCtx.getString(R.string.vdo_create_failed) : rawErr;
                            mainHandler.post(() -> {
                                Toast.makeText(appCtx, err, Toast.LENGTH_LONG).show();
                                removeOverlayOnMain(appCtx, false);
                            });
                        }
                    } catch (Exception e) {
                        ShizukuBridge.setLastVdFailureReason("overlay createVirtualDisplay parse error: " + e + " raw=" + res);
                        mainHandler.post(() -> removeOverlayOnMain(appCtx, false));
                    }
                });
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                surface.setDefaultBufferSize(vdWidth, vdHeight);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                if (vdSurface != null) {
                    try {
                        vdSurface.release();
                    } catch (Exception ignored) {
                    }
                    vdSurface = null;
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {
                if (textureView == null || !textureView.isAvailable()) return;
                try {
                    Bitmap sample = textureView.getBitmap(64, 64);
                    if (sample == null) return;
                    boolean nonBlack = isNonBlackBitmap(sample);
                    sample.recycle();
                    long now = SystemClock.uptimeMillis();
                    if (nonBlack) {
                        if (!firstNonBlackRevealed) {
                            firstNonBlackRevealed = true;
                            if (!isBubbleMode) {
                                textureView.setAlpha(1f);
                            }
                        }
                        blackFrameStartMs = 0L;
                        if (freezeCoverView != null && freezeCoverView.getVisibility() == View.VISIBLE) {
                            freezeCoverView.setVisibility(View.GONE);
                        }
                        if (!isBubbleMode && (lastGoodFrame == null || now - lastGoodFrameMs >= 250L)) {
                            int capW = Math.max(64, Math.min(360, vdWidth));
                            int capH = Math.max(64, Math.min(640, vdHeight));
                            Bitmap good = textureView.getBitmap(capW, capH);
                            if (good != null) {
                                Bitmap old = lastGoodFrame;
                                lastGoodFrame = good;
                                lastGoodFrameMs = now;
                                if (old != null && !old.isRecycled()) {
                                    old.recycle();
                                }
                            }
                        }
                    } else if (firstNonBlackRevealed && !isBubbleMode) {
                        if (blackFrameStartMs == 0L) {
                            blackFrameStartMs = now;
                        }
                        if (now - blackFrameStartMs < BLACK_FREEZE_MAX_MS
                                && lastGoodFrame != null && !lastGoodFrame.isRecycled()
                                && freezeCoverView != null) {
                            freezeCoverView.setImageBitmap(lastGoodFrame);
                            if (freezeCoverView.getVisibility() != View.VISIBLE) {
                                freezeCoverView.setVisibility(View.VISIBLE);
                            }
                        } else if (freezeCoverView != null && freezeCoverView.getVisibility() == View.VISIBLE) {
                            freezeCoverView.setVisibility(View.GONE);
                        }
                        if (now - blackFrameStartMs >= BLACK_RECOVER_DELAY_MS
                                && now - lastBlackRecoverMs >= BLACK_RECOVER_COOLDOWN_MS) {
                            maybeRecoverBlackSurfaceOnMain(appCtx, false);
                        }
                    }
                } catch (Throwable ignored) {
                    if (!firstNonBlackRevealed) {
                        firstNonBlackRevealed = true;
                        if (!isBubbleMode) {
                            textureView.setAlpha(1f);
                        }
                    }
                    if (freezeCoverView != null) {
                        freezeCoverView.setVisibility(View.GONE);
                    }
                }
            }
        });

        try {
            if (isBubbleMode) {
                if (textureView != null) textureView.setAlpha(0.02f);
                if (freezeCoverView != null) freezeCoverView.setVisibility(View.GONE);
                if (controlsOverlay != null) controlsOverlay.setVisibility(View.GONE);
                if (resizeHandle != null) resizeHandle.setVisibility(View.GONE);
                if (isCircleBubbleStyle) {
                    if (bubbleView != null) {
                        bubbleView.stopGlow();
                        bubbleView.setVisibility(View.GONE);
                    }
                    if (circleBubbleView != null) {
                        circleBubbleView.setVisibility(View.VISIBLE);
                        circleBubbleView.startGlow();
                    }
                    if (rootBg != null) {
                        rootBg.setCornerRadius(dp(52) / 2f);
                        rootBg.setColor(Color.TRANSPARENT);
                        rootBg.setStroke(0, Color.TRANSPARENT);
                    }
                } else {
                    int pillH = dp(36);
                    if (circleBubbleView != null) {
                        circleBubbleView.stopGlow();
                        circleBubbleView.setVisibility(View.GONE);
                    }
                    if (bubbleView != null) {
                        bubbleView.setVisibility(View.VISIBLE);
                        bubbleView.startGlow();
                    }
                    if (rootBg != null) {
                        rootBg.setCornerRadius(pillH / 2f);
                        rootBg.setColor(Color.TRANSPARENT);
                        rootBg.setStroke(0, Color.TRANSPARENT);
                    }
                }
            }
            wm.addView(rootView, lp);
            registerScreenWakeReceiver(appCtx);
            if (!isBubbleMode) {
                showControlsTemporarily();
            }
            final FrameLayout addedRoot = rootView;
            mainHandler.postDelayed(() -> {
                if (rootView == addedRoot && vdSurface == null && ShizukuBridge.getVirtualDisplayId() <= 0) {
                    android.util.Log.w("A11yMCP-VD", "TextureView surface timeout (1200ms); falling back to headless VD");
                    removeOverlayOnMain(appCtx, false);
                    openHeadless(appCtx, launchPkg, desktopMode);
                }
            }, 1200L);
        } catch (Exception e) {
            ShizukuBridge.setLastVdFailureReason("overlay wm.addView failed: " + e);
            removeOverlayOnMain(appCtx, false);
            openHeadless(appCtx, launchPkg, desktopMode);
        }
    }

    private static void attachGestures(Context appCtx, String prefPrefix) {
        // 1. Pinch-to-zoom (2 fingers) + Drag-to-move (1 finger) + Tap-to-show-controls
        final boolean[] isScaling = new boolean[] { false };
        final ScaleGestureDetector scaleDetector = new ScaleGestureDetector(
                appCtx,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    private int startW;
                    private int startX;
                    private int startY;

                    @Override
                    public boolean onScaleBegin(ScaleGestureDetector detector) {
                        isScaling[0] = true;
                        startW = lp != null ? lp.width : 0;
                        startX = lp != null ? lp.x : 0;
                        startY = lp != null ? lp.y : 0;
                        return true;
                    }

                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        if (lp == null || rootView == null || wm == null) return false;
                        int newW = clampWidth(Math.round(lp.width * detector.getScaleFactor()));
                        int newH = computeHeightForWidth(newW);
                        int centerX = lp.x + lp.width / 2;
                        int centerY = lp.y + lp.height / 2;
                        lp.width = newW;
                        lp.height = newH;
                        lp.x = clampX(centerX - newW / 2, newW);
                        lp.y = clampY(centerY - newH / 2, newH);
                        wm.updateViewLayout(rootView, lp);
                        return true;
                    }

                    @Override
                    public void onScaleEnd(ScaleGestureDetector detector) {
                        saveBounds(appCtx, prefPrefix);
                    }
                });

        rootView.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (lp == null || wm == null || rootView == null) return false;
                if (!isBubbleMode) {
                    scaleDetector.onTouchEvent(ev);
                    if (ev.getPointerCount() > 1 || scaleDetector.isInProgress()) {
                        moved = true;
                        return true;
                    }
                }
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        isScaling[0] = false;
                        moved = false;
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (isScaling[0]) return true;
                        float dx = ev.getRawX() - downRawX;
                        float dy = ev.getRawY() - downRawY;
                        if (Math.abs(dx) > dp(4) || Math.abs(dy) > dp(4)) {
                            moved = true;
                        }
                        if (moved) {
                            lp.x = clampX(Math.round(startX + dx), lp.width);
                            lp.y = clampY(Math.round(startY + dy), lp.height);
                            wm.updateViewLayout(rootView, lp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved && !isScaling[0]) {
                            if (isBubbleMode) {
                                exitBubbleMode(appCtx);
                            } else {
                                toggleControls();
                            }
                        } else {
                            if (isBubbleMode) {
                                if (isCircleBubbleStyle) {
                                    savedCircleX = lp.x;
                                    savedCircleY = lp.y;
                                } else {
                                    savedBubbleX = lp.x;
                                    savedBubbleY = lp.y;
                                }
                            } else {
                                saveBounds(appCtx, prefPrefix);
                            }
                        }
                        isScaling[0] = false;
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        isScaling[0] = false;
                        return true;
                }
                return false;
            }
        });

        // 2. Corner 1-finger drag resize handle
        resizeHandle.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startW, startH;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (lp == null || wm == null || rootView == null) return false;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startW = lp.width;
                        startH = lp.height;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downRawX;
                        float dy = ev.getRawY() - downRawY;
                        int candFromX = Math.round(startW + dx);
                        int candFromY = Math.round((startH + dy) * (vdWidth / (float) vdHeight));
                        int newW = clampWidth(Math.abs(dx) >= Math.abs(dy) ? candFromX : candFromY);
                        int newH = computeHeightForWidth(newW);
                        lp.width = newW;
                        lp.height = newH;
                        lp.x = clampX(lp.x, newW);
                        lp.y = clampY(lp.y, newH);
                        wm.updateViewLayout(rootView, lp);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        saveBounds(appCtx, prefPrefix);
                        return true;
                }
                return false;
            }
        });
    }

    private static void enterBubbleMode(Context appCtx) {
        boolean wantCircle = appCtx != null && ShizukuBridge.VD_WIN_BUBBLE.equals(ShizukuBridge.getVdWindowMode(appCtx));
        enterMinimizedMode(appCtx, wantCircle);
    }

    private static void enterMinimizedMode(Context appCtx, boolean circleStyle) {
        if (lp == null || wm == null || rootView == null) return;
        if (isBubbleMode && isCircleBubbleStyle == circleStyle) return;
        mainHandler.removeCallbacks(hideControlsRunnable);
        isHiddenMode = true;
        if (!isBubbleMode) {
            savedPipX = lp.x;
            savedPipY = lp.y;
            savedPipW = lp.width;
            savedPipH = lp.height;
        } else {
            if (isCircleBubbleStyle) {
                savedCircleX = lp.x;
                savedCircleY = lp.y;
            } else {
                savedBubbleX = lp.x;
                savedBubbleY = lp.y;
            }
        }
        isBubbleMode = true;
        isCircleBubbleStyle = circleStyle;

        if (controlsOverlay != null) {
            controlsOverlay.animate().cancel();
            controlsOverlay.setAlpha(0f);
            controlsOverlay.setVisibility(View.GONE);
        }
        if (resizeHandle != null) {
            resizeHandle.setVisibility(View.GONE);
        }
        if (freezeCoverView != null) {
            freezeCoverView.setVisibility(View.GONE);
        }
        if (textureView != null) {
            textureView.setAlpha(0.02f);
        }
        if (circleStyle) {
            if (bubbleView != null) {
                bubbleView.stopGlow();
                bubbleView.setVisibility(View.GONE);
            }
            if (circleBubbleView != null) {
                circleBubbleView.setVisibility(View.VISIBLE);
                circleBubbleView.startGlow();
            }
            int size = dp(52);
            if (rootBg != null) {
                rootBg.setCornerRadius(size / 2f);
                rootBg.setColor(Color.TRANSPARENT);
                rootBg.setStroke(0, Color.TRANSPARENT);
            }
            lp.width = size;
            lp.height = size;
            if (savedCircleX >= 0 && savedCircleY >= 0) {
                lp.x = clampX(savedCircleX, size);
                lp.y = clampY(savedCircleY, size);
            } else {
                boolean snapLeft = (savedPipX + savedPipW / 2) < (screenW / 2);
                lp.x = snapLeft ? dp(10) : Math.max(0, screenW - size - dp(10));
                lp.y = clampY(savedPipY > 0 ? savedPipY : dp(88), size);
            }
        } else {
            if (circleBubbleView != null) {
                circleBubbleView.stopGlow();
                circleBubbleView.setVisibility(View.GONE);
            }
            if (bubbleView != null) {
                bubbleView.setVisibility(View.VISIBLE);
                bubbleView.startGlow();
            }
            int pillW = Math.min(dp(216), Math.max(dp(150), screenW - dp(24)));
            int pillH = dp(36);
            if (rootBg != null) {
                rootBg.setCornerRadius(pillH / 2f);
                rootBg.setColor(Color.TRANSPARENT);
                rootBg.setStroke(0, Color.TRANSPARENT);
            }
            lp.width = pillW;
            lp.height = pillH;
            if (savedBubbleX >= 0 && savedBubbleY >= 0) {
                lp.x = clampX(savedBubbleX, pillW);
                lp.y = clampY(savedBubbleY, pillH);
            } else {
                lp.x = Math.max(0, (screenW - pillW) / 2);
                lp.y = clampY(dp(30), pillH);
            }
        }
        rootView.invalidateOutline();
        wm.updateViewLayout(rootView, lp);
    }

    private static void exitBubbleMode(Context appCtx) {
        if (!isBubbleMode || lp == null || wm == null || rootView == null) return;
        if (isCircleBubbleStyle) {
            savedCircleX = lp.x;
            savedCircleY = lp.y;
        } else {
            savedBubbleX = lp.x;
            savedBubbleY = lp.y;
        }
        isBubbleMode = false;
        isCircleBubbleStyle = false;
        isHiddenMode = false;

        if (bubbleView != null) {
            bubbleView.stopGlow();
            bubbleView.setVisibility(View.GONE);
        }
        if (circleBubbleView != null) {
            circleBubbleView.stopGlow();
            circleBubbleView.setVisibility(View.GONE);
        }
        if (textureView != null) {
            textureView.setAlpha(1f);
        }
        if (resizeHandle != null) {
            resizeHandle.setVisibility(View.VISIBLE);
        }
        if (rootBg != null) {
            rootBg.setColor(0xFF141414);
            rootBg.setCornerRadius(dp(16));
            rootBg.setStroke(dp(1), 0x88FFFFFF);
        }
        int restoreW = savedPipW > 0 ? clampWidth(savedPipW) : clampWidth(Math.round(screenW * 0.44f));
        int restoreH = savedPipH > 0 ? savedPipH : computeHeightForWidth(restoreW);
        lp.width = restoreW;
        lp.height = restoreH;
        lp.x = clampX(savedPipX, restoreW);
        lp.y = clampY(savedPipY, restoreH);
        rootView.invalidateOutline();
        wm.updateViewLayout(rootView, lp);
        showControlsTemporarily();
        scheduleBlackCheckOnMain(appCtx, 350L);
    }

    private static void toggleControls() {
        if (controlsOverlay == null) return;
        if (controlsOverlay.getVisibility() == View.VISIBLE && controlsOverlay.getAlpha() > 0.5f) {
            mainHandler.removeCallbacks(hideControlsRunnable);
            hideControlsRunnable.run();
        } else {
            showControlsTemporarily();
        }
    }

    private static void showControlsTemporarily() {
        if (controlsOverlay == null) return;
        controlsOverlay.animate().cancel();
        controlsOverlay.setVisibility(View.VISIBLE);
        controlsOverlay.animate().alpha(1f).setDuration(150L).start();
        mainHandler.removeCallbacks(hideControlsRunnable);
        mainHandler.postDelayed(hideControlsRunnable, 2800L);
    }

    private static ImageView makePipIconButton(Context ctx, int resId, int padPx) {
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(resId);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setPadding(padPx, padPx, padPx, padPx);
        iv.setClickable(true);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        iv.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), null, mask));
        return iv;
    }

    private interface IconDrawer {
        void draw(Canvas canvas, float w, float h, Paint paint);
    }

    private static View makeNativeIconBtn(Context ctx, int sizePx, boolean circleBg, IconDrawer drawer) {
        View v = new View(ctx) {
            private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                strokePaint.setColor(Color.WHITE);
                strokePaint.setStyle(Paint.Style.STROKE);
                strokePaint.setStrokeWidth(Math.max(2f, density * 2.1f));
                strokePaint.setStrokeCap(Paint.Cap.ROUND);
                strokePaint.setStrokeJoin(Paint.Join.ROUND);
                bgPaint.setColor(0x66000000);
                bgPaint.setStyle(Paint.Style.FILL);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth();
                float h = getHeight();
                if (circleBg) {
                    canvas.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, bgPaint);
                }
                drawer.draw(canvas, w, h, strokePaint);
            }
        };
        v.setClickable(true);
        return v;
    }

    private static int clampWidth(int w) {
        int minW = dp(140);
        int maxWByScreen = Math.max(minW, screenW - dp(12));
        int maxHByScreen = Math.max(dp(120), screenH - dp(80));
        int maxWByHeight = Math.round(maxHByScreen * (vdWidth / (float) vdHeight));
        int maxW = Math.max(minW, Math.min(maxWByScreen, maxWByHeight));
        return Math.max(minW, Math.min(maxW, w));
    }

    private static int computeHeightForWidth(int w) {
        return Math.max(dp(84), Math.round(w * (vdHeight / (float) vdWidth)));
    }

    private static int clampX(int x, int w) {
        return Math.max(0, Math.min(Math.max(0, screenW - w), x));
    }

    private static int clampY(int y, int h) {
        int minTop = dp(24);
        int maxTop = Math.max(minTop, screenH - h - dp(24));
        return Math.max(minTop, Math.min(maxTop, y));
    }

    private static void saveBounds(Context appCtx, String prefPrefix) {
        if (lp == null) return;
        appCtx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(prefPrefix + "x", lp.x)
                .putInt(prefPrefix + "y", lp.y)
                .putInt(prefPrefix + "w", lp.width)
                .apply();
    }

    private static int dp(int v) {
        return Math.round(v * density);
    }

    /** Updates the Dynamic Island pill's left step slot (and refreshes target app name if known). */
    public static void notifyStep(Context rawCtx, String stepLabel) {
        notifyStep(rawCtx, stepLabel, null);
    }

    /** Updates the Dynamic Island pill with optional client name + step label and target app name. */
    public static void notifyStep(Context rawCtx, String stepLabel, String clientName) {
        if (stepLabel != null && !stepLabel.trim().isEmpty()) {
            currentIslandStep = stepLabel.trim();
        }
        if (clientName != null && !clientName.trim().isEmpty()) {
            String formatted = OtpAuthManager.formatFriendlyClientName(clientName);
            if (!"MCP Client".equals(formatted)) {
                currentIslandClient = formatted;
            }
        }
        if (rawCtx != null) {
            try {
                McpAccessibilityService svc = McpAccessibilityService.getInstance();
                if (svc != null) {
                    String pkg = svc.getForegroundPackage();
                    if (pkg != null && !pkg.isEmpty()) {
                        currentIslandApp = resolveAppLabel(rawCtx, pkg);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        final String leftText = currentIslandClient.isEmpty()
                ? currentIslandStep
                : (currentIslandClient + " · " + currentIslandStep);
        mainHandler.post(() -> {
            if (islandStepTv != null) {
                islandStepTv.setText(leftText);
            }
            if (islandAppTv != null) {
                islandAppTv.setText(currentIslandApp);
            }
            if (circleBubbleView != null && circleBubbleView.getVisibility() == View.VISIBLE) {
                circleBubbleView.triggerCommandPulse();
            }
        });
    }

    /** Updates the Dynamic Island pill's right target app slot directly. */
    public static void notifyTargetApp(Context rawCtx, String packageOrLabel) {
        if (packageOrLabel == null || packageOrLabel.trim().isEmpty()) return;
        currentIslandApp = rawCtx != null
                ? resolveAppLabel(rawCtx, packageOrLabel.trim())
                : packageOrLabel.trim();
        mainHandler.post(() -> {
            if (islandAppTv != null) {
                islandAppTv.setText(currentIslandApp);
            }
        });
    }

    /** Flashes the Dynamic Island pill border 3 times and shows completion state. */
    public static void notifyCompleted() {
        Context cRef = appContextRef;
        currentIslandStep = cRef != null ? AppLanguage.wrap(cRef).getString(R.string.vd_island_done) : "Done";
        mainHandler.post(() -> {
            if (islandStepTv != null) {
                islandStepTv.setText(currentIslandStep);
            }
            if (bubbleView != null) {
                bubbleView.triggerCompletionFlash();
            }
            if (circleBubbleView != null) {
                circleBubbleView.triggerCompletionFlash();
            }
        });
    }

    private static String resolveAppLabel(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "VD";
        if (!pkg.contains(".")) return pkg;
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (label != null && label.length() > 0) {
                return label.toString();
            }
        } catch (Throwable ignored) {
        }
        int lastDot = pkg.lastIndexOf('.');
        return lastDot >= 0 && lastDot + 1 < pkg.length() ? pkg.substring(lastDot + 1) : pkg;
    }

    /** Dynamic Island pill with dark translucent body, 2dp rotating Gemini border, and 3x flash pulse. */
    private static final class DynamicIslandPillView extends FrameLayout {
        private static final int[] GEMINI_COLORS = new int[] {
                0xFF4285F4, 0xFF9B72CB, 0xFFD96570, 0xFFFBBC05, 0xFF34A853, 0xFF4285F4
        };
        private static final float[] GEMINI_POS = new float[] {
                0f, 0.2f, 0.4f, 0.6f, 0.8f, 1f
        };

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint flashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Matrix shaderMatrix = new Matrix();
        private SweepGradient sweepGradient;
        private ValueAnimator glowAnimator;
        private float angleDeg = 0f;
        private float flashAlpha = 0f;

        DynamicIslandPillView(Context context) {
            super(context);
            setWillNotDraw(false);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0xEB101218);

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(2));

            flashPaint.setStyle(Paint.Style.STROKE);
            flashPaint.setStrokeWidth(dp(3));
            flashPaint.setColor(Color.WHITE);
        }

        void startGlow() {
            if (glowAnimator != null && glowAnimator.isRunning()) return;
            glowAnimator = ValueAnimator.ofFloat(0f, 360f);
            glowAnimator.setDuration(1800L);
            glowAnimator.setRepeatCount(ValueAnimator.INFINITE);
            glowAnimator.setInterpolator(new LinearInterpolator());
            glowAnimator.addUpdateListener(anim -> {
                angleDeg = (float) anim.getAnimatedValue();
                invalidate();
            });
            glowAnimator.start();
        }

        void stopGlow() {
            if (glowAnimator != null) {
                glowAnimator.cancel();
                glowAnimator = null;
            }
        }

        void triggerCompletionFlash() {
            ValueAnimator flashAnim = ValueAnimator.ofFloat(0f, 1f, 0f, 1f, 0f, 1f, 0f);
            flashAnim.setDuration(750L);
            flashAnim.addUpdateListener(anim -> {
                flashAlpha = (float) anim.getAnimatedValue();
                invalidate();
            });
            flashAnim.start();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0) {
                sweepGradient = new SweepGradient(w / 2f, h / 2f, GEMINI_COLORS, GEMINI_POS);
                borderPaint.setShader(sweepGradient);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                super.onDraw(canvas);
                return;
            }
            float halfStroke = borderPaint.getStrokeWidth() / 2f;
            float radius = h / 2f;
            rect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke);
            canvas.drawRoundRect(rect, radius, radius, fillPaint);

            if (sweepGradient != null) {
                shaderMatrix.setRotate(angleDeg, w / 2f, h / 2f);
                sweepGradient.setLocalMatrix(shaderMatrix);
                canvas.drawRoundRect(rect, radius, radius, borderPaint);
            }
            if (flashAlpha > 0.01f) {
                flashPaint.setAlpha(Math.round(flashAlpha * 230));
                canvas.drawRoundRect(rect, radius, radius, flashPaint);
            }
            super.onDraw(canvas);
        }
    }


    /** Design A: Glass Neon Ring circular floating bubble with rotating cyan-blue ring, active dot, and minimalist phone icon. */
    private static final class CircularNeonBubbleView extends View {
        private static final int[] NEON_COLORS = new int[] {
                0xFF00F0FF, 0xFF38BDF8, 0xFF2563EB, 0xFF4F46E5, 0xFF06B6D4, 0xFF00F0FF
        };
        private static final float[] NEON_POS = new float[] {
                0f, 0.2f, 0.45f, 0.68f, 0.85f, 1f
        };

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint screenPulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint flashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF phoneRect = new RectF();
        private final RectF screenInnerRect = new RectF();
        private final Matrix shaderMatrix = new Matrix();
        private SweepGradient sweepGradient;
        private ValueAnimator glowAnimator;
        private ValueAnimator pulseAnimator;
        private float angleDeg = -45f;
        private float flashAlpha = 0f;
        private float screenPulseAlpha = 0f;

        CircularNeonBubbleView(Context context) {
            super(context);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0xE80F172A);

            innerRimPaint.setStyle(Paint.Style.STROKE);
            innerRimPaint.setStrokeWidth(Math.max(1f, density * 0.8f));
            innerRimPaint.setColor(0x28FFFFFF);

            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(density * 2.2f);
            ringPaint.setStrokeCap(Paint.Cap.ROUND);

            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeWidth(density * 1.7f);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
            iconPaint.setColor(0xF5F8FAFC);

            screenPulsePaint.setStyle(Paint.Style.FILL);
            screenPulsePaint.setColor(0xFF7DD3FC);

            dotGlowPaint.setStyle(Paint.Style.FILL);
            dotGlowPaint.setColor(0x5500F0FF);

            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(0xFF00F0FF);

            flashPaint.setStyle(Paint.Style.STROKE);
            flashPaint.setStrokeWidth(density * 3f);
            flashPaint.setColor(Color.WHITE);
        }

        void startGlow() {
            if (glowAnimator != null && glowAnimator.isRunning()) return;
            glowAnimator = ValueAnimator.ofFloat(0f, 360f);
            glowAnimator.setDuration(2400L);
            glowAnimator.setRepeatCount(ValueAnimator.INFINITE);
            glowAnimator.setInterpolator(new LinearInterpolator());
            glowAnimator.addUpdateListener(anim -> {
                angleDeg = (float) anim.getAnimatedValue();
                invalidate();
            });
            glowAnimator.start();
        }

        void stopGlow() {
            if (glowAnimator != null) {
                glowAnimator.cancel();
                glowAnimator = null;
            }
            if (pulseAnimator != null) {
                pulseAnimator.cancel();
                pulseAnimator = null;
                screenPulseAlpha = 0f;
            }
        }

        void triggerCommandPulse() {
            if (pulseAnimator != null) {
                pulseAnimator.cancel();
            }
            pulseAnimator = ValueAnimator.ofFloat(0f, 1f, 0.2f, 0.85f, 0f);
            pulseAnimator.setDuration(340L);
            pulseAnimator.addUpdateListener(anim -> {
                screenPulseAlpha = (float) anim.getAnimatedValue();
                invalidate();
            });
            pulseAnimator.start();
        }

        void triggerCompletionFlash() {
            ValueAnimator flashAnim = ValueAnimator.ofFloat(0f, 1f, 0f, 1f, 0f, 1f, 0f);
            flashAnim.setDuration(750L);
            flashAnim.addUpdateListener(anim -> {
                flashAlpha = (float) anim.getAnimatedValue();
                invalidate();
            });
            flashAnim.start();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0) {
                sweepGradient = new SweepGradient(w / 2f, h / 2f, NEON_COLORS, NEON_POS);
                ringPaint.setShader(sweepGradient);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f;
            float cy = h / 2f;
            float pad = density * 2.5f;
            float radius = Math.min(cx, cy) - pad;

            // 1. Translucent dark obsidian orb
            canvas.drawCircle(cx, cy, radius, fillPaint);
            canvas.drawCircle(cx, cy, radius - density * 1.6f, innerRimPaint);

            // 2. Rotating cyan-to-blue neon gradient ring
            if (sweepGradient != null) {
                shaderMatrix.setRotate(angleDeg, cx, cy);
                sweepGradient.setLocalMatrix(shaderMatrix);
                canvas.drawCircle(cx, cy, radius, ringPaint);
            }

            // 3. Minimalist white smartphone icon in center (+ subtle screen pulse on command)
            float pw = radius * 0.56f;
            float ph = radius * 0.90f;
            phoneRect.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f);
            float corner = density * 3.2f;
            if (screenPulseAlpha > 0.01f) {
                float inset = density * 1.1f;
                screenInnerRect.set(phoneRect.left + inset, phoneRect.top + inset,
                        phoneRect.right - inset, phoneRect.bottom - inset);
                screenPulsePaint.setAlpha(Math.round(screenPulseAlpha * 165));
                canvas.drawRoundRect(screenInnerRect, Math.max(1f, corner - inset), Math.max(1f, corner - inset), screenPulsePaint);
            }
            canvas.drawRoundRect(phoneRect, corner, corner, iconPaint);
            // Top speaker notch
            float notchW = pw * 0.34f;
            float notchY = phoneRect.top + density * 2.4f;
            canvas.drawLine(cx - notchW / 2f, notchY, cx + notchW / 2f, notchY, iconPaint);
            // Bottom home indicator
            float homeW = pw * 0.38f;
            float homeY = phoneRect.bottom - density * 2.4f;
            canvas.drawLine(cx - homeW / 2f, homeY, cx + homeW / 2f, homeY, iconPaint);

            // 4. Glowing cyan active status dot at top-right on the ring (45 deg)
            double rad = Math.toRadians(-45.0);
            float dotX = cx + (float) (radius * Math.cos(rad));
            float dotY = cy + (float) (radius * Math.sin(rad));
            canvas.drawCircle(dotX, dotY, density * 4.8f, dotGlowPaint);
            canvas.drawCircle(dotX, dotY, density * 2.6f, dotPaint);

            if (flashAlpha > 0.01f) {
                flashPaint.setAlpha(Math.round(flashAlpha * 230));
                canvas.drawCircle(cx, cy, radius, flashPaint);
            }
        }
    }

    private static void dismissReturnPipPillOnMain() {
        if (returnPipPillView != null && wm != null) {
            try {
                wm.removeViewImmediate(returnPipPillView);
            } catch (Throwable ignored) {
                try {
                    wm.removeView(returnPipPillView);
                } catch (Throwable ignored2) {
                }
            }
        }
        returnPipPillView = null;
        returnPipPillLp = null;
    }

    private static boolean isSystemOrLauncherPkg(Context appCtx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (pkg.equals(appCtx.getPackageName())) return true;
        if ("com.android.systemui".equals(pkg) || "android".equals(pkg)) return true;
        String lower = pkg.toLowerCase(java.util.Locale.US);
        return lower.contains("launcher") || lower.contains("trebuchet") || lower.endsWith(".home");
    }

    public static void showReturnToExtraVdPill(Context rawCtx, int targetDisplayId, String label, String movedPkg, int userId) {
        if (rawCtx == null || targetDisplayId <= 0) return;
        final Context appCtx = rawCtx.getApplicationContext();
        mainHandler.post(() -> {
            if (!Settings.canDrawOverlays(appCtx)) return;
            if (wm == null) {
                wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            }
            if (wm == null) return;
            dismissReturnPipPillOnMain();
            lastMovedToMainPkg = movedPkg != null ? movedPkg : "";
            lastMovedWasDesktop = false;
            lastReturnExtraVdId = targetDisplayId;
            lastReturnExtraVdUserId = userId;
            lastReturnExtraVdLabel = label != null ? label : "";
            showReturnPillInternalOnMain(appCtx, appCtx.getString(R.string.vdo_to_extra_vd, targetDisplayId), true);
        });
    }

    public static void dismissReturnExtraVdPillIfMatches(int displayId) {
        mainHandler.post(() -> {
            if (displayId <= 0 || lastReturnExtraVdId == displayId) {
                dismissReturnPipPillOnMain();
                lastReturnExtraVdId = -1;
            }
        });
    }

    private static void showReturnPipPillOnMain(Context appCtx, String movedPkg, boolean wasDesktop) {
        if (appCtx == null || !Settings.canDrawOverlays(appCtx)) return;
        if (wm == null) {
            wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
        }
        if (wm == null) return;
        dismissReturnPipPillOnMain();
        lastMovedToMainPkg = movedPkg != null ? movedPkg : "";
        lastMovedWasDesktop = wasDesktop;
        lastReturnExtraVdId = -1;
        lastReturnExtraVdUserId = -1;
        lastReturnExtraVdLabel = "";
        showReturnPillInternalOnMain(appCtx, appCtx.getString(R.string.vdo_to_pip), false);
    }

    private static void showReturnPillInternalOnMain(Context appCtx, String pillText, boolean isExtraVd) {

        LinearLayout pill = new LinearLayout(appCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(13), dp(7), dp(13), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE8141A24);
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), 0x8838BDF8);
        pill.setBackground(bg);
        pill.setElevation(dp(6));

        TextView tvReturn = new TextView(appCtx);
        tvReturn.setText(pillText);
        tvReturn.setTextColor(Color.WHITE);
        tvReturn.setTextSize(12.5f);
        tvReturn.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        tvReturn.setPadding(dp(2), dp(2), dp(2), dp(2));
        pill.addView(tvReturn);

        int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams plp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        plp.gravity = Gravity.TOP | Gravity.END;
        plp.x = dp(10);
        plp.y = dp(160);

        final int slop = dp(8);
        View.OnTouchListener dragOrTap = new View.OnTouchListener() {
            float downRawX, downRawY;
            int startX, startY;
            boolean moved;
            boolean longPressed;
            final Runnable longPressTask = () -> {
                longPressed = true;
                try {
                    pill.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                } catch (Throwable ignored) {
                }
                dismissReturnPipPillOnMain();
                Toast.makeText(appCtx, R.string.vdo_hide_pip, Toast.LENGTH_SHORT).show();
            };

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startX = plp.x;
                        startY = plp.y;
                        moved = false;
                        longPressed = false;
                        mainHandler.removeCallbacks(longPressTask);
                        mainHandler.postDelayed(longPressTask, 550L);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (longPressed) return true;
                        float dx = ev.getRawX() - downRawX;
                        float dy = ev.getRawY() - downRawY;
                        if (!moved && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                            moved = true;
                            mainHandler.removeCallbacks(longPressTask);
                        }
                        if (moved && returnPipPillView != null && wm != null) {
                            plp.x = Math.max(0, startX - Math.round(dx));
                            plp.y = Math.max(dp(24), startY + Math.round(dy));
                            try {
                                wm.updateViewLayout(returnPipPillView, plp);
                            } catch (Throwable ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        mainHandler.removeCallbacks(longPressTask);
                        if (!moved && !longPressed) {
                            if (isExtraVd && lastReturnExtraVdId > 0) {
                                returnCurrentAppToExtraVd(appCtx);
                            } else {
                                returnCurrentAppToPip(appCtx);
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        mainHandler.removeCallbacks(longPressTask);
                        return true;
                }
                return false;
            }
        };
        tvReturn.setOnTouchListener(dragOrTap);
        pill.setOnTouchListener(dragOrTap);

        try {
            wm.addView(pill, plp);
            returnPipPillView = pill;
            returnPipPillLp = plp;
        } catch (Throwable ignored) {
        }
    }

    private static void returnCurrentAppToExtraVd(Context appCtx) {
        final int targetDid = lastReturnExtraVdId;
        final int targetUid = lastReturnExtraVdUserId;
        final String fallbackPkg = lastMovedToMainPkg;
        lastReturnExtraVdId = -1;
        dismissReturnPipPillOnMain();
        if (targetDid <= 0) return;
        new Thread(() -> {
            String targetPkg = fallbackPkg != null ? fallbackPkg.trim() : "";
            if (targetPkg.isEmpty()) {
                try {
                    McpAccessibilityService svc = McpAccessibilityService.getInstance();
                    if (svc != null) {
                        String fg = svc.getForegroundPackageOnDisplay(android.view.Display.DEFAULT_DISPLAY);
                        if (fg != null && !isSystemOrLauncherPkg(appCtx, fg)) {
                            targetPkg = fg;
                        }
                    }
                } catch (Throwable ignored) {}
            }
            boolean ok = !targetPkg.isEmpty()
                    && ShizukuBridge.pushAppBackToExtraVd(appCtx, targetDid, targetPkg, targetUid);
            final String fPkg = targetPkg;
            mainHandler.post(() -> Toast.makeText(
                    appCtx,
                    ok ? appCtx.getString(R.string.toast_extra_vd_pushed_back, fPkg, targetDid)
                       : appCtx.getString(R.string.toast_extra_vd_action_failed),
                    Toast.LENGTH_SHORT).show());
        }, "return-extra-vd-pill").start();
    }

    private static void returnCurrentAppToPip(Context appCtx) {
        dismissReturnPipPillOnMain();
        final String fallbackPkg = lastMovedToMainPkg;
        final boolean desktop = lastMovedWasDesktop;
        // Must NOT run on single-threaded `exec`: `open()` posts `createVirtualDisplay` onto `exec`,
        // so calling `awaitVirtualDisplayReady()` on `exec` deadlocked until timeout.
        new Thread(() -> {
            String targetPkg = "";
            try {
                McpAccessibilityService a11y = McpAccessibilityService.getInstance();
                if (a11y != null) {
                    String fg = a11y.getForegroundPackage();
                    if (!isSystemOrLauncherPkg(appCtx, fg)) {
                        targetPkg = fg;
                    }
                }
            } catch (Throwable ignored) {
            }
            if (targetPkg.isEmpty()) {
                targetPkg = fallbackPkg;
            }
            open(appCtx, "", desktop, null);
            int vdId = ShizukuBridge.awaitVirtualDisplayReady(4000L);
            if (vdId <= 0) {
                mainHandler.post(() -> Toast.makeText(appCtx, R.string.vdo_prepare_failed, Toast.LENGTH_SHORT).show());
                return;
            }
            boolean moved = false;
            if (targetPkg != null && !targetPkg.isEmpty()) {
                try {
                    String mvRes = ShellBackendRegistry.get().moveTaskToVirtualDisplay(appCtx, targetPkg, vdId);
                    moved = new JSONObject(mvRes).optBoolean("ok", false);
                } catch (Throwable ignored) {
                }
                if (!moved) {
                    ShizukuBridge.launchOnVirtualDisplay(appCtx, targetPkg, "");
                } else {
                    ShizukuBridge.setActiveVdPackage(targetPkg);
                    VdDriftWatchdog.getInstance().start(appCtx, vdId, targetPkg);
                }
            } else {
                try {
                    String mvRes = ShellBackendRegistry.get().moveTaskToVirtualDisplay(appCtx, "", vdId);
                    moved = new JSONObject(mvRes).optBoolean("ok", false);
                } catch (Throwable ignored) {
                }
            }
            mainHandler.post(() -> Toast.makeText(appCtx, R.string.vdo_move_pip, Toast.LENGTH_SHORT).show());
        }, "vd-return-pip").start();
    }
}
