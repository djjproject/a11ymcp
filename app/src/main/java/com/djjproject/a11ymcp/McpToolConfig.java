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
            "a11y_power_save",
            "a11y_logcat",
            "a11y_record_video"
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
        public final String label;
        public final String category;

        public ToolInfo(String name, String label, String category) {
            this.name = name;
            this.label = label;
            this.category = category;
        }
    }

    private static final List<ToolInfo> ALL_TOOLS;
    static {
        List<ToolInfo> list = new ArrayList<>();
        // 1. UI 조작 · 앱 실행
        String catUi = "UI 조작 · 앱 실행";
        list.add(new ToolInfo("a11y_dump", "UI 트리 덤프", catUi));
        list.add(new ToolInfo("a11y_tap", "좌표 탭", catUi));
        list.add(new ToolInfo("a11y_double_tap", "더블 탭 (빠른 2회 탭)", catUi));
        list.add(new ToolInfo("a11y_multi_tap", "연타 탭 (같은 좌표 연속 N회 탭)", catUi));
        list.add(new ToolInfo("a11y_tap_sequence", "연속 좌표 탭 (여러 좌표 순차 클릭)", catUi));
        list.add(new ToolInfo("a11y_long_press", "길게 누르기 (롱클릭)", catUi));
        list.add(new ToolInfo("a11y_swipe", "스와이프", catUi));
        list.add(new ToolInfo("a11y_pinch_zoom", "2손가락 핀치 줌 (확대/축소)", catUi));
        list.add(new ToolInfo("a11y_click_node", "노드 클릭", catUi));
        list.add(new ToolInfo("a11y_set_text", "텍스트 입력", catUi));
        list.add(new ToolInfo("a11y_wait_for_node", "노드 출현 대기", catUi));
        list.add(new ToolInfo("a11y_scroll_to", "노드까지 자동 스크롤", catUi));
        list.add(new ToolInfo("a11y_global_action", "글로벌 키 (뒤로·홈·엔터·잠금)", catUi));
        list.add(new ToolInfo("a11y_launch_app", "앱 실행", catUi));
        list.add(new ToolInfo("a11y_virtual_display_visibility", "가상 디스플레이 창 표시/숨김", catUi));
        list.add(new ToolInfo("a11y_virtual_display_close", "가상 디스플레이 닫기/종료", catUi));
        list.add(new ToolInfo("a11y_force_stop_app", "앱 강제 종료", catUi));
        list.add(new ToolInfo("a11y_list_apps", "설치된 앱 검색", catUi));
        list.add(new ToolInfo("a11y_app_usage", "앱 사용 시간 통계 조회", catUi));
        list.add(new ToolInfo("a11y_open_url", "URL / 딥링크 열기", catUi));
        list.add(new ToolInfo("a11y_inspect_deeplinks", "딥링크·인텐트 URI 추출", catUi));
        list.add(new ToolInfo("a11y_share_text", "타 앱으로 텍스트 공유", catUi));
        list.add(new ToolInfo("a11y_screenshot", "스크린샷 캡처", catUi));
        list.add(new ToolInfo("a11y_release", "화면 제어권(Lease) 즉시 반납", catUi));
        list.add(new ToolInfo("a11y_batch", "다단계 UI 액션 일괄 실행", catUi));
        list.add(new ToolInfo("a11y_read_list", "스크롤 목록 자동 수집", catUi));

        // 예약 자동화 작업
        String catSched = "예약 자동화";
        list.add(new ToolInfo("a11y_schedule_list", "예약 작업 목록 조회", catSched));
        list.add(new ToolInfo("a11y_schedule_create", "예약 작업 생성 (로컬 배치 / Webhook)", catSched));
        list.add(new ToolInfo("a11y_schedule_update", "예약 작업 수정 / ON·OFF", catSched));
        list.add(new ToolInfo("a11y_schedule_delete", "예약 작업 삭제", catSched));
        list.add(new ToolInfo("a11y_schedule_run_now", "예약 작업 즉시 실행", catSched));

        // 2. 알림 · 대화상자 · 클립보드
        String catNoti = "알림 · 대화상자 · 클립보드";
        list.add(new ToolInfo("a11y_get_notifications", "활성 알림 읽기", catNoti));
        list.add(new ToolInfo("a11y_notification_action", "알림 버튼 클릭 / 인라인 답장", catNoti));
        list.add(new ToolInfo("a11y_cancel_notification", "알림 지우기", catNoti));
        list.add(new ToolInfo("a11y_dialog_confirm", "사용자 확인 팝업 (예/아니오)", catNoti));
        list.add(new ToolInfo("a11y_dialog_input", "사용자 텍스트 입력 팝업", catNoti));
        list.add(new ToolInfo("a11y_dialog_choice", "사용자 선택 목록 팝업", catNoti));
        list.add(new ToolInfo("a11y_clipboard_get", "클립보드 읽기", catNoti));
        list.add(new ToolInfo("a11y_clipboard_set", "클립보드 쓰기", catNoti));
        list.add(new ToolInfo("a11y_toast", "토스트 메시지 표시", catNoti));
        list.add(new ToolInfo("a11y_notify", "로컬 상태바 알림 발송", catNoti));

        // 3. 기기 제어 · 미디어 · 알람
        String catDev = "기기 제어 · 미디어 · 알람";
        list.add(new ToolInfo("a11y_device_status", "기기 상태 조회", catDev));
        list.add(new ToolInfo("a11y_wake_screen", "꺼진 화면 깨우기", catDev));
        list.add(new ToolInfo("a11y_set_volume", "볼륨 / 벨소리 모드 제어", catDev));
        list.add(new ToolInfo("a11y_set_brightness", "화면 밝기 제어", catDev));
        list.add(new ToolInfo("a11y_set_screen_timeout", "화면 꺼짐 시간 설정", catDev));
        list.add(new ToolInfo("a11y_power_save", "절전 모드 ON/OFF", catDev));
        list.add(new ToolInfo("a11y_set_rotation", "화면 회전/고정 제어", catDev));
        list.add(new ToolInfo("a11y_flashlight", "손전등 (플래시) ON/OFF", catDev));
        list.add(new ToolInfo("a11y_set_connectivity", "Wi-Fi·블루투스·NFC·데이터·DND 제어", catDev));
        list.add(new ToolInfo("a11y_wifi_info", "Wi-Fi 연결 정보 / 주변 스캔", catDev));
        list.add(new ToolInfo("a11y_wifi_connect", "Wi-Fi 연결·저장목록·삭제", catDev));
        list.add(new ToolInfo("a11y_bluetooth_devices", "블루투스 기기 조회 / 주변 스캔", catDev));
        list.add(new ToolInfo("a11y_bluetooth_action", "블루투스 페어링·연결·해제", catDev));
        list.add(new ToolInfo("a11y_media_control", "미디어 재생 제어 (재생/다음곡)", catDev));
        list.add(new ToolInfo("a11y_play_sound", "알림음/벨소리/오디오 재생", catDev));
        list.add(new ToolInfo("a11y_record_audio", "음성 녹음 시작/중지", catDev));
        list.add(new ToolInfo("a11y_take_photo", "카메라 사진 촬영", catDev));
        list.add(new ToolInfo("a11y_sensors", "센서 조회 (만보기·조도·근접)", catDev));
        list.add(new ToolInfo("a11y_set_alarm", "알람 설정", catDev));
        list.add(new ToolInfo("a11y_set_timer", "타이머 설정", catDev));
        list.add(new ToolInfo("a11y_vibrate", "진동 울리기", catDev));
        list.add(new ToolInfo("a11y_speak", "TTS 음성 읽기", catDev));

        // 4. 개인정보 · 통신 · 파일 · 고급
        String catPriv = "개인정보 · 통신 · 파일 · 고급";
        list.add(new ToolInfo("a11y_get_location", "현재 위치(GPS) 조회", catPriv));
        list.add(new ToolInfo("a11y_geocode", "주소 ↔ GPS 좌표 변환", catPriv));
        list.add(new ToolInfo("a11y_search_contacts", "연락처 검색", catPriv));
        list.add(new ToolInfo("a11y_add_contact", "연락처 추가", catPriv));
        list.add(new ToolInfo("a11y_update_contact", "연락처 수정", catPriv));
        list.add(new ToolInfo("a11y_delete_contact", "연락처 삭제", catPriv));
        list.add(new ToolInfo("a11y_calendar_events", "캘린더 일정 조회", catPriv));
        list.add(new ToolInfo("a11y_calendar_add", "캘린더 일정 추가", catPriv));
        list.add(new ToolInfo("a11y_calendar_update", "캘린더 일정 수정", catPriv));
        list.add(new ToolInfo("a11y_calendar_delete", "캘린더 일정 삭제", catPriv));
        list.add(new ToolInfo("a11y_get_sms", "SMS·LMS·MMS 문자 읽기", catPriv));
        list.add(new ToolInfo("a11y_get_mms_attachment", "MMS 첨부파일(이미지·파일) 읽기", catPriv));
        list.add(new ToolInfo("a11y_send_sms", "SMS 문자 발송", catPriv));
        list.add(new ToolInfo("a11y_get_call_log", "통화 기록 읽기", catPriv));
        list.add(new ToolInfo("a11y_call", "전화 걸기", catPriv));
        list.add(new ToolInfo("a11y_end_call", "통화 종료", catPriv));
        list.add(new ToolInfo("a11y_file_list", "파일 목록 조회", catPriv));
        list.add(new ToolInfo("a11y_file_read", "파일 텍스트 읽기", catPriv));
        list.add(new ToolInfo("a11y_file_write", "파일 텍스트 쓰기", catPriv));
        list.add(new ToolInfo("a11y_file_manage", "파일 삭제·이동·복사 / 저장공간", catPriv));
        list.add(new ToolInfo("a11y_send_broadcast", "브로드캐스트 인텐트 전송", catPriv));
        list.add(new ToolInfo("shizuku_exec", "Shizuku 쉘 명령 실행", catPriv));
        list.add(new ToolInfo("a11y_shizuku_control", "Shizuku 시작 · 중지 · 상태 확인", catPriv));
        list.add(new ToolInfo("a11y_logcat", "Android logcat 원격 조회", catPriv));

        String catNetFile = "네트워크 · 파일 · 앱 정보";
        list.add(new ToolInfo("a11y_wol", "Wake-on-LAN 매직 패킷 전송", catNetFile));
        list.add(new ToolInfo("a11y_ping", "호스트/IP 핑 및 지연시간 측정", catNetFile));
        list.add(new ToolInfo("a11y_http_request", "단말 네트워크 HTTP/HTTPS 요청", catNetFile));
        list.add(new ToolInfo("a11y_zip", "ZIP 압축 · 해제 · 목록 조회", catNetFile));
        list.add(new ToolInfo("a11y_file_info", "파일 정보 · SHA-256 · Base64 읽기", catNetFile));
        list.add(new ToolInfo("a11y_app_info", "앱 패키지 상세 정보 조회", catNetFile));

        String catVisMedia = "비전 · QR · 미디어 · 확장 팝업";
        list.add(new ToolInfo("a11y_generate_qr", "QR 코드 PNG 생성", catVisMedia));
        list.add(new ToolInfo("a11y_ocr", "조건부 온디바이스 OCR 텍스트 추출", catVisMedia));
        list.add(new ToolInfo("a11y_media_tags", "사진 EXIF · 미디어 태그 조회", catVisMedia));
        list.add(new ToolInfo("a11y_record_video", "카메라 동영상 녹화 시작/중지", catVisMedia));
        list.add(new ToolInfo("a11y_dialog_datetime", "날짜/시간 선택 팝업", catVisMedia));
        list.add(new ToolInfo("a11y_dialog_web", "인앱 WebView 리포트/웹 팝업", catVisMedia));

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

    public static Map<String, List<ToolInfo>> getToolsByCategory() {
        return getToolsByCategory(null);
    }

    public static Map<String, List<ToolInfo>> getToolsByCategory(Context ctx) {
        Map<String, List<ToolInfo>> map = new LinkedHashMap<>();
        for (ToolInfo t : getAllTools(ctx)) {
            List<ToolInfo> grp = map.get(t.category);
            if (grp == null) {
                grp = new ArrayList<>();
                map.put(t.category, grp);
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

    public static void setCategoryEnabled(Context ctx, String category, boolean enabled) {
        if (ctx == null || category == null) return;
        SharedPreferences.Editor ed = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit();
        for (ToolInfo t : getAllTools(ctx)) {
            if (category.equals(t.category)) {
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
