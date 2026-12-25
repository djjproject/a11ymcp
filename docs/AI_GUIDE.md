# A11yMCP — AI 에이전트 통합 가이드 (Single-Link Reference)

> AI 에이전트가 A11yMCP 서버에 연결해 안드로이드 기기를 **최소 턴·최소 토큰·최고 속도**로 제어하기 위한 단일 기준 문서입니다.  
> 이 문서 링크 하나만 AI 컨텍스트나 시스템 프롬프트에 전달하면 연결·고속 제어·안전 규칙과 세부 문서를 모두 참조할 수 있습니다.

---

## 1. 연결 · 인증 요약

- **MCP 엔드포인트 (Streamable HTTP `2025-03-26` · `2024-11-05` 호환)**: `POST /mcp` · `GET /mcp` · `DELETE /mcp` (JSON-RPC 2.0) — 3도구 게이트웨이 모드는 `POST /mcp?mode=gateway` (또는 앱 설정 **MCP 3-도구 게이트웨이 모드** ON)
  - **토큰·초기 응답(TTFT) 절감**: 129개 전체 스키마 대신 3개 도구만 노출해 매 턴 프롬프트 토큰과 응답 지연을 크게 줄입니다.
- **Streamable HTTP 세션 · `Last-Event-ID` SSE 재전송 · 진행률 스트리밍**:
  - `initialize` 응답에 발급되는 `Mcp-Session-Id`를 후속 요청 헤더에 포함하면 세션(유휴 30분 만료, 최대 32세션)이 유지되며, 종료 시 `DELETE /mcp`를 호출합니다. (만료된 세션 ID 전송 시 `404` 반환 → 재초기화)
  - `GET /mcp` (`Accept: text/event-stream`)으로 서버→클라이언트 SSE 스트림(25초 keepalive, 동시 최대 12개)을 열 수 있으며, 연결이 끊긴 뒤 **`Last-Event-ID`** 헤더로 재접속하면 세션별 링버퍼(최근 200건)에서 놓친 이벤트부터 순서대로 재전송합니다. `a11y_set_tool_mode`로 모드가 바뀌면 연결된 세션에 `notifications/tools/list_changed`가 자동 푸시됩니다.
  - 일반 툴은 빠른 `application/json`으로 즉시 응답하고, 장시간 툴(`a11y_local_llm(action="agent")` 또는 `_meta.progressToken`이 포함된 `a11y_handover`·`a11y_guide_user`·`a11y_script_run`·`a11y_automation_run`·`a11y_batch`)에 `Accept: text/event-stream`을 보내면 `notifications/progress`와 15초 keepalive를 온디맨드 SSE로 스트리밍합니다. (`notifications/*` 요청은 `202 Accepted` 반환) 먼저 `a11y_catalog({"query": "click"})` 또는 `a11y_catalog({"tool": "a11y_click_node"})`로 스키마를 조회한 뒤, 읽기는 `a11y_read({"tool": "a11y_dump", "arguments": {"interactive_only": true}})`, 제어는 `a11y_action({"tool": "a11y_click_node", "arguments": {"text": "확인"}})`으로 호출합니다.
- **HTTP/1.1 Keep-Alive + Gzip 압축 (필수 권장)**: A11yMCP 서버는 `Connection: keep-alive`, `TCP_NODELAY`, `Accept-Encoding: gzip`(1KB 이상 JSON 자동 압축)을 지원합니다. 매 호출마다 새 TCP/TLS 연결을 맺지 말고 **영구 세션(`requests.Session` / `httpx.Client` / Node `http.Agent({ keepAlive: true })`)** 과 `Accept-Encoding: gzip`을 함께 사용하면 TLS 핸드셰이크와 전송 지연을 크게 줄일 수 있습니다.
- **인증 헤더**: `Authorization: Bearer <token>` 또는 `X-OTP: <8자리 OTP>`
- **페어링 방식**:
  - **OAuth 2.0 (권장)**: `/.well-known/oauth-protected-resource`, `/.well-known/oauth-authorization-server` (PKCE S256 · Device Flow, 스코프 `phone:read` / `phone:control`)
  - **1회용 8자리 OTP**: `POST /auth/pair` (`{"otp":"<8자리>"}`)로 Bearer 토큰 발급 (공통 인증 게이트가 열려 있는 5분간 유효)
- **연결 직후 확인**: `a11y_device_status`로 배터리·잠금·디스플레이 모드·현재 전면 앱 상태와 **저장된 루틴 목록 요약(`saved_routines`: `id`, `name`, `tags`)** 을 한 번에 확인합니다.

---

## 2. 고속 UI 제어 핵심 규칙 (루틴 우선 재사용 · `ui_diff` · 이벤트 기반 대기)

0. **저장된 루틴 우선 재사용 (`a11y_device_status` / `a11y_automation_list` → `a11y_automation_run`)**  
   - 사용자가 반복 작업이나 특정 앱 자동화(예: 출석체크, 마이태그, 정형 작업)를 요청하면 화면을 일일이 조작하기 전에 `a11y_device_status`의 `saved_routines` 또는 `a11y_automation_list`에서 일치하는 루틴이 있는지 **먼저 확인**하세요.
   - 일치하는 루틴이 있으면 UI를 직접 조작하지 말고 **`a11y_automation_run(id=...)` 1턴으로 즉시 실행**하세요.
   - 기존 루틴이 없고 앞으로 반복할 작업이면, 완료 후 깔끔한 `goja` 루틴으로 정리해 `a11y_automation_save`로 저장해 두면 다음부터 AI와 사용자 모두 0토큰으로 재사용할 수 있습니다.
   - 이전에 실행했던 작업 흐름을 참고하거나 루틴으로 변환하려면 `a11y_ai_traces`로 최근 100개 AI 실행 기록(스텝별 `duration_ms`·`ok` 및 `slowest_step` 통계 포함)을 검색하거나 **`a11y_ai_traces(suggest_routines=true)`** 로 서버가 자동 감지한 반복 패턴과 `goja` 코드를 바로 받아 `a11y_automation_save`로 저장할 수 있습니다. 작업 종료(`finish: true`) 시 반복 패턴이 2회 이상 누적되면 응답에 **`routine_suggestion`** 이 자동 첨부됩니다.
1. **액션·앱 실행 응답의 `ui_diff` 바로 재사용 (별도 `a11y_dump` 생략)**  
   - 외부 MCP 클라이언트에서 아래 도구는 기본 `include_diff: true`로 동작합니다.  
     `a11y_launch_app`, `a11y_open_url`, `a11y_tap`, `a11y_double_tap`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text`, `a11y_global_action`, `a11y_scroll_to`
   - 실행 성공 시 `onAccessibilityEvent` 기반 안정화 대기(`settle_ms`) 직후의 **`ui_diff`**(변경 diff 또는 전환된 화면의 전체 compact 트리 + 최신 `node_id`)가 응답에 동봉됩니다.
   - 따라서 액션 직후 습관적으로 `a11y_dump`를 다시 호출하지 말고, 응답의 `ui_diff`를 읽어 바로 다음 액션을 실행하세요.
   - **초경량 `ui_diff` (`diff_interactive_only` 기본 `true`, `diff_max_nodes` 상한)**: `ui_diff`는 기본적으로 클릭·입력·스크롤·체크 가능한 컨트롤만 담아 페이로드와 토큰을 대폭 절감합니다. 노드가 매우 많은 화면은 **`diff_max_nodes`**(또는 `max_nodes`, 예: `60`~`100`)로 상한을 걸어 빠르게 파싱하세요(`truncated: true`, `total_nodes`/`total_changes` 함께 반환). 결과 문구 등 정적 텍스트까지 함께 읽어야 할 때만 `diff_interactive_only: false`를 넘기세요.
   - **안정 노드 키 (`stable_key`, `@xxxxxxxx`) & 셀렉터 우선 조작**: `a11y_dump`/`ui_diff` 각 노드에 표시되는 8자리 결정적 해시 `@xxxxxxxx`(`stable_key`)는 화면이 갱신되어 `node_id`가 바뀌어도 유지됩니다. `a11y_click_node`, `a11y_set_text`(`then_click_stable_key` 포함), `a11y_wait_for_node`, `a11y_scroll`에서 `stable_key` 또는 `resource_id`/`text`/`desc`를 우선 사용하세요(같은 텍스트가 여러 개면 `match_index` 0부터 지정). UI 액션 실패 시 응답에 현재 화면의 `screen_summary`(최대 20줄)가 자동 동봉되므로 실패 직후 별도 `a11y_dump` 재호출을 생략할 수 있습니다.
2. **웹뷰 로딩 조기 종료 (`diff_wait_until` / `diff_wait_gone`) & 단축 안정화 대기**  
   - 기본 안정화 대기는 일반 액션 `250ms` / 앱 실행 `300ms`(quiet `55ms`)로 단축되었습니다. 로딩이 긴 WebView·결제/뉴스 화면은 고정 `diff_wait_ms` 대신 목표 텍스트 등장(`diff_wait_until`) 또는 로딩 문구 소멸(`diff_wait_gone`, 예: `"로딩중..."`)을 넘겨 **조건 충족 즉시 `ui_diff`를 조기 반환**받으세요(`diff_wait_ms` 기본 `3000ms`·최대 `10000ms`, 응답에 `diff_wait_matched: "until" | "gone" | "timeout"` 포함).
   - **앱·URL 실행 패턴 선택 (콜드스타트 `include_diff: false` vs 웜스타트 `async: true`)**: 크롬·쇼핑앱 등 **무거운 앱 콜드스타트**에서는 `async: true` 직후 클릭 시 패키지 진입 전에 빗나가 오히려 느려질 수 있으므로, **`a11y_launch_app`/`a11y_open_url(..., include_diff: false)`** 로 패키지 진입만 확실히 잡고 다음 액션의 **`diff_wait_until`/`diff_wait_gone`** 으로 조기 반환받는 패턴을 우선 사용하세요(실측: 크롬 콜드스타트 기준 `include_diff: false` + `diff_wait_until` 평균 **3.69초·100% 성공** vs `async: true` 평균 5.80초). **`async: true`** 는 이미 앱이 떠 있는 **웜스타트·딥링크 전환**이거나 직후에 반드시 **`a11y_wait_for_node`** 로 대기할 때 사용하세요.
   - 곧 뜰 버튼/입력창은 `a11y_click_node(..., wait_ms: 3000)` 또는 `a11y_set_text(..., wait_ms: 3000)`으로 **대기+실행을 1턴에 통합**하거나 `a11y_wait_for_node`로 대기하세요(`40ms` 접근성 이벤트 기반). `a11y_click_node`는 기본 `fallback_tap: true`로 자동 좌표 탭 폴백합니다.
3. **연속 폼 입력 1액션 통합 (`set_text` + `click`) & 조건부 배치 (`a11y_batch` 50스텝)**  
   - 입력창 채우기 직후 버튼을 누르는 패턴(북앤라이프·옥션 등)은 **`a11y_set_text`** 에 **`then_click_text` / `then_click_desc` / `then_click_resource_id` / `then_click_node_id`** (필요 시 `then_click_wait_ms`, `diff_wait_until`/`diff_wait_gone`)를 함께 넘겨 **중간 대기 없이 1액션으로 입력+클릭+결과 diff까지** 끝내세요.
   - 다중 입력·카톡 전송 같은 연속 조작(최대 **50스텝**, 60초)은 **`a11y_batch`** (`return_final_tree: true`, `diff_wait_until`/`diff_wait_gone` 지원)로 묶어 1회 호출로 처리하세요. 스텝마다 **`if_text` / `if_desc` / `if_resource_id` / `if_not_text` / `if_wait_ms`** 조건 분기와 **`optional: true`** 를 지원해 `"노드 뜨면 클릭, 없으면 스킵"` 흐름을 1턴에 처리합니다(중간 스텝은 `include_diff: false` · `wait_ms: 0` 무지연 실행).
   - **복사 버튼 클릭 + 클립보드 1회 통합**: `"복사"` 버튼을 눌러 값을 긁어올 때는 `a11y_click_node(..., return_clipboard: true)`로 별도 `a11y_clipboard_get` 왕복을 없애고, 여러 개 연속 복사 시 **`a11y_batch`** 안에 `a11y_click_node(return_clipboard: true)` 또는 `a11y_clipboard_get` 스텝을 묶으면 응답의 **`clipboards`** 배열로 1턴에 모두 수집됩니다.
   - 바텀시트 WebView 등 스와이프가 창을 닫아버리는 화면에서 1회만 빠르게 스크롤할 때는 **`a11y_scroll(direction="down"|"up")`** (`ACTION_SCROLL_FORWARD`/`BACKWARD`, ~0.2초)를 사용하고, 20~50스텝 대형 배치 응답을 줄이려면 **`errors_only: true`** 로 실패 스텝만 받으세요. 스크롤 목록 수집은 **`a11y_read_list`** 를 사용합니다.
4. **단독 화면 조회(`unchanged` 요약 포함) & 1턴 종료 (`finish: true`)**  
   - 현재 화면만 처음 조회할 때는 `a11y_dump(format="compact", diff=true)`를 우선 사용하세요. systemui·Edge 패널 노드를 제외하고 대상 앱 트리만 빠르게 직렬화하려면 **`package_name`**(예: `"com.kakao.talk"` 또는 `"foreground"`)이나 **`exclude_systemui: true`**, 대형 화면 절삭은 **`max_nodes`** 를 함께 넘기세요. 화면 무변화(`unchanged: true`)여도 **`node_count`와 최근 트리 `summary`(최대 20줄)** 가 함께 반환되므로 `diff=false`로 재호출할 필요가 없습니다. 스크린샷이 필요하면 `format: "webp"` 또는 `return_screenshot: true`(기본 720px JPEG q=70)를 활용하세요.
   - 작업의 마지막 제어 도구 호출에는 반드시 **`finish: true`** 를 전달하세요(화면 점유·엣지라이팅·완료 알림 정리 + 후속 `ui_diff` 자동 생략). 가상 디스플레이까지 함께 닫으려면 **`finish: true, close_vd: true`** 를 같이 넘겨 별도 `a11y_virtual_display_close` 1턴을 생략하세요.

---

## 3. 디스플레이 모드 · 안전 · 루틴 규칙

- **앱 UI 설정 우선**: `a11y_launch_app` / `a11y_open_url`은 앱 UI에서 설정한 디스플레이 모드(`virtual` / `desktop` / `main`)와 창 표시 모드(`ON` / `알약` / `버블` / `OFF`)를 자동으로 따릅니다(사용자가 명시적으로 요청하지 않는 한 `a11y_virtual_display_visibility`로 창 표시를 임의 변경하지 마세요). 듀얼 메신저/워크 프로필 앱은 `a11y_launch_app(..., user_id=95)` 등으로 지정할 수 있고, 앱 실행 전 `a11y_inspect_deeplinks`로 딥링크 스킴을 미리 조회할 수 있습니다.
- **수동 개입 구간 (`a11y_guide_user`) & 스크린샷 저장/보호**:
  - 캡차·2FA·생체인증 등 사용자 조작이 필요할 때는 `a11y_guide_user`로 터치 통과 포인터와 드래그 가능한 안내 배너(`title`, `message`, `pointer_label`, `banner_x`/`banner_y`/`banner_position`)를 띄웁니다.
  - **화면 변화 자동 완료**: `watch_gone`(예: `"지문을 입력하세요"`) 또는 `watch_text`(예: `"캐시충전결과"`)를 넘기면 사용자가 `[완료]`를 따로 누르지 않아도 화면 전환 즉시 `completed` (`completed_by: "watch_gone" | "watch_text"`)로 자동 종료됩니다(가상 디스플레이 실행 중 Display 0 시스템 지문 다이얼로그 포함).
  - **슬림 배너 · 인플레이스 갱신 · 비동기 실행**: 간단한 안내는 `compact: true`, 다단계(`1/3 → 2/3`) 흐름은 `keep_open: true` + `action: "update"`/`"close"`로 깜빡임 없이 갱신합니다. HTTP/루틴 타임아웃을 피하려면 **`async: true`** (또는 `action: "start"`)로 배너만 즉시 띄워 반환받고 **`action: "status"`** 로 완료 여부(`showing` / `completed` / `cancelled` / `timeout`)를 비동기 조회하세요.
  - **비전 토큰 절약 — 온디바이스 OCR 우선 (`a11y_dump` → `a11y_ocr(from_screen=true)` → `a11y_screenshot`)**: `a11y_dump`에 텍스트가 비어 있는 이미지 배너·쿠폰 팝업·커스텀 뷰·WebView 화면을 만났을 때 바로 `a11y_screenshot`을 찍지 말고 **`a11y_ocr(from_screen=true)`**를 먼저 호출하세요. Google Play 서비스 ML Kit v2 온디바이스 OCR(한국어 `kor` 기본 / `eng`·`latin` / `jpn` / `chi` / `hin`·`devanagari` 5개 문자권)이 이미지를 LLM으로 전송하지 않고 텍스트와 **실제 화면 탭 좌표(`lines[].bounds`, `lines[].cx`, `lines[].cy`)**만 짧은 JSON으로 반환하므로 바로 `a11y_tap(cx, cy)`로 이어갈 수 있습니다. (첫 호출 시 언어 모델 자동 다운로드 중이면 `ocr_module_downloading`이 반환될 수 있으며 5~10초 후 재호출하면 됩니다.)
  - `a11y_screenshot`은 기본 `mask_passwords: true`로 비밀번호 필드를 검정 마스킹하며, 텍스트 없는 아이콘 버튼(`✕`·화살표 등)·색상/체크 상태·사진·캡차처럼 시각적 판단이 꼭 필요할 때만 사용하세요. 버튼 활성 색상·배지·경계선(벽) 등 특정 좌표의 색상/밝기만 확인하면 될 때는 이미지 토큰이 0인 초경량 **`a11y_pixel_color`**(`points` 최대 512좌표 배치, `radius` 평균 + `luma`/`min_luma`)를 우선 사용하세요. 영역 OCR만 필요하면 `a11y_ocr(from_screen=true, crop={...})` 또는 `a11y_screenshot(crop={...}, ocr=true, return_image=false)`를, 원본 해상도 크롭 저장 시에는 `save_path`와 `return_image: false`를 함께 전달하세요.
- **안전 가드 준수**: `RiskGuard`(송금·이체·민감 금융 작업 차단)나 앱 차단 정책에 걸린 작업은 우회하지 말고 사용자에게 안내합니다. 사용자가 볼륨 다운 3연타 킬스위치로 일시정지하면 즉시 중단합니다.
- **단독 실행 루틴 (`goja` JS) & 화면 리스 정책**: 반복 작업을 루틴으로 저장할 때는 로컬 스크립트에서 `include_diff`가 기본 `false`로 동작합니다. 화면을 쓰지 않는 루틴(`display_mode: "default"`)은 화면 리스 없이 즉시 실행되며, 화면 루틴은 **트리거(`trigger:*`) 충돌 시 즉시 건너뜀(`one_shot`/쿨다운 미소모)**, **예약 작업(`schedule`) 충돌 시 최대 60초 대기**합니다. 상세 스키마·리스 규칙·변환 가이드는 [`docs/ROUTINES.md`](./ROUTINES.md)를 따릅니다.
- **온디바이스 로컬 LLM (`a11y_local_llm` · `llama.cpp` Vulkan → OpenCL → CPU)**: 앱의 **`[설정 → 로컬 LLM]`**에서 추천 GGUF 모델 9종(Hammer 2.1 1.5B/3B, mcp-dispatch Qwen3 1.7B, Qwen 3 1.7B/4B, Qwen 2.5 1.5B, EXAONE 3.5 2.4B, Gemma 4 E2B/E4B 또는 사용자 GGUF)을 내려받으면 외부 API 키나 토큰 소모 없이 기기 내에서 추론할 수 있습니다(Vulkan → OpenCL → CPU 단계적 폴백, 첫 호출 시 지연 로드 및 유휴 자동 언로드). MCP 직접 호출과 `goja` 단독 루틴 안에서 **`call("a11y_local_llm", { action: "generate", system, prompt, max_tokens, temperature, json })`**로 알림 분류·JSON 추출·예외 팝업 판단을 자동화할 수 있으며, **`action: "agent"`(`prompt`, `max_steps`, 1~30·기본 6)**를 사용하면 로컬 LLM이 등록된 **전체 `a11y_*` MCP 툴**(핵심 15종 상세 스키마 + 전체 이름 카탈로그 + `a11y_find_tools` 온디맨드 스키마 조회, 필요 시에만 `a11y_dump` 수집, 자기 재귀 `a11y_local_llm` 제외)을 단계별로 직접 호출하는 온디바이스 에이전트 루프도 실행할 수 있습니다(상태 확인 `action: "status"`, 수동 해제 `action: "unload"`).

---

## 4. 복사용 AI 시스템 프롬프트

아래 블록을 AI 에이전트의 시스템 프롬프트나 세션 시작 메시지에 붙여넣어 바로 사용할 수 있습니다.

```text
A11yMCP로 안드로이드 기기를 제어할 때는 아래 규칙을 따르세요.
(전체 문서: https://github.com/djjproject/a11ymcp/blob/master/docs/AI_GUIDE.md)

0. 저장된 루틴 우선 재사용: 작업 시작 전 a11y_device_status의 saved_routines 또는 a11y_automation_list에서 일치하는 루틴이 있는지 먼저 확인하고, 있으면 앱을 직접 조작하지 말고 a11y_automation_run 1턴으로 실행하세요.
1. Keep-Alive·Gzip & 초경량 ui_diff 재사용: HTTP/1.1 Keep-Alive 영구 연결과 Accept-Encoding: gzip을 사용하고, 액션·앱 실행 응답의 ui_diff(기본 diff_interactive_only=true, 대형 화면은 diff_max_nodes 상한, 정적 텍스트가 필요할 때만 false)로 별도 a11y_dump 없이 바로 다음 액션을 실행하세요. 크롬 등 무거운 앱 콜드스타트는 a11y_launch_app/a11y_open_url(include_diff=false)로 패키지 진입을 먼저 확정한 뒤 diff_wait_until/diff_wait_gone으로 조기 반환받고, async=true는 이미 떠 있는 앱(웜스타트) 전환이나 직후 a11y_wait_for_node 대기 시에만 사용하세요.
2. WebView 로딩 조기 종료 & 1턴 대기: 로딩이 긴 화면은 고정 diff_wait_ms 대신 diff_wait_until(목표 텍스트) 또는 diff_wait_gone("로딩중..." 등)으로 조건 충족 즉시 ui_diff를 받으세요(최대 10000ms). 곧 뜰 버튼/입력창은 a11y_click_node(..., wait_ms=3000) / a11y_set_text(..., wait_ms=3000)로 1턴에 처리하세요.
3. 안정 키(@xxxxxxxx)·온디바이스 OCR 우선·1액션 폼·조건부 배치: 화면 갱신에도 유지되는 stable_key(@xxxxxxxx)나 resource_id/text를 우선 사용하고, 에러 응답에 자동 동봉되는 screen_summary로 별도 dump를 생략하세요. dump에 텍스트가 없는 이미지 배너·쿠폰 팝업·WebView는 a11y_screenshot으로 이미지 토큰을 쓰기 전에 a11y_ocr(from_screen=true, lang="kor"|"eng"|"jpn"|"chi"|"hin", 필요 시 crop={...})로 텍스트와 화면 탭 좌표(lines[].cx, cy)만 받아 바로 a11y_tap하고, 글자 없는 아이콘·색상·캡차 등 시각 판단이 꼭 필요할 때만 a11y_screenshot을 호출하세요. 입력+클릭은 a11y_set_text(then_click_*), 복사 버튼 값 수집은 a11y_click_node(return_clipboard=true), 다중 조작·연속 복사는 a11y_batch(최대 50스텝, if_text/if_not_text/optional/errors_only=true, a11y_clipboard_get 및 clipboards[] 지원), 바텀시트 1회 스크롤은 a11y_scroll(direction="down"|"up")을 사용하세요.
4. 단독 조회(패키지 필터·unchanged 요약) 및 1턴 종료·루틴 제안: 처음 화면 조회는 a11y_dump(format="compact", diff=true, package_name="foreground" 또는 대상 패키지명, 필요 시 max_nodes)로 systemui/Edge 패널을 빼고 받으세요(unchanged여도 summary 포함). 마지막 제어 호출에는 finish=true(VD도 닫을 때는 close_vd=true 추가)를 전달하고, 응답에 routine_suggestion이 오면 a11y_ai_traces(suggest_routines=true)로 반복 패턴을 루틴 저장하세요.
5. 고속 모드 사용자 인터랙션 3종 구분, 모드 전환 및 복귀 규칙:
   - 값·선택·승인 받기(메뉴 고르기·예/아니오·텍스트/숫자 입력): 채팅으로 되묻지 말고 a11y_dialog_choice / a11y_dialog_confirm / a11y_dialog_input 호출 (`input_type`: `text`(기본 한 줄)·`multiline`(줄 수 자동 확장)·`number`·`decimal`·`phone`·`password`·`pin`·`email`·`url` 지원, `bring_to_front` 생략=false → 현재 앱 위에 오버레이 팝업으로 바로 뜨고 A11yMCP로 화면 전환 안 됨, Shizuku 불필요).
   - 화면 조작 일시 위임(캡차·OTP·보안키패드·로그인): a11y_handover(reason="...", timeout_sec=120) 호출 (사용자가 [완료] 누르면 최신 ui_diff와 함께 즉시 제어권 복귀).
   - 특정 위치 포인터 안내·자동 전환 감지·다단계 안내: a11y_guide_user(title, message, watch_gone/watch_text, 긴 대기 시 async=true + action="status") 사용.
   - 전체 도구 필요 시 즉시 전환: 고속 모드(26종)에 없는 도구(루틴·예약·파일·셸·문자 등)가 필요하면 a11y_set_tool_mode(mode="default") 호출 후 tools/list를 다시 조회하고, 끝나면 mode="fast"로 복귀.
   - 작업 종료 및 앱 복귀: 마지막 제어 호출에 finish=true(VD는 close_vd=true) 전달. 원래 앱으로 돌아가려면 a11y_launch_app(package_name=원래앱, include_diff=false, finish=true), A11yMCP로 돌아가려면 a11y_return_to() 호출.
6. 온디바이스 로컬 LLM(a11y_local_llm): 단독 루틴(goja) 안에서 외부 API 없이 알림 분류·텍스트 요약·JSON 추출·예외 팝업 판단이 필요하면 call("a11y_local_llm", {action:"generate", system:"...", prompt:"...", max_tokens:128, temperature:0.2, json:true})를, 로컬 LLM에게 직접 기기·화면 제어까지 위임하려면 action:"agent"(prompt, max_steps=1~30, 등록된 전체 a11y_* 툴 동적 호출 + a11y_find_tools 지원)를 활용하세요(상태 확인 action:"status", 수동 해제 action:"unload"; 고속 모드에서는 a11y_set_tool_mode(mode="default") 후 호출).
```

---

## 5. 세부 문서 바로가기

- **[129개 MCP 도구 명세 (`docs/TOOLS.md`)](./TOOLS.md)** — Full 129개 / Lite 90개 전체 도구 및 파라미터
- **[REST API / 알림 Webhook (`docs/API.md`)](./API.md)** — `/api/*` HTTP 엔드포인트 및 HMAC 서명 Webhook 규격
- **[자동화 루틴 제작·변환 가이드 (`docs/ROUTINES.md`)](./ROUTINES.md)** — `goja` JS 런타임 API, 번들 JSON 가져오기, `.flo` 변환 규칙

## 고속 실행 · 안정화 옵션 & 내장 WebView (v2026.12.20-19 ~ 20)
- **비로그인 웹 조회는 `a11y_webview` 우선**: 크롬 콜드스타트(3~5초) 대신 `a11y_webview(action="open", url="...")`로 1초 내외에 본문 텍스트(`text`)와 주요 링크(`links`)를 바로 추출하세요. `click` / `eval` / `show_popup` / `close`도 지원합니다. (로그인 세션이 필요한 사이트는 기존 `a11y_open_url` + 크롬 VD 사용)
- **스플래시·로딩 대기**: `a11y_launch_app`·`a11y_open_url`은 기본으로 `wait_settled=true`(스플래시/게이트웨이 자동 통과)가 켜져 있습니다. 스피너가 끝날 때까지 기다려야 하면 `wait_loading=true`를 추가하세요(`a11y_click_node` 포함).
- **진단 플래그 & 포커스 요약**: `a11y_dump(format="compact")` 응답에 이상이 있을 때만 `diagnostics`(`active_application_unreadable`, `roots_empty`, `window_off_display`, `hierarchy_truncated`)가, 입력창 포커스가 있을 때만 `focus`(`editable`, `password`, `resource_id`, `text`)가 포함됩니다. `a11y_screenshot` 실패 시 `secure_window` / `rate_limited` / `invalid_display` / `timeout` 코드를 보고 불필요한 재시도를 피하세요.
- **MCP 보안 보호 3종 & 루틴 우회**: `안전` 탭의 위험 액션 가드·민감 액션 사전 승인·앱 화면 캡처 방지는 기본적으로 MCP 호출에만 적용되며, 로컬·예약 루틴은 기본 우회됩니다(사용자가 `루틴에서도 위 설정 따르기`를 켠 경우에만 루틴에도 동일 적용). 민감 액션 사전 승인이 켜진 경우 `a11y_click_node`가 `error_code: "user_declined"`를 반환할 수 있습니다.

- **작업 결과 요약 시트 (`a11y_result_sheet`)**: 긴 요약·쿠폰 코드 목록·루틴 완료 리포트를 사용자 화면 하단에 비블로킹 카드(우측 상단 `✕` 닫기 버튼, 오버레이 불가 시 알림 폴백)로 띄울 때 사용하세요. (고속 모드 26개에는 미포함)

- **캡차·OTP·보안키패드 돌파 (`a11y_handover`)**: 자동화로 풀 수 없는 캡차·2단계 인증·생체 로그인 화면을 만나면 `a11y_handover(reason="보안문자(캡차)를 입력해 주세요", timeout_sec=120)`를 호출하세요. 사용자 화면 상단에 터치를 방해하지 않는 배너가 뜨고, 사용자가 직접 완료 후 `[완료 (AI 이어하기)]`를 누르면 즉시 제어권이 돌아옵니다(`include_diff=true` 지원, 고속 모드 26개 포함).

### 고속 모드 (Fast Mode · 초경량 스키마) & 사용자 인터랙션/복귀 규칙 (`v2026.12.21-09 ~ 15`)
- **모든 디스플레이 모드 지원**: 고속 모드(`tool_mode: "fast"`)는 메인 화면(`main`)뿐만 아니라 **가상 디스플레이(`virtual`)·데스크톱(`desktop`)**에서도 즉시 활성화됩니다.
- **초경량 스키마 & 초압축 화면**: 고속 모드에서는 핵심 26개 도구만 필수 파라미터 위주로 축약해 노출하고, `a11y_dump` / `ui_diff`는 `1005:C "피자덕 광교점 | 배달팁 0원 | 배달 가능"` 형태의 숫자 인덱스 초압축 포맷(`exclude_systemui=true`, `max_nodes=60`)과 단축 대기(`settle_ms` 최대 120ms, 스플래시 최대 600ms)로 동작합니다. 클릭 가능한 매장·상품 카드의 하위 텍스트가 자동 병합되므로 `a11y_click_node(node_id=1005)`로 바로 누르면 되고, 카드 밖 정적 안내 문구까지 읽어야 할 때만 고속 모드를 유지한 채 `a11y_dump(interactive_only=false)`를 호출하세요.
- **고속 모드 사용자 인터랙션 3종 선택 기준 (채팅 되묻기 대신 기기 화면에서 즉시 응답 주고받기)**:

| 상황 | 권장 도구 | 동작 방식 및 장점 |
| :--- | :--- | :--- |
| **선택지·확인·텍스트 입력을 AI가 값으로 받을 때** (예: 메뉴 선택, 결제 승인, 수량 입력) | `a11y_dialog_choice`<br>`a11y_dialog_confirm`<br>`a11y_dialog_input` | `bring_to_front` 생략(기본 `false`) 시 **Shizuku 없이도 현재 앱 위 오버레이 팝업으로 즉시 표시**(A11yMCP로 앱 전환 없음)되고 선택값/입력값을 JSON으로 바로 반환 |
| **화면 조작을 사용자에게 잠시 넘길 때** (예: 캡차, OTP, 보안키패드, 로그인) | `a11y_handover` | 상단 비블로킹 배너만 띄워 사용자가 자유롭게 조작 후 `[완료 (AI 이어하기)]`를 누르면 **최신 `ui_diff`와 함께 즉시 제어권 복귀** |
| **특정 위치 포인터 안내·자동 전환 감지·다단계 안내** (예: 지문 인식, 특정 버튼 강조) | `a11y_guide_user` | 터치 통과 포인터 + 멀티라인 안내 배너. `watch_gone`/`watch_text`로 완료 버튼 없이 화면 전환 즉시 자동 종료(긴 대기는 `async: true` + `action: "status"`) |

- **작업 완료 후 앱 복귀**: 사용자 응답과 후속 조작이 끝나면 마지막 제어 호출에 **`finish: true`**(VD 사용 시 `close_vd: true`)를 전달하고, 작업 전 앱으로 돌아가야 하면 **`a11y_launch_app(package_name=원래앱, include_diff=false, finish=true)`**, A11yMCP 화면으로 돌아가야 하면 **`a11y_return_to()`**로 마무리하세요.
- **고속 ↔ 전체 모드 자율 전환 (`a11y_set_tool_mode`)**: 고속 모드(26종) 실행 중 루틴·예약·파일·셸·문자 등 전체 모드 도구가 필요해지면 AI가 직접 **`a11y_set_tool_mode(mode="default")`**를 호출하고 `tools/list`를 다시 조회해 전체 도구를 사용할 수 있습니다. 작업이 끝나면 **`a11y_set_tool_mode(mode="fast")`**로 다시 고속 모드로 복귀할 수 있습니다.

### 연결 트러블슈팅 (IPv6 · Tailscale Funnel 이중 인그레스)
- **IPv6 우선 타임아웃**: `*.ts.net` (Tailscale Funnel) 접속 시 `Connection timed out`이 발생하면 클라이언트 환경의 IPv6 라우팅 문제일 수 있으므로 **IPv4(`curl -4` 또는 Python `socket.AF_INET` 강제)**로 우선 연결하세요.
- **Funnel 인그레스 부분 장애 대응 (타임아웃 / 빈 응답 / 일시 401)**:
  - A11yMCP 연결이 타임아웃·빈 응답·예기치 않은 `401`로 실패하더라도 **즉시 폰 서버 장애나 자격증명 만료로 단정하지 마세요.** Tailscale Funnel은 이중화·부하 분산을 위해 보통 **2개 이상의 공개 인그레스 IPv4**를 DNS로 반환하므로, 그중 **한쪽 인그레스 노드만 장애**일 수 있습니다.
  - 아래 순서대로 확인하고 복구하세요:
    1. **동일 요청 1회 재시도**: DNS 순서가 바뀌거나 클라이언트가 다른 인그레스 노드로 붙어 즉시 성공할 수 있습니다.
    2. **인그레스 IP별 `/health` 개별 점검**: 그래도 실패하면 도메인의 IPv4 레코드를 조회한 뒤, 각 IP로 `--resolve`하여 상태를 확인합니다.
       ```bash
       # 예: dig +short <host>.ts.net A 로 IPv4 목록 확인 후 각 IP 점검
       curl -4 -sS -m 5 --resolve <host>.ts.net:443:<IP_1> https://<host>.ts.net/health
       curl -4 -sS -m 5 --resolve <host>.ts.net:443:<IP_2> https://<host>.ts.net/health
       ```
    3. **살아있는 IP로 작업 지속**: 한쪽 인그레스만 응답하면 **정상 응답한 IP로 `--resolve`(또는 IP 고정)해 기존 작업을 그대로 이어서 진행**하세요.
    4. **양쪽 모두 실패 시에만 폰/터널 문제로 보고**: 조회된 모든 인그레스 IP에서 `/health`가 실패할 때만 폰 A11yMCP 서버·네트워크·Funnel 터널 문제로 사용자에게 보고하세요.
- **재페어링 / OTP 요청 기준**: 재페어링이나 OTP 재발급은 **모든 인그레스 IP에서 연결이 실패하거나, 정상 인그레스에서도 `401`이 반복될 때만** 사용자에게 요청하세요.
