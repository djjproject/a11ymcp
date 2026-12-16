package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Registry and SharedPreferences persistence for enabling/disabling individual MCP tools.
 */
public class McpToolConfig {
    private static final String PREFS_NAME = "a11y_mcp_tools";
    private static final String KEY_PREFIX = "tool_";
    private static volatile Boolean cachedLiteFlavor = null;

    private static final Set<String> FULL_ONLY_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_get_location",
            "a11y_geocode",
            "a11y_search_contacts",
            "a11y_add_contact",
            "a11y_update_contact",
            "a11y_delete_contact",
            "a11y_calendar_events",
            "a11y_calendar_add",
            "a11y_calendar_update",
            "a11y_calendar_delete",
            "a11y_get_sms",
            "a11y_get_mms_attachment",
            "a11y_send_sms",
            "a11y_get_call_log",
            "a11y_call",
            "a11y_end_call",
            "a11y_take_photo",
            "a11y_record_audio",
            "a11y_app_usage",
            "a11y_bluetooth_devices",
            "a11y_bluetooth_action",
            "a11y_sensors",
            "shizuku_exec",
            "a11y_shizuku_control",
            "a11y_force_stop_app",
            "a11y_virtual_display_visibility",
            "a11y_virtual_display_close",
            "a11y_inspect_deeplinks",
            "a11y_set_connectivity",
            "a11y_wifi_connect",
            "a11y_power_save"
    ));

    public static boolean isLiteFlavor(Context ctx) {
        if (cachedLiteFlavor != null) return cachedLiteFlavor;
        if (ctx == null) return false;
        boolean lite = false;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(
                    ctx.getPackageName(), PackageManager.GET_META_DATA);
            if (ai != null && ai.metaData != null) {
                lite = "lite".equalsIgnoreCase(ai.metaData.getString("a11ymcp.flavor", ""));
            }
        } catch (Throwable ignored) {
        }
        cachedLiteFlavor = lite;
        return lite;
    }

    public static boolean isToolSupported(Context ctx, String toolName) {
        if (toolName == null || toolName.isEmpty()) return false;
        return !(isLiteFlavor(ctx) && FULL_ONLY_TOOLS.contains(toolName));
    }

    public static final class ToolInfo {
        public final String name;
        public final int labelRes;
        public final int categoryRes;

        public ToolInfo(String name, int labelRes, int categoryRes) {
            this.name = name;
            this.labelRes = labelRes;
            this.categoryRes = categoryRes;
        }
    }

    private static final List<ToolInfo> ALL_TOOLS;
    static {
        List<ToolInfo> list = new ArrayList<>();
        // 1. UI 조작 · 앱 실행
        int catUi = R.string.ui_224;
        list.add(new ToolInfo("a11y_dump", R.string.ui_225, catUi));
        list.add(new ToolInfo("a11y_tap", R.string.ui_226, catUi));
        list.add(new ToolInfo("a11y_double_tap", R.string.ui_227, catUi));
        list.add(new ToolInfo("a11y_multi_tap", R.string.ui_228, catUi));
        list.add(new ToolInfo("a11y_tap_sequence", R.string.ui_229, catUi));
        list.add(new ToolInfo("a11y_long_press", R.string.ui_230, catUi));
        list.add(new ToolInfo("a11y_swipe", R.string.ui_231, catUi));
        list.add(new ToolInfo("a11y_pinch_zoom", R.string.ui_232, catUi));
        list.add(new ToolInfo("a11y_click_node", R.string.ui_233, catUi));
        list.add(new ToolInfo("a11y_set_text", R.string.ui_234, catUi));
        list.add(new ToolInfo("a11y_wait_for_node", R.string.ui_235, catUi));
        list.add(new ToolInfo("a11y_scroll_to", R.string.ui_236, catUi));
        list.add(new ToolInfo("a11y_global_action", R.string.ui_237, catUi));
        list.add(new ToolInfo("a11y_launch_app", R.string.ui_238, catUi));
        list.add(new ToolInfo("a11y_virtual_display_visibility", R.string.ui_239, catUi));
        list.add(new ToolInfo("a11y_virtual_display_close", R.string.ui_240, catUi));
        list.add(new ToolInfo("a11y_force_stop_app", R.string.ui_241, catUi));
        list.add(new ToolInfo("a11y_list_apps", R.string.ui_242, catUi));
        list.add(new ToolInfo("a11y_app_usage", R.string.ui_243, catUi));
        list.add(new ToolInfo("a11y_open_url", R.string.ui_244, catUi));
        list.add(new ToolInfo("a11y_inspect_deeplinks", R.string.ui_245, catUi));
        list.add(new ToolInfo("a11y_share_text", R.string.ui_246, catUi));
        list.add(new ToolInfo("a11y_screenshot", R.string.ui_247, catUi));

        // 2. 알림 · 대화상자 · 클립보드
        int catNoti = R.string.ui_248;
        list.add(new ToolInfo("a11y_get_notifications", R.string.ui_249, catNoti));
        list.add(new ToolInfo("a11y_notification_action", R.string.ui_250, catNoti));
        list.add(new ToolInfo("a11y_cancel_notification", R.string.ui_251, catNoti));
        list.add(new ToolInfo("a11y_dialog_confirm", R.string.ui_252, catNoti));
        list.add(new ToolInfo("a11y_dialog_input", R.string.ui_253, catNoti));
        list.add(new ToolInfo("a11y_dialog_choice", R.string.ui_254, catNoti));
        list.add(new ToolInfo("a11y_clipboard_get", R.string.ui_255, catNoti));
        list.add(new ToolInfo("a11y_clipboard_set", R.string.ui_256, catNoti));
        list.add(new ToolInfo("a11y_toast", R.string.ui_257, catNoti));
        list.add(new ToolInfo("a11y_notify", R.string.ui_258, catNoti));

        // 3. 기기 제어 · 미디어 · 알람
        int catDev = R.string.ui_259;
        list.add(new ToolInfo("a11y_device_status", R.string.ui_260, catDev));
        list.add(new ToolInfo("a11y_wake_screen", R.string.ui_261, catDev));
        list.add(new ToolInfo("a11y_set_volume", R.string.ui_262, catDev));
        list.add(new ToolInfo("a11y_set_brightness", R.string.ui_263, catDev));
        list.add(new ToolInfo("a11y_set_screen_timeout", R.string.ui_264, catDev));
        list.add(new ToolInfo("a11y_power_save", R.string.ui_265, catDev));
        list.add(new ToolInfo("a11y_set_rotation", R.string.ui_266, catDev));
        list.add(new ToolInfo("a11y_flashlight", R.string.ui_267, catDev));
        list.add(new ToolInfo("a11y_set_connectivity", R.string.ui_268, catDev));
        list.add(new ToolInfo("a11y_wifi_info", R.string.ui_269, catDev));
        list.add(new ToolInfo("a11y_wifi_connect", R.string.ui_270, catDev));
        list.add(new ToolInfo("a11y_bluetooth_devices", R.string.ui_271, catDev));
        list.add(new ToolInfo("a11y_bluetooth_action", R.string.ui_272, catDev));
        list.add(new ToolInfo("a11y_media_control", R.string.ui_273, catDev));
        list.add(new ToolInfo("a11y_play_sound", R.string.ui_274, catDev));
        list.add(new ToolInfo("a11y_record_audio", R.string.ui_275, catDev));
        list.add(new ToolInfo("a11y_take_photo", R.string.ui_276, catDev));
        list.add(new ToolInfo("a11y_sensors", R.string.ui_277, catDev));
        list.add(new ToolInfo("a11y_set_alarm", R.string.ui_278, catDev));
        list.add(new ToolInfo("a11y_set_timer", R.string.ui_279, catDev));
        list.add(new ToolInfo("a11y_vibrate", R.string.ui_280, catDev));
        list.add(new ToolInfo("a11y_speak", R.string.ui_281, catDev));

        // 4. 개인정보 · 통신 · 파일 · 고급
        int catPriv = R.string.ui_282;
        list.add(new ToolInfo("a11y_get_location", R.string.ui_283, catPriv));
        list.add(new ToolInfo("a11y_geocode", R.string.ui_284, catPriv));
        list.add(new ToolInfo("a11y_search_contacts", R.string.ui_285, catPriv));
        list.add(new ToolInfo("a11y_add_contact", R.string.ui_286, catPriv));
        list.add(new ToolInfo("a11y_update_contact", R.string.ui_287, catPriv));
        list.add(new ToolInfo("a11y_delete_contact", R.string.ui_288, catPriv));
        list.add(new ToolInfo("a11y_calendar_events", R.string.ui_289, catPriv));
        list.add(new ToolInfo("a11y_calendar_add", R.string.ui_290, catPriv));
        list.add(new ToolInfo("a11y_calendar_update", R.string.ui_291, catPriv));
        list.add(new ToolInfo("a11y_calendar_delete", R.string.ui_292, catPriv));
        list.add(new ToolInfo("a11y_get_sms", R.string.ui_293, catPriv));
        list.add(new ToolInfo("a11y_get_mms_attachment", R.string.ui_294, catPriv));
        list.add(new ToolInfo("a11y_send_sms", R.string.ui_295, catPriv));
        list.add(new ToolInfo("a11y_get_call_log", R.string.ui_296, catPriv));
        list.add(new ToolInfo("a11y_call", R.string.ui_297, catPriv));
        list.add(new ToolInfo("a11y_end_call", R.string.ui_298, catPriv));
        list.add(new ToolInfo("a11y_file_list", R.string.ui_299, catPriv));
        list.add(new ToolInfo("a11y_file_read", R.string.ui_300, catPriv));
        list.add(new ToolInfo("a11y_file_write", R.string.ui_301, catPriv));
        list.add(new ToolInfo("a11y_file_manage", R.string.ui_302, catPriv));
        list.add(new ToolInfo("a11y_send_broadcast", R.string.ui_303, catPriv));
        list.add(new ToolInfo("shizuku_exec", R.string.ui_304, catPriv));
        list.add(new ToolInfo("a11y_shizuku_control", R.string.ui_305, catPriv));

        ALL_TOOLS = Collections.unmodifiableList(list);
    }

    public static List<ToolInfo> getAllTools() {
        return ALL_TOOLS;
    }

    public static List<ToolInfo> getAllTools(Context ctx) {
        if (!isLiteFlavor(ctx)) return ALL_TOOLS;
        List<ToolInfo> filtered = new ArrayList<>();
        for (ToolInfo t : ALL_TOOLS) {
            if (!FULL_ONLY_TOOLS.contains(t.name)) {
                filtered.add(t);
            }
        }
        return filtered;
    }

    public static Map<Integer, List<ToolInfo>> getToolsByCategory() {
        return getToolsByCategory(null);
    }

    public static Map<Integer, List<ToolInfo>> getToolsByCategory(Context ctx) {
        Map<Integer, List<ToolInfo>> map = new LinkedHashMap<>();
        for (ToolInfo t : getAllTools(ctx)) {
            List<ToolInfo> grp = map.get(t.categoryRes);
            if (grp == null) {
                grp = new ArrayList<>();
                map.put(t.categoryRes, grp);
            }
            grp.add(t);
        }
        return map;
    }

    public static boolean isToolEnabled(Context ctx, String toolName) {
        if (ctx == null || toolName == null || toolName.isEmpty()) return true;
        if (!isToolSupported(ctx, toolName)) return false;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getBoolean(KEY_PREFIX + toolName, true);
    }

    public static void setToolEnabled(Context ctx, String toolName, boolean enabled) {
        if (ctx == null || toolName == null || toolName.isEmpty()) return;
        ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PREFIX + toolName, enabled)
                .apply();
    }

    public static void setCategoryEnabled(Context ctx, int categoryRes, boolean enabled) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit();
        for (ToolInfo t : getAllTools(ctx)) {
            if (categoryRes == t.categoryRes) {
                ed.putBoolean(KEY_PREFIX + t.name, enabled);
            }
        }
        ed.apply();
    }

    public static void setAllEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit();
        for (ToolInfo t : getAllTools(ctx)) {
            ed.putBoolean(KEY_PREFIX + t.name, enabled);
        }
        ed.apply();
    }

    public static int getEnabledCount(Context ctx) {
        int count = 0;
        for (ToolInfo t : getAllTools(ctx)) {
            if (isToolEnabled(ctx, t.name)) {
                count++;
            }
        }
        return count;
    }

    public static int getTotalCount() {
        return ALL_TOOLS.size();
    }

    public static int getTotalCount(Context ctx) {
        return getAllTools(ctx).size();
    }
}
