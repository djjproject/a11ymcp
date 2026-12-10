# A11yMCP (`com.djjproject.a11ymcp` / Lite: `com.djjproject.a11ymcplite`)

Android `AccessibilityService` + `NotificationListenerService` + Shizuku 가상 디스플레이(PiP) 기반 **69개 MCP 도구**를 로컬 HTTP/MCP 서버(`127.0.0.1:8765`)와 내장 **Tailscale Funnel (`tsnet`)** 로 노출하고, **TOTP + 1회용 페어링 OTP + 24시간/무제한 Bearer 세션**으로 보호하는 Android APK 프로젝트입니다.

---

## 주요 기능

### 1. 인증 및 보안 (`OtpAuthManager`, `McpToolConfig`)
- **TOTP (RFC 6238)**: 앱 내 시크릿(`otpauth://` URI 복사 지원)으로 Google Authenticator 등과 연동, 30초 단위 6자리 코드 검증 (±1스텝 허용).
- **1회용 페어링 OTP**: 앱 `상태·인증` 탭에서 5분 유효 6자리 코드 생성 (1회 사용 시 즉시 폐기).
- **Bearer 세션 토큰 (24시간 / 무제한 선택)**: `POST /auth/pair` (`{"otp":"123456","client_name":"..."}`)로 256-bit Bearer 토큰 발급. 앱 `인증목록` 탭에서 연결된 클라이언트별 개별 만료 또는 전체 만료 가능.
- **MCP 기능 개별 ON/OFF 설정**: 앱 `권한설정` 탭의 **`MCP 기능 ON/OFF 설정`** 에서 69개 도구를 카테고리별·개별 스위치로 켜고 끌 수 있으며, 끈 도구는 `tools/list`에서 즉시 숨겨지고 호출 시 차단됩니다.

### 2. 69개 MCP 도구 (`POST /mcp`)
- **UI 조작 · 앱 실행**: `a11y_dump`, `a11y_tap`, `a11y_double_tap`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text` (`submit: true` 지원), `a11y_wait_for_node`, `a11y_scroll_to`, `a11y_global_action` (`back`/`home`/`recents`/`notifications`/`quick_settings`/`lock_screen`/`enter`/`search`/`tab`/`del`), `a11y_launch_app`, `a11y_force_stop_app`, `a11y_list_apps`, `a11y_app_usage`, `a11y_open_url`, `a11y_inspect_deeplinks` (현재 액티비티 Intent/딥링크·등록 스킴·최근 START 로그 추출), `a11y_share_text`, `a11y_screenshot`
- **알림 · 대화상자(HITL) · 클립보드**: `a11y_get_notifications`, `a11y_notification_action` (버튼 클릭/인라인 답장), `a11y_cancel_notification`, `a11y_dialog_confirm`, `a11y_dialog_input`, `a11y_dialog_choice`, `a11y_clipboard_get`, `a11y_clipboard_set`, `a11y_toast`, `a11y_notify`
- **기기 제어 · 연결 · 미디어 · 카메라**: `a11y_device_status`, `a11y_wake_screen`, `a11y_set_volume`, `a11y_set_brightness`, `a11y_set_screen_timeout`, `a11y_power_save`, `a11y_set_rotation`, `a11y_flashlight`, `a11y_set_connectivity` (`wifi`/`bluetooth`/`nfc`/`data`/`dnd`/`airplane`), `a11y_wifi_info`, `a11y_wifi_connect`, `a11y_bluetooth_devices` (`scan: true` 지원), `a11y_bluetooth_action` (`pair`/`unpair`/`connect`/`disconnect`), `a11y_media_control`, `a11y_play_sound`, `a11y_record_audio`, `a11y_take_photo`, `a11y_set_alarm`, `a11y_set_timer`, `a11y_vibrate`, `a11y_speak`, `a11y_sensors`
- **개인정보 · 통신 · 파일 · 고급**: `a11y_get_location`, `a11y_geocode`, `a11y_search_contacts`, `a11y_add_contact`, `a11y_calendar_events`, `a11y_calendar_add`, `a11y_calendar_delete`, `a11y_get_sms`, `a11y_send_sms`, `a11y_get_call_log`, `a11y_call`, `a11y_end_call`, `a11y_file_list`, `a11y_file_read`, `a11y_file_write`, `a11y_file_manage`, `a11y_send_broadcast`, `shizuku_exec`

### 3. Shizuku + 가상 디스플레이 PiP & 버블 최소화
- 실행 디스플레이 모드(`자체` / `가상` / `데스크탑`), **가상 포커스 격리**(`ON` 기본: 메인 포커스·키보드 보호 / `OFF`: 딥링크 호환), PiP 확대(전체화면 꺼내기)는 앱 UI 및 PiP 오버레이 버튼에서만 제어합니다. `ON` 상태에서는 `STEAL_TOP_FOCUS_DISABLED` + `IWindowManager.setDontMoveToTop`/`setCanStealTopFocus`를 함께 적용해 메인 디스플레이 키보드 간섭을 차단합니다.
- PiP 상단 `—` 버튼으로 **52dp 원형 플로팅 버블**로 잠시 숨길 수 있으며(가상 디스플레이·MCP 작업 유지), 버블을 탭하면 원래 PiP 크기·위치로 복원됩니다.
- MCP 요청 수신 시 화면 꺼짐 타이머를 자동 초기화해 작업 중 화면이 꺼지지 않도록 유지합니다.

### 4. Full vs Lite 빌드 선택 (동시 설치 가능)
- **`a11ymcp-lite.apk` (`com.djjproject.a11ymcplite` / 앱 이름 `A11yMCP Lite`, 45개 도구, Shizuku 불필요, 권장)**: Shizuku(`API_V23`, `INTERACT_ACROSS_USERS_FULL`) 및 SMS·통화·연락처·카메라·마이크·위치·캘린더·저장소·블루투스·센서 권한을 `AndroidManifest.lite.xml`에서 모두 제거해 Play 프로텍트/삼성 피싱 오탐을 최소화한 순수 접근성+알림 단독 실행 버전 (자체 디스플레이 전용).
- **`a11ymcp-full.apk` (`com.djjproject.a11ymcp` / 앱 이름 `A11yMCP`, 69개 전체 도구)**: Shizuku 가상 디스플레이 PiP/버블 + SMS·통화·연락처·카메라·녹음·위치·캘린더·블루투스·센서까지 모두 포함된 전체 기능 버전 (`adb install` 또는 신뢰 환경용).
- 패키지명이 분리되어 있어 **한 기기에 두 버전을 동시에 설치**해 테스트할 수 있습니다. *(로컬 포트 `8765`를 공유하므로 서버는 한쪽씩 실행하며, 이미 다른 버전이 `8765` 포트를 사용 중일 때 시작하면 포트 충돌 토스트 알림 및 상태창 오류 메시지가 표시되고 서비스가 자동 중지됩니다.)*

---

## 사전 준비 (안드로이드 기기 설정)

1. **`a11ymcp-lite.apk`** (일반 설치 권장) 또는 **`a11ymcp-full.apk`** 설치 후 **A11yMCP** 실행.
2. **`권한설정` 탭**에서 아래 권한 활성화:
   - **MCP 기능 ON/OFF 설정**에서 AI에게 허용할 기능만 켜두기
   - **접근성 설정 열기** → `A11yMCP Accessibility` ON
   - **알림 접근 설정 열기** → `A11yMCP Notifications` ON
   - **Shizuku 권한 요청** → 허용 (가상 디스플레이·강제종료·연결 제어·딥링크 추출 사용 시)
   - **확장 권한 일괄 승인** (위치·캘린더·연락처·SMS·통화·블루투스·카메라·녹음)
3. **`상태·인증` 탭**에서:
   - **MCP 서버 시작 (127.0.0.1:8765)** 클릭
   - 필요 시 **토큰 만료시간**을 `24시간` 또는 `무제한`으로 선택
4. **`Tailscale` 탭**에서 외부 접속용 HTTPS 주소 생성:
   - 노드 이름(`a11y-mcp` 등) 입력 후 **내장 Tailscale Funnel 시작** 클릭
   - Auth Key를 비우면 로그인 URL이 생성되므로 브라우저에서 승인
   - 연결 완료 후 표시되는 `https://<node>.<tailnet>.ts.net` 주소 복사
   - *(최초 1회: Tailscale 관리자 콘솔 `https://login.tailscale.com/admin/dns` → **Enable HTTPS**, `https://login.tailscale.com/admin/acls/file` → 아래 ACL 예제 전체 붙여넣기 후 저장)*
     ```jsonc
     // Example/default ACLs for unrestricted connections.
     {
       "grants": [
         {"src": ["*"], "dst": ["*"], "ip": ["*"]},
       ],
       "ssh": [
         {
           "action": "check",
           "src":    ["autogroup:member"],
           "dst":    ["autogroup:self"],
           "users":  ["autogroup:nonroot", "root"],
         },
       ],
       "nodeAttrs": [
         {
           "target": ["autogroup:member"],
           "attr":   ["funnel"],
         },
       ],
     }
     ```

---

## MCP 연결 가이드

### 방법 1) Python 없이 Remote HTTP MCP URL로 직접 연결 (권장)
URL 기반 Remote MCP(Streamable HTTP / JSON-RPC)를 지원하는 AI 클라이언트(Cursor, Windsurf, Claude 웹/커넥터, OpenAI 등)는 Python 스크립트 없이 바로 연결할 수 있습니다.

1. 먼저 1회용 페어링 OTP로 Bearer 토큰을 발급받습니다.
   ```bash
   curl -X POST https://<node>.<tailnet>.ts.net/auth/pair \
     -H "Content-Type: application/json" \
     -d '{"otp":"123456","client_name":"Cursor"}'
   # 응답: {"token":"<bearer_token>","token_type":"Bearer","expires_in":0,"unlimited":true}
   ```
2. MCP 클라이언트 설정에 URL과 헤더를 등록합니다.
   ```json
   {
     "mcpServers": {
       "android-a11y": {
         "url": "https://<node>.<tailnet>.ts.net/mcp",
         "headers": {
           "Authorization": "Bearer <bearer_token>"
         }
       }
     }
   }
   ```

---

### 방법 2) Python stdio 브리지(`mcp_bridge_client.py`)로 연결
로컬 stdio MCP만 지원하는 클라이언트(Claude Desktop, Cursor stdio, Antigravity CLI 등)는 포함된 [`mcp_bridge_client.py`](./mcp_bridge_client.py)를 등록합니다.

```json
{
  "mcpServers": {
    "android-a11y": {
      "command": "python3",
      "args": ["/path/to/mcp_bridge_client.py"],
      "env": {
        "A11Y_MCP_URL": "https://<node>.<tailnet>.ts.net",
        "A11Y_MCP_OTP": "123456"
      }
    }
  }
}
```
- 시작 시 `/auth/pair`로 Bearer 토큰을 자동 발급받아 `POST /mcp`로 중계합니다.
- 이미 발급받은 토큰(특히 `무제한` 토큰)을 재사용하려면 `A11Y_MCP_OTP` 대신 `A11Y_MCP_TOKEN`을 지정하세요.

---

### 방법 3) Python / MCP 등록을 못 하는 AI용 연결 및 페어링 프롬프트
`mcpServers`나 Python 스크립트를 등록할 수 없고 **HTTP 요청 도구(curl, fetch, Web/API 호출 등)만 사용할 수 있는 AI 에이전트**에는 아래 프롬프트를 그대로 복사해 `<URL>`과 `<6자리 OTP>`만 바꿔서 입력하면 자동으로 페어링하고 기기를 제어합니다.

> **복사해서 바로 쓰는 연결·페어링 프롬프트**
> ```text
> 너는 내 안드로이드 스마트폰에 설치된 A11yMCP 서버와 연결해서 기기를 제어하는 에이전트야.
> 아래 정보로 먼저 페어링(인증)하고, 사용 가능한 도구 목록을 확인한 뒤 내 지시를 수행해.
>
> - 서버 Base URL: https://<node>.<tailnet>.ts.net
> - 페어링 OTP (6자리): <123456>
>
> [1단계: 페어링 및 토큰 발급]
> 아래 요청으로 Bearer 토큰을 발급받고, 이후 모든 요청의 Authorization 헤더에 사용해.
> POST https://<node>.<tailnet>.ts.net/auth/pair
> Content-Type: application/json
> Body: {"otp": "<123456>", "client_name": "AI Agent"}
> -> 응답 JSON의 "token" 값을 저장해. (만약 이미 발급된 토큰이 있다면 이 단계는 생략)
>
> [2단계: 활성화된 MCP 도구 목록 조회]
> POST https://<node>.<tailnet>.ts.net/mcp
> Headers:
>   Content-Type: application/json
>   Authorization: Bearer <발급받은_token>
> Body:
>   {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}
> -> 서버에서 현재 켜져 있는 도구 이름과 파라미터 스키마를 확인해.
>
> [3단계: 도구 호출 방법]
> POST https://<node>.<tailnet>.ts.net/mcp
> Headers:
>   Content-Type: application/json
>   Authorization: Bearer <발급받은_token>
> Body:
>   {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"<도구명>","arguments":{...}}}
>
> [작업 규칙]
> 1. 앱 이름을 모르면 추측하지 말고 `a11y_list_apps`로 패키지명을 먼저 조회해.
> 2. 화면 조작 전 `a11y_dump`로 UI 노드를 확인하고, 로딩 대기 시 `a11y_wait_for_node`를 우선 사용해.
> 3. 검색창 입력 후 검색 실행은 `a11y_set_text`에 `"submit": true`를 주거나 `a11y_global_action`의 `"enter"`를 사용해.
> 4. 결제·주문 확정·송금·삭제·문자/전화 발신 등 되돌릴 수 없는 작업 전에는 반드시 `a11y_dialog_confirm`으로 내 승인을 받아.
> 5. 페어링이 성공하면 현재 기기 상태(`a11y_device_status`)를 간단히 보고하고 다음 지시를 기다려.
> ```

---

### 방법 4) REST API / `curl` 직접 호출
간단한 자동화(n8n, Make, 단축어, 쉘 스크립트 등)에서는 `/api/*` REST 엔드포인트도 사용할 수 있습니다. (`Authorization: Bearer <token>` 또는 `X-OTP: <6자리>` 헤더 사용)

| 기능 | Method & Path | 요청 JSON 예시 |
| :--- | :--- | :--- |
| 상태 확인 | `GET /health` | (인증 불필요) |
| 페어링 토큰 발급 | `POST /auth/pair` | `{"otp":"123456","client_name":"n8n"}` |
| 앱 실행 | `POST /api/launch` | `{"package_name":"com.ehyundai.greenfood"}` |
| 화면 UI 트리 덤프 | `GET /api/dump` | - |
| 텍스트/ID 노드 클릭 | `POST /api/click` | `{"text":"예약식"}` 또는 `{"resource_id":"yesReserve"}` |
| 좌표 탭 | `POST /api/tap` | `{"x":360,"y":780}` |
| 스와이프 | `POST /api/swipe` | `{"x1":360,"y1":1200,"x2":360,"y2":400,"duration_ms":300}` |
| 텍스트 입력 (+엔터) | `POST /api/text` | `{"text":"모루이 p10x","submit":true}` |
| 네비게이션/키 액션 | `POST /api/key` | `{"action":"back"}` (`back`/`home`/`enter`/`search`/`lock_screen`) |
| 스크린샷 (PNG Base64) | `GET /api/screenshot` | - |
| 활성 알림 읽기 | `GET /api/notifications` | (선택 Body `{"package_name":"...","limit":20}`) |

---

## Termux 온디바이스 빌드 (Full + Lite 동시 생성)
```bash
cd a11y_mcp_app
bash build_apk.sh
# 출력:
#   a11ymcp-full.apk (build/a11y-mcp-full.apk) — 69개 전체 도구 (Shizuku 포함)
#   a11ymcp-lite.apk (build/a11y-mcp-lite.apk) — 45개 최소 권한 도구 (Shizuku 제외)
adb install -r a11ymcp-lite.apk
```
- `tsnet_jni/`를 먼저 NDK/clang(`arm64-v8a`)으로 `libtsnet.so`로 빌드한 뒤 `bash build_apk.sh`를 실행하면 Full/Lite 2종의 서명 APK가 한 번에 생성됩니다.
