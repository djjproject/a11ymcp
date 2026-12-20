package com.djjproject.a11ymcp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/**
 * Human-in-the-loop handover overlay (a11y_handover) for CAPTCHA, OTP, biometric,
 * or login screens. Draws a non-blocking top banner so the user can freely interact
 * with the underlying app, then tap [Done (Resume AI)] or [Cancel].
 */
public final class HumanHandoverHelper {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WindowManager activeWm;
    private static View activeView;

    private HumanHandoverHelper() {
    }

    private static void dismissOnMain() {
        if (activeWm != null && activeView != null) {
            try {
                activeWm.removeViewImmediate(activeView);
            } catch (Throwable ignored) {
            }
        }
        activeWm = null;
        activeView = null;
    }

    public static JSONObject requestHandover(Context ctx, String reason, int timeoutSec) throws Exception {
        long t0 = System.currentTimeMillis();
        int clampedSec = Math.max(10, Math.min(300, timeoutSec > 0 ? timeoutSec : 120));
        String safeReason = (reason != null && !reason.trim().isEmpty())
                ? reason.trim()
                : ctx.getString(R.string.handover_default_reason);

        boolean canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(ctx.getApplicationContext());
        McpAccessibilityService a11ySvc = McpAccessibilityService.getInstance();
        if (!canOverlay && a11ySvc == null) {
            JSONObject err = new JSONObject();
            err.put("ok", false);
            err.put("status", "unavailable");
            err.put("error_code", "overlay_unavailable");
            err.put("error", "Neither overlay permission nor AccessibilityService is available for handover banner.");
            return err;
        }

        // Pause edge glow while user interacts directly
        EdgeLightingOverlay.hide();

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> decision = new AtomicReference<>("timeout");
        AtomicReference<String> drawErr = new AtomicReference<>("");

        MAIN.post(() -> {
            try {
                dismissOnMain();
                Context baseCtx = canOverlay ? ctx.getApplicationContext() : a11ySvc;
                int winType = canOverlay
                        ? (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE)
                        : WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
                Context uiCtx = baseCtx;
                if (canOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        uiCtx = baseCtx.createWindowContext(winType, null);
                    } catch (Throwable ignored) {
                        uiCtx = baseCtx;
                    }
                }
                WindowManager wm = (WindowManager) uiCtx.getSystemService(Context.WINDOW_SERVICE);
                if (wm == null) {
                    drawErr.set("window_manager_unavailable");
                    latch.countDown();
                    return;
                }

                float d = uiCtx.getResources().getDisplayMetrics().density;
                int dp10 = Math.round(10 * d);
                int dp12 = Math.round(12 * d);
                int dp14 = Math.round(14 * d);

                LinearLayout root = new LinearLayout(uiCtx);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setPadding(dp12, dp10, dp12, Math.round(6 * d));

                LinearLayout card = new LinearLayout(uiCtx);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp14, dp12, dp14, dp12);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.parseColor("#F2141923"));
                bg.setCornerRadius(Math.round(16 * d));
                bg.setStroke(Math.max(1, Math.round(1.5f * d)), Color.parseColor("#10B981"));
                card.setBackground(bg);

                TextView tvTitle = new TextView(uiCtx);
                tvTitle.setText(uiCtx.getString(R.string.handover_title));
                tvTitle.setTextColor(Color.parseColor("#34D399"));
                tvTitle.setTextSize(13.5f);
                tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
                card.addView(tvTitle);

                TextView tvReason = new TextView(uiCtx);
                tvReason.setText(safeReason);
                tvReason.setTextColor(Color.WHITE);
                tvReason.setTextSize(13f);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = Math.round(4 * d);
                card.addView(tvReason, rlp);

                LinearLayout row = new LinearLayout(uiCtx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                blp.topMargin = dp10;
                card.addView(row, blp);

                Button btnResume = makeBtn(uiCtx, uiCtx.getString(R.string.handover_btn_resume), "#10B981", d);
                btnResume.setOnClickListener(v -> {
                    decision.set("resumed");
                    dismissOnMain();
                    latch.countDown();
                });
                LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, Math.round(38 * d), 1.4f);
                lp1.rightMargin = Math.round(8 * d);
                row.addView(btnResume, lp1);

                Button btnCancel = makeBtn(uiCtx, uiCtx.getString(R.string.handover_btn_cancel), "#EF4444", d);
                btnCancel.setOnClickListener(v -> {
                    decision.set("cancelled");
                    dismissOnMain();
                    latch.countDown();
                });
                row.addView(btnCancel, new LinearLayout.LayoutParams(0, Math.round(38 * d), 1f));

                root.addView(card, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    root.setOnApplyWindowInsetsListener((v, insets) -> {
                        int topInset = insets.getInsets(WindowInsets.Type.statusBars()).top;
                        v.setPadding(dp12, dp10 + topInset, dp12, Math.round(6 * d));
                        return insets;
                    });
                }

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        winType,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP;
                lp.setTitle(EdgeLightingOverlay.WINDOW_TITLE);

                wm.addView(root, lp);
                activeWm = wm;
                activeView = root;
            } catch (Throwable t) {
                drawErr.set(t.getMessage() != null ? t.getMessage() : "draw_failed");
                latch.countDown();
            }
        });

        boolean completed = latch.await(clampedSec, TimeUnit.SECONDS);
        if (!completed) {
            MAIN.post(HumanHandoverHelper::dismissOnMain);
        }
        long elapsed = System.currentTimeMillis() - t0;

        JSONObject out = new JSONObject();
        if (!drawErr.get().isEmpty()) {
            out.put("ok", false);
            out.put("status", "error");
            out.put("error_code", "handover_draw_failed");
            out.put("error", drawErr.get());
            return out;
        }
        String st = completed ? decision.get() : "timeout";
        out.put("status", st);
        out.put("elapsed_ms", elapsed);
        if ("resumed".equals(st)) {
            out.put("ok", true);
        } else if ("cancelled".equals(st)) {
            out.put("ok", false);
            out.put("error_code", "user_cancelled");
            out.put("error", "User cancelled the task during manual handover.");
        } else {
            out.put("ok", false);
            out.put("error_code", "handover_timeout");
            out.put("error", "Timed out waiting for user to finish manual handover (" + clampedSec + "s).");
        }
        return out;
    }

    private static Button makeBtn(Context ctx, String text, String bgHex, float d) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12.5f);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(Math.round(10 * d));
        b.setBackground(gd);
        return b;
    }
}
