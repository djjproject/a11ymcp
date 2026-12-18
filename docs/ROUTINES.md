# A11yMCP 자동화 루틴 제작 가이드 (`goja` JavaScript)

A11yMCP는 내장 **`goja` (ES5.1 / ES6+ JavaScript)** 엔진으로 AI 없이 단독 실행되는 자동화 루틴을 지원합니다.  
현재 앱의 `자동화 루틴` 탭 UI에는 `편집`과 `가져오기(JSON)`만 제공되므로, **새 루틴 생성은 아래 방법 중 하나**로 진행합니다.

- **방법 1 (권장)**: AI 에이전트에 요구사항 또는 기존 **오토메이트 / Python(`.py`)** 파일을 전달해 `goja` JS로 변환 → `a11y_script_run` 검증 → `a11y_automation_save`로 저장
- **방법 2**: 루틴 백업 JSON을 직접 작성해 `자동화 루틴` 탭 우측 상단 **`가져오기`**로 등록

---

## 1. 런타임 스펙 및 제약

| 항목 | 제한 / 기본값 | 설명 |
| :--- | :--- | :--- |
| 스크립트 엔진 | `goja` (ES5.1 / ES6+) | Python 직접 실행 불가 (JS로 변환 필요) |
| 코드 크기 제한 | 최대 **64KB** (UTF-8) | 초과 시 `code exceeds 64KB limit` 반환 |
| 타임아웃 (`timeout_sec`) | 기본 `0` (무제한) 또는 `>= 5` | 초 단위 지정 |
| 로그 버퍼 (`log(...)`) | 최대 **200줄** (앱 최근 로그 50줄 캐시) | 루틴 실행 결과 및 앱 로그 탭에서 확인 |
| 영속 KV 저장소 (`getVar`/`setVar`) | 최대 **200개 키 / 256KB** | JSON 값 저장, 실행 간 상태 유지 |
| 서브루틴 중첩 (`runRoutine`) | 최대 깊이 **8** | 동일 `goja` 컨텍스트에서 실행(데드락 없음) |
| 동시 실행 | **직렬 실행** (`EXEC_LOCK`) | 한 번에 1개 스크립트/루틴만 실행 |
| 일시정지 상태 | `McpHttpServer.isPaused()` 시 차단 | `paused` 에러 반환, Volume Down 등으로 즉시 중단 가능 |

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

루틴 내부 `call(...)`에서는 무한 재귀·데드락 방지를 위해 아래 도구 호출이 차단됩니다.

- `a11y_script_run`
- `a11y_automation_run` *(다른 루틴 호출은 반드시 `runRoutine()` 사용)*
- `a11y_automation_save`
- `a11y_automation_delete`
- `a11y_schedule_run_now`
- `a11y_schedule_create`
- `a11y_schedule_update`
- `a11y_schedule_delete`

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

## 5. 오토메이트 / Python (`.py`) → `goja` JS 변환 매핑표

| Python / 오토메이트 패턴 | `goja` JS 대응 코드 |
| :--- | :--- |
| `time.sleep(1.5)` | `sleep(1500);` |
| `print("msg", x)` / `logging.info(...)` | `log("msg", x);` |
| `datetime.now().strftime("%Y-%m-%d")` | `new Date().toISOString().slice(0, 10)` *(UTC 기준)* |
| `time.time() * 1000` | `nowMs()` |
| 앱 실행 (`am start` / launch) | `call("a11y_launch_app", { package_name: "com.example.app", wait_package: "com.example.app" });` |
| 화면 덤프 / 요소 확인 | `call("a11y_dump", { format: "compact", diff: false });` |
| 텍스트 대기 | `waitForText("확인", 5000);` |
| 노드 클릭 | `call("a11y_click_node", { text: "확인" });` |
| 좌표 탭 (예외 시) | `call("a11y_tap", { x: 540, y: 1200 });` |
| 텍스트 입력 + 제출 | `call("a11y_set_text", { text: "검색어", submit: true });` |
| 상태 파일 / JSON 저장 | `setVar("key", { count: 1 });` / `getVar("key", {})` |
| 공통 함수/모듈 재사용 | 별도 루틴 저장 후 `runRoutine("공통루틴명", { ... });` |
| 사용자 확인 프롬프트 | `call("a11y_dialog_confirm", { title: "확인", message: "진행할까요?" });` |
| 가상 디스플레이 종료 | `call("a11y_virtual_display_close", {});` *(필요 시 `finally`에서 정리)* |

---

## 6. AI 에이전트용 루틴 생성 프롬프트 템플릿

아래 프롬프트를 복사해 `.py` 파일 내용과 함께 A11yMCP에 연결된 AI 에이전트에 붙여넣으세요.

```text
아래 Python/오토메이트 스크립트를 A11yMCP 내장 goja JavaScript 루틴으로 변환해 줘.

[작업 절차]
1. 먼저 `a11y_script_api`로 최신 내장 API와 차단 도구 목록을 확인해.
2. 앱 패키지명이 불확실하면 추측하지 말고 `a11y_list_apps`로 먼저 조회해.
3. 변환된 코드는 아래 원칙을 지켜:
   - Python 전용 라이브러리 대신 `call()`, `sleep()`, `waitForText()`, `getVar()`, `setVar()`, `nowMs()`, `runRoutine()` 사용
   - 모든 조건 분기(`if`/`else`/`catch`)에 `log(...)` 기록
   - 결제·주문·송금·삭제·문자/전화 발신 등 되돌릴 수 없는 단계 직전에는 `a11y_dialog_confirm`으로 승인받기
   - 재귀 차단 도구(`a11y_script_run`, `a11y_automation_run` 등)는 호출하지 말 것
4. `a11y_script_run`으로 먼저 테스트 실행하고, 결과와 로그를 검증해.
5. 검증이 끝나면 `a11y_automation_save`로 저장하고(기존 루틴 수정 시 `description` 유지), 저장된 루틴 이름·ID·`display_mode`를 요약해 줘.

[원본 Python / 오토메이트 코드]
<여기에 .py 내용 붙여넣기>
```

---

## 7. 실전 예제 코드

### 7.1 일일 출석체크 (하루 1회 중복 방지)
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

### 7.2 배터리 저전력 가드 (`display_mode: "default"`)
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

### 7.3 인자(`env.args`)와 공통 서브루틴(`runRoutine`) 활용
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

## 8. 수동 JSON 가져오기 (`자동화 루틴` → `가져오기`)

앱의 `자동화 루틴` 탭 우측 상단 **`가져오기`**에서 아래 형식의 JSON 객체를 붙여넣거나 파일로 불러올 수 있습니다.

```json
{
  "id": "auto_example_01",
  "name": "배터리 체크",
  "description": "배터리 20% 미만 시 절전 모드 ON",
  "code": "const st = call('a11y_device_status', {}); log('배터리:', st.battery_pct); if (st.battery_pct < 20) call('a11y_power_save', { enabled: true }); return st;",
  "timeout_sec": 30,
  "display_mode": "default",
  "tags": ["배터리", "유틸"]
}
```

- `id`가 기존 루틴과 같으면 덮어쓰고, 새 ID면 새로 추가됩니다.
- `display_mode`는 `default`, `virtual`, `desktop`, `main` 중 하나를 지정합니다.
- 저장 후 **`예약 작업`** 탭이나 **`트리거`** 탭에서 해당 루틴을 시간/알림/충전/Wi-Fi/앱 실행/퀵타일과 연결할 수 있습니다.

---

## 9. 관련 문서
- [121개 MCP 도구 명세 (`docs/TOOLS.md`)](./TOOLS.md)
- [REST API / Webhook 가이드 (`docs/API.md`)](./API.md)
