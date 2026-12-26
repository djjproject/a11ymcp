package com.djjproject.a11ymcp;

import android.content.Context;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Coordinates serialized Go goja script execution, one-time loopback tokens,
 * execution logs, and immediate interrupt/VolumePause stopping.
 */
public final class ScriptRunner {
    private static final int MAX_RECENT_LOGS = 50;
    private static final long SCHEDULE_LEASE_WAIT_MS = 60_000L;
    private static final long USER_LEASE_WAIT_MS = 3_000L;
    private static final Object EXEC_LOCK = new Object();
    private static final SecureRandom RNG = new SecureRandom();

    private static volatile String activeRunId = null;
    private static volatile String activeToken = null;
    private static volatile String activeSource = "";
    private static volatile String activeRoutineId = "";
    private static volatile String activeLeaseLabel = "";
    private static volatile String activeCallerClientId = null;
    private static volatile boolean activeScreenLeaseHeld = false;
    private static final Deque<String> recentLogs = new ArrayDeque<>();

    private ScriptRunner() {
    }

    public static boolean isRunning() {
        return activeRunId != null;
    }

    public static int getRunningCount() {
        return isRunning() ? 1 : 0;
    }

    public static String getActiveRunId() {
        return activeRunId;
    }

    public static String getActiveRoutineId() {
        return activeRoutineId != null ? activeRoutineId : "";
    }

    public static boolean hasActiveScreenLease() {
        return activeScreenLeaseHeld;
    }

    public static String getActiveLeaseLabel() {
        return activeLeaseLabel != null ? activeLeaseLabel : "자동화";
    }

    public static String getActiveCallerClientId() {
        return activeCallerClientId;
    }

    public static String getActiveSource() {
        return activeSource != null ? activeSource : "";
    }

    public static void markActiveScreenLeaseHeld() {
        activeScreenLeaseHeld = true;
    }

    /**
     * Returns true if the routine/script uses any screen read/control tool,
     * invokes a subroutine (which may touch the screen), or overrides display_mode.
     */
    public static boolean requiresScreenLease(String code, String displayMode) {
        String mode = AutomationStore.normalizeDisplayMode(displayMode);
        if (!"default".equals(mode)) {
            return true;
        }
        if (code == null || code.isEmpty()) {
            return false;
        }
        if (code.contains("waitForText(") || code.contains("runRoutine(")) {
            return true;
        }
        for (String tool : ScreenLeaseManager.SCREEN_TOOL_NAMES) {
            if (code.contains(tool)) {
                return true;
            }
        }
        return false;
    }

    public static boolean verifyInternalToken(String token) {
        String cur = activeToken;
        if (cur == null || cur.isEmpty() || token == null || token.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                cur.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }

    public static boolean stopCurrent(String reason) {
        String rid = activeRunId;
        if (rid == null || rid.isEmpty()) {
            return false;
        }
        TsnetBridge.interruptScript(rid, reason != null ? reason : "stopped_by_user");
        return true;
    }

    public static List<String> getRecentLogs() {
        synchronized (recentLogs) {
            return new ArrayList<>(recentLogs);
        }
    }

    private static void appendRecentLogs(JSONArray arr) {
        if (arr == null) return;
        synchronized (recentLogs) {
            for (int i = 0; i < arr.length(); i++) {
                String line = arr.optString(i, "");
                if (!line.isEmpty()) {
                    recentLogs.addLast(line);
                    while (recentLogs.size() > MAX_RECENT_LOGS) {
                        recentLogs.removeFirst();
                    }
                }
            }
        }
    }

    public static JSONObject run(
            Context ctx,
            int serverPort,
            String code,
            int timeoutSec,
            JSONObject initialArgs,
            String source) throws Exception {
        return run(ctx, serverPort, code, timeoutSec, initialArgs, source, "");
    }

    public static JSONObject run(
            Context ctx,
            int serverPort,
            String code,
            int timeoutSec,
            JSONObject initialArgs,
            String source,
            String routineId) throws Exception {
        return run(ctx, serverPort, code, timeoutSec, initialArgs, source, routineId, null);
    }

    public static JSONObject run(
            Context ctx,
            int serverPort,
            String code,
            int timeoutSec,
            JSONObject initialArgs,
            String source,
            String routineId,
            String callerClientId) throws Exception {
        return run(ctx, serverPort, code, timeoutSec, initialArgs, source, routineId, callerClientId, "default");
    }

    public static JSONObject run(
            Context ctx,
            int serverPort,
            String code,
            int timeoutSec,
            JSONObject initialArgs,
            String source,
            String routineId,
            String callerClientId,
            String displayMode) throws Exception {
        JSONObject res = new JSONObject();
        if (code == null || code.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "code is required");
            return res;
        }
        if (code.getBytes(StandardCharsets.UTF_8).length > 512 * 1024) {
            res.put("ok", false);
            res.put("error", "code exceeds 512KB limit");
            return res;
        }
        if (McpHttpServer.isPaused()) {
            res.put("ok", false);
            res.put("error", "paused");
            return res;
        }

        long timeoutMs = timeoutSec <= 0 ? 0L : Math.max(5, timeoutSec) * 1000L;

        String runId = "run_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        byte[] tokBytes = new byte[32];
        RNG.nextBytes(tokBytes);
        StringBuilder tokSb = new StringBuilder(64);
        for (byte b : tokBytes) {
            tokSb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        String token = tokSb.toString();

        String srcLabel = source != null ? source : "ai";
        String rId = routineId != null ? routineId : "";
        String mode = AutomationStore.normalizeDisplayMode(displayMode);
        String leaseLabel = "자동화 (" + srcLabel + ")";
        if (!rId.isEmpty()) {
            try {
                AutomationStore.Routine r = AutomationStore.getById(ctx, rId);
                if (r != null && r.name != null && !r.name.trim().isEmpty()) {
                    leaseLabel = "자동화: " + r.name.trim();
                }
            } catch (Throwable ignored) {
            }
        }

        boolean needsScreenLease = requiresScreenLease(code, mode);
        ScreenLeaseManager leaseMgr = ScreenLeaseManager.getInstance();
        boolean preAcquiredLease = false;
        if (needsScreenLease) {
            boolean isManualUser = "user".equals(srcLabel);
            ScreenLeaseManager.LeaseResult leaseRes = leaseMgr.acquireAutomation(runId, leaseLabel, callerClientId, isManualUser);
            if (!leaseRes.granted && (srcLabel.startsWith("schedule") || isManualUser)) {
                long waitMs = isManualUser ? USER_LEASE_WAIT_MS : SCHEDULE_LEASE_WAIT_MS;
                long pollMs = isManualUser ? 250L : 500L;
                long deadline = System.currentTimeMillis() + waitMs;
                while (!leaseRes.granted && System.currentTimeMillis() < deadline) {
                    if (McpHttpServer.isPaused()) {
                        res.put("ok", false);
                        res.put("error", "paused");
                        return res;
                    }
                    try {
                        Thread.sleep(pollMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    leaseRes = leaseMgr.acquireAutomation(runId, leaseLabel, callerClientId, isManualUser);
                }
            }
            if (!leaseRes.granted) {
                boolean isTrigger = srcLabel.startsWith("trigger");
                res.put("ok", false);
                if (isTrigger) {
                    res.put("skipped", true);
                }
                res.put("error_code", "busy");
                res.put("reason", leaseRes.reason);
                res.put("holder", leaseRes.holderClientName);
                res.put("holder_tool", leaseRes.holderTool);
                res.put("retry_after_ms", leaseRes.retryAfterMs);
                res.put("error", isTrigger
                        ? ("화면 사용 중으로 트리거 건너뜀: " + leaseRes.holderClientName)
                        : ("화면이 다른 클라이언트에 의해 사용 중입니다: " + leaseRes.holderClientName));
                return res;
            }
            preAcquiredLease = true;
        }

        try {
            synchronized (EXEC_LOCK) {
                if (preAcquiredLease) {
                    leaseMgr.touchAutomation(runId, "automation_script");
                }
                String prevMode = null;
                boolean prevIsolateFocus = true;
                boolean switchedMode = false;
                if (!McpToolConfig.isLiteFlavor(ctx) && !"default".equals(mode)) {
                    prevMode = ShizukuBridge.getLaunchMode(ctx);
                    prevIsolateFocus = ShizukuBridge.isVdIsolateFocus(ctx);
                    if (!mode.equals(prevMode)) {
                        ShizukuBridge.setLaunchMode(ctx, mode);
                        if (ShizukuBridge.MODE_MAIN.equals(mode)) {
                            if (VirtualDisplayOverlay.isOpen()) {
                                VirtualDisplayOverlay.close(ctx);
                            } else if (ShizukuBridge.getVirtualDisplayId() > 0) {
                                ShizukuBridge.destroyVirtualDisplay(ctx);
                            }
                        }
                        switchedMode = true;
                    }
                }

                activeRunId = runId;
                activeToken = token;
                activeSource = srcLabel;
                activeRoutineId = rId;
                activeLeaseLabel = leaseLabel;
                activeCallerClientId = callerClientId;
                activeScreenLeaseHeld = preAcquiredLease;
                boolean bypassSecureScreen = !RiskGuard.isApplyGuardsToRoutines(ctx);
                if (bypassSecureScreen) {
                    MainActivity.setRoutineSecureScreenBypass(true);
                }
                try {
                    JSONObject env = new JSONObject();
                    env.put("flavor", McpToolConfig.isLiteFlavor(ctx) ? "lite" : "full");
                    env.put("run_id", runId);
                    env.put("source", activeSource);
                    env.put("display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
                    env.put("args", initialArgs != null ? initialArgs : new JSONObject());

                    String rpcUrl = "http://127.0.0.1:" + (serverPort > 0 ? serverPort : McpBridgeService.getServerPort(ctx))
                            + "/internal/script/call";
                    String raw = TsnetBridge.runScript(
                            runId, code, timeoutMs, rpcUrl, token, "{}", env.toString());
                    if (raw == null || raw.isEmpty()) {
                        res.put("ok", false);
                        res.put("error", "Script engine unavailable (libtsnet.so)");
                        return res;
                    }
                    JSONObject out = new JSONObject(raw);
                    JSONObject patch = out.optJSONObject("vars_patch");
                    if (patch != null) {
                        ScriptVarStore.applyPatch(ctx, patch);
                        out.remove("vars_patch");
                    }
                    appendRecentLogs(out.optJSONArray("logs"));
                    return out;
                } finally {
                    if (bypassSecureScreen) {
                        MainActivity.setRoutineSecureScreenBypass(false);
                    }
                    if (switchedMode && prevMode != null) {
                        ShizukuBridge.setLaunchMode(ctx, prevMode);
                        if (!ShizukuBridge.MODE_MAIN.equals(prevMode)) {
                            ShizukuBridge.setVdIsolateFocus(ctx, prevIsolateFocus);
                        }
                        if (ShizukuBridge.MODE_MAIN.equals(prevMode)) {
                            if (VirtualDisplayOverlay.isOpen()) {
                                VirtualDisplayOverlay.close(ctx);
                            } else if (ShizukuBridge.getVirtualDisplayId() > 0) {
                                ShizukuBridge.destroyVirtualDisplay(ctx);
                            }
                        }
                    }
                    activeToken = null;
                    activeRunId = null;
                    activeSource = "";
                    activeRoutineId = "";
                    activeLeaseLabel = "";
                    activeCallerClientId = null;
                    activeScreenLeaseHeld = false;
                }
            }
        } finally {
            leaseMgr.releaseAutomation(runId);
        }
    }

    public static JSONObject getScriptApiSpec() throws Exception {
        return getScriptApiSpec(null);
    }

    public static JSONObject getScriptApiSpec(Context ctx) throws Exception {
        JSONObject api = new JSONObject();
        api.put("engine", "goja (ES5.1/ES6+ JavaScript)");
        api.put("timeout_sec", "default 0 (unlimited), or >= 5");

        JSONArray globals = new JSONArray();
        globals.put(fnDoc("call(toolName, args?)", "동기 MCP 도구 호출. 파싱된 JSON 결과 객체 반환."));
        globals.put(fnDoc("runRoutine(idOrName, args?)", "저장된 다른 루틴을 동일 goja 컨텍스트에서 서브루틴으로 즉시 실행(데드락 없음, 최대 깊이 8)."));
        globals.put(fnDoc("sleep(ms)", "밀리초 대기 (중지/VolumePause 시 즉시 깨어남)."));
        globals.put(fnDoc("log(...items)", "실행 로그 기록 (최대 200줄, 앱 로그/루틴에서 확인)."));
        globals.put(fnDoc("getVar(key, defaultVal?)", "SQLite 영속 KV 저장소에서 필요 시 1건씩 값 읽기 (용량·키 제한 없음)."));
        globals.put(fnDoc("setVar(key, value)", "영속 KV 저장소에 JSON 값 저장."));
        globals.put(fnDoc("delVar(key)", "영속 KV 저장소에서 키 삭제."));
        globals.put(fnDoc("listVars(query?)", "SQLite 영속 KV 저장소에 저장된 변수 키 목록 반환."));
        globals.put(fnDoc("nowMs()", "현재 Unix Epoch 밀리초 반환."));
        globals.put(fnDoc("waitForText(text, timeoutMs?)", "a11y_wait_for_node 축약 헬퍼."));
        globals.put(fnDoc("env", "읽기 전용 메타 객체: { flavor, run_id, source, display_mode, args }."));
        api.put("globals", globals);

        JSONArray blocked = new JSONArray(ctx != null
                ? ScriptToolGuardConfig.getBlockedTools(ctx)
                : ScriptToolGuardConfig.getDefaultBlockedTools());
        api.put("blocked_recursive_tools", blocked);

        JSONObject leasePolicy = new JSONObject();
        leasePolicy.put("non_screen_routines", "비화면 루틴(화면 도구/runRoutine 미사용 및 display_mode=default)은 화면 리스 없이 즉시 실행");
        leasePolicy.put("trigger_screen_routines", "트리거(trigger:*) 화면 루틴은 화면 사용 중이면 대기 없이 즉시 건너뜀(one_shot/cooldown 미소모)");
        leasePolicy.put("schedule_screen_routines", "예약 작업(schedule) 화면 루틴은 화면 사용 중이면 최대 60초 대기 후 리스 해제 시 실행");
        leasePolicy.put("ai_or_manual", "동일 AI 클라이언트 호출은 통과, 다른 주체 점유 중이면 즉시 busy 반환");
        api.put("screen_lease_policy", leasePolicy);

        JSONObject examples = new JSONObject();
        examples.put("daily_attendance",
                "const today = new Date().toISOString().slice(0, 10);\n"
                + "if (getVar('last_checkin') === today) { log('이미 완료됨'); return { skipped: true }; }\n"
                + "call('a11y_launch_app', { package_name: 'com.example.app', wait_package: 'com.example.app' });\n"
                + "sleep(1200);\n"
                + "const r = call('a11y_click_node', { text: '출석체크' });\n"
                + "if (r && !r.isError) setVar('last_checkin', today);\n"
                + "return r;");
        examples.put("battery_guard",
                "const st = call('a11y_device_status', {});\n"
                + "log('배터리:', st.battery_pct);\n"
                + "if (st.battery_pct < 20) call('a11y_power_save', { enabled: true });\n"
                + "return st;");
        api.put("examples", examples);
        return api;
    }

    private static JSONObject fnDoc(String signature, String desc) throws Exception {
        JSONObject o = new JSONObject();
        o.put("signature", signature);
        o.put("description", desc);
        return o;
    }
}
