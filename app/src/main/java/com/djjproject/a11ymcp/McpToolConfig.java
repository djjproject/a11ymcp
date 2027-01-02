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
            "a11y_virtual_display_create",
            "a11y_virtual_display_list",
            "a11y_virtual_display_close",
            "a11y_set_display_mode",
            "a11y_inspect_deeplinks",
            "a11y_set_connectivity",
            "a11y_wifi_connect",
            "a11y_power_save",
            "a11y_logcat",
            "a11y_record_video",
            "a11y_answer_call",
            "a11y_call_state",
            "a11y_audio_route",
            "a11y_tethering",
            "a11y_data_usage"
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
        public final int descriptionRes;

        public ToolInfo(String name, int labelRes, int categoryRes, int descriptionRes) {
            this.name = name;
            this.labelRes = labelRes;
            this.categoryRes = categoryRes;
            this.descriptionRes = descriptionRes;
        }
    }

    private static final List<ToolInfo> ALL_TOOLS;
    static {
        List<ToolInfo> list = new ArrayList<>();
        // 1. 화면 · UI 조작 (17개)
        int catUi = R.string.cat_screen_ui;
        list.add(new ToolInfo("a11y_dump", R.string.tool_a11y_dump_label, catUi, R.string.tool_a11y_dump_desc));
        list.add(new ToolInfo("a11y_screenshot", R.string.tool_a11y_screenshot_label, catUi, R.string.tool_a11y_screenshot_desc));
        list.add(new ToolInfo("a11y_pixel_color", R.string.tool_a11y_pixel_color_label, catUi, R.string.tool_a11y_pixel_color_desc));
        list.add(new ToolInfo("a11y_read_list", R.string.tool_a11y_read_list_label, catUi, R.string.tool_a11y_read_list_desc));
        list.add(new ToolInfo("a11y_tap", R.string.tool_a11y_tap_label, catUi, R.string.tool_a11y_tap_desc));
        list.add(new ToolInfo("a11y_double_tap", R.string.tool_a11y_double_tap_label, catUi, R.string.tool_a11y_double_tap_desc));
        list.add(new ToolInfo("a11y_multi_tap", R.string.tool_a11y_multi_tap_label, catUi, R.string.tool_a11y_multi_tap_desc));
        list.add(new ToolInfo("a11y_tap_sequence", R.string.tool_a11y_tap_sequence_label, catUi, R.string.tool_a11y_tap_sequence_desc));
        list.add(new ToolInfo("a11y_long_press", R.string.tool_a11y_long_press_label, catUi, R.string.tool_a11y_long_press_desc));
        list.add(new ToolInfo("a11y_swipe", R.string.tool_a11y_swipe_label, catUi, R.string.tool_a11y_swipe_desc));
        list.add(new ToolInfo("a11y_pinch_zoom", R.string.tool_a11y_pinch_zoom_label, catUi, R.string.tool_a11y_pinch_zoom_desc));
        list.add(new ToolInfo("a11y_click_node", R.string.tool_a11y_click_node_label, catUi, R.string.tool_a11y_click_node_desc));
        list.add(new ToolInfo("a11y_set_text", R.string.tool_a11y_set_text_label, catUi, R.string.tool_a11y_set_text_desc));
        list.add(new ToolInfo("a11y_wait_for_node", R.string.tool_a11y_wait_for_node_label, catUi, R.string.tool_a11y_wait_for_node_desc));
        list.add(new ToolInfo("a11y_scroll_to", R.string.tool_a11y_scroll_to_label, catUi, R.string.tool_a11y_scroll_to_desc));
        list.add(new ToolInfo("a11y_scroll", R.string.tool_a11y_scroll_label, catUi, R.string.tool_a11y_scroll_desc));
        list.add(new ToolInfo("a11y_global_action", R.string.tool_a11y_global_action_label, catUi, R.string.tool_a11y_global_action_desc));
        list.add(new ToolInfo("a11y_batch", R.string.tool_a11y_batch_label, catUi, R.string.tool_a11y_batch_desc));
        list.add(new ToolInfo("a11y_release", R.string.tool_a11y_release_label, catUi, R.string.tool_a11y_release_desc));
        list.add(new ToolInfo("a11y_guide_user", R.string.tool_a11y_guide_user_label, catUi, R.string.tool_a11y_guide_user_desc));
        list.add(new ToolInfo("a11y_handover", R.string.tool_a11y_handover_label, catUi, R.string.tool_a11y_handover_desc));

        // 2. 앱 · 가상 디스플레이 (10개)
        int catApp = R.string.cat_app_vd;
        list.add(new ToolInfo("a11y_launch_app", R.string.tool_a11y_launch_app_label, catApp, R.string.tool_a11y_launch_app_desc));
        list.add(new ToolInfo("a11y_open_url", R.string.tool_a11y_open_url_label, catApp, R.string.tool_a11y_open_url_desc));
        list.add(new ToolInfo("a11y_webview", R.string.tool_a11y_webview_label, catApp, R.string.tool_a11y_webview_desc));
        list.add(new ToolInfo("a11y_list_apps", R.string.tool_a11y_list_apps_label, catApp, R.string.tool_a11y_list_apps_desc));
        list.add(new ToolInfo("a11y_app_info", R.string.tool_a11y_app_info_label, catApp, R.string.tool_a11y_app_info_desc));
        list.add(new ToolInfo("a11y_share_text", R.string.tool_a11y_share_text_label, catApp, R.string.tool_a11y_share_text_desc));
        list.add(new ToolInfo("a11y_virtual_display_visibility", R.string.tool_a11y_virtual_display_visibility_label, catApp, R.string.tool_a11y_virtual_display_visibility_desc));
        list.add(new ToolInfo("a11y_virtual_display_create", R.string.tool_a11y_virtual_display_create_label, catApp, R.string.tool_a11y_virtual_display_create_desc));
        list.add(new ToolInfo("a11y_virtual_display_list", R.string.tool_a11y_virtual_display_list_label, catApp, R.string.tool_a11y_virtual_display_list_desc));
        list.add(new ToolInfo("a11y_virtual_display_close", R.string.tool_a11y_virtual_display_close_label, catApp, R.string.tool_a11y_virtual_display_close_desc));
        list.add(new ToolInfo("a11y_set_display_mode", R.string.tool_a11y_set_display_mode_label, catApp, R.string.tool_a11y_set_display_mode_desc));
        list.add(new ToolInfo("a11y_set_tool_mode", R.string.tool_a11y_set_tool_mode_label, catApp, R.string.tool_a11y_set_tool_mode_desc));
        list.add(new ToolInfo("a11y_return_to", R.string.tool_a11y_return_to_label, catApp, R.string.tool_a11y_return_to_desc));
        list.add(new ToolInfo("a11y_force_stop_app", R.string.tool_a11y_force_stop_app_label, catApp, R.string.tool_a11y_force_stop_app_desc));
        list.add(new ToolInfo("a11y_app_usage", R.string.tool_a11y_app_usage_label, catApp, R.string.tool_a11y_app_usage_desc));
        list.add(new ToolInfo("a11y_inspect_deeplinks", R.string.tool_a11y_inspect_deeplinks_label, catApp, R.string.tool_a11y_inspect_deeplinks_desc));

        // 3. 알림 · 팝업 · 클립보드 (17개)
        int catNoti = R.string.cat_noti_dialog_clip;
        list.add(new ToolInfo("a11y_get_notifications", R.string.tool_a11y_get_notifications_label, catNoti, R.string.tool_a11y_get_notifications_desc));
        list.add(new ToolInfo("a11y_wait_for_notification", R.string.tool_a11y_wait_for_notification_label, catNoti, R.string.tool_a11y_wait_for_notification_desc));
        list.add(new ToolInfo("a11y_notification_click", R.string.tool_a11y_notification_click_label, catNoti, R.string.tool_a11y_notification_click_desc));
        list.add(new ToolInfo("a11y_notification_trigger_list", R.string.tool_a11y_notification_trigger_list_label, catNoti, R.string.tool_a11y_notification_trigger_list_desc));
        list.add(new ToolInfo("a11y_notification_trigger_save", R.string.tool_a11y_notification_trigger_save_label, catNoti, R.string.tool_a11y_notification_trigger_save_desc));
        list.add(new ToolInfo("a11y_notification_trigger_delete", R.string.tool_a11y_notification_trigger_delete_label, catNoti, R.string.tool_a11y_notification_trigger_delete_desc));
        list.add(new ToolInfo("a11y_trigger_list", R.string.tool_a11y_trigger_list_label, catNoti, R.string.tool_a11y_trigger_list_desc));
        list.add(new ToolInfo("a11y_trigger_save", R.string.tool_a11y_trigger_save_label, catNoti, R.string.tool_a11y_trigger_save_desc));
        list.add(new ToolInfo("a11y_trigger_delete", R.string.tool_a11y_trigger_delete_label, catNoti, R.string.tool_a11y_trigger_delete_desc));
        list.add(new ToolInfo("a11y_notification_action", R.string.tool_a11y_notification_action_label, catNoti, R.string.tool_a11y_notification_action_desc));
        list.add(new ToolInfo("a11y_cancel_notification", R.string.tool_a11y_cancel_notification_label, catNoti, R.string.tool_a11y_cancel_notification_desc));
        list.add(new ToolInfo("a11y_notify", R.string.tool_a11y_notify_label, catNoti, R.string.tool_a11y_notify_desc));
        list.add(new ToolInfo("a11y_toast", R.string.tool_a11y_toast_label, catNoti, R.string.tool_a11y_toast_desc));
        list.add(new ToolInfo("a11y_result_sheet", R.string.tool_a11y_result_sheet_label, catNoti, R.string.tool_a11y_result_sheet_desc));
        list.add(new ToolInfo("a11y_dialog_confirm", R.string.tool_a11y_dialog_confirm_label, catNoti, R.string.tool_a11y_dialog_confirm_desc));
        list.add(new ToolInfo("a11y_dialog_input", R.string.tool_a11y_dialog_input_label, catNoti, R.string.tool_a11y_dialog_input_desc));
        list.add(new ToolInfo("a11y_dialog_choice", R.string.tool_a11y_dialog_choice_label, catNoti, R.string.tool_a11y_dialog_choice_desc));
        list.add(new ToolInfo("a11y_dialog_datetime", R.string.tool_a11y_dialog_datetime_label, catNoti, R.string.tool_a11y_dialog_datetime_desc));
        list.add(new ToolInfo("a11y_dialog_web", R.string.tool_a11y_dialog_web_label, catNoti, R.string.tool_a11y_dialog_web_desc));
        list.add(new ToolInfo("a11y_clipboard_get", R.string.tool_a11y_clipboard_get_label, catNoti, R.string.tool_a11y_clipboard_get_desc));
        list.add(new ToolInfo("a11y_clipboard_set", R.string.tool_a11y_clipboard_set_label, catNoti, R.string.tool_a11y_clipboard_set_desc));

        // 4. 예약 자동화 (5개)
        int catSched = R.string.cat_schedule;
        list.add(new ToolInfo("a11y_schedule_list", R.string.tool_a11y_schedule_list_label, catSched, R.string.tool_a11y_schedule_list_desc));
        list.add(new ToolInfo("a11y_schedule_create", R.string.tool_a11y_schedule_create_label, catSched, R.string.tool_a11y_schedule_create_desc));
        list.add(new ToolInfo("a11y_schedule_update", R.string.tool_a11y_schedule_update_label, catSched, R.string.tool_a11y_schedule_update_desc));
        list.add(new ToolInfo("a11y_schedule_delete", R.string.tool_a11y_schedule_delete_label, catSched, R.string.tool_a11y_schedule_delete_desc));
        list.add(new ToolInfo("a11y_schedule_run_now", R.string.tool_a11y_schedule_run_now_label, catSched, R.string.tool_a11y_schedule_run_now_desc));

        // 4-2. 자동화 · 스크립트 (7개)
        int catAutoScript = R.string.cat_auto_script;
        list.add(new ToolInfo("a11y_script_api", R.string.tool_a11y_script_api_label, catAutoScript, R.string.tool_a11y_script_api_desc));
        list.add(new ToolInfo("a11y_script_run", R.string.tool_a11y_script_run_label, catAutoScript, R.string.tool_a11y_script_run_desc));
        list.add(new ToolInfo("a11y_automation_list", R.string.tool_a11y_automation_list_label, catAutoScript, R.string.tool_a11y_automation_list_desc));
        list.add(new ToolInfo("a11y_automation_save", R.string.tool_a11y_automation_save_label, catAutoScript, R.string.tool_a11y_automation_save_desc));
        list.add(new ToolInfo("a11y_automation_delete", R.string.tool_a11y_automation_delete_label, catAutoScript, R.string.tool_a11y_automation_delete_desc));
        list.add(new ToolInfo("a11y_automation_run", R.string.tool_a11y_automation_run_label, catAutoScript, R.string.tool_a11y_automation_run_desc));
        list.add(new ToolInfo("a11y_automation_stop", R.string.tool_a11y_automation_stop_label, catAutoScript, R.string.tool_a11y_automation_stop_desc));
        list.add(new ToolInfo("a11y_ai_traces", R.string.tool_a11y_ai_traces_label, catAutoScript, R.string.tool_a11y_ai_traces_desc));

        // 5. 기기 제어 · 알람 · 센서 (12개)
        int catDev = R.string.cat_device_alarm_sensor;
        list.add(new ToolInfo("a11y_device_status", R.string.tool_a11y_device_status_label, catDev, R.string.tool_a11y_device_status_desc));
        list.add(new ToolInfo("a11y_self_update", R.string.tool_a11y_self_update_label, catDev, R.string.tool_a11y_self_update_desc));
        list.add(new ToolInfo("a11y_wake_screen", R.string.tool_a11y_wake_screen_label, catDev, R.string.tool_a11y_wake_screen_desc));
        list.add(new ToolInfo("a11y_set_volume", R.string.tool_a11y_set_volume_label, catDev, R.string.tool_a11y_set_volume_desc));
        list.add(new ToolInfo("a11y_set_brightness", R.string.tool_a11y_set_brightness_label, catDev, R.string.tool_a11y_set_brightness_desc));
        list.add(new ToolInfo("a11y_set_screen_timeout", R.string.tool_a11y_set_screen_timeout_label, catDev, R.string.tool_a11y_set_screen_timeout_desc));
        list.add(new ToolInfo("a11y_set_rotation", R.string.tool_a11y_set_rotation_label, catDev, R.string.tool_a11y_set_rotation_desc));
        list.add(new ToolInfo("a11y_flashlight", R.string.tool_a11y_flashlight_label, catDev, R.string.tool_a11y_flashlight_desc));
        list.add(new ToolInfo("a11y_vibrate", R.string.tool_a11y_vibrate_label, catDev, R.string.tool_a11y_vibrate_desc));
        list.add(new ToolInfo("a11y_set_alarm", R.string.tool_a11y_set_alarm_label, catDev, R.string.tool_a11y_set_alarm_desc));
        list.add(new ToolInfo("a11y_set_timer", R.string.tool_a11y_set_timer_label, catDev, R.string.tool_a11y_set_timer_desc));
        list.add(new ToolInfo("a11y_power_save", R.string.tool_a11y_power_save_label, catDev, R.string.tool_a11y_power_save_desc));
        list.add(new ToolInfo("a11y_sensors", R.string.tool_a11y_sensors_label, catDev, R.string.tool_a11y_sensors_desc));

        // 6. 네트워크 · 연결 (10개)
        int catNet = R.string.cat_network_conn;
        list.add(new ToolInfo("a11y_wifi_info", R.string.tool_a11y_wifi_info_label, catNet, R.string.tool_a11y_wifi_info_desc));
        list.add(new ToolInfo("a11y_wol", R.string.tool_a11y_wol_label, catNet, R.string.tool_a11y_wol_desc));
        list.add(new ToolInfo("a11y_ping", R.string.tool_a11y_ping_label, catNet, R.string.tool_a11y_ping_desc));
        list.add(new ToolInfo("a11y_http_request", R.string.tool_a11y_http_request_label, catNet, R.string.tool_a11y_http_request_desc));
        list.add(new ToolInfo("a11y_set_connectivity", R.string.tool_a11y_set_connectivity_label, catNet, R.string.tool_a11y_set_connectivity_desc));
        list.add(new ToolInfo("a11y_wifi_connect", R.string.tool_a11y_wifi_connect_label, catNet, R.string.tool_a11y_wifi_connect_desc));
        list.add(new ToolInfo("a11y_tethering", R.string.tool_a11y_tethering_label, catNet, R.string.tool_a11y_tethering_desc));
        list.add(new ToolInfo("a11y_data_usage", R.string.tool_a11y_data_usage_label, catNet, R.string.tool_a11y_data_usage_desc));
        list.add(new ToolInfo("a11y_bluetooth_devices", R.string.tool_a11y_bluetooth_devices_label, catNet, R.string.tool_a11y_bluetooth_devices_desc));
        list.add(new ToolInfo("a11y_bluetooth_action", R.string.tool_a11y_bluetooth_action_label, catNet, R.string.tool_a11y_bluetooth_action_desc));

        // 7. 미디어 · 카메라 · QR/OCR (9개)
        int catMedia = R.string.cat_media_cam_qr;
        list.add(new ToolInfo("a11y_media_control", R.string.tool_a11y_media_control_label, catMedia, R.string.tool_a11y_media_control_desc));
        list.add(new ToolInfo("a11y_play_sound", R.string.tool_a11y_play_sound_label, catMedia, R.string.tool_a11y_play_sound_desc));
        list.add(new ToolInfo("a11y_speak", R.string.tool_a11y_speak_label, catMedia, R.string.tool_a11y_speak_desc));
        list.add(new ToolInfo("a11y_generate_qr", R.string.tool_a11y_generate_qr_label, catMedia, R.string.tool_a11y_generate_qr_desc));
        list.add(new ToolInfo("a11y_ocr", R.string.tool_a11y_ocr_label, catMedia, R.string.tool_a11y_ocr_desc));
        list.add(new ToolInfo("a11y_local_llm", R.string.tool_a11y_local_llm_label, catMedia, R.string.tool_a11y_local_llm_desc));
        list.add(new ToolInfo("a11y_media_tags", R.string.tool_a11y_media_tags_label, catMedia, R.string.tool_a11y_media_tags_desc));
        list.add(new ToolInfo("a11y_take_photo", R.string.tool_a11y_take_photo_label, catMedia, R.string.tool_a11y_take_photo_desc));
        list.add(new ToolInfo("a11y_record_video", R.string.tool_a11y_record_video_label, catMedia, R.string.tool_a11y_record_video_desc));
        list.add(new ToolInfo("a11y_record_audio", R.string.tool_a11y_record_audio_label, catMedia, R.string.tool_a11y_record_audio_desc));

        // 8. 전화 · 문자 (9개)
        int catTel = R.string.cat_phone_sms;
        list.add(new ToolInfo("a11y_get_sms", R.string.tool_a11y_get_sms_label, catTel, R.string.tool_a11y_get_sms_desc));
        list.add(new ToolInfo("a11y_get_mms_attachment", R.string.tool_a11y_get_mms_attachment_label, catTel, R.string.tool_a11y_get_mms_attachment_desc));
        list.add(new ToolInfo("a11y_send_sms", R.string.tool_a11y_send_sms_label, catTel, R.string.tool_a11y_send_sms_desc));
        list.add(new ToolInfo("a11y_get_call_log", R.string.tool_a11y_get_call_log_label, catTel, R.string.tool_a11y_get_call_log_desc));
        list.add(new ToolInfo("a11y_call", R.string.tool_a11y_call_label, catTel, R.string.tool_a11y_call_desc));
        list.add(new ToolInfo("a11y_answer_call", R.string.tool_a11y_answer_call_label, catTel, R.string.tool_a11y_answer_call_desc));
        list.add(new ToolInfo("a11y_end_call", R.string.tool_a11y_end_call_label, catTel, R.string.tool_a11y_end_call_desc));
        list.add(new ToolInfo("a11y_call_state", R.string.tool_a11y_call_state_label, catTel, R.string.tool_a11y_call_state_desc));
        list.add(new ToolInfo("a11y_audio_route", R.string.tool_a11y_audio_route_label, catTel, R.string.tool_a11y_audio_route_desc));

        // 9. 개인정보 (위치 · 연락처 · 캘린더) (10개)
        int catPriv = R.string.cat_privacy;
        list.add(new ToolInfo("a11y_get_location", R.string.tool_a11y_get_location_label, catPriv, R.string.tool_a11y_get_location_desc));
        list.add(new ToolInfo("a11y_geocode", R.string.tool_a11y_geocode_label, catPriv, R.string.tool_a11y_geocode_desc));
        list.add(new ToolInfo("a11y_search_contacts", R.string.tool_a11y_search_contacts_label, catPriv, R.string.tool_a11y_search_contacts_desc));
        list.add(new ToolInfo("a11y_add_contact", R.string.tool_a11y_add_contact_label, catPriv, R.string.tool_a11y_add_contact_desc));
        list.add(new ToolInfo("a11y_update_contact", R.string.tool_a11y_update_contact_label, catPriv, R.string.tool_a11y_update_contact_desc));
        list.add(new ToolInfo("a11y_delete_contact", R.string.tool_a11y_delete_contact_label, catPriv, R.string.tool_a11y_delete_contact_desc));
        list.add(new ToolInfo("a11y_calendar_events", R.string.tool_a11y_calendar_events_label, catPriv, R.string.tool_a11y_calendar_events_desc));
        list.add(new ToolInfo("a11y_calendar_add", R.string.tool_a11y_calendar_add_label, catPriv, R.string.tool_a11y_calendar_add_desc));
        list.add(new ToolInfo("a11y_calendar_update", R.string.tool_a11y_calendar_update_label, catPriv, R.string.tool_a11y_calendar_update_desc));
        list.add(new ToolInfo("a11y_calendar_delete", R.string.tool_a11y_calendar_delete_label, catPriv, R.string.tool_a11y_calendar_delete_desc));

        // 10. 파일 · 시스템 · 디버깅 (10개)
        int catSys = R.string.cat_file_sys_debug;
        list.add(new ToolInfo("a11y_file_list", R.string.tool_a11y_file_list_label, catSys, R.string.tool_a11y_file_list_desc));
        list.add(new ToolInfo("a11y_file_read", R.string.tool_a11y_file_read_label, catSys, R.string.tool_a11y_file_read_desc));
        list.add(new ToolInfo("a11y_file_write", R.string.tool_a11y_file_write_label, catSys, R.string.tool_a11y_file_write_desc));
        list.add(new ToolInfo("a11y_file_manage", R.string.tool_a11y_file_manage_label, catSys, R.string.tool_a11y_file_manage_desc));
        list.add(new ToolInfo("a11y_file_info", R.string.tool_a11y_file_info_label, catSys, R.string.tool_a11y_file_info_desc));
        list.add(new ToolInfo("a11y_zip", R.string.tool_a11y_zip_label, catSys, R.string.tool_a11y_zip_desc));
        list.add(new ToolInfo("a11y_send_broadcast", R.string.tool_a11y_send_broadcast_label, catSys, R.string.tool_a11y_send_broadcast_desc));
        list.add(new ToolInfo("shizuku_exec", R.string.tool_shizuku_exec_label, catSys, R.string.tool_shizuku_exec_desc));
        list.add(new ToolInfo("a11y_shizuku_control", R.string.tool_a11y_shizuku_control_label, catSys, R.string.tool_a11y_shizuku_control_desc));
        list.add(new ToolInfo("a11y_logcat", R.string.tool_a11y_logcat_label, catSys, R.string.tool_a11y_logcat_desc));
        list.add(new ToolInfo("a11y_vault_list", R.string.tool_a11y_vault_list_label, catSys, R.string.tool_a11y_vault_list_desc));
        list.add(new ToolInfo("a11y_vault_prompt", R.string.tool_a11y_vault_prompt_label, catSys, R.string.tool_a11y_vault_prompt_desc));
        list.add(new ToolInfo("a11y_vault_fill", R.string.tool_a11y_vault_fill_label, catSys, R.string.tool_a11y_vault_fill_desc));
        list.add(new ToolInfo("a11y_vault_delete", R.string.tool_a11y_vault_delete_label, catSys, R.string.tool_a11y_vault_delete_desc));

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

    public static final String KEY_GATEWAY_MODE = "mcp_gateway_mode";
    public static final String KEY_PHONE_USE_FAST_MODE = "mcp_phone_use_fast_mode";

    private static final Set<String> PHONE_USE_FAST_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_dump",
            "a11y_screenshot",
            "a11y_click_node",
            "a11y_tap",
            "a11y_long_press",
            "a11y_swipe",
            "a11y_scroll",
            "a11y_scroll_to",
            "a11y_set_text",
            "a11y_wait_for_node",
            "a11y_global_action",
            "a11y_batch",
            "a11y_launch_app",
            "a11y_open_url",
            "a11y_list_apps",
            "a11y_get_notifications",
            "a11y_clipboard_get",
            "a11y_clipboard_set",
            "a11y_webview",
            "a11y_guide_user",
            "a11y_dialog_confirm",
            "a11y_dialog_choice",
            "a11y_dialog_input",
            "a11y_handover",
            "a11y_return_to",
            "a11y_set_tool_mode"
    ));

    public static boolean isPhoneUseFastModeActive(Context ctx) {
        return ctx != null && isPhoneUseFastModeEnabled(ctx);
    }

    public static boolean isPhoneUseFastModeEnabled(Context ctx) {
        if (ctx == null) return false;
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_PHONE_USE_FAST_MODE, false);
    }

    public static void setPhoneUseFastModeEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PHONE_USE_FAST_MODE, enabled).apply();
    }

    public static boolean isPhoneUseFastTool(String toolName) {
        return toolName != null && PHONE_USE_FAST_TOOLS.contains(toolName);
    }

    public static int getPhoneUseFastToolCount(Context ctx) {
        int count = 0;
        for (ToolInfo t : getAllTools(ctx)) {
            if (PHONE_USE_FAST_TOOLS.contains(t.name)) {
                count++;
            }
        }
        return count;
    }

    public static boolean isGatewayModeEnabled(Context ctx) {
        if (ctx == null) return false;
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_GATEWAY_MODE, false);
    }

    public static void setGatewayModeEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_GATEWAY_MODE, enabled).apply();
    }

    public static String getEffectiveToolMode(Context ctx) {
        if (ctx == null) return "full";
        if (isGatewayModeEnabled(ctx)) return "gateway";
        if (isPhoneUseFastModeActive(ctx)) return "fast";
        if (isLiteFlavor(ctx) || !ShizukuBridge.hasPermission()) return "lite";
        return "full";
    }

    public static int getExposedToolCount(Context ctx) {
        if (ctx == null) return 0;
        if (isGatewayModeEnabled(ctx)) return 3;
        int count = 0;
        for (ToolInfo t : getAllTools(ctx)) {
            if (isToolEnabled(ctx, t.name)) {
                count++;
            }
        }
        return count;
    }

    public static boolean isToolEnabled(Context ctx, String toolName) {
        if ("a11y_catalog".equals(toolName) || "a11y_read".equals(toolName) || "a11y_action".equals(toolName)) {
            return true;
        }
        if (ctx == null || toolName == null || toolName.isEmpty()) return true;
        if (!isToolSupported(ctx, toolName)) return false;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (isPhoneUseFastModeActive(ctx) && !PHONE_USE_FAST_TOOLS.contains(toolName)) {
            return false;
        }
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
            if (t.categoryRes == categoryRes) {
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
