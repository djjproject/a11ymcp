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
    private static volatile int activeDisplayId = -1;

    public static int getActiveDisplayId() {
        return activeDisplayId;
    }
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

    public static String getActiveLeaseLabel(Context ctx) {
        return activeLeaseLabel != null ? activeLeaseLabel
                : AppLanguage.wrap(ctx).getString(R.string.script_lease_label_default);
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

        Context localizedCtx = AppLanguage.wrap(ctx);
        String srcLabel = source != null ? source : "ai";
        String rId = routineId != null ? routineId : "";
        String mode = AutomationStore.normalizeDisplayMode(displayMode);
        String leaseLabel = localizedCtx.getString(R.string.script_lease_label_source_fmt, srcLabel);
        if (!rId.isEmpty()) {
            try {
                AutomationStore.Routine r = AutomationStore.getById(ctx, rId);
                if (r != null && r.name != null && !r.name.trim().isEmpty()) {
                    leaseLabel = localizedCtx.getString(R.string.script_lease_label_routine_fmt, r.name.trim());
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
                        ? localizedCtx.getString(R.string.script_error_trigger_screen_busy_fmt, leaseRes.holderClientName)
                        : localizedCtx.getString(R.string.script_error_screen_busy_fmt, leaseRes.holderClientName));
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
                int createdHeadlessDid = -1;
                boolean headlessMode = AutomationStore.isHeadlessDisplayMode(mode);
                if (!McpToolConfig.isLiteFlavor(ctx) && headlessMode) {
                    boolean isDesktopHd = "headless_desktop".equals(mode);
                    int hdW = isDesktopHd ? 1920 : 1080;
                    int hdH = isDesktopHd ? 1080 : 2400;
                    int hdDpi = isDesktopHd ? 240 : 420;
                    String rawName = !rId.isEmpty() ? rId : srcLabel;
                    try {
                        if (!rId.isEmpty()) {
                            AutomationStore.Routine rt = AutomationStore.getById(ctx, rId);
                            if (rt != null && rt.name != null && !rt.name.trim().isEmpty()) {
                                rawName = rt.name.trim();
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    String vdLabel = "routine-" + rawName;
                    String createRaw = ShizukuBridge.createExtraVirtualDisplay(ctx, hdW, hdH, hdDpi, vdLabel, isDesktopHd);
                    try {
                        JSONObject cObj = new JSONObject(createRaw);
                        if (cObj.optBoolean("ok", false) && cObj.optInt("display_id", -1) > 0) {
                            createdHeadlessDid = cObj.optInt("display_id", -1);
                        } else {
                            res.put("ok", false);
                            res.put("error", "headless_vd_create_failed: " + cObj.optString("error", createRaw));
                            return res;
                        }
                    } catch (Exception ce) {
                        res.put("ok", false);
                        res.put("error", "headless_vd_create_failed: " + createRaw);
                        return res;
                    }
                } else if (!McpToolConfig.isLiteFlavor(ctx) && !"default".equals(mode)) {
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
                activeDisplayId = createdHeadlessDid;
                boolean bypassSecureScreen = !RiskGuard.isApplyGuardsToRoutines(ctx);
                if (bypassSecureScreen) {
                    MainActivity.setRoutineSecureScreenBypass(true);
                }
                try {
                    JSONObject env = new JSONObject();
                    env.put("flavor", McpToolConfig.isLiteFlavor(ctx) ? "lite" : "full");
                    env.put("run_id", runId);
                    env.put("source", activeSource);
                    env.put("display_mode", createdHeadlessDid > 0 ? mode : ShizukuBridge.getEffectiveLaunchMode(ctx));
                    env.put("display_id", createdHeadlessDid > 0 ? createdHeadlessDid : JSONObject.NULL);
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
                    activeDisplayId = -1;
                    if (createdHeadlessDid > 0) {
                        try {
                            ShizukuBridge.destroyExtraVirtualDisplay(ctx, createdHeadlessDid);
                        } catch (Throwable ignored) {
                        }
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
        Context localizedCtx = ctx != null ? AppLanguage.wrap(ctx) : null;
        JSONObject api = new JSONObject();
        api.put("engine", "goja (ES5.1/ES6+ JavaScript)");
        api.put("timeout_sec", "default 0 (unlimited), or >= 5");

        JSONArray globals = new JSONArray();
        globals.put(fnDoc("call(toolName, args?)", scriptApiText(localizedCtx, R.string.script_api_call_desc, "Synchronous MCP tool call. Returns a parsed JSON result object.")));
        globals.put(fnDoc("runRoutine(idOrName, args?)", scriptApiText(localizedCtx, R.string.script_api_run_routine_desc, "Immediately run another saved routine as a subroutine in the same goja context (no deadlock; max depth 8).")));
        globals.put(fnDoc("sleep(ms)", scriptApiText(localizedCtx, R.string.script_api_sleep_desc, "Wait milliseconds (wakes immediately on stop/VolumePause).")));
        globals.put(fnDoc("log(...items)", scriptApiText(localizedCtx, R.string.script_api_log_desc, "Write execution log entries (max 200 lines; visible in app logs/routine).")));
        globals.put(fnDoc("getVar(key, defaultVal?)", scriptApiText(localizedCtx, R.string.script_api_get_var_desc, "Read a value from the SQLite persistent KV store on demand (no size/key limit).")));
        globals.put(fnDoc("setVar(key, value)", scriptApiText(localizedCtx, R.string.script_api_set_var_desc, "Save a JSON value to the persistent KV store.")));
        globals.put(fnDoc("delVar(key)", scriptApiText(localizedCtx, R.string.script_api_del_var_desc, "Delete a key from the persistent KV store.")));
        globals.put(fnDoc("listVars(query?)", scriptApiText(localizedCtx, R.string.script_api_list_vars_desc, "List variable keys in the SQLite persistent KV store.")));
        globals.put(fnDoc("nowMs()", scriptApiText(localizedCtx, R.string.script_api_now_ms_desc, "Return the current Unix epoch time in milliseconds.")));
        globals.put(fnDoc("waitForText(text, timeoutMs?)", scriptApiText(localizedCtx, R.string.script_api_wait_for_text_desc, "Shortcut helper for a11y_wait_for_node.")));
        globals.put(fnDoc("env", scriptApiText(localizedCtx, R.string.script_api_env_desc, "Read-only metadata object: { flavor, run_id, source, display_mode, display_id, args }.")));
        api.put("globals", globals);

        JSONArray blocked = new JSONArray(ctx != null
                ? ScriptToolGuardConfig.getBlockedTools(ctx)
                : ScriptToolGuardConfig.getDefaultBlockedTools());
        api.put("blocked_recursive_tools", blocked);

        JSONObject leasePolicy = new JSONObject();
        leasePolicy.put("non_screen_routines", scriptApiText(localizedCtx, R.string.script_api_lease_non_screen, "Non-screen routines (no screen tools/runRoutine and display_mode=default) run immediately without a screen lease."));
        leasePolicy.put("trigger_screen_routines", scriptApiText(localizedCtx, R.string.script_api_lease_trigger_screen, "Screen routines from triggers (trigger:*) are skipped immediately without waiting while the screen is in use (one_shot/cooldown not consumed)."));
        leasePolicy.put("schedule_screen_routines", scriptApiText(localizedCtx, R.string.script_api_lease_schedule_screen, "Screen routines from scheduled tasks (schedule) wait up to 60 seconds for the screen lease to be released."));
        leasePolicy.put("ai_or_manual", scriptApiText(localizedCtx, R.string.script_api_lease_ai_manual, "Calls from the same AI client pass through; if another actor holds the lease, return busy immediately."));
        api.put("screen_lease_policy", leasePolicy);

        JSONObject examples = new JSONObject();
        examples.put("daily_attendance",
                "const today = new Date().toISOString().slice(0, 10);\n"
                + "if (getVar('last_checkin') === today) { log('" + scriptApiText(localizedCtx, R.string.script_api_example_already_done, "Already completed") + "'); return { skipped: true }; }\n"
                + "call('a11y_launch_app', { package_name: 'com.example.app', wait_package: 'com.example.app' });\n"
                + "sleep(1200);\n"
                + "const r = call('a11y_click_node', { text: '" + scriptApiText(localizedCtx, R.string.script_api_example_checkin_label, "Check in") + "' });\n"
                + "if (r && !r.isError) setVar('last_checkin', today);\n"
                + "return r;");
        examples.put("battery_guard",
                "const st = call('a11y_device_status', {});\n"
                + "log('" + scriptApiText(localizedCtx, R.string.script_api_example_battery_label, "Battery:") + "', st.battery_pct);\n"
                + "if (st.battery_pct < 20) call('a11y_power_save', { enabled: true });\n"
                + "return st;");
        api.put("examples", examples);
        return api;
    }

    private static String scriptApiText(Context localizedCtx, int resourceId, String fallback) {
        return localizedCtx != null ? localizedCtx.getString(resourceId) : fallback;
    }

    private static JSONObject fnDoc(String signature, String desc) throws Exception {
        JSONObject o = new JSONObject();
        o.put("signature", signature);
        o.put("description", desc);
        return o;
    }
}
