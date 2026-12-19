package com.djjproject.a11ymcp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/**
 * Click-through target pointer + non-blocking action banner for human-in-the-loop
 * steps (CAPTCHA, 2FA, biometric prompts, manual confirmation).
 */
public final class UserGuideOverlay {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private UserGuideOverlay() {
    }

    private static final class PointerView extends View {
        private final float targetX;
        private final float targetY;
        private final String label;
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
            float d = getResources().getDisplayMetrics().density;
            float baseR = 22f * d;
            float pulseR = baseR + pulse * 26f * d;
            int alpha = Math.max(0, Math.min(255, (int) ((1.0f - pulse) * 230)));
            ringOuter.setAlpha(alpha);
            canvas.drawCircle(targetX, targetY, pulseR, ringOuter);
            canvas.drawCircle(targetX, targetY, baseR, ringInner);
            canvas.drawCircle(targetX, targetY, 5f * d, dotPaint);
            if (!label.isEmpty()) {
                float tw = labelTextPaint.measureText(label);
                float padH = 10f * d;
                float boxW = tw + padH * 2f;
                float boxH = 26f * d;
                float bx = Math.max(8f * d, Math.min(getWidth() - boxW - 8f * d, targetX - boxW * 0.5f));
                float by = targetY - baseR - boxH - 10f * d;
                if (by < 24f * d) {
                    by = targetY + baseR + 10f * d;
                }
                android.graphics.RectF rect = new android.graphics.RectF(bx, by, bx + boxW, by + boxH);
                canvas.drawRoundRect(rect, 13f * d, 13f * d, labelBgPaint);
                Paint.FontMetrics fm = labelTextPaint.getFontMetrics();
                float textY = rect.centerY() - (fm.ascent + fm.descent) * 0.5f;
                canvas.drawText(label, bx + padH, textY, labelTextPaint);
            }
        }
    }

    public static JSONObject showAndWait(
            Context rawCtx, float x, float y, String message, int timeoutSec) {
        return showAndWait(rawCtx, x, y, message, "", "", -1f, -1f, "auto", timeoutSec);
    }

    public static JSONObject showAndWait(
            Context rawCtx,
            float x,
            float y,
            String message,
            String title,
            String pointerLabel,
            float bannerX,
            float bannerY,
            String bannerPosition,
            int timeoutSec) {
        JSONObject out = new JSONObject();
        long t0 = System.currentTimeMillis();
        try {
            Context ctx = rawCtx.getApplicationContext();
            if (!Settings.canDrawOverlays(ctx) && ShizukuBridge.hasPermission()) {
                ShizukuBridge.execShell(ctx,
                        "appops set " + ctx.getPackageName() + " SYSTEM_ALERT_WINDOW allow");
                try {
                    Thread.sleep(150L);
                } catch (InterruptedException ignored) {
                }
            }
            if (!Settings.canDrawOverlays(ctx)) {
                out.put("ok", false);
                out.put("error_code", "overlay_permission_required");
                out.put("error", "SYSTEM_ALERT_WINDOW permission is required for a11y_guide_user.");
                return out;
            }

            final int clampedTimeout = Math.max(10, Math.min(300, timeoutSec > 0 ? timeoutSec : 90));
            final String msg = (message != null && !message.trim().isEmpty())
                    ? message.trim()
                    : "표시된 위치를 조작한 뒤 완료를 눌러주세요.";

            final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) {
                out.put("ok", false);
                out.put("error", "WindowManager unavailable.");
                return out;
            }

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            final float d = dm.density;
            final int screenH = dm.heightPixels > 0 ? dm.heightPixels : 1920;
            final boolean showPointer = x >= 0f && y >= 0f;
            final boolean hasCustomBannerCoords = bannerX >= 0f || bannerY >= 0f;
            final String normPos = bannerPosition != null ? bannerPosition.trim().toLowerCase(java.util.Locale.US) : "auto";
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
                bannerGravity = (showPointer && y < screenH * 0.45f)
                        ? (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL)
                        : (Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            }

            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicReference<String> statusRef = new AtomicReference<>("timeout");
            final AtomicReference<View> pointerRef = new AtomicReference<>(null);
            final AtomicReference<View> bannerRef = new AtomicReference<>(null);
            final AtomicReference<String> addErrRef = new AtomicReference<>(null);

            final int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            CountDownLatch addedLatch = new CountDownLatch(1);
            MAIN.post(() -> {
                try {
                    if (showPointer) {
                        PointerView pv = new PointerView(ctx, x, y, pointerLabel);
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
                        wm.addView(pv, pLp);
                        pointerRef.set(pv);
                    }

                    LinearLayout banner = new LinearLayout(ctx);
                    banner.setOrientation(LinearLayout.HORIZONTAL);
                    banner.setGravity(Gravity.CENTER_VERTICAL);
                    int padH = Math.round(14f * d);
                    int padV = Math.round(10f * d);
                    banner.setPadding(padH, padV, padH, padV);
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(0xEE181C24);
                    bg.setCornerRadius(16f * d);
                    bg.setStroke(Math.round(1.5f * d), 0xFF00E5FF);
                    banner.setBackground(bg);

                    LinearLayout textCol = new LinearLayout(ctx);
                    textCol.setOrientation(LinearLayout.VERTICAL);
                    String cleanTitle = title != null ? title.trim() : "";
                    if (!cleanTitle.isEmpty()) {
                        TextView tvTitle = new TextView(ctx);
                        tvTitle.setText(cleanTitle);
                        tvTitle.setTextColor(0xFF38BDF8);
                        tvTitle.setTextSize(13f);
                        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                        tvTitle.setMaxWidth(Math.round(210f * d));
                        textCol.addView(tvTitle);
                    }
                    TextView tv = new TextView(ctx);
                    tv.setText(msg);
                    tv.setTextColor(Color.WHITE);
                    tv.setTextSize(13f);
                    tv.setMaxWidth(Math.round(210f * d));
                    textCol.addView(tv);
                    LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    tvLp.rightMargin = Math.round(10f * d);
                    banner.addView(textCol, tvLp);

                    Button btnDone = makeActionButton(ctx, "완료", 0xFF00C853, Color.WHITE, d);
                    btnDone.setOnClickListener(v -> {
                        statusRef.set("completed");
                        latch.countDown();
                    });
                    LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    doneLp.rightMargin = Math.round(6f * d);
                    banner.addView(btnDone, doneLp);

                    Button btnCancel = makeActionButton(ctx, "취소", 0xFF455A64, Color.WHITE, d);
                    btnCancel.setOnClickListener(v -> {
                        statusRef.set("cancelled");
                        latch.countDown();
                    });
                    banner.addView(btnCancel);

                    WindowManager.LayoutParams bLp = new WindowManager.LayoutParams(
                            WindowManager.LayoutParams.WRAP_CONTENT,
                            WindowManager.LayoutParams.WRAP_CONTENT,
                            overlayType,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                            PixelFormat.TRANSLUCENT);
                    bLp.gravity = bannerGravity;
                    if (hasCustomBannerCoords) {
                        bLp.x = Math.max(0, Math.round(bannerX >= 0f ? bannerX : 16f * d));
                        bLp.y = Math.max(0, Math.round(bannerY >= 0f ? bannerY : 48f * d));
                    } else if ("center".equals(normPos)) {
                        bLp.y = 0;
                    } else {
                        bLp.y = Math.round(48f * d);
                    }
                    banner.setOnTouchListener(new View.OnTouchListener() {
                        float downRawX, downRawY;
                        int startX, startY;
                        boolean dragging;

                        @Override
                        public boolean onTouch(View v, android.view.MotionEvent ev) {
                            switch (ev.getActionMasked()) {
                                case android.view.MotionEvent.ACTION_DOWN:
                                    downRawX = ev.getRawX();
                                    downRawY = ev.getRawY();
                                    startX = bLp.x;
                                    startY = bLp.y;
                                    dragging = false;
                                    return true;
                                case android.view.MotionEvent.ACTION_MOVE:
                                    float dx = ev.getRawX() - downRawX;
                                    float dy = ev.getRawY() - downRawY;
                                    if (!dragging && (Math.abs(dx) > 6f * d || Math.abs(dy) > 6f * d)) {
                                        dragging = true;
                                    }
                                    if (dragging) {
                                        if ((bLp.gravity & Gravity.START) == Gravity.START) {
                                            bLp.x = startX + Math.round(dx);
                                        }
                                        if ((bLp.gravity & Gravity.BOTTOM) == Gravity.BOTTOM) {
                                            bLp.y = Math.max(0, startY - Math.round(dy));
                                        } else {
                                            bLp.y = startY + Math.round(dy);
                                        }
                                        try {
                                            wm.updateViewLayout(banner, bLp);
                                        } catch (Throwable ignored) {
                                        }
                                    }
                                    return true;
                            }
                            return false;
                        }
                    });
                    wm.addView(banner, bLp);
                    bannerRef.set(banner);
                } catch (Throwable t) {
                    addErrRef.set(String.valueOf(t.getMessage()));
                    latch.countDown();
                } finally {
                    addedLatch.countDown();
                }
            });

            addedLatch.await(3, TimeUnit.SECONDS);
            if (addErrRef.get() != null) {
                removeViews(wm, pointerRef.get(), bannerRef.get());
                out.put("ok", false);
                out.put("error", "Failed to show guide overlay: " + addErrRef.get());
                return out;
            }

            try {
                latch.await(clampedTimeout, TimeUnit.SECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                statusRef.set("cancelled");
            } finally {
                removeViews(wm, pointerRef.get(), bannerRef.get());
            }

            String status = statusRef.get();
            long elapsed = System.currentTimeMillis() - t0;
            out.put("ok", "completed".equals(status));
            out.put("status", status);
            out.put("elapsed_ms", elapsed);
            return out;
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    private static Button makeActionButton(Context ctx, String text, int bgColor, int fgColor, float d) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(fgColor);
        b.setTextSize(12f);
        b.setTypeface(null, Typeface.BOLD);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinimumHeight(0);
        int ph = Math.round(12f * d);
        int pv = Math.round(6f * d);
        b.setPadding(ph, pv, ph, pv);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(10f * d);
        b.setBackground(gd);
        return b;
    }

    private static void removeViews(WindowManager wm, View pointer, View banner) {
        MAIN.post(() -> {
            if (pointer != null) {
                try {
                    wm.removeViewImmediate(pointer);
                } catch (Throwable ignored) {
                }
            }
            if (banner != null) {
                try {
                    wm.removeViewImmediate(banner);
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
