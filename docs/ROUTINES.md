# A11yMCP 자동화 루틴 제작 가이드 (`goja` JavaScript)

A11yMCP는 내장 **`goja` (ES5.1 / ES6+ JavaScript)** 엔진으로 AI 없이 단독 실행되는 자동화 루틴을 지원합니다.  
현재 앱의 `자동화 루틴` 탭 UI에는 `편집`과 `가져오기(JSON)`만 제공되므로, **새 루틴 생성은 아래 방법 중 하나**로 진행합니다.

- **방법 1 (권장)**: AI 에이전트에 요구사항 또는 기존 **오토메이트(`.flo`) / Python(`.py`)** 파일을 전달해 디코딩 후 `goja` JS로 변환 → `a11y_script_run` 검증 → `a11y_automation_save`로 저장
- **방법 2**: 루틴 백업 JSON을 직접 작성해 `자동화 루틴` 탭 우측 상단 **`가져오기`**로 등록

---

## 1. 런타임 스펙 및 제약

| 항목 | 제한 / 기본값 | 설명 |
| :--- | :--- | :--- |
| 스크립트 엔진 | `goja` (ES5.1 / ES6+) | Python 직접 실행 불가 (JS로 변환 필요) |
| 코드 크기 제한 | 최대 **512KB** (UTF-8) | 초과 시 `code exceeds 512KB limit` 반환 |
| 타임아웃 (`timeout_sec`) | 기본 `0` (무제한) 또는 `>= 5` | 초 단위 지정 |
| 로그 버퍼 (`log(...)`) | 최대 **200줄** (앱 최근 로그 50줄 캐시) | 루틴 실행 결과 및 앱 로그 탭에서 확인 |
| 영속 KV 저장소 (`getVar`/`setVar`/`listVars`) | **SQLite (키·용량 제한 없음)** | 필요 시 1건씩 온디맨드 RPC 조회·저장, 실행 간 상태 유지 |
| 서브루틴 중첩 (`runRoutine`) | 최대 깊이 **8** | 동일 `goja` 컨텍스트에서 실행(데드락 없음) |
| 동시 실행 | **직렬 실행** (`EXEC_LOCK`) | 한 번에 1개 스크립트/루틴만 실행 |
| 일시정지 상태 | `McpHttpServer.isPaused()` 시 차단 | `paused` 에러 반환, Volume Down 등으로 즉시 중단 가능 |
| 화면 리스 (`ScreenLeaseManager`) | **화면 루틴 자동 감지** | 비화면 루틴은 리스 미점유 즉시 실행 · 트리거 화면 루틴은 충돌 시 즉시 스킵 · 예약 화면 루틴은 최대 60초 대기 |

---

## 2. 내장 전역 함수 (`a11y_script_api`)

| 시그니처 | 설명 |
| :--- | :--- |
| `call(toolName, args?)` | MCP 도구를 동기 호출하고 파싱된 JSON 결과 객체를 반환합니다. |
| `runRoutine(idOrName, args?)` | 저장된 다른 루틴을 동일 `goja` 컨텍스트에서 서브루틴으로 즉시 실행합니다. (데드락 없음, 최대 깊이 8) |
| `sleep(ms)` | 지정한 밀리초만큼 대기합니다. 중지 요청이나 `VolumePause` 발생 시 즉시 깨어납니다. |
| `log(...items)` | 실행 로그를 기록합니다. (최대 200줄) 모든 분기(`if`/`else`/`catch`)에 남겨 두는 것을 권장합니다. |
| `getVar(key, defaultVal?)` | 영속 KV 저장소에서 값을 읽습니다. 키가 없으면 `defaultVal`을 반환합니다. |
| `setVar(key, value)` | 영속 KV 저장소에 JSON 직렬화 가능한 값을 저장합니다. |
| `delVar(key)` | 영속 KV 저장소에서 해당 키를 삭제합니다. |
| `listVars(query?)` | SQLite 영속 KV 저장소에 저장된 변수 키 목록(`string[]`)을 반환합니다. |
| `nowMs()` | 현재 Unix Epoch 밀리초(`number`)를 반환합니다. |
| `waitForText(text, timeoutMs?)` | `a11y_wait_for_node` 호출을 짧게 줄인 헬퍼입니다. |
| `env` | 읽기 전용 메타 객체: `{ flavor, run_id, source, display_mode, args }` |

### `env` 객체 필드
- `flavor`: `"full"` 또는 `"lite"`
- `run_id`: 현재 실행 ID (예: `"run_a1b2c3d4e5f6"`)
- `source`: 실행 출처 (`"ai"`, 수동 실행, 스케줄, 트리거 등)
- `display_mode`: 현재 실행에 적용된 디스플레이 모드 (`"virtual"`, `"desktop"`, `"main"`)
- `args`: `a11y_automation_run` 또는 `runRoutine`으로 전달한 인자 객체 (`{}`)

---

## 3. 재귀 호출 차단 도구 (`blocked_recursive_tools`)

루틴 내부 `call(...)`에서는 무한 재귀·데드락 방지를 위해 아래 도구 호출이 기본적으로 차단됩니다. 앱 **자동화 → 루틴 설정** 탭에서 도구별 허용/차단을 변경할 수 있습니다(기본값: `a11y_schedule_update`만 허용, 아래 7개 차단).

- `a11y_script_run`
- `a11y_automation_run` *(다른 루틴 호출은 반드시 `runRoutine()` 사용)*
- `a11y_automation_save`
- `a11y_automation_delete`
- `a11y_schedule_run_now`
- `a11y_schedule_create`
- `a11y_schedule_delete`

---

### 3.1 화면 리스(Screen Lease) 및 실행 출처별 충돌 정책

A11yMCP는 외부 AI 에이전트와 로컬 루틴이 동시에 화면을 조작해 입력이 꼬이는 것을 막기 위해 **`ScreenLeaseManager`** 를 사용합니다. 루틴을 작성·배치할 때 아래 정책을 기준으로 설계하세요.

#### 화면 사용 루틴 자동 판별 기준
아래 조건 중 하나라도 해당하면 **화면 사용 루틴**으로 분류되어 실행 시 화면 리스를 점유합니다.
1. 코드에 화면 읽기·제어 MCP 도구명이 포함된 경우 (`a11y_dump`, `a11y_screenshot`, `a11y_pixel_color`, `a11y_wait_for_node`, `a11y_ocr`, `a11y_tap`, `a11y_double_tap`, `a11y_multi_tap`, `a11y_tap_sequence`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text`, `a11y_scroll`, `a11y_scroll_to`, `a11y_global_action`, `a11y_launch_app`, `a11y_open_url`, `a11y_force_stop_app`, `a11y_set_display_mode`, `a11y_virtual_display_visibility`, `a11y_virtual_display_close`, `a11y_handover`, `a11y_guide_user`, `a11y_batch`, `a11y_wake_screen`, `a11y_read_list`, `a11y_return_to`, `a11y_notification_click`)
2. `waitForText(...)` 또는 `runRoutine(...)` 호출이 포함된 경우 *(서브루틴이 화면을 사용할 수 있으므로 보수적으로 화면 루틴으로 취급)*
3. 루틴의 `display_mode`가 `"default"`가 아닌 값(`"virtual"`, `"desktop"`, `"main"`)으로 명시된 경우

> **비화면 루틴**: 위 조건에 해당하지 않는 백그라운드 루틴(HTTP 요청, `getVar`/`setVar`, 알림 조회·발송, 배터리/기기 상태 조회, 클립보드·파일 처리 등)은 **화면 리스를 점유하지 않으며**, 다른 AI나 루틴이 화면을 사용 중이어도 대기 없이 즉시 실행됩니다. *(단, 동적 문자열 조합 등으로 런타임에 화면 도구를 호출하면 그 시점에 리스를 검사하여 충돌 시 `busy` 에러를 반환합니다.)*

#### 실행 출처(`env.source`)별 화면 충돌 시 동작

| 실행 출처 (`source`) | 화면이 이미 사용 중일 때의 동작 | 비고 |
| :--- | :--- | :--- |
| **트리거 (`trigger:*`)** | **대기 없이 즉시 건너뜀(skip)** (`ok: false, skipped: true, error_code: "busy"`) | 발동 전 사전 검사에서 건너뛰므로 **`one_shot`·`cooldown`·`once_per_day`·`trigger_count`가 소모되지 않음** |
| **예약 작업 (`schedule`)** | **최대 60초(1분) 대기** (0.5초 간격 재시도) 후 리스 해제 시 실행 | 대기 중에는 `EXEC_LOCK`을 잡지 않아 다른 비화면 루틴을 막지 않음. 60초 초과 시 `busy` 실패 |
| **수동 실행 (`user`)** | AI가 유휴 리스(`inFlight=false`)만 쥐고 있으면 **즉시 선점**, 실제 도구 실행 중(`inFlight=true`)이면 **최대 3초 대기** 후 이어서 실행 | 실패 시 토스트로 원인 표시, 로컬 MCP 서버·`libtsnet.so` 자동 준비 보장 |
| **AI 호출 (`ai`)** | 동일 AI 클라이언트가 이미 리스를 쥔 상태면 데드락 없이 통과, 다른 주체가 점유 중이면 즉시 `busy` 반환 | `a11y_script_run` / `a11y_automation_run` 모두 동일 적용 |

#### AI 루틴 설계 권장사항
- **비화면 루틴은 `display_mode: "default"` 유지**: 알림 파싱·웹훅 전송·변수 집계처럼 화면 조작이 없는 루틴에 `virtual`/`main`을 지정하면 불필요하게 화면 루틴으로 분류됩니다. 또한 주석에 화면 도구명 문자열(예: `// a11y_tap 대신 ...`)을 남기지 않는 것이 좋습니다.
- **트리거 루틴 분리**: 화면을 건드리지 않는 빠른 기록/필터링 트리거 루틴은 화면 조작 서브루틴을 `runRoutine(...)`으로 묶지 말고 별도 루틴으로 분리해 두면 화면 작업 중에도 끊기지 않고 실행됩니다.

---

## 4. `a11y_automation_save` 파라미터 규격

| 파라미터 | 타입 | 필수 | 설명 |
| :--- | :--- | :---: | :--- |
| `id` | `string` | 선택 | 수정할 루틴 ID (예: `auto_9f8e7d6c`). 생략하면 새 루틴 생성 |
| `name` | `string` | 권장 | 앱에 표시할 루틴 이름 |
| `description` | `string` | 선택 | 루틴 설명 *(수정 시 기존 `description` 유지 권장)* |
| `code` | `string` | 필수 | `a11y_script_run`으로 검증한 `goja` JS 코드 |
| `timeout_sec` | `integer` | 선택 | `0`(무제한, 기본값) 또는 `5` 이상 |
| `tags` | `string[]` | 선택 | 분류/검색용 태그 배열 |
| `display_mode` | `string` | 선택 | 루틴별 디스플레이 모드: `default`(앱 설정), `virtual`, `desktop`, `main`(실행 후 복원) |

### 루틴 관련 MCP 도구 전체
- `a11y_script_api`: 내장 API 시그니처·차단 목록·예제 조회
- `a11y_script_run`: 저장 전 JS 코드 즉시 테스트 실행 (`code`, `timeout_sec?`, `vars?`)
- `a11y_automation_list`: 저장된 루틴 목록 조회 (`include_code?: boolean`)
- `a11y_automation_save`: 루틴 신규 저장 또는 수정
- `a11y_automation_run`: 저장된 루틴 즉시 실행 (`id`, `args?`)
- `a11y_automation_delete`: 루틴 삭제 (`id`)
- `a11y_automation_stop`: 실행 중인 스크립트/루틴 강제 중지

---

## 5. Automate `.flo` 파일 읽기 및 디코딩 가이드

Automate에서 내보낸 `.flo` 파일은 JSON/XML이 아닌 **Automate 전용 바이너리 직렬화 포맷**입니다. 텍스트 에디터로 열면 깨지므로, AI 에이전트나 변환 스크립트가 `.flo` 파일을 받으면 반드시 아래 절차로 구조를 먼저 디코딩한 뒤 `goja` JS로 변환해야 합니다.

### 5.1 `.flo` 파일 파싱 원칙 (`automate-flo`)
- Python `automate-flo` 패키지의 **`parse_flow(data: bytes)`** 를 사용합니다. (`read_flow` 함수는 존재하지 않음)
- `automate_flo.format.REGISTRY` 에는 기본 블록과 기초 표현식(`1`, `102`, `104`, `106`)만 등록되어 있습니다. 실전 `.flo` 파일에는 미등록 커스텀 블록과 연산자 `type_id`가 자주 포함되므로, **`parse_flow()` 호출 전 누락된 `type_id`를 `REGISTRY`에 먼저 등록**해야 `NotImplementedError: Unknown/unhandled type id ...` 오류 없이 읽을 수 있습니다.
- `FlowStart`(`1173`), `Fork`(`1060`)처럼 필드 중간에 raw `u8` 원시값을 읽는 블록은 `ByteReader`의 `read_u8()`, `read_uvarint()`, `read_svarint()` 메서드로 정확히 맞춰 읽어야 합니다.
- `Decision` 계열 블록(`Interact`, `InteractTouch`, `Inspect`, `DialogConfirm`, `DialogChoice`, `DialogInput`, `ExpressionDecision`)은 `on_complete`가 아니라 **`on_positive`(YES) / `on_negative`(NO)** 두 분기를 가지므로, 제어 흐름 그래프를 복원할 때 두 분기를 모두 추적해야 합니다.

### 5.2 `.flo` 주요 블록 `type_id` 및 A11yMCP 대응표

| `type_id` | Automate 블록 | 핵심 필드 / 동작 | A11yMCP `goja` JS / 앱 기능 대응 |
| :---: | :--- | :--- | :--- |
| `1050` | `DeviceUnlocked` | 잠금 해제 여부 (`continuity=0` 즉시 확인) | `call("a11y_device_status", {})` |
| `1060` | `Fork` | 병렬 파이버 분기 (`onChildFiber`, `stopWithParent`) | 순차 루틴 또는 별도 트리거/예약으로 분리 |
| `1169` | `TimeAwait` | `timeOfDay`(자정 기준 초), `weekdays` 비트마스크(일=1..토=64) | 앱 **`예약 작업`** 탭 (`a11y_schedule_create`) |
| `1173` | `FlowStart` | 다른 플로우 호출 (`flowUri`, `payload`) | `runRoutine("대상루틴명", args)` |
| `1191` | `NotificationInteract` | `[key, action, argX]` (`action=2` 알림 클릭) | `call("a11y_notification_click", ...)` / 알림 도구 |
| `1192` | `NotificationPosted` | 알림 수신 대기 (`packageName`, `title`, `varMessage` 등) | 앱 **`트리거`** 탭(알림 트리거) 또는 `a11y_get_notifications` |
| `1195` | `FiberStopped` | 자식 파이버 종료 대기 (`fiberUri`) | `runRoutine()` 동기 반환값 확인 |
| `1229` | `Interact` | `action`: 클릭=`16`, 스크롤=`4096`/`8192`, 텍스트입력=`2097152`<br>전역 액션: 뒤로=`16777217`, 홈=`16777218`, 최근앱=`16777219` | `a11y_click_node`, `a11y_scroll`, `a11y_set_text`, `a11y_global_action` |
| `1263` | `Catch` | 예외 분기 (`on_failure`, `failureMessage`) | JS `try { ... } catch (e) { log(String(e)); }` |
| `1278` | `Subroutine` | 내부 서브루틴 진입 (`entry`) | JS 함수 또는 `runRoutine("공통루틴", args)` |
| `1325` | `InteractTouch` | `gesture`(1=클릭, 2=롱클릭, 3=더블클릭, 4=스와이프), `x0,y0,x1,y1` **화면 비율(`0..100%`)** | 화면 해상도(`a11y_device_status`)로 px 환산 후 `a11y_tap` / `a11y_swipe` |
| `1354` | `Inspect` | `package`, `xpath`, `result` (화면 요소 검사) | `call("a11y_dump", { format: "compact", diff: false })` / `waitForText()` |

### 5.3 `.flo` 주요 값 · 표현식 `type_id` 참조표

| `type_id` | 의미 / 연산 | 디코딩 형식 |
| :---: | :--- | :--- |
| `16` | `IntObj` (정수 리터럴) | `reader.read_svarint()` |
| `101` | 실수 리터럴 (`double`) | 8-byte big-endian IEEE 754 `double` |
| `110` / `130` / `121` | `+` / `*` / `/` | 이항 표현식 `(a, b)` |
| `119` | `++` (문자열 결합) | 이항 표현식 `(a, b)` |
| `122` / `123` / `124` | `=` / `>=` / `>` | 이항 비교 `(a, b)` *(Automate에서 `<` / `<=`는 피연산자를 뒤집어 `>`/`>=`로 표현됨)* |
| `111` / `136` | `&&` / `||` | 논리 연산 `(a, b)` |
| `120` | `cond(test, t, f)` | 삼항 연산 `(test, t, f)` |
| `137` | `sub(arr, idx)` | 배열 인덱싱 `arr[idx]` |
| `317` / `329` / `333` / `346` | `join` / `replaceAll` / `split` / `substr` | 문자열 함수 *(Automate `split`은 Java 정규식 기준)* |

### 5.4 Python으로 `.flo` 구조 덤프하기 (참고 스니펫)

```python
from pathlib import Path
from automate_flo.format import parse_flow, REGISTRY
from automate_flo.base import Action, Decision, IntermittentDecision

# 1) 프로젝트에 자주 등장하는 미등록 type_id가 있으면 REGISTRY에 먼저 등록
#    예: 16(IntObj: read_svarint), 101(8B BE double), 110..346(Expr), 1169/1173/1229/1325/1354 등
data = Path("sample.flo").read_bytes()
blocks = parse_flow(data)

# 2) 블록 ID, 타입, 주요 필드 및 분기 그래프 출력
for idx, blk in enumerate(blocks):
    cls = type(blk).__name__
    edges = {}
    for attr in ("on_complete", "on_positive", "on_negative", "on_failure"):
        target = getattr(blk, attr, None)
        if target is not None:
            edges[attr] = blocks.index(target) if target in blocks else str(target)
    print(f"[{idx:03d}] {cls} | edges={edges} | fields={getattr(blk, 'fields', None)}")
```

> **팁 (`automate-flo`로 즉시 열리지 않는 신규 `type_id`가 있을 때):**
> 1. 에러 메시지의 `Unknown/unhandled type id <N>` 번호를 확인해 위 표(5.2~5.3)에 따라 `REGISTRY`에 추가합니다.
> 2. 여전히 파싱이 막히면 먼저 `.flo` 바이너리에서 UTF-8 문자열(패키지명, XPath, 텍스트, URL, 정규식 등)을 추출해 대략적인 흐름을 파악하고, 누락된 블록 정의는 Automate 앱(`classes.dex`)의 직렬화 순서를 확인해 보강합니다.

### 5.5 `.flo` XPath 및 UI 패턴 → A11yMCP 변환 시 주의사항
- **XPath 속성 매핑**: Automate의 `@android:id='@pkg:id/btn'`, `@android:contentDescription='추가'`, `@android:text='확인'` 은 A11yMCP에서 `resource_id: "pkg:id/btn"`, `content_desc: "추가"`, `text: "확인"` 파라미터로 변환합니다. (Automate XPath의 선행 `@` 기호는 제거)
- **부모 클릭(`/..`)**: `.flo` XPath 끝에 `/..` 가 붙어 있으면 자식 텍스트/이미지 노드는 `clickable=false` 이고 부모 컨테이너가 클릭 가능한 구조입니다. A11yMCP에서는 `a11y_click_node` 기본 동작(클릭 가능한 조상 탐색)을 쓰거나 `a11y_dump`로 부모 bounds를 확인해 탭합니다.
- **Flutter `EditText` 입력**: `Interact(Click=16)` → `Delay` → `Interact(ACTION_SET_TEXT=2097152)` 순서가 들어 있다면, A11yMCP에서도 입력란을 먼저 클릭해 포커스를 준 뒤 `a11y_set_text`를 호출합니다.
- **React Native 백스택 & 키보드**: `(//android.widget.EditText)[last()]` 패턴은 백스택 화면의 숨겨진 입력란을 피하려는 의도입니다. A11yMCP에서도 `a11y_dump`로 현재 최상단 화면의 노드를 확인하고, 소프트 키보드가 올라온 상태에서는 화면 상단 영역(`y = 24%..50%`)에서 스와이프합니다.
- **`InteractTouch` 퍼센트 좌표**: Automate의 `x0, y0`는 `0..100` 퍼센트 값이므로, A11yMCP `a11y_tap`/`a11y_swipe`로 옮길 때는 `a11y_device_status`의 화면 해상도를 기준으로 픽셀 좌표(`Math.round(width * pct / 100)`)로 변환합니다.

---

## 6. 오토메이트 / Python (`.py`) → `goja` JS 변환 매핑표

| Python / 오토메이트 패턴 | `goja` JS 대응 코드 |
| :--- | :--- |
| `time.sleep(1.5)` | `sleep(1500);` |
| `print("msg", x)` / `logging.info(...)` | `log("msg", x);` |
| `datetime.now().strftime("%Y-%m-%d")` | `new Date().toISOString().slice(0, 10)` *(UTC 기준)* |
| `time.time() * 1000` | `nowMs()` |
| 앱 실행 (`am start` / launch) | `call("a11y_launch_app", { package_name: "com.example.app", wait_package: "com.example.app" });` |
| 화면 덤프 / 요소 확인 | `call("a11y_dump", { format: "compact", diff: false });` *(JSON 배열은 `{ format: "json", diff: false }` → `res.nodes` / `res.items`, 구버전 호환 시 `JSON.parse(res.text)`)* |
| 텍스트 대기 | `waitForText("확인", 5000);` |
| 노드 클릭 | `call("a11y_click_node", { text: "확인" });` |
| 좌표 탭 (예외 시) | `call("a11y_tap", { x: 540, y: 1200 });` |
| 텍스트 입력 + 제출 | `call("a11y_set_text", { text: "검색어", submit: true });` |
| 상태 파일 / JSON 저장 | `setVar("key", { count: 1 });` / `getVar("key", {})` |
| 공통 함수/모듈 재사용 | 별도 루틴 저장 후 `runRoutine("공통루틴명", { ... });` |
| 사용자 확인 프롬프트 | `call("a11y_dialog_confirm", { title: "확인", message: "진행할까요?" });` |
| 가상 디스플레이 종료 | `call("a11y_virtual_display_close", {});` *(필요 시 `finally`에서 정리)* |

---

## 7. AI 에이전트용 루틴 생성 프롬프트 템플릿

아래 프롬프트를 복사해 `.flo` 또는 `.py` 파일과 함께 A11yMCP에 연결된 AI 에이전트에 붙여넣으세요.

```text
아래 Automate(.flo) 또는 Python(.py) 스크립트를 A11yMCP 내장 goja JavaScript 루틴으로 변환해 줘.

[작업 절차]
1. 입력이 `.flo` 바이너리 파일이면 텍스트로 직접 읽지 말고 `docs/ROUTINES.md` 5장의 규칙에 따라 `automate-flo`의 `parse_flow()`로 블록·표현식(`type_id`)과 YES/NO 분기 그래프를 먼저 디코딩해.
2. `a11y_script_api`로 최신 내장 API와 차단 도구 목록을 확인하고, 앱 패키지명이 불확실하면 `a11y_list_apps`로 먼저 조회해.
3. 변환된 코드는 아래 원칙을 지켜:
   - Python 전용 라이브러리 대신 `call()`, `sleep()`, `waitForText()`, `getVar()`, `setVar()`, `nowMs()`, `runRoutine()` 사용
   - 모든 조건 분기(`if`/`else`/`catch`)에 `log(...)` 기록
   - 결제·주문·송금·삭제·문자/전화 발신 등 되돌릴 수 없는 단계 직전에는 `a11y_dialog_confirm`으로 승인받기
   - 재귀 차단 도구(`a11y_script_run`, `a11y_automation_run` 등)는 호출하지 말 것
   - 화면 조작이 없는 백그라운드 루틴은 `display_mode: "default"`로 유지하고 불필요한 화면 도구명/`runRoutine` 호출을 피할 것 (트리거 화면 루틴은 화면 점유 중 즉시 스킵, 예약 화면 루틴은 최대 60초 대기)
4. `a11y_script_run`으로 먼저 테스트 실행하고, 결과와 로그를 검증해.
5. 검증이 끝나면 `a11y_automation_save`로 저장하고(기존 루틴 수정 시 `description` 유지), 저장된 루틴 이름·ID·`display_mode`를 요약해 줘.

[원본 Python / 오토메이트 코드]
<여기에 .flo 파일 첨부 또는 디코딩 결과 / .py 코드 붙여넣기>
```

---

## 8. 실전 예제 코드

### 8.1 일일 출석체크 (하루 1회 중복 방지)
```javascript
const today = new Date().toISOString().slice(0, 10);
if (getVar("last_checkin") === today) {
  log("오늘 출석체크 이미 완료됨:", today);
  return { skipped: true, date: today };
}

log("출석체크 앱 실행");
call("a11y_launch_app", {
  package_name: "com.example.app",
  wait_package: "com.example.app"
});
sleep(1200);

const w = waitForText("출석체크", 5000);
if (!w || w.isError) {
  log("출석체크 버튼을 찾지 못함", w);
  return { ok: false, reason: "button_not_found" };
}

const r = call("a11y_click_node", { text: "출석체크" });
if (r && !r.isError) {
  setVar("last_checkin", today);
  log("출석체크 성공:", today);
} else {
  log("출석체크 클릭 실패:", r);
}
return r;
```

### 8.2 배터리 저전력 가드 (`display_mode: "default"`)
```javascript
const st = call("a11y_device_status", {});
log("현재 배터리:", st.battery_pct, "%");

if (typeof st.battery_pct === "number" && st.battery_pct < 20) {
  log("20% 미만 -> 절전 모드 활성화");
  call("a11y_power_save", { enabled: true });
} else {
  log("배터리 정상 범위 -> 변경 없음");
}
return { battery_pct: st.battery_pct };
```

### 8.3 인자(`env.args`)와 공통 서브루틴(`runRoutine`) 활용
```javascript
const targetPkg = (env.args && env.args.package_name) ? env.args.package_name : "com.android.chrome";
log("대상 앱 실행:", targetPkg, "display_mode:", env.display_mode);

try {
  call("a11y_launch_app", { package_name: targetPkg, wait_package: targetPkg });
  sleep(1000);
  const res = runRoutine("공통_팝업_닫기", { max_retry: 2 });
  log("서브루틴 결과:", res);
  return { ok: true, targetPkg: targetPkg, sub: res };
} catch (e) {
  log("오류 발생:", String(e));
  return { ok: false, error: String(e) };
} finally {
  if (env.display_mode === "virtual") {
    log("가상 디스플레이 종료");
    call("a11y_virtual_display_close", {});
  }
}
```

---

## 9. 수동 파일 가져오기 (`자동화 루틴` → `가져오기`)

앱의 `자동화 루틴` 탭 우측 상단 **`가져오기`**(`AutomationBackupHelper`)는 반드시 최상위 `"format": "a11ymcp_automation_bundle"` 래퍼와 `"routines"` 배열을 포함한 번들 JSON(`.a11ymcp` 또는 `.json`) 또는 전체 백업 `.zip` 파일을 받습니다. *(단일 루틴 객체만 넣으면 `Invalid .a11ymcp format` 오류가 발생합니다.)*

```json
{
  "format": "a11ymcp_automation_bundle",
  "version": 1,
  "type": "routine",
  "exported_at": "2026-12-19 15:00:00",
  "exported_at_ms": 1797660000000,
  "app_version": "2026.12.19-06",
  "routines": [
    {
      "id": "auto_example_01",
      "name": "배터리 체크",
      "description": "배터리 20% 미만 시 절전 모드 ON",
      "code": "const st = call('a11y_device_status', {}); const pct = st && st.battery ? st.battery.level : 100; log('배터리:', pct); if (pct < 20) call('a11y_power_save', { enabled: true }); return st;",
      "timeout_sec": 30,
      "display_mode": "default",
      "tags": ["배터리", "유틸"],
      "last_run_ms": 0,
      "last_duration_ms": 0,
      "last_status": "대기 중",
      "last_logs": []
    }
  ],
  "scheduled_tasks": []
}
```

- 최상위 `"format"` 값은 반드시 `"a11ymcp_automation_bundle"`이어야 하며, `"routines"` 배열 안에 1개 이상의 루틴 객체를 넣습니다.
- 각 루틴의 `id`는 비어 있으면 무시되며, 기존 루틴과 같은 `id`면 덮어쓰거나(충돌 옵션에 따라 새 ID로 복제) 새 ID면 새로 추가됩니다.
- `display_mode`는 `default`, `virtual`, `desktop`, `main` 중 하나를 지정합니다.
- 필요 시 같은 번들 안에 `"scheduled_tasks"`, `"notification_triggers"`, `"script_vars"`도 함께 포함할 수 있습니다.
- 저장 후 **`예약 작업`** 탭이나 **`트리거`** 탭에서 해당 루틴을 시간/알림/충전/Wi-Fi/앱 실행/퀵타일과 연결할 수 있습니다.

---

## 10. 실전 제작·변환 체크리스트 (시행착오 정리)

Automate `.flo` 변환이나 신규 `goja` 루틴을 작성·배포할 때 자주 겪는 함정과 권장 패턴입니다.

### 1) 가져오기(Import) 형식과 ID 관리
- **번들 스키마 필수**: 단일 루틴 JSON이라도 반드시 최상위에 `"format": "a11ymcp_automation_bundle"`, `"routines": [ ... ]` 구조를 유지해야 앱의 `가져오기`에서 정상 인식됩니다.
- **고정 `id` 유지**: `v2026.12.19-08`부터 단일 파일 가져오기의 기본 동작은 **같은 ID 덮어쓰기**입니다. 루틴을 반복 수정·재배포할 때 `id`(예: `auto_palrago_maker_03`)를 고정하면 중복 카드가 쌓이지 않습니다.
- **제목 이모지 규칙**: 루틴 목록에서 빠르게 구분할 수 있도록 제목 맨 앞에 직관적인 이모지(예: `🎫 팔라고 메이커`)를 붙이는 것을 권장합니다.

### 2) `a11y_dump` 등 배열 반환 도구 파싱
- `a11y_dump`처럼 JSON 배열(`[...]`)을 반환하는 도구는 `v2026.12.19-07`부터 `res.nodes` / `res.items`로 자동 파싱됩니다.
- 다만 구버전 호환이나 예외 상황에 대비해 스크립트 상단에 아래처럼 방어 헬퍼를 두는 것이 안전합니다.
```js
function unwrapNodes(res) {
  if (!res) return [];
  if (Array.isArray(res.nodes)) return res.nodes;
  if (Array.isArray(res.items)) return res.items;
  if (typeof res.text === 'string' && res.text.trim().startsWith('[')) {
    try { return JSON.parse(res.text); } catch (e) {}
  }
  return [];
}
```

### 2-1) 루틴 실행 시 보안 보호 3종 우회 정책
- `제어/상태 → 안전` 탭의 **MCP 보안 보호 (3종)**(위험 액션 가드 · 민감 액션 사전 승인 시트 · 앱 화면 캡처 방지)은 기본적으로 **MCP 외부 호출에만 적용**되며, 로컬·예약·트리거 루틴 실행 시에는 모두 자동 통과합니다.
- 루틴에서도 동일한 보호를 적용하고 싶다면 같은 박스의 **`루틴에서도 위 설정 따르기`** 토글을 켜면 됩니다(기본값: `무시 · 통과`).
- `a11y_dialog_input`은 `input_type` (`text`·`multiline`·`number`·`decimal`·`phone`·`password`·`pin`·`email`·`url`)과 `multiline: true`(입력 줄에 따라 높이 자동 확장) 옵션을 지원합니다.

### 3) 백그라운드 클립보드 읽기 (Shizuku 의존성)
- Android 10+ 정책상 기본 `ClipboardManager`는 A11yMCP가 포그라운드에 있을 때만 클립보드를 읽을 수 있습니다.
- `v2026.12.19-08`부터 **Full + Shizuku 권한** 환경에서는 `UID 2000` `IClipboard` 바인더를 통해 다른 앱 화면에서도 백그라운드 클립보드를 즉시 읽을 수 있습니다.
- **Lite 버전이거나 Shizuku 미연결** 환경에서는 기본 API로 폴백되므로, 다른 앱에서 복사 이벤트를 감시하는 루틴은 설명에 Shizuku 권장 여부를 명시해 두는 것이 좋습니다.

### 4) Automate `.flo` 변환 시 UX·속도 튜닝
- **실행 디스플레이 선택**: 사용자가 다른 앱을 직접 보며 조작·복사하는 루틴은 가상 디스플레이가 아니라 `display_mode: "main"`(자체 화면 Display 0) 기준으로 설계합니다.
- **스크롤·탈출 조건**: `.flo`의 고정 대기 시간을 그대로 옮기면 느려지므로, 스크롤 간격을 줄이고 수집 항목 중복 체크(`Set`/`Map` 기준으로 새 항목이 더 이상 추가되지 않으면 종료)로 탈출 조건을 명확히 잡습니다.
- **비시각 피드백 추가**: 백그라운드 연속 캡처(예: 받아쓰기 클립보드 수집)는 화면을 보지 않아도 인식 여부를 알 수 있도록 `a11y_vibrate`(항목 캡처 `100ms`, 완료 `250ms` 등)를 넣어두면 체감 안정성이 크게 올라갑니다.

---

## 11. 루틴 스토어 공유 & 배포 (`djjproject/a11ymcp-routines`)
- 앱의 **`자동화 → 스토어`** 탭에서 커뮤니티 루틴을 검색·코드 미리보기·설치·업데이트하고, GitHub 원클릭 로그인(`a11ymcp://oauth/callback`)으로 별점(1~5점)·댓글을 남길 수 있습니다.
- 내 루틴의 **`⋮` 더보기 → `스토어에 공유`**로 카테고리(`기타` · `금융·결제` · `쇼핑·혜택` · `상품권·쿠폰` · `도구·유틸` · `알림·소통` · `시스템·보안` · `예제·튜토리얼`)와 설명·태그, 그리고 **연관된 예약작업·트리거(체크박스 선택)**를 함께 공유하면 GitHub Actions가 약 20~30초 내에 자동 게시합니다. 연관 예약작업·트리거는 다른 사용자가 설치할 때 루틴에 자동 연결되며 의도치 않은 실행을 막기 위해 **기본 OFF** 상태로 추가됩니다.
- **업데이트 버전 관리 & 포크(Fork)**: 같은 루틴을 수정해 다시 공유하면 `store_version`이 자동으로 `+1`(`v1` → `v2`) 증가하며, 기존 설치 사용자에게 **`업데이트`** 버튼(덮어쓰기/새로 추가 선택 가능)이 표시됩니다. 최신 설치 상태에서는 **`루틴으로 이동`** 버튼으로 해당 루틴으로 바로 이동·강조할 수 있으며, 다른 사용자의 루틴은 **`포크해서 수정`**으로 독립 사본을 복제한 뒤 개선 버전을 공유하면 **`🍴 @원작성자 에서 포크됨`** 출처 배지가 자동 표시됩니다.
- **작성자 본인 관리 & 링크 공유**: 상세 화면에서 작성자 본인만 카테고리 변경·스토어 삭제가 가능하며, 상단 **`링크 공유`** 버튼으로 `https://djjproject.github.io/a11ymcp-routines/r/<id>/`(동적 OG 썸네일 + `a11ymcp://store/routine/<id>` 딥링크)를 바로 공유할 수 있습니다.
- **주의**: 공유 전 코드에 비밀번호·토큰·개인정보가 하드코딩되지 않도록 반드시 `getVar`/`setVar` 또는 `a11y_dialog_input`으로 입력받도록 작성하세요.

---

## 12. 관련 문서
- [129개 MCP 도구 명세 (`docs/TOOLS.md`)](./TOOLS.md)
- [REST API / Webhook 가이드 (`docs/API.md`)](./API.md)

## 온디바이스 로컬 LLM 호출 (`a11y_local_llm`)
앱의 **`[설정 → 로컬 LLM]`**에서 GGUF 모델(Qwen 2.5 1.5B, EXAONE 3.5 2.4B, Gemma 4 E2B/E4B 또는 커스텀 GGUF)을 다운로드하면, 루틴 스크립트에서 외부 API 키 없이 온디바이스 추론(Vulkan GPU 우선 · CPU 자동 폴백)을 바로 호출할 수 있습니다. 호출 시 지연 로드되며 유휴 시간이 지나면 자동으로 메모리가 해제됩니다.

```js
// 예: 예상치 못한 팝업 닫기 판단 또는 알림·웹 본문 JSON 추출
var llm = call("a11y_local_llm", {
  system: "안드로이드 알림에서 금액과 가맹점을 JSON으로 추출하세요.",
  prompt: notificationText,
  max_tokens: 128,
  temperature: 0.1,
  json: true
});
if (llm.ok) {
  var parsed = JSON.parse(llm.text);
  log("추출 결과: " + JSON.stringify(parsed));
}
```
