package com.djjproject.a11ymcp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/**
 * Click-through target pointer + non-blocking draggable action banner for human-in-the-loop
 * steps (CAPTCHA, 2FA, biometric prompts, manual confirmation).
 * Supports screen-change auto-completion (watch_gone / watch_text), slim compact banner mode,
 * and flicker-free in-place updates across multi-step flows (keep_open / action=update|close).
 */
public final class UserGuideOverlay {
    public static final String WINDOW_TITLE = "A11yMCP_UserGuide";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object SESSION_LOCK = new Object();

    private static PointerView activePointer = null;
    private static LinearLayout activeBanner = null;
    private static WindowManager.LayoutParams activeBannerLp = null;
    private static TextView activeTitleTv = null;
    private static TextView activeMsgTv = null;
    private static Button activeDoneBtn = null;
    private static Button activeCancelBtn = null;
    private static WindowManager activeWm = null;
    private static boolean activeCompact = false;
    private static CountDownLatch activeLatch = null;
    private static AtomicReference<String> activeStatusRef = null;
    private static AtomicReference<String> activeCompletedByRef = null;
    private static Thread activeAsyncThread = null;
    private static volatile String lastStatus = "idle";
    private static volatile String lastCompletedBy = "";
    private static volatile long lastStartMs = 0L;
    private static volatile long lastElapsedMs = 0L;
    private static volatile boolean lastKeptOpen = false;
    private static volatile int sessionSeq = 0;

    private UserGuideOverlay() {
    }

    public static final class Options {
        public String action = "show"; // show | start | status | update | close
        public boolean async = false;
        public float x = -1f;
        public float y = -1f;
        public String message = "";
        public String title = "";
        public String pointerLabel = "";
        public float bannerX = -1f;
        public float bannerY = -1f;
        public String bannerPosition = "auto"; // auto | top | bottom | center
        public boolean compact = false;
        public String watchGone = "";
        public String watchText = "";
        public boolean keepOpen = false;
        public int timeoutSec = 90;
    }

    private static final class PointerView extends View {
        private volatile float targetX;
        private volatile float targetY;
        private volatile String label;
        private final Paint ringOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringInner = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float pulse = 0f;
        private volatile boolean running = true;

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                pulse = (pulse + 0.06f) % 1.0f;
                invalidate();
                postDelayed(this, 40L);
            }
        };

        PointerView(Context ctx, float x, float y, String label) {
            super(ctx);
            this.targetX = x;
            this.targetY = y;
            this.label = label != null ? label.trim() : "";
            float d = ctx.getResources().getDisplayMetrics().density;
            ringOuter.setStyle(Paint.Style.STROKE);
            ringOuter.setStrokeWidth(3.5f * d);
            ringOuter.setColor(0xFF00E5FF);

            ringInner.setStyle(Paint.Style.STROKE);
            ringInner.setStrokeWidth(2.5f * d);
            ringInner.setColor(Color.WHITE);

            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(0xFF00E5FF);

            labelBgPaint.setStyle(Paint.Style.FILL);
            labelBgPaint.setColor(0xE6141A24);

            labelTextPaint.setColor(Color.WHITE);
            labelTextPaint.setTextSize(12.5f * d);
            labelTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        }

        void updateTarget(float x, float y, String newLabel) {
            this.targetX = x;
            this.targetY = y;
            this.label = newLabel != null ? newLabel.trim() : "";
            setVisibility((x >= 0f && y >= 0f) ? View.VISIBLE : View.GONE);
            invalidate();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            post(tick);
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            removeCallbacks(tick);
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float tx = targetX;
            float ty = targetY;
            if (tx < 0f || ty < 0f) return;
            float d = getResources().getDisplayMetrics().density;
            float baseR = 22f * d;
            float pulseR = baseR + pulse * 26f * d;
            int alpha = Math.max(0, Math.min(255, (int) ((1.0f - pulse) * 230)));
            ringOuter.setAlpha(alpha);
            canvas.drawCircle(tx, ty, pulseR, ringOuter);
            canvas.drawCircle(tx, ty, baseR, ringInner);
            canvas.drawCircle(tx, ty, 5f * d, dotPaint);
            String lbl = label;
            if (lbl != null && !lbl.isEmpty()) {
                float tw = labelTextPaint.measureText(lbl);
                float padH = 10f * d;
                float boxW = tw + padH * 2f;
                float boxH = 26f * d;
                float bx = Math.max(8f * d, Math.min(getWidth() - boxW - 8f * d, tx - boxW * 0.5f));
                float by = ty - baseR - boxH - 10f * d;
                if (by < 24f * d) {
                    by = ty + baseR + 10f * d;
                }
                RectF rect = new RectF(bx, by, bx + boxW, by + boxH);
                canvas.drawRoundRect(rect, 13f * d, 13f * d, labelBgPaint);
                Paint.FontMetrics fm = labelTextPaint.getFontMetrics();
                float textY = rect.centerY() - (fm.ascent + fm.descent) * 0.5f;
                canvas.drawText(lbl, bx + padH, textY, labelTextPaint);
            }
        }
    }

    public static JSONObject handle(Context rawCtx, Options opts) {
        JSONObject out = new JSONObject();
        if (opts == null) opts = new Options();
        String act = opts.action != null ? opts.action.trim().toLowerCase(Locale.US) : "show";
        if ("close".equals(act) || "dismiss".equals(act)) {
            closeActive();
            try {
                out.put("ok", true);
                out.put("status", "closed");
            } catch (Exception ignored) {
            }
            return out;
        }
        if ("status".equals(act)) {
            return getStatusJson();
        }
        if ("update".equals(act)) {
            return updateInPlace(rawCtx, opts);
        }
        if ("start".equals(act) || opts.async) {
            return startAsync(rawCtx, opts);
        }
        return showAndWait(rawCtx, opts);
    }

    private static JSONObject getStatusJson() {
        JSONObject out = new JSONObject();
        try {
            String st;
            String cby;
            long elapsed;
            boolean active;
            boolean kept;
            int sid;
            synchronized (SESSION_LOCK) {
                st = lastStatus;
                cby = lastCompletedBy;
                kept = lastKeptOpen;
                sid = sessionSeq;
                active = activeBanner != null;
                elapsed = "showing".equals(st) && lastStartMs > 0L
                        ? (System.currentTimeMillis() - lastStartMs)
                        : lastElapsedMs;
            }
            out.put("ok", true);
            out.put("status", st);
            out.put("active", active);
            out.put("session_id", sid);
            if (cby != null && !cby.isEmpty()) {
                out.put("completed_by", cby);
            }
            out.put("elapsed_ms", Math.max(0L, elapsed));
            if (kept) {
                out.put("kept_open", true);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static JSONObject startAsync(Context rawCtx, Options opts) {
        JSONObject out = new JSONObject();
        try {
            Context ctx = AppLanguage.wrap(rawCtx.getApplicationContext());
            if (!ensureOverlayPermission(ctx)) {
                out.put("ok", false);
                out.put("error_code", "overlay_permission_required");
                out.put("error", "SYSTEM_ALERT_WINDOW permission is required for a11y_guide_user.");
                return out;
            }
            final int clampedTimeout = Math.max(10, Math.min(300, opts.timeoutSec > 0 ? opts.timeoutSec : 90));
            final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) {
                out.put("ok", false);
                out.put("error", "WindowManager unavailable.");
                return out;
            }

            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicReference<String> statusRef = new AtomicReference<>("timeout");
            final AtomicReference<String> completedByRef = new AtomicReference<>("");
            final AtomicReference<String> addErrRef = new AtomicReference<>(null);
            final long t0 = System.currentTimeMillis();
            final int mySeq;

            synchronized (SESSION_LOCK) {
                if (activeAsyncThread != null) {
                    activeAsyncThread.interrupt();
                    activeAsyncThread = null;
                }
                if (activeLatch != null) {
                    activeLatch.countDown();
                }
                mySeq = ++sessionSeq;
                activeLatch = latch;
                activeStatusRef = statusRef;
                activeCompletedByRef = completedByRef;
                lastStatus = "showing";
                lastCompletedBy = "";
                lastStartMs = t0;
                lastElapsedMs = 0L;
                lastKeptOpen = false;
            }

            CountDownLatch addedLatch = new CountDownLatch(1);
            MAIN.post(() -> {
                try {
                    ensureOrUpdateOverlayOnMain(ctx, wm, opts, latch, statusRef, completedByRef);
                } catch (Throwable t) {
                    addErrRef.set(String.valueOf(t.getMessage()));
                    latch.countDown();
                } finally {
                    addedLatch.countDown();
                }
            });

            addedLatch.await(3, TimeUnit.SECONDS);
            if (addErrRef.get() != null) {
                closeActive();
                out.put("ok", false);
                out.put("error", "Failed to show guide overlay: " + addErrRef.get());
                return out;
            }

            final String watchGone = opts.watchGone != null ? opts.watchGone.trim() : "";
            final String watchText = opts.watchText != null ? opts.watchText.trim() : "";
            final boolean hasWatch = !watchGone.isEmpty() || !watchText.isEmpty();
            final boolean keepOpen = opts.keepOpen;

            Thread bg = new Thread(() -> {
                Thread watchThread = null;
                if (hasWatch) {
                    watchThread = spawnWatchThread(latch, statusRef, completedByRef, watchGone, watchText);
                }
                try {
                    latch.await(clampedTimeout, TimeUnit.SECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    statusRef.compareAndSet("timeout", "closed");
                } finally {
                    if (watchThread != null) {
                        watchThread.interrupt();
                    }
                }
                String finalSt = statusRef.get();
                String finalCby = completedByRef.get();
                boolean keepNow = keepOpen && "completed".equals(finalSt);
                boolean stillCurrent;
                synchronized (SESSION_LOCK) {
                    stillCurrent = (sessionSeq == mySeq);
                    if (stillCurrent) {
                        lastStatus = finalSt;
                        lastCompletedBy = finalCby != null ? finalCby : "";
                        lastElapsedMs = System.currentTimeMillis() - t0;
                        lastKeptOpen = keepNow;
                        if (activeAsyncThread == Thread.currentThread()) {
                            activeAsyncThread = null;
                        }
                    }
                }
                if (stillCurrent && !keepNow) {
                    MAIN.post(UserGuideOverlay::tearDownViewsOnMain);
                }
            }, "guide-async-" + mySeq);
            bg.setDaemon(true);
            synchronized (SESSION_LOCK) {
                activeAsyncThread = bg;
            }
            bg.start();

            out.put("ok", true);
            out.put("status", "showing");
            out.put("async", true);
            out.put("session_id", mySeq);
            out.put("compact", opts.compact);
            if (opts.x >= 0f && opts.y >= 0f) {
                out.put("x", Math.round(opts.x));
                out.put("y", Math.round(opts.y));
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static Thread spawnWatchThread(
            CountDownLatch latch,
            AtomicReference<String> statusRef,
            AtomicReference<String> completedByRef,
            String watchGone,
            String watchText) {
        Thread watchThread = new Thread(() -> {
            boolean sawWatchGone = false;
            int goneStreak = 0;
            long startMs = System.currentTimeMillis();
            while (latch.getCount() > 0) {
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (latch.getCount() <= 0) return;
                McpAccessibilityService a11y = McpAccessibilityService.getInstance();
                if (a11y == null) continue;
                if (!watchText.isEmpty() && a11y.hasTextOnTargetDisplay(watchText)) {
                    if (statusRef.compareAndSet("timeout", "completed")) {
                        completedByRef.set("watch_text");
                        latch.countDown();
                    }
                    return;
                }
                if (!watchGone.isEmpty()) {
                    boolean present = a11y.hasTextOnTargetDisplay(watchGone);
                    if (present) {
                        sawWatchGone = true;
                        goneStreak = 0;
                    } else {
                        goneStreak++;
                        long elapsedMs = System.currentTimeMillis() - startMs;
                        if ((sawWatchGone && goneStreak >= 2) || (!sawWatchGone && elapsedMs >= 1500L && goneStreak >= 2)) {
                            if (statusRef.compareAndSet("timeout", "completed")) {
                                completedByRef.set("watch_gone");
                                latch.countDown();
                            }
                            return;
                        }
                    }
                }
            }
        }, "guide-watch");
        watchThread.setDaemon(true);
        watchThread.start();
        return watchThread;
    }

    public static void closeActive() {
        CountDownLatch toCancel;
        AtomicReference<String> stRef;
        synchronized (SESSION_LOCK) {
            toCancel = activeLatch;
            stRef = activeStatusRef;
            if (activeAsyncThread != null) {
                activeAsyncThread.interrupt();
                activeAsyncThread = null;
            }
            lastStatus = "closed";
            lastKeptOpen = false;
        }
        if (stRef != null) {
            stRef.compareAndSet("timeout", "closed");
        }
        if (toCancel != null) {
            toCancel.countDown();
        }
        CountDownLatch done = new CountDownLatch(1);
        MAIN.post(() -> {
            try {
                tearDownViewsOnMain();
            } finally {
                done.countDown();
            }
        });
        try {
            done.await(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static JSONObject updateInPlace(Context rawCtx, Options opts) {
        JSONObject out = new JSONObject();
        try {
            Context ctx = AppLanguage.wrap(rawCtx.getApplicationContext());
            if (!ensureOverlayPermission(ctx)) {
                out.put("ok", false);
                out.put("error_code", "overlay_permission_required");
                out.put("error", "SYSTEM_ALERT_WINDOW permission is required for a11y_guide_user.");
                return out;
            }
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) {
                out.put("ok", false);
                out.put("error", "WindowManager unavailable.");
                return out;
            }
            AtomicReference<String> errRef = new AtomicReference<>(null);
            CountDownLatch applied = new CountDownLatch(1);
            MAIN.post(() -> {
                try {
                    ensureOrUpdateOverlayOnMain(ctx, wm, opts, null, null, null);
                } catch (Throwable t) {
                    errRef.set(String.valueOf(t.getMessage()));
                } finally {
                    applied.countDown();
                }
            });
            applied.await(3, TimeUnit.SECONDS);
            if (errRef.get() != null) {
                out.put("ok", false);
                out.put("error", "Failed to update guide overlay: " + errRef.get());
                return out;
            }
            out.put("ok", true);
            out.put("status", "updated");
            out.put("compact", opts.compact);
            if (opts.x >= 0f && opts.y >= 0f) {
                out.put("x", Math.round(opts.x));
                out.put("y", Math.round(opts.y));
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    public static JSONObject showAndWait(Context rawCtx, Options opts) {
        JSONObject out = new JSONObject();
        long t0 = System.currentTimeMillis();
        try {
            Context ctx = AppLanguage.wrap(rawCtx.getApplicationContext());
            if (!ensureOverlayPermission(ctx)) {
                out.put("ok", false);
                out.put("error_code", "overlay_permission_required");
                out.put("error", "SYSTEM_ALERT_WINDOW permission is required for a11y_guide_user.");
                return out;
            }
            final int clampedTimeout = Math.max(10, Math.min(300, opts.timeoutSec > 0 ? opts.timeoutSec : 90));
            final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) {
                out.put("ok", false);
                out.put("error", "WindowManager unavailable.");
                return out;
            }

            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicReference<String> statusRef = new AtomicReference<>("timeout");
            final AtomicReference<String> completedByRef = new AtomicReference<>("");
            final AtomicReference<String> addErrRef = new AtomicReference<>(null);

            synchronized (SESSION_LOCK) {
                activeLatch = latch;
                activeStatusRef = statusRef;
                activeCompletedByRef = completedByRef;
            }

            CountDownLatch addedLatch = new CountDownLatch(1);
            MAIN.post(() -> {
                try {
                    ensureOrUpdateOverlayOnMain(ctx, wm, opts, latch, statusRef, completedByRef);
                } catch (Throwable t) {
                    addErrRef.set(String.valueOf(t.getMessage()));
                    latch.countDown();
                } finally {
                    addedLatch.countDown();
                }
            });

            addedLatch.await(3, TimeUnit.SECONDS);
            if (addErrRef.get() != null) {
                closeActive();
                out.put("ok", false);
                out.put("error", "Failed to show guide overlay: " + addErrRef.get());
                return out;
            }

            final String watchGone = opts.watchGone != null ? opts.watchGone.trim() : "";
            final String watchText = opts.watchText != null ? opts.watchText.trim() : "";
            final boolean hasWatch = !watchGone.isEmpty() || !watchText.isEmpty();

            Thread watchThread = null;
            if (hasWatch) {
                watchThread = new Thread(() -> {
                    boolean sawWatchGone = false;
                    int goneStreak = 0;
                    long startMs = System.currentTimeMillis();
                    while (latch.getCount() > 0) {
                        try {
                            Thread.sleep(250L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        if (latch.getCount() <= 0) return;
                        McpAccessibilityService a11y = McpAccessibilityService.getInstance();
                        if (a11y == null) continue;
                        if (!watchText.isEmpty() && a11y.hasTextOnTargetDisplay(watchText)) {
                            if (statusRef.compareAndSet("timeout", "completed")) {
                                completedByRef.set("watch_text");
                                latch.countDown();
                            }
                            return;
                        }
                        if (!watchGone.isEmpty()) {
                            boolean present = a11y.hasTextOnTargetDisplay(watchGone);
                            if (present) {
                                sawWatchGone = true;
                                goneStreak = 0;
                            } else {
                                goneStreak++;
                                long elapsedMs = System.currentTimeMillis() - startMs;
                                if ((sawWatchGone && goneStreak >= 2) || (!sawWatchGone && elapsedMs >= 1500L && goneStreak >= 2)) {
                                    if (statusRef.compareAndSet("timeout", "completed")) {
                                        completedByRef.set("watch_gone");
                                        latch.countDown();
                                    }
                                    return;
                                }
                            }
                        }
                    }
                }, "guide-watch");
                watchThread.setDaemon(true);
                watchThread.start();
            }

            try {
                latch.await(clampedTimeout, TimeUnit.SECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                statusRef.compareAndSet("timeout", "cancelled");
            } finally {
                if (watchThread != null) {
                    watchThread.interrupt();
                }
            }

            String status = statusRef.get();
            boolean keepNow = opts.keepOpen && "completed".equals(status);
            if (!keepNow) {
                CountDownLatch rmDone = new CountDownLatch(1);
                MAIN.post(() -> {
                    try {
                        tearDownViewsOnMain();
                    } finally {
                        rmDone.countDown();
                    }
                });
                try {
                    rmDone.await(1500, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }

            long elapsed = System.currentTimeMillis() - t0;
            out.put("ok", "completed".equals(status));
            out.put("status", status);
            String cby = completedByRef.get();
            if (cby != null && !cby.isEmpty()) {
                out.put("completed_by", cby);
            }
            if (keepNow) {
                out.put("kept_open", true);
            }
            out.put("compact", opts.compact);
            out.put("elapsed_ms", elapsed);
            if (opts.x >= 0f && opts.y >= 0f) {
                out.put("x", Math.round(opts.x));
                out.put("y", Math.round(opts.y));
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static boolean ensureOverlayPermission(Context ctx) {
        if (!Settings.canDrawOverlays(ctx) && ShizukuBridge.hasPermission()) {
            ShizukuBridge.execShell(ctx,
                    "appops set " + ctx.getPackageName() + " SYSTEM_ALERT_WINDOW allow");
            try {
                Thread.sleep(150L);
            } catch (InterruptedException ignored) {
            }
        }
        return Settings.canDrawOverlays(ctx);
    }

    private static void ensureOrUpdateOverlayOnMain(
            Context ctx,
            WindowManager wm,
            Options opts,
            CountDownLatch latch,
            AtomicReference<String> statusRef,
            AtomicReference<String> completedByRef) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        final float d = dm.density;
        final int screenW = dm.widthPixels > 0 ? dm.widthPixels : 1080;
        final int screenH = dm.heightPixels > 0 ? dm.heightPixels : 1920;
        final boolean showPointer = opts.x >= 0f && opts.y >= 0f;
        final int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        // If compact mode toggled on an already-open banner, rebuild banner cleanly
        if (activeBanner != null && activeCompact != opts.compact) {
            try {
                if (activeWm != null) activeWm.removeViewImmediate(activeBanner);
            } catch (Throwable ignored) {
            }
            activeBanner = null;
            activeBannerLp = null;
            activeTitleTv = null;
            activeMsgTv = null;
            activeDoneBtn = null;
            activeCancelBtn = null;
        }

        // Pointer view: create once, update in place thereafter
        if (activePointer == null) {
            PointerView pv = new PointerView(ctx, opts.x, opts.y, opts.pointerLabel);
            pv.setVisibility(showPointer ? View.VISIBLE : View.GONE);
            WindowManager.LayoutParams pLp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            pLp.gravity = Gravity.TOP | Gravity.START;
            pLp.setTitle(WINDOW_TITLE);
            wm.addView(pv, pLp);
            activePointer = pv;
        } else {
            activePointer.updateTarget(opts.x, opts.y, opts.pointerLabel);
        }

        final String msg = (opts.message != null && !opts.message.trim().isEmpty())
                ? opts.message.trim()
                : (opts.compact ? ctx.getString(R.string.user_guide_instruction_compact) : ctx.getString(R.string.user_guide_instruction_full));
        final String cleanTitle = opts.title != null ? opts.title.trim() : "";

        final boolean hasCustomBannerCoords = opts.bannerX >= 0f || opts.bannerY >= 0f;
        final String normPos = opts.bannerPosition != null
                ? opts.bannerPosition.trim().toLowerCase(Locale.US) : "auto";
        final int bannerGravity;
        if (hasCustomBannerCoords) {
            bannerGravity = Gravity.TOP | Gravity.START;
        } else if ("top".equals(normPos)) {
            bannerGravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        } else if ("bottom".equals(normPos)) {
            bannerGravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        } else if ("center".equals(normPos)) {
            bannerGravity = Gravity.CENTER;
        } else {
            bannerGravity = (showPointer && opts.y < screenH * 0.45f)
                    ? (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL)
                    : (Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        }

        if (activeBanner == null) {
            LinearLayout banner = new LinearLayout(ctx);
            banner.setOrientation(LinearLayout.HORIZONTAL);
            banner.setGravity(Gravity.CENTER_VERTICAL);
            int padH = Math.round((opts.compact ? 14f : 16f) * d);
            int padV = Math.round((opts.compact ? 9f : 12f) * d);
            banner.setPadding(padH, padV, padH, padV);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xEE181C24);
            bg.setCornerRadius((opts.compact ? 24f : 18f) * d);
            bg.setStroke(Math.round(1.5f * d), 0xFF00E5FF);
            banner.setBackground(bg);

            LinearLayout textCol = new LinearLayout(ctx);
            textCol.setOrientation(LinearLayout.VERTICAL);

            int maxTextW = Math.max(Math.round(105f * d),
                    Math.min(Math.round((opts.compact ? 200f : 220f) * d),
                            screenW - Math.round((opts.compact ? 210f : 225f) * d)));

            TextView tvTitle = new TextView(ctx);
            tvTitle.setTextColor(0xFF38BDF8);
            tvTitle.setTextSize(opts.compact ? 14.5f : 15f);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvTitle.setMaxWidth(maxTextW);
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tvTitle);

            TextView tvMsg = new TextView(ctx);
            tvMsg.setTextColor(Color.WHITE);
            tvMsg.setTextSize(opts.compact ? 13.5f : 14.5f);
            tvMsg.setMaxWidth(maxTextW);
            tvMsg.setMaxLines(opts.compact ? 4 : 6);
            tvMsg.setEllipsize(TextUtils.TruncateAt.END);
            tvMsg.setLineSpacing(Math.round(2f * d), 1.0f);
            textCol.addView(tvMsg);

            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tvLp.rightMargin = Math.round(10f * d);
            banner.addView(textCol, tvLp);

            Button btnDone = makeActionButton(ctx, ctx.getString(R.string.btn_done), 0xFF00C853, Color.WHITE, d, opts.compact);
            LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0f);
            doneLp.rightMargin = Math.round(6f * d);
            banner.addView(btnDone, doneLp);

            Button btnCancel = makeActionButton(ctx, ctx.getString(R.string.btn_cancel), 0xFF455A64, Color.WHITE, d, opts.compact);
            LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0f);
            banner.addView(btnCancel, cancelLp);

            WindowManager.LayoutParams bLp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            bLp.setTitle(WINDOW_TITLE);
            applyBannerPosition(bLp, bannerGravity, hasCustomBannerCoords, opts.bannerX, opts.bannerY, normPos, d);

            banner.setOnTouchListener(new View.OnTouchListener() {
                float downRawX, downRawY;
                int startX, startY;
                boolean dragging;
                final int[] loc = new int[2];

                @Override
                public boolean onTouch(View v, MotionEvent ev) {
                    switch (ev.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downRawX = ev.getRawX();
                            downRawY = ev.getRawY();
                            v.getLocationOnScreen(loc);
                            startX = loc[0];
                            startY = loc[1];
                            dragging = false;
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float dx = ev.getRawX() - downRawX;
                            float dy = ev.getRawY() - downRawY;
                            if (!dragging && (Math.abs(dx) > 6f * d || Math.abs(dy) > 6f * d)) {
                                dragging = true;
                            }
                            if (dragging && activeBanner != null && activeWm != null) {
                                int maxX = Math.max(0, screenW - v.getWidth());
                                int maxY = Math.max(0, screenH - v.getHeight());
                                bLp.gravity = Gravity.TOP | Gravity.START;
                                bLp.x = Math.max(0, Math.min(maxX, startX + Math.round(dx)));
                                bLp.y = Math.max(0, Math.min(maxY, startY + Math.round(dy)));
                                try {
                                    activeWm.updateViewLayout(activeBanner, bLp);
                                } catch (Throwable ignored) {
                                }
                            }
                            return true;
                    }
                    return false;
                }
            });

            wm.addView(banner, bLp);
            activeBanner = banner;
            activeBannerLp = bLp;
            activeTitleTv = tvTitle;
            activeMsgTv = tvMsg;
            activeDoneBtn = btnDone;
            activeCancelBtn = btnCancel;
            activeWm = wm;
            activeCompact = opts.compact;
        } else if (activeBannerLp != null && (hasCustomBannerCoords || !"auto".equals(normPos))) {
            applyBannerPosition(activeBannerLp, bannerGravity, hasCustomBannerCoords, opts.bannerX, opts.bannerY, normPos, d);
            try {
                wm.updateViewLayout(activeBanner, activeBannerLp);
            } catch (Throwable ignored) {
            }
        }

        // Update text content in place
        if (opts.compact) {
            if (activeTitleTv != null) activeTitleTv.setVisibility(View.GONE);
            if (activeMsgTv != null) {
                activeMsgTv.setText(cleanTitle.isEmpty() ? msg : (cleanTitle + " · " + msg));
            }
        } else {
            if (activeTitleTv != null) {
                if (cleanTitle.isEmpty()) {
                    activeTitleTv.setVisibility(View.GONE);
                } else {
                    activeTitleTv.setVisibility(View.VISIBLE);
                    activeTitleTv.setText(cleanTitle);
                }
            }
            if (activeMsgTv != null) {
                activeMsgTv.setText(msg);
            }
        }

        // Rebind Done / Cancel buttons for the current wait latch (if any)
        if (activeDoneBtn != null) {
            activeDoneBtn.setOnClickListener(v -> {
                if (statusRef != null && statusRef.compareAndSet("timeout", "completed")) {
                    if (completedByRef != null) completedByRef.set("button");
                    if (latch != null) latch.countDown();
                } else if (latch == null) {
                    tearDownViewsOnMain();
                }
            });
        }
        if (activeCancelBtn != null) {
            activeCancelBtn.setOnClickListener(v -> {
                if (statusRef != null && statusRef.compareAndSet("timeout", "cancelled")) {
                    if (completedByRef != null) completedByRef.set("button");
                    if (latch != null) latch.countDown();
                } else if (latch == null) {
                    tearDownViewsOnMain();
                }
            });
        }
    }

    private static void applyBannerPosition(
            WindowManager.LayoutParams bLp,
            int bannerGravity,
            boolean hasCustomBannerCoords,
            float bannerX,
            float bannerY,
            String normPos,
            float d) {
        bLp.gravity = bannerGravity;
        if (hasCustomBannerCoords) {
            bLp.x = Math.max(0, Math.round(bannerX >= 0f ? bannerX : 16f * d));
            bLp.y = Math.max(0, Math.round(bannerY >= 0f ? bannerY : 48f * d));
        } else if ("center".equals(normPos)) {
            bLp.x = 0;
            bLp.y = 0;
        } else {
            bLp.x = 0;
            bLp.y = Math.round(48f * d);
        }
    }

    private static Button makeActionButton(
            Context ctx, String label, int bgColor, int textColor, float d, boolean compact) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(textColor);
        b.setTextSize(compact ? 14f : 14.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setMaxLines(1);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(Math.round((compact ? 54f : 60f) * d));
        b.setMinimumWidth(Math.round((compact ? 54f : 60f) * d));
        int minH = Math.round((compact ? 38f : 42f) * d);
        b.setMinHeight(minH);
        b.setMinimumHeight(minH);
        int ph = Math.round((compact ? 12f : 14f) * d);
        int pv = Math.round((compact ? 8f : 10f) * d);
        b.setPadding(ph, pv, ph, pv);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius((compact ? 19f : 14f) * d);
        b.setBackground(bg);
        return b;
    }

    private static void tearDownViewsOnMain() {
        WindowManager wm = activeWm;
        if (wm != null) {
            if (activePointer != null) {
                try {
                    wm.removeViewImmediate(activePointer);
                } catch (Throwable ignored) {
                    try {
                        wm.removeView(activePointer);
                    } catch (Throwable ignored2) {
                    }
                }
            }
            if (activeBanner != null) {
                try {
                    wm.removeViewImmediate(activeBanner);
                } catch (Throwable ignored) {
                    try {
                        wm.removeView(activeBanner);
                    } catch (Throwable ignored2) {
                    }
                }
            }
        }
        activePointer = null;
        activeBanner = null;
        activeBannerLp = null;
        activeTitleTv = null;
        activeMsgTv = null;
        activeDoneBtn = null;
        activeCancelBtn = null;
        activeWm = null;
        synchronized (SESSION_LOCK) {
            activeLatch = null;
            activeStatusRef = null;
            activeCompletedByRef = null;
        }
    }
}
