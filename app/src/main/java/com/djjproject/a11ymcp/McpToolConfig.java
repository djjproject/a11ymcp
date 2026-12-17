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
        public final String label;
        public final String category;
        public final String description;

        public ToolInfo(String name, String label, String category, String description) {
            this.name = name;
            this.label = label;
            this.category = category;
            this.description = description;
        }
    }

    private static final List<ToolInfo> ALL_TOOLS;
    static {
        List<ToolInfo> list = new ArrayList<>();
        // 1. 화면 · UI 조작 (17개)
        String catUi = "화면 · UI 조작";
        list.add(new ToolInfo("a11y_dump", "UI 트리 덤프", catUi, "현재 화면의 버튼·텍스트 구조를 읽어 AI가 화면을 파악합니다."));
        list.add(new ToolInfo("a11y_screenshot", "스크린샷 캡처", catUi, "현재 화면 이미지를 캡처해 좌표 그리드·크롭과 함께 반환합니다."));
        list.add(new ToolInfo("a11y_read_list", "스크롤 목록 자동 수집", catUi, "긴 목록을 자동 스크롤하며 중복 없는 항목 데이터를 수집합니다."));
        list.add(new ToolInfo("a11y_tap", "좌표 탭", catUi, "지정한 화면 좌표(x, y)를 1회 터치합니다."));
        list.add(new ToolInfo("a11y_double_tap", "더블 탭 (빠른 2회 탭)", catUi, "지정한 좌표를 짧은 간격으로 빠르게 두 번 탭합니다."));
        list.add(new ToolInfo("a11y_multi_tap", "연타 탭 (같은 좌표 연속 N회 탭)", catUi, "같은 좌표를 지정한 횟수만큼 연속으로 빠르게 탭합니다."));
        list.add(new ToolInfo("a11y_tap_sequence", "연속 좌표 탭 (여러 좌표 순차 클릭)", catUi, "여러 좌표를 지정한 순서·간격대로 한 번에 탭합니다."));
        list.add(new ToolInfo("a11y_long_press", "길게 누르기 (롱클릭)", catUi, "지정한 좌표를 길게 눌러 컨텍스트 메뉴 등을 엽니다."));
        list.add(new ToolInfo("a11y_swipe", "스와이프", catUi, "시작 좌표에서 끝 좌표로 화면을 드래그·스크롤합니다."));
        list.add(new ToolInfo("a11y_pinch_zoom", "2손가락 핀치 줌 (확대/축소)", catUi, "두 손가락 제스처로 지도·사진 등을 확대하거나 축소합니다."));
        list.add(new ToolInfo("a11y_click_node", "노드 클릭", catUi, "node_id나 텍스트·ID로 UI 요소를 찾아 직접 클릭합니다."));
        list.add(new ToolInfo("a11y_set_text", "텍스트 입력", catUi, "입력창에 문자열을 입력하고 필요 시 엔터 전송까지 수행합니다."));
        list.add(new ToolInfo("a11y_wait_for_node", "노드 출현 대기", catUi, "원하는 UI 요소가 화면에 나타날 때까지 대기합니다."));
        list.add(new ToolInfo("a11y_scroll_to", "노드까지 자동 스크롤", catUi, "목표 요소가 보일 때까지 화면을 반복 스크롤해 찾습니다."));
        list.add(new ToolInfo("a11y_global_action", "글로벌 키 (뒤로·홈·엔터·잠금)", catUi, "뒤로가기, 홈, 최근 앱, 알림창, 화면 잠금 등을 실행합니다."));
        list.add(new ToolInfo("a11y_batch", "다단계 UI 액션 일괄 실행", catUi, "여러 UI 동작을 한 번의 요청으로 순차 실행해 왕복을 줄입니다."));
        list.add(new ToolInfo("a11y_release", "화면 제어권(Lease) 즉시 반납", catUi, "점유 중인 화면 제어 락과 엣지라이팅을 즉시 해제합니다."));

        // 2. 앱 · 가상 디스플레이 (10개)
        String catApp = "앱 · 가상 디스플레이";
        list.add(new ToolInfo("a11y_launch_app", "앱 실행", catApp, "패키지명으로 앱을 실행하고 진입 여부를 확인합니다."));
        list.add(new ToolInfo("a11y_open_url", "URL / 딥링크 열기", catApp, "웹 URL 또는 앱 딥링크 스킴을 지정 디스플레이에서 엽니다."));
        list.add(new ToolInfo("a11y_list_apps", "설치된 앱 검색", catApp, "기기에 설치된 앱 이름과 패키지명 목록을 검색합니다."));
        list.add(new ToolInfo("a11y_app_info", "앱 패키지 상세 정보 조회", catApp, "설치된 앱의 버전, SDK, 설치일, 부여 권한을 조회합니다."));
        list.add(new ToolInfo("a11y_share_text", "타 앱으로 텍스트 공유", catApp, "Android 공유 시트(ACTION_SEND)로 텍스트를 전달합니다."));
        list.add(new ToolInfo("a11y_virtual_display_visibility", "가상 디스플레이 창 표시/숨김", catApp, "가상 디스플레이 앱을 유지한 채 PiP 창과 알약 모드를 전환합니다."));
        list.add(new ToolInfo("a11y_virtual_display_close", "가상 디스플레이 닫기/종료", catApp, "실행 중인 가상 디스플레이와 PiP/헤드리스 세션을 종료합니다."));
        list.add(new ToolInfo("a11y_force_stop_app", "앱 강제 종료", catApp, "Shizuku/WADB 권한으로 지정한 앱 프로세스를 강제 종료합니다."));
        list.add(new ToolInfo("a11y_app_usage", "앱 사용 시간 통계 조회", catApp, "일/주간 단위 앱별 화면 사용 시간 통계를 조회합니다."));
        list.add(new ToolInfo("a11y_inspect_deeplinks", "딥링크·인텐트 URI 추출", catApp, "설치된 앱이 지원하는 딥링크·스킴 정보를 분석합니다."));

        // 3. 알림 · 팝업 · 클립보드 (12개)
        String catNoti = "알림 · 팝업 · 클립보드";
        list.add(new ToolInfo("a11y_get_notifications", "활성 알림 읽기", catNoti, "상태바에 표시 중인 알림 제목·본문·패키지를 읽어옵니다."));
        list.add(new ToolInfo("a11y_notification_action", "알림 버튼 클릭 / 인라인 답장", catNoti, "알림의 액션 버튼을 누르거나 인라인 답장을 전송합니다."));
        list.add(new ToolInfo("a11y_cancel_notification", "알림 지우기", catNoti, "지정한 키의 상태바 알림을 닫아 제거합니다."));
        list.add(new ToolInfo("a11y_notify", "로컬 상태바 알림 발송", catNoti, "AI가 사용자에게 전달할 로컬 알림을 상태바에 띄웁니다."));
        list.add(new ToolInfo("a11y_toast", "토스트 메시지 표시", catNoti, "폰 화면 하단에 짧은 안내 토스트 메시지를 띄웁니다."));
        list.add(new ToolInfo("a11y_dialog_confirm", "사용자 확인 팝업 (예/아니오)", catNoti, "화면에 예/아니오 확인 팝업을 띄워 사용자 응답을 받습니다."));
        list.add(new ToolInfo("a11y_dialog_input", "사용자 텍스트 입력 팝업", catNoti, "사용자에게 텍스트 입력을 요청하는 팝업을 표시합니다."));
        list.add(new ToolInfo("a11y_dialog_choice", "사용자 선택 목록 팝업", catNoti, "여러 선택지 중 하나를 고르게 하는 팝업을 표시합니다."));
        list.add(new ToolInfo("a11y_dialog_datetime", "날짜/시간 선택 팝업", catNoti, "사용자에게 날짜·시간 선택 팝업을 띄워 결과를 받습니다."));
        list.add(new ToolInfo("a11y_dialog_web", "인앱 WebView 리포트/웹 팝업", catNoti, "AI가 생성한 HTML 리포트나 웹 URL을 팝업으로 띄웁니다."));
        list.add(new ToolInfo("a11y_clipboard_get", "클립보드 읽기", catNoti, "기기의 현재 클립보드 텍스트를 읽어옵니다."));
        list.add(new ToolInfo("a11y_clipboard_set", "클립보드 쓰기", catNoti, "지정한 텍스트를 기기 클립보드에 복사합니다."));

        // 4. 예약 자동화 (5개)
        String catSched = "예약 자동화";
        list.add(new ToolInfo("a11y_schedule_list", "예약 작업 목록 조회", catSched, "등록된 예약·반복 자동화 작업 목록과 상태를 조회합니다."));
        list.add(new ToolInfo("a11y_schedule_create", "예약 작업 생성 (로컬 배치 / Webhook)", catSched, "지정 시각·주기로 실행할 로컬 배치 또는 Webhook 작업을 등록합니다."));
        list.add(new ToolInfo("a11y_schedule_update", "예약 작업 수정 / ON·OFF", catSched, "기존 예약 작업의 시간·동작·활성화 여부를 수정합니다."));
        list.add(new ToolInfo("a11y_schedule_delete", "예약 작업 삭제", catSched, "등록된 예약 작업을 삭제하고 예약 알람을 취소합니다."));
        list.add(new ToolInfo("a11y_schedule_run_now", "예약 작업 즉시 실행", catSched, "예약 작업을 기다리지 않고 즉시 1회 테스트 실행합니다."));

        // 4-2. 자동화 · 스크립트 (7개)
        String catAutoScript = "자동화 · 스크립트";
        list.add(new ToolInfo("a11y_script_api", "스크립트 내장 API 명세 조회", catAutoScript, "goja JavaScript 스크립트 전역 함수·변수·예제를 조회합니다."));
        list.add(new ToolInfo("a11y_script_run", "JavaScript 스크립트 즉시 실행", catAutoScript, "goja 엔진으로 조건문·반복문·call() 자동화 스크립트를 실행합니다."));
        list.add(new ToolInfo("a11y_automation_list", "자동화 루틴 목록 조회", catAutoScript, "자동화 탭에 저장된 JS 루틴 목록과 최근 실행 상태를 조회합니다."));
        list.add(new ToolInfo("a11y_automation_save", "자동화 루틴 저장 / 수정", catAutoScript, "검증된 JS 자동화 루틴을 저장해 AI 없이 단독/바로가기 실행합니다."));
        list.add(new ToolInfo("a11y_automation_delete", "자동화 루틴 삭제", catAutoScript, "저장된 자동화 루틴을 삭제합니다."));
        list.add(new ToolInfo("a11y_automation_run", "자동화 루틴 즉시 실행", catAutoScript, "저장된 자동화 루틴을 ScriptRunner로 즉시 실행하고 결과를 받습니다."));
        list.add(new ToolInfo("a11y_automation_stop", "실행 중인 자동화·스크립트 중지", catAutoScript, "현재 실행 중인 JS 스크립트/자동화 루틴을 즉시 강제 중단합니다."));

        // 5. 기기 제어 · 알람 · 센서 (12개)
        String catDev = "기기 제어 · 알람 · 센서";
        list.add(new ToolInfo("a11y_device_status", "기기 상태 조회", catDev, "배터리, 충전, 화면 잠금, 볼륨, 네트워크 상태를 조회합니다."));
        list.add(new ToolInfo("a11y_wake_screen", "꺼진 화면 깨우기", catDev, "꺼진 화면을 켜고 필요 시 비보안 잠금 화면을 해제합니다."));
        list.add(new ToolInfo("a11y_set_volume", "볼륨 / 벨소리 모드 제어", catDev, "미디어·벨소리·알람 음량과 진동/무음 모드를 변경합니다."));
        list.add(new ToolInfo("a11y_set_brightness", "화면 밝기 제어", catDev, "화면 밝기 수준 또는 자동 밝기 모드를 설정합니다."));
        list.add(new ToolInfo("a11y_set_screen_timeout", "화면 꺼짐 시간 설정", catDev, "화면 자동 꺼짐 대기 시간(초)을 설정합니다."));
        list.add(new ToolInfo("a11y_set_rotation", "화면 회전/고정 제어", catDev, "자동 회전 또는 세로·가로 화면 방향을 고정합니다."));
        list.add(new ToolInfo("a11y_flashlight", "손전등 (플래시) ON/OFF", catDev, "카메라 후면 손전등 플래시를 켜거나 끕니다."));
        list.add(new ToolInfo("a11y_vibrate", "진동 울리기", catDev, "지정한 길이(ms)만큼 기기 진동을 울립니다."));
        list.add(new ToolInfo("a11y_set_alarm", "알람 설정", catDev, "지정한 시각에 울리는 시계 앱 알람을 등록합니다."));
        list.add(new ToolInfo("a11y_set_timer", "타이머 설정", catDev, "지정한 시간(초) 뒤에 울리는 타이머를 시작합니다."));
        list.add(new ToolInfo("a11y_power_save", "절전 모드 ON/OFF", catDev, "시스템 배터리 절전 모드를 켜거나 끕니다."));
        list.add(new ToolInfo("a11y_sensors", "센서 조회 (만보기·조도·근접)", catDev, "가속도, 조도, 근접, 걸음 수 등 기기 센서 값을 읽습니다."));

        // 6. 네트워크 · 연결 (10개)
        String catNet = "네트워크 · 연결";
        list.add(new ToolInfo("a11y_wifi_info", "Wi-Fi 연결 정보 / 주변 스캔", catNet, "현재 연결된 Wi-Fi 정보와 주변 AP 목록을 조회합니다."));
        list.add(new ToolInfo("a11y_wol", "Wake-on-LAN 매직 패킷 전송", catNet, "같은 LAN의 PC/NAS를 깨우는 WOL 매직 패킷을 보냅니다."));
        list.add(new ToolInfo("a11y_ping", "호스트/IP 핑 및 지연시간 측정", catNet, "지정한 호스트/IP의 도달 여부와 응답 지연(ms)을 측정합니다."));
        list.add(new ToolInfo("a11y_http_request", "단말 네트워크 HTTP/HTTPS 요청", catNet, "폰의 네트워크(집 LAN 포함)로 HTTP 요청을 보내 응답을 받습니다."));
        list.add(new ToolInfo("a11y_set_connectivity", "Wi-Fi·블루투스·NFC·데이터·DND 제어", catNet, "무선 연결 및 방해 금지 모드를 켜거나 끕니다."));
        list.add(new ToolInfo("a11y_wifi_connect", "Wi-Fi 연결·저장목록·삭제", catNet, "Wi-Fi 네트워크 연결, 저장된 목록 조회·삭제를 수행합니다."));
        list.add(new ToolInfo("a11y_tethering", "Wi-Fi 핫스팟 상태 · ON/OFF", catNet, "Wi-Fi 핫스팟 활성 상태를 조회하거나 켜고 끕니다."));
        list.add(new ToolInfo("a11y_data_usage", "모바일·Wi-Fi 데이터 사용량 조회", catNet, "오늘·7일·이번 달 데이터 사용량과 통신사·신호 세기를 조회합니다."));
        list.add(new ToolInfo("a11y_bluetooth_devices", "블루투스 기기 조회 / 주변 스캔", catNet, "페어링된 블루투스 기기와 주변 기기를 조회합니다."));
        list.add(new ToolInfo("a11y_bluetooth_action", "블루투스 페어링·연결·해제", catNet, "블루투스 기기 페어링 또는 오디오 연결·해제를 수행합니다."));

        // 7. 미디어 · 카메라 · QR/OCR (9개)
        String catMedia = "미디어 · 카메라 · QR/OCR";
        list.add(new ToolInfo("a11y_media_control", "미디어 재생 제어 (재생/다음곡)", catMedia, "재생, 일시정지, 다음 곡, 이전 곡 미디어 키를 전송합니다."));
        list.add(new ToolInfo("a11y_play_sound", "알림음/벨소리/오디오 재생", catMedia, "지정한 오디오 파일이나 기본 알림·벨소리를 재생합니다."));
        list.add(new ToolInfo("a11y_speak", "TTS 음성 읽기", catMedia, "지정한 문장을 기기 스피커로 음성 합성(TTS) 출력합니다."));
        list.add(new ToolInfo("a11y_generate_qr", "QR 코드 PNG 생성", catMedia, "텍스트·URL을 순수 Java로 QR 코드 PNG로 생성합니다."));
        list.add(new ToolInfo("a11y_ocr", "조건부 온디바이스 OCR 텍스트 추출", catMedia, "기기에 OCR 모델이 있을 때만 이미지/화면 텍스트를 추출합니다."));
        list.add(new ToolInfo("a11y_media_tags", "사진 EXIF · 미디어 태그 조회", catMedia, "사진 EXIF 정보와 오디오·비디오 메타데이터를 읽어옵니다."));
        list.add(new ToolInfo("a11y_take_photo", "카메라 사진 촬영", catMedia, "전면·후면 카메라로 사진을 촬영해 파일로 저장합니다."));
        list.add(new ToolInfo("a11y_record_video", "카메라 동영상 녹화 시작/중지", catMedia, "전면·후면 카메라로 짧은 MP4 동영상을 녹화합니다."));
        list.add(new ToolInfo("a11y_record_audio", "음성 녹음 시작/중지", catMedia, "마이크로 주변 음성을 녹음해 파일로 저장합니다."));

        // 8. 전화 · 문자 (9개)
        String catTel = "전화 · 문자";
        list.add(new ToolInfo("a11y_get_sms", "SMS·LMS·MMS 문자 읽기", catTel, "최근 수신·발신 문자 메시지 내역을 조회합니다."));
        list.add(new ToolInfo("a11y_get_mms_attachment", "MMS 첨부파일(이미지·파일) 읽기", catTel, "MMS 메시지에 첨부된 이미지·파일 데이터를 추출합니다."));
        list.add(new ToolInfo("a11y_send_sms", "SMS 문자 발송", catTel, "지정한 번호로 SMS 문자를 실제로 발송합니다."));
        list.add(new ToolInfo("a11y_get_call_log", "통화 기록 읽기", catTel, "최근 수신·발신·부재중 통화 기록을 조회합니다."));
        list.add(new ToolInfo("a11y_call", "전화 걸기", catTel, "지정한 전화번호로 전화를 겁니다."));
        list.add(new ToolInfo("a11y_answer_call", "수신 전화 받기 / 벨소리 무음", catTel, "걸려 온 전화를 받거나 벨소리를 즉시 무음 처리합니다."));
        list.add(new ToolInfo("a11y_end_call", "통화 종료", catTel, "진행 중이거나 울리는 통화를 종료합니다."));
        list.add(new ToolInfo("a11y_call_state", "현재 통화 상태 조회", catTel, "대기·벨 울림·통화 중 상태와 오디오 모드를 확인합니다."));
        list.add(new ToolInfo("a11y_audio_route", "스피커폰 · 마이크 음소거 · 오디오 출력", catTel, "스피커폰·마이크 음소거를 제어하고 연결된 출력 기기를 봅니다."));

        // 9. 개인정보 (위치 · 연락처 · 캘린더) (10개)
        String catPriv = "개인정보 (위치 · 연락처 · 캘린더)";
        list.add(new ToolInfo("a11y_get_location", "현재 위치(GPS) 조회", catPriv, "GPS·네트워크 기반 현재 위도·경도 좌표를 조회합니다."));
        list.add(new ToolInfo("a11y_geocode", "주소 ↔ GPS 좌표 변환", catPriv, "주소를 위·경도 좌표로, 또는 좌표를 주소로 변환합니다."));
        list.add(new ToolInfo("a11y_search_contacts", "연락처 검색", catPriv, "이름 또는 전화번호로 주소록 연락처를 검색합니다."));
        list.add(new ToolInfo("a11y_add_contact", "연락처 추가", catPriv, "새 이름과 전화번호를 주소록에 저장합니다."));
        list.add(new ToolInfo("a11y_update_contact", "연락처 수정", catPriv, "기존 연락처의 이름·전화번호를 수정합니다."));
        list.add(new ToolInfo("a11y_delete_contact", "연락처 삭제", catPriv, "지정한 연락처를 주소록에서 삭제합니다."));
        list.add(new ToolInfo("a11y_calendar_events", "캘린더 일정 조회", catPriv, "기간별 캘린더 일정 목록을 읽어옵니다."));
        list.add(new ToolInfo("a11y_calendar_add", "캘린더 일정 추가", catPriv, "새 일정을 기기 캘린더에 등록합니다."));
        list.add(new ToolInfo("a11y_calendar_update", "캘린더 일정 수정", catPriv, "기존 캘린더 일정의 제목·시간·장소를 수정합니다."));
        list.add(new ToolInfo("a11y_calendar_delete", "캘린더 일정 삭제", catPriv, "지정한 캘린더 일정을 삭제합니다."));

        // 10. 파일 · 시스템 · 디버깅 (10개)
        String catSys = "파일 · 시스템 · 디버깅";
        list.add(new ToolInfo("a11y_file_list", "파일 목록 조회", catSys, "지정한 폴더의 파일 및 하위 디렉터리 목록을 조회합니다."));
        list.add(new ToolInfo("a11y_file_read", "파일 텍스트 읽기", catSys, "기기 저장소의 텍스트 파일 내용을 읽어옵니다."));
        list.add(new ToolInfo("a11y_file_write", "파일 텍스트 쓰기", catSys, "지정한 경로에 텍스트 파일을 생성하거나 내용을 씁니다."));
        list.add(new ToolInfo("a11y_file_manage", "파일 삭제·이동·복사 / 저장공간", catSys, "파일 복사·이동·삭제·폴더 생성 및 용량을 확인합니다."));
        list.add(new ToolInfo("a11y_file_info", "파일 정보 · SHA-256 · Base64 읽기", catSys, "파일 크기·MIME·SHA-256 및 최대 4MB Base64를 조회합니다."));
        list.add(new ToolInfo("a11y_zip", "ZIP 압축 · 해제 · 목록 조회", catSys, "ZIP 파일 목록 확인, 압축, Zip Slip 안전 해제를 수행합니다."));
        list.add(new ToolInfo("a11y_send_broadcast", "브로드캐스트 인텐트 전송", catSys, "지정한 액션·엑스트라로 Android 브로드캐스트를 보냅니다."));
        list.add(new ToolInfo("shizuku_exec", "Shizuku 쉘 명령 실행", catSys, "Shizuku/WADB(UID 2000) 권한으로 쉘 명령을 실행합니다."));
        list.add(new ToolInfo("a11y_shizuku_control", "Shizuku 시작 · 중지 · 상태 확인", catSys, "Shizuku 연결 상태를 확인하거나 시작·중지를 제어합니다."));
        list.add(new ToolInfo("a11y_logcat", "Android logcat 원격 조회", catSys, "Shizuku/WADB를 통해 필터링된 Android logcat을 조회합니다."));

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
