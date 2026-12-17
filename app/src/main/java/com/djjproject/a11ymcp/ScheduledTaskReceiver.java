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

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            ScheduledTaskScheduler.syncAll(appCtx);
            if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
                McpBridgeService.startOnBootIfDesired(appCtx);
            }
            return;
        }

        if (ScheduledTaskScheduler.ACTION_TRIGGER.equals(action)) {
            final String taskId = intent.getStringExtra(ScheduledTaskScheduler.EXTRA_TASK_ID);
            if (taskId == null || taskId.isEmpty()) return;
            final PendingResult pending = goAsync();
            new Thread(() -> {
                try {
                    ScheduledTaskExecutor.runTaskById(appCtx, taskId, false);
                } finally {
                    pending.finish();
                }
            }, "sched-task-exec").start();
        }
    }
}
