# a11ymcp (`com.djjproject.a11ymcp`)

Android `AccessibilityService` 기반 UI 제어(UI 트리 덤프, 탭, 스와이프, 노드 클릭, 텍스트 입력, 글로벌 키, 스크린샷)를 로컬 HTTP/MCP 서버(`127.0.0.1:8765`)로 노출하고, **TOTP + 1회용 페어링 OTP** 인증으로 Tailscale Funnel 등 외부 연결을 보호하는 Android APK 프로젝트입니다.

## 주요 기능
- **OTP 인증 (`OtpAuthManager`)**:
  - **TOTP (RFC 6238)**: 앱 내 시크릿(`otpauth://` URI 복사 지원)으로 Google Authenticator 등과 연동, 30초 단위 6자리 코드 검증 (±1스텝 허용).
  - **1회용 페어링 OTP**: 앱 화면에서 버튼으로 5분 유효 6자리 코드 생성 (1회 사용 시 즉시 폐기).
  - **Bearer 세션 토큰**: `POST /auth/pair` (`{"otp":"123456"}`)로 24시간 유효 256-bit Bearer 토큰 발급, 앱에서 언제든 전체 세션 만료 가능.
- **MCP JSON-RPC 2.0 (`POST /mcp`)** & **REST API (`/api/*`)**:
  - `a11y_dump` (`GET /api/dump`): 화면 UI 계층 JSON 덤프 (`text`, `desc`, `resource_id`, `bounds`, `center_x`, `center_y`)
  - `a11y_tap` (`POST /api/tap`): `(x, y)` 좌표 탭
  - `a11y_swipe` (`POST /api/swipe`): `(x1, y1)` → `(x2, y2)` 스와이프
  - `a11y_click_node` (`POST /api/click`): `text` / `desc` / `resource_id` 매칭 클릭
  - `a11y_set_text` (`POST /api/text`): `ACTION_SET_TEXT` 입력
  - `a11y_global_action` (`POST /api/key`): `back`, `home`, `recents`, `notifications`, `quick_settings`, `lock_screen`
  - `a11y_launch_app` (`POST /api/launch`): `package_name`(및 선택적 `activity`)로 앱 실행
  - `a11y_wait_for_node`, `a11y_scroll_to`: 조건 대기 / 노드 기반 자동 스크롤
  - `a11y_clipboard_get`, `a11y_clipboard_set`: 클립보드 읽기/쓰기
  - `a11y_list_apps`, `a11y_open_url`: 설치 앱 검색 / URL·딥링크 열기
  - `a11y_get_notifications` (`GET /api/notifications`), `a11y_notification_action`, `a11y_cancel_notification`: 알림 조회, 버튼 클릭·인라인 답장(`RemoteInput`), 알림 삭제
  - `a11y_toast`, `a11y_notify`, `a11y_device_status`: 토스트/로컬 알림, 배터리·화면·잠금·네트워크·오디오·포그라운드 상태 조회
  - `a11y_set_volume`, `a11y_set_brightness`, `a11y_vibrate`, `a11y_speak`: 볼륨/밝기/진동/TTS 음성 출력
  - `a11y_get_location`, `a11y_calendar_events`, `a11y_calendar_add`, `a11y_get_sms`, `a11y_get_call_log`: 위치·캘린더·SMS·통화 기록 연동
  - `a11y_screenshot` (`GET /api/screenshot`): Android 11+ 스크린샷 PNG Base64 반환
- **Shizuku + 가상 디스플레이 PiP (`ShizukuBridge`, `VirtualDisplayOverlay`)**:
  - `shizuku_exec`: Shizuku(UID 2000 `shell`) 권한으로 쉘 명령 실행
  - 디스플레이 모드(`자체` / `가상` / `데스크탑`) 전환과 전체화면 꺼내기는 앱 UI 및 PiP 오버레이 버튼에서만 제어하며, MCP(`a11y_*`)는 항상 앱에서 선택한 디스플레이 모드 안에서만 동작합니다.

## Tailscale Funnel 내장 연동 (`tsnet`)
별도 `tailscale` CLI 없이 앱 자체에 **`tailscale.com/tsnet` (`libtsnet.so`, `arm64-v8a`)** 이 내장되어 있습니다.
1. 기기에서 **a11ymcp** 실행 → **접근성 설정 열기**에서 `a11ymcp Accessibility` 활성화.
2. **Tailscale 노드 이름**(`a11y-mcp` 등)과 선택 사항인 **Auth Key** 입력 후 **내장 Tailscale Funnel 시작** 클릭.
   - Auth Key를 비워두면 **Tailscale 로그인 URL**이 생성되므로 **로그인 URL 열기/복사**로 브라우저에서 승인하면 됩니다.
3. 연결이 완료되면 앱 화면에 표시되는 `https://<node>.<tailnet>.ts.net` 주소로 외부에서 바로 접속할 수 있습니다.
   - Tailscale 관리자 콘솔(`login.tailscale.com/admin/dns`에서 **Enable HTTPS**, `login.tailscale.com/admin/acls`에서 `nodeAttrs` `"funnel"` 허용)이 1회 설정되어 있어야 합니다.

## MCP 연결 방법

### 1) MCP 클라이언트(`mcpServers`) 등록 (Claude Desktop / Cursor / Antigravity 등)
포함된 [`mcp_bridge_client.py`](./mcp_bridge_client.py)를 외부 PC로 복사한 뒤 MCP 설정(`mcpServers`)에 추가합니다.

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
- 시작 시 `/auth/pair`를 호출해 **24시간 유효한 Bearer 토큰**을 자동 발급받아 `POST /mcp`로 중계합니다.
- 이미 발급받은 토큰을 재사용하려면 `A11Y_MCP_OTP` 대신 `A11Y_MCP_TOKEN`을 지정할 수 있습니다.

### 2) HTTP / JSON-RPC 직접 호출
1. **OTP로 Bearer 토큰 발급** (TOTP 또는 앱의 1회용 페어링 OTP 사용):
   ```bash
   curl -X POST https://<node>.<tailnet>.ts.net/auth/pair \
     -H "Content-Type: application/json" \
     -d '{"otp":"123456"}'
   # 응답: {"token":"<bearer_token>","token_type":"Bearer","expires_in":86400}
   ```
2. **MCP 툴 호출 (`POST /mcp`)**:
   ```bash
   curl -X POST https://<node>.<tailnet>.ts.net/mcp \
     -H "Content-Type: application/json" \
     -H "Authorization: Bearer <bearer_token>" \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"a11y_dump","arguments":{}}}'
   ```
   - Bearer 토큰 대신 매 요청마다 `X-OTP: <6자리>` 헤더를 직접 보내는 방식도 지원합니다.

### 3) MCP를 지원하지 않는 AI 툴 / 자동화 도구 연동 (REST API 직접 호출)
MCP 클라이언트(`mcpServers`)를 지원하지 않는 AI 툴(ChatGPT Custom GPT Actions, n8n, Make, 일반 Python/curl 에이전트 등)에서는 **일반 HTTPS REST API**로 동일하게 제어할 수 있습니다.

1. **인증 헤더**:
   - `POST https://<node>.<tailnet>.ts.net/auth/pair` (`{"otp":"123456"}`) 로 발급받은 `Authorization: Bearer <token>` 사용, **또는**
   - 토큰 발급 없이 매 요청 헤더에 `X-OTP: <6자리>` 직접 전달
2. **주요 REST 엔드포인트**:
   | 기능 | Method & Path | 요청 JSON 예시 |
   | :--- | :--- | :--- |
   | 상태 확인 | `GET /health` | (인증 불필요) |
   | 앱 실행 (가상 디스플레이 우선) | `POST /api/launch` | `{"package_name":"com.ehyundai.greenfood"}` |
   | 화면 UI 트리 덤프 | `GET /api/dump` | - |
   | 텍스트/ID 노드 클릭 | `POST /api/click` | `{"text":"예약식"}` 또는 `{"resource_id":"yesReserve"}` |
   | 좌표 탭 | `POST /api/tap` | `{"x":360,"y":780}` |
   | 스와이프 | `POST /api/swipe` | `{"x1":360,"y1":1200,"x2":360,"y2":400,"duration_ms":300}` |
   | 텍스트 입력 | `POST /api/text` | `{"text":"hello","resource_id":"search_box"}` |
   | 네비게이션 키 | `POST /api/key` | `{"action":"back"}` (`back`/`home`/`recents`) |
   | 스크린샷 (PNG Base64) | `GET /api/screenshot` | - |
   | 활성 알림 읽기 | `GET /api/notifications` | (선택 Body `{"package_name":"...","limit":20}`) |

   ```bash
   # 예시: OTP 헤더만으로 앱 실행 → UI 덤프
   curl -X POST https://<node>.<tailnet>.ts.net/api/launch \
     -H "Content-Type: application/json" -H "X-OTP: 123456" \
     -d '{"package_name":"com.ehyundai.greenfood"}'

   curl -s https://<node>.<tailnet>.ts.net/api/dump \
     -H "X-OTP: 123456"
   ```

## Termux 온디바이스 빌드
```bash
./build_apk.sh
```
- `tsnet_jni/`를 먼저 NDK/clang(`arm64-v8a`)으로 `libtsnet.so`로 빌드한 뒤 `./build_apk.sh`를 실행하면 `build/a11y-mcp-debug.apk`가 생성됩니다.
