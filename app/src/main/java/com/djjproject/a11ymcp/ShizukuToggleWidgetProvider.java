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
import android.widget.RemoteViews;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Home-screen widget that displays live Shizuku status and toggles Shizuku ON/OFF
 * using the A11yMCP Material 3 surface & status color language.
 */
public class ShizukuToggleWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_TOGGLE = "com.djjproject.a11ymcp.action.WIDGET_TOGGLE_SHIZUKU";
    public static final String ACTION_REFRESH = "com.djjproject.a11ymcp.action.WIDGET_REFRESH_SHIZUKU";

    private static volatile boolean toggling = false;

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        updateWidgets(context, appWidgetManager, appWidgetIds, toggling);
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
        if (rawCtx == null) return;
        Context ctx = rawCtx.getApplicationContext();
        if (McpToolConfig.isLiteFlavor(ctx)) return;
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            if (mgr == null) return;
            ComponentName cn = new ComponentName(ctx, ShizukuToggleWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                updateWidgets(ctx, mgr, ids, toggling);
            }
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

        final boolean isRunning = ShizukuBridge.isAvailable();
        final String act = isRunning ? "stop" : "start";
        final String actLabel = ctx.getString(isRunning ? R.string.btn_stop : R.string.btn_run);

        toggling = true;
        requestUpdateAll(ctx);
        mainHandler.post(() -> Toast.makeText(
                ctx, ctx.getString(R.string.toast_shizuku_toggling, actLabel), Toast.LENGTH_SHORT).show());

        final PendingResult pending = goAsync();
        new Thread(() -> {
            boolean ok = false;
            String err = "unknown";
            try {
                JSONObject out = ShizukuBridge.controlShizuku(
                        ctx, act, isRunning ? 0 : 5000, !isRunning, "");
                ok = out != null && out.optBoolean("ok", false);
                err = out != null ? out.optString("error", "") : "unknown";
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : "error";
            } finally {
                toggling = false;
                requestUpdateAll(ctx);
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
            Context ctx, AppWidgetManager mgr, int[] appWidgetIds, boolean busy) {
        if (ctx == null || mgr == null || appWidgetIds == null || appWidgetIds.length == 0) return;

        int nightFlags = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean isDark = (nightFlags == Configuration.UI_MODE_NIGHT_YES);

        boolean avail = ShizukuBridge.isAvailable();
        boolean perm = avail && ShizukuBridge.hasPermission();

        int cardBgRes = isDark ? R.drawable.bg_widget_card_dark : R.drawable.bg_widget_card_light;
        int titleCol = isDark ? 0xFFE3E2E6 : 0xFF1F1F1F;
        int subCol = isDark ? 0xFFAAB0BC : 0xFF5E6368;

        int iconBgRes;
        int pillBgRes;
        int accentCol;
        String statusText;
        String pillText;

        if (busy) {
            iconBgRes = isDark ? R.drawable.bg_widget_icon_busy_dark : R.drawable.bg_widget_icon_busy_light;
            pillBgRes = isDark ? R.drawable.bg_widget_pill_busy_dark : R.drawable.bg_widget_pill_busy_light;
            accentCol = isDark ? 0xFFA8C7FA : 0xFF1A73E8;
            statusText = ctx.getString(R.string.widget_shizuku_toggling);
            pillText = "...";
        } else if (avail && perm) {
            iconBgRes = isDark ? R.drawable.bg_widget_icon_on_dark : R.drawable.bg_widget_icon_on_light;
            pillBgRes = isDark ? R.drawable.bg_widget_pill_on_dark : R.drawable.bg_widget_pill_on_light;
            accentCol = isDark ? 0xFF34D399 : 0xFF059669;
            statusText = ctx.getString(R.string.widget_shizuku_on);
            pillText = ctx.getString(R.string.widget_shizuku_pill_on);
        } else if (avail) {
            iconBgRes = isDark ? R.drawable.bg_widget_icon_warn_dark : R.drawable.bg_widget_icon_warn_light;
            pillBgRes = isDark ? R.drawable.bg_widget_pill_warn_dark : R.drawable.bg_widget_pill_warn_light;
            accentCol = isDark ? 0xFFFBBF24 : 0xFFD97706;
            statusText = ctx.getString(R.string.widget_shizuku_perm_needed);
            pillText = ctx.getString(R.string.widget_shizuku_pill_on);
        } else {
            iconBgRes = isDark ? R.drawable.bg_widget_icon_off_dark : R.drawable.bg_widget_icon_off_light;
            pillBgRes = isDark ? R.drawable.bg_widget_pill_off_dark : R.drawable.bg_widget_pill_off_light;
            accentCol = isDark ? 0xFFF87171 : 0xFFDC2626;
            statusText = ctx.getString(R.string.widget_shizuku_off);
            pillText = ctx.getString(R.string.widget_shizuku_pill_off);
        }

        Intent toggleIntent = new Intent(ctx, ShizukuToggleWidgetProvider.class);
        toggleIntent.setAction(ACTION_TOGGLE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent togglePi = PendingIntent.getBroadcast(ctx, 4101, toggleIntent, flags);

        for (int id : appWidgetIds) {
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_shizuku_toggle);
            rv.setInt(R.id.widget_shizuku_root, "setBackgroundResource", cardBgRes);
            rv.setInt(R.id.widget_shizuku_icon_box, "setBackgroundResource", iconBgRes);
            rv.setInt(R.id.widget_shizuku_icon, "setColorFilter", accentCol);
            rv.setTextColor(R.id.widget_shizuku_title, titleCol);
            rv.setTextColor(R.id.widget_shizuku_status, subCol);
            rv.setTextViewText(R.id.widget_shizuku_status, statusText);
            rv.setInt(R.id.widget_shizuku_pill, "setBackgroundResource", pillBgRes);
            rv.setTextColor(R.id.widget_shizuku_pill, accentCol);
            rv.setTextViewText(R.id.widget_shizuku_pill, pillText);
            rv.setOnClickPendingIntent(R.id.widget_shizuku_root, togglePi);
            mgr.updateAppWidget(id, rv);
        }
    }
}
