package com.djjproject.a11ymcp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/**
 * Non-blocking bottom result summary sheet drawn via TYPE_APPLICATION_OVERLAY
 * using createWindowContext() (Android 11+) and WindowInsets, with automatic
 * notification fallback when overlay permission is missing or drawing fails.
 */
public final class TaskResultSheetHelper {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WindowManager activeWm;
    private static View activeView;
    private static Runnable activeDismissTask;

    private TaskResultSheetHelper() {
    }

    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            this.maxHeightPx = Math.max(1, maxHeightPx);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int cappedSpec = View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, cappedSpec);
        }
    }

    public static void dismiss() {
        MAIN.post(TaskResultSheetHelper::dismissOnMain);
    }

    private static void dismissOnMain() {
        if (activeDismissTask != null) {
            MAIN.removeCallbacks(activeDismissTask);
            activeDismissTask = null;
        }
        if (activeWm != null && activeView != null) {
            try {
                activeWm.removeViewImmediate(activeView);
            } catch (Throwable ignored) {
            }
        }
        activeWm = null;
        activeView = null;
    }

    public static JSONObject show(
            Context ctx,
            String title,
            String body,
            String subtitle,
            String copyText,
            long autoDismissMs) throws Exception {
        JSONObject out = new JSONObject();
        String safeTitle = (title != null && !title.trim().isEmpty())
                ? title.trim() : ctx.getString(R.string.result_sheet_default_title);
        String safeBody = body != null ? body : "";
        String safeSub = subtitle != null ? subtitle.trim() : "";
        String safeCopy = (copyText != null && !copyText.isEmpty()) ? copyText : safeBody;

        boolean canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(ctx.getApplicationContext());
        if (!canOverlay) {
            DeviceControlHelper.showNotification(ctx, safeTitle, safeBody, 9102);
            out.put("ok", true);
            out.put("shown", false);
            out.put("fallback_notified", true);
            out.put("reason", "overlay_permission_missing");
            return out;
        }

        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean drawn = new AtomicBoolean(false);
        AtomicReference<String> errRef = new AtomicReference<>("");

        MAIN.post(() -> {
            try {
                dismissOnMain();
                Context appCtx = ctx.getApplicationContext();
                int winType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                Context uiCtx = appCtx;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        uiCtx = appCtx.createWindowContext(winType, null);
                    } catch (Throwable ignored) {
                        uiCtx = appCtx;
                    }
                }
                WindowManager wm = (WindowManager) uiCtx.getSystemService(Context.WINDOW_SERVICE);
                if (wm == null) {
                    errRef.set("window_manager_unavailable");
                    latch.countDown();
                    return;
                }

                DisplayMetrics dm = uiCtx.getResources().getDisplayMetrics();
                float density = dm.density;
                int screenH = dm.heightPixels > 0 ? dm.heightPixels : Math.round(720 * density);
                int maxBodyScrollH = Math.max(
                        Math.round(140 * density),
                        Math.min(Math.round(300 * density), Math.round(screenH * 0.42f)));
                int dp10 = Math.round(10 * density);
                int dp12 = Math.round(12 * density);
                int dp16 = Math.round(16 * density);
                int dp18 = Math.round(18 * density);
                int dp20 = Math.round(20 * density);

                LinearLayout root = new LinearLayout(uiCtx);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setPadding(dp12, dp10, dp12, dp16);

                LinearLayout card = new LinearLayout(uiCtx);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp18, dp16, dp18, dp16);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.parseColor("#F2181C24"));
                bg.setCornerRadius(dp20);
                bg.setStroke(Math.max(1, Math.round(density)), Color.parseColor("#3B82F6"));
                card.setBackground(bg);

                // Header row: title + always-visible top-right close button (✕)
                LinearLayout headerRow = new LinearLayout(uiCtx);
                headerRow.setOrientation(LinearLayout.HORIZONTAL);
                headerRow.setGravity(Gravity.CENTER_VERTICAL);

                TextView tvTitle = new TextView(uiCtx);
                tvTitle.setText(safeTitle);
                tvTitle.setTextColor(Color.WHITE);
                tvTitle.setTextSize(16f);
                tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
                LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                titleLp.rightMargin = Math.round(8 * density);
                headerRow.addView(tvTitle, titleLp);

                TextView btnTopClose = new TextView(uiCtx);
                btnTopClose.setText("✕");
                btnTopClose.setTextColor(Color.parseColor("#E5E7EB"));
                btnTopClose.setTextSize(15f);
                btnTopClose.setTypeface(null, android.graphics.Typeface.BOLD);
                btnTopClose.setGravity(Gravity.CENTER);
                btnTopClose.setContentDescription(uiCtx.getString(R.string.btn_close));
                GradientDrawable closeBg = new GradientDrawable();
                closeBg.setShape(GradientDrawable.OVAL);
                closeBg.setColor(Color.parseColor("#33FFFFFF"));
                btnTopClose.setBackground(closeBg);
                btnTopClose.setClickable(true);
                btnTopClose.setFocusable(true);
                btnTopClose.setOnClickListener(v -> dismissOnMain());
                int closeSize = Math.round(32 * density);
                headerRow.addView(btnTopClose, new LinearLayout.LayoutParams(closeSize, closeSize));

                card.addView(headerRow, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

                if (!safeSub.isEmpty()) {
                    TextView tvSub = new TextView(uiCtx);
                    tvSub.setText(safeSub);
                    tvSub.setTextColor(Color.parseColor("#93C5FD"));
                    tvSub.setTextSize(12f);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    slp.topMargin = Math.round(3 * density);
                    card.addView(tvSub, slp);
                }

                if (!safeBody.isEmpty()) {
                    MaxHeightScrollView sv = new MaxHeightScrollView(uiCtx, maxBodyScrollH);
                    sv.setVerticalScrollBarEnabled(true);
                    sv.setScrollbarFadingEnabled(false);
                    TextView tvBody = new TextView(uiCtx);
                    tvBody.setText(safeBody);
                    tvBody.setTextColor(Color.parseColor("#E5E7EB"));
                    tvBody.setTextSize(13.5f);
                    tvBody.setLineSpacing(Math.round(3 * density), 1f);
                    tvBody.setPadding(0, 0, Math.round(6 * density), 0);
                    sv.addView(tvBody, new ScrollView.LayoutParams(
                            ScrollView.LayoutParams.MATCH_PARENT,
                            ScrollView.LayoutParams.WRAP_CONTENT));
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    blp.topMargin = dp10;
                    card.addView(sv, blp);
                }

                LinearLayout btnRow = new LinearLayout(uiCtx);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = Math.round(14 * density);
                card.addView(btnRow, rlp);

                if (!safeCopy.isEmpty()) {
                    Button btnCopy = makeBtn(uiCtx, uiCtx.getString(R.string.result_sheet_copy), "#2563EB", density);
                    btnCopy.setOnClickListener(v -> {
                        try {
                            ClipboardManager cm = (ClipboardManager) appCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("a11ymcp_result", safeCopy));
                                Toast.makeText(appCtx, R.string.result_sheet_copied, Toast.LENGTH_SHORT).show();
                            }
                        } catch (Throwable ignored) {
                        }
                    });
                    LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, Math.round(40 * density), 1f);
                    lp1.rightMargin = Math.round(8 * density);
                    btnRow.addView(btnCopy, lp1);
                }

                Button btnClose = makeBtn(uiCtx, uiCtx.getString(R.string.btn_close), "#374151", density);
                btnClose.setOnClickListener(v -> dismissOnMain());
                btnRow.addView(btnClose, new LinearLayout.LayoutParams(0, Math.round(40 * density), 1f));

                root.addView(card, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    root.setOnApplyWindowInsetsListener((v, insets) -> {
                        int statusTop = insets.getInsets(WindowInsets.Type.statusBars()).top;
                        int navBottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                        v.setPadding(dp12, dp10 + statusTop, dp12, dp16 + navBottom);
                        return insets;
                    });
                }

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        winType,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.BOTTOM;

                wm.addView(root, lp);
                activeWm = wm;
                activeView = root;
                if (autoDismissMs > 0L) {
                    long delay = Math.min(60_000L, Math.max(1500L, autoDismissMs));
                    activeDismissTask = TaskResultSheetHelper::dismissOnMain;
                    MAIN.postDelayed(activeDismissTask, delay);
                }
                drawn.set(true);
            } catch (Throwable t) {
                errRef.set(t.getMessage() != null ? t.getMessage() : "draw_failed");
            } finally {
                latch.countDown();
            }
        });

        latch.await(3, TimeUnit.SECONDS);
        if (drawn.get()) {
            out.put("ok", true);
            out.put("shown", true);
            out.put("fallback_notified", false);
        } else {
            DeviceControlHelper.showNotification(ctx, safeTitle, safeBody, 9102);
            out.put("ok", true);
            out.put("shown", false);
            out.put("fallback_notified", true);
            out.put("reason", errRef.get().isEmpty() ? "draw_failed" : errRef.get());
        }
        return out;
    }

    private static Button makeBtn(Context ctx, String text, String bgHex, float density) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13f);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(Math.round(10 * density));
        b.setBackground(gd);
        return b;
    }
}
