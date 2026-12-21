package com.djjproject.a11ymcp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Handles scheduled alarm triggers as well as boot/time/timezone broadcasts.
 */
public class ScheduledTaskReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        final Context appCtx = context.getApplicationContext();

        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            ScheduledTaskScheduler.syncAll(appCtx);
            McpBridgeService.startOnBootIfDesired(appCtx);
            if (AppUpdateHelper.consumePendingUpdateRelaunch(appCtx)) {
                try {
                    Intent launch = new Intent(appCtx, MainActivity.class);
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    appCtx.startActivity(launch);
                } catch (Throwable ignored) {
                }
            }
            return;
        }

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            ScheduledTaskScheduler.syncAll(appCtx);
            if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
                McpBridgeService.startOnBootIfDesired(appCtx);
            }
            return;
        }

        if (EventTriggerEngine.ACTION_LOCATION_GEOFENCE.equals(action)) {
            final Intent fIntent = intent;
            final PendingResult pending = goAsync();
            new Thread(() -> {
                try {
                    EventTriggerEngine.onGeofenceBroadcast(appCtx, fIntent);
                } finally {
                    pending.finish();
                }
            }, "loc-geofence-exec").start();
            return;
        }

        if (ScheduledTaskScheduler.ACTION_TRIGGER.equals(action)) {
            final String taskId = intent.getStringExtra(ScheduledTaskScheduler.EXTRA_TASK_ID);
            if (taskId == null || taskId.isEmpty()) return;
            // Hand off to McpBridgeService immediately so long-running routines never hit BroadcastReceiver 10s ANR.
            try {
                Intent svc = new Intent(appCtx, McpBridgeService.class);
                svc.setAction(McpBridgeService.ACTION_RUN_SCHEDULED_TASK);
                svc.putExtra(McpBridgeService.EXTRA_SCHEDULED_TASK_ID, taskId);
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(svc);
                } else {
                    appCtx.startService(svc);
                }
            } catch (Throwable t) {
                new Thread(() -> ScheduledTaskExecutor.runTaskById(appCtx, taskId, false), "sched-task-fallback").start();
            }
        }
    }
}
