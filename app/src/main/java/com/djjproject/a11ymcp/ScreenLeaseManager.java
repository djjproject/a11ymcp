package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/**
 * Multi-client screen lease manager to prevent concurrent AI agents from
 * interleaving UI actions on the same screen.
 */
public final class ScreenLeaseManager {
    public enum ScreenUse {
        NONE,
        READ,
        CONTROL
    }

    public static final long READ_TTL_MS = 10_000L;
    public static final long CONTROL_TTL_MS = 30_000L;

    public static final class LeaseResult {
        public final boolean granted;
        public final long retryAfterMs;
        public final String holderClientName;
        public final String holderTool;
        public final String reason;

        private LeaseResult(boolean granted, long retryAfterMs, String holderClientName,
                            String holderTool, String reason) {
            this.granted = granted;
            this.retryAfterMs = retryAfterMs;
            this.holderClientName = holderClientName;
            this.holderTool = holderTool;
            this.reason = reason;
        }

        public static LeaseResult ok() {
            return new LeaseResult(true, 0L, "", "", "");
        }

        public static LeaseResult busy(long retryAfterMs, String holderClientName,
                                       String holderTool, String reason) {
            return new LeaseResult(false, Math.max(100L, retryAfterMs),
                    holderClientName != null ? holderClientName : "",
                    holderTool != null ? holderTool : "",
                    reason != null ? reason : "screen_busy");
        }
    }

    public static final String PREF_SCREEN_LEASE_ENABLED = "screen_lease_enabled";
    private static final ScreenLeaseManager INSTANCE = new ScreenLeaseManager();
    private static volatile boolean leaseEnabled = true;

    public static boolean isEnabled(Context ctx) {
        if (ctx != null) {
            try {
                SharedPreferences sp = ctx.getApplicationContext()
                        .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE);
                leaseEnabled = sp.getBoolean(PREF_SCREEN_LEASE_ENABLED, true);
            } catch (Throwable ignored) {
            }
        }
        return leaseEnabled;
    }

    public static void syncEnabledFromPrefs(Context ctx) {
        isEnabled(ctx);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        leaseEnabled = enabled;
        if (ctx != null) {
            try {
                ctx.getApplicationContext()
                        .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(PREF_SCREEN_LEASE_ENABLED, enabled)
                        .apply();
            } catch (Throwable ignored) {
            }
        }
        if (!enabled) {
            INSTANCE.clearAll();
        }
    }

    private String holderClientId = null;
    private String holderClientName = null;
    private String holderTool = null;
    private ScreenUse holderUse = ScreenUse.NONE;
    private long expiresAt = 0L;
    private boolean inFlight = false;

    private ScreenLeaseManager() {
    }

    public static ScreenLeaseManager getInstance() {
        return INSTANCE;
    }

    public static final String[] SCREEN_TOOL_NAMES = new String[]{
            "a11y_dump",
            "a11y_screenshot",
            "a11y_pixel_color",
            "a11y_wait_for_node",
            "a11y_ocr",
            "a11y_tap",
            "a11y_double_tap",
            "a11y_multi_tap",
            "a11y_tap_sequence",
            "a11y_long_press",
            "a11y_swipe",
            "a11y_pinch_zoom",
            "a11y_click_node",
            "a11y_set_text",
            "a11y_vault_prompt",
            "a11y_vault_fill",
            "a11y_scroll",
            "a11y_scroll_to",
            "a11y_global_action",
            "a11y_launch_app",
            "a11y_open_url",
            "a11y_force_stop_app",
            "a11y_set_display_mode",
            "a11y_virtual_display_visibility",
            "a11y_virtual_display_create",
            "a11y_virtual_display_close",
            "a11y_handover",
            "a11y_guide_user",
            "a11y_batch",
            "a11y_wake_screen",
            "a11y_read_list",
            "a11y_return_to",
            "a11y_notification_click"
    };

    public static boolean isScreenTool(String toolName) {
        return classifyTool(toolName) != ScreenUse.NONE;
    }

    public synchronized boolean isHeld() {
        if (!leaseEnabled) return false;
        pruneIfExpired(System.currentTimeMillis());
        return holderClientId != null;
    }

    public synchronized String getHolderName() {
        pruneIfExpired(System.currentTimeMillis());
        return holderClientName != null ? holderClientName : "";
    }

    public static ScreenUse classifyTool(String toolName) {
        if (toolName == null) return ScreenUse.NONE;
        switch (toolName) {
            case "a11y_dump":
            case "a11y_screenshot":
            case "a11y_pixel_color":
            case "a11y_wait_for_node":
            case "a11y_ocr":
                return ScreenUse.READ;

            case "a11y_tap":
            case "a11y_double_tap":
            case "a11y_multi_tap":
            case "a11y_tap_sequence":
            case "a11y_long_press":
            case "a11y_swipe":
            case "a11y_pinch_zoom":
            case "a11y_click_node":
            case "a11y_set_text":
            case "a11y_vault_prompt":
            case "a11y_vault_fill":
            case "a11y_scroll":
            case "a11y_scroll_to":
            case "a11y_global_action":
            case "a11y_launch_app":
            case "a11y_open_url":
            case "a11y_force_stop_app":
            case "a11y_set_display_mode":
            case "a11y_virtual_display_visibility":
            case "a11y_virtual_display_create":
            case "a11y_virtual_display_close":
            case "a11y_handover":
            case "a11y_guide_user":
            case "a11y_batch":
            case "a11y_wake_screen":
            case "a11y_read_list":
            case "a11y_return_to":
            case "a11y_notification_click":
                return ScreenUse.CONTROL;

            default:
                return ScreenUse.NONE;
        }
    }

    public synchronized LeaseResult acquire(String clientId, String clientName,
                                            String toolName, ScreenUse use) {
        if (!leaseEnabled || use == ScreenUse.NONE) {
            return LeaseResult.ok();
        }
        long now = System.currentTimeMillis();
        pruneIfExpired(now);

        String cid = (clientId != null && !clientId.isEmpty()) ? clientId : "default";
        String cname = (clientName != null && !clientName.isEmpty()) ? clientName : cid;

        if (holderClientId != null && !holderClientId.equals(cid)) {
            long rem = Math.max(100L, expiresAt - now);
            return LeaseResult.busy(rem, holderClientName, holderTool, "held_by_other_client");
        }
        if (holderClientId != null && holderClientId.equals(cid) && inFlight) {
            return LeaseResult.busy(500L, holderClientName, holderTool, "action_in_flight");
        }

        long ttl = (use == ScreenUse.CONTROL) ? CONTROL_TTL_MS : READ_TTL_MS;
        long newExp = now + ttl;
        if (holderClientId != null && holderClientId.equals(cid) && expiresAt > newExp) {
            newExp = expiresAt;
        }
        if (holderClientId != null && holderClientId.equals(cid) && holderUse == ScreenUse.CONTROL) {
            use = ScreenUse.CONTROL;
        }

        holderClientId = cid;
        holderClientName = cname;
        holderTool = toolName;
        holderUse = use;
        expiresAt = newExp;
        inFlight = true;
        return LeaseResult.ok();
    }

    public synchronized LeaseResult acquireAutomation(String runId, String label, String bypassOwnerClientId) {
        return acquireAutomation(runId, label, bypassOwnerClientId, false);
    }

    public synchronized LeaseResult acquireAutomation(String runId, String label, String bypassOwnerClientId, boolean allowPreemptIdle) {
        if (!leaseEnabled) {
            return LeaseResult.ok();
        }
        long now = System.currentTimeMillis();
        pruneIfExpired(now);

        String cid = "automation:" + (runId != null ? runId : "run");
        String cname = (label != null && !label.isEmpty()) ? label : "automation";

        if (holderClientId != null && !holderClientId.equals(cid)) {
            boolean sameCaller = bypassOwnerClientId != null
                    && !bypassOwnerClientId.isEmpty()
                    && bypassOwnerClientId.equals(holderClientId);
            boolean canPreemptIdle = allowPreemptIdle && !inFlight;
            if (!sameCaller && !canPreemptIdle) {
                long rem = Math.max(500L, expiresAt - now);
                return LeaseResult.busy(rem, holderClientName, holderTool, "held_by_other_client");
            }
        }

        holderClientId = cid;
        holderClientName = cname;
        holderTool = "automation_script";
        holderUse = ScreenUse.CONTROL;
        expiresAt = now + CONTROL_TTL_MS;
        inFlight = true;
        return LeaseResult.ok();
    }

    public synchronized void touchAutomation(String runId, String currentTool) {
        if (runId == null || runId.isEmpty()) return;
        String cid = "automation:" + runId;
        if (cid.equals(holderClientId)) {
            if (currentTool != null && !currentTool.isEmpty()) {
                holderTool = currentTool;
            }
            expiresAt = System.currentTimeMillis() + CONTROL_TTL_MS;
            inFlight = true;
        }
    }

    public synchronized void releaseAutomation(String runId) {
        if (runId == null || runId.isEmpty()) return;
        String cid = "automation:" + runId;
        if (cid.equals(holderClientId)) {
            clearInternal();
        }
    }

    public synchronized void finishExecution(String clientId) {
        String cid = (clientId != null && !clientId.isEmpty()) ? clientId : "default";
        if (cid.equals(holderClientId)) {
            inFlight = false;
        }
    }

    public synchronized boolean release(String clientId) {
        if (holderClientId == null) return false;
        String cid = (clientId != null && !clientId.isEmpty()) ? clientId : "default";
        if (cid.equals(holderClientId)) {
            clearInternal();
            return true;
        }
        return false;
    }

    public synchronized void clearAll() {
        clearInternal();
    }

    public synchronized JSONObject getSnapshot() {
        long now = System.currentTimeMillis();
        pruneIfExpired(now);
        JSONObject o = new JSONObject();
        try {
            boolean active = leaseEnabled && holderClientId != null;
            o.put("enabled", leaseEnabled);
            o.put("active", active);
            if (active) {
                o.put("client_id", holderClientId);
                o.put("client_name", holderClientName != null ? holderClientName : "");
                o.put("tool", holderTool != null ? holderTool : "");
                o.put("mode", holderUse == ScreenUse.CONTROL ? "control" : "read");
                o.put("in_flight", inFlight);
                o.put("remaining_ms", Math.max(0L, expiresAt - now));
            }
        } catch (Exception ignored) {
        }
        return o;
    }

    private void pruneIfExpired(long now) {
        if (holderClientId != null && !inFlight && now >= expiresAt) {
            clearInternal();
        }
    }

    private void clearInternal() {
        holderClientId = null;
        holderClientName = null;
        holderTool = null;
        holderUse = ScreenUse.NONE;
        expiresAt = 0L;
        inFlight = false;
    }
}
