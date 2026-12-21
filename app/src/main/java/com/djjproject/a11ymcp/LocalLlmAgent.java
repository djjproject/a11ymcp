package com.djjproject.a11ymcp;

import android.content.Context;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * On-device Local LLM -> A11y MCP tool-calling agent loop.
 * Reads a compact UI tree snapshot each step, asks the local GGUF model to pick one
 * a11y_* tool call (or "done") in compact JSON, executes it via McpHttpServer, and repeats.
 */
public final class LocalLlmAgent {

    public interface AgentListener {
        void onStep(int step, int maxSteps, String message);
    }

    private static final AtomicBoolean running = new AtomicBoolean(false);
    private static final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    private static final Set<String> ALLOWED_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_set_connectivity",
            "a11y_flashlight",
            "a11y_set_volume",
            "a11y_set_brightness",
            "a11y_set_timer",
            "a11y_set_alarm",
            "a11y_device_status",
            "a11y_launch_app",
            "a11y_list_apps",
            "a11y_click_node",
            "a11y_tap",
            "a11y_double_tap",
            "a11y_long_press",
            "a11y_set_text",
            "a11y_scroll",
            "a11y_scroll_to",
            "a11y_swipe",
            "a11y_global_action",
            "a11y_open_url",
            "a11y_sleep",
            "a11y_dump",
            "a11y_ocr",
            "a11y_clipboard_get",
            "a11y_clipboard_set",
            "a11y_notifications",
            "a11y_device_info",
            "a11y_battery",
            "a11y_volume"
    ));

    private static final String SYSTEM_PROMPT =
            "/no_think\n"
            + "You are an Android phone control agent. Reply ONLY with one compact JSON object. Do NOT think aloud or add markdown.\n"
            + "Tools:\n"
            + "- a11y_set_connectivity: {\"target\":\"wifi|bluetooth|data|dnd|airplane|nfc\",\"enabled\":true|false}\n"
            + "- a11y_flashlight: {\"enabled\":true|false}\n"
            + "- a11y_set_volume: {\"stream\":\"music|ring|alarm\",\"percent\":0..100} or {\"direction\":\"up|down|mute\"} or {\"ringer_mode\":\"normal|vibrate|silent\"}\n"
            + "- a11y_set_brightness: {\"percent\":0..100} or {\"auto\":true|false}\n"
            + "- a11y_set_timer: {\"seconds\":60,\"message\":\"...\"}\n"
            + "- a11y_launch_app: {\"query\":\"app name or package\"}\n"
            + "- a11y_click_node: {\"text\":\"visible label\"} or {\"desc\":\"description\"}\n"
            + "- a11y_tap: {\"x\":540,\"y\":1200}\n"
            + "- a11y_set_text: {\"text\":\"input text\",\"submit\":true}\n"
            + "- a11y_scroll: {\"direction\":\"down|up|left|right\"}\n"
            + "- a11y_global_action: {\"action\":\"back|home|recents|notifications|quick_settings|enter\"}\n"
            + "- a11y_open_url: {\"url\":\"https://...\"}\n"
            + "- done: {\"summary\":\"short Korean summary\"}\n"
            + "Output ONLY: {\"tool\":\"<name>\",\"args\":{...}}\n"
            + "Prefer direct system tools (a11y_set_connectivity, a11y_flashlight, a11y_set_volume, a11y_set_brightness) over UI clicks. Never repeat a failed call. Once done, return tool=done.";

    private LocalLlmAgent() {
    }

    public static boolean isRunning() {
        return running.get();
    }

    public static void cancel() {
        cancelRequested.set(true);
    }

    public static JSONObject run(Context ctx, String userGoal, int maxSteps, float temperature, AgentListener listener) {
        JSONObject out = new JSONObject();
        try {
            if (userGoal == null || userGoal.trim().isEmpty()) {
                out.put("ok", false);
                out.put("error", "prompt is required");
                return out;
            }
            if (!running.compareAndSet(false, true)) {
                out.put("ok", false);
                out.put("error", "이미 로컬 AI 에이전트가 실행 중입니다.");
                return out;
            }
            cancelRequested.set(false);
            int limit = Math.max(1, Math.min(30, maxSteps <= 0 ? 6 : maxSteps));
            float temp = Math.max(0.0f, Math.min(1.0f, temperature <= 0f ? 0.1f : temperature));
            JSONArray stepsLog = new JSONArray();
            StringBuilder history = new StringBuilder();
            boolean finished = false;
            String summary = "";
            String lastModel = "";
            String lastBackend = "";
            String lastFailedSig = "";
            int consecutiveSameFail = 0;

            try {
                for (int step = 1; step <= limit; step++) {
                    if (cancelRequested.get()) {
                        summary = "사용자가 에이전트를 중지했습니다.";
                        emit(listener, step, limit, summary);
                        break;
                    }

                    emit(listener, step, limit, "화면 정보 수집 중...");
                    String screenSummary = captureCompactScreenSummary(ctx);

                    if (cancelRequested.get()) {
                        summary = "사용자가 에이전트를 중지했습니다.";
                        emit(listener, step, limit, summary);
                        break;
                    }

                    StringBuilder prompt = new StringBuilder();
                    prompt.append("[Goal]\n").append(userGoal.trim()).append("\n\n");
                    prompt.append("[Screen]\n").append(screenSummary).append("\n");
                    if (history.length() > 0) {
                        prompt.append("\n[History]\n").append(history);
                    }
                    prompt.append("\nStep ").append(step).append("/").append(limit)
                            .append(". Return ONLY JSON: {\"tool\":\"...\",\"args\":{...}} /no_think");

                    emit(listener, step, limit, "로컬 LLM 판단 중...");
                    JSONObject gen = LocalLlmManager.generate(ctx, SYSTEM_PROMPT, prompt.toString(), 512, temp, true);
                    if (!gen.optBoolean("ok", false)) {
                        String err = gen.optString("hint", gen.optString("error", "로컬 LLM 추론 실패"));
                        emit(listener, step, limit, "실패: " + err);
                        out.put("ok", false);
                        out.put("error", err);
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
                        emit(listener, step, limit, "JSON 파싱 실패 (재시도): " + preview);
                        continue;
                    }

                    String toolName = decision.optString("tool", "").trim();
                    JSONObject toolArgs = decision.optJSONObject("args");
                    if (toolArgs == null) toolArgs = new JSONObject();

                    if (toolName.isEmpty() || "done".equalsIgnoreCase(toolName) || "finish".equalsIgnoreCase(toolName)
                            || decision.optBoolean("done", false)) {
                        summary = toolArgs.optString("summary", decision.optString("summary", "작업을 완료했습니다."));
                        finished = true;
                        JSONObject stepRec = new JSONObject();
                        stepRec.put("step", step);
                        stepRec.put("tool", "done");
                        stepRec.put("summary", summary);
                        stepsLog.put(stepRec);
                        emit(listener, step, limit, "완료: " + summary);
                        break;
                    }

                    // Normalize common small-model tool aliases
                    NormalizedCall norm = normalizeCall(ctx, toolName, toolArgs);
                    toolName = norm.toolName;
                    toolArgs = norm.args;

                    if (!ALLOWED_TOOLS.contains(toolName)) {
                        String err = "허용되지 않은 툴: " + toolName;
                        JSONObject stepRec = new JSONObject();
                        stepRec.put("step", step);
                        stepRec.put("tool", toolName);
                        stepRec.put("ok", false);
                        stepRec.put("error", err);
                        stepsLog.put(stepRec);
                        history.append(step).append(". ").append(toolName).append(" -> rejected (not allowed)\n");
                        emit(listener, step, limit, err);
                        continue;
                    }

                    if (cancelRequested.get()) {
                        summary = "사용자가 에이전트를 중지했습니다.";
                        emit(listener, step, limit, summary);
                        break;
                    }

                    emit(listener, step, limit, "실행: " + toolName + "(" + compactJson(toolArgs, 90) + ")");
                    JSONObject toolRes = McpHttpServer.runInternalTool(ctx, toolName, toolArgs);
                    boolean toolOk = toolRes.optBoolean("ok", !toolRes.optBoolean("isError", false));
                    String resBrief = summarizeToolResult(toolRes);

                    JSONObject stepRec = new JSONObject();
                    stepRec.put("step", step);
                    stepRec.put("tool", toolName);
                    stepRec.put("args", toolArgs);
                    stepRec.put("ok", toolOk);
                    stepRec.put("result", resBrief);
                    stepsLog.put(stepRec);

                    history.append(step).append(". ")
                            .append(toolName).append("(").append(compactJson(toolArgs, 70)).append(") -> ")
                            .append(toolOk ? "OK" : "ERR (do not repeat)").append(": ").append(resBrief).append("\n");
                    emit(listener, step, limit,
                            (toolOk ? "성공: " : "오류: ") + toolName + " · " + resBrief);

                    if (!toolOk) {
                        String sig = toolName + "|" + toolArgs.toString();
                        if (sig.equals(lastFailedSig)) {
                            consecutiveSameFail++;
                        } else {
                            lastFailedSig = sig;
                            consecutiveSameFail = 1;
                        }
                        if (consecutiveSameFail >= 2) {
                            summary = "동일한 툴 호출(" + toolName + ")이 연속 실패해 중단했습니다: " + resBrief;
                            emit(listener, step, limit, summary);
                            break;
                        }
                    } else {
                        lastFailedSig = "";
                        consecutiveSameFail = 0;
                    }

                    // Brief UI settle pause before capturing the next screen
                    try {
                        Thread.sleep(450L);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                }

                if (!finished && summary.isEmpty()) {
                    summary = "최대 단계(" + limit + "회)에 도달했습니다.";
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
                out.put("error", t.getMessage() != null ? t.getMessage() : t.toString());
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    private static void emit(AgentListener listener, int step, int maxSteps, String msg) {
        if (listener != null) {
            try {
                listener.onStep(step, maxSteps, msg);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String captureCompactScreenSummary(Context ctx) {
        try {
            JSONObject dumpArgs = new JSONObject();
            dumpArgs.put("format", "compact");
            dumpArgs.put("diff", false);
            dumpArgs.put("interactive_only", true);
            dumpArgs.put("max_nodes", 30);
            JSONObject dumpRes = McpHttpServer.runInternalTool(ctx, "a11y_dump", dumpArgs);
            if (!dumpRes.optBoolean("ok", false)) {
                String reason = dumpRes.optString("error", dumpRes.optString("text", "screen unavailable"));
                if (reason.contains("Virtual display is not active")) {
                    return "(Virtual display has no app open yet. Use direct system tools like a11y_set_connectivity/a11y_set_volume/a11y_flashlight, or call a11y_launch_app first.)";
                }
                return "(Screen unavailable: " + reason + ")";
            }
            String pkg = dumpRes.optString("package", dumpRes.optString("package_name", ""));
            String tree = dumpRes.optString("tree", "").trim();
            if (!tree.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                if (!pkg.isEmpty()) {
                    sb.append("Package: ").append(pkg).append("\n");
                }
                sb.append(tree.length() > 1100 ? tree.substring(0, 1100) : tree);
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
                    sb.append("(표시할 노드 없음)");
                }
                return sb.toString();
            }

            int shown = 0;
            int maxNodes = 28;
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
                sb.append("(텍스트/클릭 가능한 요소 없음)");
            }
            return sb.toString().trim();
        } catch (Throwable t) {
            return "(화면 수집 오류: " + t.getMessage() + ")";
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

    private static NormalizedCall normalizeCall(Context ctx, String rawName, JSONObject rawArgs) {
        String name = rawName.trim().toLowerCase(Locale.US);
        JSONObject args = rawArgs != null ? rawArgs : new JSONObject();
        try {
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
                    return first.optString("package_name", "");
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static JSONObject parseDecisionJson(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        // Strip Qwen3 <think>...</think> blocks if present
        int thinkEnd = s.indexOf("</think>");
        if (thinkEnd >= 0) {
            s = s.substring(thinkEnd + 8).trim();
        }
        // Strip markdown fences
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            if (nl > 0) s = s.substring(nl + 1).trim();
            if (s.endsWith("```")) s = s.substring(0, s.length() - 3).trim();
        }
        // Extract first balanced JSON object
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
            // Support OpenAI/MCP style {"name": "...", "arguments": {...}}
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

    private static String summarizeToolResult(JSONObject res) {
        if (res == null) return "empty";
        String err = res.optString("error", "");
        if (!err.isEmpty()) {
            return err.length() > 100 ? err.substring(0, 100) + "..." : err;
        }
        String msg = res.optString("message", res.optString("status", ""));
        if (!msg.isEmpty()) {
            return msg.length() > 100 ? msg.substring(0, 100) + "..." : msg;
        }
        String pkg = res.optString("package", res.optString("package_name", ""));
        if (!pkg.isEmpty()) {
            return "package=" + pkg;
        }
        return res.optBoolean("ok", true) ? "ok" : "failed";
    }

    private static String compactJson(JSONObject obj, int maxLen) {
        if (obj == null) return "{}";
        String s = obj.toString();
        return s.length() > maxLen ? s.substring(0, maxLen) + "..." : s;
    }
}
