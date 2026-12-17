package com.djjproject.a11ymcp;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import java.util.List;

/**
 * Schedules and cancels AlarmManager triggers for ScheduledTaskStore tasks.
 */
public final class ScheduledTaskScheduler {
    public static final String ACTION_TRIGGER = "com.djjproject.a11ymcp.ACTION_RUN_SCHEDULED_TASK";
    public static final String EXTRA_TASK_ID = "task_id";

    private ScheduledTaskScheduler() {
    }

    public static void schedule(Context rawCtx, ScheduledTaskStore.Task task) {
        if (rawCtx == null || task == null || task.id.isEmpty()) return;
        Context ctx = rawCtx.getApplicationContext();
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        PendingIntent pi = buildPendingIntent(ctx, task.id);
        am.cancel(pi);

        if (!task.enabled || task.nextRunMs <= 0L) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.nextRunMs, pi);
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.nextRunMs, pi);
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.nextRunMs, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, task.nextRunMs, pi);
            }
        } catch (SecurityException se) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.nextRunMs, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, task.nextRunMs, pi);
            }
        }
    }

    public static void cancel(Context rawCtx, String taskId) {
        if (rawCtx == null || taskId == null || taskId.isEmpty()) return;
        Context ctx = rawCtx.getApplicationContext();
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(buildPendingIntent(ctx, taskId));
        }
    }

    public static void syncAll(Context rawCtx) {
        if (rawCtx == null) return;
        Context ctx = rawCtx.getApplicationContext();
        long now = System.currentTimeMillis();
        List<ScheduledTaskStore.Task> all = ScheduledTaskStore.list(ctx);
        for (ScheduledTaskStore.Task t : all) {
            if (!t.enabled) {
                cancel(ctx, t.id);
                continue;
            }
            if (t.nextRunMs <= now) {
                t.nextRunMs = ScheduledTaskStore.computeNextRunMs(t, now);
                if (t.nextRunMs <= 0L && "once".equals(t.scheduleType)) {
                    t.enabled = false;
                }
                ScheduledTaskStore.update(ctx, t);
            }
            schedule(ctx, t);
        }
    }

    private static PendingIntent buildPendingIntent(Context ctx, String taskId) {
        Intent i = new Intent(ctx, ScheduledTaskReceiver.class);
        i.setAction(ACTION_TRIGGER);
        i.putExtra(EXTRA_TASK_ID, taskId);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, taskId.hashCode(), i, flags);
    }
}
