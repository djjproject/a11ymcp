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
            if (!manualRun && McpHttpServer.isPaused()) {
                String skipStatus = "일시정지됨 (건너뜀)";
                updateNextRunAndSave(ctx, task.id, beforeSchedSig, now, skipStatus, false);
                McpBridgeService.appendLog(ctx, "SCHED", "건너뜀: " + taskLabel + " — 일시정지 상태");
                res.put("ok", false);
                res.put("skipped", true);
                res.put("status", skipStatus);
                return res;
            }
            McpBridgeService.appendLog(ctx, "SCHED",
                    "시작: " + taskLabel + " (" + task.mode + (manualRun ? ", 수동" : ", 예약") + ")");

            boolean ok = false;
            String statusText;
            if ("automation".equals(task.mode)) {
                JSONObject autoOut = AutomationStore.runById(ctx, task.automationId, null, "schedule");
                ok = autoOut.optBoolean("ok", false);
                String err = autoOut.optString("error", "");
                statusText = ok
                        ? ("성공 (루틴 " + String.format(java.util.Locale.US, "%.1fs", autoOut.optLong("duration_ms", 0L) / 1000.0) + ")")
                        : ("오류: " + (!err.isEmpty() ? err : "실행 실패"));
                res.put("automation_result", autoOut);
            } else if ("script".equals(task.mode)) {
                JSONObject scOut = ScriptRunner.run(
                        ctx, McpBridgeService.getServerPort(ctx), task.scriptCode, 60, null, "schedule");
                ok = scOut.optBoolean("ok", false);
                String err = scOut.optString("error", "");
                statusText = ok
                        ? ("성공 (스크립트 " + String.format(java.util.Locale.US, "%.1fs", scOut.optLong("duration_ms", 0L) / 1000.0) + ")")
                        : ("오류: " + (!err.isEmpty() ? err : "실행 실패"));
                res.put("script_result", scOut);
            } else if ("webhook".equals(task.mode)) {
                String targetUrl = (task.webhookUrl != null && !task.webhookUrl.trim().isEmpty())
                        ? task.webhookUrl.trim() : WebhookDispatcher.getUrl(ctx);
                if (targetUrl.isEmpty() || !WebhookDispatcher.isSafeWebhookUrl(targetUrl)) {
                    statusText = "실패: Webhook URL 미설정 또는 차단됨";
                } else {
                    JSONObject payload = new JSONObject();
                    payload.put("event", "scheduled_trigger");
                    payload.put("task_id", task.id);
                    payload.put("task_name", task.name);
                    payload.put("prompt", task.webhookPrompt != null ? task.webhookPrompt : "");
                    payload.put("payload", task.webhookPayload != null ? task.webhookPayload : new JSONObject());
                    payload.put("triggered_at_ms", now);
                    ok = WebhookDispatcher.enqueueCustomEvent(ctx, targetUrl, payload);
                    statusText = ok ? "성공 (Webhook 전송 큐 등록)" : "실패: Webhook 전송 오류";
                }
            } else {
                if (McpAccessibilityService.getInstance() == null) {
                    statusText = "실패: 접근성 서비스 꺼짐";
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
                        statusText = "성공 (" + completed + "/" + total + " 스텝)";
                    } else {
                        statusText = "오류 (" + completed + "/" + total + " 스텝"
                                + (!err.isEmpty() ? (": " + err) : "") + ")";
                    }
                    res.put("batch_result", batchOut);
                }
            }

            long finishMs = System.currentTimeMillis();
            long savedNextRunMs = updateNextRunAndSave(
                    ctx, task.id, beforeSchedSig, finishMs, statusText, manualRun);
            McpBridgeService.appendLog(ctx, "SCHED",
                    (ok ? "완료: " : "실패: ") + taskLabel + " — " + statusText);
            res.put("ok", ok);
            res.put("task_id", task.id);
            res.put("status", statusText);
            res.put("next_run_ms", savedNextRunMs);
        } catch (Throwable t) {
            try {
                String taskLabel = (task.name != null && !task.name.isEmpty()) ? task.name : task.id;
                long errMs = System.currentTimeMillis();
                String errStatus = "오류: " + t.getMessage();
                updateNextRunAndSave(ctx, task.id, scheduleSignature(task), errMs, errStatus, manualRun);
                McpBridgeService.appendLog(ctx, "SCHED", "오류: " + taskLabel + " — " + t.getMessage());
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
