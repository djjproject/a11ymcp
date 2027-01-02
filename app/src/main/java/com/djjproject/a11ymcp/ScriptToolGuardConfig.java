package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Configurable guard controlling which recursive or self-modifying MCP tools
 * are allowed to be invoked via {@code call(...)} inside goja routine scripts.
 *
 * Defaults match the safe baseline:
 * - Allowed by default: {@code a11y_schedule_update}
 * - Blocked by default: {@code a11y_script_run}, {@code a11y_automation_run},
 *   {@code a11y_automation_save}, {@code a11y_automation_delete},
 *   {@code a11y_schedule_run_now}, {@code a11y_schedule_create},
 *   {@code a11y_schedule_delete}
 */
public final class ScriptToolGuardConfig {

    private static final String PREFS_NAME = "a11ymcp_script_tool_guard";
    private static final String KEY_PREFIX = "allow_";

    public static final String CAT_SCHEDULE = "schedule";
    public static final String CAT_ROUTINE = "routine";
    public static final String CAT_VAULT = "vault";

    public static final class GuardedTool {
        public final String name;
        public final String category;
        public final boolean defaultAllowed;

        GuardedTool(String name, String category, boolean defaultAllowed) {
            this.name = name;
            this.category = category;
            this.defaultAllowed = defaultAllowed;
        }
    }

    private static final List<GuardedTool> MANAGED_TOOLS;
    private static final Map<String, GuardedTool> MANAGED_MAP;
    private static final Set<String> DEFAULT_BLOCKED_SET;

    static {
        List<GuardedTool> list = Arrays.asList(
                new GuardedTool("a11y_schedule_update", CAT_SCHEDULE, true),
                new GuardedTool("a11y_schedule_run_now", CAT_SCHEDULE, false),
                new GuardedTool("a11y_schedule_create", CAT_SCHEDULE, false),
                new GuardedTool("a11y_schedule_delete", CAT_SCHEDULE, false),
                new GuardedTool("a11y_script_run", CAT_ROUTINE, false),
                new GuardedTool("a11y_automation_run", CAT_ROUTINE, false),
                new GuardedTool("a11y_automation_save", CAT_ROUTINE, false),
                new GuardedTool("a11y_automation_delete", CAT_ROUTINE, false),
                new GuardedTool("a11y_vault_prompt", CAT_VAULT, false),
                new GuardedTool("a11y_vault_fill", CAT_VAULT, false)
        );
        MANAGED_TOOLS = Collections.unmodifiableList(list);
        Map<String, GuardedTool> map = new LinkedHashMap<>();
        Set<String> defBlocked = new HashSet<>();
        for (GuardedTool t : list) {
            map.put(t.name, t);
            if (!t.defaultAllowed) {
                defBlocked.add(t.name);
            }
        }
        MANAGED_MAP = Collections.unmodifiableMap(map);
        DEFAULT_BLOCKED_SET = Collections.unmodifiableSet(defBlocked);
    }

    private ScriptToolGuardConfig() {}

    public static List<GuardedTool> getManagedTools() {
        return MANAGED_TOOLS;
    }

    public static boolean isManagedTool(String toolName) {
        return toolName != null && MANAGED_MAP.containsKey(toolName);
    }

    public static boolean isDefaultAllowed(String toolName) {
        GuardedTool t = toolName != null ? MANAGED_MAP.get(toolName) : null;
        return t == null || t.defaultAllowed;
    }

    public static boolean isToolAllowedInScript(Context ctx, String toolName) {
        if (toolName == null || toolName.isEmpty()) return false;
        GuardedTool t = MANAGED_MAP.get(toolName);
        if (t == null) return true;
        if (ctx == null) return t.defaultAllowed;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_PREFIX + toolName, t.defaultAllowed);
    }

    public static boolean isToolBlockedInScript(Context ctx, String toolName) {
        return !isToolAllowedInScript(ctx, toolName);
    }

    public static void setToolAllowedInScript(Context ctx, String toolName, boolean allowed) {
        if (ctx == null || toolName == null || !MANAGED_MAP.containsKey(toolName)) return;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(KEY_PREFIX + toolName, allowed).apply();
    }

    public static void resetToDefaults(Context ctx) {
        if (ctx == null) return;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().clear().apply();
    }

    public static List<String> getBlockedTools(Context ctx) {
        List<String> blocked = new ArrayList<>();
        for (GuardedTool t : MANAGED_TOOLS) {
            if (isToolBlockedInScript(ctx, t.name)) {
                blocked.add(t.name);
            }
        }
        return blocked;
    }

    public static List<String> getDefaultBlockedTools() {
        List<String> blocked = new ArrayList<>();
        for (GuardedTool t : MANAGED_TOOLS) {
            if (DEFAULT_BLOCKED_SET.contains(t.name)) {
                blocked.add(t.name);
            }
        }
        return blocked;
    }

    public static int getAllowedCount(Context ctx) {
        int count = 0;
        for (GuardedTool t : MANAGED_TOOLS) {
            if (isToolAllowedInScript(ctx, t.name)) {
                count++;
            }
        }
        return count;
    }

    public static int getTotalManagedCount() {
        return MANAGED_TOOLS.size();
    }
}
