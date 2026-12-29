package com.djjproject.a11ymcp;

import android.accessibilityservice.AccessibilityService;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.Toast;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import android.view.RoundedCorner;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;

/**
 * Full-screen (Display 0) Google AI / Gemini-style rotating multi-color edge glow
 * and solid "A11yMCP 제어 중" pill overlay.
 * Uses TYPE_ACCESSIBILITY_OVERLAY with FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE
 * so it never intercepts touches, focus, or IME, and never runs on Virtual Display.
 */
public final class EdgeLightingOverlay {
    public static final String WINDOW_TITLE = "A11yMcpEdgeOverlay";
    public static final String PREF_EDGE_GLOW = "edge_glow_enabled";
    public static final String PREF_AMOLED_BLACK = "amoled_black_overlay";

    private static final long IDLE_TTL_MS = 5_000L;
    private static final long FADE_OUT_MS = 220L;
    private static final long ROTATE_PERIOD_MS = 1800L;

    // Dynamic Island Gemini 5-color spectrum (matches VirtualDisplayOverlay.DynamicIslandPillView)
    private static final int[] GEMINI_COLORS = {
            0xFF4285F4,
            0xFF9B72CB,
            0xFFD96570,
            0xFFFBBC05,
            0xFF34A853,
            0xFF4285F4
    };
    private static final float[] GEMINI_POS = {0f, 0.2f, 0.4f, 0.6f, 0.8f, 1f};

    // Sleek Dynamic Island-style crisp Gemini rim + subtle soft outer halo
    private static final float[] BAND_PAD_DP = {3.5f};
    private static final float[] BAND_WIDTH_DP = {6.5f};
    private static final float[] BAND_ALPHA = {0.26f};
    private static final float CORE_DP = 2.2f;

    private static final int LABEL_FILL = 0xEB101218;
    private static final int LABEL_TEXT = 0xFFFFFFFF;
    private static final int LABEL_DOT = 0xFF34A853;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static EdgeView activeView;
    private static WindowManager.LayoutParams activeLp;
    private static View stopPillView;
    private static WindowManager.LayoutParams stopPillLp;
    private static final int MOTION_EVENT_FLAG_IS_ACCESSIBILITY_EVENT = 0x800;
    private static final java.util.concurrent.atomic.AtomicInteger passthroughDepth =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static volatile Context activeAppCtx;
    private static volatile long ignoreStopClickUntilMs = 0L;
    private static volatile boolean activeBlackMode = false;
    private static volatile boolean activeEdgeMode = true;
    private static ValueAnimator glowAnimator;
    private static WindowManager wm;
    private static long leaseExpiresAtMs = 0L;
    private static long actionBoostUntilMs = 0L;
    private static boolean fadingOut = false;
    private static long fadeOutStartMs = 0L;
    private static boolean tempHidden = false;
    private static volatile boolean touchPassthrough = false;

    private static final Runnable idleExpiryRunnable = EdgeLightingOverlay::beginFadeOut;
    private static final Runnable hardRemoveRunnable = EdgeLightingOverlay::removeViewImmediate;
    private static final Runnable reattachStopPillRunnable = () -> {
        if (activeView != null && wm != null && activeAppCtx != null
                && !touchPassthrough && passthroughDepth.get() == 0 && !tempHidden && !fadingOut) {
            if (stopPillView == null) {
                attachStopPillOnMain(activeAppCtx, wm);
            } else {
                syncWindowParamsOnMain();
            }
        }
    };

    private EdgeLightingOverlay() {
    }

    public static boolean isEnabled(Context ctx) {
        if (ctx == null) return true;
        return ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_EDGE_GLOW, true);
    }

    public static boolean isBlackModeEnabled(Context ctx) {
        if (ctx == null) return false;
        return ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_AMOLED_BLACK, false);
    }

    public static void setBlackModeEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_AMOLED_BLACK, enabled)
                .apply();
        if (!enabled && !isEnabled(ctx)) {
            hide();
        }
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_EDGE_GLOW, enabled)
                .apply();
        if (!enabled && !isBlackModeEnabled(ctx)) {
            hide();
        }
    }

    private static volatile String activeClientLabel = "";
    private static volatile String activeToolLabel = "";

    public static void pulse(AccessibilityService svc, boolean isAction) {
        pulse(svc, isAction, null, null);
    }

    public static void pulse(AccessibilityService svc, boolean isAction, String clientName) {
        pulse(svc, isAction, clientName, null);
    }

    public static void pulse(AccessibilityService svc, boolean isAction, String clientName, String toolName) {
        if (svc == null) return;
        final String formatted = clientName != null ? OtpAuthManager.formatFriendlyClientName(clientName) : "";
        if (!formatted.isEmpty() && !"MCP Client".equals(formatted)) {
            activeClientLabel = formatted.length() > 16 ? formatted.substring(0, 16) + "…" : formatted;
        }
        if (toolName != null) {
            String t = toolName.trim();
            if (!t.isEmpty()) {
                activeToolLabel = t.length() > 22 ? t.substring(0, 21) + "…" : t;
            }
        }
        final Context ctx = AppLanguage.wrap(svc.getApplicationContext());
        final boolean edgeOn = isEnabled(ctx);
        final boolean blackOn = isBlackModeEnabled(ctx);
        if ((!edgeOn && !blackOn) || McpAccessibilityService.getTargetDisplayId() != 0) {
            hide();
            return;
        }
        mainHandler.post(() -> {
            boolean curEdge = isEnabled(ctx);
            boolean curBlack = isBlackModeEnabled(ctx);
            if ((!curEdge && !curBlack) || McpAccessibilityService.getTargetDisplayId() != 0) {
                removeViewImmediate();
                return;
            }
            activeEdgeMode = curEdge;
            activeBlackMode = curBlack;
            long now = SystemClock.uptimeMillis();
            leaseExpiresAtMs = now + IDLE_TTL_MS;
            if (isAction) {
                actionBoostUntilMs = now + 500L;
            }
            fadingOut = false;
            mainHandler.removeCallbacks(idleExpiryRunnable);
            mainHandler.removeCallbacks(hardRemoveRunnable);
            mainHandler.postDelayed(idleExpiryRunnable, IDLE_TTL_MS);

            if (activeView == null) {
                showViewOnMain(svc);
            } else {
                syncWindowParamsOnMain();
                activeView.invalidate();
            }
        });
    }

    public static void hide() {
        mainHandler.post(EdgeLightingOverlay::removeViewImmediate);
    }

    public static void setTemporarilyHidden(boolean hidden) {
        tempHidden = hidden;
        EdgeView v = activeView;
        if (v != null) {
            mainHandler.post(() -> {
                if (activeView != null) {
                    activeView.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
                    syncWindowParamsOnMain();
                }
                if (stopPillView != null) {
                    stopPillView.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
                }
            });
        }
    }

    public static void setTouchPassthrough(boolean passthrough) {
        if (passthrough) {
            VoiceCommandOverlay.setTouchPassthrough(true);
            passthroughDepth.incrementAndGet();
            touchPassthrough = true;
            ignoreStopClickUntilMs = Long.MAX_VALUE;
            mainHandler.removeCallbacks(reattachStopPillRunnable);
            if (Looper.myLooper() == Looper.getMainLooper()) {
                removeStopPillOnMain();
                syncWindowParamsOnMain();
                return;
            }
            final boolean[] neededSettle = new boolean[]{false};
            CountDownLatch latch = new CountDownLatch(1);
            mainHandler.post(() -> {
                try {
                    boolean hadStopPill = stopPillView != null;
                    if (hadStopPill) {
                        removeStopPillOnMain();
                    }
                    boolean changedEdge = syncWindowParamsOnMain();
                    neededSettle[0] = hadStopPill || changedEdge;
                } finally {
                    latch.countDown();
                }
            });
            try {
                latch.await(200L, TimeUnit.MILLISECONDS);
                // Wait for WMS -> SurfaceFlinger -> InputDispatcher to commit stop-pill removal
                if (neededSettle[0]) {
                    Thread.sleep(65L);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        } else {
            int rem = passthroughDepth.decrementAndGet();
            if (rem < 0) {
                passthroughDepth.set(0);
                rem = 0;
            }
            if (rem > 0) return;
            VoiceCommandOverlay.setTouchPassthrough(false);
            touchPassthrough = false;
            ignoreStopClickUntilMs = SystemClock.uptimeMillis() + 1500L;
            mainHandler.removeCallbacks(reattachStopPillRunnable);
            mainHandler.post(() -> syncWindowParamsOnMain());
            mainHandler.postDelayed(reattachStopPillRunnable, 1200L);
        }
    }

    private static void dismissBlackModeByUser(Context ctx) {
        if (ctx != null) {
            setBlackModeEnabled(ctx, false);
        }
        activeBlackMode = false;
        mainHandler.post(() -> {
            if (!activeEdgeMode) {
                removeViewImmediate();
            } else {
                syncWindowParamsOnMain();
                if (activeView != null) {
                    activeView.invalidate();
                }
            }
            if (ctx != null) {
                try {
                    Toast.makeText(ctx.getApplicationContext(), ctx.getString(R.string.edge_black_disabled), Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static boolean syncWindowParamsOnMain() {
        boolean anyChanged = false;
        EdgeView v = activeView;
        WindowManager.LayoutParams lp = activeLp;
        if (v != null && lp != null && wm != null) {
            boolean changed = false;
            float desiredBright = activeBlackMode ? 0.01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            if (lp.screenBrightness != desiredBright) {
                lp.screenBrightness = desiredBright;
                changed = true;
            }
            boolean shouldIntercept = activeBlackMode && !touchPassthrough && !tempHidden;
            int desiredFlags = shouldIntercept
                    ? (lp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                    : (lp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            if (lp.flags != desiredFlags) {
                lp.flags = desiredFlags;
                changed = true;
            }
            if (changed) {
                anyChanged = true;
                try {
                    wm.updateViewLayout(v, lp);
                } catch (Throwable ignored) {
                }
            }
        }
        View sp = stopPillView;
        WindowManager.LayoutParams slp = stopPillLp;
        if (sp != null && slp != null && wm != null) {
            boolean stopTouchable = !touchPassthrough && !tempHidden;
            int desiredStopFlags = stopTouchable
                    ? (slp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                    : (slp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            if (slp.flags != desiredStopFlags) {
                slp.flags = desiredStopFlags;
                anyChanged = true;
                try {
                    wm.updateViewLayout(sp, slp);
                } catch (Throwable ignored) {
                }
            }
        }
        return anyChanged;
    }

    private static void beginFadeOut() {
        if (activeView == null) return;
        fadingOut = true;
        fadeOutStartMs = SystemClock.uptimeMillis();
        mainHandler.removeCallbacks(hardRemoveRunnable);
        mainHandler.postDelayed(hardRemoveRunnable, FADE_OUT_MS + 120L);
        activeView.invalidate();
    }

    private static void showViewOnMain(AccessibilityService svc) {
        try {
            WindowManager windowManager = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
            if (windowManager == null) return;
            wm = windowManager;

            EdgeView view = new EdgeView(svc);
            view.setVisibility(tempHidden ? View.INVISIBLE : View.VISIBLE);
            int baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            if (!activeBlackMode || touchPassthrough || tempHidden) {
                baseFlags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            }
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    baseFlags,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.setTitle(WINDOW_TITLE);
            lp.screenBrightness = activeBlackMode
                    ? 0.01f
                    : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            windowManager.addView(view, lp);
            activeAppCtx = AppLanguage.wrap(svc.getApplicationContext());
            activeLp = lp;
            activeView = view;
            attachStopPillOnMain(activeAppCtx, windowManager);
            startAnimator(view);
        } catch (Throwable ignored) {
            activeView = null;
        }
    }

    private static boolean isRealHumanTouch(MotionEvent ev) {
        if (ev == null) return false;
        if (touchPassthrough || passthroughDepth.get() > 0
                || SystemClock.uptimeMillis() < ignoreStopClickUntilMs) {
            return false;
        }
        // Reject Android framework accessibility-injected gestures
        if ((ev.getFlags() & MOTION_EVENT_FLAG_IS_ACCESSIBILITY_EVENT) != 0) {
            return false;
        }
        int devId = ev.getDeviceId();
        if (devId <= 0) {
            return false;
        }
        android.view.InputDevice dev = android.view.InputDevice.getDevice(devId);
        if (dev == null || dev.isVirtual()) {
            return false;
        }
        if ((ev.getSource() & android.view.InputDevice.SOURCE_TOUCHSCREEN) != android.view.InputDevice.SOURCE_TOUCHSCREEN) {
            return false;
        }
        if (ev.getPointerCount() != 1) {
            return false;
        }
        int toolType = ev.getToolType(0);
        if (toolType != MotionEvent.TOOL_TYPE_FINGER && toolType != MotionEvent.TOOL_TYPE_STYLUS) {
            return false;
        }
        // Synthetic accessibility/input gestures report touchMajor == 0f; real finger touch has physical contact area.
        if (toolType == MotionEvent.TOOL_TYPE_FINGER && ev.getTouchMajor(0) <= 0f) {
            return false;
        }
        if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
            long dur = ev.getEventTime() - ev.getDownTime();
            if (dur < 25L) {
                return false;
            }
        }
        return true;
    }

    private static void attachStopPillOnMain(Context ctx, WindowManager windowManager) {
        removeStopPillOnMain();
        if (ctx == null || windowManager == null) return;
        if (touchPassthrough || passthroughDepth.get() > 0 || tempHidden) return;
        try {
            float d = ctx.getResources().getDisplayMetrics().density;
            android.widget.TextView chip = new android.widget.TextView(ctx);
            chip.setText(R.string.overlay_emergency_stop);
            chip.setTextColor(Color.WHITE);
            chip.setTextSize(11.5f);
            chip.setTypeface(null, android.graphics.Typeface.BOLD);
            chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            chip.setClickable(false);
            int px = Math.round(10 * d);
            int py = Math.round(6 * d);
            chip.setPadding(px, py, px, py);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(Color.parseColor("#E6DC2626"));
            bg.setCornerRadius(Math.round(16 * d));
            bg.setStroke(Math.max(1, Math.round(d)), Color.parseColor("#FCA5A5"));
            chip.setBackground(bg);
            final boolean[] humanDownAccepted = new boolean[]{false};
            final boolean[] longPressTriggered = new boolean[]{false};
            final long[] lastTapUpMs = new long[]{0L};
            final Runnable resetConfirmLabel = () -> {
                if (stopPillView == chip) {
                    chip.setText(R.string.overlay_emergency_stop);
                }
            };
            final Runnable triggerEmergencyPause = () -> {
                mainHandler.removeCallbacks(resetConfirmLabel);
                McpBridgeService.setPaused(ctx, true);
                hide();
                try {
                    DeviceControlHelper.vibrate(ctx, 180L);
                } catch (Throwable ignored) {
                }
                android.widget.Toast.makeText(
                        ctx.getApplicationContext(),
                        R.string.toast_overlay_emergency_stopped,
                        android.widget.Toast.LENGTH_SHORT).show();
            };
            // Disabled timer-based long-press auto-trigger to prevent phantom pauses when fullscreen transitions drop ACTION_UP.
            // Stop pill now triggers strictly on intentional human double-tap.
            final Runnable longPressTask = () -> {
                humanDownAccepted[0] = false;
                longPressTriggered[0] = false;
            };
            chip.setOnTouchListener((v, ev) -> {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    humanDownAccepted[0] = isRealHumanTouch(ev);
                    longPressTriggered[0] = false;
                    mainHandler.removeCallbacks(longPressTask);
                    if (humanDownAccepted[0]) {
                        mainHandler.postDelayed(longPressTask, 500L);
                    }
                    return humanDownAccepted[0];
                }
                if (act == MotionEvent.ACTION_MOVE) {
                    if (!humanDownAccepted[0]) return false;
                    float x = ev.getX();
                    float y = ev.getY();
                    if (x < -12 * d || y < -12 * d || x > v.getWidth() + 12 * d || y > v.getHeight() + 12 * d) {
                        humanDownAccepted[0] = false;
                        mainHandler.removeCallbacks(longPressTask);
                    }
                    return true;
                }
                if (act == MotionEvent.ACTION_CANCEL) {
                    humanDownAccepted[0] = false;
                    longPressTriggered[0] = false;
                    mainHandler.removeCallbacks(longPressTask);
                    return false;
                }
                if (act == MotionEvent.ACTION_UP) {
                    mainHandler.removeCallbacks(longPressTask);
                    if (longPressTriggered[0]) {
                        longPressTriggered[0] = false;
                        return true;
                    }
                    boolean accepted = humanDownAccepted[0] && isRealHumanTouch(ev);
                    humanDownAccepted[0] = false;
                    if (!accepted) return false;
                    float x = ev.getX();
                    float y = ev.getY();
                    if (x < -12 * d || y < -12 * d || x > v.getWidth() + 12 * d || y > v.getHeight() + 12 * d) {
                        return false;
                    }
                    long now = SystemClock.uptimeMillis();
                    if (lastTapUpMs[0] > 0L && (now - lastTapUpMs[0]) <= 650L) {
                        lastTapUpMs[0] = 0L;
                        triggerEmergencyPause.run();
                    } else {
                        lastTapUpMs[0] = now;
                        chip.setText(R.string.overlay_emergency_stop_confirm);
                        mainHandler.removeCallbacks(resetConfirmLabel);
                        mainHandler.postDelayed(resetConfirmLabel, 700L);
                    }
                    return true;
                }
                return humanDownAccepted[0];
            });
            int stopFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            if (touchPassthrough || tempHidden) {
                stopFlags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            }
            WindowManager.LayoutParams slp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    stopFlags,
                    PixelFormat.TRANSLUCENT);
            slp.gravity = Gravity.TOP | Gravity.END;
            slp.x = Math.round(10 * d);
            slp.y = Math.round(38 * d);
            slp.setTitle(WINDOW_TITLE);
            windowManager.addView(chip, slp);
            stopPillLp = slp;
            stopPillView = chip;
        } catch (Throwable ignored) {
            stopPillLp = null;
            stopPillView = null;
        }
    }

    private static void removeStopPillOnMain() {
        View sp = stopPillView;
        stopPillView = null;
        stopPillLp = null;
        if (sp != null && wm != null) {
            try {
                wm.removeViewImmediate(sp);
            } catch (Throwable ignored) {
                try {
                    wm.removeView(sp);
                } catch (Throwable ignored2) {
                }
            }
        }
    }

    private static void startAnimator(EdgeView view) {
        stopAnimator();
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(ROTATE_PERIOD_MS);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            if (activeView == view && !tempHidden) {
                view.invalidate();
            }
        });
        anim.start();
        glowAnimator = anim;
    }

    private static void stopAnimator() {
        ValueAnimator anim = glowAnimator;
        glowAnimator = null;
        if (anim != null) {
            try {
                anim.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void removeViewImmediate() {
        mainHandler.removeCallbacks(idleExpiryRunnable);
        mainHandler.removeCallbacks(hardRemoveRunnable);
        mainHandler.removeCallbacks(reattachStopPillRunnable);
        activeAppCtx = null;
        stopAnimator();
        fadingOut = false;
        removeStopPillOnMain();
        EdgeView v = activeView;
        WindowManager.LayoutParams lp = activeLp;
        activeView = null;
        activeLp = null;
        if (v != null && wm != null) {
            if (lp != null && lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
                try {
                    wm.updateViewLayout(v, lp);
                } catch (Throwable ignored) {
                }
            }
            try {
                wm.removeViewImmediate(v);
            } catch (Throwable ignored) {
                try {
                    wm.removeView(v);
                } catch (Throwable ignored2) {
                }
            }
        }
    }

    private static final class EdgeView extends View {
        private final float density;
        private final long createdAtMs;
        private final Path outlinePath = new Path();
        private final Path[] bandPaths = new Path[]{new Path()};
        private final Matrix sweepMatrix = new Matrix();
        private final Matrix pillSweepMatrix = new Matrix();
        private SweepGradient sweepShader;
        private SweepGradient pillSweepShader;
        private float lastPillCx = -1f;
        private float lastPillCy = -1f;
        private int lastW = -1;
        private float lastTl = -1f, lastTr = -1f, lastBr = -1f, lastBl = -1f;
        private int lastH = -1;
        private int navBottomInset = 0;

        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint toolBadgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint toolBadgeFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint toolBadgeStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint hintPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pillRect = new RectF();
        private final RectF toolBadgeRect = new RectF();
        private long lastTapUpMs = 0L;
        private float lastTapX = 0f;
        private float lastTapY = 0f;

        private String getStatusLabel() {
            String c = activeClientLabel;
            String base = (c == null || c.isEmpty()) ? getContext().getString(R.string.edge_controlling) : getContext().getString(R.string.edge_controlling_client_fmt, c);
            return activeBlackMode ? (base + "  ✕") : base;
        }

        EdgeView(Context ctx) {
            super(ctx);
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            this.density = dm.density;
            this.createdAtMs = SystemClock.uptimeMillis();

            haloPaint.setStyle(Paint.Style.STROKE);
            haloPaint.setStrokeCap(Paint.Cap.ROUND);
            haloPaint.setStrokeJoin(Paint.Join.ROUND);

            corePaint.setStyle(Paint.Style.STROKE);
            corePaint.setStrokeWidth(CORE_DP * density);
            corePaint.setStrokeCap(Paint.Cap.ROUND);
            corePaint.setStrokeJoin(Paint.Join.ROUND);

            pillPaint.setStyle(Paint.Style.FILL);
            pillPaint.setColor(LABEL_FILL);

            pillStrokePaint.setStyle(Paint.Style.STROKE);
            pillStrokePaint.setStrokeWidth(2.0f * density);

            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(LABEL_DOT);

            labelPaint.setColor(LABEL_TEXT);
            labelPaint.setTextSize(13.5f * dm.scaledDensity);
            labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

            toolBadgeFillPaint.setStyle(Paint.Style.FILL);
            toolBadgeFillPaint.setColor(Color.parseColor("#E01E3A5F"));

            toolBadgeStrokePaint.setStyle(Paint.Style.STROKE);
            toolBadgeStrokePaint.setColor(Color.parseColor("#CC38BDF8"));
            toolBadgeStrokePaint.setStrokeWidth(1.1f * density);

            toolBadgeTextPaint.setColor(Color.parseColor("#7DD3FC"));
            toolBadgeTextPaint.setTextSize(11.5f * dm.scaledDensity);
            toolBadgeTextPaint.setTypeface(Typeface.MONOSPACE);

            hintPaint.setColor(0x88E2E8F0);
            hintPaint.setTextSize(11.5f * dm.scaledDensity);
            hintPaint.setTextAlign(Paint.Align.CENTER);
            hintPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!activeBlackMode || touchPassthrough || tempHidden) {
                return false;
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                float x = event.getX();
                float y = event.getY();
                float pad = 12f * density;
                if (!pillRect.isEmpty()
                        && x >= pillRect.left - pad && x <= pillRect.right + pad
                        && y >= pillRect.top - pad && y <= pillRect.bottom + pad) {
                    lastTapUpMs = 0L;
                    dismissBlackModeByUser(getContext());
                    return true;
                }
                long now = SystemClock.uptimeMillis();
                float maxDist = 48f * density;
                float dx = x - lastTapX;
                float dy = y - lastTapY;
                if (lastTapUpMs > 0L && (now - lastTapUpMs) <= 360L && (dx * dx + dy * dy) <= maxDist * maxDist) {
                    lastTapUpMs = 0L;
                    dismissBlackModeByUser(getContext());
                } else {
                    lastTapUpMs = now;
                    lastTapX = x;
                    lastTapY = y;
                }
                return true;
            }
            return true;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            rebuildOutline(w, h, null);
        }

        @Override
        public WindowInsets onApplyWindowInsets(WindowInsets insets) {
            if (insets != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    navBottomInset = insets.getInsetsIgnoringVisibility(
                            WindowInsets.Type.navigationBars()).bottom;
                } else {
                    navBottomInset = insets.getStableInsetBottom();
                }
                rebuildOutline(getWidth(), getHeight(), insets);
            }
            return super.onApplyWindowInsets(insets);
        }

        private float resolveCornerRadius(WindowInsets wi, android.view.Display disp, int pos, float fallback) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (wi != null) {
                    RoundedCorner rc = wi.getRoundedCorner(pos);
                    if (rc != null) {
                        return Math.max(0f, rc.getRadius());
                    }
                }
                if (disp != null) {
                    RoundedCorner rc = disp.getRoundedCorner(pos);
                    if (rc != null) {
                        return Math.max(0f, rc.getRadius());
                    }
                }
            }
            return fallback;
        }

        private void rebuildOutline(int w, int h, WindowInsets latestInsets) {
            if (w <= 0 || h <= 0) return;

            float defaultRadius = 32f * density;
            WindowInsets wi = latestInsets != null ? latestInsets : getRootWindowInsets();
            android.view.Display disp = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    disp = getDisplay();
                    if (disp == null) {
                        android.hardware.display.DisplayManager dm =
                                (android.hardware.display.DisplayManager) getContext().getSystemService(Context.DISPLAY_SERVICE);
                        if (dm != null) disp = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
                    }
                } catch (Throwable ignored) {
                }
            }
            float tl = resolveCornerRadius(wi, disp, RoundedCorner.POSITION_TOP_LEFT, defaultRadius);
            float tr = resolveCornerRadius(wi, disp, RoundedCorner.POSITION_TOP_RIGHT, defaultRadius);
            float br = resolveCornerRadius(wi, disp, RoundedCorner.POSITION_BOTTOM_RIGHT, defaultRadius);
            float bl = resolveCornerRadius(wi, disp, RoundedCorner.POSITION_BOTTOM_LEFT, defaultRadius);

            if (w == lastW && h == lastH && sweepShader != null
                    && tl == lastTl && tr == lastTr && br == lastBr && bl == lastBl) {
                return;
            }
            lastW = w;
            lastH = h;
            lastTl = tl;
            lastTr = tr;
            lastBr = br;
            lastBl = bl;

            float pad = 1.5f * density;
            RectF rect = new RectF(pad, pad, w - pad, h - pad);
            float oTl = Math.max(0f, tl - pad);
            float oTr = Math.max(0f, tr - pad);
            float oBr = Math.max(0f, br - pad);
            float oBl = Math.max(0f, bl - pad);
            float[] radii = {oTl, oTl, oTr, oTr, oBr, oBr, oBl, oBl};
            outlinePath.reset();
            outlinePath.addRoundRect(rect, radii, Path.Direction.CW);

            for (int i = 0; i < bandPaths.length; i++) {
                float bp = BAND_PAD_DP[i] * density;
                RectF brRect = new RectF(bp, bp, w - bp, h - bp);
                float rTl = Math.max(0f, tl - bp);
                float rTr = Math.max(0f, tr - bp);
                float rBr = Math.max(0f, br - bp);
                float rBl = Math.max(0f, bl - bp);
                float[] bRadii = {rTl, rTl, rTr, rTr, rBr, rBr, rBl, rBl};
                bandPaths[i].reset();
                bandPaths[i].addRoundRect(brRect, bRadii, Path.Direction.CW);
            }

            sweepShader = new SweepGradient(w * 0.5f, h * 0.5f, GEMINI_COLORS, GEMINI_POS);
            haloPaint.setShader(sweepShader);
            corePaint.setShader(sweepShader);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (tempHidden) return;

            long now = SystemClock.uptimeMillis();
            if (now > leaseExpiresAtMs && !fadingOut) {
                fadingOut = true;
                fadeOutStartMs = now;
            }

            float masterAlpha;
            if (fadingOut) {
                float t = (now - fadeOutStartMs) / (float) FADE_OUT_MS;
                if (t >= 1f) {
                    post(EdgeLightingOverlay::removeViewImmediate);
                    return;
                }
                masterAlpha = 1f - t;
            } else {
                masterAlpha = 1f;
            }

            if (activeBlackMode) {
                canvas.drawColor(Color.argb(Math.round(255 * masterAlpha), 0, 0, 0));
            }
            if (!activeEdgeMode && !activeBlackMode) {
                return;
            }

            float angle = ((now % ROTATE_PERIOD_MS) / (float) ROTATE_PERIOD_MS) * 360f;

            if (activeEdgeMode && sweepShader != null) {
                // Rotate Gemini-style SweepGradient smoothly around screen center
                sweepMatrix.setRotate(angle, getWidth() * 0.5f, getHeight() * 0.5f);
                sweepShader.setLocalMatrix(sweepMatrix);

                boolean boosted = now < actionBoostUntilMs;
                float boostMul = boosted ? 1.25f : 1.0f;

                // 1. Soft inward-radiating Google AI edge glow bands
                for (int i = 0; i < bandPaths.length; i++) {
                    haloPaint.setStrokeWidth(BAND_WIDTH_DP[i] * density);
                    haloPaint.setAlpha(Math.min(255, Math.round(255 * BAND_ALPHA[i] * masterAlpha * boostMul)));
                    canvas.drawPath(bandPaths[i], haloPaint);
                }

                // 2. Crisp bright inner core rim
                corePaint.setAlpha(Math.min(255, Math.round(255 * masterAlpha)));
                canvas.drawPath(outlinePath, corePaint);
            }

            // 3. Dynamic Island-style status pill ("<client> · [tool]" or "A11yMCP 제어 중") with rotating Gemini rim
            String curTool = activeToolLabel;
            boolean hasTool = curTool != null && !curTool.isEmpty();
            String statusLabel;
            if (hasTool) {
                String c = activeClientLabel;
                statusLabel = (c != null && !c.isEmpty()) ? c : "A11yMCP";
            } else {
                statusLabel = getStatusLabel();
            }
            String closeSuffix = (hasTool && activeBlackMode) ? "  ✕" : "";

            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float textH = fm.descent - fm.ascent;
            Paint.FontMetrics tfm = toolBadgeTextPaint.getFontMetrics();
            float toolTextH = tfm.descent - tfm.ascent;

            float dotR = 4.2f * density;
            float padX = 14f * density;
            float padY = 8f * density;
            float gap = 8f * density;
            float badgePadX = 8f * density;
            float badgePadY = 3.5f * density;
            float sepGap = 7f * density;

            float maxPillW = Math.max(160f * density, getWidth() - 28f * density);
            float labelW = labelPaint.measureText(statusLabel);
            float closeW = closeSuffix.isEmpty() ? 0f : labelPaint.measureText(closeSuffix);
            float sepW = hasTool ? labelPaint.measureText("·") : 0f;
            float toolTextW = hasTool ? toolBadgeTextPaint.measureText(curTool) : 0f;
            float badgeW = hasTool ? (toolTextW + badgePadX * 2) : 0f;
            float badgeH = Math.max(22f * density, toolTextH + badgePadY * 2);

            float pillW = padX * 2 + dotR * 2 + gap + labelW
                    + (hasTool ? (sepGap + sepW + sepGap + badgeW) : 0f) + closeW;
            if (pillW > maxPillW && hasTool) {
                float availTool = maxPillW - (padX * 2 + dotR * 2 + gap + labelW + sepGap * 2 + sepW + badgePadX * 2 + closeW);
                if (availTool >= 40f * density) {
                    curTool = android.text.TextUtils.ellipsize(curTool, toolBadgeTextPaint, availTool, android.text.TextUtils.TruncateAt.END).toString();
                    toolTextW = toolBadgeTextPaint.measureText(curTool);
                    badgeW = toolTextW + badgePadX * 2;
                    pillW = padX * 2 + dotR * 2 + gap + labelW + sepGap * 2 + sepW + badgeW + closeW;
                } else {
                    hasTool = false;
                    statusLabel = getStatusLabel();
                    labelW = labelPaint.measureText(statusLabel);
                    pillW = Math.min(maxPillW, padX * 2 + dotR * 2 + gap + labelW);
                }
            }
            float pillH = Math.max(36f * density, Math.max(textH + padY * 2, badgeH + 10f * density));

            float cx = getWidth() * 0.5f;
            float bottomBase = getHeight() - Math.max(navBottomInset, (int) (18f * density)) - 18f * density;
            pillRect.set(cx - pillW * 0.5f, bottomBase - pillH, cx + pillW * 0.5f, bottomBase);
            float pillRadius = pillH * 0.5f;

            float pillCx = pillRect.centerX();
            float pillCy = pillRect.centerY();
            if (pillSweepShader == null || Math.abs(pillCx - lastPillCx) > 0.5f || Math.abs(pillCy - lastPillCy) > 0.5f) {
                lastPillCx = pillCx;
                lastPillCy = pillCy;
                pillSweepShader = new SweepGradient(pillCx, pillCy, GEMINI_COLORS, GEMINI_POS);
                pillStrokePaint.setShader(pillSweepShader);
            }
            pillSweepMatrix.setRotate(angle, pillCx, pillCy);
            pillSweepShader.setLocalMatrix(pillSweepMatrix);

            pillPaint.setAlpha(Math.round(Color.alpha(LABEL_FILL) * masterAlpha));
            canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillPaint);

            pillStrokePaint.setAlpha(Math.round(255 * masterAlpha));
            canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillStrokePaint);

            float cursorX = pillRect.left + padX;
            dotPaint.setAlpha(Math.round(255 * masterAlpha));
            canvas.drawCircle(cursorX + dotR, pillRect.centerY(), dotR, dotPaint);
            cursorX += dotR * 2 + gap;

            labelPaint.setAlpha(Math.round(255 * masterAlpha));
            float textY = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(statusLabel, cursorX, textY, labelPaint);
            cursorX += labelW;

            if (hasTool) {
                cursorX += sepGap;
                labelPaint.setAlpha(Math.round(150 * masterAlpha));
                canvas.drawText("·", cursorX, textY, labelPaint);
                cursorX += sepW + sepGap;

                float bTop = pillRect.centerY() - badgeH * 0.5f;
                toolBadgeRect.set(cursorX, bTop, cursorX + badgeW, bTop + badgeH);
                float bRad = 7f * density;
                toolBadgeFillPaint.setAlpha(Math.round(224 * masterAlpha));
                canvas.drawRoundRect(toolBadgeRect, bRad, bRad, toolBadgeFillPaint);
                toolBadgeStrokePaint.setAlpha(Math.round(204 * masterAlpha));
                canvas.drawRoundRect(toolBadgeRect, bRad, bRad, toolBadgeStrokePaint);

                toolBadgeTextPaint.setAlpha(Math.round(255 * masterAlpha));
                float toolTextY = pillRect.centerY() - (tfm.ascent + tfm.descent) * 0.5f;
                canvas.drawText(curTool, cursorX + badgePadX, toolTextY, toolBadgeTextPaint);
                cursorX += badgeW;

                if (!closeSuffix.isEmpty()) {
                    labelPaint.setAlpha(Math.round(255 * masterAlpha));
                    canvas.drawText(closeSuffix, cursorX, textY, labelPaint);
                }
            }

            if (activeBlackMode) {
                hintPaint.setAlpha(Math.round(0x88 * masterAlpha));
                canvas.drawText(getContext().getString(R.string.edge_dismiss_hint), cx, pillRect.top - 10f * density, hintPaint);
            }
        }
    }
}
