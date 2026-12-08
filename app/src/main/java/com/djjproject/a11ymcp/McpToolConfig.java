package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Registry and SharedPreferences persistence for enabling/disabling individual MCP tools.
 */
public class McpToolConfig {
    private static final String PREFS_NAME = "a11y_mcp_tools";
    private static final String KEY_PREFIX = "tool_";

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
        list.add(new ToolInfo("a11y_swipe", "스와이프", catUi));
        list.add(new ToolInfo("a11y_click_node", "노드 클릭", catUi));
        list.add(new ToolInfo("a11y_set_text", "텍스트 입력", catUi));
        list.add(new ToolInfo("a11y_wait_for_node", "노드 출현 대기", catUi));
        list.add(new ToolInfo("a11y_scroll_to", "노드까지 자동 스크롤", catUi));
        list.add(new ToolInfo("a11y_global_action", "글로벌 키 (뒤로·홈·잠금)", catUi));
        list.add(new ToolInfo("a11y_launch_app", "앱 실행", catUi));
        list.add(new ToolInfo("a11y_list_apps", "설치된 앱 검색", catUi));
        list.add(new ToolInfo("a11y_open_url", "URL / 딥링크 열기", catUi));
        list.add(new ToolInfo("a11y_screenshot", "스크린샷 캡처", catUi));

        // 2. 알림 · 클립보드 · 피드백
        String catNoti = "알림 · 클립보드 · 피드백";
        list.add(new ToolInfo("a11y_get_notifications", "활성 알림 읽기", catNoti));
        list.add(new ToolInfo("a11y_notification_action", "알림 버튼 클릭 / 인라인 답장", catNoti));
        list.add(new ToolInfo("a11y_cancel_notification", "알림 지우기", catNoti));
        list.add(new ToolInfo("a11y_clipboard_get", "클립보드 읽기", catNoti));
        list.add(new ToolInfo("a11y_clipboard_set", "클립보드 쓰기", catNoti));
        list.add(new ToolInfo("a11y_toast", "토스트 메시지 표시", catNoti));
        list.add(new ToolInfo("a11y_notify", "로컬 상태바 알림 발송", catNoti));

        // 3. 기기 제어 · 미디어
        String catDev = "기기 제어 · 미디어";
        list.add(new ToolInfo("a11y_device_status", "기기 상태 조회", catDev));
        list.add(new ToolInfo("a11y_set_volume", "볼륨 / 벨소리 모드 제어", catDev));
        list.add(new ToolInfo("a11y_set_brightness", "화면 밝기 제어", catDev));
        list.add(new ToolInfo("a11y_vibrate", "진동 울리기", catDev));
        list.add(new ToolInfo("a11y_speak", "TTS 음성 읽기", catDev));

        // 4. 개인정보 · 고급 권한
        String catPriv = "개인정보 · 고급 권한";
        list.add(new ToolInfo("a11y_get_location", "현재 위치(GPS) 조회", catPriv));
        list.add(new ToolInfo("a11y_calendar_events", "캘린더 일정 조회", catPriv));
        list.add(new ToolInfo("a11y_calendar_add", "캘린더 일정 추가", catPriv));
        list.add(new ToolInfo("a11y_get_sms", "SMS 문자 읽기", catPriv));
        list.add(new ToolInfo("a11y_get_call_log", "통화 기록 읽기", catPriv));
        list.add(new ToolInfo("shizuku_exec", "Shizuku 쉘 명령 실행", catPriv));

        ALL_TOOLS = Collections.unmodifiableList(list);
    }

    public static List<ToolInfo> getAllTools() {
        return ALL_TOOLS;
    }

    public static Map<String, List<ToolInfo>> getToolsByCategory() {
        Map<String, List<ToolInfo>> map = new LinkedHashMap<>();
        for (ToolInfo t : ALL_TOOLS) {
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
        for (ToolInfo t : ALL_TOOLS) {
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
        for (ToolInfo t : ALL_TOOLS) {
            ed.putBoolean(KEY_PREFIX + t.name, enabled);
        }
        ed.apply();
    }

    public static int getEnabledCount(Context ctx) {
        int count = 0;
        for (ToolInfo t : ALL_TOOLS) {
            if (isToolEnabled(ctx, t.name)) {
                count++;
            }
        }
        return count;
    }

    public static int getTotalCount() {
        return ALL_TOOLS.size();
    }
}
