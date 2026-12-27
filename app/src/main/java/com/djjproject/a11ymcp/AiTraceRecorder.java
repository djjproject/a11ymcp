package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Records external MCP action sequences into grouped sessions,
 * tracks per-step duration/status, detects repeated patterns to suggest routines,
 * and converts any session into a standalone goja JS routine with one tap.
 */
public final class AiTraceRecorder {
    private static final String PREF_NAME = "a11y_mcp_ai_traces";
    private static final String KEY_SESSIONS = "sessions_json";
    private static final String TRACE_FILE_NAME = "ai_traces_v2.json";
    public static final int MAX_SESSIONS = 5000;
    public static final int MAX_STEPS_PER_SESSION = 200;
    private static final long SESSION_IDLE_MS = 3 * 60 * 1000L;
    private static final java.util.concurrent.ExecutorService SAVE_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static List<TraceSession> cachedSessions = null;

    private static final Set<String> RECORDABLE_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_launch_app", "a11y_open_url", "a11y_tap", "a11y_double_tap",
            "a11y_multi_tap", "a11y_tap_sequence", "a11y_long_press", "a11y_swipe",
            "a11y_click_node", "a11y_set_text", "a11y_wait_for_node", "a11y_scroll_to", "a11y_scroll",
            "a11y_read_list", "a11y_global_action", "a11y_batch", "a11y_set_display_mode",
            "a11y_return_to", "a11y_toast", "a11y_notify",
            "a11y_set_connectivity", "a11y_set_volume", "a11y_set_brightness",
            "a11y_flashlight", "a11y_set_timer", "a11y_set_alarm", "a11y_device_status",
            "a11y_dump", "a11y_clipboard_set", "a11y_clipboard_get",
            "a11y_media_control", "a11y_speak", "a11y_get_notifications", "a11y_list_apps"
    ));

    private static final Set<String> STRIP_KEYS = new HashSet<>(Arrays.asList(
            "include_diff", "diff_wait_ms", "diff_max_nodes", "max_nodes", "finish",
            "screenshot_id", "return_screenshot", "coord_space"
    ));

    public static final class TraceStep {
        public final String tool;
        public final JSONObject args;
        public final long ts;
        public final String summary;
        public final long durationMs;
        public final boolean ok;

        public TraceStep(String tool, JSONObject args, long ts, String summary) {
            this(tool, args, ts, summary, -1L, true);
        }

        public TraceStep(String tool, JSONObject args, long ts, String summary, long durationMs, boolean ok) {
            this.tool = tool;
            this.args = args != null ? args : new JSONObject();
            this.ts = ts;
            this.summary = summary != null ? summary : tool;
            this.durationMs = durationMs;
            this.ok = ok;
        }
    }

    public static final class TraceSession {
        public final String id;
        public final String clientId;
        public final String clientName;
        public final long startedMs;
        public long updatedMs;
        public boolean finished;
        public String primaryPackage;
        public final List<TraceStep> steps = new ArrayList<>();

        public TraceSession(String id, String clientId, String clientName, long startedMs) {
            this.id = id;
            this.clientId = clientId != null ? clientId : "";
            this.clientName = (clientName != null && !clientName.isEmpty()) ? clientName : "MCP Client";
            this.startedMs = startedMs;
            this.updatedMs = startedMs;
            this.primaryPackage = "";
        }
    }

    private AiTraceRecorder() {
    }

    public static boolean isRecordable(String toolName) {
        return toolName != null && RECORDABLE_TOOLS.contains(toolName);
    }

    public static synchronized void recordStep(
            Context ctx,
            String clientId,
            String clientName,
            String toolName,
            JSONObject rawArgs,
            JSONObject resolvedNode,
            boolean isFinish) {
        recordStep(ctx, clientId, clientName, toolName, rawArgs, resolvedNode, isFinish, -1L, true);
    }

    public static synchronized void recordStep(
            Context ctx,
            String clientId,
            String clientName,
            String toolName,
            JSONObject rawArgs,
            JSONObject resolvedNode,
            boolean isFinish,
            long durationMs,
            boolean ok) {
        if (ctx == null || !isRecordable(toolName)) {
            return;
        }
        if ("script".equals(clientId) || "scheduler".equals(clientId)) {
            return;
        }
        try {
            String recTool = toolName;
            JSONObject cleanArgs = sanitizeArgs(rawArgs);
            if ("a11y_set_text".equals(toolName)
                    && resolvedNode != null && resolvedNode.optBoolean("is_password", false)
                    && cleanArgs.has("text")) {
                cleanArgs.put("text", "***");
            }

            // Convert ephemeral node_id to replayable selector or tap coordinates
            if (("a11y_click_node".equals(toolName) || "a11y_set_text".equals(toolName))
                    && cleanArgs.has("node_id") && resolvedNode != null) {
                cleanArgs.remove("node_id");
                String rid = resolvedNode.optString("resource_id", "");
                String txt = resolvedNode.optString("text", "");
                String desc = resolvedNode.optString("desc", "");
                if (!rid.isEmpty()) {
                    cleanArgs.put("resource_id", rid);
                } else if (!txt.isEmpty() && "a11y_click_node".equals(toolName)) {
                    cleanArgs.put("text", txt);
                } else if (!desc.isEmpty() && "a11y_click_node".equals(toolName)) {
                    cleanArgs.put("desc", desc);
                } else if ("a11y_click_node".equals(toolName)
                        && resolvedNode.has("cx") && resolvedNode.has("cy")) {
                    recTool = "a11y_tap";
                    cleanArgs = new JSONObject();
                    cleanArgs.put("x", resolvedNode.optInt("cx"));
                    cleanArgs.put("y", resolvedNode.optInt("cy"));
                }
            }

            long now = System.currentTimeMillis();
            List<TraceSession> all = loadLocked(ctx);
            TraceSession active = null;
            if (!all.isEmpty()) {
                TraceSession first = all.get(0);
                if (!first.finished
                        && first.clientId.equals(clientId != null ? clientId : "")
                        && (now - first.updatedMs) <= SESSION_IDLE_MS
                        && first.steps.size() < MAX_STEPS_PER_SESSION) {
                    active = first;
                }
            }
            if (active == null) {
                String id = "trace_" + UUID.randomUUID().toString().substring(0, 8);
                active = new TraceSession(id, clientId, clientName, now);
                all.add(0, active);
                while (all.size() > MAX_SESSIONS) {
                    all.remove(all.size() - 1);
                }
            }

            if (active.primaryPackage.isEmpty() && "a11y_launch_app".equals(recTool)) {
                active.primaryPackage = cleanArgs.optString("package_name", "");
            } else if (active.primaryPackage.isEmpty() && "a11y_open_url".equals(recTool)) {
                String pkg = cleanArgs.optString("package_name", "");
                if (!pkg.isEmpty()) active.primaryPackage = pkg;
            }

            String summary = buildStepSummary(recTool, cleanArgs);
            active.steps.add(new TraceStep(recTool, cleanArgs, now, summary, durationMs, ok));
            active.updatedMs = now;
            if (isFinish) {
                active.finished = true;
            }
            saveLocked(ctx, all);
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void markSessionFinished(Context ctx, String clientId) {
        if (ctx == null || "script".equals(clientId) || "scheduler".equals(clientId)) {
            return;
        }
        try {
            List<TraceSession> all = loadLocked(ctx);
            if (!all.isEmpty()) {
                TraceSession first = all.get(0);
                if (!first.finished && first.clientId.equals(clientId != null ? clientId : "")) {
                    first.finished = true;
                    saveLocked(ctx, all);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static synchronized List<TraceSession> listSessions(Context ctx) {
        if (ctx == null) return new ArrayList<>();
        return new ArrayList<>(loadLocked(ctx));
    }

    public static synchronized boolean deleteSession(Context ctx, String sessionId) {
        if (ctx == null || sessionId == null) return false;
        List<TraceSession> all = loadLocked(ctx);
        boolean removed = false;
        for (int i = 0; i < all.size(); i++) {
            if (sessionId.equals(all.get(i).id)) {
                all.remove(i);
                removed = true;
                break;
            }
        }
        if (removed) saveLocked(ctx, all);
        return removed;
    }

    public static synchronized void clearAll(Context ctx) {
        if (ctx == null) return;
        cachedSessions = new ArrayList<>();
        final Context appCtx = ctx.getApplicationContext();
        SAVE_EXEC.execute(() -> {
            try {
                File f = new File(appCtx.getFilesDir(), TRACE_FILE_NAME);
                if (f.exists()) f.delete();
                File tmp = new File(appCtx.getFilesDir(), TRACE_FILE_NAME + ".tmp");
                if (tmp.exists()) tmp.delete();
                SharedPreferences sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
                sp.edit().remove(KEY_SESSIONS).apply();
            } catch (Throwable ignored) {
            }
        });
    }

    public static final class DatasetExportStats {
        public final int totalSessions;
        public final int exportedSessions;
        public final int totalSamples;

        public DatasetExportStats(int totalSessions, int exportedSessions, int totalSamples) {
            this.totalSessions = totalSessions;
            this.exportedSessions = exportedSessions;
            this.totalSamples = totalSamples;
        }
    }

    public static synchronized DatasetExportStats getTrainingDatasetStats(Context ctx) {
        List<TraceSession> all = listSessions(ctx);
        int exportedSessions = 0;
        int samples = 0;
        for (TraceSession s : all) {
            int okCount = 0;
            for (TraceStep st : s.steps) {
                if (st.ok && st.tool != null && !st.tool.isEmpty()) okCount++;
            }
            if (okCount > 0) {
                exportedSessions++;
                // Each successful step + final 'done' step
                samples += okCount + 1;
            }
        }
        return new DatasetExportStats(all.size(), exportedSessions, samples);
    }

    public static DatasetExportStats writeTrainingDatasetJsonl(Context ctx, OutputStream os) throws IOException {
        List<TraceSession> all = listSessions(ctx);
        BufferedOutputStream bos = new BufferedOutputStream(os, 16384);
        int exportedSessions = 0;
        int totalSamples = 0;
        final String systemPrompt = LocalLlmAgent.BASE_SYSTEM_PROMPT;

        // Write oldest-to-newest so chronological order is preserved
        for (int sIdx = all.size() - 1; sIdx >= 0; sIdx--) {
            TraceSession sess = all.get(sIdx);
            List<TraceStep> okSteps = new ArrayList<>();
            for (TraceStep st : sess.steps) {
                if (st.ok && st.tool != null && !st.tool.isEmpty()) {
                    okSteps.add(st);
                }
            }
            if (okSteps.isEmpty()) continue;
            exportedSessions++;

            String goal = inferKoreanGoal(sess, okSteps);
            int limit = Math.max(6, okSteps.size() + 1);
            StringBuilder history = new StringBuilder();

            for (int i = 0; i < okSteps.size(); i++) {
                TraceStep st = okSteps.get(i);
                JSONObject cleanArgs = stripNullValues(st.args);
                JSONObject assistantCall = new JSONObject();
                try {
                    assistantCall.put("tool", st.tool);
                    assistantCall.put("args", cleanArgs);
                } catch (Exception ignored) {
                }

                String userContent = buildDatasetUserPrompt(
                        goal,
                        history.length() > 0 ? history.toString() : null,
                        i > 0,
                        i + 1,
                        limit);

                writeJsonlMessageLine(bos, systemPrompt, userContent, assistantCall.toString());
                totalSamples++;

                if (history.length() > 0) history.append("\n");
                history.append("Step ").append(i + 1).append(": ")
                        .append(st.tool).append("(").append(cleanArgs.toString()).append(") -> ok=true");
            }

            // Terminal 'done' step so the fine-tuned model learns when to stop cleanly
            String doneSummary = inferDoneSummary(sess, okSteps);
            JSONObject doneArgs = new JSONObject();
            JSONObject doneCall = new JSONObject();
            try {
                doneArgs.put("summary", doneSummary);
                doneCall.put("tool", "done");
                doneCall.put("args", doneArgs);
            } catch (Exception ignored) {
            }
            String finalUserContent = buildDatasetUserPrompt(
                    goal,
                    history.toString(),
                    true,
                    okSteps.size() + 1,
                    limit);
            writeJsonlMessageLine(bos, systemPrompt, finalUserContent, doneCall.toString());
            totalSamples++;
        }

        bos.flush();
        return new DatasetExportStats(all.size(), exportedSessions, totalSamples);
    }

    private static String buildDatasetUserPrompt(
            String goal, String history, boolean lastOk, int step, int limit) {
        StringBuilder sb = new StringBuilder();
        sb.append("[Goal]\n").append(goal);
        if (history != null && !history.isEmpty()) {
            sb.append("\n\n[History]\n").append(history);
        }
        if (lastOk) {
            sb.append("\n\nLast step SUCCEEDED. If [Goal] is now complete, you MUST return ")
                    .append("{\"tool\":\"done\",\"args\":{\"summary\":\"<short Korean summary>\"}} ")
                    .append("and do NOT repeat the same tool.");
        }
        sb.append("\n\nStep ").append(step).append("/").append(limit)
                .append(". Return ONLY JSON: {\"tool\":\"...\",\"args\":{...}} /no_think");
        return sb.toString();
    }

    private static void writeJsonlMessageLine(
            OutputStream os, String systemContent, String userContent, String assistantContent) throws IOException {
        try {
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "system").put("content", systemContent));
            msgs.put(new JSONObject().put("role", "user").put("content", userContent));
            msgs.put(new JSONObject().put("role", "assistant").put("content", assistantContent));
            JSONObject row = new JSONObject();
            row.put("messages", msgs);
            os.write(row.toString().getBytes(StandardCharsets.UTF_8));
            os.write('\n');
        } catch (IOException ioe) {
            throw ioe;
        } catch (Exception ignored) {
        }
    }

    private static JSONObject stripNullValues(JSONObject src) {
        JSONObject out = new JSONObject();
        if (src == null) return out;
        java.util.Iterator<String> it = src.keys();
        while (it.hasNext()) {
            String k = it.next();
            try {
                Object v = src.get(k);
                if (v == null || v == JSONObject.NULL) continue;
                out.put(k, v);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static String inferKoreanGoal(TraceSession sess, List<TraceStep> okSteps) {
        if (okSteps.size() == 1) {
            TraceStep st = okSteps.get(0);
            String t = st.tool;
            JSONObject a = st.args;
            if ("a11y_set_connectivity".equals(t)) {
                String target = a.optString("target", "wifi");
                boolean en = a.optBoolean("enabled", true);
                return target + " " + (en ? "켜줘" : "꺼줘");
            }
            if ("a11y_flashlight".equals(t)) {
                return a.optBoolean("enabled", true) ? "손전등 켜줘" : "손전등 꺼줘";
            }
            if ("a11y_set_volume".equals(t)) {
                if (a.has("ringer_mode")) return "벨소리 모드 " + a.optString("ringer_mode") + "로 변경해줘";
                if (a.has("percent")) return a.optString("stream", "music") + " 볼륨 " + a.optInt("percent") + "%로 맞춰줘";
                return "볼륨 조절해줘";
            }
            if ("a11y_set_brightness".equals(t)) {
                if (a.has("percent")) return "화면 밝기 " + a.optInt("percent") + "%로 설정해줘";
                return "화면 밝기 조절해줘";
            }
            if ("a11y_set_timer".equals(t)) {
                return a.optInt("seconds", 60) + "초 타이머 맞춰줘";
            }
            if ("a11y_set_alarm".equals(t)) {
                return a.optInt("hour", 7) + "시 " + a.optInt("minute", 0) + "분 알람 맞춰줘";
            }
            if ("a11y_launch_app".equals(t)) {
                String q = a.optString("query", a.optString("package_name", ""));
                if (!q.isEmpty()) return q + " 앱 열어줘";
            }
            if ("a11y_open_url".equals(t)) {
                String u = a.optString("url", "");
                if (!u.isEmpty()) return u + " 열어줘";
            }
            return st.summary + " 실행해줘";
        }
        StringBuilder sb = new StringBuilder();
        if (sess.primaryPackage != null && !sess.primaryPackage.isEmpty()) {
            sb.append(sess.primaryPackage).append("에서 ");
        }
        int show = Math.min(3, okSteps.size());
        for (int i = 0; i < show; i++) {
            if (i > 0) sb.append(" → ");
            sb.append(okSteps.get(i).summary);
        }
        if (okSteps.size() > show) {
            sb.append(" 등 ").append(okSteps.size()).append("단계 작업 수행해줘");
        } else {
            sb.append(" 수행해줘");
        }
        return sb.toString();
    }

    private static String inferDoneSummary(TraceSession sess, List<TraceStep> okSteps) {
        if (okSteps.size() == 1) {
            return okSteps.get(0).summary + " 완료했습니다.";
        }
        String pkg = (sess.primaryPackage != null && !sess.primaryPackage.isEmpty())
                ? sess.primaryPackage + " " : "";
        return pkg + "총 " + okSteps.size() + "단계 작업을 완료했습니다.";
    }

    public static String suggestRoutineTitle(TraceSession s) {
        return suggestRoutineTitle(null, s);
    }

    public static String suggestRoutineTitle(Context ctx, TraceSession s) {
        Context lctx = ctx != null ? AppLanguage.wrap(ctx) : null;
        if (s == null) return lctx != null ? lctx.getString(R.string.ai_trace_suggest_title_default) : "🤖 AI Trace Routine";
        if (s.primaryPackage != null && !s.primaryPackage.isEmpty()) {
            String shortPkg = s.primaryPackage;
            int dot = shortPkg.lastIndexOf('.');
            if (dot >= 0 && dot + 1 < shortPkg.length()) {
                shortPkg = shortPkg.substring(dot + 1);
            }
            return lctx != null ? lctx.getString(R.string.ai_trace_suggest_title_pkg_fmt, shortPkg) : ("🤖 " + shortPkg + " Automation");
        }
        return lctx != null ? lctx.getString(R.string.ai_trace_suggest_title_steps_fmt, s.steps.size()) : ("🤖 AI Trace (" + s.steps.size() + " steps)");
    }

    public static String generateGojaScript(TraceSession s) {
        StringBuilder sb = new StringBuilder();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        sb.append("// AI 실행 기록에서 자동 생성된 루틴 (").append(s.clientName)
                .append(" · ").append(fmt.format(new Date(s.startedMs))).append(")\n");
        sb.append("function main() {\n");
        sb.append("  log('AI 기록 루틴 시작 (총 ").append(s.steps.size()).append("스텝)');\n");
        sb.append("  try {\n");
        for (int i = 0; i < s.steps.size(); i++) {
            TraceStep st = s.steps.get(i);
            if (!st.ok) continue;
            sb.append("    // #").append(i + 1).append(" ").append(st.summary.replace("\n", " ")).append("\n");
            sb.append("    call('").append(st.tool).append("', ").append(st.args.toString()).append(");\n");
            if (i + 1 < s.steps.size()
                    && !"a11y_wait_for_node".equals(st.tool)
                    && !"a11y_set_display_mode".equals(st.tool)
                    && !"a11y_toast".equals(st.tool)) {
                long delay = ("a11y_launch_app".equals(st.tool) || "a11y_open_url".equals(st.tool)) ? 800L : 300L;
                sb.append("    sleep(").append(delay).append(");\n");
            }
        }
        sb.append("    log('AI 기록 루틴 완료');\n");
        sb.append("    return { ok: true, steps: ").append(s.steps.size()).append(" };\n");
        sb.append("  } catch (e) {\n");
        sb.append("    log('오류: ' + String(e));\n");
        sb.append("    return { ok: false, error: String(e) };\n");
        sb.append("  }\n");
        sb.append("}\n\n");
        sb.append("main();\n");
        return sb.toString();
    }

    public static String buildPreview(TraceSession s) {
        if (s == null || s.steps.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int max = Math.min(4, s.steps.size());
        for (int i = 0; i < max; i++) {
            if (i > 0) sb.append(" → ");
            sb.append(s.steps.get(i).summary);
        }
        if (s.steps.size() > max) {
            sb.append(" … (+").append(s.steps.size() - max).append(")");
        }
        return sb.toString();
    }

    public static JSONObject toJson(TraceSession s, boolean includeSteps, boolean includeCode) {
        JSONObject o = new JSONObject();
        if (s == null) return o;
        try {
            o.put("id", s.id);
            o.put("title", suggestRoutineTitle(s));
            o.put("client_name", s.clientName);
            o.put("primary_package", s.primaryPackage != null ? s.primaryPackage : "");
            o.put("started_ms", s.startedMs);
            o.put("updated_ms", s.updatedMs);
            o.put("finished", s.finished);
            o.put("step_count", s.steps.size());
            o.put("preview", buildPreview(s));

            long totalDur = 0L;
            boolean hasDur = false;
            int failedCount = 0;
            int slowestIdx = -1;
            long slowestDur = -1L;
            for (int i = 0; i < s.steps.size(); i++) {
                TraceStep st = s.steps.get(i);
                if (!st.ok) failedCount++;
                if (st.durationMs >= 0L) {
                    hasDur = true;
                    totalDur += st.durationMs;
                    if (st.durationMs > slowestDur) {
                        slowestDur = st.durationMs;
                        slowestIdx = i;
                    }
                }
            }
            if (hasDur) {
                o.put("total_duration_ms", totalDur);
            }
            o.put("failed_steps", failedCount);
            if (slowestIdx >= 0) {
                TraceStep slow = s.steps.get(slowestIdx);
                JSONObject slowObj = new JSONObject();
                slowObj.put("index", slowestIdx);
                slowObj.put("tool", slow.tool);
                slowObj.put("summary", slow.summary);
                slowObj.put("duration_ms", slow.durationMs);
                o.put("slowest_step", slowObj);
            }

            if (includeSteps) {
                JSONArray stArr = new JSONArray();
                for (TraceStep st : s.steps) {
                    JSONObject so = new JSONObject();
                    so.put("tool", st.tool);
                    so.put("args", st.args);
                    so.put("ts", st.ts);
                    so.put("summary", st.summary);
                    if (st.durationMs >= 0L) so.put("duration_ms", st.durationMs);
                    so.put("ok", st.ok);
                    stArr.put(so);
                }
                o.put("steps", stArr);
            }
            if (includeCode) {
                o.put("generated_code", generateGojaScript(s));
            }
        } catch (Exception ignored) {
        }
        return o;
    }

    private static String normalizeStepSignature(TraceStep st) {
        if (st == null || st.tool == null) return "";
        String t = st.tool;
        JSONObject a = st.args;
        if ("a11y_launch_app".equals(t)) {
            return t + ":" + a.optString("package_name", "");
        }
        if ("a11y_open_url".equals(t)) {
            String u = a.optString("url", "");
            int q = u.indexOf('?');
            if (q > 0) u = u.substring(0, q);
            return t + ":" + u;
        }
        if ("a11y_click_node".equals(t)) {
            String sel = a.optString("resource_id",
                    a.optString("text", a.optString("desc", a.optString("stable_key", ""))));
            return t + ":" + sel;
        }
        if ("a11y_set_text".equals(t)) {
            String sel = a.optString("resource_id", a.optString("stable_key", ""));
            String thenClick = a.optString("then_click_text",
                    a.optString("then_click_resource_id", a.optString("then_click_desc", "")));
            return t + ":" + sel + (thenClick.isEmpty() ? "" : "->" + thenClick);
        }
        if ("a11y_wait_for_node".equals(t)) {
            return t + ":" + a.optString("resource_id",
                    a.optString("text", a.optString("desc", a.optString("stable_key", ""))));
        }
        if ("a11y_scroll".equals(t) || "a11y_scroll_to".equals(t)) {
            return t + ":" + a.optString("direction", "down") + ":" + a.optString("text", a.optString("resource_id", ""));
        }
        if ("a11y_global_action".equals(t)) {
            return t + ":" + a.optString("action", "");
        }
        if ("a11y_batch".equals(t)) {
            JSONArray steps = a.optJSONArray("steps");
            StringBuilder sb = new StringBuilder(t).append('[');
            if (steps != null) {
                for (int i = 0; i < Math.min(steps.length(), 10); i++) {
                    JSONObject bs = steps.optJSONObject(i);
                    if (bs != null) {
                        if (i > 0) sb.append(',');
                        sb.append(bs.optString("tool", ""));
                    }
                }
            }
            sb.append(']');
            return sb.toString();
        }
        return t;
    }

    private static String computeSessionPatternKey(TraceSession s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        if (s.primaryPackage != null && !s.primaryPackage.isEmpty()) {
            sb.append(s.primaryPackage).append('#');
        }
        int okSteps = 0;
        for (TraceStep st : s.steps) {
            if (!st.ok) continue;
            if (okSteps > 0) sb.append('|');
            sb.append(normalizeStepSignature(st));
            okSteps++;
        }
        if (okSteps < 2) {
            // Single-step a11y_batch with >= 2 internal steps is also a valid routine candidate
            if (okSteps == 1 && "a11y_batch".equals(s.steps.get(0).tool)) {
                JSONArray bs = s.steps.get(0).args.optJSONArray("steps");
                if (bs == null || bs.length() < 2) return "";
            } else {
                return "";
            }
        }
        String raw = sb.toString();
        int h = 0x811c9dc5;
        for (int i = 0; i < raw.length(); i++) {
            h ^= raw.charAt(i);
            h *= 0x01000193;
        }
        return String.format(Locale.US, "pat_%08x", h);
    }

    public static JSONArray detectRoutineSuggestions(
            List<TraceSession> sessions, int minRepeats, int limit, boolean includeCode) {
        JSONArray out = new JSONArray();
        if (sessions == null || sessions.isEmpty()) return out;
        int minRep = Math.max(2, minRepeats);
        int maxItems = Math.max(1, Math.min(20, limit));

        Map<String, List<TraceSession>> groups = new HashMap<>();
        for (TraceSession s : sessions) {
            String key = computeSessionPatternKey(s);
            if (key.isEmpty()) continue;
            List<TraceSession> g = groups.get(key);
            if (g == null) {
                g = new ArrayList<>();
                groups.put(key, g);
            }
            g.add(s);
        }

        List<Map.Entry<String, List<TraceSession>>> candidates = new ArrayList<>();
        for (Map.Entry<String, List<TraceSession>> e : groups.entrySet()) {
            if (e.getValue().size() >= minRep) {
                candidates.add(e);
            }
        }
        Collections.sort(candidates, new Comparator<Map.Entry<String, List<TraceSession>>>() {
            @Override
            public int compare(Map.Entry<String, List<TraceSession>> a, Map.Entry<String, List<TraceSession>> b) {
                int cmp = Integer.compare(b.getValue().size(), a.getValue().size());
                if (cmp != 0) return cmp;
                long ta = a.getValue().get(0).updatedMs;
                long tb = b.getValue().get(0).updatedMs;
                return Long.compare(tb, ta);
            }
        });

        int count = Math.min(maxItems, candidates.size());
        for (int i = 0; i < count; i++) {
            Map.Entry<String, List<TraceSession>> e = candidates.get(i);
            List<TraceSession> grp = e.getValue();
            TraceSession latest = grp.get(0);
            try {
                JSONObject item = new JSONObject();
                item.put("pattern_id", e.getKey());
                item.put("repeat_count", grp.size());
                item.put("primary_package", latest.primaryPackage != null ? latest.primaryPackage : "");
                item.put("suggested_name", suggestRoutineTitle(latest));
                item.put("step_count", latest.steps.size());
                item.put("sample_trace_id", latest.id);
                item.put("last_seen_ms", latest.updatedMs);
                item.put("preview", buildPreview(latest));

                JSONArray ids = new JSONArray();
                long durSum = 0L;
                int durCount = 0;
                for (TraceSession gs : grp) {
                    ids.put(gs.id);
                    long sDur = 0L;
                    boolean hasD = false;
                    for (TraceStep st : gs.steps) {
                        if (st.durationMs >= 0L) {
                            sDur += st.durationMs;
                            hasD = true;
                        }
                    }
                    if (hasD) {
                        durSum += sDur;
                        durCount++;
                    }
                }
                item.put("trace_ids", ids);
                if (durCount > 0) {
                    item.put("avg_duration_ms", durSum / durCount);
                }
                if (includeCode) {
                    item.put("generated_code", generateGojaScript(latest));
                }
                item.put("hint", "Repeated " + grp.size()
                        + " times. Save with a11y_automation_save (using generated_code) to run this flow in 1 call.");
                out.put(item);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    public static synchronized JSONObject checkLatestSessionSuggestion(
            Context ctx, String clientId, int minRepeats) {
        if (ctx == null || "script".equals(clientId) || "scheduler".equals(clientId)) {
            return null;
        }
        try {
            List<TraceSession> all = loadLocked(ctx);
            if (all.size() < Math.max(2, minRepeats)) return null;
            TraceSession latest = null;
            String cid = clientId != null ? clientId : "";
            for (TraceSession s : all) {
                if (cid.equals(s.clientId)) {
                    latest = s;
                    break;
                }
            }
            if (latest == null) return null;
            String key = computeSessionPatternKey(latest);
            if (key.isEmpty()) return null;
            int matches = 0;
            for (TraceSession s : all) {
                if (key.equals(computeSessionPatternKey(s))) {
                    matches++;
                }
            }
            if (matches < Math.max(2, minRepeats)) return null;
            JSONObject sug = new JSONObject();
            sug.put("pattern_id", key);
            sug.put("repeat_count", matches);
            sug.put("primary_package", latest.primaryPackage != null ? latest.primaryPackage : "");
            sug.put("suggested_name", suggestRoutineTitle(latest));
            sug.put("step_count", latest.steps.size());
            sug.put("sample_trace_id", latest.id);
            sug.put("preview", buildPreview(latest));
            sug.put("hint", "This action sequence ran " + matches
                    + " times. Call a11y_ai_traces(trace_id=\"" + latest.id
                    + "\") to get generated_code and save it via a11y_automation_save.");
            return sug;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static JSONObject sanitizeArgs(JSONObject rawArgs) {
        JSONObject out = new JSONObject();
        if (rawArgs == null) return out;
        java.util.Iterator<String> it = rawArgs.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (STRIP_KEYS.contains(k)) continue;
            try {
                out.put(k, rawArgs.get(k));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static String buildStepSummary(String tool, JSONObject args) {
        if ("a11y_launch_app".equals(tool)) {
            return "앱 실행 " + args.optString("package_name", "");
        }
        if ("a11y_open_url".equals(tool)) {
            String u = args.optString("url", "");
            return "URL 열기 " + (u.length() > 36 ? u.substring(0, 36) + "…" : u);
        }
        if ("a11y_click_node".equals(tool)) {
            String t = args.optString("text", args.optString("desc", args.optString("resource_id", args.optString("stable_key", ""))));
            return "클릭 \"" + (t.length() > 24 ? t.substring(0, 24) + "…" : t) + "\"";
        }
        if ("a11y_set_text".equals(tool)) {
            String t = args.optString("text", "");
            return "입력 \"" + (t.length() > 20 ? t.substring(0, 20) + "…" : t) + "\"";
        }
        if ("a11y_tap".equals(tool)) {
            return "탭 (" + Math.round(args.optDouble("x", 0)) + "," + Math.round(args.optDouble("y", 0)) + ")";
        }
        if ("a11y_swipe".equals(tool)) {
            return "스와이프";
        }
        if ("a11y_scroll".equals(tool)) {
            return "스크롤 " + args.optString("direction", "down");
        }
        if ("a11y_scroll_to".equals(tool)) {
            String t = args.optString("text", args.optString("desc", args.optString("resource_id", "")));
            return "스크롤 탐색 \"" + (t.length() > 20 ? t.substring(0, 20) + "…" : t) + "\"";
        }
        if ("a11y_read_list".equals(tool)) {
            return "목록 수집 (" + args.optString("direction", "down") + ")";
        }
        if ("a11y_global_action".equals(tool)) {
            return "키 " + args.optString("action", "");
        }
        if ("a11y_wait_for_node".equals(tool)) {
            return "대기 \"" + args.optString("text", args.optString("desc", args.optString("resource_id", ""))) + "\"";
        }
        if ("a11y_batch".equals(tool)) {
            JSONArray st = args.optJSONArray("steps");
            return "배치 (" + (st != null ? st.length() : 0) + "스텝)";
        }
        if ("a11y_set_connectivity".equals(tool)) {
            return args.optString("target", "연결") + " " + (args.optBoolean("enabled", true) ? "ON" : "OFF");
        }
        if ("a11y_set_volume".equals(tool)) {
            if (args.has("ringer_mode")) return "벨소리 " + args.optString("ringer_mode");
            if (args.has("percent")) return "볼륨 " + args.optInt("percent") + "%";
            return "볼륨 " + args.optString("direction", "조절");
        }
        if ("a11y_set_brightness".equals(tool)) {
            return args.has("percent") ? ("밝기 " + args.optInt("percent") + "%") : "밝기 조절";
        }
        if ("a11y_flashlight".equals(tool)) {
            return args.optBoolean("enabled", true) ? "손전등 켜기" : "손전등 끄기";
        }
        if ("a11y_set_timer".equals(tool)) {
            return "타이머 " + args.optInt("seconds", 0) + "초";
        }
        if ("a11y_set_alarm".equals(tool)) {
            return String.format(Locale.US, "알람 %02d:%02d", args.optInt("hour", 0), args.optInt("minute", 0));
        }
        if ("a11y_device_status".equals(tool)) {
            return "기기 상태 확인";
        }
        if ("a11y_dump".equals(tool)) {
            return "화면 UI 읽기";
        }
        return tool.replace("a11y_", "");
    }

    private static String readFileUtf8(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream baos = new ByteArrayOutputStream((int) Math.min(f.length(), 1024 * 1024))) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            return baos.toString("UTF-8");
        }
    }

    private static List<TraceSession> loadLocked(Context ctx) {
        if (cachedSessions != null) {
            return cachedSessions;
        }
        List<TraceSession> out = new ArrayList<>();
        try {
            Context appCtx = ctx.getApplicationContext();
            File f = new File(appCtx.getFilesDir(), TRACE_FILE_NAME);
            String raw = null;
            boolean migratedFromPrefs = false;
            if (f.exists() && f.length() > 0) {
                raw = readFileUtf8(f);
            } else {
                SharedPreferences sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
                raw = sp.getString(KEY_SESSIONS, "[]");
                if (raw != null && raw.length() > 2) {
                    migratedFromPrefs = true;
                }
            }
            JSONArray arr = new JSONArray(raw != null ? raw : "[]");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                TraceSession s = new TraceSession(
                        o.optString("id", ""),
                        o.optString("client_id", ""),
                        o.optString("client_name", "MCP Client"),
                        o.optLong("started_ms", 0L));
                s.updatedMs = o.optLong("updated_ms", s.startedMs);
                s.finished = o.optBoolean("finished", false);
                s.primaryPackage = o.optString("primary_package", "");
                JSONArray stArr = o.optJSONArray("steps");
                if (stArr != null) {
                    for (int j = 0; j < stArr.length(); j++) {
                        JSONObject so = stArr.optJSONObject(j);
                        if (so == null) continue;
                        s.steps.add(new TraceStep(
                                so.optString("tool", ""),
                                so.optJSONObject("args"),
                                so.optLong("ts", 0L),
                                so.optString("summary", ""),
                                so.optLong("duration_ms", -1L),
                                so.optBoolean("ok", true)));
                    }
                }
                if (!s.steps.isEmpty()) {
                    out.add(s);
                }
            }
            if (migratedFromPrefs && !out.isEmpty()) {
                saveLocked(appCtx, out);
                appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                        .edit().remove(KEY_SESSIONS).apply();
            }
        } catch (Throwable ignored) {
        }
        cachedSessions = out;
        return cachedSessions;
    }

    private static void saveLocked(Context ctx, List<TraceSession> list) {
        cachedSessions = list;
        final Context appCtx = ctx.getApplicationContext();
        final List<TraceSession> snap = new ArrayList<>(list.size());
        for (TraceSession s : list) {
            if (s.steps.isEmpty()) continue;
            TraceSession copy = new TraceSession(s.id, s.clientId, s.clientName, s.startedMs);
            copy.updatedMs = s.updatedMs;
            copy.finished = s.finished;
            copy.primaryPackage = s.primaryPackage;
            copy.steps.addAll(s.steps);
            snap.add(copy);
        }
        SAVE_EXEC.execute(() -> {
            try {
                JSONArray arr = new JSONArray();
                for (TraceSession s : snap) {
                    JSONObject o = new JSONObject();
                    o.put("id", s.id);
                    o.put("client_id", s.clientId);
                    o.put("client_name", s.clientName);
                    o.put("started_ms", s.startedMs);
                    o.put("updated_ms", s.updatedMs);
                    o.put("finished", s.finished);
                    o.put("primary_package", s.primaryPackage);
                    JSONArray stArr = new JSONArray();
                    for (TraceStep st : s.steps) {
                        JSONObject so = new JSONObject();
                        so.put("tool", st.tool);
                        so.put("args", st.args);
                        so.put("ts", st.ts);
                        so.put("summary", st.summary);
                        if (st.durationMs >= 0L) so.put("duration_ms", st.durationMs);
                        so.put("ok", st.ok);
                        stArr.put(so);
                    }
                    o.put("steps", stArr);
                    arr.put(o);
                }
                File target = new File(appCtx.getFilesDir(), TRACE_FILE_NAME);
                File tmp = new File(appCtx.getFilesDir(), TRACE_FILE_NAME + ".tmp");
                try (FileOutputStream fos = new FileOutputStream(tmp);
                     BufferedOutputStream bos = new BufferedOutputStream(fos, 16384)) {
                    bos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                    bos.flush();
                }
                if (!tmp.renameTo(target)) {
                    try (FileOutputStream fos = new FileOutputStream(target);
                         BufferedOutputStream bos = new BufferedOutputStream(fos, 16384)) {
                        bos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                        bos.flush();
                    }
                    tmp.delete();
                }
            } catch (Throwable ignored) {
            }
        });
    }
}
