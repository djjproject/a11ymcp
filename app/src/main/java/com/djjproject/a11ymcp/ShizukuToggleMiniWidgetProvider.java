package com.djjproject.a11ymcp;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.widget.RemoteViews;

/**
 * Compact 1x1 glassmorphic squircle widget for toggling Shizuku ON/OFF.
 * Shares toggle state & synchronization with {@link ShizukuToggleWidgetProvider}.
 */
public class ShizukuToggleMiniWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        updateMiniWidgets(context, appWidgetManager, appWidgetIds,
                ShizukuToggleWidgetProvider.isToggling(), null);
    }

    static void requestUpdateMiniAll(Context ctx, boolean busy, Boolean expectedRunning) {
        if (ctx == null || McpToolConfig.isLiteFlavor(ctx)) return;
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            if (mgr == null) return;
            ComponentName cn = new ComponentName(ctx, ShizukuToggleMiniWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                updateMiniWidgets(ctx, mgr, ids, busy, expectedRunning);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void updateMiniWidgets(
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

        int bgRes;
        int dotRes;
        int iconTint;
        int labelCol;
        String labelText;

        if (busy) {
            bgRes = isDark ? R.drawable.bg_widget_mini_dark_off : R.drawable.bg_widget_mini_light_off;
            dotRes = R.drawable.bg_widget_dot_busy;
            iconTint = isDark ? 0xFF93C5FD : 0xFF2563EB;
            labelCol = isDark ? 0xFF93C5FD : 0xFF2563EB;
            labelText = "...";
        } else if (avail && perm) {
            bgRes = isDark ? R.drawable.bg_widget_mini_dark_on : R.drawable.bg_widget_mini_light_on;
            dotRes = R.drawable.bg_widget_dot_on;
            iconTint = isDark ? 0xFF34D399 : 0xFF059669;
            labelCol = isDark ? 0xFF6EE7B7 : 0xFF059669;
            labelText = ctx.getString(R.string.widget_shizuku_pill_on);
        } else if (avail) {
            bgRes = isDark ? R.drawable.bg_widget_mini_dark_off : R.drawable.bg_widget_mini_light_off;
            dotRes = R.drawable.bg_widget_dot_warn;
            iconTint = isDark ? 0xFFFBBF24 : 0xFFD97706;
            labelCol = isDark ? 0xFFFCD34D : 0xFFD97706;
            labelText = ctx.getString(R.string.widget_shizuku_pill_on);
        } else {
            bgRes = isDark ? R.drawable.bg_widget_mini_dark_off : R.drawable.bg_widget_mini_light_off;
            dotRes = isDark ? R.drawable.bg_widget_dot_off_dark : R.drawable.bg_widget_dot_off_light;
            iconTint = isDark ? 0xFFCBD5E1 : 0xFF475569;
            labelCol = isDark ? 0xFF94A3B8 : 0xFF64748B;
            labelText = ctx.getString(R.string.widget_shizuku_pill_off);
        }

        Intent toggleIntent = new Intent(ctx, ShizukuToggleWidgetProvider.class);
        toggleIntent.setAction(ShizukuToggleWidgetProvider.ACTION_TOGGLE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent togglePi = PendingIntent.getBroadcast(ctx, 4102, toggleIntent, flags);

        for (int id : appWidgetIds) {
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_shizuku_toggle_1x1);
            rv.setInt(R.id.widget_mini_root, "setBackgroundResource", bgRes);
            rv.setImageViewResource(R.id.widget_mini_dot, dotRes);
            rv.setInt(R.id.widget_mini_icon, "setColorFilter", iconTint);
            rv.setTextColor(R.id.widget_mini_label, labelCol);
            rv.setTextViewText(R.id.widget_mini_label, labelText);
            rv.setOnClickPendingIntent(R.id.widget_mini_root, togglePi);
            mgr.updateAppWidget(id, rv);
        }
    }
}
