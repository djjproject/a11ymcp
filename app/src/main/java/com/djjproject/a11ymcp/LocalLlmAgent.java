package com.djjproject.a11ymcp;

import android.content.Context;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * On-device Local LLM -> full A11y MCP tool-calling agent loop.
 * Uses a 2-tier tool prompt:
 * 1) 15 high-frequency core tools preloaded with exact parameter schemas.
 * 2) A compact name-only catalog of all remaining registered a11y_* MCP tools.
 * 3) On-demand detailed parameter schema lookup via a11y_find_tools (with enum hints).
 * Screen dumps are on-demand (via a11y_dump or right after UI-changing actions) so direct
 * system commands never waste tokens or time reading A11yMCP's own UI.
 */
public final class LocalLlmAgent {

    public interface AgentListener {
        void onStep(int step, int maxSteps, String message);
    }

    private static final AtomicBoolean running = new AtomicBoolean(false);
    private static final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    // Speculative screen pre-capture cache populated while user is speaking (6s TTL).
    private static final ExecutorService PRECAPTURE_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "agent-screen-precapture");
        t.setDaemon(true);
        return t;
    });
    private static final Object PRECAPTURE_LOCK = new Object();
    private static ScreenCapture cachedPreCapture = null;
    private static String cachedPreCapturePkg = "";
    private static int cachedPreCaptureDisplayId = -1;
    private static long cachedPreCaptureUptimeMs = 0L;
    private static final long PRECAPTURE_TTL_MS = 6000L;

    // Block only recursive self-invocation; all other a11y_* MCP tools are open
    // (existing AppAccessConfig / RiskGuard / SensitiveActionGuard policies still apply).
    private static final Set<String> BLOCKED_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_local_llm",
            "a11y_vault_list",
            "a11y_vault_prompt",
            "a11y_vault_fill"
    ));

    private static final Set<String> CORE_TOOL_NAMES = new HashSet<>(Arrays.asList(
            "a11y_set_connectivity",
            "a11y_set_volume",
            "a11y_set_brightness",
            "a11y_flashlight",
            "a11y_set_timer",
            "a11y_set_alarm",
            "a11y_device_status",
            "a11y_launch_app",
            "a11y_open_url",
            "a11y_dump",
            "a11y_click_node",
            "a11y_tap",
            "a11y_set_text",
            "a11y_scroll",
            "a11y_global_action"
    ));

    // Tools that mutate the visible UI and therefore warrant an automatic screen refresh next step.
    private static final Set<String> UI_MUTATING_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_launch_app",
            "a11y_open_url",
            "a11y_click_node",
            "a11y_tap",
            "a11y_set_text",
            "a11y_scroll",
            "a11y_global_action",
            "a11y_swipe",
            "a11y_long_press"
    ));

    private static final String[][] KO_EN_HINTS = new String[][]{
            {"와이파이", "wifi connectivity"},
            {"블루투스", "bluetooth connectivity"},
            {"비행기", "airplane connectivity"},
            {"방해금지", "dnd connectivity"},
            {"데이터", "data usage connectivity"},
            {"핫스팟", "tethering hotspot"},
            {"테더링", "tethering hotspot"},
            {"손전등", "flashlight torch"},
            {"플래시", "flashlight torch"},
            {"소리", "volume audio ringer"},
            {"볼륨", "volume audio"},
            {"음량", "volume audio"},
            {"진동", "vibrate volume ringer"},
            {"무음", "silent volume ringer"},
            {"밝기", "brightness screen"},
            {"알람", "alarm clock"},
            {"타이머", "timer countdown"},
            {"문자", "sms message"},
            {"메시지", "sms message"},
            {"전화", "call phone dial"},
            {"통화", "call phone"},
            {"연락처", "contact people"},
            {"알림", "notification notify"},
            {"클립보드", "clipboard copy paste"},
            {"복사", "clipboard"},
            {"위치", "location gps"},
            {"배터리", "battery device status"},
            {"상태", "device status info"},
            {"웹", "webview url open browser"},
            {"사이트", "webview url open"},
            {"링크", "url open deeplink"},
            {"스크린샷", "screenshot capture"},
            {"캡처", "screenshot capture"},
            {"글자", "ocr text"},
            {"인식", "ocr"},
            {"파일", "file read write list"},
            {"폴더", "file list"},
            {"녹음", "record audio"},
            {"카메라", "camera video record"},
            {"동영상", "record video"},
            {"사진", "media tags photo"},
            {"루틴", "automation routine script"},
            {"자동화", "automation routine"},
            {"예약", "schedule automation"},
            {"트리거", "trigger automation"},
            {"앱", "launch list apps"},
            {"셸", "shell command"},
            {"명령", "shell command"},
            {"로그", "logcat"},
            {"말해", "speak tts"},
            {"읽어", "speak tts webview"},
            {"큐알", "qr generate"},
            {"qr", "qr generate"},
            {"일정", "calendar event"},
            {"캘린더", "calendar event"},
            {"메모", "note"},
            {"음악", "media audio volume"},
            {"스피커", "audio route speaker"}
    };

    public static final String BASE_SYSTEM_PROMPT =
            "/no_think\n"
            + "Android phone control agent. Reply ONLY with compact JSON (no markdown, no thinking, no null values):\n"
            + "Fast shortcuts (preferred): {\"do\":\"tap\",\"id\":<id>} | {\"do\":\"tap\",\"text\":\"label\"} | {\"do\":\"type\",\"text\":\"abc\",\"submit\":true} | {\"do\":\"launch\",\"app\":\"앱이름\"} | {\"do\":\"scroll\",\"dir\":\"down|up|left|right\"} | {\"do\":\"back\"} | {\"do\":\"home\"} | {\"do\":\"done\",\"summary\":\"...\"}\n"
            + "Batch (2-3 obvious steps on same screen, e.g. tap input + type): {\"actions\":[{\"do\":\"tap\",\"id\":5},{\"do\":\"type\",\"text\":\"강남역\",\"submit\":true}]}\n"
            + "Or full MCP tool JSON {\"tool\":\"<name>\",\"args\":{...}} for:\n"
            + "- a11y_tap: {\"x\":540,\"y\":1200} | a11y_open_url: {\"url\":\"https://...\"} | a11y_dump: {} | a11y_find_tools: {\"query\":\"keyword\"}\n"
            + "- a11y_set_connectivity: {\"target\":\"wifi|bluetooth|data|dnd|airplane|nfc\",\"enabled\":true|false}\n"
            + "- a11y_set_volume: {\"stream\":\"music|ring|alarm\",\"percent\":0..100} or {\"direction\":\"up|down|mute\"} or {\"ringer_mode\":\"normal|vibrate|silent\"}\n"
            + "- a11y_set_brightness: {\"percent\":0..100} or {\"auto\":true|false} | a11y_flashlight: {\"enabled\":true|false}\n"
            + "- a11y_set_timer: {\"seconds\":300,\"message\":\"label\"} | a11y_set_alarm: {\"hour\":7,\"minute\":30,\"message\":\"label\"} | a11y_device_status: {}\n"
            + "Rules:\n"
            + "1. Read [Screen] first. If target item (chat room, button, menu, tab) is in [Screen], tap it by id (preferred) or exact text.\n"
            + "2. Use launch ONLY to open an installed Android app, NEVER for chat rooms/menus inside an app.\n"
            + "3. For multi-step goals (e.g. '카카오톡 열어서 존잘모임 들어가줘'), do NOT return done after launching: keep acting on updated [Screen] until EVERY part of [Goal] is complete.\n"
            + "4. If target is not in [Screen], scroll or use search instead of giving up. Never repeat a failed call.\n"
            + "Examples:\n"
            + "- [Screen] has #14 존잘모임, [Goal] '존잘모임 열어줘' -> {\"do\":\"tap\",\"id\":14}\n"
            + "- [Screen] is Home, [Goal] '카카오톡 열어서 존잘모임 들어가줘' -> Step 1: {\"do\":\"launch\",\"app\":\"카카오톡\"} -> Step 2: {\"do\":\"tap\",\"text\":\"존잘모임\"}";

    private LocalLlmAgent() {
    }

    public static boolean isRunning() {
        return running.get();
    }

    public static void cancel() {
        cancelRequested.set(true);
        LocalLlmManager.cancelGeneration();
    }

    /**
     * Speculatively captures the current screen on a background thread while the user is speaking,
     * so Step 1 can start LLM inference immediately with zero capture delay.
     */
    public static void preCaptureScreenAsync(Context ctx) {
        if (ctx == null || running.get()) return;
        final Context app = ctx.getApplicationContext();
        PRECAPTURE_EXEC.execute(() -> {
            if (running.get()) return;
            try {
                McpAccessibilityService svc = McpAccessibilityService.getInstance();
                if (svc == null) return;
                int did = McpAccessibilityService.getTargetDisplayId();
                String fg = svc.getForegroundPackageOnDisplay(did);
                if (fg == null || fg.isEmpty() || app.getPackageName().equals(fg)) {
                    return;
                }
                ScreenCapture cap = captureCompactScreen(app);
                if (cap != null && cap.summary != null && !cap.summary.isEmpty()) {
                    synchronized (PRECAPTURE_LOCK) {
                        cachedPreCapture = cap;
                        cachedPreCapturePkg = fg;
                        cachedPreCaptureDisplayId = did;
                        cachedPreCaptureUptimeMs = android.os.SystemClock.uptimeMillis();
                    }
                }
            } catch (Throwable ignored) {
            }
        });
    }

    private static ScreenCapture consumeFreshPreCapture(int displayId, String fgPkg) {
        synchronized (PRECAPTURE_LOCK) {
            ScreenCapture cap = cachedPreCapture;
            String pkg = cachedPreCapturePkg;
            int did = cachedPreCaptureDisplayId;
            long ts = cachedPreCaptureUptimeMs;
            cachedPreCapture = null;
            cachedPreCapturePkg = "";
            cachedPreCaptureDisplayId = -1;
            cachedPreCaptureUptimeMs = 0L;
            if (cap == null || fgPkg == null || fgPkg.isEmpty()) return null;
            long age = android.os.SystemClock.uptimeMillis() - ts;
            if (age <= PRECAPTURE_TTL_MS && did == displayId && fgPkg.equals(pkg)) {
                return cap;
            }
            return null;
        }
    }

    public static JSONObject run(Context ctx, String userGoal, int maxSteps, float temperature, AgentListener listener) {
        JSONObject out = new JSONObject();
        try {
            if (userGoal == null || userGoal.trim().isEmpty()) {
                out.put("ok", false);
                out.put("error_code", "invalid_prompt");
                out.put("error", ctx.getString(R.string.agent_error_invalid_prompt));
                out.put("hint", ctx.getString(R.string.agent_error_invalid_prompt));
                return out;
            }
            if (!running.compareAndSet(false, true)) {
                out.put("ok", false);
                out.put("error_code", "agent_already_running");
                out.put("error", ctx.getString(R.string.agent_already_running));
                out.put("hint", ctx.getString(R.string.agent_already_running));
                return out;
            }
            cancelRequested.set(false);
            LocalLlmManager.clearCancelFlag();
            int limit = Math.max(1, Math.min(30, maxSteps <= 0 ? 6 : maxSteps));
            float temp = Math.max(0.0f, Math.min(1.0f, temperature <= 0f ? 0.1f : temperature));
            if (LocalLlmManager.isActiveModelVisionCapable(ctx)) {
                try {
                    return runVisionSicoLoop(ctx, userGoal, limit, temp, listener);
                } finally {
                    running.set(false);
                    cancelRequested.set(false);
                }
            }
            JSONArray stepsLog = new JSONArray();
            StringBuilder history = new StringBuilder();
            boolean finished = false;
            String summary = "";
            String lastModel = "";
            String lastBackend = "";
            String lastFailedSig = "";
            int consecutiveSameFail = 0;
            boolean lastStepSucceeded = false;
            boolean lastStepWasUiMutating = false;
            String lastSuccessSig = "";
            String lastSuccessBrief = "";

            JSONArray allTools = McpHttpServer.listInternalToolsSchema(ctx);
            Set<String> allToolNames = new HashSet<>();
            buildOtherToolsCatalog(allTools, allToolNames);
            // Only expose up to 8 goal-relevant non-core tools so small local LLMs stay focused.
            LinkedHashMap<String, String> goalMatchedTools = new LinkedHashMap<>();
            addMatchedTools(allTools, userGoal, 8, goalMatchedTools);
            String otherToolsCatalog = goalMatchedTools.isEmpty() ? "" : String.join(", ", goalMatchedTools.keySet());
            // Populated on demand via a11y_find_tools so non-core tools never hijack core tasks.
            LinkedHashMap<String, String> inspectedTools = new LinkedHashMap<>();

            // Observation-First: capture [Screen] immediately on step 1 whenever the user is in another app
            // (e.g. KakaoTalk, Home, Chrome) so the LLM sees visible UI items before choosing its first action.
            String lastScreenSummary = null;
            boolean needsScreenRefresh = false;
            try {
                McpAccessibilityService svcInit = McpAccessibilityService.getInstance();
                if (svcInit != null) {
                    int initDid = McpAccessibilityService.getTargetDisplayId();
                    String initFg = svcInit.getForegroundPackageOnDisplay(initDid);
                    if (initFg != null && !initFg.isEmpty() && !ctx.getPackageName().equals(initFg)) {
                        ScreenCapture pre = consumeFreshPreCapture(initDid, initFg);
                        if (pre != null) {
                            lastScreenSummary = pre.summary;
                            emit(listener, 1, limit, ctx.getString(R.string.agent_screen_captured_fmt, pre.label));
                        } else {
                            needsScreenRefresh = true;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            try {
                for (int step = 1; step <= limit; step++) {
                    if (cancelRequested.get()) {
                        summary = ctx.getString(R.string.agent_summary_stopped);
                        emit(listener, step, limit, summary);
                        break;
                    }

                    if (needsScreenRefresh) {
                        emit(listener, step, limit, ctx.getString(R.string.agent_progress_screen_capture));
                        ScreenCapture cap = captureCompactScreen(ctx);
                        lastScreenSummary = cap.summary;
                        needsScreenRefresh = false;
                        emit(listener, step, limit, ctx.getString(R.string.agent_screen_captured_fmt, cap.label));
                        if (cancelRequested.get()) {
                            summary = ctx.getString(R.string.agent_summary_stopped);
                            emit(listener, step, limit, summary);
                            break;
                        }
                    }

                    boolean thinkingEnabled = LocalLlmManager.isThinkingModeEnabled(ctx);
                    String baseSys = BASE_SYSTEM_PROMPT;
                    if (thinkingEnabled) {
                        if (baseSys.startsWith("/no_think\n")) {
                            baseSys = baseSys.substring("/no_think\n".length());
                        }
                        baseSys = baseSys.replace(
                                "(no markdown, no thinking, no null values)",
                                "(no markdown, no null values; you may think briefly before ending with the JSON)");
                    }
                    StringBuilder sysBuf = new StringBuilder(baseSys);
                    sysBuf.append("\nWhen returning tool=done, the summary must be a ")
                            .append(ctx.getString(R.string.agent_summary_language_instruction))
                            .append(".");
                    if (!otherToolsCatalog.isEmpty()) {
                        sysBuf.append("\nOther available tools (call a11y_find_tools to get args): ")
                                .append(otherToolsCatalog);
                    }
                    if (!inspectedTools.isEmpty()) {
                        sysBuf.append("\nInspected tool schemas:");
                        int cnt = 0;
                        for (String line : inspectedTools.values()) {
                            if (cnt >= 10) break;
                            sysBuf.append("\n- ").append(line);
                            cnt++;
                        }
                    }

                    StringBuilder prompt = new StringBuilder();
                    prompt.append("[Goal]\n").append(userGoal.trim()).append("\n");
                    if (lastScreenSummary != null && !lastScreenSummary.isEmpty()) {
                        prompt.append("\n[Screen]\n").append(lastScreenSummary).append("\n");
                    }
                    if (history.length() > 0) {
                        prompt.append("\n[History]\n").append(history);
                    }
                    if (lastStepSucceeded) {
                        if (lastStepWasUiMutating) {
                            prompt.append("\nLast UI action succeeded and [Screen] above is now updated. Check EVERY part of [Goal]: if any step still remains (e.g. clicking an item, searching, typing, sending), execute the next action now. Return tool=done ONLY when the entire [Goal] is visibly complete.");
                        } else {
                            prompt.append("\nLast step SUCCEEDED. If [Goal] is now complete, return {\"tool\":\"done\",\"args\":{\"summary\":\"<" + ctx.getString(R.string.agent_summary_language_instruction) + ">\"}} and do NOT repeat the same tool.");
                        }
                    }
                    prompt.append("\nStep ").append(step).append("/").append(limit)
                            .append(thinkingEnabled
                                    ? ". Reply ONLY with JSON."
                                    : ". Reply ONLY with compact JSON /no_think");

                    emit(listener, step, limit, ctx.getString(R.string.agent_progress_local_llm));
                    int stepMaxTokens = thinkingEnabled ? 1024 : 256;
                    JSONObject gen = LocalLlmManager.generate(ctx, sysBuf.toString(), prompt.toString(), stepMaxTokens, temp, true);
                    if (cancelRequested.get() || gen.optBoolean("cancelled", false)) {
                        summary = ctx.getString(R.string.agent_summary_stopped);
                        emit(listener, step, limit, summary);
                        break;
                    }
                    if (!gen.optBoolean("ok", false)) {
                        String err = gen.optString("hint", ctx.getString(R.string.agent_error_inference_default));
                        String errorCode = gen.optString("error_code",
                                gen.optString("error", "local_llm_inference_failed"));
                        emit(listener, step, limit, ctx.getString(R.string.agent_error_prefix_fmt, err));
                        out.put("ok", false);
                        out.put("error_code", errorCode);
                        out.put("error", err);
                        out.put("hint", err);
                        out.put("steps", stepsLog);
                        out.put("steps_executed", stepsLog.length());
                        return out;
                    }
                    lastModel = gen.optString("model", lastModel);
                    lastBackend = gen.optString("backend", lastBackend);
                    String rawText = gen.optString("text", "");

                    JSONObject decision = parseDecisionJson(rawText);
                    if (decision == null) {
                        String preview = rawText.length() > 140 ? rawText.substring(0, 140) + "..." : rawText;
                        JSONObject stepRec = new JSONObject();
                        stepRec.put("step", step);
                        stepRec.put("error", "invalid_json");
                        stepRec.put("raw", preview);
                        stepsLog.put(stepRec);
                        history.append(step).append(". invalid JSON output, retry with strict JSON only.\n");
                        emit(listener, step, limit, ctx.getString(R.string.agent_json_retry_fmt, preview));
                        continue;
                    }

                    List<JSONObject> actionQueue = extractActionQueue(decision);
                    boolean stopOuterLoop = false;
                    McpAccessibilityService svcBatch = McpAccessibilityService.getInstance();
                    int batchDid = McpAccessibilityService.getTargetDisplayId();
                    String batchStartPkg = (svcBatch != null && batchDid >= 0) ? svcBatch.getForegroundPackageOnDisplay(batchDid) : "";

                    for (int ai = 0; ai < actionQueue.size(); ai++) {
                        JSONObject actObj = normalizeCompactAction(actionQueue.get(ai));
                        String toolName = actObj.optString("tool", "").trim();
                        JSONObject toolArgs = stripNullValues(actObj.optJSONObject("args"));

                        if (toolName.isEmpty() || "done".equalsIgnoreCase(toolName) || "finish".equalsIgnoreCase(toolName)
                                || actObj.optBoolean("done", false)) {
                            summary = toolArgs.optString("summary", actObj.optString("summary", ctx.getString(R.string.agent_task_complete)));
                            finished = true;
                            JSONObject stepRec = new JSONObject();
                            stepRec.put("step", step);
                            stepRec.put("tool", "done");
                            stepRec.put("summary", summary);
                            stepsLog.put(stepRec);
                            emit(listener, step, limit, ctx.getString(R.string.agent_done_prefix_fmt, summary));
                            stopOuterLoop = true;
                            break;
                        }

                        // Built-in meta tool: inspect exact schema of any registered MCP tools on demand
                        if ("a11y_find_tools".equalsIgnoreCase(toolName) || "find_tools".equalsIgnoreCase(toolName)) {
                            String q = toolArgs.optString("query",
                                    toolArgs.optString("name", toolArgs.optString("q", userGoal)));
                            LinkedHashMap<String, String> found = new LinkedHashMap<>();
                            addMatchedTools(allTools, q, 6, found);
                            for (Map.Entry<String, String> e : found.entrySet()) {
                                inspectedTools.put(e.getKey(), e.getValue());
                            }
                            String foundNames = found.isEmpty()
                                    ? ctx.getString(R.string.agent_no_matching_tools)
                                    : String.join(", ", found.keySet());
                            JSONObject stepRec = new JSONObject();
                            stepRec.put("step", step);
                            stepRec.put("tool", "a11y_find_tools");
                            stepRec.put("args", toolArgs);
                            stepRec.put("ok", true);
                            stepRec.put("result", foundNames);
                            stepsLog.put(stepRec);
                            history.append(step).append(". a11y_find_tools(").append(q).append(") -> ")
                                    .append(foundNames).append("\n");
                            lastStepSucceeded = false;
                            emit(listener, step, limit, ctx.getString(R.string.agent_tool_schema_lookup_fmt, q, foundNames));
                            break;
                        }

                        // Explicit on-demand screen dump
                        if ("a11y_dump".equalsIgnoreCase(toolName) || "dump".equalsIgnoreCase(toolName)) {
                            emit(listener, step, limit, ctx.getString(R.string.agent_progress_screen_capture));
                            ScreenCapture cap = captureCompactScreen(ctx);
                            lastScreenSummary = cap.summary;
                            needsScreenRefresh = false;
                            String brief = lastScreenSummary.length() > 90
                                    ? lastScreenSummary.substring(0, 90).replace("\n", " ") + "..."
                                    : lastScreenSummary.replace("\n", " ");
                            JSONObject stepRec = new JSONObject();
                            stepRec.put("step", step);
                            stepRec.put("timestamp", formatNowTs());
                            stepRec.put("tool", "a11y_dump");
                            stepRec.put("args", toolArgs);
                            stepRec.put("ok", true);
                            stepRec.put("display", cap.label);
                            stepRec.put("result", brief);
                            stepsLog.put(stepRec);
                            history.append(step).append(". a11y_dump() -> ").append(cap.label).append("\n");
                            lastStepSucceeded = false;
                            emit(listener, step, limit, ctx.getString(R.string.agent_screen_captured_fmt, cap.label));
                            break;
                        }

                        // Normalize common small-model tool aliases
                        NormalizedCall norm = normalizeCall(ctx, toolName, toolArgs, allToolNames);
                        toolName = norm.toolName;
                        toolArgs = stripNullValues(norm.args);

                        if (BLOCKED_TOOLS.contains(toolName) || !toolName.startsWith("a11y_")) {
                            String err = ctx.getString(R.string.agent_tool_unavailable_fmt, toolName);
                            JSONObject stepRec = new JSONObject();
                            stepRec.put("step", step);
                            stepRec.put("tool", toolName);
                            stepRec.put("ok", false);
                            stepRec.put("error", err);
                            stepsLog.put(stepRec);
                            history.append(step).append(". ").append(toolName).append(" -> rejected\n");
                            emit(listener, step, limit, err);
                            break;
                        }

                        if (cancelRequested.get()) {
                            summary = ctx.getString(R.string.agent_summary_stopped);
                            emit(listener, step, limit, summary);
                            stopOuterLoop = true;
                            break;
                        }

                        String callSig = toolName + "|" + toolArgs.toString();
                        if (lastStepSucceeded && !UI_MUTATING_TOOLS.contains(toolName) && callSig.equals(lastSuccessSig)) {
                            summary = ctx.getString(R.string.agent_summary_completed_prefix_fmt, toolName)
                                    + (lastSuccessBrief.isEmpty() ? "" : " · " + lastSuccessBrief);
                            finished = true;
                            JSONObject stepRec = new JSONObject();
                            stepRec.put("step", step);
                            stepRec.put("tool", "done");
                            stepRec.put("auto_completed", true);
                            stepRec.put("summary", summary);
                            stepsLog.put(stepRec);
                            emit(listener, step, limit, ctx.getString(R.string.agent_done_prefix_fmt, summary));
                            stopOuterLoop = true;
                            break;
                        }

                        String preActionSig = (svcBatch != null && batchDid >= 0) ? svcBatch.getWindowSignature(batchDid) : "";
                        emit(listener, step, limit, ctx.getString(R.string.agent_tool_running_fmt, toolName, compactJson(toolArgs, 90)));
                        if ("a11y_tap".equals(toolName)) {
                            int tx = toolArgs.optInt("x", -1);
                            int ty = toolArgs.optInt("y", -1);
                            if (tx >= 0 && ty >= 0) {
                                VisionFeedbackOverlay.showTouchCursor(ctx, tx, ty);
                            }
                        }
                        JSONObject toolRes = McpHttpServer.runInternalTool(ctx, toolName, toolArgs);
                        // If a11y_set_text failed because node_id became stale (e.g. live chat message arrived
                        // or model copied an example id), retry immediately targeting the active/visible EditText.
                        if ("a11y_set_text".equals(toolName)
                                && !toolRes.optBoolean("ok", !toolRes.optBoolean("isError", false))
                                && toolArgs.has("node_id")) {
                            JSONObject retryArgs = new JSONObject(toolArgs.toString());
                            retryArgs.remove("node_id");
                            JSONObject retryRes = McpHttpServer.runInternalTool(ctx, toolName, retryArgs);
                            if (retryRes != null && retryRes.optBoolean("ok", !retryRes.optBoolean("isError", false))) {
                                toolRes = retryRes;
                            }
                        }
                        if ("a11y_click_node".equals(toolName) && toolRes.optBoolean("ok", false)) {
                            int cx = toolRes.optInt("x", toolRes.optInt("cx", -1));
                            int cy = toolRes.optInt("y", toolRes.optInt("cy", -1));
                            if (cx >= 0 && cy >= 0) {
                                VisionFeedbackOverlay.showTouchCursor(ctx, cx, cy);
                            }
                        }
                        boolean toolOk = toolRes.optBoolean("ok", !toolRes.optBoolean("isError", false));
                        String resBrief = summarizeToolResult(ctx, toolRes);

                        JSONObject stepRec = new JSONObject();
                        stepRec.put("step", step);
                        stepRec.put("timestamp", formatNowTs());
                        stepRec.put("tool", toolName);
                        stepRec.put("args", toolArgs);
                        stepRec.put("ok", toolOk);
                        stepRec.put("result", resBrief);
                        stepsLog.put(stepRec);

                        history.append(step).append(". ")
                                .append(toolName).append("(").append(compactJson(toolArgs, 70)).append(") -> ")
                                .append(toolOk ? "OK" : "ERR (do not repeat)").append(": ").append(resBrief).append("\n");
                        emit(listener, step, limit,
                                (toolOk ? ctx.getString(R.string.agent_tool_success_prefix) : ctx.getString(R.string.agent_tool_error_prefix)) + toolName + " · " + resBrief);

                        boolean isUiMut = UI_MUTATING_TOOLS.contains(toolName);
                        if (!toolOk) {
                            lastStepSucceeded = false;
                            lastStepWasUiMutating = false;
                            lastSuccessSig = "";
                            lastSuccessBrief = "";
                            if (callSig.equals(lastFailedSig)) {
                                consecutiveSameFail++;
                            } else {
                                lastFailedSig = callSig;
                                consecutiveSameFail = 1;
                            }
                            if (consecutiveSameFail >= 2) {
                                summary = ctx.getString(R.string.agent_repeated_tool_failure_fmt, toolName, resBrief);
                                emit(listener, step, limit, summary);
                                stopOuterLoop = true;
                                break;
                            }
                            if (isUiMut) {
                                needsScreenRefresh = true;
                            }
                            break;
                        } else {
                            lastFailedSig = "";
                            consecutiveSameFail = 0;
                            lastStepSucceeded = true;
                            lastStepWasUiMutating = isUiMut;
                            lastSuccessSig = callSig;
                            lastSuccessBrief = resBrief;
                        }

                        if (isUiMut) {
                            needsScreenRefresh = true;
                            boolean hasMoreInBatch = (ai + 1 < actionQueue.size());
                            if ("a11y_launch_app".equals(toolName) || "a11y_open_url".equals(toolName)) {
                                String targetPkg = toolArgs.optString("package_name", "").trim();
                                waitForAppForegroundSettle(targetPkg, 2400L);
                                // Always re-observe after launching a new app rather than tapping blind.
                                if (hasMoreInBatch) break;
                            } else {
                                waitForUiSettle(preActionSig, 110L, hasMoreInBatch ? 500L : 850L, 160L);
                                if (hasMoreInBatch && svcBatch != null && batchDid >= 0) {
                                    String nowPkg = svcBatch.getForegroundPackageOnDisplay(batchDid);
                                    if (batchStartPkg != null && !batchStartPkg.isEmpty()
                                            && nowPkg != null && !nowPkg.isEmpty()
                                            && !batchStartPkg.equals(nowPkg)) {
                                        // Foreground app changed mid-batch: stop and re-observe.
                                        break;
                                    }
                                }
                            }
                        }
                    }
                    if (stopOuterLoop) {
                        break;
                    }
                }

                if (!finished && summary.isEmpty()) {
                    summary = ctx.getString(R.string.agent_max_steps_fmt, limit);
                    emit(listener, limit, limit, summary);
                }

                out.put("ok", true);
                out.put("done", finished);
                out.put("cancelled", cancelRequested.get());
                out.put("summary", summary);
                out.put("steps_executed", stepsLog.length());
                out.put("steps", stepsLog);
                out.put("model", lastModel);
                out.put("backend", lastBackend);
                return out;
            } finally {
                running.set(false);
            }
        } catch (Throwable t) {
            running.set(false);
            try {
                out.put("ok", false);
                out.put("error_code", "agent_internal_error");
                out.put("error", ctx.getString(R.string.agent_error_unexpected));
                out.put("hint", ctx.getString(R.string.agent_error_unexpected));
                out.put("detail", t.getClass().getSimpleName());
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    private static String buildOtherToolsCatalog(JSONArray allTools, Set<String> allNamesOut) {
        if (allTools == null || allTools.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < allTools.length(); i++) {
            JSONObject t = allTools.optJSONObject(i);
            if (t == null) continue;
            String name = t.optString("name", "").trim();
            if (name.isEmpty() || BLOCKED_TOOLS.contains(name)) continue;
            allNamesOut.add(name);
            if (CORE_TOOL_NAMES.contains(name)) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(name);
        }
        return sb.toString();
    }

    private static void addMatchedTools(JSONArray allTools, String query, int maxCount, LinkedHashMap<String, String> out) {
        if (allTools == null || allTools.length() == 0 || query == null) return;
        String expanded = query.toLowerCase(Locale.US);
        StringBuilder expBuf = new StringBuilder(expanded);
        for (String[] pair : KO_EN_HINTS) {
            if (expanded.contains(pair[0])) {
                expBuf.append(' ').append(pair[1]);
            }
        }
        String[] rawTokens = expBuf.toString().split("[^a-z0-9가-힣_]+");
        List<String> tokens = new ArrayList<>();
        for (String tk : rawTokens) {
            if (tk != null && tk.length() >= 2) {
                tokens.add(tk);
            }
        }
        if (tokens.isEmpty()) return;

        final class Scored {
            final String name;
            final String summaryLine;
            final int score;
            Scored(String n, String s, int sc) {
                name = n;
                summaryLine = s;
                score = sc;
            }
        }
        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < allTools.length(); i++) {
            JSONObject t = allTools.optJSONObject(i);
            if (t == null) continue;
            String name = t.optString("name", "").trim();
            if (name.isEmpty() || BLOCKED_TOOLS.contains(name)) continue;
            String desc = t.optString("description", "");
            String nameLow = name.toLowerCase(Locale.US);
            String descLow = desc.toLowerCase(Locale.US);
            String propsSummary = formatToolPropsWithHints(t);
            String propsLow = propsSummary.toLowerCase(Locale.US);

            int sc = 0;
            if (expanded.contains(nameLow)) sc += 20;
            for (String tk : tokens) {
                if (nameLow.equals(tk)) sc += 15;
                else if (nameLow.contains(tk)) sc += 6;
                if (propsLow.contains(tk)) sc += 2;
                if (descLow.contains(tk)) sc += 2;
            }
            if (sc > 0) {
                String shortDesc = desc.length() > 75 ? desc.substring(0, 75) + "..." : desc;
                String line = name + "({" + propsSummary + "}): " + shortDesc;
                scored.add(new Scored(name, line, sc));
            }
        }
        Collections.sort(scored, (a, b) -> Integer.compare(b.score, a.score));
        int added = 0;
        for (Scored s : scored) {
            if (added >= maxCount) break;
            if (!out.containsKey(s.name)) {
                out.put(s.name, s.summaryLine);
                added++;
            }
        }
    }

    private static String formatToolPropsWithHints(JSONObject toolDef) {
        JSONObject schema = toolDef.optJSONObject("inputSchema");
        JSONObject props = schema != null ? schema.optJSONObject("properties") : null;
        if (props == null) return "";
        StringBuilder sb = new StringBuilder();
        Iterator<String> keys = props.keys();
        int cnt = 0;
        while (keys.hasNext() && cnt < 6) {
            String k = keys.next();
            if (cnt > 0) sb.append(", ");
            sb.append(k);
            JSONObject p = props.optJSONObject(k);
            if (p != null) {
                String hint = extractCompactEnumOrType(p);
                if (!hint.isEmpty()) {
                    sb.append("(").append(hint).append(")");
                }
            }
            cnt++;
        }
        return sb.toString();
    }

    private static String extractCompactEnumOrType(JSONObject propDef) {
        JSONArray en = propDef.optJSONArray("enum");
        if (en != null && en.length() > 0) {
            StringBuilder eb = new StringBuilder();
            for (int i = 0; i < en.length() && i < 6; i++) {
                if (i > 0) eb.append('|');
                eb.append(en.optString(i, ""));
            }
            return eb.toString();
        }
        String desc = propDef.optString("description", "").trim();
        if (desc.contains("|")) {
            // Pull the compact pipe-separated option list (e.g. "status | on | off")
            int paren = desc.indexOf('(');
            String candidate = paren > 0 ? desc.substring(0, paren).trim() : desc;
            if (candidate.contains("|")) {
                candidate = candidate.replaceAll("\\s*\\|\\s*", "|");
                if (candidate.length() > 42) candidate = candidate.substring(0, 42);
                return candidate;
            }
        }
        return propDef.optString("type", "");
    }

    private static JSONObject stripNullValues(JSONObject raw) {
        JSONObject clean = new JSONObject();
        if (raw == null) return clean;
        Iterator<String> keys = raw.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            Object v = raw.opt(k);
            if (v != null && v != JSONObject.NULL) {
                try {
                    clean.put(k, v);
                } catch (Exception ignored) {
                }
            }
        }
        return clean;
    }

    private static void emit(AgentListener listener, int step, int maxSteps, String msg) {
        if (listener != null) {
            try {
                listener.onStep(step, maxSteps, msg);
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class ScreenCapture {
        final String summary;
        final String label;
        ScreenCapture(String summary, String label) {
            this.summary = summary;
            this.label = label;
        }
    }

    private static String formatNowTs() {
        return new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date());
    }

    private static String formatDisplayLabel(Context ctx, String mode, int displayId, String pkg) {
        String label;
        if (displayId > 0) {
            label = ShizukuBridge.MODE_DESKTOP.equals(mode)
                    ? ctx.getString(R.string.agent_display_desktop_fmt, displayId)
                    : ctx.getString(R.string.agent_display_virtual_fmt, displayId);
        } else if (displayId == 0) {
            label = ctx.getString(R.string.agent_display_fullscreen);
        } else {
            label = ctx.getString(R.string.agent_display_inactive);
        }
        return (pkg != null && !pkg.isEmpty()) ? (label + " · " + pkg) : label;
    }

    private static ScreenCapture captureCompactScreen(Context ctx) {
        String summary = captureCompactScreenSummary(ctx);
        int did = McpAccessibilityService.getTargetDisplayId();
        String mode = ShizukuBridge.getEffectiveLaunchMode(ctx);
        String pkg = "";
        if (summary != null) {
            for (String line : summary.split("\n")) {
                if (line.startsWith("Package: ")) {
                    pkg = line.substring("Package: ".length()).trim();
                    break;
                }
            }
        }
        return new ScreenCapture(summary, formatDisplayLabel(ctx, mode, did, pkg));
    }

    private static void waitForAppForegroundSettle(String targetPkg, long maxWaitMs) {
        long deadline = android.os.SystemClock.uptimeMillis() + maxWaitMs;
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        int did = McpAccessibilityService.getTargetDisplayId();
        String initialFg = (svc != null && did >= 0) ? svc.getForegroundPackageOnDisplay(did) : "";
        String switchedSig = "";
        boolean switched = false;
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (cancelRequested.get()) return;
            try {
                Thread.sleep(100L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
            if (svc != null && did >= 0) {
                String fg = svc.getForegroundPackageOnDisplay(did);
                if (fg != null && !fg.isEmpty()) {
                    if (!targetPkg.isEmpty() && targetPkg.equals(fg)) {
                        switched = true;
                        switchedSig = svc.getWindowSignature(did);
                        break;
                    }
                    if (!fg.equals(initialFg)) {
                        switched = true;
                        switchedSig = svc.getWindowSignature(did);
                        break;
                    }
                }
            }
        }
        if (!cancelRequested.get()) {
            waitForUiSettle(switchedSig, switched ? 150L : 120L, switched ? 650L : 350L, 170L);
        }
    }

    /**
     * Adaptive UI settle wait: exits early once the accessibility window signature changes
     * and remains stable for quietMs, avoiding fixed 550ms+ sleeps on fast UI transitions.
     */
    private static void waitForUiSettle(String prevSig, long minWaitMs, long maxWaitMs, long quietMs) {
        long start = android.os.SystemClock.uptimeMillis();
        long deadline = start + Math.max(minWaitMs, maxWaitMs);
        try {
            Thread.sleep(Math.max(40L, minWaitMs));
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return;
        }
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        int did = McpAccessibilityService.getTargetDisplayId();
        if (svc == null || did < 0) return;

        String lastSig = svc.getWindowSignature(did);
        boolean changed = prevSig != null && !prevSig.isEmpty() && !prevSig.equals(lastSig);
        long lastChangeAt = android.os.SystemClock.uptimeMillis();
        long sameWindowCap = start + Math.min(maxWaitMs, 380L);

        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (cancelRequested.get()) return;
            long now = android.os.SystemClock.uptimeMillis();
            if (changed && (now - lastChangeAt) >= quietMs) {
                return;
            }
            if (!changed && now >= sameWindowCap) {
                return;
            }
            try {
                Thread.sleep(60L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
            String curSig = svc.getWindowSignature(did);
            if (!curSig.equals(lastSig)) {
                lastSig = curSig;
                changed = true;
                lastChangeAt = android.os.SystemClock.uptimeMillis();
            }
        }
    }

    private static List<JSONObject> extractActionQueue(JSONObject decision) {
        List<JSONObject> list = new ArrayList<>();
        if (decision == null) return list;
        JSONArray arr = decision.optJSONArray("actions");
        if (arr == null) arr = decision.optJSONArray("steps");
        if (arr != null && arr.length() > 0) {
            int maxBatch = Math.min(3, arr.length());
            for (int i = 0; i < maxBatch; i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item != null) list.add(item);
            }
            if (!list.isEmpty()) return list;
        }
        list.add(decision);
        return list;
    }

    private static JSONObject normalizeCompactAction(JSONObject obj) {
        if (obj == null) return new JSONObject();
        if (obj.has("tool") && !obj.optString("tool", "").trim().isEmpty()) {
            return obj;
        }
        String d = obj.optString("do", obj.optString("action", "")).trim().toLowerCase(Locale.US);
        if (d.isEmpty()) return obj;
        JSONObject out = new JSONObject();
        JSONObject args = new JSONObject();
        try {
            if ("done".equals(d) || "finish".equals(d)) {
                out.put("tool", "done");
                args.put("summary", obj.optString("summary", obj.optString("note", "")));
            } else if ("tap".equals(d) || "click".equals(d)) {
                if (obj.has("x") && obj.has("y") && !obj.has("id") && !obj.has("node_id") && !obj.has("text")) {
                    out.put("tool", "a11y_tap");
                    args.put("x", obj.optInt("x"));
                    args.put("y", obj.optInt("y"));
                } else {
                    out.put("tool", "a11y_click_node");
                    if (obj.has("id")) args.put("node_id", obj.optInt("id"));
                    if (obj.has("node_id")) args.put("node_id", obj.optInt("node_id"));
                    if (obj.has("text")) args.put("text", obj.optString("text"));
                    if (obj.has("desc")) args.put("desc", obj.optString("desc"));
                }
            } else if ("type".equals(d) || "input".equals(d) || "set_text".equals(d)) {
                out.put("tool", "a11y_set_text");
                if (obj.has("id")) args.put("node_id", obj.optInt("id"));
                if (obj.has("node_id")) args.put("node_id", obj.optInt("node_id"));
                if (obj.has("text")) args.put("text", obj.optString("text"));
                if (obj.has("submit")) args.put("submit", obj.optBoolean("submit", false));
            } else if ("launch".equals(d) || "open".equals(d) || "open_app".equals(d)) {
                out.put("tool", "a11y_launch_app");
                String app = obj.optString("app", obj.optString("query", obj.optString("package_name", "")));
                args.put("query", app);
            } else if ("scroll".equals(d)) {
                out.put("tool", "a11y_scroll");
                args.put("direction", obj.optString("dir", obj.optString("direction", "down")));
            } else if ("back".equals(d) || "home".equals(d) || "recents".equals(d) || "enter".equals(d)
                    || "notifications".equals(d) || "quick_settings".equals(d)) {
                out.put("tool", "a11y_global_action");
                args.put("action", d);
            } else if ("url".equals(d) || "open_url".equals(d)) {
                out.put("tool", "a11y_open_url");
                args.put("url", obj.optString("url", ""));
            } else if ("dump".equals(d)) {
                out.put("tool", "a11y_dump");
            } else {
                out.put("tool", d);
                JSONObject existing = obj.optJSONObject("args");
                if (existing != null) args = existing;
            }
            out.put("args", args);
        } catch (Exception ignored) {
            return obj;
        }
        return out;
    }

    private static String captureCompactScreenSummary(Context ctx) {
        try {
            JSONObject dumpArgs = new JSONObject();
            dumpArgs.put("format", "compact");
            dumpArgs.put("diff", false);
            dumpArgs.put("interactive_only", true);
            dumpArgs.put("max_nodes", 65);
            JSONObject dumpRes = McpHttpServer.runInternalTool(ctx, "a11y_dump", dumpArgs);
            if (!dumpRes.optBoolean("ok", false)) {
                String reason = dumpRes.optString("error", dumpRes.optString("text", "screen unavailable"));
                if (McpAccessibilityService.getTargetDisplayId() < 0) {
                    return ctx.getString(R.string.agent_virtual_display_no_app_open);
                }
                return ctx.getString(R.string.agent_screen_unavailable_fmt, reason);
            }
            int did = dumpRes.optInt("display_id", McpAccessibilityService.getTargetDisplayId());
            String dMode = dumpRes.optString("display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
            String pkg = dumpRes.optString("package", dumpRes.optString("package_name", ""));
            String tree = dumpRes.optString("tree", "").trim();
            if (!tree.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                sb.append("Display: ").append(dMode).append(" (#").append(did).append(")\n");
                if (!pkg.isEmpty()) {
                    sb.append("Package: ").append(pkg).append("\n");
                }
                sb.append(tree.length() > 2400 ? tree.substring(0, 2400) : tree);
                return sb.toString();
            }
            JSONArray nodes = dumpRes.optJSONArray("nodes");
            if (nodes == null) nodes = dumpRes.optJSONArray("items");

            StringBuilder sb = new StringBuilder();
            if (!pkg.isEmpty()) {
                sb.append("Package: ").append(pkg).append("\n");
            }
            if (nodes == null || nodes.length() == 0) {
                String raw = dumpRes.optString("text", "");
                if (!raw.isEmpty()) {
                    sb.append(raw.length() > 900 ? raw.substring(0, 900) : raw);
                } else {
                    sb.append(ctx.getString(R.string.agent_screen_no_nodes));
                }
                return sb.toString();
            }

            int shown = 0;
            int maxNodes = 50;
            for (int i = 0; i < nodes.length() && shown < maxNodes; i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                String text = n.optString("text", n.optString("t", "")).trim();
                String desc = n.optString("desc", n.optString("content_desc", n.optString("d", ""))).trim();
                boolean clickable = n.optBoolean("clickable", n.optBoolean("c", false));
                boolean editable = n.optBoolean("editable", n.optBoolean("e", false));
                if (text.isEmpty() && desc.isEmpty() && !editable) continue;

                String label = !text.isEmpty() ? text : desc;
                if (label.length() > 40) label = label.substring(0, 40) + "…";

                int cx = -1;
                int cy = -1;
                if (n.has("cx") && n.has("cy")) {
                    cx = n.optInt("cx", -1);
                    cy = n.optInt("cy", -1);
                } else {
                    JSONArray b = n.optJSONArray("b");
                    if (b != null && b.length() == 4) {
                        cx = (b.optInt(0) + b.optInt(2)) / 2;
                        cy = (b.optInt(1) + b.optInt(3)) / 2;
                    }
                }

                sb.append("- \"").append(label.replace("\n", " ")).append("\"");
                if (editable) sb.append(" [input]");
                else if (clickable) sb.append(" [btn]");
                if (cx >= 0 && cy >= 0) {
                    sb.append(" (").append(cx).append(",").append(cy).append(")");
                }
                sb.append("\n");
                shown++;
            }
            if (shown == 0) {
                sb.append(ctx.getString(R.string.agent_screen_no_interactive_elements));
            }
            return sb.toString().trim();
        } catch (Throwable t) {
            return ctx.getString(R.string.agent_screen_capture_error_fmt,
                    t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
        }
    }

    private static final class NormalizedCall {
        final String toolName;
        final JSONObject args;
        NormalizedCall(String toolName, JSONObject args) {
            this.toolName = toolName;
            this.args = args;
        }
    }

    private static NormalizedCall normalizeCall(Context ctx, String rawName, JSONObject rawArgs, Set<String> allToolNames) {
        String name = rawName.trim().toLowerCase(Locale.US);
        JSONObject args = rawArgs != null ? rawArgs : new JSONObject();
        try {
            if (!name.startsWith("a11y_") && allToolNames != null && allToolNames.contains("a11y_" + name)) {
                name = "a11y_" + name;
            }
            if ("a11y_back".equals(name) || "back".equals(name)) {
                JSONObject a = new JSONObject();
                a.put("action", "back");
                return new NormalizedCall("a11y_global_action", a);
            }
            if ("a11y_home".equals(name) || "home".equals(name)) {
                JSONObject a = new JSONObject();
                a.put("action", "home");
                return new NormalizedCall("a11y_global_action", a);
            }
            if ("a11y_global_action".equals(name)) {
                String act = args.optString("action", "").trim().toLowerCase(Locale.US);
                if ("volume_up".equals(act) || "volume_down".equals(act) || "mute".equals(act) || "volume_mute".equals(act)) {
                    return buildRelativeVolumeCall(ctx, "music", act);
                }
            }
            if ("a11y_set_volume".equals(name) || "a11y_volume".equals(name)) {
                String dir = args.optString("direction", args.optString("action", "")).trim().toLowerCase(Locale.US);
                if (!dir.isEmpty() && !args.has("percent") && !args.has("level") && !args.has("ringer_mode")) {
                    String stream = args.optString("stream", "music").trim().toLowerCase(Locale.US);
                    return buildRelativeVolumeCall(ctx, stream, dir);
                }
                return new NormalizedCall("a11y_set_volume", args);
            }
            if ("a11y_click_text".equals(name) || "click".equals(name) || "click_node".equals(name)) {
                return new NormalizedCall("a11y_click_node", args);
            }
            if ("a11y_launch_app".equals(name) || "launch_app".equals(name)) {
                String pkg = args.optString("package_name", args.optString("package", "")).trim();
                String query = args.optString("query", args.optString("app", args.optString("name", ""))).trim();
                if (pkg.isEmpty() && !query.isEmpty()) {
                    pkg = query;
                }
                if (!pkg.isEmpty() && !pkg.contains(".")) {
                    String resolved = resolvePackageByQuery(ctx, pkg);
                    if (resolved != null && !resolved.isEmpty()) {
                        pkg = resolved;
                    }
                }
                JSONObject a = new JSONObject();
                a.put("package_name", pkg);
                return new NormalizedCall("a11y_launch_app", a);
            }
            if ("a11y_set_text".equals(name)) {
                if (!args.has("ime_fallback")) {
                    args.put("ime_fallback", true);
                }
            }
            if ("a11y_click_node".equals(name)) {
                if (!args.has("fallback_tap")) {
                    args.put("fallback_tap", true);
                }
            }
        } catch (Exception ignored) {
        }
        return new NormalizedCall(name, args);
    }

    private static NormalizedCall buildRelativeVolumeCall(Context ctx, String stream, String dir) {
        JSONObject a = new JSONObject();
        try {
            String stName = (stream == null || stream.isEmpty()) ? "music" : stream;
            int streamType = android.media.AudioManager.STREAM_MUSIC;
            if ("ring".equals(stName)) streamType = android.media.AudioManager.STREAM_RING;
            else if ("alarm".equals(stName)) streamType = android.media.AudioManager.STREAM_ALARM;
            else if ("notification".equals(stName)) streamType = android.media.AudioManager.STREAM_NOTIFICATION;
            else if ("call".equals(stName)) streamType = android.media.AudioManager.STREAM_VOICE_CALL;

            int targetPct = 50;
            android.media.AudioManager am = (android.media.AudioManager)
                    ctx.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int cur = am.getStreamVolume(streamType);
                int max = Math.max(1, am.getStreamMaxVolume(streamType));
                int curPct = Math.round((cur * 100f) / max);
                if (dir.contains("mute")) {
                    targetPct = 0;
                } else if (dir.contains("down") || dir.contains("lower") || dir.contains("dec")) {
                    targetPct = Math.max(0, curPct - 15);
                } else {
                    targetPct = Math.min(100, curPct + 15);
                }
            }
            a.put("stream", stName);
            a.put("percent", targetPct);
        } catch (Exception ignored) {
        }
        return new NormalizedCall("a11y_set_volume", a);
    }

    private static String resolvePackageByQuery(Context ctx, String query) {
        if (query == null || query.trim().isEmpty()) return null;
        try {
            JSONObject qArgs = new JSONObject();
            qArgs.put("query", query);
            qArgs.put("include_system", true);
            qArgs.put("limit", 10);
            JSONObject res = McpHttpServer.runInternalTool(ctx, "a11y_list_apps", qArgs);
            JSONArray apps = res.optJSONArray("apps");
            if (apps == null) apps = res.optJSONArray("items");
            if (apps != null && apps.length() > 0) {
                String qLow = query.toLowerCase(Locale.US);
                for (int i = 0; i < apps.length(); i++) {
                    JSONObject a = apps.optJSONObject(i);
                    if (a == null) continue;
                    String label = a.optString("label", "").trim().toLowerCase(Locale.US);
                    String pkg = a.optString("package_name", "").trim();
                    if (label.equals(qLow) && !pkg.isEmpty()) {
                        return pkg;
                    }
                }
                JSONObject first = apps.optJSONObject(0);
                if (first != null) {
                    String p = first.optString("package_name", "");
                    if (!p.isEmpty()) return p;
                }
            }
            // Fallback: match against all installed apps ignoring spaces/dots/punctuation
            // (e.g., "KakaoTalk" -> "com.kakao.talk", "네이버지도" -> "네이버 지도")
            String qCompact = query.toLowerCase(Locale.US).replaceAll("[\\s._-]+", "");
            String aliasKo = null;
            if ("kakaotalk".equals(qCompact) || "kakao".equals(qCompact)) aliasKo = "카카오톡";
            else if ("youtube".equals(qCompact)) aliasKo = "유튜브";
            else if ("navermap".equals(qCompact)) aliasKo = "네이버지도";
            else if ("googlemaps".equals(qCompact) || "maps".equals(qCompact)) aliasKo = "지도";
            else if ("settings".equals(qCompact)) aliasKo = "설정";
            else if ("camera".equals(qCompact)) aliasKo = "카메라";
            else if ("gallery".equals(qCompact)) aliasKo = "갤러리";
            else if ("messages".equals(qCompact)) aliasKo = "메시지";
            else if ("phone".equals(qCompact)) aliasKo = "전화";
            else if ("chrome".equals(qCompact)) aliasKo = "크롬";
            else if ("instagram".equals(qCompact)) aliasKo = "인스타그램";
            else if ("coupang".equals(qCompact)) aliasKo = "쿠팡";
            else if ("toss".equals(qCompact)) aliasKo = "토스";

            JSONObject allArgs = new JSONObject();
            allArgs.put("include_system", true);
            allArgs.put("limit", 250);
            JSONObject allRes = McpHttpServer.runInternalTool(ctx, "a11y_list_apps", allArgs);
            JSONArray allApps = allRes.optJSONArray("apps");
            if (allApps == null) allApps = allRes.optJSONArray("items");
            if (allApps != null) {
                String fallbackPkg = null;
                for (int i = 0; i < allApps.length(); i++) {
                    JSONObject a = allApps.optJSONObject(i);
                    if (a == null) continue;
                    String pkg = a.optString("package_name", "").trim();
                    if (pkg.isEmpty()) continue;
                    String labelCompact = a.optString("label", "").trim().toLowerCase(Locale.US).replaceAll("[\\s._-]+", "");
                    String pkgCompact = pkg.toLowerCase(Locale.US).replaceAll("[\\s._-]+", "");
                    if (labelCompact.equals(qCompact) || (aliasKo != null && labelCompact.equals(aliasKo))) {
                        return pkg;
                    }
                    if (fallbackPkg == null && qCompact.length() >= 3
                            && (pkgCompact.contains(qCompact)
                                || (aliasKo != null && labelCompact.contains(aliasKo)))) {
                        fallbackPkg = pkg;
                    }
                }
                if (fallbackPkg != null) return fallbackPkg;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static final String SICO_SYSTEM_PROMPT =
            "# Role: Android Phone Operator AI\n"
            + "You are an AI that controls an Android phone to complete user requests. Your responsibilities:\n"
            + "- Answer questions by retrieving information from the phone.\n"
            + "- Perform tasks by executing precise actions.\n\n"
            + "# Action Framework\n"
            + "Place exactly one of these action JSON objects directly inside `<tool_call>`:\n"
            + "| Action | Description | Action JSON |\n"
            + "|---|---|---|\n"
            + "| `click` | Tap visible element | `{\"action_type\":\"click\",\"coordinate\":[500,500]}` |\n"
            + "| `double_tap` | Double-tap visible element | `{\"action_type\":\"double_tap\",\"coordinate\":[500,500]}` |\n"
            + "| `long_press` | Long-press visible element | `{\"action_type\":\"long_press\",\"coordinate\":[500,500]}` |\n"
            + "| `drag` | Drag from start to end | `{\"action_type\":\"drag\",\"start_coordinate\":[200,300],\"end_coordinate\":[800,700]}` |\n"
            + "| `input_text` | Type into field | `{\"action_type\":\"input_text\",\"text\":\"Hello\"}` |\n"
            + "| `answer` | Respond to user | `{\"action_type\":\"answer\",\"text\":\"It is 25 degrees.\"}` |\n"
            + "| `navigate_home` | Return to home screen | `{\"action_type\":\"navigate_home\"}` |\n"
            + "| `navigate_back` | Navigate back | `{\"action_type\":\"navigate_back\"}` |\n"
            + "| `navigate_recents` | Open recent apps | `{\"action_type\":\"navigate_recents\"}` |\n"
            + "| `scroll` | Scroll direction (up/down/left/right) | `{\"action_type\":\"scroll\",\"direction\":\"down\"}` |\n"
            + "| `status` | Mark task as `complete` or `infeasible` | `{\"action_type\":\"status\",\"goal_status\":\"complete\"}` |\n"
            + "| `wait` | Wait for screen to update | `{\"action_type\":\"wait\"}` |\n"
            + "| `keyboard_enter` | Press enter key | `{\"action_type\":\"keyboard_enter\"}` |\n\n"
            + "Note:\n"
            + "- First check the provided Accessibility UI Nodes list; if a matching label/button exists, prefer its exact [x,y] coordinate over guessing from the screenshot.\n"
            + "- x, y are numbers normalized to [0, 1000] relative to the screenshot (origin top-left).\n"
            + "- ALWAYS use `answer` to reply to user questions; `answer` terminates the task immediately.\n"
            + "- Scroll direction is INVERSE to swipe (scroll down to see lower content).\n"
            + "- If this action directly completes the user's goal, include `\"done\":true` in the same JSON object (e.g. `{\"action_type\":\"click\",\"coordinate\":[500,500],\"done\":true}`) so no extra confirmation step is needed.\n"
            + "- Output `<think>...</think><summary>...</summary><tool_call>{...}</tool_call>` with one valid JSON object inside `<tool_call>`.";

    private static String buildCompactVisionA11yHint(Context ctx, int origW, int origH) {
        try {
            JSONObject dumpArgs = new JSONObject();
            dumpArgs.put("interactive_only", true);
            dumpArgs.put("max_nodes", 40);
            JSONObject dump = McpHttpServer.runInternalTool(ctx, "a11y_dump", dumpArgs);
            if (dump == null || !dump.optBoolean("ok", false)) return "";
            JSONArray nodes = dump.optJSONArray("nodes");
            if (nodes == null || nodes.length() == 0) return "";
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (int i = 0; i < nodes.length() && count < 24; i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                String text = n.optString("text", n.optString("t", "")).trim();
                String desc = n.optString("desc", n.optString("content_desc", n.optString("d", ""))).trim();
                boolean editable = n.optBoolean("editable", n.optBoolean("e", false));
                String label = !text.isEmpty() ? text : desc;
                if (label.isEmpty() && !editable) continue;
                if (label.isEmpty()) label = "input";
                label = label.replace("\n", " ").replace("\"", "'");
                if (label.length() > 28) label = label.substring(0, 28) + "…";

                int cx = -1;
                int cy = -1;
                if (n.has("cx") && n.has("cy")) {
                    cx = n.optInt("cx", -1);
                    cy = n.optInt("cy", -1);
                } else {
                    JSONArray b = n.optJSONArray("b");
                    if (b == null) b = n.optJSONArray("bounds");
                    if (b != null && b.length() == 4) {
                        cx = (b.optInt(0) + b.optInt(2)) / 2;
                        cy = (b.optInt(1) + b.optInt(3)) / 2;
                    }
                }
                if (cx < 0 || cy < 0) continue;
                int nx = Math.max(0, Math.min(1000, Math.round(cx * 1000f / Math.max(1, origW))));
                int ny = Math.max(0, Math.min(1000, Math.round(cy * 1000f / Math.max(1, origH))));
                if (count > 0) sb.append(", ");
                if (editable) sb.append("[edit]");
                sb.append("\"").append(label).append("\"[").append(nx).append(",").append(ny).append("]");
                count++;
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static JSONObject runVisionSicoLoop(
            Context ctx, String userGoal, int limit, float temp, AgentListener listener) throws Exception {
        JSONObject out = new JSONObject();
        JSONArray stepsLog = new JSONArray();
        StringBuilder history = new StringBuilder();
        boolean finished = false;
        String summary = "";
        String lastModel = "";
        String lastBackend = "";
        String lastActionKey = "";
        int repeatCount = 0;

        // Multi-step Hybrid Fast-Path (Mobile Dive / @redp314 style):
        // Split chained commands and execute each resolvable clause via Accessibility Tree in ~0.3s
        // before invoking Sico-GUI Vision only for remaining visual/complex clauses.
        int fastStepsDone = 0;
        String effectiveGoal = userGoal.trim();
        if (!isScreenQuestionGoal(effectiveGoal.toLowerCase(java.util.Locale.US))) {
            java.util.List<String> normClauses = new java.util.ArrayList<>();
            java.util.regex.Matcher mOpen = java.util.regex.Pattern.compile("(.+?)\s*열고\s+(.+)").matcher(effectiveGoal);
            if (mOpen.matches()) {
                normClauses.add(mOpen.group(1).trim() + " 열어");
                normClauses.add(mOpen.group(2).trim());
            } else {
                String[] clauses = effectiveGoal.split("(?:,|\s*(?:그리고|다음에|다음|그다음|후에|하고|해서|and then|then|and)\s+)");
                for (String c : clauses) {
                    String t = c.trim();
                    if (!t.isEmpty()) normClauses.add(t);
                }
            }
            StringBuilder remaining = new StringBuilder();
            for (int ci = 0; ci < normClauses.size() && fastStepsDone < Math.min(4, limit); ci++) {
                if (cancelRequested.get()) break;
                String clause = normClauses.get(ci);
                long ft0 = System.currentTimeMillis();
                JSONObject fast = tryVisionFastPath(ctx, clause);
                long fms = System.currentTimeMillis() - ft0;
                if (fast != null) {
                    fastStepsDone++;
                    String fSum = fast.optString("summary", "실행 완료").replace("Fast-path: ", "");
                    String fAct = fast.optString("action", "fast_path");
                    String fLine = String.format(java.util.Locale.US, "⚡ %s (%.2fs)", fSum, fms / 1000.0);
                    JSONObject fRec = new JSONObject();
                    fRec.put("step", fastStepsDone);
                    fRec.put("vision", false);
                    fRec.put("fast_path", true);
                    fRec.put("action_type", fAct);
                    fRec.put("elapsed_ms", fms);
                    fRec.put("ok", true);
                    stepsLog.put(fRec);
                    emit(listener, fastStepsDone, limit, fLine);
                    history.append("Step ").append(fastStepsDone).append(": ").append(fSum).append(" [OK]\n");
                    if (ci + 1 < normClauses.size()) {
                        try { Thread.sleep(550L); } catch (InterruptedException ignored) {}
                    }
                } else {
                    if (remaining.length() > 0) remaining.append(", ");
                    remaining.append(clause);
                }
            }
            if (fastStepsDone > 0 && remaining.length() == 0) {
                summary = String.format(java.util.Locale.US, "⚡ 완료 (%d단계)", fastStepsDone);
                out.put("ok", true);
                out.put("vision", true);
                out.put("fast_path", true);
                out.put("summary", summary);
                out.put("steps", stepsLog);
                out.put("steps_executed", fastStepsDone);
                return out;
            }
            if (fastStepsDone > 0 && remaining.length() > 0) {
                effectiveGoal = remaining.toString();
            }
        }

        int startStep = fastStepsDone + 1;
        for (int step = startStep; step <= limit; step++) {
            if (cancelRequested.get()) {
                summary = ctx.getString(R.string.agent_summary_stopped);
                emit(listener, step, limit, summary);
                break;
            }

            long stepT0 = System.currentTimeMillis();
            emit(listener, step, limit, ctx.getString(R.string.agent_vision_inferring));
            String[] capErr = new String[1];
            android.graphics.Bitmap rawBmp = captureVisionScreenshot(ctx, capErr);
            if (rawBmp == null) {
                String baseErr = ctx.getString(R.string.agent_vision_screenshot_failed);
                summary = (capErr[0] != null && !capErr[0].isEmpty())
                        ? (baseErr + " (" + capErr[0] + ")")
                        : baseErr;
                emit(listener, step, limit, summary);
                out.put("ok", false);
                out.put("error", summary);
                out.put("steps", stepsLog);
                return out;
            }
            int origW = Math.max(1, rawBmp.getWidth());
            int origH = Math.max(1, rawBmp.getHeight());
            byte[] jpegBytes = compressScreenshotForVision(rawBmp, 640, 75);
            if (!rawBmp.isRecycled()) {
                rawBmp.recycle();
            }

            String a11yHint = buildCompactVisionA11yHint(ctx, origW, origH);
            String fgPkgNow = "";
            try {
                McpAccessibilityService svcNow = McpAccessibilityService.getInstance();
                if (svcNow != null) {
                    fgPkgNow = svcNow.getForegroundPackageOnDisplay(McpAccessibilityService.getTargetDisplayId());
                }
            } catch (Throwable ignored) {}
            StringBuilder userPrompt = new StringBuilder();
            userPrompt.append("Task:\n").append(effectiveGoal.trim());
            if (fgPkgNow != null && !fgPkgNow.isEmpty()) {
                userPrompt.append("\n\nForeground App: ").append(fgPkgNow);
            }
            if (!a11yHint.isEmpty()) {
                userPrompt.append("\n\nAccessibility UI Nodes (normalized [x,y]):\n").append(a11yHint);
            }
            userPrompt.append("\n\nHistory:\n");
            if (history.length() > 0) {
                userPrompt.append(history);
            }

            boolean thinkingEnabled = LocalLlmManager.isThinkingModeEnabled(ctx);
            int stepMaxTokens = thinkingEnabled ? 768 : 384;
            JSONObject gen = LocalLlmManager.generateWithImage(
                    ctx, SICO_SYSTEM_PROMPT, userPrompt.toString(), jpegBytes, stepMaxTokens, temp);

            if (cancelRequested.get() || gen.optBoolean("cancelled", false)) {
                summary = ctx.getString(R.string.agent_summary_stopped);
                emit(listener, step, limit, summary);
                break;
            }
            if (!gen.optBoolean("ok", false)) {
                String err = gen.optString("error", ctx.getString(R.string.agent_error_inference_default));
                emit(listener, step, limit, ctx.getString(R.string.agent_error_prefix_fmt, err));
                out.put("ok", false);
                out.put("error", err);
                out.put("steps", stepsLog);
                return out;
            }

            lastModel = gen.optString("model", lastModel);
            lastBackend = gen.optString("backend", lastBackend);
            String rawText = gen.optString("text", "");
            String stepSum = extractXmlTag(rawText, "summary");
            String toolCallRaw = extractXmlTag(rawText, "tool_call");
            JSONObject action = parseDecisionJson(toolCallRaw != null && !toolCallRaw.isEmpty() ? toolCallRaw : rawText);

            JSONObject stepRec = new JSONObject();
            stepRec.put("step", step);
            stepRec.put("vision", true);
            stepRec.put("tok_per_sec", gen.optDouble("tok_per_sec", 0.0));
            stepRec.put("elapsed_ms", gen.optLong("elapsed_ms", 0L));

            if (action == null) {
                stepRec.put("ok", false);
                stepRec.put("error", "unparseable_vision_action");
                stepsLog.put(stepRec);
                emit(listener, step, limit, ctx.getString(R.string.agent_vision_parse_retry));
                continue;
            }

            String actionType = action.optString("action_type", "").trim().toLowerCase(java.util.Locale.US);
            stepRec.put("action_type", actionType);
            stepRec.put("action", action);

            if ("answer".equals(actionType)) {
                summary = action.optString("text", "").trim();
                if (summary.isEmpty()) summary = stepSum != null ? stepSum : ctx.getString(R.string.voice_cmd_done);
                finished = true;
                stepRec.put("ok", true);
                stepsLog.put(stepRec);
                emit(listener, step, limit, summary);
                break;
            }
            if ("status".equals(actionType)) {
                String gs = action.optString("goal_status", "complete");
                finished = "complete".equalsIgnoreCase(gs);
                summary = (stepSum != null && !stepSum.isEmpty())
                        ? stepSum
                        : ctx.getString(finished ? R.string.voice_cmd_done : R.string.common_failed);
                stepRec.put("ok", finished);
                stepsLog.put(stepRec);
                emit(listener, step, limit, summary);
                break;
            }

            String actKey = buildSicoActionKey(action, actionType);
            if (actKey.equals(lastActionKey)) {
                repeatCount++;
            } else {
                lastActionKey = actKey;
                repeatCount = 1;
            }
            if (repeatCount >= 3) {
                summary = "동일 동작(" + actionType + ")이 3회 반복되어 자동 중단했습니다.";
                emit(listener, step, limit, summary);
                stepRec.put("ok", false);
                stepRec.put("error", "repeat_loop_stopped");
                stepsLog.put(stepRec);
                break;
            }

            boolean actOk = executeSicoAction(ctx, action, actionType, origW, origH);
            long stepMs = Math.max(gen.optLong("elapsed_ms", 0L), System.currentTimeMillis() - stepT0);
            stepRec.put("ok", actOk);
            stepsLog.put(stepRec);
            String actLabel = formatVisionActionLabel(actionType, action, origW, origH);
            String cleanSum = (stepSum != null) ? stepSum.trim() : "";
            boolean redundantSum = cleanSum.isEmpty() || cleanSum.equalsIgnoreCase(actionType);
            String brief = redundantSum ? actLabel : (actLabel + " · " + cleanSum);
            emit(listener, step, limit, String.format(java.util.Locale.US, "👁 %s (%.1fs)", brief, stepMs / 1000.0));
            history.append("Step ").append(step).append(": ").append(brief)
                    .append(" [").append(actionType).append(actOk ? " OK" : " FAIL").append("]\n");
            if (repeatCount == 2) {
                history.append("[NOTE: Previous action repeated the same target without finishing. Choose a DIFFERENT element, scroll, or go back.]\n");
            }

            boolean modelMarkedDone = action.optBoolean("done", false);
            boolean singleStepGoal = !isScreenQuestionGoal(effectiveGoal.toLowerCase(java.util.Locale.US))
                    && !effectiveGoal.matches(".*(열고|그리고|다음|후에|하고|해서|and then|then|and ).*");
            boolean terminalNavOrScroll = "navigate_home".equals(actionType)
                    || "navigate_back".equals(actionType)
                    || "navigate_recents".equals(actionType)
                    || "scroll".equals(actionType)
                    || "keyboard_enter".equals(actionType);
            if (actOk && (modelMarkedDone || (singleStepGoal && terminalNavOrScroll))) {
                finished = true;
                summary = redundantSum ? actLabel : cleanSum;
                break;
            }

            if (!"wait".equals(actionType)) {
                try { Thread.sleep(450L); } catch (InterruptedException ignored) {}
            }
        }

        out.put("ok", finished);
        out.put("vision", true);
        out.put("summary", summary);
        out.put("model", lastModel);
        out.put("backend", lastBackend);
        out.put("steps", stepsLog);
        out.put("steps_executed", stepsLog.length());
        return out;
    }


    private static boolean isScreenQuestionGoal(String goalLow) {
        if (goalLow == null || goalLow.isEmpty()) return false;
        String[] cues = new String[]{
                "요약", "설명", "알려줘", "알려 줘", "보여", "보이는", "읽어", "찾아", "무엇", "뭐가", "뭐야", "뭐 ",
                "summarize", "summary", "describe", "explain", "what is", "what's", "read", "list ", "find "
        };
        for (String c : cues) {
            if (goalLow.contains(c)) return true;
        }
        return false;
    }

    private static String extractFastPathTarget(String goal, String[] verbs) {
        String g = goal == null ? "" : goal.trim();
        for (String v : verbs) {
            int idx = g.toLowerCase(java.util.Locale.US).indexOf(v);
            if (idx >= 0) {
                String before = g.substring(0, idx).trim();
                String after = g.substring(idx + v.length()).trim();
                String cand = !before.isEmpty() ? before : after;
                cand = cand.replaceAll("[\"'“”‘’]", "").trim();
                cand = cand.replaceAll("(을|를|좀|버튼|메뉴|앱|어플|에서)$", "").trim();
                if (cand.length() >= 1 && cand.length() <= 24) {
                    return cand;
                }
            }
        }
        return "";
    }

    private static int[] extractNodeBounds(JSONObject n) {
        if (n == null) return null;
        JSONArray b = n.optJSONArray("b");
        if (b == null) b = n.optJSONArray("bounds");
        if (b != null && b.length() == 4) {
            int l = b.optInt(0, -1);
            int t = b.optInt(1, -1);
            int r = b.optInt(2, -1);
            int bt = b.optInt(3, -1);
            if (r > l && bt > t) {
                return new int[]{l, t, r, bt};
            }
        }
        if (n.has("cx") && n.has("cy")) {
            int cx = n.optInt("cx", -1);
            int cy = n.optInt("cy", -1);
            if (cx >= 0 && cy >= 0) {
                return new int[]{Math.max(0, cx - 36), Math.max(0, cy - 24), cx + 36, cy + 24};
            }
        }
        return null;
    }

    private static JSONObject tryVisionFastPath(Context ctx, String userGoal) {
        if (userGoal == null) return null;
        String g = userGoal.trim();
        String gLow = g.toLowerCase(java.util.Locale.US);
        if (isScreenQuestionGoal(gLow)) return null;

        try {
            // 1) Global nav fast-path (~0.1s)
            boolean isHomeGoal = gLow.equals("홈") || gLow.startsWith("홈으로") || gLow.startsWith("홈 화면")
                    || gLow.startsWith("홈화면") || gLow.startsWith("바탕화면")
                    || gLow.equals("home") || gLow.equals("go home") || gLow.equals("go to home");
            if (isHomeGoal) {
                JSONObject args = new JSONObject();
                args.put("action", "home");
                JSONObject r = McpHttpServer.runInternalTool(ctx, "a11y_global_action", args);
                if (r != null && r.optBoolean("ok", false)) {
                    return new JSONObject().put("action", "home").put("summary", "Fast-path: 홈으로 이동").put("done", true);
                }
            }
            boolean isBackGoal = gLow.equals("뒤로") || gLow.startsWith("뒤로가") || gLow.startsWith("뒤로 가")
                    || gLow.equals("이전 화면") || gLow.equals("back") || gLow.equals("go back");
            if (isBackGoal) {
                JSONObject args = new JSONObject();
                args.put("action", "back");
                JSONObject r = McpHttpServer.runInternalTool(ctx, "a11y_global_action", args);
                if (r != null && r.optBoolean("ok", false)) {
                    return new JSONObject().put("action", "back").put("summary", "Fast-path: 뒤로가기").put("done", true);
                }
            }
            boolean isRecentsGoal = gLow.startsWith("최근 앱") || gLow.startsWith("최근앱") || gLow.equals("앱 전환")
                    || gLow.equals("멀티태스킹") || gLow.equals("recents") || gLow.equals("recent apps");
            if (isRecentsGoal) {
                JSONObject args = new JSONObject();
                args.put("action", "recents");
                JSONObject r = McpHttpServer.runInternalTool(ctx, "a11y_global_action", args);
                if (r != null && r.optBoolean("ok", false)) {
                    return new JSONObject().put("action", "recents").put("summary", "Fast-path: 최근 앱").put("done", true);
                }
            }

            // 2) Generic on-screen locate & highlight ("X 어디 있어", "where is X") via live Accessibility tree (~0.25s)
            boolean hasLocateCue = gLow.contains("어디") || gLow.contains("where is ") || gLow.contains("where's ");
            if (hasLocateCue) {
                String target = extractFastPathTarget(g, new String[]{"어디 있어", "어디있어", "어디야", "어디", "where is ", "where's "});
                if (!target.isEmpty()) {
                    JSONObject dump = McpHttpServer.runInternalTool(ctx, "a11y_dump", new JSONObject().put("max_nodes", 120));
                    JSONArray nodes = dump != null ? dump.optJSONArray("nodes") : null;
                    if (nodes != null) {
                        String tLow = target.toLowerCase(java.util.Locale.US);
                        JSONObject best = null;
                        for (int i = 0; i < nodes.length(); i++) {
                            JSONObject n = nodes.optJSONObject(i);
                            if (n == null) continue;
                            String txt = n.optString("text", n.optString("t", "")).trim();
                            String desc = n.optString("content_desc", n.optString("desc", n.optString("d", ""))).trim();
                            String txLow = txt.toLowerCase(java.util.Locale.US);
                            String dsLow = desc.toLowerCase(java.util.Locale.US);
                            if (txLow.equals(tLow) || dsLow.equals(tLow)) {
                                best = n;
                                break;
                            }
                            if (best == null && ((txLow.length() > 0 && txLow.contains(tLow)) || (dsLow.length() > 0 && dsLow.contains(tLow)))) {
                                best = n;
                            }
                        }
                        if (best != null) {
                            int[] b = extractNodeBounds(best);
                            String matchedLabel = best.optString("text", best.optString("t", best.optString("content_desc", best.optString("desc", target))));
                            if (b != null) {
                                VisionFeedbackOverlay.showTargetHighlight(ctx, b[0], b[1], b[2], b[3], "여기");
                                return new JSONObject().put("action", "highlight")
                                        .put("summary", "Fast-path: \"" + matchedLabel + "\" 위치 표시")
                                        .put("done", true);
                            }
                        }
                    }
                }
            }

            // 3) Named button tap fast-path via accessibility tree (~0.25s)
            boolean hasTapVerb = gLow.contains("눌러") || gLow.contains("누르") || gLow.contains("탭") || gLow.contains("클릭")
                    || gLow.contains("tap ") || gLow.contains("click ") || gLow.contains("press ");
            if (hasTapVerb) {
                String target = extractFastPathTarget(g, new String[]{"눌러줘", "눌러", "탭해줘", "탭해", "탭", "클릭해줘", "클릭", "tap ", "click ", "press "});
                if (!target.isEmpty()) {
                    JSONObject dumpArgs = new JSONObject().put("max_nodes", 120);
                    JSONObject dump = McpHttpServer.runInternalTool(ctx, "a11y_dump", dumpArgs);
                    JSONArray nodes = dump != null ? dump.optJSONArray("nodes") : null;
                    if (nodes != null) {
                        String tLow = target.toLowerCase(java.util.Locale.US);
                        JSONObject best = null;
                        for (int i = 0; i < nodes.length(); i++) {
                            JSONObject n = nodes.optJSONObject(i);
                            if (n == null) continue;
                            String txt = n.optString("text", n.optString("t", "")).trim();
                            String desc = n.optString("content_desc", n.optString("desc", n.optString("d", ""))).trim();
                            String txLow = txt.toLowerCase(java.util.Locale.US);
                            String dsLow = desc.toLowerCase(java.util.Locale.US);
                            if (txLow.equals(tLow) || dsLow.equals(tLow)) {
                                best = n;
                                break;
                            }
                            if (best == null && ((txLow.length() > 0 && txLow.contains(tLow)) || (dsLow.length() > 0 && dsLow.contains(tLow)))) {
                                best = n;
                            }
                        }
                        if (best != null) {
                            int nid = best.optInt("id", best.optInt("node_id", -1));
                            String matchedLabel = best.optString("text", best.optString("t", best.optString("content_desc", best.optString("desc", target))));
                            int[] b = extractNodeBounds(best);
                            if (b != null) {
                                VisionFeedbackOverlay.showTouchCursor(ctx, (b[0] + b[2]) / 2, (b[1] + b[3]) / 2);
                            }
                            if (nid >= 0) {
                                JSONObject clickRes = McpHttpServer.runInternalTool(ctx, "a11y_click_node", new JSONObject().put("node_id", nid));
                                if (clickRes != null && clickRes.optBoolean("ok", false)) {
                                    return new JSONObject().put("action", "click_node")
                                            .put("summary", "Fast-path: \"" + matchedLabel + "\" 즉시 탭")
                                            .put("done", !gLow.contains("그리고") && !gLow.contains("후") && !gLow.contains("다음") && !gLow.contains("then"));
                                }
                            }
                        }
                    }
                }
            }

            // 4) Open on-screen item FIRST (e.g., chat room "존잘모임 열어줘"), then fallback to installed app launch (~0.3s)
            boolean hasOpenVerb = gLow.contains("열어") || gLow.contains("실행") || gLow.contains("켜줘") || gLow.contains("켜 ")
                    || gLow.contains("들어가") || gLow.contains("open ") || gLow.contains("launch ");
            if (hasOpenVerb && !gLow.contains("wifi") && !gLow.contains("와이파이") && !gLow.contains("블루투스") && !gLow.contains("bluetooth")) {
                String target = extractFastPathTarget(g, new String[]{"열어줘", "열어", "들어가줘", "들어가", "실행해줘", "실행", "켜줘", "open ", "launch "});
                if (!target.isEmpty()) {
                    // 4a) If target is already visible on the current screen (not A11yMCP own UI/EditText), tap it directly!
                    boolean explicitAppHint = gLow.contains("앱") || gLow.contains("어플") || gLow.contains("실행") || gLow.contains("launch ");
                    if (!explicitAppHint) {
                        JSONObject dump = McpHttpServer.runInternalTool(ctx, "a11y_dump", new JSONObject().put("max_nodes", 120));
                        String fgPkg = dump != null ? dump.optString("package", dump.optString("foreground_package", "")) : "";
                        JSONArray nodes = (dump != null && !"com.djjproject.a11ymcp".equals(fgPkg)) ? dump.optJSONArray("nodes") : null;
                        if (nodes != null) {
                            String tLow = target.toLowerCase(java.util.Locale.US);
                            JSONObject bestOnScreen = null;
                            for (int i = 0; i < nodes.length(); i++) {
                                JSONObject n = nodes.optJSONObject(i);
                                if (n == null) continue;
                                if (n.optBoolean("editable", n.optBoolean("e", false))) continue;
                                String cls = n.optString("class", n.optString("cls", ""));
                                if (cls.contains("EditText")) continue;
                                String npkg = n.optString("package", n.optString("pkg", ""));
                                if ("com.djjproject.a11ymcp".equals(npkg)) continue;
                                String txt = n.optString("text", n.optString("t", "")).trim();
                                String desc = n.optString("content_desc", n.optString("desc", n.optString("d", ""))).trim();
                                String txLow = txt.toLowerCase(java.util.Locale.US);
                                String dsLow = desc.toLowerCase(java.util.Locale.US);
                                if (txLow.equals(tLow) || dsLow.equals(tLow)) {
                                    bestOnScreen = n;
                                    break;
                                }
                                if (bestOnScreen == null && tLow.length() >= 2
                                        && ((txLow.length() > 0 && txLow.contains(tLow)) || (dsLow.length() > 0 && dsLow.contains(tLow)))) {
                                    bestOnScreen = n;
                                }
                            }
                            if (bestOnScreen != null) {
                                int nid = bestOnScreen.optInt("id", bestOnScreen.optInt("node_id", -1));
                                String matchedLabel = bestOnScreen.optString("text", bestOnScreen.optString("t", bestOnScreen.optString("content_desc", bestOnScreen.optString("desc", target))));
                                int[] b = extractNodeBounds(bestOnScreen);
                                if (b != null) {
                                    VisionFeedbackOverlay.showTouchCursor(ctx, (b[0] + b[2]) / 2, (b[1] + b[3]) / 2);
                                }
                                if (nid >= 0) {
                                    JSONObject clickRes = McpHttpServer.runInternalTool(ctx, "a11y_click_node", new JSONObject().put("node_id", nid));
                                    if (clickRes != null && clickRes.optBoolean("ok", false)) {
                                        boolean multi = gLow.contains("해서") || gLow.contains("하고") || gLow.contains("그리고") || gLow.contains("and ");
                                        return new JSONObject().put("action", "click_node")
                                                .put("summary", "Fast-path: \"" + matchedLabel + "\" 열기(탭)")
                                                .put("done", !multi);
                                    }
                                }
                            }
                        }
                    }

                    // 4b) Otherwise launch matching installed app
                    JSONObject appsRes = McpHttpServer.runInternalTool(ctx, "a11y_list_apps", new JSONObject().put("query", target).put("limit", 5));
                    JSONArray apps = appsRes != null ? appsRes.optJSONArray("apps") : null;
                    JSONObject top = (apps != null && apps.length() > 0) ? apps.optJSONObject(0) : null;
                    if (top == null) {
                        String normTarget = target.replaceAll("\\s+", "").toLowerCase(java.util.Locale.US);
                        if (!normTarget.isEmpty()) {
                            JSONObject allRes = McpHttpServer.runInternalTool(ctx, "a11y_list_apps", new JSONObject().put("limit", 250));
                            JSONArray allApps = allRes != null ? allRes.optJSONArray("apps") : null;
                            if (allApps != null) {
                                JSONObject partial = null;
                                for (int i = 0; i < allApps.length(); i++) {
                                    JSONObject a = allApps.optJSONObject(i);
                                    if (a == null) continue;
                                    String normLbl = a.optString("label", "").replaceAll("\\s+", "").toLowerCase(java.util.Locale.US);
                                    if (normLbl.equals(normTarget)) {
                                        top = a;
                                        break;
                                    }
                                    if (partial == null && !normLbl.isEmpty()
                                            && normTarget.length() >= 2 && normLbl.contains(normTarget)) {
                                        partial = a;
                                    }
                                }
                                if (top == null) top = partial;
                            }
                        }
                    }
                    if (top != null) {
                        String pkg = top.optString("package", "");
                        String lbl = top.optString("label", target);
                        if (!pkg.isEmpty()) {
                            JSONObject launchRes = McpHttpServer.runInternalTool(ctx, "a11y_launch_app", new JSONObject().put("package", pkg));
                            if (launchRes != null && launchRes.optBoolean("ok", false)) {
                                boolean multi = gLow.contains("해서") || gLow.contains("하고") || gLow.contains("에서") || gLow.contains("그리고") || gLow.contains("and ");
                                return new JSONObject().put("action", "launch_app")
                                        .put("summary", "Fast-path: " + lbl + " 실행")
                                        .put("done", !multi);
                            }
                        }
                    }
                }
            }

            // 5) Direct screen-label tap without verb (e.g., "사진", "메뉴", "리뷰", "Photos") (~0.25s)
            boolean hasActionVerb = gLow.contains("가줘") || gLow.contains("가 줘") || gLow.contains("이동")
                    || gLow.contains("닫아") || gLow.contains("켜") || gLow.contains("꺼")
                    || gLow.contains("보내") || gLow.contains("검색") || gLow.contains("올려") || gLow.contains("내려")
                    || gLow.contains("go ") || gLow.contains("close ") || gLow.contains("search ");
            String[] words = g.split("\\s+");
            if (!hasOpenVerb && !hasLocateCue && !hasActionVerb
                    && g.length() >= 1 && g.length() <= 14 && words.length <= 2
                    && !gLow.contains("스크롤") && !gLow.contains("scroll")
                    && !gLow.contains("입력") && !gLow.contains("type ")
                    && !gLow.contains("그리고") && !gLow.contains("하고") && !gLow.contains("해서") && !gLow.contains("열고")) {
                String directTarget = g.replaceAll("[\"'“”‘’]", "").replaceAll("(좀|버튼|탭)$", "").trim();
                String dtLow = directTarget.toLowerCase(java.util.Locale.US);
                if (!dtLow.isEmpty()) {
                    JSONObject dump = McpHttpServer.runInternalTool(ctx, "a11y_dump", new JSONObject().put("max_nodes", 120));
                    String fgPkg = dump != null ? dump.optString("package", dump.optString("foreground_package", "")) : "";
                    JSONArray nodes = (dump != null && !"com.djjproject.a11ymcp".equals(fgPkg)) ? dump.optJSONArray("nodes") : null;
                    if (nodes != null) {
                        JSONObject best = null;
                        for (int i = 0; i < nodes.length(); i++) {
                            JSONObject n = nodes.optJSONObject(i);
                            if (n == null) continue;
                            if (n.optBoolean("editable", n.optBoolean("e", false))) continue;
                            String cls = n.optString("class", n.optString("cls", ""));
                            if (cls.contains("EditText")) continue;
                            String npkg = n.optString("package", n.optString("pkg", ""));
                            if ("com.djjproject.a11ymcp".equals(npkg)) continue;
                            String txt = n.optString("text", n.optString("t", "")).trim();
                            String desc = n.optString("content_desc", n.optString("desc", n.optString("d", ""))).trim();
                            String txLow = txt.toLowerCase(java.util.Locale.US);
                            String dsLow = desc.toLowerCase(java.util.Locale.US);
                            if (txLow.equals(dtLow) || dsLow.equals(dtLow)) {
                                best = n;
                                break;
                            }
                            if (best == null && dtLow.length() >= 2) {
                                boolean clickable = n.optBoolean("clickable", n.optBoolean("c", false));
                                if (clickable && ((txLow.length() > 0 && txLow.length() <= 28 && txLow.contains(dtLow))
                                        || (dsLow.length() > 0 && dsLow.length() <= 28 && dsLow.contains(dtLow)))) {
                                    best = n;
                                }
                            }
                        }
                        if (best != null) {
                            int nid = best.optInt("id", best.optInt("node_id", -1));
                            String matchedLabel = best.optString("text", best.optString("t", best.optString("content_desc", best.optString("desc", directTarget))));
                            int[] b = extractNodeBounds(best);
                            if (b != null) {
                                VisionFeedbackOverlay.showTouchCursor(ctx, (b[0] + b[2]) / 2, (b[1] + b[3]) / 2);
                            }
                            if (nid >= 0) {
                                JSONObject clickRes = McpHttpServer.runInternalTool(ctx, "a11y_click_node", new JSONObject().put("node_id", nid));
                                if (clickRes != null && clickRes.optBoolean("ok", false)) {
                                    return new JSONObject().put("action", "click_node")
                                            .put("summary", "Fast-path: \"" + matchedLabel + "\" 즉시 탭")
                                            .put("done", true);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String buildSicoActionKey(JSONObject action, String actionType) {
        if ("click".equals(actionType) || "double_tap".equals(actionType) || "long_press".equals(actionType)) {
            JSONArray c = action.optJSONArray("coordinate");
            if (c != null && c.length() >= 2) {
                int bx = (int) Math.round(c.optDouble(0, 0) / 30.0);
                int by = (int) Math.round(c.optDouble(1, 0) / 30.0);
                return actionType + "@" + bx + "," + by;
            }
        }
        if ("scroll".equals(actionType)) {
            return "scroll:" + action.optString("direction", "down");
        }
        return actionType;
    }

    private static android.graphics.Bitmap captureVisionScreenshot(Context ctx, String[] errorOut) {
        boolean hadOverlay = VoiceCommandOverlay.isShowing();
        if (hadOverlay) {
            VoiceCommandOverlay.setTemporarilyHidden(true);
            try { Thread.sleep(65L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        try {
            return captureVisionScreenshotInternal(ctx, errorOut);
        } finally {
            if (hadOverlay) {
                VoiceCommandOverlay.setTemporarilyHidden(false);
            }
        }
    }

    private static android.graphics.Bitmap captureVisionScreenshotInternal(Context ctx, String[] errorOut) {
        String lastReason = "";
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc != null) {
            android.graphics.Bitmap bmp = svc.takeScreenshotBitmap();
            if (bmp != null) return bmp;
            String code = svc.getLastScreenshotErrorCode();
            lastReason = svc.getLastScreenshotErrorMessage();
            if ("invalid_display".equals(code)) {
                bmp = svc.takeScreenshotBitmapOnDisplay(android.view.Display.DEFAULT_DISPLAY);
                if (bmp != null) return bmp;
                String d0Err = svc.getLastScreenshotErrorMessage();
                if (d0Err != null && !d0Err.isEmpty()) lastReason = d0Err;
            } else if ("rate_limited".equals(code)) {
                try { Thread.sleep(1100L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                bmp = svc.takeScreenshotBitmap();
                if (bmp != null) return bmp;
                String retryErr = svc.getLastScreenshotErrorMessage();
                if (retryErr != null && !retryErr.isEmpty()) lastReason = retryErr;
            }
        } else {
            lastReason = "Accessibility service inactive";
        }
        // Fallback: Shizuku screencap (works even when Accessibility service is off or VD is inactive)
        try {
            int did = McpAccessibilityService.getTargetDisplayId();
            String cmd = did > 0
                    ? ("screencap -d " + did + " -p | base64 -w 0")
                    : "screencap -p | base64 -w 0";
            String shOut = ShizukuBridge.execShell(ctx, cmd);
            JSONObject shObj = new JSONObject(shOut);
            if (shObj.optInt("exit", -1) == 0) {
                String b64 = shObj.optString("stdout", "").trim();
                if (!b64.isEmpty()) {
                    byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                    android.graphics.Bitmap shBmp = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length);
                    if (shBmp != null) return shBmp;
                }
            }
            if (did > 0) {
                String shOut0 = ShizukuBridge.execShell(ctx, "screencap -p | base64 -w 0");
                JSONObject shObj0 = new JSONObject(shOut0);
                if (shObj0.optInt("exit", -1) == 0) {
                    String b64 = shObj0.optString("stdout", "").trim();
                    if (!b64.isEmpty()) {
                        byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                        android.graphics.Bitmap shBmp = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length);
                        if (shBmp != null) return shBmp;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        if (errorOut != null && errorOut.length > 0) {
            errorOut[0] = lastReason != null ? lastReason : "";
        }
        return null;
    }

    private static byte[] compressScreenshotForVision(android.graphics.Bitmap raw, int maxDim, int quality) {
        int w = raw.getWidth();
        int h = raw.getHeight();
        android.graphics.Bitmap scaled = raw;
        if (Math.max(w, h) > maxDim) {
            float ratio = maxDim / (float) Math.max(w, h);
            int nw = Math.max(64, Math.round(w * ratio));
            int nh = Math.max(64, Math.round(h * ratio));
            scaled = android.graphics.Bitmap.createScaledBitmap(raw, nw, nh, true);
        }
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, baos);
        if (scaled != raw && !scaled.isRecycled()) {
            scaled.recycle();
        }
        return baos.toByteArray();
    }

    private static String extractXmlTag(String text, String tag) {
        if (text == null || tag == null) return "";
        String open = "<" + tag + ">";
        String close = "</" + tag + ">";
        int s = text.lastIndexOf(open);
        if (s < 0) return "";
        int e = text.indexOf(close, s + open.length());
        if (e < 0) return "";
        return text.substring(s + open.length(), e).trim();
    }

    private static int scaleCoord(double normVal, int screenSize) {
        double clamped = Math.max(0.0, Math.min(1000.0, normVal));
        return (int) Math.round((clamped / 1000.0) * screenSize);
    }


    private static String formatVisionActionLabel(String actionType, JSONObject action, int origW, int origH) {
        if (actionType == null) return "작업";
        switch (actionType) {
            case "click": {
                JSONArray c = action != null ? action.optJSONArray("coordinate") : null;
                if (c != null && c.length() >= 2) {
                    return "탭 (" + scaleCoord(c.optDouble(0, 500), origW) + ", " + scaleCoord(c.optDouble(1, 500), origH) + ")";
                }
                return "탭";
            }
            case "double_tap": return "더블 탭";
            case "long_press": return "길게 누르기";
            case "drag": return "드래그";
            case "input_text": {
                String t = action != null ? action.optString("text", "") : "";
                return t.isEmpty() ? "텍스트 입력" : ("입력 \"" + (t.length() > 16 ? t.substring(0, 16) + "…" : t) + "\"");
            }
            case "scroll": {
                String d = action != null ? action.optString("direction", "down") : "down";
                return "스크롤 (" + ("up".equalsIgnoreCase(d) ? "위" : "아래") + ")";
            }
            case "navigate_home": return "홈으로";
            case "navigate_back": return "뒤로가기";
            case "navigate_recents": return "최근 앱";
            case "keyboard_enter": return "엔터";
            case "wait": return "대기";
            default: return actionType;
        }
    }

    private static boolean executeSicoAction(Context ctx, JSONObject action, String actionType, int w, int h) {
        try {
            JSONObject args = new JSONObject();
            switch (actionType) {
                case "click": {
                    JSONArray c = action.optJSONArray("coordinate");
                    if (c == null || c.length() < 2) return false;
                    int px = scaleCoord(c.optDouble(0, 500), w);
                    int py = scaleCoord(c.optDouble(1, 500), h);
                    VisionFeedbackOverlay.showTouchCursor(ctx, px, py);
                    args.put("x", px);
                    args.put("y", py);
                    return McpHttpServer.runInternalTool(ctx, "a11y_tap", args).optBoolean("ok", true);
                }
                case "double_tap": {
                    JSONArray c = action.optJSONArray("coordinate");
                    if (c == null || c.length() < 2) return false;
                    int px = scaleCoord(c.optDouble(0, 500), w);
                    int py = scaleCoord(c.optDouble(1, 500), h);
                    VisionFeedbackOverlay.showTouchCursor(ctx, px, py);
                    args.put("x", px);
                    args.put("y", py);
                    McpHttpServer.runInternalTool(ctx, "a11y_tap", args);
                    Thread.sleep(80L);
                    return McpHttpServer.runInternalTool(ctx, "a11y_tap", args).optBoolean("ok", true);
                }
                case "long_press": {
                    JSONArray c = action.optJSONArray("coordinate");
                    if (c == null || c.length() < 2) return false;
                    int px = scaleCoord(c.optDouble(0, 500), w);
                    int py = scaleCoord(c.optDouble(1, 500), h);
                    VisionFeedbackOverlay.showTouchCursor(ctx, px, py);
                    args.put("x1", px);
                    args.put("y1", py);
                    args.put("x2", px);
                    args.put("y2", py);
                    args.put("duration_ms", 650);
                    return McpHttpServer.runInternalTool(ctx, "a11y_swipe", args).optBoolean("ok", true);
                }
                case "drag": {
                    JSONArray sc = action.optJSONArray("start_coordinate");
                    JSONArray ec = action.optJSONArray("end_coordinate");
                    if (sc == null || ec == null || sc.length() < 2 || ec.length() < 2) return false;
                    args.put("x1", scaleCoord(sc.optDouble(0, 500), w));
                    args.put("y1", scaleCoord(sc.optDouble(1, 500), h));
                    args.put("x2", scaleCoord(ec.optDouble(0, 500), w));
                    args.put("y2", scaleCoord(ec.optDouble(1, 500), h));
                    args.put("duration_ms", 420);
                    return McpHttpServer.runInternalTool(ctx, "a11y_swipe", args).optBoolean("ok", true);
                }
                case "input_text": {
                    args.put("text", action.optString("text", ""));
                    args.put("submit", false);
                    return McpHttpServer.runInternalTool(ctx, "a11y_set_text", args).optBoolean("ok", true);
                }
                case "scroll": {
                    args.put("direction", action.optString("direction", "down"));
                    return McpHttpServer.runInternalTool(ctx, "a11y_scroll", args).optBoolean("ok", true);
                }
                case "navigate_home": {
                    args.put("action", "home");
                    return McpHttpServer.runInternalTool(ctx, "a11y_global_action", args).optBoolean("ok", true);
                }
                case "navigate_back": {
                    args.put("action", "back");
                    return McpHttpServer.runInternalTool(ctx, "a11y_global_action", args).optBoolean("ok", true);
                }
                case "navigate_recents": {
                    args.put("action", "recents");
                    return McpHttpServer.runInternalTool(ctx, "a11y_global_action", args).optBoolean("ok", true);
                }
                case "keyboard_enter": {
                    args.put("action", "enter");
                    return McpHttpServer.runInternalTool(ctx, "a11y_global_action", args).optBoolean("ok", true);
                }
                case "wait": {
                    Thread.sleep(1200L);
                    return true;
                }
                default:
                    return false;
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static JSONObject parseDecisionJson(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        int thinkEnd = s.lastIndexOf("</think>");
        if (thinkEnd >= 0) {
            s = s.substring(thinkEnd + 8).trim();
        }
        int channelEnd = s.lastIndexOf("<channel|>");
        if (channelEnd >= 0) {
            s = s.substring(channelEnd + 10).trim();
        }
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            if (nl > 0) s = s.substring(nl + 1).trim();
            if (s.endsWith("```")) s = s.substring(0, s.length() - 3).trim();
        }
        int start = s.indexOf('{');
        if (start < 0) return null;
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        int end = -1;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (esc) {
                esc = false;
                continue;
            }
            if (c == '\\' && inStr) {
                esc = true;
                continue;
            }
            if (c == '"') {
                inStr = !inStr;
                continue;
            }
            if (!inStr) {
                if (c == '{') depth++;
                else if (c == '}') {
                    depth--;
                    if (depth == 0) {
                        end = i;
                        break;
                    }
                }
            }
        }
        if (end <= start) return null;
        try {
            JSONObject obj = new JSONObject(s.substring(start, end + 1));
            if (!obj.has("tool") && obj.has("name")) {
                obj.put("tool", obj.optString("name", ""));
            }
            if (!obj.has("args") && obj.has("arguments")) {
                Object ag = obj.opt("arguments");
                if (ag instanceof JSONObject) {
                    obj.put("args", ag);
                } else if (ag instanceof String) {
                    obj.put("args", new JSONObject((String) ag));
                }
            }
            return obj;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String summarizeToolResult(Context ctx, JSONObject res) {
        if (res == null) return "empty";
        String err = res.optString("error", "");
        if (!err.isEmpty()) {
            return err.length() > 120 ? err.substring(0, 120) + "..." : err;
        }
        String msg = res.optString("message", res.optString("status", ""));
        if (!msg.isEmpty()) {
            return msg.length() > 120 ? msg.substring(0, 120) + "..." : msg;
        }
        if (res.has("mode") && res.has("display_id")) {
            String m = res.optString("mode", "");
            int did = res.optInt("display_id", -1);
            String fg = res.optString("foreground_package", res.optString("package_name", ""));
            String lbl = formatDisplayLabel(ctx, m, did, fg);
            return (res.optBoolean("ok", true) ? "ok" : "failed") + " (" + lbl + ")";
        }
        String pkg = res.optString("package", res.optString("package_name", ""));
        if (!pkg.isEmpty()) {
            return "package=" + pkg;
        }
        String compact = res.toString();
        if (compact.length() > 2 && compact.length() <= 160) {
            return compact;
        }
        return res.optBoolean("ok", true) ? "ok" : "failed";
    }

    private static String compactJson(JSONObject obj, int maxLen) {
        if (obj == null) return "{}";
        String s = obj.toString();
        return s.length() > maxLen ? s.substring(0, maxLen) + "..." : s;
    }
}
