# `a11ymcp` 구현 구조 및 인수인계 문서 (Handoff Guide)

다른 환경/세션에서도 `a11ymcp` (`com.djjproject.a11ymcp`) 개발·빌드·디버깅을 바로 이어서 진행할 수 있도록 아키텍처, 주요 설계 결정, 제약 사항 및 빌드/테스트 절차를 정리한 문서입니다.

---

## 1. 프로젝트 위치 및 빌드/배포 방법

- **루트 디렉터리**: `a11y_mcp_app/`
- **패키지명 / 앱 이름**:
  - Full: `com.djjproject.a11ymcp` (`A11yMCP`)
  - Lite: `com.djjproject.a11ymcplite` (`A11yMCP Lite`) — `--rename-manifest-package`로 분리되어 동시 설치 가능
- **APK 빌드 스크립트**: `a11y_mcp_app/build_apk.sh`
  - Android SDK Build-Tools(`aapt2`, `d8`, `apksigner`)와 `javac`를 직접 호출해 **Full(`AndroidManifest.xml`, 76개 도구, Shizuku 포함)**과 **Lite(`AndroidManifest.lite.xml`, 45개 최소 권한 도구, Shizuku 제외)** 2종의 서명 APK를 한 번에 생성하고 루트의 `a11ymcp-full.apk`, `a11ymcp-lite.apk`, `a11ymcp.apk`로 자동 동기화합니다.
  - 패키지 버전은 루트의 `VERSION` 파일(또는 `APP_VERSION_NAME`)과 `git rev-list --count HEAD`(또는 `APP_VERSION_CODE`)에서 자동 주입되며, 앱 헤더와 `/health` 응답에 표시됩니다.

```bash
cd a11y_mcp_app
bash build_apk.sh
adb install -r a11ymcp-lite.apk   # 또는 a11ymcp-full.apk
```

---

## 2. 핵심 컴포넌트 구조

| 파일 | 역할 |
|---|---|
| `MainActivity.java` | 7개 탭 UI(`상태·제어` · `인증` · `Tailscale` · `권한설정` · `인증목록` · `로그` · `버전`), `SwipePagerView`(레이아웃/갱신 간섭 시 자동 스냅 복구 포함), 상단 헤더 인라인 초기화 스피너(`pbStartup`) · 업데이트 아이콘 버튼(`ic_update`) · GitHub 링크 버튼(`ic_github`) · 타일 버튼 → 오른쪽 슬라이드 메뉴 사이드바(`sidebarPanel`), 세그멘티드 컨트롤(`makeSegmentedSection`) 기반 옵션 UI(디스플레이 모드 3분할·창 표시·포커스 격리·화면OFF 실행·엣지라이팅·인증 게이트·토큰 만료·Tailscale `Funnel`/`Tailnet`·앱별 A11y 모드), URL 하이퍼링크(`Linkify`), 앱 실행 시 비동기 `TsnetBridge.preloadAsync()` + MCP 서버/Tailscale 자동 기동(`autoStartServerAndFunnel`), 상단 헤더 버전·`(최신버전)`/`(업데이트 있음)` 배지, TOTP/페어링 OTP·원터치 `AI용 MCP 연결 프롬프트 복사`·Shizuku Auth Token 관리, `로그` 탭 상단 고정 가로 버튼(`복사`·`추출(공유)`·`초기화`) + 한 화면 독립 스크롤 박스(`svLogs`) |
| `McpBridgeService.java` | `specialUse` 포그라운드 서비스(Android 15+ `dataSync` 6시간 제한 회피)로 `McpHttpServer` 및 `TsnetBridge` 수명주기 관리 (`BindException` 등 포트 `8765` 충돌 감지 시 토스트 알림 + `lastServerError` 저장 후 서비스 자동 정리, 제어 중 진행 중 알림 `A11yMCP 제어 중` 실시간 전환 및 5초 유휴 복귀, Full + Shizuku 환경에서 접근성 서비스 해제 시 시작·60초 Watchdog 자동 복구, `SharedPreferences` 기반 `START_STICKY` 재시작 시 Funnel 자동 복구, Funnel 실행 중 `PARTIAL_WAKE_LOCK` + `WifiLock` + Doze 화이트리스트 유지, 60초 Watchdog(`state`/`error` 감지) 자동 재연결, `ConnectivityManager.NetworkCallback`으로 VPN 연결/해제 및 네트워크 전환 시 `TsnetBridge` 자동 재연결) |
| `McpHttpServer.java` | `127.0.0.1:8765` HTTP/JSON-RPC MCP 서버 (`/health`, `/auth/pair`, `/mcp`, `/api/*`), 최대 10MB(`5MB x 2` 로테이션 `mcp_server.log` + `.1`) 파일 로깅 및 접근 URL·IP·Tailscale 사용자·User-Agent·호출 도구·인자·소요시간 상세 기록 |
| `OtpAuthManager.java` | 신규 인증 요청 ON/OFF 게이트(기본 `OFF`, 1회용 OTP 발급 시 5분간만 자동 허용 후 사용/만료 시 즉시 차단, 기존 Bearer 세션은 유지), TOTP(RFC 6238, 6자리) · 1회용 페어링 OTP(8자리 숫자, 5분 유효) 및 `/auth/pair` 기반 Bearer 세션 토큰(`X-OTP` 또는 `Authorization: Bearer`) 인증 + OTP 5회 연속 실패 시 5분 자동 잠금(`HTTP 429`) 브루트포스 방어 |
| `McpAccessibilityService.java` | 타겟 디스플레이 기준 UI 트리 덤프(`a11y_dump`), 탭/스와이프(`input -d` 또는 `dispatchGesture`), 노드 클릭, 텍스트 입력(`ACTION_SET_TEXT`), 뒤로가기, 스크린샷(메인 디스플레이 `takeScreenshot` + 가상 디스플레이 `VirtualDisplayOverlay`/`VirtualDisplayActivity` 직접 캡처) |
| `McpNotificationListenerService.java` | 상태바 알림 조회 (`a11y_get_notifications` / `/api/notifications`) |
| `VirtualDisplayOverlay.java` | `TextureView` 기반 플로팅 PiP/버블 오버레이, 실행 중인 앱 유지 상태의 PiP 팝업/버블 표시 전환(`setWindowVisible`, OFF 시 52dp 버블 유지·탭으로 복원), 화면 꺼짐/잠금 시 헤드리스 `ImageReader` 가상 디스플레이 호스트 (+ `captureScreenshotBase64()` 지원) |
| `VirtualDisplayActivity.java` | `SurfaceView`(`AspectSurfaceView`) 기반 가상 디스플레이 폴백 호스트, PiP(`PictureInPictureParams`) 관리 및 `PixelCopy` 스크린샷 지원 |
| `ShizukuBridge.java` | 앱 프로세스와 Shizuku UserService 간 Binder 클라이언트(`INIT_LOCK`/`BIND_LOCK` 분리로 초기 바인딩 시 메인 스레드 5초 데드락 방지), 디스플레이 실행 모드(`SharedPreferences`), Shizuku 미연결 시 Lite(자체 디스플레이) 자동 폴백(`getEffectiveLaunchMode`), `PackageManager.queryBroadcastReceivers` 기반 설치된 Shizuku 패키지·리시버 자동 감지 및 `auth` 토큰 포함 시작/중지 제어(`controlShizuku`) 관리 |
| `ShizukuControlService.java` | Shizuku(UID 2000 `com.android.shell`) 프로세스 내부에서 실행되는 특권 서비스 (`DisplayManager.createVirtualDisplay`, `IWindowManager` IME/데스크탑 설정, `InputManager` KeyEvent 주입, `am stack list`/`move-stack`) |
| `TsnetBridge.java` | Go/JNI 기반 내장 Tailscale Funnel 브리지 (`preloadAsync()`/`ensureLoaded()` 비동기 네이티브 로딩으로 UI 스레드 블로킹 제거) |
| `AppUpdateHelper.java` | 앱 진입(`onResume`, 5분 캐시)마다 GitHub Releases 최신 버전 자동 조회·비교(API 403/429 Rate Limit 시 `github.com/releases/latest` 웹 리다이렉트·HTML 자동 폴백 포함), 이전 릴리즈 목록 조회(`fetchRecentReleasesAsync`, 최대 100개 조회 후 UI에서 5개씩 더 보기), 릴리즈 노트 마크다운(`SpannableStringBuilder`) 렌더링, Full(Shizuku `pm install --user <uid> -r -S`) 원터치 자동 업데이트 및 Lite(앱 내 직접 다운로드 + 실시간 진행률 + `ApkFileProvider` 기반 시스템 설치 화면 자동 실행) 지원 |
| `ApkFileProvider.java` | 다운로드된 업데이트 APK(`a11ymcp-update.apk`) 및 병합된 로그 파일(`a11ymcp-logs.txt`)을 외부 라이브러리 없이 시스템 설치/공유 시트에 읽기 전용 `content://` URI로 제공하는 경량 `ContentProvider` |
| `AppAccessConfig.java` | 앱별 A11y 제어 허용/차단 정책(`blocklist`/`allowlist`, `SharedPreferences: "a11y_mcp_app_access"`, 기기에 실제 설치된 `com.djjproject.a11ymcp`/`com.djjproject.a11ymcplite` 패키지만 기본 차단 목록에 자동 포함). 앱 실행·URL/딥링크·강제종료뿐만 아니라 `McpAccessibilityService.getActivePackagesOnTargetDisplay()`로 대상 디스플레이에 떠 있는 모든 앱 윈도우를 검사해 다른 런처·알림으로 실행된 차단 앱의 UI 읽기·터치·스크린샷까지 차단 |
| `EdgeLightingOverlay.java` | 풀화면(`Display 0`) 전용 `TYPE_ACCESSIBILITY_OVERLAY` 엣지라이팅 + 하단 `A11yMCP 제어 중` 라벨 오버레이 (Google AI 스타일 회전 `SweepGradient` 2중 글로우, `ValueAnimator` 기반 즉시 표시 및 5초 유휴/잠금 시 자동 종료, 가상 디스플레이 제외, `a11y_dump` 윈도우 필터링 및 `a11y_screenshot` 캡처 시 1프레임 일시 숨김) |

---

## 3. 디스플레이 모드 및 3단 토글 설계

`MainActivity`의 단일 3단 토글 버튼과 `ShizukuBridge` (`SharedPreferences: "a11y_mcp_ui"`)가 아래 3가지 실행 모드를 관리합니다.

1. **`virtual` (`가상 디스플레이`, 기본값)**
   - 해상도/DPI: 메인 디스플레이와 동일한 `realW x realH` (`1440x3120`), `dm.densityDpi` (`560dpi`)
   - 이유: `720x1560 (280dpi)`처럼 1/2 축소 생성 시 WebView(예: 요기요 `FoodCheckOutWebActivity`)가 앱 프로세스의 기본 밀도(`560dpi`)를 참조해 2배 확대 렌더링되면서 우측/하단이 잘리는 문제가 발생해 메인 디스플레이와 동일 해상도/DPI로 통일했습니다.
2. **`desktop` (`데스크탑 디스플레이`)**
   - 해상도/DPI: `1920x1080` (16:9 가로), `240dpi` (`sw720dp w1280dp h720dp` 태블릿/데스크탑 레이아웃)
   - `ShizukuControlService.createVirtualDisplay()`에서 가로 해상도(`width > height`)일 때:
     - `VIRTUAL_DISPLAY_FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS (512)` 우선 시도
     - `IWindowManager` 리플렉션으로 `setDisplayWindowingMode(displayId, 5)` (Freeform), `setShouldShowSystemDecors(displayId, true)`, `setIsHomeSupported(displayId, true)` 적용 시도
3. **`main` (`자체 디스플레이`)**
   - `Display.DEFAULT_DISPLAY (0)`에서 직접 앱 실행 및 A11y 제어 (`am start --display 0` / `ActivityOptions.setLaunchDisplayId(0)`).

- `a11y_launch_app` 및 `/api/launch`는 디스플레이 전환 파라미터를 노출하지 않으며, 항상 앱 UI에서 선택한 모드(`자체` / `가상` / `데스크탑`)만 따릅니다. (`vd_open`, `vd_launch_app`, `vd_tap`, `vd_move_to_main`은 MCP에서 제거됨)

---

## 4. PiP 렌더링 및 가상 디스플레이 안정화 포인트

### A. `TextureView` → `SurfaceView` (`AspectSurfaceView`) 교체
- 기존 `TextureView` + `setSourceRectHint(savedPipBounds)` 조합에서 PiP 전환 시 버퍼 스케일링이 어긋나 화면이 잘리는 현상이 있어 `SurfaceView` + `holder.setFixedSize(vdWidth, vdHeight)`로 교체했습니다.
- `SurfaceFlinger`가 `vdWidth x vdHeight` 버퍼를 PiP 창 크기에 맞춰 직접 하드웨어 스케일링합니다.
- `buildPipParams()`에서는 저장된 PiP 좌표가 아니라 PiP 진입 전 `surfaceView.getGlobalVisibleRect()`만 `setSourceRectHint`로 전달합니다.

### B. `FLAG_TRUSTED` + `FLAG_STEAL_TOP_FOCUS_DISABLED` + `FLAG_OWN_FOCUS` 조합 (핵심 해결)
- `VIRTUAL_DISPLAY_FLAG_TRUSTED (1024)`만 단독으로 켜면 가상 디스플레이가 `topFocusedDisplay`를 빼앗아 메인 화면 앱(카카오톡 등)이 가상 디스플레이로 실행되는 문제가 생기고, `TRUSTED`를 완전히 빼면 반대로 가상 디스플레이 앱(`SearchActivity` 등)이 일시적으로 Display 0으로 튀어나가는 문제가 발생했습니다.
- `ShizukuControlService.java`에서 `DisplayManager`의 `VIRTUAL_DISPLAY_FLAG_TRUSTED`, `VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED`, `VIRTUAL_DISPLAY_FLAG_OWN_FOCUS`를 리플렉션으로 조회해 **함께 조합** 적용하고(`vd_isolate_focus` 기본값 `true`), 추가로 `IWindowManager.setDontMoveToTop(vd, true)` / `setCanStealTopFocus(vd, false)`까지 적용해 가상 디스플레이가 Display 0의 포커스·키보드를 훔치지 않도록 이중 격리합니다. PiP 확대(`moveTopTaskToMain`) 및 가상 디스플레이 종료(`destroyVirtualDisplay`) 시에도 Display 0의 IME 정책(`DISPLAY_IME_POLICY_LOCAL`, `setShouldShowIme(0, true)`)을 복구합니다.
- 결과:
  1. 메인 화면에서 일반 실행한 앱(`Settings` 등)은 `Display 0`에 정상 실행 (가상 디스플레이로 안 끌려감).
  2. 가상 디스플레이 앱(`Yogiyo` `NewMainActivity` → `SearchActivity`)은 `move-stack` 없이도 `Display 0`으로 튀어나가지 않음.
  3. 가상 디스플레이가 독립 포커스(`OWN_FOCUS`)를 갖고 전역 포커스를 훔치지 않으므로(`STEAL_TOP_FOCUS_DISABLED`), 가상 디스플레이 내부 `EditText`를 탭해도 메인 화면(Termux)에 열려 있던 키보드(`mInputShown=true`)가 내려가지 않음.
- 구형 Android에서 `STEAL_TOP_FOCUS_DISABLED` 필드가 없으면 안전하게 `TRUSTED` 없는 기본 플래그(`1 | 8 | 64 | 128`)로 폴백합니다.

### D. 화면 꺼짐 / 잠금 시 가상 디스플레이 실행 (`vd_screen_off_run`)
- `MainActivity`의 `상태·제어` 탭 토글(`ShizukuBridge.PREF_VD_SCREEN_OFF_RUN`, Full 기본값 `true`, Lite에서는 `false` 반환 및 숨김)로 ON/OFF 가능합니다.
- ON 시 동작:
  1. `ShizukuControlService.createVirtualDisplay()`가 `PUBLIC (1)`을 제외한 `FLAG_PRIVATE | FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP (2048) | FLAG_ALWAYS_UNLOCKED (4096) | FLAG_OWN_FOCUS` 조합을 우선 적용하고 `setShouldShowWithInsecureKeyguard(true)`를 설정합니다.
  2. `VirtualDisplayOverlay.open()`이 메인 화면 OFF(`!PowerManager.isInteractive()`) 또는 잠금(`KeyguardManager.isKeyguardLocked()`)을 감지하면 자동으로 `ImageReader` 헤드리스 Surface(`openHeadless`)를 연결해 버퍼를 소비하며 계속 렌더링합니다.
  3. `McpBridgeService`가 `PowerManager.PARTIAL_WAKE_LOCK` (`a11ymcp:screen_off_vd`)을 유지하고 `dumpsys deviceidle whitelist +<pkg>`로 Doze 예외를 등록합니다.
  4. `ShizukuBridge.ensureDisplayAwakeForVd(ctx)`: 실제 가상 디스플레이 사용 중(`isUsingVirtualDisplay`)이고 UI/가상 디스플레이 MCP 도구 호출 시 화면이 `Dozing`이면 One UI의 `EDGELIGHTING` 차단을 우회해 Shizuku `input keyevent 224` (`KEYCODE_WAKEUP`) + 5초 `SCREEN_DIM_WAKE_LOCK`으로 **잠금(`deviceLocked=1`)은 풀지 않은 채** 디스플레이만 `STATE_ON`으로 깨워 `a11y_dump` · `a11y_click_node`가 정상 동작하도록 합니다. (Shizuku 중단으로 Lite 폴백 시에는 실행하지 않음)

### C. 가상 디스플레이 뒤로가기 (`sendBackToVirtualDisplay`)
- `InputManagerGlobal.injectInputEvent()`에 `KeyEvent.setDisplayId(virtualDisplayId)`를 지정해 `KEYCODE_BACK`을 직접 주입합니다.
- 실패 시 `Settings.Secure.navigation_mode == 2`(제스처 내비게이션)인 경우에만 `input -d <id> swipe` 폴백을 사용합니다.

---

## 5. IME(키보드) 및 텍스트 입력 처리 (`ACTION_SET_TEXT`)

- `ShizukuControlService.hideImeOnDisplay(displayId)`에서 `IWindowManager.setDisplayImePolicy(displayId, 2)`(`DISPLAY_IME_POLICY_HIDE`)와 `setShouldShowIme(displayId, false)`를 호출해 가상 디스플레이 앱 때문에 메인 화면에 키보드가 **새로 올라오지 않도록** 차단합니다.
- `McpAccessibilityService.setText()`는 **가상 디스플레이(`displayId != 0`)일 때 `ACTION_SET_TEXT`만 허용**하며, `ACTION_FOCUS` 폴백은 `Display.DEFAULT_DISPLAY (0)`일 때만 수행합니다.
- **알려진 안드로이드 구조적 제약**:
  - 안드로이드 시스템은 디스플레이와 무관하게 단일 `InputMethodManagerService`를 공유합니다. 따라서 메인 화면(예: Termux)에 이미 키보드가 열려 있는 상태에서 가상 디스플레이 내부의 `EditText`를 **탭**하면, 포커스 전환에 따라 기존 메인 화면 키보드가 내려갔다가 메인 화면 포커스 시 다시 올라올 수 있습니다. (입력 시 탭 대신 `a11y_set_text`를 우선 사용하는 것이 좋습니다.)
  - 일부 앱(예: 요기요 `NewMainActivity` → `SearchActivity`)은 비신뢰 가상 디스플레이에서 새 액티비티 전환 시 일시적으로 Display 0에서 열린 뒤 `ensureActivePkgOnVirtualDisplay()`에 의해 가상 디스플레이로 복귀하는 순간 깜빡임이 발생할 수 있습니다.

---

## 6. MCP 엔드포인트 및 인증 요약

- **서버 주소**: `http://127.0.0.1:8765`
- **인증**:
  - `POST /auth/pair` (`{"otp": "<8자리 페어링 OTP 또는 6자리 TOTP>"}`) → Bearer 토큰 발급 (기본 OFF, 1회용 OTP 발급 시 5분간 자동 허용)
  - 또는 매 요청 헤더에 `X-OTP: <OTP>` / `Authorization: Bearer <token>` 전달
- **주요 MCP 툴 (`POST /mcp`, `tools/call` — 총 76개, `McpToolConfig`로 개별 ON/OFF 가능)**:
  - **UI 제어 · 앱**: `a11y_launch_app` (`show_window` 지원), `a11y_virtual_display_visibility`, `a11y_virtual_display_close`, `a11y_force_stop_app`, `a11y_open_url` (`show_window` 지원), `a11y_inspect_deeplinks`, `a11y_list_apps`, `a11y_app_usage`, `a11y_share_text`, `a11y_dump`, `a11y_wait_for_node`, `a11y_scroll_to`, `a11y_tap`, `a11y_double_tap`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text` (`submit` 지원), `a11y_global_action` (`enter`/`search`/`tab`/`del`/`lock_screen` 포함), `a11y_screenshot`
  - **알림 · 대화상자 · 클립보드**: `a11y_get_notifications`, `a11y_notification_action`, `a11y_cancel_notification`, `a11y_dialog_confirm`, `a11y_dialog_input`, `a11y_dialog_choice`, `a11y_clipboard_get`, `a11y_clipboard_set`, `a11y_toast`, `a11y_notify`
  - **기기 · 연결 · 미디어 · 카메라 · 센서**: `a11y_device_status`, `a11y_wake_screen`, `a11y_set_volume`, `a11y_set_brightness`, `a11y_set_screen_timeout`, `a11y_power_save`, `a11y_set_rotation`, `a11y_flashlight`, `a11y_set_connectivity` (`wifi`/`bluetooth`/`nfc`/`data`/`dnd`/`airplane`), `a11y_wifi_info`, `a11y_wifi_connect`, `a11y_bluetooth_devices` (`scan` 지원), `a11y_bluetooth_action`, `a11y_media_control`, `a11y_play_sound`, `a11y_record_audio`, `a11y_take_photo`, `a11y_set_alarm`, `a11y_set_timer`, `a11y_vibrate`, `a11y_speak`, `a11y_sensors`
  - **개인정보 · 통신 · 파일 · 고급**: `a11y_get_location`, `a11y_geocode`, `a11y_search_contacts`, `a11y_add_contact`, `a11y_update_contact`, `a11y_delete_contact`, `a11y_calendar_events`, `a11y_calendar_add`, `a11y_calendar_update`, `a11y_calendar_delete`, `a11y_get_sms`, `a11y_get_mms_attachment`, `a11y_send_sms`, `a11y_get_call_log`, `a11y_call`, `a11y_end_call`, `a11y_file_list`, `a11y_file_read`, `a11y_file_write`, `a11y_file_manage`, `a11y_send_broadcast`, `shizuku_exec`, `a11y_shizuku_control`
