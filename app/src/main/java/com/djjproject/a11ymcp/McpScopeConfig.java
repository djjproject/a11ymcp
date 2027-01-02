package com.djjproject.a11ymcp;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Defines OAuth 2.0 scopes (phone:read / phone:control) and maps MCP tools to their required scope.
 * Tools not explicitly listed in READ_TOOLS default to CONTROL for safety.
 */
public final class McpScopeConfig {
    public static final String SCOPE_READ = "phone:read";
    public static final String SCOPE_CONTROL = "phone:control";

    public enum Scope {
        READ(SCOPE_READ),
        CONTROL(SCOPE_CONTROL);

        public final String value;

        Scope(String value) {
            this.value = value;
        }
    }

    private static final Map<String, Scope> TOOL_SCOPES;
    static {
        Map<String, Scope> m = new HashMap<>();
        // Read-only tools (phone:read)
        m.put("a11y_dump", Scope.READ);
        m.put("a11y_screenshot", Scope.READ);
        m.put("a11y_pixel_color", Scope.READ);
        m.put("a11y_release", Scope.READ);
        m.put("a11y_list_apps", Scope.READ);
        m.put("a11y_app_usage", Scope.READ);
        m.put("a11y_get_notifications", Scope.READ);
        m.put("a11y_wait_for_notification", Scope.READ);
        m.put("a11y_notification_click", Scope.CONTROL);
        m.put("a11y_notification_trigger_list", Scope.READ);
        m.put("a11y_notification_trigger_save", Scope.CONTROL);
        m.put("a11y_notification_trigger_delete", Scope.CONTROL);
        m.put("a11y_trigger_list", Scope.READ);
        m.put("a11y_trigger_save", Scope.CONTROL);
        m.put("a11y_trigger_delete", Scope.CONTROL);
        m.put("a11y_device_status", Scope.READ);
        m.put("a11y_wifi_info", Scope.READ);
        m.put("a11y_bluetooth_devices", Scope.READ);
        m.put("a11y_sensors", Scope.READ);
        m.put("a11y_get_location", Scope.READ);
        m.put("a11y_geocode", Scope.READ);
        m.put("a11y_search_contacts", Scope.READ);
        m.put("a11y_calendar_events", Scope.READ);
        m.put("a11y_get_sms", Scope.READ);
        m.put("a11y_get_mms_attachment", Scope.READ);
        m.put("a11y_get_call_log", Scope.READ);
        m.put("a11y_file_list", Scope.READ);
        m.put("a11y_file_read", Scope.READ);
        m.put("a11y_clipboard_get", Scope.READ);
        m.put("a11y_inspect_deeplinks", Scope.READ);
        m.put("a11y_schedule_list", Scope.READ);
        m.put("a11y_ping", Scope.READ);
        m.put("a11y_file_info", Scope.READ);
        m.put("a11y_app_info", Scope.READ);
        m.put("a11y_virtual_display_list", Scope.READ);
        m.put("a11y_logcat", Scope.READ);
        m.put("a11y_ocr", Scope.READ);
        m.put("a11y_local_llm", Scope.READ);
        m.put("a11y_media_tags", Scope.READ);
        m.put("a11y_call_state", Scope.READ);
        m.put("a11y_data_usage", Scope.READ);
        m.put("a11y_script_api", Scope.READ);
        m.put("a11y_automation_list", Scope.READ);
        m.put("a11y_ai_traces", Scope.READ);
        m.put("a11y_catalog", Scope.READ);
        m.put("a11y_read", Scope.READ);
        m.put("a11y_vault_list", Scope.READ);
        m.put("a11y_action", Scope.CONTROL);
        m.put("a11y_guide_user", Scope.CONTROL);
        TOOL_SCOPES = Collections.unmodifiableMap(m);
    }

    private McpScopeConfig() {
    }

    public static Scope getRequiredScope(String toolName) {
        if (toolName == null) return Scope.CONTROL;
        Scope s = TOOL_SCOPES.get(toolName);
        return s != null ? s : Scope.CONTROL;
    }

    public static boolean hasScope(Collection<String> grantedScopes, String toolName) {
        if (grantedScopes == null || grantedScopes.isEmpty()) return false;
        if (grantedScopes.contains(SCOPE_CONTROL)) return true;
        return getRequiredScope(toolName) == Scope.READ && grantedScopes.contains(SCOPE_READ);
    }

    public static Set<String> parseScopes(String scopeParam) {
        Set<String> result = new LinkedHashSet<>();
        if (scopeParam == null || scopeParam.trim().isEmpty()) {
            result.add(SCOPE_READ);
            result.add(SCOPE_CONTROL);
            return result;
        }
        String[] parts = scopeParam.trim().split("\\s+");
        for (String p : parts) {
            if (SCOPE_READ.equals(p) || SCOPE_CONTROL.equals(p)) {
                result.add(p);
            }
        }
        if (result.isEmpty()) {
            result.add(SCOPE_READ);
        }
        if (result.contains(SCOPE_CONTROL)) {
            result.add(SCOPE_READ);
        }
        return result;
    }

    public static String formatScopes(Collection<String> scopes) {
        if (scopes == null || scopes.isEmpty()) return SCOPE_READ;
        return String.join(" ", scopes);
    }
}
