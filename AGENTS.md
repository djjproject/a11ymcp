# `a11ymcp` 에이전트 작업 규칙 (Working Rules)

새로운 세션을 시작할 때는 작업 전에 반드시 이 파일(`AGENTS.md`)과 `ARCHITECTURE_AND_HANDOFF.md`를 먼저 읽고 규칙을 따릅니다.

## 1. 커밋 · 문서 · Lite 동기화 (반복 요청 규칙)
- **Lite 동시 반영**: Full 버전에 기능을 추가하거나 수정할 때 Lite 버전(`AndroidManifest.lite.xml`, `McpToolConfig.isLiteFlavor()`)에도 반영 가능한 내용은 누락 없이 함께 반영합니다.
- **문서 동시 업데이트**: 기능·UI·권한·도구가 변경되면 `README.md`, `README.en.md`, `ARCHITECTURE_AND_HANDOFF.md`, `docs/index.html`을 함께 최신화합니다.
- **MCP 도구 수 일치**: 문서 내 MCP 도구 수 표기는 실제 코드(`McpHttpServer.java` / `McpToolConfig.java`)와 반드시 일치시킵니다 (현재 Full **81개** / Lite **50개**).

## 2. 빌드 · 설치 · 릴리즈 규칙
- **온디바이스 빌드**: APK 빌드는 Termux에서 `bash build_apk.sh`를 실행해 서명된 Full(`a11ymcp-full.apk`)과 Lite(`a11ymcp-lite.apk`)를 함께 생성합니다.
- **릴리즈 버전·태그**: `VERSION`은 KST 기준 `YYYY.MM.DD-NN` 형식을 사용하고, 릴리즈 시 반드시 annotated tag(`git tag -a vYYYY.MM.DD-NN -m "- 주요 변경사항..."`)로 **한글 주요 변경사항**을 작성해 푸시합니다(`.github/workflows/release.yml`이 태그 메시지를 릴리즈 노트의 `### 주요 변경사항`에 반영함).
- **요청 범위 준수**: 사용자가 "빌드만", "설치만", "어멘드", "새 커밋·릴리즈"를 구분해 요청하면 지시한 범위만 정확히 수행합니다.
- **기기 설치 주의**: 폰(`127.0.0.1:5555`)에 APK를 재설치하면 앱 프로세스가 재시작되어 실행 중인 가상 디스플레이(PiP) 작업이 끊기므로, 작업 중일 때는 확인 후 설치합니다.

## 3. UI/UX · 설정 동작 기준
- **중복 정보 제거**: 상단 상태 배너 등에 이미 표시되는 동일 상태 정보는 하위 카드에 중복으로 넣지 않습니다.
- **기능별 카드 분리·정렬**: 관련 기능끼리 카드를 분리하고, 세그멘티드 컨트롤·버튼 등 요소 간 크기·여백·간격을 맞춥니다.
- **간결한 명칭**: 카드·메뉴 라벨에 불필요한 접두사/단어(`a11y`, `설정` 등)를 중복 표기하지 않습니다.
- **앱 설정 우선**: `show_window` 등 MCP 옵션은 생략 시 앱 UI 설정을 그대로 따르도록 유지하고, AI용 페어링 프롬프트 문구는 임의로 길게 바꾸지 않습니다.

## 4. 토큰 절감 · 코드 탐색 규칙
- **MCP 토큰 절감**: UI 제어 시 `a11y_dump`는 `format: "compact"`와 `diff: true`를, 연속 조작은 `a11y_batch`를, 목록 수집은 `a11y_read_list`를 우선 사용합니다.
- **부분 읽기**: 코드베이스 탐색 시 전체 파일을 무작정 읽지 말고 `grep -rn` 등으로 위치를 먼저 찾은 뒤 필요한 줄 범위만 읽습니다.
