# `a11ymcp` 구현 구조 및 인수인계 문서 (Handoff Guide)

다른 환경/세션에서도 `a11ymcp` (`com.djjproject.a11ymcp`) 개발·빌드·디버깅을 바로 이어서 진행할 수 있도록 아키텍처, 주요 설계 결정, 제약 사항 및 빌드/테스트 절차를 정리한 문서입니다.

---

## 1. 프로젝트 위치 및 빌드/배포 방법

- **루트 디렉터리**: `a11ymcp/`
- **패키지명 / 앱 이름**:
  - Full: `com.djjproject.a11ymcp` (`A11yMCP`)
  - Lite: `com.djjproject.a11ymcplite` (`A11yMCP Lite`) — `--rename-manifest-package`로 분리되어 동시 설치 가능
- **APK 빌드 스크립트**: `build_apk.sh`
  - Android SDK Build-Tools(`aapt2`, `d8`, `apksigner`)와 `javac`를 직접 호출해 **Full(`AndroidManifest.xml`, 131개 도구, Shizuku 포함)**과 **Lite(`AndroidManifest.lite.xml`, 90개 최소 권한 도구, Shizuku 제외)** 2종의 서명 APK를 한 번에 생성하고 루트의 `a11ymcp-full.apk`, `a11ymcp-lite.apk`, `a11ymcp.apk`(git 비추적, `.gitignore`)로 출력하며 GitHub Release 자산으로만 배포합니다.
  - 패키지 버전은 루트의 `VERSION` 파일(또는 `APP_VERSION_NAME`)과 `git rev-list --count HEAD`(또는 `APP_VERSION_CODE`)에서 자동 주입되며, 앱 헤더와 `/health` 응답에 표시됩니다.

```bash
cd a11ymcp
bash build_apk.sh
adb install -r a11ymcp-lite.apk   # 또는 a11ymcp-full.apk
```

---

## 2. 핵심 컴포넌트 구조

| 파일 | 역할 |
|---|---|
| `MainActivity.java` & `AppLanguage.java` | iOS 스타일 플로팅 알약 5탭 하단 네비게이션 바(`제어/상태`[`제어`\|`디스플레이`\|`안전`] · `연결`[`인증`\|`Tailscale`\|`세션목록`] · `자동화`[`루틴`\|`예약작업`\|`트리거`\|`백업·복구`] · `로그` · `설정`[`권한·정책`\|`버전`\|`오픈소스 라이선스`]), 14페이지 통합 연속 `SwipePagerView` & 상·하단 바 좌우 스와이프 제스처, 상단 아이콘 칩 서브탭 바(`makeSubTabChipBar`, `ic_sub_*`, 대칭 여백), 인앱 한국어/영어/시스템 언어 선택기(`AppLanguage.wrap` + `values`/`values-en/strings.xml`), `제어/상태` 탭 상태창(Funnel URL 다음 줄 `• ` 열 시작 정렬)·MCP 서버 제어 3버튼 가로 3등분 배치(`MCP 서버 시작/중지`[Funnel 동시 시작]·`MCP 포트 변경`·`원격 제어 일시정지`, 상단 `ic_srv_*` 아이콘)·헤더 Shizuku 시작/중지 버튼(`ic_shizuku`, Full 전용), `제어/상태 · 안전` 탭 내 `FLAG_SECURE`·`setRecentsScreenshotEnabled`(API 33+) 토글 및 `민감정보 가리기` 카드(`Tailscale 주소` 마스킹[복사·QR 페이로드는 원본 유지] · `로그 간략화 표시`[원본 로그 저장 유지, 로그창 표시만 마스킹/간략화]), `연결` 탭 내 OAuth 2.0 우선/OTP 2순위 세그먼트 및 OAuth MCP URL QR 코드 팝업(`PureQrEncoder`), `자동화 루틴` 1줄 3버튼(`실행`·개별 루틴별 `중지`[확인 팝업]/`편집`/`로그`)+상단 실행 중 개수(`실행 중 (N개)`)·`[전체]`/`[실행 중만]` 필터·우측 `⋮` 더보기 메뉴(`스크립트 보기`·`화면모드 변경`·`홈 화면 바로가기`·`공유`·`삭제`)·설명 2줄 접기/펼치기·실행 시간 `s` 단위·전체화면 로그/스크립트 뷰어(로그 자동 줄바꿈·코드 가로 스크롤·줄번호·복사)·`.a11ymcp`/`.json` 개별 공유/가져오기(단일 파일 가져오기 기본값: 같은 ID 덮어쓰기), `예약작업` 탭(목록·ON/OFF·`⋮` 설정 전용 공유/삭제·1줄 `실행`/`대상 바로가기`[루틴 탭 이동·상단 크롬 높이 보정 스크롤·2초 하이라이트]), `트리거` 탭(상단 `가져오기`·`⋮` 설정 전용 공유/편집/삭제), `백업·복구` 탭(루틴·예약작업·트리거·변수 전체 `.zip` 저장/공유·병합/덮어쓰기 복구·클립보드·외부 `.a11ymcp` `ACTION_VIEW` 바로 열기·하단 `자동화 전체 초기화`), `버전` 탭(균등 3버튼 + 상단 벡터 아이콘 `ic_ver_*` + 하단 릴리즈 노트), 모든 팝업 `Gravity.CENTER` 중앙 정렬, 제스처 바 인셋 & 스크롤 하단 패딩(`96dp`) |
| `McpBridgeService.java` | `specialUse` 포그라운드 서비스로 `McpHttpServer` · `TsnetBridge` 수명주기 및 `ACTION_RUN_AUTOMATION` WakeLock 실행 관리 (`server_desired`/`tsnet_desired` 영속화 및 부팅 시 이전 실행 상태 자동 복구, `remote_paused` 영속화 + `ScriptRunner` 즉시 중단, API 36+ `POST_PROMOTED_NOTIFICATIONS` Live Updates 상태바 알약 및 제어 중 알림에 활성 클라이언트명 표시, 15초 헬스체크 & 30초 단선/복구 로컬 알림, Shizuku 재연결 시 Lite 폴백 알림 자동 삭제) |
| `McpHttpServer.java` | 기본 `127.0.0.1:8765` HTTP/JSON-RPC MCP 서버 (`/health`, `/auth/pair`, `/.well-known/*`, `/register`, `/authorize`, `/token`, `/oauth/device`, `/verify`, `/mcp`, `/api/*`, `/internal/script/call` 루프백 1회용 토큰 RPC(`JSONArray` 도구 출력 자동 `items`/`nodes` 파싱 및 `text` 하위호환 유지)), `resources/list`·`resources/read`(`a11ymcp://script-api`), 공통 요청 파이프라인(Bearer/OAuth 인증 → `server_paused` 차단 → `McpScopeConfig` 스코프 검증 → `ScreenLeaseManager` 락 → 툴 실행 → `finish: true` 즉시 완료·해제·큐 재생), `initialize` `clientInfo.name` 자동 세션/토큰 라벨 갱신, `[YYYY-MM-DD HH:mm:ss]` + `[클라이언트명]` 로그 포맷, `executeToolInner` 3분할(`executeSystemAndScheduleTools`·`executeDeviceAndAutomationTools`, ART 16,384 컴파일 제한 대응), `a11y_launch_app`/`a11y_open_url` `package`/`pkg` 별칭·`wait_package`/`timeout_ms` 및 VD 폴백 차단, `shizuku_exec` `command` 별칭·`missing_cmd` 검증, `a11y_batch` 실행기 및 10MB 로그 로테이션 |
| `OAuthManager.java` & `OAuthHttpHelper.java` | OAuth 2.0 인가 서버(DCR `/register` 중복 클라이언트 재사용·미사용 자동 정리·전체 정리, `/register` 없이 임의 `client_id`로 `/authorize` 호출 시 HTTPS/loopback URI 검증 후 자동 등록·리다이렉트 URI 추가, Authorization Code + PKCE S256 및 페어링 승인 기반 non-PKCE `/authorize`, `token_endpoint_auth_methods_supported` [`none`·`client_secret_post`·`client_secret_basic`], Device Flow `/oauth/device`·`/verify`, Refresh Token 회전 + 60초 유예, SHA-256 해시 원자적 저장 `oauth_store.json`, Access/Refresh 만료 프리셋 기본 24시간/90일) |
| `ScriptToolGuardConfig.java` | 루틴 내부 `call(...)` 허용/차단 도구 8종 개별 설정 저장소(기본값: `a11y_schedule_update` 허용, 나머지 7종 차단; `자동화 → 루틴 설정` 탭 연동) |
| `ShizukuToggleWidgetProvider.java` / `ShizukuToggleMiniWidgetProvider.java` | Full 전용 홈 화면 Shizuku ON/OFF 글래스 위젯 2종(2×1 필 + 1×1 스쿼클, 연결/권한필요/중지/전환중 4상태 실시간 동기화 및 중지 후 바인더 해제 폴링) |
| `McpToolConfig.java` & `McpScopeConfig.java` | Full **131개**(11개 카테고리) / Lite **90개**(9개 카테고리) 도구 레지스트리(`labelRes`/`descriptionRes`/`categoryRes` 121종 한국어·영어 한 줄 설명 지원), `FULL_ONLY_TOOLS`(41종) 필터링 및 `phone:read`/`phone:control` 스코프 매핑 |
| `ScriptRunner.java` · `ScriptVarStore.java` · `tsnet_jni/script_engine.go` | 내장 `github.com/dop251/goja` JS 엔진(`call`, `sleep`, `log`, `getVar`, `setVar`, `delVar`, `nowMs`, `waitForText`, `env`), `runRoutine(idOrName, args?)` 동일 VM 서브루틴 즉시 호출(데드락 없음, 최대 깊이 8), `timeout_sec=0` 무제한 실행(기본값 `0`, 양수 지정 시 ≥5초)·`activeRoutineId` 개별 실행 추적·`vm.Interrupt` 강제 중지·`VolumePause` 연동, 재귀 도구 차단, 영속 KV 저장소(200키/256KB) |
| `AutomationStore.java` & `AutomationShortcutActivity.java` | 단독 실행 JS 루틴 저장소(개수 제한 없음, 최근 50줄 로그, `store_id`/`store_version` 추적, 루틴별 `display_mode` [`default`/`virtual`/`desktop`/`main`] 전환·복원) 및 홈 화면 고정 바로가기 투명 런처 |
| `RoutineStoreHelper.java` · `RoutineStoreUiHelper.java` · `RoutineStoreOAuthActivity.java` | GitHub Pages(`djjproject/a11ymcp-routines`) + GitHub Issues 기반 서버리스 루틴 스토어 클라이언트 (`자동화 → 스토어` 전용 서브탭 [페이지 7], 1줄 3등분 필터 `전체`/`내 루틴`/`카테고리 ▾`, 8종 카테고리 [`general`/`finance`/`shopping`/`voucher`/`utility`/`notification`/`system`/`tutorial`], `PullRefreshScrollView` 카드 위 당겨서 새로고침, CDN 캐시 우회 `?t=`, 원본 바이트 SHA-256 검증 설치/업데이트, 전체화면 가로/세로 스크롤 코드 미리보기 팝업, GitHub 원클릭 OAuth 리다이렉트+PKCE `a11ymcp://oauth/callback`, 작성자 본인 전용 카테고리 변경/삭제, HTTPS `https://djjproject.github.io/a11ymcp-routines/r/<id>/` 공유 + `a11ymcp://store/routine/<id>` 딥링크 바로 열기, Full/Lite 공용) |
| `EventTriggerEngine.java` · `QuickTriggerTileService.java` · `LocationGeofencePickerDialog.java` | 통합 이벤트 드리븐 트리거 런타임(`app_foreground`, `screen`, `power`, `battery`, `wifi`, `bluetooth`, `broadcast`, `call`, `file_watch`, `location`[Google 위치 API `addProximityAlert` + 무부하 `PASSIVE_PROVIDER` 지오펜스, `+15m` 히스테리시스]), A11yMCP Material 3 전체화면 지도 지오펜스 피커(`LocationGeofencePickerDialog`), 퀵패널 타일 3슬롯(`Tile1`~`Tile3`), `McpHttpServer` `/webhook/<id>` 시크릿/Bearer·OAuth 이중 인증 지원 |
| `AutomationBackupHelper.java` & `ApkFileProvider.java` | 자동화 루틴·예약작업·알림 트리거(`triggers/*.a11ymcp` + 구형 `notification_triggers.json` 호환)·스크립트 변수 전체 `.zip` 백업/복구(Zip Slip·10MB 가드, 병합/덮어쓰기) 및 루틴/예약작업(설정 전용)/트리거(설정 전용) 개별 `.a11ymcp` Export·공유(`cache/exports/`)·Import(`ACTION_VIEW`/클립보드/SAF) |
| `NetworkAndFileToolsHelper.java` | `a11y_wol`, `a11y_ping`, `a11y_http_request`(Self-SSRF 차단), `a11y_zip`(Zip Slip/200MB·2000파일 가드), `a11y_file_info`(4MB Base64), `a11y_app_info`, `a11y_logcat` |
| `PureQrEncoder.java` & `VisionAndMediaToolsHelper.java` | 순수 Java QR 생성(`a11y_generate_qr`), 조건부 OCR(`a11y_ocr`, 미번들링 `ocr_model_not_installed`), EXIF/미디어 태그(`a11y_media_tags`), 동영상 녹화(`a11y_record_video`) |
| `CallAndConnectivityHelper.java` | Full 전용 통화 수신/벨소리 무음(`a11y_answer_call`), 통화 상태(`a11y_call_state`), 오디오 라우팅(`a11y_audio_route`), Wi-Fi 핫스팟(`a11y_tethering`), 데이터 사용량(`a11y_data_usage`) |
| `McpScopeConfig.java` & `ScreenLeaseManager.java` | `phone:read`/`phone:control` 스코프 매핑 및 멀티 클라이언트·자동화 화면 점유 락(읽기 10초/제어 30초 + `a11y_release` 반납, 비화면 루틴 우회·트리거 즉시 스킵·예약 60초 대기·수동 실행 유휴 리스 즉시 선점 및 `inFlight` 3초 대기) |
| `OtpAuthManager.java` | 8자리 1회용 페어링 OTP(5분 유효), 신규 인증 요청 ON/OFF 게이트, `/auth/pair` Bearer 세션 발급, 상수 시간 비교(`MessageDigest.isEqual`) 및 영속화된 지수 백오프 잠금(5회 실패 시 30초→최대 15분) |
| `McpAccessibilityService.java` | 타겟 디스플레이 UI 트리 덤프(`a11y_dump`, Compose `AndroidView` 투명 래퍼 패스스루, 세대형 `node_id` 재사용, 제어문자 제거, `VirtualDisplayOverlay.isOpen()` 시 가상 디스플레이 우선 라우팅), `screen_diff`(`ScreenDiffCache`), `a11y_read_list`(`ListMerge`), `ime_fallback`(`ImeEditor`, API 33+, `offset == -1` `commit_mode` 지원), `RiskGuard` 좌표/노드 사전 검사, 볼륨 다운 3회 킬스위치(`VolumePause`, 키 비소비) |
| `ScreenshotHelper.java` | `ScreenshotContextStore` 기반 `screenshot_id` `screen_changed`/`stale_screenshot` 가드, `grid`·`crop`·`zoom`·`max_width`·JPEG/PNG/WebP 변환 및 이미지→화면 좌표 역변환, `return_screenshot`, `save_path`(원본 해상도 크롭·확장자 기반 포맷 추론·원자적 저장·MediaStore 스캔·`mask_passwords`) & `return_image: false` |
| `McpNotificationListenerService.java` & `WebhookDispatcher.java` | 알림 리스너 3상태(`connected`/`granted_unbound`/`not_granted`) 분리 감지, 상태바 알림 조회/액션, 유계 큐(64) 기반 HMAC-SHA256 서명 및 SSRF 방어 알림·예약 이벤트 Webhook (`tsnet_jni` 경유 Tailnet URL 지원) |
| `ScheduledTaskStore.java` · `ScheduledTaskScheduler.java` · `ScheduledTaskReceiver.java` · `ScheduledTaskExecutor.java` | 예약·반복 자동화 작업(`once`/`daily`/`weekly`/`interval_min` ≥1분, 개수 제한 없음), `AlarmManager` + `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` 알람·서버/Funnel 자동 복구 및 Shizuku 업데이트 후 재실행 안전망, `ACTION_LOCATION_GEOFENCE` 지오펜스 브로드캐스트 수신, WakeLock 보호, 로컬 배치(`runInternalBatch`) 및 Webhook(`scheduled_trigger`) 실행 |
| `ShellBackend.java` & `ShellBackendRegistry.java` | 특권 셸/가상 디스플레이 백엔드 추상화 (`Shizuku` ↔ `EmbeddedWadbBackend` 전환, Lite 모드는 `setLiteMode(true)`로 `wadb` 기본 고정) |
| `WadbClient.java` · `WadbDiscovery.java` · `WadbPairReceiver.java` · `WadbWatchdog.java` · `tsnet_jni/wadb.go` | 앱 내장 무선 디버깅(WADB) 셀프 페어링(mDNS 탐색 + 알림 `RemoteInput` + Go TLS 1.3 `ExportKeyingMaterial` + 6바이트 packed `PairingPacketHeader` SPAKE2 핸드셰이크 + `shell:` 스트림) |
| `VirtualDisplayOverlay.java` · `VirtualDisplayActivity.java` · `VdDriftWatchdog.java` · `BackgroundMuteManager.java` | `ownerBinder` + `DisplayManager` 생존 검증 기반 stale 디스플레이 자동 재생성, 검은 프레임 필터링(초기 300ms + 전환 중 400ms 프리즈 커버), Dynamic Island 216×36dp Gemini 글로우 알약(`notifyStep`/`notifyCompleted` 3회 점멸, `vd_show_window` 상태 동기화 및 `ACTION_CANCEL` 무시), PiP 전체화면 이동 시 활성 가시 앱 우선 이동(`findStackOnDisplay` visible-first) 및 드래그 가능한 **`PiP로`** 플로팅 복귀 알약(`showReturnToPipPill`), 헤드리스 `ImageReader` 호스트, 3초 주기 Display 0 이탈 자동 복구(`VdDriftWatchdog`), VD 앱 단위 `PLAY_AUDIO` AppOp 자동 음소거·전환/종료/크래시 복구(`BackgroundMuteManager`) |
| `ShizukuBridge.java` & `ShizukuControlService.java` | `ensureBoundBeforeAction`(2.5초 쿨다운 + `READY_WAIT_LOCK`), `isUsingVirtualDisplay` 모드 기반 판별, `findStackOnDisplay` `includeInvisible` 플래그(`pkgFilter` 이동 시만 Display 0 `visible=false` 태스크 허용), `verifyAndRecoverCrossAppOnMain`(`launchedFromPackage` 검증으로 메인 디스플레이 앱 이탈/납치 차단), **2단 고속 VD 가드**(`IActivityController` `exported=true` `FLAG_ACTIVITY_NEW_TASK` VD 직행 리다이렉트 + `ITaskStackListener` 수십 ms 즉시 회수), `VirtualDeviceManager`(VDM, API 34+ `com.android.shell` CDM association 자동 생성 + `AttributionSource` 보정 + 포커스 격리 플래그) / Legacy 백엔드 선택(`auto`/`legacy`/`vdm` + UI 현재 백엔드 표시), `cleanupOrphanedSplitTasksOnDisplay`(VD 종료 시 고아 split Task 자동 정리), `TX_MOVE_TO_VD` 태스크 복구, `TX_SET_PLAY_AUDIO_OP`/`TX_GET_PLAY_AUDIO_OP`, `TX_GET_CLIPBOARD`/`TX_SET_CLIPBOARD`(`UID 2000` `IClipboard` 바인더 백그라운드 클립보드 읽기/쓰기, Lite·미연결 시 `ClipboardManager` 폴백), `Display.STATE_ON` 엄격 판별(AOD `STATE_DOZE` 구분) 및 단계적 display group wake |
| `TsnetBridge.java` & `tsnet_jni/tsnet_jni.go` | Go/JNI 기반 내장 Tailscale Funnel 브리지 (System DNS → Public DNS → DoH 파이프 폴백 + Funnel TLS 인증서 6시간 메모리 캐시(`loadCachedFunnelCert`) + HTTP `ReadHeaderTimeout: 15s`/`IdleTimeout: 120s` + `resetNodeState` 초기화 + `TS_START_ERROR` 구조화) + `tsnetSendWebhook` Tailnet HTTP 클라이언트 + `wadbPair`/`wadbExec` |
| `CompletionCueHelper.java` | 작업 완료 1.5초 디바운스 스타일별 2단 진동 파형(글래스 `85+145ms`·벨벳 `110+185ms`·펄스 `70+125ms`) + 스테레오 44.1kHz PCM 3종 완료음(`글래스`/`벨벳`/`펄스`/`OFF`, 은은한 `0.30` 리니어 출력, `USAGE_NOTIFICATION`, 미리듣기 지원) |
| `EdgeLightingOverlay.java` & `WakeActivity.java` | 풀화면(`Display 0`) 회전 `SweepGradient` 엣지라이팅 (`A11yMCP 제어 중 · <클라이언트명>` 하단 알약) + 옵트인 AMOLED 올블랙 오버레이(`0.01f` 밝기), `WakeActivity` 투명 화면 깨우기 및 `requestDismissKeyguard` (`credential_required` 가드 포함) |
| `UserGuideOverlay.java` | `a11y_guide_user` 터치 통과 포인터(`pointer_label`) + 드래그 가능한 안내 배너(`title`, `banner_x`/`banner_y`/`banner_position`, `WINDOW_TITLE="A11yMCP_UserGuide"`). `compact: true` 한 줄 슬림 배너, `watch_gone`/`watch_text` 250ms 화면 변화 자동 완료(`McpAccessibilityService.hasTextOnTargetDisplay`, VD 실행 중 Display 0 시스템 지문 다이얼로그 감지 + 자체 오버레이 제외, `completed_by` 반환), `keep_open: true` + `action: show|update|close` 깜빡임 없는 인플레이스 갱신 지원 |
| `RiskGuard.java` & `VolumePause.java` | 보이지 않는 유니코드(`Cf`, Hangul Filler, Tags 등) 제거 + NFKC·동형문자 정규화 송금/이체/출금 차단, 1.2초 내 볼륨 다운 3연타 일시정지 상태 머신 |
| `AppUpdateHelper.java` · `ApkFileProvider.java` · `AppAccessConfig.java` | GitHub Releases 자동 업데이트(`/releases?per_page=10` 최고 버전 선택·다운로드 APK `PackageArchiveInfo` 패키지/버전 사전 검증, Shizuku 무인 설치 시 `/data/local/tmp/a11ymcp_update.sh` `setsid` + `trap '' HUP TERM` + `pidof` 재시도 루프 + `MY_PACKAGE_REPLACED` 이중 재실행 안전망), 시작 시 잔여 `a11ymcp-update.apk` 자동 정리(`cleanupStaleUpdateApk`), 읽기 전용 `content://` 제공, 앱별 A11y 허용/차단 정책 |

---

## 3. 디스플레이 모드 및 3단 토글 설계

`MainActivity`의 `디스플레이` 카드 세그멘티드 컨트롤(`앱 실행 디스플레이`)과 `ShizukuBridge` (`SharedPreferences: "a11y_mcp_ui"`)가 아래 3가지 실행 모드를 관리합니다.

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

- `a11y_launch_app`, `a11y_open_url`, `/api/launch`는 앱 UI에서 선택한 디스플레이 모드(`자체` / `가상` / `데스크탑`)와 창 표시 모드(`ON` / `알약` / `버블` / `OFF`)를 최우선으로 따릅니다(`show_window` 오버라이드 스키마 제거 및 무시). 사용자가 명시적으로 요청할 때만 `a11y_virtual_display_visibility`(`visible`)로 PiP 창 표시/최소화를 전환할 수 있습니다. (`vd_open`, `vd_launch_app`, `vd_tap`, `vd_move_to_main`은 MCP에서 제거됨)

---

## 4. PiP 렌더링 및 가상 디스플레이 안정화 포인트

### A. `TextureView` → `SurfaceView` (`AspectSurfaceView`) 교체
- 기존 `TextureView` + `setSourceRectHint(savedPipBounds)` 조합에서 PiP 전환 시 버퍼 스케일링이 어긋나 화면이 잘리는 현상이 있어 `SurfaceView` + `holder.setFixedSize(vdWidth, vdHeight)`로 교체했습니다.
- `SurfaceFlinger`가 `vdWidth x vdHeight` 버퍼를 PiP 창 크기에 맞춰 직접 하드웨어 스케일링합니다.
- `buildPipParams()`에서는 저장된 PiP 좌표가 아니라 PiP 진입 전 `surfaceView.getGlobalVisibleRect()`만 `setSourceRectHint`로 전달합니다.

### B. `FLAG_TRUSTED` + `FLAG_STEAL_TOP_FOCUS_DISABLED` + `FLAG_OWN_FOCUS` 조합 (핵심 해결)
- `VIRTUAL_DISPLAY_FLAG_TRUSTED (1024)`만 단독으로 켜면 가상 디스플레이가 `topFocusedDisplay`를 빼앗아 메인 화면 앱(카카오톡 등)이 가상 디스플레이로 실행되는 문제가 생기고, `TRUSTED`를 완전히 빼면 반대로 가상 디스플레이 앱(`SearchActivity` 등)이 일시적으로 Display 0으로 튀어나가는 문제가 발생했습니다.
- `ShizukuControlService.java`에서 Android 14+(API 34+)에서는 `DisplayManager`의 `VIRTUAL_DISPLAY_FLAG_TRUSTED`, `VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED`, `VIRTUAL_DISPLAY_FLAG_OWN_FOCUS` 3종이 모두 있을 때만 함께 적용하고(`vd_isolate_focus` 기본값 `true`), Android 13 이하에서는 `TRUSTED`와 `hideImeOnDisplay`를 건너뛰어 메인 화면 포커스·IME 간섭을 방지합니다. 또한 `IWindowManager.setDontMoveToTop(vd, true)` / `setCanStealTopFocus(vd, false)`까지 적용하고 PiP 확대·종료 시 Display 0 IME 정책을 복구합니다.
- Android 13 이하에서 `vd_isolate_focus`가 ON일 때 `tap`/`longPress`/`swipe`/`multiTap`/`tapSequence`는 접근성 노드 액션(`ACTION_CLICK`/`ACTION_LONG_CLICK`/`ACTION_SCROLL_*`)을 우선 시도하며, 메인 화면에 키보드(`TYPE_INPUT_METHOD`)가 떠 있으면 `input -d` 터치 주입을 건너뛰어 타이핑 중단을 방지합니다.
- 결과:
  1. 메인 화면에서 일반 실행한 앱(`Settings` 등)은 `Display 0`에 정상 실행 (가상 디스플레이로 안 끌려감).
  2. 가상 디스플레이 앱(`Yogiyo` `NewMainActivity` → `SearchActivity`)은 `move-stack` 없이도 `Display 0`으로 튀어나가지 않음.
  3. 가상 디스플레이가 독립 포커스(`OWN_FOCUS`)를 갖고 전역 포커스를 훔치지 않으므로(`STEAL_TOP_FOCUS_DISABLED`), 가상 디스플레이 내부 `EditText`를 탭해도 메인 화면(Termux)에 열려 있던 키보드(`mInputShown=true`)가 내려가지 않음.
- 구형 Android에서 `STEAL_TOP_FOCUS_DISABLED` 필드가 없으면 안전하게 `TRUSTED` 없는 기본 플래그(`1 | 8 | 64 | 128`)로 폴백합니다.

### C. 화면 꺼짐 / 잠금 시 가상 디스플레이 실행 (`vd_screen_off_run`)
- `MainActivity`의 `디스플레이` 카드 토글(`ShizukuBridge.PREF_VD_SCREEN_OFF_RUN`, Full 기본값 `true`, Lite에서는 `false` 반환 및 숨김)로 ON/OFF 가능합니다.
- ON 시 동작:
  1. `ShizukuControlService.createVirtualDisplay()`가 `PUBLIC (1)`을 유지한 채 `FLAG_ALWAYS_UNLOCKED (4096) | FLAG_OWN_DISPLAY_GROUP (2048)` 조합을 우선 적용해 접근성 서비스의 창 추적을 유지하고 `setShouldShowWithInsecureKeyguard(true)`를 설정합니다.
  2. `VirtualDisplayOverlay.open()`이 메인 화면 OFF(`!PowerManager.isInteractive()`) 또는 잠금(`KeyguardManager.isKeyguardLocked()`)을 감지하면 자동으로 `ImageReader` 헤드리스 Surface(`openHeadless`)를 연결해 버퍼를 소비하며 계속 렌더링합니다.
  3. `McpBridgeService`가 `PowerManager.PARTIAL_WAKE_LOCK` (`a11ymcp:screen_off_vd`)을 유지하고 `dumpsys deviceidle whitelist +<pkg>`로 Doze 예외를 등록합니다.
  4. `ShizukuBridge.ensureDisplayAwakeForVd(ctx)`: 실제 가상 디스플레이 사용 중(`isUsingVirtualDisplay`)일 때 메인 화면(`DEFAULT_DISPLAY`)을 깨우지 않고 해당 가상 디스플레이(`vdId`)의 `STATE_ON`만 확인해 `input -d <vdId> keyevent 224`로 VD 디스플레이 그룹만 깨웁니다.

### D. 가상 디스플레이 뒤로가기 (`sendBackToVirtualDisplay`)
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

- **서버 주소**: 기본 `http://127.0.0.1:8765`. Full과 Lite 각각 서버를 중지한 상태에서 `제어/상태 → 서버 제어 → MCP 포트 변경`으로 1024~65535 중 선택합니다. UI 입력, 서비스 시작, 저장값 복원 시 `McpBridgeService.portErrorRes()`로 시스템 포트(0~1023)와 주요 서비스 포트(3306, 5432, 8080 등)를 거부합니다. 저장값이 유효하지 않으면 기본 포트를 사용합니다. `McpBridgeService`는 루프백 바인딩 성공 후에만 `a11y_mcp_service`의 `mcp_port`를 저장합니다. 앱의 연결 주소, Tailscale 프록시, 자동화·예약 스크립트는 `getServerPort()`로 실행 중인 포트 또는 저장값을 참조합니다.
- **인증**:
  - **OAuth 2.0 (PKCE S256 · Device Flow)**: `/.well-known/oauth-protected-resource`, `/.well-known/oauth-authorization-server`, `POST /register`, `GET/POST /authorize`, `POST /token`, `POST /oauth/device`, `GET/POST /verify` (`phone:read` / `phone:control` 스코프, 기본 Access 1시간 / Refresh 30일)
  - **OTP / Bearer**: `POST /auth/pair` (`{"otp": "<8자리 페어링 OTP>"}`) → Bearer 토큰 발급 (기본 OFF, 1회용 OTP 발급 시 5분간 자동 허용) 또는 `X-OTP` / `Authorization: Bearer <token>` 헤더 전달
- **주요 MCP 툴 (`POST /mcp`, `tools/call` — 총 131개 / 11개 카테고리 + 게이트웨이 3도구, Lite 90개 / 9개 카테고리, `McpToolConfig`로 개별 ON/OFF 및 한 줄 설명 표시 가능)**:
  - **1. 화면 · UI 조작 (19)**: `a11y_dump`, `a11y_screenshot`, `a11y_pixel_color`, `a11y_read_list`, `a11y_tap`, `a11y_double_tap`, `a11y_multi_tap`, `a11y_tap_sequence`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text`, `a11y_wait_for_node`, `a11y_scroll_to`, `a11y_global_action`, `a11y_batch`, `a11y_guide_user`, `a11y_release`
  - **2. 앱 · 가상 디스플레이 (10)**: `a11y_launch_app`, `a11y_open_url`, `a11y_list_apps`, `a11y_app_info`, `a11y_share_text`, `a11y_virtual_display_visibility`, `a11y_virtual_display_close`, `a11y_force_stop_app`, `a11y_app_usage`, `a11y_inspect_deeplinks`
  - **3. 알림 · 팝업 · 클립보드 (12)**: `a11y_get_notifications`, `a11y_notification_action`, `a11y_cancel_notification`, `a11y_notify`, `a11y_toast`, `a11y_dialog_confirm`, `a11y_dialog_input`, `a11y_dialog_choice`, `a11y_dialog_datetime`, `a11y_dialog_web`, `a11y_clipboard_get`, `a11y_clipboard_set`
  - **4. 예약 자동화 (5)**: `a11y_schedule_list`, `a11y_schedule_create`, `a11y_schedule_update`, `a11y_schedule_delete`, `a11y_schedule_run_now`
  - **4-2. 자동화 · 스크립트 (7)**: `a11y_script_api`, `a11y_script_run`, `a11y_automation_list`, `a11y_automation_save`, `a11y_automation_delete`, `a11y_automation_run`, `a11y_automation_stop`, `a11y_ai_traces`
  - **5. 기기 제어 · 알람 · 센서 (12)**: `a11y_device_status`, `a11y_wake_screen`, `a11y_set_volume`, `a11y_set_brightness`, `a11y_set_screen_timeout`, `a11y_set_rotation`, `a11y_flashlight`, `a11y_vibrate`, `a11y_set_alarm`, `a11y_set_timer`, `a11y_power_save`, `a11y_sensors`
  - **6. 네트워크 · 연결 (10)**: `a11y_wifi_info`, `a11y_wol`, `a11y_ping`, `a11y_http_request`, `a11y_set_connectivity`, `a11y_wifi_connect`, `a11y_tethering`, `a11y_data_usage`, `a11y_bluetooth_devices`, `a11y_bluetooth_action`
  - **7. 미디어 · 카메라 · QR/OCR (9)**: `a11y_media_control`, `a11y_play_sound`, `a11y_speak`, `a11y_generate_qr`, `a11y_ocr`, `a11y_media_tags`, `a11y_take_photo`, `a11y_record_video`, `a11y_record_audio`
  - **8. 전화 · 문자 (9, Full)**: `a11y_get_sms`, `a11y_get_mms_attachment`, `a11y_send_sms`, `a11y_get_call_log`, `a11y_call`, `a11y_answer_call`, `a11y_end_call`, `a11y_call_state`, `a11y_audio_route`
  - **9. 개인정보 (위치 · 연락처 · 캘린더) (10, Full)**: `a11y_get_location`, `a11y_geocode`, `a11y_search_contacts`, `a11y_add_contact`, `a11y_update_contact`, `a11y_delete_contact`, `a11y_calendar_events`, `a11y_calendar_add`, `a11y_calendar_update`, `a11y_calendar_delete`
  - **10. 파일 · 시스템 · 디버깅 (10)**: `a11y_file_list`, `a11y_file_read`, `a11y_file_write`, `a11y_file_manage`, `a11y_file_info`, `a11y_zip`, `a11y_send_broadcast`, `shizuku_exec`, `a11y_shizuku_control`, `a11y_logcat`

---

## 7. UI 디자인 규격 및 최근 추가 아키텍처

### A. A11yMCP UI 디자인 시스템 · 타 앱 시안 반영 규격
- **자체 Material 3 팔레트 준수**: 다크(`colBg #111318`, `colSurface #1D2026`, `colSurfaceAlt #252A33`, `colOutline #44474F`, `colPrimary #A8C7FA`, `colOnPrimary #062E6F`, `colTonalBg #2B3447`, `colOnTonal #D3E3FD`) / 라이트(`#F4F6FA`, `#FFFFFF`, `#EFF3FA`, `#C4C7C5`, `#1A73E8`, `#FFFFFF`, `#D3E3FD`, `#041E49`) 토큰을 모든 화면과 다이얼로그에 일관 적용합니다.
- **타 앱 시안 재해석 원칙**: 외부 앱 스크린샷·시안을 참고할 때 레이아웃·색상·불필요한 부가 기능을 그대로 복제하지 않고, 핵심 인터랙션만 추출해 A11yMCP 카드·세그먼트 필·아웃라인 입력칸 규칙에 맞춰 구현합니다.
- **전체화면 에디터·피커 공통 구조**:
  - 상단 헤더: 좌측 타이틀 + 우측 원형 `✕` 닫기 버튼(`36dp`, `colSurface` + `colOutline`)
  - 하단 액션바: `취소`(outlined pill) + `완료`/`저장`(filled `colPrimary` pill) 2버튼 균등 분할(`1f` + `1f`)
  - 아이콘·입력 정렬: 검색바·현위치 버튼 등에는 유니코드 문자 대신 벡터 드로어블(`res/drawable/ic_search.xml`, `ic_my_location.xml`)을 사용하고, 한 줄 `EditText`는 `Gravity.CENTER_VERTICAL` + `includeFontPadding(false)`로 세로 중앙을 맞춥니다.

### B. Google 위치 API 기반 지오펜스 트리거 (`TYPE_LOCATION`)
- **무부하 감지 (`EventTriggerEngine.java`)**: 앱이 GPS를 실시간으로 폴링하지 않고, Android/GMS 시스템 지오펜스(`LocationManager.addProximityAlert`, Android 12+ `PendingIntent.FLAG_MUTABLE` → `ScheduledTaskReceiver` `ACTION_LOCATION_GEOFENCE`)와 배터리 소모가 없는 `LocationManager.PASSIVE_PROVIDER`를 함께 사용해 `enter`(도착) / `exit`(이탈)을 감지합니다.
- **오발화 방지**: 초기화 시 `FUSED_PROVIDER` 최근 위치로 안/밖 상태를 시드하고, 이탈 판정에 `+15m` 히스테리시스와 `lastLocationInside` 중복 차단을 적용합니다. 백그라운드 감지를 위해 `ACCESS_BACKGROUND_LOCATION` 권한을 선언합니다.
- **지도 지오펜스 피커 (`LocationGeofencePickerDialog.java`)**: 외부 SDK·API 키 없이 자체 Canvas 타일 지도(Google Maps 타일 + OSM 폴백)로 핀·반경 원(100m~5km 9단계)을 실시간 렌더링하고, Android `Geocoder` 검색/역지오코딩 및 `DeviceControlHelper.getLocation`(Google `FUSED_PROVIDER`) 현위치 이동을 지원합니다.

### C. 민감정보 가리기 (`제어/상태 · 안전`)
- `uiPrefs`의 `mask_tailscale_url` / `mask_simplify_logs` 스위치로 제어하며, 끄면 즉시 원본 표시로 복원됩니다.
- **Tailscale 주소**: 상태 대시보드, Tailscale 탭, 오류 배너, OAuth 2.0 MCP URL 칩, QR 팝업 하단 캡션, 로그창의 `*.ts.net` 및 로그인 URL을 마스킹하되, 탭 복사 및 QR 코드 페이로드는 원본 URL을 유지합니다.
- **로그 간략화 표시**: `McpBridgeService` / `McpHttpServer`의 원본 로그 저장은 유지하고, 로그 탭 화면(`tvLogs`) 렌더링에서만 요청 메타(`url=`/`from=`/`ts=`/`ua=`), IP, 이메일, 토큰/OTP/비밀값, 긴 인자를 가리고 간략 표시합니다.

### D. 백그라운드 클립보드 · Shizuku 자가 업데이트 · 루틴 제작 규격
- **클립보드 (`ShizukuControlService` `TX_GET_CLIPBOARD` / `TX_SET_CLIPBOARD`)**: Full + Shizuku 환경에서는 `UID 2000` `IClipboard` 바인더로 다른 앱 화면에서도 백그라운드 클립보드를 읽고 쓰며, Lite 또는 Shizuku 미연결 시 기본 `ClipboardManager`로 자동 폴백합니다.
- **Shizuku 자가 업데이트 (`AppUpdateHelper.java`, `ScheduledTaskReceiver.java`)**: `/data/local/tmp/a11ymcp_update.sh`를 `setsid` + `trap '' HUP TERM`으로 분리 실행해 `pidof` 확인 루프로 재실행하고, `MY_PACKAGE_REPLACED` 리시버를 이중 안전장치로 둡니다.
- **루틴 작성·변환 가이드 (`docs/ROUTINES.md` 10절)**: 단일 파일 가져오기 번들 스키마(`a11ymcp_automation_bundle`), 고정 `id` 덮어쓰기, `unwrapNodes` 방어 파싱, `display_mode: "main"` 및 `a11y_vibrate` 비시각 피드백 패턴을 문서화했습니다.

### E. 고속 UI 파이프라인 (Piggyback UI Diff & 이벤트 기반 즉시 대기)
- **이벤트 기반 즉시 대기 & 노이즈 필터링 (`McpAccessibilityService`, `accessibility_service_config.xml`)**:
  - `notificationTimeout`을 `40ms`로 단축해 접근성 이벤트 초기 반응 속도를 높이고, `onAccessibilityEvent`가 `TYPE_WINDOW_STATE_CHANGED`, `TYPE_WINDOW_CONTENT_CHANGED`, `TYPE_WINDOWS_CHANGED`, `TYPE_VIEW_SCROLLED` 수신 시 경량 시퀀스(`uiEventSeq`)를 증가시켜 `UI_EVENT_LOCK.notifyAll()`로 대기 스레드를 즉시 깨웁니다(기존 VD 가드는 `TYPE_WINDOW_STATE_CHANGED` 전용 분기 유지).
  - `TYPE_WINDOW_CONTENT_CHANGED`·`TYPE_VIEW_SCROLLED`에서는 상태바(`com.android.systemui`)와 VD 실행 중 타 앱(A11yMCP 자체 오버레이·런처) 노이즈 이벤트를 제외해 타이머·알약 갱신으로 `quietMs`가 리셋되지 않도록 필터링합니다.
  - `awaitUiEvent(afterSeq, maxWaitMs)` 및 `waitForUiSettle(beforeSeq, initialWaitMs, quietMs, maxWaitMs)` 헬퍼로 고정 `Thread.sleep` 폴링을 대체합니다(`waitForNode`, `scrollToNode`, `readList`, `McpHttpServer.waitForPackageArrival`, `appendReturnScreenshot`, `executeBatch` 최종 트리 덤프).
- **액션·앱 실행 응답 UI Diff 동봉 (`include_diff` · `diff_wait_ms`, `McpHttpServer`)**:
  - UI 변경 액션(`a11y_tap`, `a11y_double_tap`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text`, `a11y_global_action`, `a11y_scroll_to`)과 앱·딥링크 실행(`a11y_launch_app`, `a11y_open_url`) 전 `beforeSeq`를 기록하고, 성공 시 `waitForUiSettle` 후 `ScreenDiffCache.computeDiff(clientId, snap, true)` 결과를 `ui_diff` + `settle_ms` 필드로 동봉합니다.
  - **초경량 `ui_diff` · 단축 안정화 대기 · `diff_wait_until`/`diff_wait_gone` 조기 종료**: `ui_diff`는 기본 `diff_interactive_only: true`와 단축 대기(일반 `250ms` / 앱 실행 `300ms`, `quietMs 55ms`)로 응답 크기·지연을 줄이며, 목표 텍스트 등장(`diff_wait_until`) 또는 로딩 문구 소멸(`diff_wait_gone`, `diff_wait_ms` 최대 10000ms) 시 `waitForDiffCondition`이 즉시 `ui_diff`와 `diff_wait_matched`를 반환합니다. `ScreenDiffCache`는 `unchanged: true` 응답에도 `node_count` + 최근 트리 `summary`(최대 20줄)를 동봉합니다.
  - **연속 폼 입력 1액션 통합 (`a11y_set_text` `then_click_*`) & 조건부 배치 (`a11y_batch` 50스텝)**: `a11y_set_text`의 `then_click_text`/`then_click_desc`/`then_click_resource_id`/`then_click_node_id`로 입력+클릭을 중간 대기 없이 1턴 처리하고, `a11y_batch`는 최대 50스텝·60초 및 스텝별 `if_text`/`if_desc`/`if_resource_id`/`if_not_*`/`if_wait_ms` 조건 분기를 지원합니다.
  - **클릭+클립보드 통합 · 배치 클립보드 수집 · `a11y_open_url` 비동기화 (`v2026.12.20-17`)**: `a11y_click_node`에 `return_clipboard: true`(클릭 전후 클립보드 변화 감지 최대 250ms 조기 반환)를 추가하고, `a11y_batch`에 `a11y_clipboard_get`/`a11y_clipboard_set` 스텝과 `clipboards[]` 결과 배열을 지원해 다건 복사 수집을 1턴으로 통합했습니다. `a11y_open_url`에도 `async: true` 비블로킹 즉시 반환을 적용해 `a11y_launch_app`과 흐름을 통일했습니다.
  - **패키지 전용 덤프 · 비동기 앱 실행 · `ui_diff` 상한 · 배치 스키마 · 루틴 자동 제안 (`v2026.12.20-16`)**: `a11y_dump`에 `package_name`(`"foreground"`/`"app"` 또는 패키지명)·`exclude_systemui`·`max_nodes` 필터를 추가해 systemui/Edge 패널을 건너뛰고 대상 앱 트리만 직렬화하며, `a11y_launch_app(async=true)`로 인텐트 즉시 반환 후 `a11y_wait_for_node` 연계를 지원합니다. `ScreenDiffCache.computeDiff(..., maxNodes)`로 `ui_diff`/`final_tree`에 `diff_max_nodes`(`max_nodes`) 노드 상한을 적용하고, `a11y_batch` 스키마에 `steps[].tool` enum을 노출하며, `AiTraceRecorder`가 스텝별 `duration_ms`·`ok`·`slowest_step` 통계와 `detectRoutineSuggestions` 반복 패턴 자동 감지(`a11y_ai_traces(suggest_routines=true)` 및 `finish: true` 응답 `routine_suggestion`)를 제공합니다.
  - **유저 가이드 비동기화 (`a11y_guide_user`)**: `async: true`(또는 `action: "start"`)로 배너를 즉시 띄우고 반환하며 `action: "status"`로 완료·취소·타임아웃 상태를 비동기 폴링할 수 있습니다.
  - **호출 주체별 기본값 분리**: 외부 AI MCP 클라이언트는 기본 `true`(액션·앱 실행 직후 `a11y_dump` 왕복 턴 제거), 로컬 `goja` 스크립트(`clientId="script"`), 스케줄러(`clientId="scheduler"`), `a11y_batch` 중간 스텝은 기본 `false`로 두어 기존 루틴 실행 속도와 호환성을 그대로 유지합니다.
- **스냅샷 캐시 · 트리 가지치기 · 조건부 배치 · 경량 스크린샷**:
  - `dumpUiCompactSnapshot(interactiveOnly)`는 `(displayId, uiEventSeq, interactiveOnly)`가 직전 덤프와 같고 UI 변이가 없으면 캐시 스냅샷을 0 IPC로 재사용하며, compact 순회 시 임시 `JSONObject`를 생성하지 않고 텍스트·설명·인터랙션이 모두 없는 빈 레이아웃 래퍼 노드를 가지치기합니다.
  - `a11y_batch` 스텝에 `optional: true`를 지원해 선택적 팝업 닫기 등이 실패해도 배치를 중단하지 않고 `skipped: true`로 건너뜁니다.
  - `ScreenshotHelper`에 `webp` 포맷 및 `quality`(30~100) 옵션을 추가하고, `return_screenshot: true`의 기본값을 720px JPEG(`quality=70`)로 경량화했습니다.
- **원샷 대기+실행 · Gzip 압축 · AI 실행 기록 → 루틴 변환 (`AiTraceRecorder`)**:
  - `a11y_click_node`(`wait_ms`, `fallback_tap`) 및 `a11y_set_text`(`wait_ms`)에 이벤트 기반 대기를 내장해 대기+실행을 1턴으로 통합했습니다.
  - `McpHttpServer.sendJson`이 `Accept-Encoding: gzip` 요청 시 1KB 이상 JSON 응답을 자동 Gzip 압축 전송합니다.
  - `AiTraceRecorder`가 외부 MCP 클라이언트의 성공 액션 시퀀스를 세션별로 기록(`node_id`는 재실행 가능한 선택자/좌표로 자동 치환)하며, `자동화 → AI 기록` 탭에서 1탭으로 `goja` JS 루틴으로 변환·저장합니다.
  - `a11y_device_status` 응답에 `saved_routines`(`id`, `name`, `tags`, 최대 30개) 요약을 자동 포함해, AI가 세션 첫 턴부터 기존 루틴을 인지하고 `a11y_automation_run` 1턴으로 우선 재사용할 수 있도록 연결했습니다.

### F. 최근 UI/UX · 디스플레이 · 유저 가이드 개선 (`v2026.12.20-7` ~ `v2026.12.20-12`)
- **디스플레이 모드별 포커스 격리 자동 전환**: `MainActivity`에서 `가상`/`데스크탑` 선택 시 `PREF_VD_ISOLATE_FOCUS`를 자동 ON, `자체 (Display 0)` 선택 시 자동 OFF로 전환합니다.
- **마지막 탭 기억 · 대상 바로가기 뒤로가기 복귀 · 카드 드래그 순서 변경**: 앱 재실행 시 마지막으로 보던 메인/서브 탭을 복원하고, `예약작업`/`트리거`에서 `대상 바로가기`로 루틴 탭 이동 후 시스템 뒤로가기 시 원래 탭으로 복귀합니다. `즐겨찾기`·`루틴`·`예약작업`·`트리거` 카드는 길게 눌러 `translationY` 기반 위아래 드래그로 순서를 변경·영속 저장합니다(`scaleX` 제거·`clipChildren(false)`로 하이라이트 테두리 잘림 방지).
- **PiP ↔ 전체화면 왕복**: `ShizukuControlService.findStackOnDisplay`의 visible-first 우선순위로 PiP 전체화면 이동 시 항상 현재 가시 앱을 전면 이동하고, 이동 후 드래그 가능한 **`PiP로`** 플로팅 알약(`VirtualDisplayOverlay.showReturnToPipPill`)을 띄워 원터치로 다시 PiP로 보냅니다.
- **연관 루틴·예약작업·트리거 선택 통합 공유 (`v2026.12.20-18`)**: 루틴/예약작업/트리거에서 `.a11ymcp` 공유 시 연결된 예약작업·트리거·대상 루틴을 다중 선택 체크박스로 골라 단일 `.a11ymcp` 번들 파일로 함께 공유·저장할 수 있으며, 가져오기 확인 창에서 대상 루틴이 아직 기기에 없을 때 자동 연결 안내 경고를 표시합니다.
- **유저 가이드 (`UserGuideOverlay`, `a11y_guide_user`)**: 포인터 라벨(`pointer_label`), 배너 제목·좌표·위치(`title`, `banner_x`/`banner_y`/`banner_position`)·드래그 이동, 화면 변화 자동 완료(`watch_gone`/`watch_text`, 250ms 폴링 + 2회 디바운스 + VD 실행 중 Display 0 시스템 지문 다이얼로그 감지), 슬림 한 줄 배너(`compact: true`), 깜빡임 없는 인플레이스 갱신(`keep_open: true`, `action: "show" | "update" | "close"`)을 지원합니다.

## 최근 릴리스 기록 (v2026.12.20-19 ~ v2026.12.20-20)
- **v2026.12.20-19 (vc=376)**: 자체 디스플레이 + 고속 실행(폰유즈 21개 도구 제한), AI 프롬프트 URL을 `docs/AI_GUIDE.md` raw 주소로 변경, 스플래시 자동 통과(`wait_settled`)·`ProgressBar` 소멸 대기(`wait_loading`), 자체 오버레이/`windowMoving` 노이즈 필터, 덤프 `diagnostics`·`focus` 요약, 스크린샷 표준 에러 코드, 설치 앱 목록 핑거프린트 캐시.
- **v2026.12.20-20 (vc=377)**: `PermissionGuideActivity` (PiP 권한 온보딩 + 자동 복귀), `SensitiveActionGuard` + `SensitiveActionConfirmActivity` (기본 OFF, MCP 제어 전용 민감 액션 승인 시트), `DomWebViewHelper` + `DomWebViewPopupActivity` (`a11y_webview` 내장 백그라운드 WebView 도구).

- **v2026.12.20-22 (vc=469)**: `android:isAccessibilityTool="true"` 정적 선언, 배터리 최적화 제외 3단계 폴백(`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` → `VIEW_ADVANCED_POWER_USAGE_DETAIL` → `IGNORE_BATTERY_OPTIMIZATION_SETTINGS`), `PermissionGuideActivity` 접근성 항목 하이라이트 인텐트, `TaskResultSheetHelper` (`a11y_result_sheet`, `createWindowContext` + 알림 폴백).

- **v2026.12.20-23 (vc=470)**: `HumanHandoverHelper` (`a11y_handover`, 비블로킹 상단 인계 배너, 고속 모드 21개 포함), `EdgeLightingOverlay` 1탭 `[■ 중지]` 긴급 일시정지 버튼, Android 13+ 제한된 설정 허용 안내(앱 정보 바로가기 + PiP 가이드 문구).

## 최근 릴리스 기록 (v2026.12.21-01 ~ v2026.12.21-15)
- **v2026.12.21-01 ~ 06**: 로컬 자동화(`ScriptRunner`) 실행 중 `ScreenLeaseManager` 연동 및 정책 세분화(비화면 루틴 리스 우회, `trigger:*` 즉시 스킵 및 `one_shot`/쿨다운 보존, `schedule` 최대 60초 대기, 디스플레이 모드 전환을 리스 획득 후로 이동), 가상 디스플레이 창 표시 4단(`ON / 알약 / 원형 버블 / OFF`, 기본 알약) 및 글래스 네온 링 원형 버블 커맨드 반응 플래시 애니메이션 추가.
- **v2026.12.21-07 ~ 08**: `SensitiveActionConfirmActivity` Material 3 플로팅 카드 UI 개편(하단 네비게이션 인셋 여백 포함), `tsnet_jni.go` `Start`/`Close` 경합 `nil map` 패닉 및 세대(`curGen`) 오류 덮어쓰기 수정.
- **v2026.12.21-09 ~ 10**: 고속 모드(`Fast Mode`)를 가상·데스크탑 디스플레이까지 확장하고 26개 도구 초경량 스키마·초압축 덤프(`1005:C "..."`, 클릭 카드 하위 텍스트 자동 병합)·멀티라인 `UserGuideOverlay` 배너·`tsnet` 리버스 프록시 튜닝(`FlushInterval=-1`) 적용, `docs/AI_GUIDE.md`에 3종 인터랙션 및 고속↔전체 전환 규칙 문서화.
- **v2026.12.21-11 ~ 12**: 루틴 수동 실행 첫 탭 무반응 수정(`ScreenLeaseManager` 유휴 리스 즉시 선점 + `inFlight` 3초 대기, `TsnetBridge.runScript` `ensureLoaded()`, `McpBridgeService` `ACTION_RUN_AUTOMATION` 포그라운드·로컬 서버 보장 및 실패 토스트), `VirtualDisplayOverlay` `PiP로` 복귀 단일 스레드 `exec` 데드락 수정 및 혼동되는 `✕` 아이콘 제거(길게 누르기로 숨김).
- **v2026.12.21-13 ~ 15**: `CompletionCueHelper` 스테레오 44.1kHz 완료음 3종(`글래스`/`벨벳`/`펄스`/`OFF`) + 즉시 미리듣기 UI, 스타일별 진동 길이 보강(`70~185ms`), 은은한 `0.30` 리니어 출력 레벨(`-7dB`) 조정.

## 최근 릴리스 기록 (v2026.12.21-16 ~ v2026.12.22-22)
- **온디바이스 OCR & 로컬 LLM 엔진 (`v2026.12.21-16 ~ 27`)**:
  - `a11y_ocr`: Google Play Services ML Kit Text Recognition v2(한·영·일·중·힌디 5개 문자권) 기반 온디바이스 OCR 및 실제 화면 탭 좌표(`lines[].cx/cy`) 반환.
  - `llama_jni/llama_jni.cpp` + `LocalLlmManager`: `llama.cpp` JNI(`libllama_jni.so`, `android-29` Vulkan + lazy `dlopen` OpenCL 스텁 + CPU) 탑재. 모바일 GPU(`GGML_BACKEND_DEVICE_TYPE_GPU || IGPU`) 감지, **Vulkan → OpenCL → CPU** 단계적 폴백, Gemma 4 `<|turn>` 챗 템플릿 폴백, 유휴 자동 언로드, Termux 로컬 빌드 스크립트(`build_apk_termux.sh`) 추가.
- **로컬 LLM 대시보드 · 다운로드 · 추천 모델 9종 (`v2026.12.22-01, 02, 06, 07`)**:
  - `[설정 → 로컬 LLM]` 상태 대시보드 개편(상태 점/가속 배지, OpenCL·Vulkan GPU 타일, 3열 중앙정렬 메모리 카드 — `VmRSS` + `ActivityManager.getProcessMemoryInfo()` `Total PSS` 기반 실제 모델 메모리 증가분 `model_ram_mb` 측정).
  - 헤더 업데이트 버튼 탭 인덱스 수정(`15 → 16`).
  - 다운로드 중복 클릭 가드 및 타 모델 버튼 비활성화, 취소 시 백그라운드 활성 `HttpURLConnection.disconnect()` + 스레드 인터럽트 + `finally` 선(先)정리 후 UI 콜백 호출로 즉시 취소 반응 개선.
  - 추천 GGUF 모델 9종 확장(Hammer 2.1 1.5B/3B, mcp-dispatch Qwen3 1.7B, Qwen 3 1.7B/4B, Qwen 2.5 1.5B, EXAONE 3.5 2.4B, Gemma 4 E2B/E4B) 및 모델별 권장 폰 RAM·저장공간·최적화 용도 설명 표시.
- **보안 · OAuth · 데스크탑 제어 안정화 (`v2026.12.22-03 ~ 05`)**:
  - `McpHttpServer`: 비화이트리스트 스캐너 경로 무힌트 `404` 조기 드롭, 60초 요약 `SCAN` 로그, 실제 외부 IP(`X-Forwarded-For`/`X-Real-IP`, 루프백·`fd7a:` Tailscale 프록시 제외) 60초 20회 실패 시 5분 `429` 차단.
  - CI/Termux 빌드 `versionCode` 오프셋 `+100 → +200` 상향(`.github/workflows/release.yml`, `build_apk_termux.sh`).
  - OAuth 2.0 Device Flow(`/oauth/device`) JSON 바디·`Basic` 인증 파싱 통일 및 `OAuthManager.pollDeviceCode` `"device_client"` 폴백 추가로 `/token` `invalid_client` 해결.
  - `EdgeLightingOverlay`: 합성 MCP 제스처 중 `[■ 중지]` 알약 `FLAG_NOT_TOUCHABLE` 패스스루(24ms 프레임 동기화) + 제스처 직후 200ms 그레이스 가드로 데스크탑 모드 자가 일시정지 방지.
- **온디바이스 MCP 자동 제어 에이전트 · 네이티브 GPU 메모리 계측 (`v2026.12.22-08 ~ 12`)**:
  - `LocalLlmAgent` + `McpHttpServer.runInternalTool` (`-08`): 현재 화면을 `a11y_dump(format="compact")`로 압축 요약해 로컬 LLM이 `a11y_*` MCP 툴을 단계별로 직접 호출하고 `done`으로 종료하는 자율 에이전트 루프 및 `a11y_local_llm(action="agent")`·`[설정 → 로컬 LLM]` 실행 카드 구현.
  - 네이티브 GPU/모델 메모리 보고 & 로그 지우기 (`-09`): Android `VmRSS`/`Total PSS`에 잡히지 않는 Adreno OpenCL/Vulkan KGSL GPU 버퍼 누락을 해결하기 위해 `llama_jni.cpp`가 `native_mem_bytes = max(ggml_backend_dev_memory delta, llama_model_size + llama_state_get_size)`를 직접 반환하고 `LocalLlmManager`가 `max(rssDelta, pssDelta, nativeModelMemMb)`로 집계; 에이전트 카드에 `[지우기]` 버튼 추가.
  - Qwen 3 안정화 및 시스템 직접 제어 (`-10`): `/no_think` 프롬프트 주입 + `max_tokens=512`로 `<think>` 절단 해소, `a11y_dump(format="compact")` 파싱 및 가상 디스플레이 오류 메시지 정상화, `volume_up`/`volume_down`/`mute` → 상대 음량(±15%) `a11y_set_volume` 정규화, 동일 오류 2회 연속 실패 시 루프 조기 중단 추가.
  - 최대 실행 횟수 설정 (`-11`): 에이전트 카드에 `"최대 실행 횟수 (1~30)"` 숫자 입력 및 `LocalLlmManager.PREF_AGENT_MAX_STEPS`(기본 6) 영속 저장 추가.
  - 전체 80+ `a11y_*` 툴 개방 & 2단계 카탈로그 · 온디맨드 화면 수집 (`-12 ~ 13`): `McpHttpServer.listInternalToolsSchema()`로 자기 재귀(`a11y_local_llm`) 외 전체 툴 개방. 핵심 툴 15종 상세 스키마 + 나머지 전체 `a11y_*` 이름 카탈로그를 기본 제공하고, 필요 시 `a11y_find_tools`로 허용값(enum/파이프 힌트) 포함 스키마를 온디맨드 조회하며 `null` 인자 자동 정리. 첫 스텝 강제 `a11y_dump`를 제거해 직접 시스템 제어는 즉시 판단하고 UI 변경 툴 직후 또는 명시적 `a11y_dump` 호출 시에만 화면을 수집.
  - 로컬 LLM UI 스레드 ANR 방지 (`-15`): 추론(`INFER_LOCK`) 중 모델 전환·백엔드/컨텍스트 변경·메모리 즉시 해제·모델 삭제를 눌러도 UI 스레드가 멈추지 않도록 `LocalLlmManager.unloadAsync`/`deleteModelAsync` 비동기화 및 실행 중인 `LocalLlmAgent.cancel()` 자동 연동.
  - 로컬 LLM 동일 성공 툴 반복 방지 가드 (`-16`): 직전 단계가 성공한 뒤 비-UI 툴을 동일한 인자로 재호출하려 하면 자동 완료(`done`) 처리하고 프롬프트에 완료 우선 안내를 추가.
- **MCP Streamable HTTP (`2025-03-26`) & SSE `Last-Event-ID` 재전송 (`v2026.12.22-14, 18`)**:
  - `McpSessionManager` 신설: `initialize` 시 `Mcp-Session-Id` 발급(30분 유휴 만료, 최대 32세션, 동시 SSE 최대 12개), 세션별 200건 링버퍼 기반 `Last-Event-ID` 끊긴 지점 이벤트 재전송.
  - `GET /mcp`(SSE + 25초 keepalive), `DELETE /mcp`(세션 종료), `POST /mcp` 프로토콜 협상(`2025-03-26`/`2024-11-05` 하위 호환)·`notifications/*` `202 Accepted`·장시간 툴(`a11y_local_llm(action="agent")` 및 `progressToken` 포함 호출) 온디맨드 `notifications/progress` 스트리밍, `a11y_set_tool_mode` 변경 시 `notifications/tools/list_changed` 브로드캐스트 구현.
  - 실단계 진행률 스트리밍(`-18`): `a11y_batch` 및 스크립트 내부 호출(`/internal/script/call`)에 실제 실행 단계 기준 `notifications/progress` 이벤트 연동.
- **네트워크 · 빌드 통합 · UI/가상화면 안정화 (`v2026.12.22-17, 19 ~ 22`)**:
  - `TsnetBridge`/`tsnet_jni` & 빌드 스크립트 통합 (`-17`): 셀룰러 환경에서 동일 시스템 DNS 중복 갱신 및 로그 스팸 제거, `versionCode` 계산식(`git rev-list --count HEAD + 220`, 2026-12-26 테스트 폰 동기화용 1회 상향)을 `build_apk.sh`로 단일화해 `release.yml` 중복 가산 제거.
  - **로컬 테스트 빌드 `versionCode` 고정 규칙 (필수)**: Android는 동일 `versionCode` 재설치(`adb install -r`)를 허용하므로, **로컬 테스트 중 `APP_VERSION_CODE`를 임의로 올려 빌드하지 말 것** (정식 릴리즈 `versionCode`보다 테스트 기기가 앞서가 다운그레이드 차단이 발생하는 사고 방지).
  - 전체화면 중단 버튼 MCP 합성 터치 오작동 4중 방어 (`-19`): `EdgeLightingOverlay` 제스처 중 `[■ 중지]` 뷰 동기 제거(65ms 대기, 재부착 120ms 지연, 500ms 보호 창), `OnTouchListener`에서 `FLAG_IS_ACCESSIBILITY_EVENT`/`deviceId<=0`/가상 `InputDevice` 차단, `IMPORTANT_FOR_ACCESSIBILITY_NO` + `clickable=false`, `AutomateToolsHelper` 쉘 스와이프 패스스루 적용.
  - 가상화면 덤프·입력 격리 보강 및 로컬 에이전트 타임스탬프 (`-20`): `ShizukuBridge.getEffectiveLaunchMode`·`McpAccessibilityService.getTargetDisplayId`가 `ShellBackendRegistry` 권한/ID를 함께 조회, 가상 디스플레이(`display_id > 0`)에서 `ime_fallback`의 `Display 0` 침범 차단(`vd_no_editable_node`), `a11y_dump` 응답에 `display_id`/`display_mode` 포함 및 에이전트 UI/JSON 로그 `[HH:mm:ss]` 타임스탬프 추가.
  - 엣지 모서리 라운딩 자동 반영 & 유저 가이드 버튼 깨짐 수정 (`-21`): `EdgeLightingOverlay`가 `onApplyWindowInsets(insets)`와 `Display.getRoundedCorner()`(API 31+)를 함께 조회하고 반경 변경 시 캐시 무효화 및 `pad` 동심원 보정. `UserGuideOverlay` 배너의 `완료`/`취소` 버튼에 `singleLine`·`maxLines=1`·최소 너비·`weight=0f` 적용 및 텍스트 `maxWidth` 동적 제한.
  - 루틴·스크립트 512KB 상향 & 앱 복귀 시 메뉴 스침 현상 수정 (`-22`): `AutomationStore`, `ScriptRunner` 코드 크기 제한 64KB → 512KB(UTF-8) 상향(`McpHttpServer` 스키마 및 `docs/ROUTINES.md` 동기화), `MainActivity.SwipePager`의 `onLayout`/`onResume` 즉시 `scrollTo` 고정(`snapImmediately`) 및 `smoothScrolling` 플래그 분리.

## 최근 릴리스 기록 (v2026.12.22-23 ~ v2026.12.23-03)
- **Android 13 ~ 17 가상 디스플레이 호환성 · 강제종료 앱 실행 · 배치/대기 복구 (`v2026.12.22-23 ~ 26`)**:
  - `ShizukuControlService`: 레거시 `DisplayManager`·VDM 모두 `VIRTUAL_DISPLAY_FLAG_PUBLIC (1)`을 유지해 Android 13+ `AccessibilityService.getWindowsOnAllDisplays()` 노드 인식(`roots_empty` 방지)을 보장하고, `PUBLIC` 디스플레이에서 `IllegalArgumentException`을 유발하던 `setShouldShowWithInsecureKeyguard(true)` 호출을 생략.
  - `ShizukuBridge.launchOnVirtualDisplay` + `McpHttpServer.launchOnConfiguredDisplay`: `movePkgStackToDisplay` 조기 반환 제거 및 `LAUNCH_COMPONENT_CACHE` 실패 무효화로 force-stop 상태 앱(예: `today.chips`) VD 신규 실행 안정화, `VirtualDisplayOverlay.open` 후 `awaitVirtualDisplayReady` + 150ms 안정화 및 재시도·`vd_alive`/`hint` 진단 추가(`-24`, by Book&Life).
  - `McpAccessibilityService.collectNodes` + `McpHttpServer.executeBatch`: 숨김/비표시 VD에서 `ignoreVisibility` 적용 및 `a11y_batch`/`a11y_wait_for_node` 실행 전 VD wake·바인딩 보장(`-24`, by Book&Life).
  - `VirtualDisplayOverlay` + `ShizukuBridge` + `McpHttpServer` (`-25 ~ 26`): 화면 꺼짐/잠금·`VD_WIN_OFF`·`!canOverlay`·`wm.addView` 예외·`TextureView` 1.2초 서피스 타임아웃 시 즉시 헤드리스(`ImageReader`) 폴백, `ensureBoundBeforeAction(4000ms)` 선행 바인딩 + `5000ms` 대기, 실패 원인 `vd_error_detail` 응답·`A11yMCP-VD` logcat 출력 및 `launch_failed_on_vd` 에러 분리.
- **루틴 알림 헤드업 팝업 전용 채널 (`v2026.12.23-01`)**:
  - `DeviceControlHelper.showNotification`: 연결 알림과 공유하던 `a11ymcp_alerts`(`IMPORTANCE_DEFAULT`)에서 분리해 `a11ymcp_routine_alerts`(`IMPORTANCE_HIGH`, 진동·라이트·배지 활성, `CATEGORY_MESSAGE`/`PRIORITY_HIGH`)로 전환해 `a11y_notify` 및 작업 결과 시트 알림이 상단 헤드업 팝업으로 표시되도록 수정.
- **VD 닫기/열기 레이스 컨디션 및 스테일 ID 캐시 수정 (`v2026.12.23-02`)**:
  - `VirtualDisplayOverlay`: `vdLifecycleGen` 세대 토큰으로 지연된 비동기 `destroyVirtualDisplay()`나 이전 `open()`이 새 VD를 덮어쓰는 경쟁 조건 차단, `close()`/`isVirtualDisplayAlive()` 미존재 시 즉시 캐시 무효화.
  - `ShizukuBridge`: `invalidateVirtualDisplayCache()` 추가 및 `getVirtualDisplayId()` 캐시에 1초 TTL(`cachedVdVerifiedAtMs`) 적용.
- **화면 리스(동시 접근 잠금) 설정 토글 (`v2026.12.23-03`)**:
  - `ScreenLeaseManager` + `MainActivity` (`제어/상태 → 디스플레이`): `화면 리스 (동시 접근 잠금)` 세그먼트(`잠금`/`허용`, `PREF_SCREEN_LEASE_ENABLED`, 기본 `잠금`) 추가 및 백업/복원 연동. `허용` 선택 시 즉시 리스를 해제하고 `acquire`/`acquireAutomation`/`isHeld`를 통과시켜 루틴 실행 중에도 AI가 `a11y_dump`·`a11y_screenshot` 등으로 실시간 동작 상태를 확인할 수 있도록 지원.
- **공유 번들 정화 & 루틴 로그/스크립트 화면 분리 (`v2026.12.23-04`)**:
  - `AutomationBackupHelper`: `.a11ymcp` 공유 시 루틴 `run_history`·`last_logs`·실행 시간/상태/즐겨찾기, 예약작업·트리거 실행 상태/통계, 빈 배열과 불필요 메타데이터를 제거해 순수 정의만 내보내도록 정리.
  - `MainActivity` + `AutomationStore`: 루틴 `로그`·`스크립트` 진입 화면을 각각 단독 뷰로 분리하고(상단 36dp 원형 `✕` 닫기 버튼), 로그 뷰에 `비우기`(`AutomationStore.clearLogs`) 및 디버그용 `.txt` 파일 `공유` 버튼 추가.
- **예약작업 최소 반복 간격 1분 완화 (`v2026.12.23-05`)**: `ScheduledTaskStore.computeNextRunMs`, `MainActivity` 카드 표시, `McpHttpServer` 스키마·검증의 `interval_min` 하한선을 15분에서 1분으로 완화.
- **루틴 도구 허용 설정 & 예약 `once` 재활성화 (`v2026.12.23-06` ~ `-08`)**: `ScriptToolGuardConfig` + `자동화 → 루틴 설정` 서브탭(8개 도구 개별 토글, 기본 `a11y_schedule_update` ON), `ScheduledTaskExecutor` 실행 중 예약 변경 보존, `PREF_LAST_PAGE_KEY` 기반 탭 복원.
- **`a11y_pixel_color` & Shizuku 홈 위젯 2×1/1×1 (`v2026.12.23-09` ~ `-10`)**: `ScreenshotHelper.samplePixelColors`(단일/배치 최대 512좌표, 반경 평균, 무인코딩 RGB/HEX 반환, Full **131개**/Lite **90개**), 글래스모피즘 2×1 필·1×1 스쿼클 Shizuku ON/OFF 위젯.
- **Shizuku 재시작 후 VD 자동 복구 & 앱 실행 인자 검증 (`v2026.12.23-11` ~ `-12`)**: `ShizukuBridge` 바인더 끊김 시 `VirtualDisplayOverlay.onShizukuDisconnected()` 정리·`DeadObjectException` 1회 자동 재바인드, `VirtualDisplayOverlay.exec` 다중 데몬 풀 전환, `ShellBackendRegistry` WADB→Shizuku 자동 복귀, `a11y_launch_app`/`a11y_open_url` 필수 파라미터 검증(`missing_package_name`/`missing_url`) 및 `package` 별칭 폴백.
- **MCP 보안 보호 3종 루틴 우회/동일 적용 토글 (`v2026.12.23-13`)**: `안전` 탭에 위험 액션 가드·민감 액션 사전 승인·앱 화면 캡처 방지 3종 서브 박스 및 `루틴에서도 위 설정 따르기` 토글(`KEY_APPLY_GUARDS_TO_ROUTINES`, 기본 OFF=루틴 우회) 추가.
- **`a11y_dialog_input` 입력 형식·자동 확장 멀티라인 (`v2026.12.24-01`)**: `input_type`(`text`·`multiline`·`number`·`decimal`·`phone`·`password`·`pin`·`email`·`url`), `multiline`, `min_lines`, `max_lines` 지원(`multiline` 기본 1줄 시작 + 무제한 자동 확장).
- **ART 최적화 · `shizuku_exec` 별칭 · Funnel TLS 캐시 (`v2026.12.24-02`)**: `McpHttpServer.executeToolInner`를 3개 메서드로 분할해 ART 16,384 인스트럭션 컴파일러 상한 초과 경고 해소, `shizuku_exec`에 `command` 폴백 별칭 및 `missing_cmd` 에러 검증 추가, `tsnet_jni.go`에 Funnel TLS 인증서 6시간 인메모리 캐시(`loadCachedFunnelCert`) 및 `http.Server` `ReadHeaderTimeout`(15초)·`IdleTimeout`(120초) 적용.
- **`a11y_send_sms` MMS 첨부파일 전송 & WebUSB `thedjchi` Shizuku 복원**: `AutomateToolsHelper.sendSms`에 OMA MMS 1.2 `M-Send.req` PDU 인코더·`ApkFileProvider`(`.pdu` MIME)·`SmsManager.sendMultimediaMessage` 연동(`attachments`, `attachment`, `subject`, `mms`, `mime_type`, `compress_image` 600KB 자동 리사이즈) 추가. `docs/index.html` Shizuku를 `v13.7.0-thedjchi`로 복원하고 GitHub Release asset CORS 차단 제거(same-origin + `raw.githubusercontent.com` + `cdn.jsdelivr.net` 다중 미러 + ZIP 매직 검증), 한방 설치 `screen_lease_enabled` 옵션 및 Tailscale Auth Key 발급 안내 추가.
- **GitHub 기반 서버리스 루틴 스토어 (`자동화 → 스토어`, 페이지 7 / 총 20페이지)**:
  - **백엔드 저장소**: 별도 공개 저장소 `djjproject/a11ymcp-routines` ([ARCHITECTURE_AND_HANDOFF.md](https://github.com/djjproject/a11ymcp-routines/blob/main/ARCHITECTURE_AND_HANDOFF.md))에서 GitHub Pages + GitHub Issues + GitHub Actions로 카탈로그(`index.json`), 루틴 JSON(`routines/<id>.json`), 댓글 캐시(`comments/<id>.json`), HTTPS 공유 랜딩 페이지(`r/<id>/index.html`) 및 동적 1200×630 OG 썸네일(`r/<id>/og.png`)을 서버 비용 0원으로 자동 배포.
  - **앱 연동**: `MainActivity` 20페이지 구조(`즐겨찾기`[6] → `스토어`[7] → `루틴`[8] … `오픈소스 라이선스`[19]), `AutomationStore`에 `store_id`/`store_version`/`forked_from`/`forked_from_author` 추적 및 업로드 시 `markUploadedToStore` 자동 동기화 추가, `RoutineStoreOAuthActivity`에서 `a11ymcp://oauth/callback`(GitHub OAuth PKCE S256 원클릭 로그인)과 `a11ymcp://store/routine/<id>`(공유 링크 딥링크 바로 열기) 수신. `스토어에 공유` 시 연관 예약작업(`scheduled_tasks`)·트리거(`notification_triggers`) 체크박스 선택 첨부 및 설치 시 자동 재연결(기본 OFF)·덮어쓰기/새로 추가 선택 팝업·`루틴으로 이동`(강조 스크롤) 버튼·타인 루틴 `포크해서 수정`(`🍴 @원작성자 에서 포크됨` 출처 배지)·모든 스토어 팝업 `Gravity.CENTER` 중앙 정렬 지원.
  - **보안·권한 모델**: 일반 사용자는 본인 GitHub 계정의 `public_repo` 토큰을 본인 기기 `SharedPreferences`에만 저장하며, 백엔드 `build_store.py`가 GitHub 인증 `issue.user.login`으로 작성자 본인을 강제 검증(`author` 스푸핑 방지, 작성자 본인 또는 저장소 소유자만 삭제/카테고리 수정 가능). OAuth App Client ID/Secret은 `RoutineStoreHelper.java`에 내장.
- **멀티유저(`userId`) 가상 디스플레이 태스크 격리 (`v2026.12.27-01`)**:
  - TwinnDroid·워크 프로파일·듀얼 메신저 등 동일 패키지가 서로 다른 `userId`(`U=0` vs `U=10`)로 공존할 때, 패키지명만으로 태스크를 매칭해 Display #0의 메인 앱(`U=0`)이 VD로 끌려오는 버그를 수정.
  - `ShizukuControlService`·`ShizukuBridge`·`VdDriftWatchdog`·`EmbeddedWadbBackend` 전반에 `userId:pkg` 하위 호환 추적, `RootTaskInfo.userId`/`childTaskUserIds` 및 `am stack list` `userId=`/`u<N>` 필터링, VD 내 기존 실행 유저 자동 잠금 가드, `IActivityController` 보조 유저(`activeVdUserId > 0`) 오재실행 차단, `cleanupOrphanedSplitTasksOnDisplay` `userId:pkg` 단위 그룹화를 적용.
- **로컬 암호화 저장소 (Secret Vault, Full 136개 / Lite 95개 / Gateway 3개, opt-in 기본 OFF)**:
  - `SecretVaultStore.java`: `AndroidKeyStore` AES-256-GCM(v2 AAD=`v2\0key\0entry_type\0allowed_pkgs\0require_confirm\0password_only`, 레거시 v1 읽기 호환) + 전용 SQLite v2(`a11y_secret_vault.db`, `.zip` 백업 제외, `entry_type`/`password_only`/`extra_json` 확장 대비 컬럼). 메타데이터 수정 시 트랜잭션 내 기존 AAD 복호화 후 새 AAD 재암호화, 백그라운드 `IO_EXEC`, DB 오류 명시 예외(`VaultDbException`), 화면 잠금 감지(`device_locked`) + BAL 헤드업 알림 폴백, 원자적 요청/타임아웃 상태 관리(`AtomicBoolean` + `WeakReference`).
  - `VaultInputActivity.java` & `VaultConfirmActivity.java`: `FLAG_SECURE` 하단 시트 보안 입력/승인 UI(`isChangingConfigurations()` 회전 보호, `onStart`/`onStop` 활성 중 원격 화면 도구 차단, 설치 앱 멀티 선택 피커, 외부 요청 시에도 `허용 앱`·`입력 전 확인`·`비밀번호 칸 전용` 직접 조정 가능, 승인 시트에 호출 클라이언트·키·대상 앱 표시 및 일반 입력칸 경고).
  - `VaultToolHandler.java`: `McpHttpServer`에서 스키마·검증·실행을 분리. `a11y_vault_list`(`phone:read`), `a11y_vault_prompt`(SSE keepalive 연동, `allowed_packages` 엄격 검증/필수), `a11y_vault_fill`(`AppAccessConfig` + `McpAccessibilityService.inspectVaultTarget`/`fillSecretIntoTarget` 원자적 재검증, `include_diff`/`ime_fallback`/`append`/`submit`/`then_click_*` 제거). 원격 삭제 도구(`a11y_vault_delete`)는 제외(앱 UI 전용).
  - 격리 가드: `제어/상태 · 안전` 마스터 토글(기본 OFF), `ScreenLeaseManager`(`CONTROL`), `ScriptToolGuardConfig`(`CAT_VAULT` 기본 차단), `LocalLlmAgent.BLOCKED_TOOLS` + `runInternalTool` 차단, `McpAccessibilityService.collectNodes`/`searchStableKeyRecursive` 비밀번호 마스킹, `McpHttpServer.summarizeToolArgs` 재귀 마스킹 및 볼트 화이트리스트 로깅.
