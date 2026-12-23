# A11yMCP — MCP Streamable HTTP, REST API & Notification Webhook

모든 `/mcp` 및 `/api/*` 요청에는 `Authorization: Bearer <token>` 또는 `X-OTP: <8자리>` 헤더를 포함합니다.

## MCP Streamable HTTP (`2025-03-26`)

- **`POST /mcp`** — JSON-RPC 2.0 요청 (`initialize`, `tools/list`, `tools/call`, `resources/list`, `resources/read`, `notifications/*`).
  - `initialize` 시 프로토콜 버전(`2025-03-26` / `2024-11-05` 하위 호환)을 협상하고 `Mcp-Session-Id` 응답 헤더를 발급합니다.
  - `notifications/*` 알림은 `202 Accepted`를 반환합니다.
  - 일반 툴은 `application/json`으로 즉시 응답하며, `Accept: text/event-stream` 헤더와 함께 장시간 툴(`a11y_local_llm(action="agent")` 또는 `_meta.progressToken` 포함 호출)을 실행하면 `notifications/progress`와 15초 keepalive를 SSE로 스트리밍합니다.
- **`GET /mcp`** (`Accept: text/event-stream`) — 서버→클라이언트 SSE 스트림(25초 keepalive, `notifications/tools/list_changed` 푸시). `Mcp-Session-Id`와 `Last-Event-ID`를 보내면 세션 링버퍼(최근 200건)에서 끊긴 지점 이후 이벤트를 재전송합니다.
- **`DELETE /mcp`** (`Mcp-Session-Id`) — MCP 세션 종료 및 활성 SSE 스트림 정리 (`204 No Content`).

## REST API

**상태 확인** · `GET /health`
```text
(인증 불필요)
```

**페어링 토큰 발급** · `POST /auth/pair`
```json
{"otp": "12345678", "client_name": "n8n"}
```

**앱 실행** · `POST /api/launch` (`package_name` 또는 `package`/`pkg` 별칭 허용)
```json
{"package_name": "com.example.app"}
```

**화면 UI 트리 덤프** · `GET /api/dump`
```text
(파라미터 없음)
```

**텍스트/ID 노드 클릭** · `POST /api/click`
```json
{"text": "확인"}
```

**좌표 탭** · `POST /api/tap`
```json
{"x": 360, "y": 780}
```

**스와이프** · `POST /api/swipe`
```json
{"x1": 360, "y1": 1200, "x2": 360, "y2": 400, "duration_ms": 300}
```

**텍스트 입력 (+엔터)** · `POST /api/text`
```json
{"text": "검색어", "submit": true}
```

**네비게이션/키 액션** · `POST /api/key`
```json
{"action": "back"}
```

**스크린샷 (PNG Base64)** · `GET /api/screenshot`
```text
(파라미터 없음)
```

**활성 알림 읽기** · `GET /api/notifications`
```json
{"package_name": "com.kakao.talk", "limit": 20}
```

## 알림 Webhook (실시간 Push)

`설정 → 권한·정책 → 알림 Webhook`에 수신 URL(`http://` · `https://`)을 설정하면 알림 도착 시 `POST` JSON을 전송합니다.  
내장 Tailscale(tsnet) 실행 시 `*.ts.net` · `100.x.x.x` 내부 주소도 직접 전송되며, 시크릿 키를 설정하면 `X-A11yMCP-Signature: sha256=<HMAC-SHA256>` 헤더가 붙습니다.

```json
{
  "event": "notification",
  "id": "알림 고유 키",
  "package": "com.kakao.talk",
  "app": "카카오톡",
  "title": "보낸 사람",
  "text": "메시지 본문",
  "room": "채팅방 이름",
  "timestamp": 1734527954000,
  "replyable": true,
  "reply_key": "답장용 키"
}
```

## AI 에이전트용 연결 · 페어링 프롬프트 (최신)

HTTP 요청 도구(`curl`, `fetch` 등)만 쓸 수 있는 AI(피클 · 메타뮤즈 등)에 아래 프롬프트의 `<node>.<tailnet>`과 `<12345678>`만 바꿔 붙여넣으세요.

```text
너는 내 안드로이드 스마트폰에 설치된 A11yMCP 서버와 연결해서 기기를 제어하는 에이전트야.
아래 정보로 먼저 페어링(인증)하고, 사용 가능한 도구 목록을 확인한 뒤 내 지시를 수행해.

- 서버 Base URL: https://<node>.<tailnet>.ts.net
- 페어링 OTP (8자리 숫자): <12345678> (공통 인증 게이트가 OFF여도 OTP 발급 후 5분간 자동 허용)

[1단계: 페어링 및 토큰 발급]
POST https://<node>.<tailnet>.ts.net/auth/pair
Content-Type: application/json
Body: {"otp": "<12345678>", "client_name": "AI Agent"}
-> 응답 JSON의 "token" 값을 저장해. (이미 발급된 토큰이 있다면 생략)

[2단계: 활성화된 MCP 도구 목록 조회]
POST https://<node>.<tailnet>.ts.net/mcp
Headers: Content-Type: application/json, Authorization: Bearer <발급받은_token>
Body: {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}

[3단계: 도구 호출 방법]
POST https://<node>.<tailnet>.ts.net/mcp
Headers: Content-Type: application/json, Authorization: Bearer <발급받은_token>
Body: {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"<도구명>","arguments":{...}}}

[작업 규칙]
1. 앱 이름을 모르면 추측하지 말고 `a11y_list_apps`로 패키지명을 먼저 조회해.
2. **디스플레이 모드 & 마무리 정리**:
   - 별도 지시가 없으면 메인 화면 방해를 막기 위해 **가상 디스플레이(`virtual`)**로 실행하고, 작업 종료 후 `a11y_virtual_display_close`로 닫아.
   - 마지막 도구 호출에는 반드시 **`"finish": true`**를 넣어 화면 락 해제 · 엣지라이팅 종료 · 완료 알림/햅틱을 한 번에 처리해.
   - 내가 열어 둔 화면을 보라고 할 때는 강제종료(`force_stop`)하지 말고 그대로 확인해.
   - `main` 화면(`display_id: 0`)에서 직접 작업한 경우에만 종료 후 원래 앱으로 복귀해.
3. **토큰 및 지연 절감**:
   - 화면 조회는 `a11y_dump({"format":"compact"})`를 기본으로 쓰되, 앱 전환/첫 덤프는 `diff: false`, 같은 화면 연속 조작은 `diff: true`를 사용해.
   - 클릭은 **`clickable: true`인 노드**를 우선 골라 `a11y_click_node`로 실행하고, 안 될 때만 `bounds` 중앙 좌표로 `a11y_tap`을 호출해.
   - 연속 조작은 `a11y_batch`, 긴 목록은 `a11y_read_list`, 대기 요소는 `a11y_wait_for_node`를 사용해.
   - `a11y_screenshot`은 접근성 트리가 안 잡히는 커스텀 뷰 등 예외 상황에만 사용해.
4. **브라우저 · 검색 예외 처리**:
   - 검색창 입력 후 실행은 `a11y_set_text({"submit": true})` 또는 `a11y_global_action({"action": "enter"})`를 사용해.
   - 크롬 주소창(`#url_bar`)이 먹통이면 강제종료 후 재실행하고, VD에서 GPS(`내위치`)가 안 잡히면 지역명을 직접 검색해.
5. **승인 원칙**:
   - 결제·주문 확정·송금·삭제·문자/전화 발신 등 되돌릴 수 없는 작업 전에는 채팅이면 채팅으로, 루틴(`goja`) 실행 중이면 `a11y_dialog_confirm`으로 먼저 승인을 받아.
6. **루틴 · 예약 · 통합 트리거 제작**:
   - 반복·상시 작업 요청 시 `a11y_script_api`를 먼저 확인한 뒤 `a11y_automation_save` / `a11y_schedule_create` / `a11y_trigger_save`(12종 소스 `WHEN` OR + 8종 조건 `AND IF` AND/OR)를 활용해.
   - 루틴은 전 분기 `log(...)`를 남기고, 수정 시 기존 `description`을 유지하며, 공통 루틴 호출은 `runRoutine()`을 사용해.
7. **Shizuku 복구**:
   - Full 버전에서 `lite_fallback: true`이거나 Shizuku가 `OFF`이면 `a11y_shizuku_control({"action":"start"})`로 먼저 켜기를 시도해.
8. 페어링이 성공하면 `a11y_device_status`로 현재 기기 상태를 간단히 보고하고 다음 지시를 기다려.
```
