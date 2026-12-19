# A11yMCP — AI 에이전트 통합 가이드 (Single-Link Reference)

> AI 에이전트가 A11yMCP 서버에 연결해 안드로이드 기기를 **최소 턴·최소 토큰·최고 속도**로 제어하기 위한 단일 기준 문서입니다.  
> 이 문서 링크 하나만 AI 컨텍스트나 시스템 프롬프트에 전달하면 연결·고속 제어·안전 규칙과 세부 문서를 모두 참조할 수 있습니다.

---

## 1. 연결 · 인증 요약

- **MCP 엔드포인트**: `POST /mcp` (JSON-RPC 2.0) — 3도구 게이트웨이 모드는 `POST /mcp?mode=gateway` (또는 앱 설정 **MCP 3-도구 게이트웨이 모드** ON)
  - **토큰·초기 응답(TTFT) 절감**: 123개 전체 스키마 대신 3개 도구만 노출해 매 턴 프롬프트 토큰과 응답 지연을 크게 줄입니다. 먼저 `a11y_catalog({"query": "click"})` 또는 `a11y_catalog({"tool": "a11y_click_node"})`로 스키마를 조회한 뒤, 읽기는 `a11y_read({"tool": "a11y_dump", "arguments": {"interactive_only": true}})`, 제어는 `a11y_action({"tool": "a11y_click_node", "arguments": {"text": "확인"}})`으로 호출합니다.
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
   - 이전에 실행했던 작업 흐름을 참고하거나 루틴으로 변환하려면 `a11y_ai_traces`로 최근 100개 AI 실행 기록을 검색하고 `trace_id`로 스텝·자동 생성 `goja` 코드를 읽어 다듬은 뒤 `a11y_automation_save`로 저장할 수 있습니다.
1. **액션·앱 실행 응답의 `ui_diff` 바로 재사용 (별도 `a11y_dump` 생략)**  
   - 외부 MCP 클라이언트에서 아래 도구는 기본 `include_diff: true`로 동작합니다.  
     `a11y_launch_app`, `a11y_open_url`, `a11y_tap`, `a11y_double_tap`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text`, `a11y_global_action`, `a11y_scroll_to`
   - 실행 성공 시 `onAccessibilityEvent` 기반 안정화 대기(`settle_ms`) 직후의 **`ui_diff`**(변경 diff 또는 전환된 화면의 전체 compact 트리 + 최신 `node_id`)가 응답에 동봉됩니다.
   - 따라서 액션 직후 습관적으로 `a11y_dump`를 다시 호출하지 말고, 응답의 `ui_diff`를 읽어 바로 다음 액션을 실행하세요.
   - **초경량 `ui_diff` (`diff_interactive_only: true`)**: 텍스트/장식 노드를 빼고 클릭·입력·스크롤 가능한 컨트롤만 diff로 받으려면 액션에 `diff_interactive_only: true`(또는 `interactive_only: true`)를 넘기세요. 응답 크기와 파싱·토큰을 크게 줄일 수 있습니다.
   - **셀렉터 우선 조작 (좌표 `a11y_tap` 최소화)**: 버튼·입력창 조작 시 좌표(`a11y_tap`)보다 `a11y_click_node` / `a11y_set_text`(`resource_id` → `text` → `desc` → `node_id` 순)를 우선 사용하세요. 같은 텍스트 버튼이 여러 개일 때는 `match_index`(0부터 시작)로 N번째를 정확히 지정할 수 있으며 응답에 `matched_count`가 포함됩니다. 클릭이 안 먹으면 `fallback_tap: true`로 자동 좌표 탭 폴백되며, `a11y_ai_traces` 기록과 `goja` 루틴도 화면 변화에 강한 셀렉터로 남습니다.
2. **느린 화면 · WebView · 네트워크 로딩 대응 (`diff_wait_ms` & `a11y_wait_for_node`)**  
   - 기본 안정화 대기 상한은 `450ms`입니다. 로딩이 긴 WebView·결제/검색 결과 화면을 여는 액션에는 `diff_wait_ms`(0~3000ms, 예: `1200`~`2000`)를 지정하세요.
   - 응답의 `ui_diff`가 아직 로딩 전(`unchanged: true` 또는 스피너)이면 `a11y_click_node(..., wait_ms: 3000)` 또는 `a11y_set_text(..., wait_ms: 3000)`으로 **대기+실행을 1턴에 통합**하거나 `a11y_wait_for_node`로 대기하세요(`40ms` 접근성 이벤트 기반으로 즉시 깨어납니다). `a11y_click_node`는 기본 `fallback_tap: true`로 `ACTION_CLICK` 실패 시 노드 중심 좌표 탭으로 자동 폴백합니다.
3. **왕복 턴·토큰 최소화**  
   - 정해진 연속 조작(최대 20스텝)은 **`a11y_batch`** (`return_final_tree: true`)로 묶어 1회 호출로 처리하세요. 뜰 수도/안 뜰 수도 있는 안내·광고 팝업 닫기는 스텝에 **`optional: true`** 를 지정하면 실패해도 배치가 중단되지 않고 다음 스텝으로 이어집니다(`a11y_batch` 중간 스텝은 자동으로 `include_diff: false`로 고속 실행).
   - 스크롤 목록 수집은 **`a11y_read_list`** 를 사용하세요.
   - 연타·단순 스크롤 등 중간 화면 확인이 필요 없는 호출에는 `include_diff: false`를 전달해 불필요한 대기와 토큰을 줄이세요.
4. **단독 화면 조회 & 작업 종료 (`finish: true`)**  
   - 현재 화면만 처음 조회할 때는 `a11y_dump(format="compact", diff=true)`를 우선 사용하세요(클릭·입력 요소만 극소 토큰으로 보려면 `interactive_only: true`, 화면 무변화 시 캐시로 1ms 이내 반환). 스크린샷이 필요하면 `format: "webp"` 또는 `return_screenshot: true`(기본 720px JPEG q=70)를 활용하세요.
   - 작업의 마지막 제어 도구 호출에는 반드시 **`finish: true`** 를 전달하세요(화면 점유·엣지라이팅·완료 알림 정리 + 후속 `ui_diff` 자동 생략). 가상 디스플레이까지 함께 닫으려면 **`finish: true, close_vd: true`** 를 같이 넘겨 별도 `a11y_virtual_display_close` 1턴을 생략하세요.

---

## 3. 디스플레이 모드 · 안전 · 루틴 규칙

- **앱 UI 설정 우선**: `a11y_launch_app` / `a11y_open_url`의 `show_window` 등 디스플레이 옵션은 사용자가 명시하지 않으면 생략해 앱 UI 설정(`virtual` / `desktop` / `main`)을 그대로 따릅니다. 듀얼 메신저/워크 프로필 앱은 `a11y_launch_app(..., user_id=95)` 등으로 지정할 수 있고, 앱 실행 전 `a11y_inspect_deeplinks`로 딥링크 스킴을 미리 조회할 수 있습니다.
- **수동 개입 구간 (`a11y_guide_user`) & 스크린샷 저장/보호**:
  - 캡차·2FA·생체인증 등 사용자 조작이 필요할 때는 `a11y_guide_user`로 터치 통과 포인터와 드래그 가능한 안내 배너(`title`, `message`, `pointer_label`, `banner_x`/`banner_y`/`banner_position`)를 띄웁니다.
  - **화면 변화 자동 완료**: `watch_gone`(예: `"지문을 입력하세요"`) 또는 `watch_text`(예: `"캐시충전결과"`)를 넘기면 사용자가 `[완료]`를 따로 누르지 않아도 화면 전환 즉시 `completed` (`completed_by: "watch_gone" | "watch_text"`)로 자동 종료됩니다(가상 디스플레이 실행 중 Display 0 시스템 지문 다이얼로그 포함).
  - **슬림 배너 & 깜빡임 없는 연속 갱신**: 간단한 안내는 `compact: true`로 한 줄 미니 배너를 쓰고, 다단계(`1/3 → 2/3`) 흐름은 `keep_open: true`로 오버레이를 유지한 채 다음 호출 또는 `action: "update"`/`"close"`로 텍스트·포인터만 인플레이스 갱신하세요.
  - `a11y_screenshot`은 기본 `mask_passwords: true`로 비밀번호 필드를 검정 마스킹하며, 루틴 등에서 원본 해상도 크롭 파일을 기기에 바로 저장할 때는 `save_path`와 `return_image: false`를 함께 전달하세요(확장자 기반 포맷 추론·원자적 저장·갤러리 MediaStore 스캔 자동 처리).
- **안전 가드 준수**: `RiskGuard`(송금·이체·민감 금융 작업 차단)나 앱 차단 정책에 걸린 작업은 우회하지 말고 사용자에게 안내합니다. 사용자가 볼륨 다운 3연타 킬스위치로 일시정지하면 즉시 중단합니다.
- **단독 실행 루틴 (`goja` JS)**: 반복 작업을 루틴으로 저장할 때는 로컬 스크립트에서 `include_diff`가 기본 `false`로 동작합니다. 상세 스키마와 변환 규칙은 [`docs/ROUTINES.md`](./ROUTINES.md)를 따릅니다.

---

## 4. 복사용 AI 시스템 프롬프트

아래 블록을 AI 에이전트의 시스템 프롬프트나 세션 시작 메시지에 붙여넣어 바로 사용할 수 있습니다.

```text
A11yMCP로 안드로이드 기기를 제어할 때는 아래 규칙을 따르세요.
(전체 문서: https://github.com/djjproject/a11ymcp/blob/master/docs/AI_GUIDE.md)

0. 저장된 루틴 우선 재사용: 작업 시작 전 a11y_device_status의 saved_routines 또는 a11y_automation_list에서 일치하는 루틴이 있는지 먼저 확인하고, 있으면 앱을 직접 조작하지 말고 a11y_automation_run 1턴으로 실행하세요.
1. Keep-Alive·Gzip & 액션 응답 ui_diff 재사용: HTTP/1.1 Keep-Alive 영구 연결과 Accept-Encoding: gzip을 사용하고, a11y_launch_app·a11y_open_url·a11y_tap·a11y_click_node·a11y_set_text·a11y_swipe·a11y_global_action·a11y_scroll_to 응답의 ui_diff로 별도 a11y_dump 없이 바로 다음 액션을 실행하세요. 클릭·입력 요소만 가볍게 받으려면 diff_interactive_only=true를 넘기세요.
2. 느린 화면·WebView 1턴 처리: 로딩이 긴 화면은 diff_wait_ms(1200~2000)를 지정하고, 곧 뜰 버튼/입력창은 a11y_click_node(..., wait_ms=3000) 또는 a11y_set_text(..., wait_ms=3000)로 대기+실행을 1턴에 끝내세요(단독 대기는 이벤트 기반 a11y_wait_for_node).
3. 셀렉터 우선 및 배치·목록 최소화: 좌표(a11y_tap)보다 a11y_click_node/a11y_set_text(resource_id·text·desc·node_id)를 우선 사용하세요. 고정 연속 조작은 a11y_batch(return_final_tree=true, 조건부 팝업은 optional=true), 목록 수집은 a11y_read_list를 쓰고, 중간 확인이 불필요한 액션은 include_diff=false를 전달하세요.
4. 단독 조회 및 1턴 종료: 처음 화면 조회는 a11y_dump(format="compact", diff=true, 필요 시 interactive_only=true), 마지막 제어 호출에는 finish=true(VD도 닫을 때는 close_vd=true 추가)를 전달해 종료·VD 닫기·ui_diff 생략을 1턴에 끝내세요.
5. 수동 개입 고속 처리(a11y_guide_user): 지문·캡차 구간에는 watch_gone/watch_text를 지정해 화면 전환 시 [완료] 탭 없이 자동 완료하고, 간단한 안내는 compact=true, 연속 단계는 keep_open=true + action="update"/"close"로 깜빡임 없이 갱신하세요.
```

---

## 5. 세부 문서 바로가기

- **[123개 MCP 도구 명세 (`docs/TOOLS.md`)](./TOOLS.md)** — Full 123개 / Lite 84개 전체 도구 및 파라미터
- **[REST API / 알림 Webhook (`docs/API.md`)](./API.md)** — `/api/*` HTTP 엔드포인트 및 HMAC 서명 Webhook 규격
- **[자동화 루틴 제작·변환 가이드 (`docs/ROUTINES.md`)](./ROUTINES.md)** — `goja` JS 런타임 API, 번들 JSON 가져오기, `.flo` 변환 규칙
