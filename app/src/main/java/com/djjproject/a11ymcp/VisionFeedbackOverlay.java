package com.djjproject.a11ymcp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * Non-touchable visual feedback overlay used strictly during Local LLM Vision / Fast-Path execution:
 * 1) Glowing blue circular touch cursor at tapped coordinates.
 * 2) Target highlight rectangle + downward arrow + "Here/여기" callout badge for located UI items.
 */
public final class VisionFeedbackOverlay {

    public static final String WINDOW_TITLE = "A11yMCP VisionFeedbackOverlay";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WindowManager activeWm;
    private static View cursorView;
    private static View highlightView;

    private static final Runnable removeCursorRunnable = () -> {
        if (activeWm != null && cursorView != null) {
            try {
                activeWm.removeViewImmediate(cursorView);
            } catch (Throwable ignored) {
            }
        }
        cursorView = null;
    };

    private static final Runnable removeHighlightRunnable = () -> {
        if (activeWm != null && highlightView != null) {
            try {
                activeWm.removeViewImmediate(highlightView);
            } catch (Throwable ignored) {
            }
        }
        highlightView = null;
    };

    private VisionFeedbackOverlay() {
    }

    private static Context resolveOverlayContext(Context ctx, int[] outType) {
        if (ctx == null) return null;
        Context app = ctx.getApplicationContext();
        if (Build.VERSION.SDK_INT >= 26 && Settings.canDrawOverlays(app)) {
            outType[0] = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            return app;
        }
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc != null) {
            outType[0] = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
            return svc;
        }
        return null;
    }

    public static void showTouchCursor(Context ctx, int x, int y) {
        if (ctx == null || x < 0 || y < 0) return;
        int[] type = new int[1];
        Context wmCtx = resolveOverlayContext(ctx, type);
        if (wmCtx == null) return;

        MAIN.post(() -> {
            MAIN.removeCallbacks(removeCursorRunnable);
            removeCursorRunnable.run();

            WindowManager wm = (WindowManager) wmCtx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
            activeWm = wm;

            final float d = wmCtx.getResources().getDisplayMetrics().density;
            final int size = (int) (46 * d);

            View v = new View(wmCtx) {
                private final Paint outerRing = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint innerFill = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint coreDot = new Paint(Paint.ANTI_ALIAS_FLAG);

                {
                    outerRing.setStyle(Paint.Style.STROKE);
                    outerRing.setStrokeWidth(2.6f * d);
                    outerRing.setColor(0xE638BDF8);
                    innerFill.setStyle(Paint.Style.FILL);
                    innerFill.setColor(0x4438BDF8);
                    coreDot.setStyle(Paint.Style.FILL);
                    coreDot.setColor(0xFF60A5FA);
                }

                @Override
                protected void onDraw(Canvas canvas) {
                    float cx = getWidth() / 2f;
                    float cy = getHeight() / 2f;
                    float r = Math.min(cx, cy) - 3f * d;
                    canvas.drawCircle(cx, cy, r, innerFill);
                    canvas.drawCircle(cx, cy, r, outerRing);
                    canvas.drawCircle(cx, cy, 5.5f * d, coreDot);
                }
            };

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    size,
                    size,
                    type[0],
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.setTitle(WINDOW_TITLE);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = Math.max(0, x - size / 2);
            lp.y = Math.max(0, y - size / 2);

            try {
                wm.addView(v, lp);
                cursorView = v;
                v.setScaleX(0.6f);
                v.setScaleY(0.6f);
                v.setAlpha(0f);
                v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140L).start();
                MAIN.postDelayed(removeCursorRunnable, 900L);
            } catch (Throwable ignored) {
                cursorView = null;
            }
        });
    }

    public static void showTargetHighlight(Context ctx, int left, int top, int right, int bottom, String badgeText) {
        if (ctx == null || right <= left || bottom <= top) return;
        int[] type = new int[1];
        Context wmCtx = resolveOverlayContext(ctx, type);
        if (wmCtx == null) return;

        final String label = (badgeText != null && !badgeText.trim().isEmpty()) ? badgeText.trim() : "여기";
        MAIN.post(() -> {
            MAIN.removeCallbacks(removeHighlightRunnable);
            removeHighlightRunnable.run();

            WindowManager wm = (WindowManager) wmCtx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
            activeWm = wm;

            final float d = wmCtx.getResources().getDisplayMetrics().density;

            View v = new View(wmCtx) {
                private final Paint boxStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint boxFill = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint badgeBg = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint badgeTxt = new Paint(Paint.ANTI_ALIAS_FLAG);

                {
                    boxStroke.setStyle(Paint.Style.STROKE);
                    boxStroke.setStrokeWidth(3f * d);
                    boxStroke.setColor(0xFFEF4444);
                    boxFill.setStyle(Paint.Style.FILL);
                    boxFill.setColor(0x22EF4444);
                    arrowPaint.setStyle(Paint.Style.FILL_AND_STROKE);
                    arrowPaint.setStrokeWidth(2.6f * d);
                    arrowPaint.setColor(0xFFFBBF24);
                    badgeBg.setStyle(Paint.Style.FILL);
                    badgeBg.setColor(0xEEEF4444);
                    badgeTxt.setColor(Color.WHITE);
                    badgeTxt.setTextSize(12.5f * d);
                    badgeTxt.setFakeBoldText(true);
                    badgeTxt.setTextAlign(Paint.Align.CENTER);
                }

                @Override
                protected void onDraw(Canvas canvas) {
                    float pad = 4f * d;
                    RectF rect = new RectF(left - pad, top - pad, right + pad, bottom + pad);
                    float rad = 14f * d;
                    canvas.drawRoundRect(rect, rad, rad, boxFill);
                    canvas.drawRoundRect(rect, rad, rad, boxStroke);

                    // Downward amber arrow pointing to the top center of the highlight box
                    float cx = (left + right) / 2f;
                    float tipY = Math.max(26f * d, rect.top - 4f * d);
                    float stemTop = Math.max(6f * d, tipY - 22f * d);
                    canvas.drawLine(cx, stemTop, cx, tipY - 4f * d, arrowPaint);
                    Path tri = new Path();
                    tri.moveTo(cx, tipY);
                    tri.lineTo(cx - 7f * d, tipY - 10f * d);
                    tri.lineTo(cx + 7f * d, tipY - 10f * d);
                    tri.close();
                    canvas.drawPath(tri, arrowPaint);

                    // Compact callout badge ("여기") just below or above the box
                    float textW = badgeTxt.measureText(label);
                    float bw = textW + 20f * d;
                    float bh = 24f * d;
                    float bx = Math.max(8f * d, Math.min(getWidth() - bw - 8f * d, cx - bw / 2f));
                    float by = (rect.bottom + bh + 10f * d < getHeight())
                            ? (rect.bottom + 6f * d)
                            : Math.max(6f * d, stemTop - bh - 4f * d);
                    RectF pill = new RectF(bx, by, bx + bw, by + bh);
                    canvas.drawRoundRect(pill, bh / 2f, bh / 2f, badgeBg);
                    Paint.FontMetrics fm = badgeTxt.getFontMetrics();
                    float textY = pill.centerY() - (fm.ascent + fm.descent) / 2f;
                    canvas.drawText(label, pill.centerX(), textY, badgeTxt);
                }
            };

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type[0],
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.setTitle(WINDOW_TITLE);
            lp.gravity = Gravity.TOP | Gravity.START;

            try {
                wm.addView(v, lp);
                highlightView = v;
                v.setAlpha(0f);
                v.animate().alpha(1f).setDuration(180L).start();
                MAIN.postDelayed(removeHighlightRunnable, 3800L);
            } catch (Throwable ignored) {
                highlightView = null;
            }
        });
    }
}
