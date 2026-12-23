package com.djjproject.a11ymcp;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Full-cell 2x1 One UI squircle glass widget for toggling Shizuku ON/OFF directly from the home screen.
 * Automatically adapts to Light/Dark mode and stays in sync with Shizuku binder state.
 */
public class ShizukuToggleWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_TOGGLE = "com.djjproject.a11ymcp.action.WIDGET_TOGGLE_SHIZUKU";
    public static final String ACTION_REFRESH = "com.djjproject.a11ymcp.action.WIDGET_REFRESH_SHIZUKU";

    private static volatile boolean toggling = false;

    static boolean isToggling() {
        return toggling;
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        updateWidgets(context, appWidgetManager, appWidgetIds, toggling, null);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (ACTION_REFRESH.equals(action)) {
            requestUpdateAll(context);
        } else if (ACTION_TOGGLE.equals(action)) {
            handleToggle(context);
        }
    }

    public static void requestUpdateAll(Context rawCtx) {
        requestUpdateAll(rawCtx, null);
    }

    private static void requestUpdateAll(Context rawCtx, Boolean expectedRunning) {
        if (rawCtx == null) return;
        Context ctx = rawCtx.getApplicationContext();
        if (McpToolConfig.isLiteFlavor(ctx)) return;
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            if (mgr == null) return;
            ComponentName cn = new ComponentName(ctx, ShizukuToggleWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                updateWidgets(ctx, mgr, ids, toggling, expectedRunning);
            }
            ShizukuToggleMiniWidgetProvider.requestUpdateMiniAll(ctx, toggling, expectedRunning);
        } catch (Throwable ignored) {
        }
    }

    private void handleToggle(Context rawCtx) {
        final Context ctx = rawCtx.getApplicationContext();
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        if (McpToolConfig.isLiteFlavor(ctx)) return;

        String tok = ShizukuBridge.getShizukuAuthToken(ctx);
        if (tok == null || tok.trim().isEmpty()) {
            mainHandler.post(() -> Toast.makeText(
                    ctx, ctx.getString(R.string.toast_shizuku_token_empty), Toast.LENGTH_LONG).show());
            try {
                Intent open = new Intent(ctx, MainActivity.class);
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                open.putExtra(MainActivity.EXTRA_RETURN_TAB, "control");
                ctx.startActivity(open);
            } catch (Throwable ignored) {
            }
            return;
        }
        if (toggling) return;

        final boolean wasRunning = ShizukuBridge.isAvailable();
        final String act = wasRunning ? "stop" : "start";
        final String actLabel = ctx.getString(wasRunning ? R.string.btn_stop : R.string.btn_run);

        toggling = true;
        requestUpdateAll(ctx, null);
        mainHandler.post(() -> Toast.makeText(
                ctx, ctx.getString(R.string.toast_shizuku_toggling, actLabel), Toast.LENGTH_SHORT).show());

        final PendingResult pending = goAsync();
        new Thread(() -> {
            boolean ok = false;
            String err = "unknown";
            try {
                JSONObject out = ShizukuBridge.controlShizuku(
                        ctx, act, wasRunning ? 0 : 5000, !wasRunning, "");
                ok = out != null && out.optBoolean("ok", false);
                err = out != null ? out.optString("error", "") : "unknown";

                // Wait briefly for Shizuku binder teardown on stop so isAvailable() settles
                if (ok && wasRunning) {
                    long deadline = System.currentTimeMillis() + 1500L;
                    while (System.currentTimeMillis() < deadline && ShizukuBridge.isAvailable()) {
                        try {
                            Thread.sleep(150L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : "error";
            } finally {
                toggling = false;
                Boolean expected = ok ? Boolean.valueOf(!wasRunning) : null;
                requestUpdateAll(ctx, expected);
                // Safety delayed sync with actual live binder state
                mainHandler.postDelayed(() -> requestUpdateAll(ctx, null), 1200L);
                final boolean finalOk = ok;
                final String finalErr = err;
                mainHandler.post(() -> {
                    String msg = finalOk
                            ? ctx.getString(R.string.toast_shizuku_toggled, actLabel)
                            : (finalErr.isEmpty() || "unknown".equals(finalErr) || finalErr.contains("timeout")
                            ? ctx.getString(R.string.toast_shizuku_token_invalid, actLabel)
                            : ctx.getString(R.string.toast_shizuku_toggle_fail, actLabel, finalErr));
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
                });
                if (pending != null) {
                    try {
                        pending.finish();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "widget-shizuku-toggle").start();
    }

    private static void updateWidgets(
            Context ctx,
            AppWidgetManager mgr,
            int[] appWidgetIds,
            boolean busy,
            Boolean expectedRunning) {
        if (ctx == null || mgr == null || appWidgetIds == null || appWidgetIds.length == 0) return;

        int nightFlags = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean isDark = (nightFlags == Configuration.UI_MODE_NIGHT_YES);

        boolean avail = (expectedRunning != null) ? expectedRunning.booleanValue() : ShizukuBridge.isAvailable();
        boolean perm = avail && (expectedRunning != null || ShizukuBridge.hasPermission());

        int cardBgRes;
        int discBgRes;
        int iconTint;
        int titleCol = isDark ? 0xFFF8FAFC : 0xFF0F172A;
        int subCol;
        int trackBgRes;
        boolean showOnThumb;
        String statusText;

        if (busy) {
            cardBgRes = isDark ? R.drawable.bg_widget_card_dark_off : R.drawable.bg_widget_card_light_off;
            discBgRes = R.drawable.bg_widget_disc_busy;
            iconTint = isDark ? 0xFF60A5FA : 0xFF2563EB;
            subCol = isDark ? 0xFF93C5FD : 0xFF2563EB;
            trackBgRes = R.drawable.bg_widget_track_busy;
            showOnThumb = avail;
            statusText = ctx.getString(R.string.widget_shizuku_toggling);
        } else if (avail && perm) {
            cardBgRes = isDark ? R.drawable.bg_widget_card_dark_on : R.drawable.bg_widget_card_light_on;
            discBgRes = R.drawable.bg_widget_disc_on;
            iconTint = isDark ? 0xFF34D399 : 0xFF059669;
            subCol = isDark ? 0xFF6EE7B7 : 0xFF059669;
            trackBgRes = R.drawable.bg_widget_track_on;
            showOnThumb = true;
            statusText = ctx.getString(R.string.widget_shizuku_on);
        } else if (avail) {
            cardBgRes = isDark ? R.drawable.bg_widget_card_dark_off : R.drawable.bg_widget_card_light_off;
            discBgRes = R.drawable.bg_widget_disc_warn;
            iconTint = isDark ? 0xFFFBBF24 : 0xFFD97706;
            subCol = isDark ? 0xFFFCD34D : 0xFFD97706;
            trackBgRes = R.drawable.bg_widget_track_warn;
            showOnThumb = true;
            statusText = ctx.getString(R.string.widget_shizuku_perm_needed);
        } else {
            cardBgRes = isDark ? R.drawable.bg_widget_card_dark_off : R.drawable.bg_widget_card_light_off;
            discBgRes = isDark ? R.drawable.bg_widget_disc_off_dark : R.drawable.bg_widget_disc_off_light;
            iconTint = isDark ? 0xFF94A3B8 : 0xFF64748B;
            subCol = isDark ? 0xFF94A3B8 : 0xFF64748B;
            trackBgRes = isDark ? R.drawable.bg_widget_track_off_dark : R.drawable.bg_widget_track_off_light;
            showOnThumb = false;
            statusText = ctx.getString(R.string.widget_shizuku_off);
        }

        int offThumbRes = isDark ? R.drawable.bg_widget_thumb_off_dark : R.drawable.bg_widget_thumb_off_light;

        Intent toggleIntent = new Intent(ctx, ShizukuToggleWidgetProvider.class);
        toggleIntent.setAction(ACTION_TOGGLE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent togglePi = PendingIntent.getBroadcast(ctx, 4101, toggleIntent, flags);

        for (int id : appWidgetIds) {
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_shizuku_toggle);
            rv.setInt(R.id.widget_shizuku_root, "setBackgroundResource", cardBgRes);
            rv.setInt(R.id.widget_shizuku_icon_box, "setBackgroundResource", discBgRes);
            rv.setInt(R.id.widget_shizuku_icon, "setColorFilter", iconTint);
            rv.setTextColor(R.id.widget_shizuku_title, titleCol);
            rv.setTextColor(R.id.widget_shizuku_status, subCol);
            rv.setTextViewText(R.id.widget_shizuku_status, statusText);
            rv.setInt(R.id.widget_shizuku_track, "setBackgroundResource", trackBgRes);
            rv.setImageViewResource(R.id.widget_shizuku_thumb_off, offThumbRes);
            rv.setViewVisibility(R.id.widget_shizuku_thumb_off, showOnThumb ? View.GONE : View.VISIBLE);
            rv.setViewVisibility(R.id.widget_shizuku_thumb_on, showOnThumb ? View.VISIBLE : View.GONE);
            rv.setOnClickPendingIntent(R.id.widget_shizuku_root, togglePi);
            mgr.updateAppWidget(id, rv);
        }
    }
}
