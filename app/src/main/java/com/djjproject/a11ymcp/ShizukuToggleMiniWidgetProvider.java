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
 * Full-cell 1x1 One UI squircle glass widget for toggling Shizuku ON/OFF.
 * Uses centered icon + bottom neon indicator bar; height matches the 2x1 widget.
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
        int barRes;
        int iconTint;

        if (busy) {
            bgRes = isDark ? R.drawable.bg_widget_mini_dark_off : R.drawable.bg_widget_mini_light_off;
            barRes = R.drawable.bg_widget_dot_busy;
            iconTint = isDark ? 0xFF60A5FA : 0xFF2563EB;
        } else if (avail && perm) {
            bgRes = isDark ? R.drawable.bg_widget_mini_dark_on : R.drawable.bg_widget_mini_light_on;
            barRes = R.drawable.bg_widget_dot_on;
            iconTint = isDark ? 0xFF34D399 : 0xFF059669;
        } else if (avail) {
            bgRes = isDark ? R.drawable.bg_widget_mini_dark_off : R.drawable.bg_widget_mini_light_off;
            barRes = R.drawable.bg_widget_dot_warn;
            iconTint = isDark ? 0xFFFBBF24 : 0xFFD97706;
        } else {
            bgRes = isDark ? R.drawable.bg_widget_mini_dark_off : R.drawable.bg_widget_mini_light_off;
            barRes = isDark ? R.drawable.bg_widget_dot_off_dark : R.drawable.bg_widget_dot_off_light;
            iconTint = isDark ? 0xFF94A3B8 : 0xFF64748B;
        }

        Intent toggleIntent = new Intent(ctx, ShizukuToggleWidgetProvider.class);
        toggleIntent.setAction(ShizukuToggleWidgetProvider.ACTION_TOGGLE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent togglePi = PendingIntent.getBroadcast(ctx, 4102, toggleIntent, flags);

        for (int id : appWidgetIds) {
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_shizuku_toggle_1x1);
            rv.setInt(R.id.widget_mini_root, "setBackgroundResource", bgRes);
            rv.setImageViewResource(R.id.widget_mini_dot, barRes);
            rv.setInt(R.id.widget_mini_icon, "setColorFilter", iconTint);
            rv.setOnClickPendingIntent(R.id.widget_mini_root, togglePi);
            mgr.updateAppWidget(id, rv);
        }
    }
}
