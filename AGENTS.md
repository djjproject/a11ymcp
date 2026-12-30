# `a11ymcp` 에이전트 작업 규칙 (Working Rules)

새로운 세션을 시작할 때는 작업 전에 반드시 이 파일(`AGENTS.md`)과 `ARCHITECTURE_AND_HANDOFF.md`를 먼저 읽고 규칙을 따릅니다.

## 1. 커밋 · 문서 · Lite 동기화 (반복 요청 규칙)
- **기능 단위 커밋 & 언어 규칙**: 하나의 기능이나 수정을 구현·검증할 때마다 기능 단위로 바로 커밋합니다(여러 기능을 한꺼번에 몰아서 커밋하지 않음). **git 커밋 메시지, annotated tag, GitHub Release 노트는 모두 영어**로 작성합니다.
- **Lite 동시 반영**: Full 버전에 기능을 추가하거나 수정할 때 Lite 버전(`AndroidManifest.lite.xml`, `McpToolConfig.isLiteFlavor()`)에도 반영 가능한 내용은 누락 없이 함께 반영합니다.
- **문서 동시 업데이트**: 기능·UI·권한·도구가 변경되면 `README.md`, `README.ko.md`, `ARCHITECTURE_AND_HANDOFF.md`, `docs/index.html`, `docs/en/index.html`을 함께 최신화합니다.
- **MCP 도구 수 일치**: 문서 내 MCP 도구 수 표기는 실제 코드(`McpHttpServer.java` / `McpToolConfig.java`)와 반드시 일치시킵니다 (현재 Full **131개** + 게이트웨이 3도구 / Lite **90개**).

## 2. 빌드 · 설치 · 릴리즈 규칙
- **온디바이스 빌드 및 스크립트 보존**: APK 빌드는 `bash build_apk.sh`(필요 시 `APP_VERSION_NAME`, `APP_VERSION_CODE` 환경변수 주입)로 서명된 Full(`a11ymcp-full.apk`, `a11ymcp.apk`)과 Lite(`a11ymcp-lite.apk`) arm64-v8a APK를 함께 생성합니다. `versionCode`는 로컬·CI 모두 `build_apk.sh`의 `git rev-list --count HEAD + 200`으로 통일되어 있으므로 별도 오프셋을 수동 주입하거나 `release.yml`에 중복 가산하지 않습니다(`git clone --depth 1` 등 얕은 클론 금지 / `fetch-depth: 0` 유지, 여러 환경에서 동시 작업 시 `git pull --rebase` 사용). Termux 호환성을 위해 `build_apk.sh`는 임의로 수정하지 않으며, 빌드 후 `apksigner verify`로 서명을 검증합니다.
- **릴리즈 버전·태그 및 APK 분리**: `VERSION`은 KST 기준 `YYYY.MM.DD-NN` 형식을 사용합니다. **APK 파일(`a11ymcp.apk`, `a11ymcp-full.apk`, `a11ymcp-lite.apk`)은 `.gitignore` 처리되어 git 커밋에 포함하지 않고 GitHub Release 자산으로만 배포**합니다. 릴리즈 시 `VERSION` 갱신 후 **영문 annotated tag(`git tag -a vYYYY.MM.DD-NN -m "- Key changes..."`)만 푸시**해 `.github/workflows/release.yml`의 CI가 공식 키스토어(`secrets.KEYSTORE_BASE64`)로 서명된 Full/Lite APK와 릴리즈 노트를 자동 발행하도록 합니다. **로컬 VM의 임시 키로 빌드한 APK를 GitHub Release에 수동 업로드하지 않습니다**(서명 불일치 및 CI 빌드 스킵 방지).
- **요청 범위 준수**: 사용자가 "빌드만", "설치만", "어멘드", "새 커밋·릴리즈"를 구분해 요청하면 지시한 범위만 정확히 수행합니다.
- **테스트 전 푸시 금지**: 사용자가 직접 기기에서 테스트하기 전에는 **커밋·빌드·설치까지만** 진행하고, `git push` 및 릴리즈 태그는 테스트 확인 후에만 실행합니다.
- **로컬 기기 항상 설치**: 사용자가 `"빌드만"` 등으로 제외하지 않는 한, 빌드·커밋 후에는 항상 로컬 기기(`127.0.0.1:5555`)에 `adb -s 127.0.0.1:5555 install -r a11ymcp-full.apk`로 설치까지 완료합니다. (단, 실행 중인 가상 디스플레이(PiP) 작업이 있으면 앱 프로세스가 재시작됨을 유의)

## 3. UI/UX · 설정 동작 기준
- **중복 정보 제거**: 상단 상태 배너 등에 이미 표시되는 동일 상태 정보는 하위 카드에 중복으로 넣지 않습니다.
- **기능별 카드 분리·정렬**: 관련 기능끼리 카드를 분리하고, 세그멘티드 컨트롤·버튼 등 요소 간 크기·여백·간격을 맞춥니다.
- **간결한 명칭**: 카드·메뉴 라벨에 불필요한 접두사/단어(`a11y`, `설정` 등)를 중복 표기하지 않습니다.
- **앱 설정 우선**: `a11y_launch_app` / `a11y_open_url`은 항상 앱 UI의 창 표시 설정(`ON`/`알약`/`버블`/`OFF`)을 최우선으로 따르도록 유지(`show_window` 오버라이드 제거)하고, AI용 페어링 프롬프트 문구는 임의로 길게 바꾸지 않습니다.
- **타 앱 시안·레퍼런스 반영 원칙**: 사용자가 다른 앱(삼성 모드 및 루틴 등)의 화면 시안을 참고 자료로 전달할 때는 해당 앱의 레이아웃·색상·불필요한 부가 기능을 그대로 복제하지 않고, **핵심 기능과 흐름만 추출해 A11yMCP 자체 Material 3 UI 기준**(`colBg`/`colSurface`/`colOutline`/`colPrimary` 팔레트, 카드, 세그먼트 필, 아웃라인 입력칸)으로 재설계합니다.
- **전체화면 에디터·피커 표준 규격**: 상단 우측에는 원형 `✕` 닫기 버튼(`36dp`)만 두고, `취소`·`완료`(또는 `저장`) 2개 풀폭 필 버튼은 하단 액션바에 나란히 배치합니다.
- **아이콘·텍스트 정렬 마감**: 검색·현위치 등 액션 아이콘은 유니코드 기호(`◎`, `🔍` 등) 대신 표준 Material 벡터 드로어블(`ic_search.xml`, `ic_my_location.xml` 등)을 사용하고, 한 줄 `EditText`는 `Gravity.CENTER_VERTICAL` + `includeFontPadding(false)`로 세로 중앙 정렬을 맞춥니다.
- **루틴 제목 이모지 규칙**: 자동화 루틴 생성·변환 시 목록에서 직관적으로 구분되도록 제목 맨 앞에 대표 이모지(예: `🎫 팔라고 메이커`)를 붙입니다.

## 4. 토큰 절감 · 고속 실행 · 코드 탐색 규칙
- **저장된 루틴 우선 재사용**: 반복 작업 실행 전 `a11y_device_status`의 `saved_routines` 또는 `a11y_automation_list`를 먼저 확인해 일치하는 루틴이 있으면 `a11y_automation_run` 1턴으로 실행합니다.
- **셀렉터 우선 조작**: 좌표 `a11y_tap`보다 `a11y_click_node`/`a11y_set_text`(`resource_id`·`text`·`desc`·`node_id`)를 우선 사용해 `a11y_ai_traces` 기록과 `goja` 루틴의 재사용성을 높입니다.
- **HTTP/1.1 Keep-Alive 연결 재사용**: A11yMCP HTTP 서버는 `Connection: keep-alive` + `TCP_NODELAY`를 지원하므로, 클라이언트/스크립트는 매 호출마다 새 TCP/TLS 연결을 열지 말고 영구 세션(`requests.Session`, `httpx.Client`, `http.Agent({ keepAlive: true })`)을 재사용합니다.
- **액션 응답 `ui_diff` 재사용 (턴 수 절감, `diff_interactive_only: true` 지원)**: 외부 MCP 클라이언트에서 `a11y_tap`·`a11y_double_tap`·`a11y_long_press`·`a11y_swipe`·`a11y_pinch_zoom`·`a11y_click_node`·`a11y_set_text`·`a11y_global_action`·`a11y_scroll_to`·`a11y_launch_app`·`a11y_open_url`은 기본적으로 `include_diff: true`로 동작해 이벤트 기반 안정화 대기(`settle_ms`, `diff_wait_ms`로 0~3000ms 조절 가능, 기본 450ms) 직후의 `ui_diff`(변경분 또는 새 화면 전체 컴팩트 트리)를 응답에 동봉합니다. 액션·앱 실행 직후 별도 `a11y_dump`를 반복 호출하지 말고 응답의 `ui_diff`를 바로 활용해 다음 액션을 결정합니다(기본 `diff_interactive_only: true`·단축 대기 `250ms`/`300ms`; 느린 WebView/API 전환은 `diff_wait_until`/`diff_wait_gone` 조건부 조기 종료(최대 10000ms) 활용; 폼 입력+클릭은 `a11y_set_text`의 `then_click_*`로 1액션 통합; 조건부 다스텝은 `a11y_batch`(최대 50스텝, `if_text`/`if_not_text`/`optional`) 활용; `a11y_dump(diff=true)` `unchanged` 시 `summary` 재사용; 긴 수동 개입은 `a11y_guide_user(async=true)` + `action='status'` 비동기화).
- **MCP 토큰 절감 & 이벤트 기반 대기**: 단독 조회 시 `a11y_dump`는 `format: "compact"`, `diff: true`, 대상 앱만 직렬화하는 `package_name`/`exclude_systemui`, 대형 화면 절삭 `max_nodes`를 우선 사용하고, 무거운 앱·브라우저 콜드스타트는 `a11y_launch_app`/`a11y_open_url(include_diff=false)`로 진입 확정 후 `diff_wait_until`/`diff_wait_gone`을 사용하고, `async=true`는 웜스타트 전환이나 직후 `a11y_wait_for_node` 대기 시에만 사용, 복사 버튼 값 수집은 `a11y_click_node(return_clipboard=true)` 또는 `a11y_batch`(`a11y_clipboard_get`·`clipboards[]`), 연속 조작은 `a11y_batch`(`steps[].tool` enum 스키마 노출, `diff_max_nodes`), 목록 수집은 `a11y_read_list`, 반복 패턴 루틴화는 `a11y_ai_traces(suggest_routines=true)`를 활용합니다. `a11y_wait_for_node`·`a11y_scroll_to`·`a11y_read_list`·`a11y_launch_app`은 `onAccessibilityEvent` 기반으로 즉시 깨어나므로 불필요한 고정 `sleep` 대신 우선 활용합니다.
- **부분 읽기**: 코드베이스 탐색 시 전체 파일을 무작정 읽지 말고 `grep -rn` 등으로 위치를 먼저 찾은 뒤 필요한 줄 범위만 읽습니다.

### v2026.12.20-19 ~ 20 업데이트 요약
- Full **129개** (+ 3-tool gateway) / Lite **90개** (`a11y_pixel_color` 추가).
- 고속 모드(`McpToolConfig.isPhoneUseFastModeActive`, 메인·가상·데스크탑 전 디스플레이 지원) 시 핵심 26개 도구만 초경량 스키마로 MCP 노출.
- 엔진 안정화: `wait_settled`(스플래시 통과), `wait_loading`(`ProgressBar` 소멸), 자체 오버레이/창이동(`windowMoving`) 필터, `diagnostics` + `focus` 요약, 스크린샷 표준 에러 코드, `DeviceControlHelper` 앱 목록 핑거프린트 캐시.
- UX/안전성: `PermissionGuideActivity` (PiP 권한 가이드), `SensitiveActionGuard` + `SensitiveActionConfirmActivity` (기본 OFF, MCP 전용), `DomWebViewHelper` + `DomWebViewPopupActivity` (`a11y_webview`).

- **v2026.12.20-22**: `accessibility_service_config.xml`에 `android:isAccessibilityTool="true"` 추가, 배터리 최적화 제외 3단계 폴백, PiP 접근성 설정 하이라이트(`:settings:fragment_args_key`), `TaskResultSheetHelper` (`a11y_result_sheet`, Full **128개** / Lite **89개**).

- **v2026.12.20-23**: `HumanHandoverHelper` (`a11y_handover`, 폰유즈 고속 모드 21개 포함), `EdgeLightingOverlay` 1탭 `[■ 중지]` 긴급 정지 칩, Android 13+ 제한된 설정 허용(앱 정보) 버튼 (Full **128개** / Lite **89개**).

### v2026.12.21-01 ~ 15 업데이트 요약
- **커밋/태그 언어 규칙**: git 커밋 메시지, annotated tag, GitHub Release 노트는 모두 **영어**로 작성(2026-12-28 변경). `README.md`/`README.ko.md`에는 별도 "최근 추가 기능" 변경 이력 섹션을 두지 않음.
- **화면 리스 & 수동 루틴 안정화**: 비화면 루틴 리스 우회, 트리거 즉시 스킵, 예약 60초 대기, 수동(`user`) 실행 시 유휴 AI 리스 즉시 선점 + `inFlight` 3초 대기 + `TsnetBridge.ensureLoaded()` + `McpBridgeService` 서버 자동 기동/실패 토스트.
- **고속 모드 26종 전면 개편**: 전 디스플레이 모드 지원, 초경량 스키마·초압축 덤프(클릭 카드 하위 텍스트 자동 병합), 멀티라인 `UserGuideOverlay`, `tsnet` 프록시 플러시 튜닝, `a11y_set_tool_mode` 자율 전환.
- **UI/UX·완료음**: 가상 디스플레이 4단 창 표시(`ON/알약/버블/OFF`), `PiP로` 복귀 데드락 수정 및 `✕` 제거(길게 누르기 숨김), 스테레오 완료음 3종(`글래스`/`벨벳`/`펄스`/`OFF`, 출력 `0.30`) + 확장된 진동 패턴.

### v2026.12.23-06 ~ v2026.12.24-02 업데이트 요약
- **자동화·도구**: `ScriptToolGuardConfig` (`자동화 → 루틴 설정` 8종 토글), `a11y_pixel_color` (Full **129개** / Lite **90개**), `a11y_dialog_input` 입력 형식(`input_type`, `multiline` 자동 확장, `min_lines`/`max_lines`).
- **위젯·안정화·보안**: Full 전용 Shizuku 글래스 위젯(2×1 필 + 1×1 스쿼클), Shizuku 재시작 후 VD 자동 복구(`VirtualDisplayOverlay` 다중 풀 + `ShellBackendRegistry` 자동 복귀), `안전` 탭 MCP 보안 보호 3종 서브 박스 + `루틴에서도 위 설정 따르기` 토글(기본 OFF=루틴 자동 통과).
- **ART 분할 · MMS 첨부 · Funnel TLS 캐시 (`v2026.12.24-02+`)**: `McpHttpServer.executeToolInner` 3분할(ART 16,384 상한 해소), `shizuku_exec` `command` 별칭·`missing_cmd` 검증, `tsnet_jni.go` Funnel TLS 6시간 메모리 캐시 및 `http.Server` `ReadHeaderTimeout`(15초)·`IdleTimeout`(120초), `a11y_send_sms` MMS 첨부파일 전송(`attachments`/`attachment`/`subject`/`mms`/`compress_image` + OMA MMS 1.2 PDU 인코더).
