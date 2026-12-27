package com.djjproject.a11ymcp;

import android.content.Context;
import android.os.PowerManager;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Executes scheduled batch or webhook automation tasks with WakeLock protection,
 * pause-state respect, and next-alarm rescheduling.
 */
public final class ScheduledTaskExecutor {
    private ScheduledTaskExecutor() {
    }

    public static JSONObject runTaskById(Context rawCtx, String taskId, boolean manualRun) {
        JSONObject res = new JSONObject();
        if (rawCtx == null || taskId == null || taskId.isEmpty()) {
            try {
                res.put("ok", false);
                res.put("error", "Invalid task id");
            } catch (Exception ignored) {
            }
            return res;
        }
        Context ctx = rawCtx.getApplicationContext();
        ScheduledTaskStore.Task task = ScheduledTaskStore.getById(ctx, taskId);
        if (task == null) {
            try {
                res.put("ok", false);
                res.put("error", "Task not found: " + taskId);
            } catch (Exception ignored) {
            }
            return res;
        }

        PowerManager.WakeLock wl = null;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "a11ymcp:sched_task");
                wl.acquire(180_000L);
            }

            long now = System.currentTimeMillis();
            final String beforeSchedSig = scheduleSignature(task);
            String taskLabel = (task.name != null && !task.name.isEmpty()) ? task.name : task.id;
            final Context lctx = AppLanguage.wrap(ctx);
            if (!manualRun && McpHttpServer.isPaused()) {
                String skipStatus = lctx.getString(R.string.sched_status_paused_skipped);
                updateNextRunAndSave(ctx, task.id, beforeSchedSig, now, skipStatus, false);
                McpBridgeService.appendLog(ctx, "SCHED", lctx.getString(R.string.sched_log_skipped_paused_fmt, taskLabel));
                res.put("ok", false);
                res.put("skipped", true);
                res.put("status", skipStatus);
                return res;
            }
            McpBridgeService.appendLog(ctx, "SCHED",
                    lctx.getString(R.string.sched_log_start_fmt, taskLabel, task.mode,
                            lctx.getString(manualRun ? R.string.sched_run_manual : R.string.sched_run_scheduled)));

            boolean ok = false;
            String statusText;
            if ("automation".equals(task.mode)) {
                JSONObject autoOut = AutomationStore.runById(ctx, task.automationId, null, "schedule");
                ok = autoOut.optBoolean("ok", false);
                String err = autoOut.optString("error", "");
                String secStr = String.format(java.util.Locale.US, "%.1f", autoOut.optLong("duration_ms", 0L) / 1000.0);
                statusText = ok
                        ? lctx.getString(R.string.sched_status_ok_routine_fmt, secStr)
                        : lctx.getString(R.string.sched_status_err_fmt, !err.isEmpty() ? err : lctx.getString(R.string.sched_err_exec_failed));
                res.put("automation_result", autoOut);
            } else if ("script".equals(task.mode)) {
                JSONObject scOut = ScriptRunner.run(
                        ctx, McpBridgeService.getServerPort(ctx), task.scriptCode, 60, null, "schedule");
                ok = scOut.optBoolean("ok", false);
                String err = scOut.optString("error", "");
                String secStr = String.format(java.util.Locale.US, "%.1f", scOut.optLong("duration_ms", 0L) / 1000.0);
                statusText = ok
                        ? lctx.getString(R.string.sched_status_ok_script_fmt, secStr)
                        : lctx.getString(R.string.sched_status_err_fmt, !err.isEmpty() ? err : lctx.getString(R.string.sched_err_exec_failed));
                res.put("script_result", scOut);
            } else if ("webhook".equals(task.mode)) {
                String targetUrl = (task.webhookUrl != null && !task.webhookUrl.trim().isEmpty())
                        ? task.webhookUrl.trim() : WebhookDispatcher.getUrl(ctx);
                if (targetUrl.isEmpty() || !WebhookDispatcher.isSafeWebhookUrl(targetUrl)) {
                    statusText = lctx.getString(R.string.sched_status_err_webhook_url);
                } else {
                    JSONObject payload = new JSONObject();
                    payload.put("event", "scheduled_trigger");
                    payload.put("task_id", task.id);
                    payload.put("task_name", task.name);
                    payload.put("prompt", task.webhookPrompt != null ? task.webhookPrompt : "");
                    payload.put("payload", task.webhookPayload != null ? task.webhookPayload : new JSONObject());
                    payload.put("triggered_at_ms", now);
                    ok = WebhookDispatcher.enqueueCustomEvent(ctx, targetUrl, payload);
                    statusText = lctx.getString(ok ? R.string.sched_status_ok_webhook_queued : R.string.sched_status_err_webhook_send);
                }
            } else {
                if (McpAccessibilityService.getInstance() == null) {
                    statusText = lctx.getString(R.string.sched_status_err_a11y_off);
                } else {
                    JSONObject batchArgs = new JSONObject();
                    batchArgs.put("steps", task.batchSteps != null ? task.batchSteps : new JSONArray());
                    batchArgs.put("stop_on_error", task.stopOnError);
                    batchArgs.put("return_final_tree", false);
                    JSONObject batchOut = McpHttpServer.runInternalBatch(ctx, batchArgs);
                    ok = batchOut.optBoolean("ok", false);
                    int completed = batchOut.optInt("completed", 0);
                    int total = batchOut.optInt("total", 0);
                    String err = batchOut.optString("error", "");
                    if (ok) {
                        statusText = lctx.getString(R.string.sched_status_ok_batch_fmt, completed, total);
                    } else if (!err.isEmpty()) {
                        statusText = lctx.getString(R.string.sched_status_err_batch_msg_fmt, completed, total, err);
                    } else {
                        statusText = lctx.getString(R.string.sched_status_err_batch_fmt, completed, total);
                    }
                    res.put("batch_result", batchOut);
                }
            }

            long finishMs = System.currentTimeMillis();
            long savedNextRunMs = updateNextRunAndSave(
                    ctx, task.id, beforeSchedSig, finishMs, statusText, manualRun);
            McpBridgeService.appendLog(ctx, "SCHED",
                    lctx.getString(ok ? R.string.sched_log_done_fmt : R.string.sched_log_failed_fmt, taskLabel, statusText));
            res.put("ok", ok);
            res.put("task_id", task.id);
            res.put("status", statusText);
            res.put("next_run_ms", savedNextRunMs);
        } catch (Throwable t) {
            try {
                String taskLabel = (task.name != null && !task.name.isEmpty()) ? task.name : task.id;
                long errMs = System.currentTimeMillis();
                Context lctxErr = AppLanguage.wrap(ctx);
                String errMsg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                String errStatus = lctxErr.getString(R.string.sched_status_err_fmt, errMsg);
                updateNextRunAndSave(ctx, task.id, scheduleSignature(task), errMs, errStatus, manualRun);
                McpBridgeService.appendLog(ctx, "SCHED", lctxErr.getString(R.string.sched_log_err_fmt, taskLabel, errMsg));
                res.put("ok", false);
                res.put("error", t.toString());
            } catch (Exception ignored) {
            }
        } finally {
            if (wl != null && wl.isHeld()) {
                try {
                    wl.release();
                } catch (Exception ignored) {
                }
            }
        }
        return res;
    }

    private static String scheduleSignature(ScheduledTaskStore.Task t) {
        if (t == null) return "";
        return t.enabled + "|"
                + (t.scheduleType != null ? t.scheduleType : "") + "|"
                + t.hour + ":" + t.minute + "|"
                + (t.daysOfWeek != null ? t.daysOfWeek.toString() : "[]") + "|"
                + t.intervalMinutes + "|"
                + t.runAtMs + "|"
                + t.nextRunMs;
    }

    /**
     * Reloads the latest persisted task so any in-flight updates (e.g. a routine calling
     * {@code a11y_schedule_update} on itself) are never overwritten by the pre-run snapshot.
     * Only {@code lastRunMs} and {@code lastStatus} are patched when the schedule config changed
     * during execution; otherwise normal post-run rescheduling applies.
     */
    private static long updateNextRunAndSave(
            Context ctx,
            String taskId,
            String beforeSchedSig,
            long now,
            String statusText,
            boolean manualRun) {
        ScheduledTaskStore.Task latest = ScheduledTaskStore.getById(ctx, taskId);
        if (latest == null) {
            // Task was deleted while running; do not recreate it.
            return 0L;
        }
        latest.lastRunMs = now;
        latest.lastStatus = statusText;

        boolean scheduleModifiedDuringRun = beforeSchedSig != null
                && !beforeSchedSig.equals(scheduleSignature(latest));
        if (scheduleModifiedDuringRun) {
            // Preserve the updated schedule (type, enabled, runAtMs, nextRunMs, alarm) intact.
            ScheduledTaskStore.update(ctx, latest);
            ScheduledTaskScheduler.schedule(ctx, latest);
            return latest.nextRunMs;
        }

        if (!manualRun && "once".equals(latest.scheduleType)) {
            latest.enabled = false;
            latest.nextRunMs = 0L;
        } else if (latest.enabled) {
            if (!manualRun || latest.nextRunMs <= now) {
                latest.nextRunMs = ScheduledTaskStore.computeNextRunMs(latest, now);
            }
        } else {
            latest.nextRunMs = 0L;
        }
        ScheduledTaskStore.update(ctx, latest);
        ScheduledTaskScheduler.schedule(ctx, latest);
        return latest.nextRunMs;
    }
}
