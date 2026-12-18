<p align="center">
  <a href="./README.md"><img src="https://img.shields.io/badge/🇰🇷%20한국어-1A73E8?style=for-the-badge" alt="한국어" /></a>
  <a href="./README.en.md"><img src="https://img.shields.io/badge/🇺🇸%20English-5F6368?style=for-the-badge" alt="English" /></a>
</p>

<p align="center">
  <img src="./docs/hero_banner.jpg" alt="A11yMCP — On-Device Android MCP Server" width="100%" />
</p>

# A11yMCP

> Android `AccessibilityService` · `NotificationListenerService` · Shizuku 가상 디스플레이(PiP) 기반 **온디바이스 MCP 서버**

<p align="center">
  <a href="https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-lite.apk"><img src="https://img.shields.io/badge/Download-A11yMCP%20Lite%20APK%20(권장)-2E7D32?style=for-the-badge&logo=android&logoColor=white" alt="Download A11yMCP Lite APK" /></a>
  <a href="https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-full.apk"><img src="https://img.shields.io/badge/Download-A11yMCP%20Full%20APK-1A73E8?style=for-the-badge&logo=android&logoColor=white" alt="Download A11yMCP Full APK" /></a>
  <a href="https://github.com/djjproject/a11ymcp/releases/latest"><img src="https://img.shields.io/badge/GitHub-Latest%20Release-24292F?style=for-the-badge&logo=github&logoColor=white" alt="Latest Release" /></a>
  <a href="https://djjproject.github.io/a11ymcp"><img src="https://img.shields.io/badge/Docs-Project%20Page-F57C00?style=for-the-badge&logo=githubpages&logoColor=white" alt="Project Page" /></a>
</p>

- **⭐ 추천 설치: [USB 기기 연결하기로 한 번에 설치](https://djjproject.github.io/a11ymcp/#installer)** — PC 브라우저(Chrome/Edge)에서 USB로 폰을 연결하면 **A11yMCP Full + Shizuku를 함께 설치**합니다. (별도 adb/PC 프로그램 불필요)
- **A11yMCP Lite (일반 설치 권장 · 82개 도구 · Shizuku 불필요)**: [a11ymcp-lite.apk 다운로드](https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-lite.apk)
- **A11yMCP Full (전체 121개 도구 · Shizuku 가상 디스플레이 PiP 포함)**: [a11ymcp-full.apk 다운로드](https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-full.apk)
  - Full 버전용 추천 Shizuku: [Shizuku-Next `v14.0.43-next` (`shizuku-next.apk` 다운로드)](https://github.com/rushiranpise/Shizuku-Next/releases/download/v14.0.43-next/shizuku-next.apk)

로컬 HTTP/MCP 서버(기본 `127.0.0.1:8765`)와 내장 **Tailscale Funnel (`tsnet`)** 을 통해 외부 AI 에이전트가 안드로이드 기기를 안전하게 제어할 수 있습니다.\
**TOTP + 1회용 페어링 OTP + Bearer 세션(24시간/무제한)** 과 **도구별 ON/OFF 제어**로 보안을 보호합니다.

| 구분 | **A11yMCP Lite** *(권장)* | **A11yMCP (Full)** |
| :--- | :--- | :--- |
| APK 파일 | `a11ymcp-lite.apk` | `a11ymcp-full.apk` |
| 패키지명 | `com.djjproject.a11ymcplite` | `com.djjproject.a11ymcp` |
| 제공 도구 수 | **82개** (접근성·알림·네트워크·QR·확장 팝업) | **121개 전체** (Shizuku·확장 권한 포함) |
| Shizuku / 가상 디스플레이 | 불필요 (자체 디스플레이 전용) | 지원 (PiP · 버블 · 포커스/키보드 격리) |
| 특징 | 민감 권한 제거로 Play 프로텍트 오탐 최소화 | 전체 기기 제어 + 백그라운드 가상 화면 |

> 패키지명이 달라 **한 기기에 Full과 Lite를 동시에 설치**할 수 있습니다. 두 앱 모두 기본 포트는 `8765`입니다. 두 서버를 함께 실행하려면 한쪽 앱에서 다른 포트(예: `8766`)를 지정하세요.

---

## 목차
0. [동작 영상](#0-동작-영상)
1. [인증 및 보안](#1-인증-및-보안)
2. [121개 MCP 도구 목록](#2-121개-mcp-도구-목록)
3. [가상 디스플레이 PiP & 포커스 격리](#3-가상-디스플레이-pip--포커스-격리)
4. [사전 준비 (단계별 설정 가이드)](#4-사전-준비-단계별-설정-가이드)
5. [MCP 연결 가이드 (일반 클라이언트)](#5-mcp-연결-가이드-일반-클라이언트)
6. [메타뮤즈(Meta Muse) · 피클(Pickle) 연동 가이드](#6-메타뮤즈meta-muse--피클pickle-연동-가이드)
7. [온디바이스 빌드 (Termux)](#7-온디바이스-빌드-termux)
8. [라이선스 및 서드파티 고지](#8-라이선스-및-서드파티-고지)

---

## 0. 동작 영상

<p align="center">
  <a href="https://youtu.be/IF-ovnbi1Gk">
    <img src="https://img.youtube.com/vi/IF-ovnbi1Gk/hqdefault.jpg" alt="네이버 마이펫 밥주기 동작 샘플" width="480" />
  </a><br />
  <a href="https://youtu.be/IF-ovnbi1Gk"><b>▶ 네이버 마이펫 밥주기</b></a>
</p>

---

## 1. 인증 및 보안

- **신규 인증 요청 ON/OFF 게이트 (`OFF` 기본)**: 평상시 `/auth/pair`, `X-OTP`, OAuth 승인(`/authorize`, `/verify`) 요청은 **`HTTP 403`** 으로 차단됩니다. *(이미 발급된 정상 Bearer/OAuth 세션은 영향 없이 계속 동작)* `인증(OTP)` 또는 `인증(OAuth)` 탭에서 **1회용 페어링 OTP 생성 (5분 유효)** 을 누르면 **동일한 5분 동안만** 인증 요청이 자동 허용(1회 사용 또는 만료 시 즉시 차단)되며, 필요 시 상단 토글로 상시 `ON`/`OFF` 제어 및 앱 상태창·`/health`에서 실시간 확인이 가능합니다.
- **1회용 페어링 OTP**: `인증(OTP)` / `인증(OAuth)` 탭에서 5분 유효 8자리 숫자 코드 생성 (1회 사용 시 즉시 폐기 및 임시 인증 허용 종료).
- **OTP 무차별 대입(Brute-Force) 방어**: OTP 검증이 **5회 연속 실패하면 지수 백오프(30초 → 60초 → … 최대 15분) 자동 잠금**(`HTTP 429 Too Many Requests`)되며, 앱에서 새 1회용 OTP를 생성하면 즉시 잠금이 해제됩니다. *(이미 발급된 정상 세션은 영향을 받지 않음)*
- **OAuth 2.0 (PKCE S256 & Device Flow)**: `/.well-known/oauth-protected-resource`, `/.well-known/oauth-authorization-server`, `POST /register`(DCR, 동일 클라이언트 재사용 및 미사용 클라이언트 자동 정리 + 전체 정리 지원), `GET/POST /authorize`(PKCE S256 필수), `POST /token`(Refresh 회전 + 60초 유예), `POST /oauth/device` & `GET/POST /verify` 지원. 스코프는 `phone:read`(조회 전용) / `phone:control`(전체 제어)로 분리되며, 만료 정책(`1시간/30일`, `24시간/90일` 기본, `15분/7일`)을 `인증(OAuth)` 탭에서 선택할 수 있습니다.
- **Bearer 세션 토큰 (24시간 / 무제한)**: `POST /auth/pair`로 256-bit Bearer 토큰 발급. `인증목록` 탭에서 OTP/OAuth 세션을 개별/전체 만료 가능.
- **MCP 기능 개별 ON/OFF**: `권한설정` 탭의 **`MCP 기능 ON/OFF 설정`** 에서 도구별·카테고리별 스위치를 끌 수 있으며, 끈 도구는 `tools/list`에서 즉시 숨겨지고 호출 시 차단됩니다.
- **앱 화면 캡처 방지 (`OFF` 기본)**: `상태·제어` 탭의 `안전 가드 · 보안 · 알림` 카드에서 `FLAG_SECURE` 및 최근 앱 미리보기 차단(`setRecentsScreenshotEnabled(false)`)을 켜거나 끌 수 있습니다. (OTP·토큰 등 민감 정보 노출 방지가 필요할 때 `ON`으로 전환 가능)

---

## 2. 121개 MCP 도구 목록

### UI 조작 · 앱 실행 (26개)

| 도구명 | 기능 설명 | Lite 지원 |
| :--- | :--- | :---: |
| `a11y_dump` | 현재 화면 UI 트리 덤프 (`format: "compact"`, `diff: true`, 세대형 `node_id`, 제어문자 제거) | O |
| `a11y_tap` | 지정 좌표 탭 | O |
| `a11y_double_tap` | 빠른 2회 탭 (더블 탭) | O |
| `a11y_multi_tap` | 같은 좌표 연속 N회 연타 탭 (`count`, `interval_ms`) | O |
| `a11y_tap_sequence` | 여러 좌표 순차 클릭 (`steps: [{x, y, wait_ms?}]`) | O |
| `a11y_long_press` | 지정 좌표 길게 누르기 (롱클릭) | O |
| `a11y_swipe` | 시작~끝 좌표 스와이프 | O |
| `a11y_pinch_zoom` | 2손가락 핀치 줌 (확대/축소) | O |
| `a11y_click_node` | 텍스트·설명·리소스 ID로 UI 노드 클릭 | O |
| `a11y_set_text` | 입력창에 텍스트 입력 (`submit`, `node_id`, Android 13+ `ime_fallback`·`append` 지원) | O |
| `a11y_wait_for_node` | 특정 노드가 화면에 나타날 때까지 대기 | O |
| `a11y_scroll_to` | 특정 노드가 보일 때까지 자동 스크롤 | O |
| `a11y_global_action` | 시스템/키 액션 (`back`·`home`·`recents`·`notifications`·`quick_settings`·`lock_screen`·`enter`·`search`·`tab`·`del`) | O |
| `a11y_launch_app` | 패키지명으로 앱 실행 (`show_window`로 가상 디스플레이 창 표시/숨김 선택 가능) | O |
| `a11y_virtual_display_visibility` | 가상 디스플레이 PiP 창 표시/숨김 전환 (실행 중인 앱 유지) | Full |
| `a11y_virtual_display_close` | 가상 디스플레이 닫기 및 종료 (PiP 창·버블·헤드리스 디스플레이 해제) | Full |
| `a11y_set_display_mode` | 앱 실행 디스플레이 모드(`virtual` · `desktop` · `main`) 조회·전환 | Full |
| `a11y_return_to` | A11yMCP 앱을 전면으로 올리고 지정 탭(`current`·`home`·`automation`·`schedules` 등)으로 이동 | Full · Lite |
| `a11y_force_stop_app` | 앱 강제 종료 | Full |
| `a11y_list_apps` | 설치된 앱 목록 및 패키지명 검색 | O |
| `a11y_app_usage` | 앱 사용 시간 통계 조회 | Full |
| `a11y_open_url` | URL 또는 앱 딥링크 열기 | O |
| `a11y_inspect_deeplinks` | 현재 액티비티 Intent·딥링크·등록 스킴·최근 START 로그 추출 | Full |
| `a11y_share_text` | 다른 앱으로 텍스트 공유 인텐트 전송 | O |
| `a11y_screenshot` | 현재 화면 스크린샷 캡처 (`grid`, `crop`, `zoom`, `screenshot_id` 화면 변경 가드 지원) | O |
| `a11y_release` | 현재 클라이언트의 화면 점유(Screen Lease) 즉시 반납 | O |
| `a11y_batch` | 최대 20개 UI 제어·대기·조회 액션을 1회 호출로 일괄 실행 (`return_final_tree` 지원) | O |
| `a11y_read_list` | 스크롤 가능한 목록을 자동 스크롤·위치 기반 중복 병합하여 수집 | O |

### 예약 자동화 작업 (5개)

| 도구명 | 기능 설명 | Lite 지원 |
| :--- | :--- | :---: |
| `a11y_schedule_list` | 등록된 예약 자동화 작업 목록·다음 실행·최근 상태 조회 | O |
| `a11y_schedule_create` | 새 예약 작업 생성 (`batch` 로컬 배치 / `webhook` 외부 AI 트리거) | O |
| `a11y_schedule_update` | 기존 예약 작업 수정 및 알람 재동기화 (`enabled`·시간·스텝 등) | O |
| `a11y_schedule_delete` | 예약 작업 삭제 및 알람 취소 | O |
| `a11y_schedule_run_now` | 예약 작업 즉시 1회 테스트 실행 및 결과 반환 | O |

### 알림 · 대화상자(HITL) · 클립보드 (10개)

| 도구명 | 기능 설명 | Lite 지원 |
| :--- | :--- | :---: |
| `a11y_get_notifications` | 상태바 활성 알림 목록 조회 | O |
| `a11y_wait_for_notification` | 지정한 패키지·제목·본문 조건의 알림 도착 즉시 대기 (`timeout_ms`) | O |
| `a11y_notification_click` | 수신된 알림의 본문(`contentIntent`)을 즉시 클릭해 해당 화면으로 이동 | O |
| `a11y_notification_trigger_list` | 등록된 알림 기반 자동화 트리거 목록 조회 | O |
| `a11y_notification_trigger_save` | 특정 알림 도착 시에만 루틴을 실행하는 락 프리 알림 트리거 등록/수정 | O |
| `a11y_notification_trigger_delete` | 등록된 알림 트리거 삭제 | O |
| `a11y_trigger_list` | 통합 이벤트 트리거 목록 조회 (12종 소스 필터 지원) | O |
| `a11y_trigger_save` | 통합 트리거(알림·앱·화면·전원·배터리·Wi-Fi·BT·Webhook·브로드캐스트·통화·폴더·퀵타일) 및 공통 가드(쿨다운·일1회·시간대·요일·충전·Wi-Fi) 저장 | O |
| `a11y_trigger_delete` | 통합 자동화 트리거 삭제 | O |
| `a11y_notification_action` | 알림 액션 버튼 클릭 또는 인라인 답장 전송 | O |
| `a11y_cancel_notification` | 특정 상태바 알림 지우기 | O |
| `a11y_dialog_confirm` | 사용자 확인 팝업 표시 (예/아니오 승인) | O |
| `a11y_dialog_input` | 사용자 텍스트 입력 팝업 표시 | O |
| `a11y_dialog_choice` | 사용자 선택 목록 팝업 표시 | O |
| `a11y_clipboard_get` | 클립보드 텍스트 읽기 | O |
| `a11y_clipboard_set` | 클립보드 텍스트 쓰기 | O |
| `a11y_toast` | 화면 토스트 메시지 표시 | O |
| `a11y_notify` | 로컬 상태바 알림 발송 | O |

### 기기 제어 · 연결 · 미디어 · 카메라 (22개)

| 도구명 | 기능 설명 | Lite 지원 |
| :--- | :--- | :---: |
| `a11y_device_status` | 배터리·화면·네트워크 등 기기 상태 조회 | O |
| `a11y_wake_screen` | 꺼진 화면 깨우기 | O |
| `a11y_set_volume` | 볼륨 및 벨소리/진동/무음 모드 제어 | O |
| `a11y_set_brightness` | 화면 밝기 및 자동 밝기 제어 | O |
| `a11y_set_screen_timeout` | 화면 자동 꺼짐 시간 설정 | O |
| `a11y_power_save` | 절전 모드 ON/OFF | Full |
| `a11y_set_rotation` | 화면 자동 회전/방향 고정 제어 | O |
| `a11y_flashlight` | 후면 손전등(플래시) ON/OFF | O |
| `a11y_set_connectivity` | Wi-Fi·블루투스·NFC·모바일 데이터·방해금지·비행기 모드 제어 | Full |
| `a11y_wifi_info` | 현재 Wi-Fi 연결 정보 및 주변 SSID 조회 | O |
| `a11y_wifi_connect` | Wi-Fi 연결·저장 목록 조회·삭제 | Full |
| `a11y_bluetooth_devices` | 페어링된 블루투스 기기 조회 및 주변 스캔 (`scan: true`) | Full |
| `a11y_bluetooth_action` | 블루투스 페어링·해제·연결·연결 해제 | Full |
| `a11y_media_control` | 미디어 재생/일시정지/다음곡/이전곡 제어 | O |
| `a11y_play_sound` | 알림음·벨소리·로컬 오디오 재생 | O |
| `a11y_record_audio` | 마이크 음성 녹음 시작/중지 | Full |
| `a11y_take_photo` | 전면/후면 카메라 사진 촬영 | Full |
| `a11y_sensors` | 센서 조회 (만보기·조도·근접·가속도 등) | Full |
| `a11y_set_alarm` | 시계 알람 설정 | O |
| `a11y_set_timer` | 타이머 설정 | O |
| `a11y_vibrate` | 지정 시간 진동 울리기 | O |
| `a11y_speak` | TTS 음성으로 텍스트 읽기 | O |

### 개인정보 · 통신 · 파일 · 고급 (23개)

| 도구명 | 기능 설명 | Lite 지원 |
| :--- | :--- | :---: |
| `a11y_get_location` | 현재 GPS/네트워크 위치 좌표 조회 | Full |
| `a11y_geocode` | 주소 ↔ 위경도 좌표 변환 | Full |
| `a11y_search_contacts` | 주소록 연락처 검색 (`contact_id`, `raw_contact_id` 포함) | Full |
| `a11y_add_contact` | 새 연락처 추가 (`raw_contact_id` 반환) | Full |
| `a11y_update_contact` | 기존 연락처 부분 수정 (이름·번호·이메일·메모) | Full |
| `a11y_delete_contact` | 연락처 삭제 (`raw_contact_id` / `contact_id`) | Full |
| `a11y_calendar_events` | 캘린더 일정 조회 (`timezone`, `device_timezone` 포함) | Full |
| `a11y_calendar_add` | 캘린더 일정 추가 (`timezone` 선택 지정 가능) | Full |
| `a11y_calendar_update` | 캘린더 일정 부분 수정 (`event_id` 기준, `timezone` 포함) | Full |
| `a11y_calendar_delete` | 캘린더 일정 삭제 | Full |
| `a11y_get_sms` | 수신/발신 SMS · 장문(LMS) · MMS 문자 읽기 (첨부 메타 포함) | Full |
| `a11y_get_mms_attachment` | MMS 첨부파일(이미지·PDF·vCard 등) 읽기 / 저장 (`part_id` 기준) | Full |
| `a11y_send_sms` | SMS 문자 발송 | Full |
| `a11y_get_call_log` | 최근 통화 기록 조회 | Full |
| `a11y_call` | 전화 걸기 | Full |
| `a11y_end_call` | 진행 중인 통화 종료 | Full |
| `a11y_file_list` | 지정 폴더 파일 목록 조회 | O |
| `a11y_file_read` | 텍스트 파일 내용 읽기 | O |
| `a11y_file_write` | 텍스트 파일 쓰기/추가 | O |
| `a11y_file_manage` | 파일 삭제·이동·복사 및 저장공간 조회 | O |
| `a11y_send_broadcast` | 커스텀 브로드캐스트 인텐트 전송 | O |
| `shizuku_exec` | Shizuku(UID 2000) 쉘 명령 실행 | Full |
| `a11y_shizuku_control` | Shizuku 시작 · 중지 · 상태 확인 (설치된 Shizuku 리시버 자동 감지, `인증` 탭에 저장한 Shizuku Auth Token 전달, 중지 시 Lite 자동 폴백) | Full |
| `a11y_wol` | 같은 LAN의 PC/NAS를 깨우는 Wake-on-LAN 매직 패킷(UDP) 전송 | O |
| `a11y_ping` | 지정 호스트/IP 도달 여부 및 지연시간(ICMP/TCP RTT) 측정 | O |
| `a11y_http_request` | 단말 네트워크(집/회사 LAN 및 외부 URL) HTTP/HTTPS 요청 (루프백 MCP 포트 차단) | O |
| `a11y_zip` | 순수 Java 기반 ZIP 압축 · 해제 · 목록 조회 (Zip Slip / 200MB·2000파일 가드) | O |
| `a11y_file_info` | 파일 존재/크기/MIME/SHA-256 해시 및 최대 4MB Base64 읽기 | O |
| `a11y_app_info` | 설치된 앱 버전·타겟 SDK·설치일·부여 권한 상세 조회 | O |
| `a11y_logcat` | Shizuku/WADB 쉘 기반 Android `logcat` 필터링 원격 조회 | Full |
| `a11y_generate_qr` | 순수 Java 기반 QR 코드 PNG 이미지 생성 (파일 저장 및 Base64 반환) | O |
| `a11y_ocr` | 조건부 온디바이스 OCR 텍스트 추출 (모델 미설치 시 `ocr_model_not_installed` 반환) | O |
| `a11y_media_tags` | 사진 EXIF 및 오디오·비디오 ID3/코덱/길이 메타데이터 조회 | O |
| `a11y_record_video` | 카메라 동영상 녹화 시작/중지/상태 (`Camera2` + `MediaRecorder`) | Full |
| `a11y_dialog_datetime` | 날짜·시간 선택 팝업 표시 및 선택 결과 반환 | O |
| `a11y_dialog_web` | HTML 리포트 또는 웹 URL 인앱 WebView 팝업 표시 | O |
| `a11y_answer_call` | 수신 전화 받기 또는 벨소리 즉시 무음 처리 | Full |
| `a11y_call_state` | 현재 통화 상태(`IDLE`/`RINGING`/`OFFHOOK`) 및 오디오 모드 조회 | Full |
| `a11y_audio_route` | 스피커폰·마이크 음소거 제어 및 연결된 오디오 출력 기기 조회 | Full |
| `a11y_tethering` | Wi-Fi 핫스팟 상태 조회 및 ON/OFF 제어 | Full |
| `a11y_data_usage` | 모바일·Wi-Fi 데이터 사용량, 통신사, 네트워크 타입(5G/LTE), 신호 세기 조회 | Full |
| `a11y_script_api` | `goja` JavaScript 런타임 내장 함수·제약·예제 조회 (`a11ymcp://script-api` 리소스 동일) | O |
| `a11y_script_run` | 내장 `goja` 엔진으로 JS 자동화 스크립트 즉시 실행 (`call()`, `sleep()`, `getVar()`/`setVar()`) | O |
| `a11y_automation_list` | 저장된 단독 실행 자동화 루틴 목록 및 최근 실행 상태 조회 | O |
| `a11y_automation_save` | 검증된 JS 자동화 루틴 저장/수정 (AI 없이 단독·바로가기 실행) | O |
| `a11y_automation_delete` | 저장된 자동화 루틴 삭제 | O |
| `a11y_automation_run` | 저장된 자동화 루틴 즉시 실행 및 결과/로그 반환 | O |
| `a11y_automation_stop` | 실행 중인 스크립트/자동화 루틴 즉시 강제 중지 | O |

- **백업 · 복구 (`.zip`), 개별 공유 (`.a11ymcp`) & 전체 초기화**: `자동화 → 백업·복구` 탭에서 루틴·예약작업·알림 트리거·스크립트 변수를 `.zip`으로 백업/공유/복구(병합·덮어쓰기)하거나 하단의 **자동화 전체 초기화**로 일괄 삭제할 수 있습니다. `루틴`·`예약작업`(예약 설정만)·`트리거`(트리거 설정만) 카드의 `⋮` 메뉴와 상단 `가져오기`, 외부 `.a11ymcp` 파일 탭(`ACTION_VIEW`)으로 개별 항목을 주고받으며, `예약작업`의 **대상 바로가기**로 연결된 루틴 위치로 즉시 스크롤·하이라이트 이동할 수 있습니다.
- **무제한 스크립트 실행 & 부팅 자동 복구**: 루틴/스크립트 기본 타임아웃은 `무제한(0)`으로 동작하며, 루틴 상세 창은 전체화면(로그 자동 줄바꿈 지원)으로 제공됩니다. 또한 서버·Tailscale Funnel이 실행 중이던 상태에서 기기가 재부팅되면 부팅 완료 시 이전 상태를 자동으로 복구해 시작합니다.

---

## 3. 가상 디스플레이 PiP & 포커스 격리

- **디스플레이 모드 (`Full` 전용)**: 앱 UI에서 `자체 디스플레이` / `가상 디스플레이 (기기 해상도 PiP)` / `데스크탑 디스플레이 (1920x1080 PiP)` 중 선택하며, MCP 도구는 항상 앱이 선택한 디스플레이에서만 동작합니다. **Shizuku가 미실행·미승인 상태이면 자동으로 자체 디스플레이(Lite 폴백 모드)로 동작**하며, Shizuku가 다시 연결되면 원래 설정한 가상 디스플레이 모드로 자동 복귀합니다.
- **가상 디스플레이 창 표시/숨김 (`ON` 기본) 및 닫기**: `상태·제어` 탭 토글이나 MCP 도구(`a11y_virtual_display_visibility`, `a11y_launch_app`/`a11y_open_url`의 `show_window`)로 실행 중인 앱을 종료하지 않고 PiP 팝업을 켜거나 **Dynamic Island 알약**으로 최소화할 수 있습니다. (`OFF` 시에도 상단 중앙에 회전 Gemini 글로우 알약이 남아 현재 단계·대상 앱을 표시하고, 탭하면 즉시 PiP 창이 열립니다.) VD 모드에서 Shizuku/WADB 권한이 없거나 VD 생성에 실패하면 Display 0으로 무음 폴백하지 않고 `virtual_display_unavailable`을 반환합니다. 가상 디스플레이를 완전히 종료하려면 `a11y_virtual_display_close`를 호출하세요.
- **가상 포커스 격리 (`ON` 기본)**: `VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED` + `IWindowManager.setDontMoveToTop`/`setCanStealTopFocus`를 적용해 메인 디스플레이의 포커스 및 키보드 입력을 보호합니다. (일부 앱의 딥링크 호환이 필요할 때만 `OFF` 전환)
- **화면 꺼짐/잠금 시 실행 가이드 (자체 디스플레이 vs 가상 디스플레이)**:
  - **자체 디스플레이 (Display 0, Lite / Full)**:
    - 잠금 방식이 **'없음'**이면 `a11y_wake_screen` 호출만으로 화면을 깨워 바로 작업할 수 있습니다. (Full + Shizuku 환경에서는 `KEYCODE_WAKEUP(224)`를 우선 사용하여 삼성 One UI Deep Doze 상태에서도 안정적으로 깨웁니다.)
    - 잠금 방식이 **'드래그(스와이프)'**이면 `a11y_wake_screen(dismiss_keyguard: true)` 호출 한 번으로 화면을 깨우고 잠금 해제(`wm dismiss-keyguard` 또는 위로 스와이프)까지 수행한 뒤 작업하고, 완료 후 `a11y_global_action(action="lock_screen")`으로 화면을 끌 수 있습니다.
    - **PIN / 패턴 / 비밀번호 / 생체인증**이 걸려 있는 경우 Android 보안 정책상 일반 앱이나 Shizuku 권한만으로 잠금을 우회 해제할 수 없으므로, 무인 서브폰을 자체 디스플레이로 운영할 때는 잠금 방식을 **'없음'** 또는 **'드래그'**로 설정하는 것을 권장합니다.
  - **가상 디스플레이 (Full 전용, `화면 꺼짐/잠금 시 가상 실행` ON)**:
    - PIN/비밀번호 잠금을 유지해야 하는 기기에서도 Full 빌드 기본값(`ON`)으로 동작하며 `상태·제어` 탭의 **화면 꺼짐/잠금 시 가상 실행**에서 ON/OFF할 수 있습니다. `FLAG_PRIVATE | FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED` + 헤드리스 `ImageReader` Surface + `PARTIAL_WAKE_LOCK`(Doze 예외 포함)을 적용해, **메인 화면의 잠금은 풀지 않은 채** 가상 디스플레이만 `STATE_ON`으로 깨워 `a11y_dump` · `a11y_click_node`까지 정상 수행합니다.
- **장시간 백그라운드 연결 유지**: `McpBridgeService`는 `specialUse` 포그라운드 서비스(Android 15+ `dataSync` 6시간 제한 없음)로 동작하며, Funnel 실행 중 `PARTIAL_WAKE_LOCK` + `WifiLock` 유지, 시스템 재시작(`START_STICKY`) 시 Funnel 자동 복구, 60초 주기 Watchdog 자동 재연결을 지원합니다. (장시간 무인 운영 시 기기 설정에서 `A11yMCP` 배터리 **제한 없음** 및 Wi-Fi 절전 모드 해제를 함께 권장합니다.)
- **가상 디스플레이 백엔드 · 이탈 자동 복구 (`Full`)**: `디스플레이` 카드에서 **가상 디스플레이 백엔드**(`자동` 기본: Android 14+ VDM 우선 후 Legacy 폴백 / `Legacy` / `VDM` 강제)와 **메인 화면 이탈 자동 복구**(`ON` 기본, 3초 주기 `VdDriftWatchdog`가 Display 0으로 튕긴 VD 앱을 자동 복귀)를 설정할 수 있습니다.
- **가상 제어 중 자동 음소거 (`Full`)**: `디스플레이` 카드의 **가상 제어 중 자동 음소거**(`OFF` 기본)를 켜면 시스템 볼륨을 건드리지 않고 VD에서 실행 중인 앱만 `PLAY_AUDIO` AppOp으로 음소거하며, 앱 전환·VD 종료·강제 종료 후 재실행 시 직전 원래 오디오 상태로 자동 복구합니다.
- **플로팅 Dynamic Island 알약 & 검은 프레임 필터링 (`Full`)**: PiP 상단 `—` 버튼으로 216×36dp Gemini 글로우 알약(클라이언트명 · 현재 단계 · 대상 앱 표시, 완료 시 3회 점멸, 최소화 상태 자동 유지)으로 접어두고 `ACTION_UP` 탭 시에만 원래 크기·위치로 복원됩니다. 화면 전환 중 400ms 이하의 일시적인 검은 프레임은 직전 정상 프레임으로 프리즈 커버해 깜빡임을 줄입니다.
- **작업 완료 알림음·햅틱 & `finish: true` (`Full` / `Lite`)**: 모든 MCP 도구에서 마지막 단계 호출 시 `finish: true`를 전달하면 `a11y_release`를 따로 부르지 않아도 즉시 화면 락 해제 · 엣지라이팅 종료 · Dynamic Island 3회 점멸 · 완료 햅틱/알림음(`화면 오버레이` 카드 `작업 완료 알림음 · 햅틱`, ON 기본)을 한 번에 수행합니다.
- **WebView/Compose 호환성 · 앱 실행 대기 · 한국 금융앱 프리셋 (`Full` / `Lite`)**: Compose `AndroidView` 투명 래퍼를 자동 통과해 내부 WebView를 덤프/터치하며, `a11y_set_text(ime_fallback: true)`는 `offset == -1` 환경에서도 `commit_mode`를 반환합니다. `a11y_launch_app`/`a11y_open_url`은 `wait_package`/`timeout_ms`로 앱 진입 확인을 지원하고, `권한설정` 탭에 **한국 금융·인증 앱 일괄 차단(26종)** 프리셋을 제공합니다. 드래그 잠금은 `requestDismissKeyguard`로 해제하며 보안 잠금 기기에서는 `credential_required`를 반환합니다.
- **제어 중 엣지라이팅 & Android 16 Live Updates 알림 (`Full` / `Lite` 공통)**: `자체 디스플레이(Display 0)` 풀화면 제어 중일 때 화면 테두리에 Google AI 스타일의 회전 멀티컬러 엣지 글로우와 하단 **`A11yMCP 제어 중 · <클라이언트명>`** 라벨을 표시합니다(가상 디스플레이 모드에서는 자동 제외, 마지막 제어 후 5초 유휴 또는 `lock_screen` 시 자동 종료, `상태·제어` 탭에서 ON/OFF 가능). 제어 중/일시정지 시 상단 알림에도 제어 중인 클라이언트명이 표시되며, Android 16(API 36)+에서는 **Live Updates 상태바 알약(`제어 중` / `일시정지`)**으로 자동 승격됩니다.
- **화면 꺼짐 방지**: MCP 요청 수신 시 화면 꺼짐 타이머를 자동 초기화합니다.

<table>
  <tr>
    <td align="center">
      <img src="./docs/screenshots/09_pip_naver.png" width="240" alt="가상 디스플레이 PiP에서 크롬으로 네이버 실행 화면" /><br />
      <sub>가상 디스플레이 PiP 실행 예시 (크롬 · 네이버)</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/61_edge_lighting_active.png" width="240" alt="자체 디스플레이 제어 중 엣지라이팅 및 A11yMCP 제어 중 표시" /><br />
      <sub>자체 디스플레이 제어 중 엣지라이팅 (크롬 · 네이버)</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/59_status_edge_lighting.png" width="240" alt="가상 실행 및 제어 중 엣지라이팅 설정" /><br />
      <sub>가상 실행 · 제어 중 엣지라이팅 설정 (`상태·제어` 탭)</sub>
    </td>
  </tr>
</table>

---

## 4. 사전 준비 (단계별 설정 가이드)

### 1단계) 앱 설치 및 권한 활성화 (`권한설정` 탭)

1. `a11ymcp-lite.apk` *(일반 설치 권장)* 또는 `a11ymcp-full.apk`를 설치하고 앱을 실행합니다.
2. **`권한설정` 탭**에서 필요한 권한을 활성화합니다.
   - **접근성 설정 열기** → `A11yMCP Accessibility` ON *(Full + Shizuku 환경에서는 OS가 접근성을 해제하거나 바인딩이 끊겨도 앱 복귀·60초 Watchdog·UI 도구 호출 시 자동으로 재활성화/재바인딩)*
   - **알림 접근 설정 열기** → `A11yMCP Notifications` ON
   - *(Full 전용)* **다른 앱 위에 표시(PiP)** · **Shizuku 권한 요청** · **확장 권한 일괄 승인**
     - **추천 Shizuku 버전**: [Shizuku-Next `v14.0.43-next` (`shizuku-next.apk` 다운로드)](https://github.com/rushiranpise/Shizuku-Next/releases/download/v14.0.43-next/shizuku-next.apk) (최신 Android / 무선 디버깅 호환 권장)
3. **`MCP 기능 ON/OFF 설정`** 에서 AI에게 허용할 도구만 켜두고, **`앱별 A11y 제어 설정`** 에서 앱 아이콘과 함께 특정 앱을 차단(**차단 목록 모드**, 기기에 설치된 `A11yMCP` 패키지만 기본 자동 차단)하거나 허용할 앱만 지정(**허용 목록 모드**)할 수 있습니다. 차단된 앱은 다른 런처·알림·딥링크로 실행되어도 UI 읽기(`a11y_dump`)·터치·스크린샷이 모두 차단됩니다.
4. *(인앱 업데이트 · 잔여 APK 정리 · 빠른 메뉴)* 앱에 진입할 때마다 GitHub Releases 최신 버전을 자동 확인하고 구버전/설치 완료된 `a11ymcp-update.apk` 캐시를 자동 정리합니다. 상단 헤더에 버전·`(최신버전)` 또는 `(업데이트 있음)` 배지와 업데이트 아이콘 버튼(누르면 `버전` 탭으로 바로 이동)이 표시되며, 우측 상단의 GitHub 아이콘 버튼으로 저장소를 바로 열고 타일 버튼으로 오른쪽 사이드바를 열어 8개 메뉴(`상태·제어`, `인증`, `Tailscale`, `권한설정`, `예약작업`, `인증목록`, `로그`, `버전`)를 한눈에 이동할 수 있습니다. **`버전` 탭**에서 마크다운 릴리즈 노트 확인, 업데이트(Full: Shizuku 원터치 자동 설치 / Lite: 앱 내 실시간 진행률로 최신 APK 다운로드 후 시스템 설치 화면 자동 실행), **이전 릴리즈 이력 조회(5개씩 더 보기 및 아코디언 노트)**가 가능하며, 상단 상태 카드 및 `Tailscale` 탭의 주소는 터치 시 바로 열리도록 하이퍼링크가 적용되어 있습니다.

<table>
  <tr>
    <td align="center">
      <img src="./docs/screenshots/04_permissions.png" width="260" alt="권한설정 탭" /><br />
      <sub>권한설정 탭</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/05_tool_toggles.png" width="240" alt="MCP 기능 ON/OFF 설정" /><br />
      <sub>MCP 기능 개별 ON/OFF 설정</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/60_app_access_control.png" width="240" alt="앱별 A11y 제어 설정" /><br />
      <sub>앱별 A11y 제어 (차단/허용 목록)</sub>
    </td>
  </tr>
</table>

---

### 2단계) MCP 서버 시작 (`제어/상태` 탭) 및 페어링 OTP 발급 (`인증` 탭)

1. 앱을 실행하면 **MCP 서버(기본 `127.0.0.1:8765`)와 내장 Tailscale Funnel**이 자동으로 시작됩니다.
   - 포트가 이미 사용 중이면 **제어/상태 → 서버 제어 → MCP 포트 변경**에서 빈 포트(1024~65535)를 입력하고 **저장 후 시작**을 누르세요. 서버가 실행 중이라면 먼저 중지하세요. 시스템 포트(`0~1023`)와 [주요 서비스 포트](app/src/main/java/com/djjproject/a11ymcp/McpBridgeService.java)(`3306`, `5432`, `8080` 등)는 비어 있어도 선택할 수 없습니다. 서버가 시작되어야 새 포트가 저장됩니다.
   - 예를 들어 `8766`을 선택했다면 로컬 MCP 주소는 `http://127.0.0.1:8766/mcp`입니다. Python 브리지는 `A11Y_MCP_URL=http://127.0.0.1:8766`으로 설정하세요. Tailscale도 중지했다면 Tailscale 탭에서 다시 시작하세요.
2. *(Full 전용)* 필요 시 실행 디스플레이 모드(기본 `가상 디스플레이 · 기기 해상도 PiP` · 창 표시 `ON`), 가상 포커스 격리(기본 `ON`), 화면 꺼짐/잠금 시 가상 실행(기본 `ON`), 엣지라이팅(기본 `ON`) 옵션을 설정합니다.
3. **`인증` 탭**에서 토큰 만료시간(`24시간` 또는 `무제한`)을 선택한 뒤 **1회용 페어링 OTP 생성 (5분 유효)** 을 눌러 8자리 숫자 코드를 복사하거나, 바로 아래 **AI용 MCP 연결 프롬프트 복사** 버튼으로 새 1회용 8자리 OTP를 즉시 발급받아 `README.md` 안내 링크·현재 Tailscale URL과 함께 한 번에 복사합니다.

<table>
  <tr>
    <td align="center">
      <img src="./docs/screenshots/01_status_control.png" width="260" alt="상태 및 제어 탭" /><br />
      <sub>상태 및 제어</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/02_auth_pairing.png" width="260" alt="인증 TOTP 및 페어링" /><br />
      <sub>인증 (TOTP · 1회용 페어링 OTP)</sub>
    </td>
  </tr>
</table>

---

### 3단계) 외부 접속용 HTTPS 주소 생성 (`Tailscale` 탭)

1. **`Tailscale` 탭**에서 노드 이름(예: `a11y-mcp`)과 연결 모드(**`Funnel (외부 인터넷 공개)`** 또는 **`Tailnet 전용 (내부망만 연결)`**)를 선택한 뒤 시작 버튼을 누릅니다. (Tailnet 전용 모드는 같은 Tailnet 기기에서만 접속할 수 있어 Funnel ACL 설정이 필요 없습니다.)
2. Auth Key를 비워두면 로그인 URL이 생성되므로 브라우저에서 승인합니다.
3. 연결 완료 후 **Funnel URL 복사** 버튼으로 `https://<node>.<tailnet>.ts.net` 주소를 복사합니다.
4. Wi-Fi↔모바일 전환이나 VPN 연결/해제(IPv6 라우트 변경 포함)가 감지되면 내장 Funnel이 자동으로 재연결됩니다. 또한 안드로이드 `DnsManager` + Public DNS + DoH 다층 폴백을 지원하며, 연결이 꼬였을 때는 `Tailscale` 탭의 **Tailscale 노드 초기화** 버튼으로 노드 상태를 깔끔하게 리셋할 수 있습니다.

<p align="center">
  <img src="./docs/screenshots/03_tailscale_funnel.png" width="280" alt="Tailscale Funnel 탭" /><br />
  <sub>내장 Tailscale Funnel (tsnet) 설정</sub>
</p>

> **최초 1회 Tailscale 관리자 콘솔 설정**
> 1. DNS (`https://login.tailscale.com/admin/dns`) → **Enable HTTPS** 활성화
> 2. ACL (`https://login.tailscale.com/admin/acls/file`) → 앱의 **Funnel ACL 전체 예제 복사** 버튼 또는 아래 JSONC를 붙여넣고 저장
>
> ```jsonc
> // Example/default ACLs for unrestricted connections.
> {
>   "grants": [
>     {"src": ["*"], "dst": ["*"], "ip": ["*"]},
>   ],
>   "ssh": [
>     {
>       "action": "check",
>       "src":    ["autogroup:member"],
>       "dst":    ["autogroup:self"],
>       "users":  ["autogroup:nonroot", "root"],
>     },
>   ],
>   "nodeAttrs": [
>     {
>       "target": ["autogroup:member"],
>       "attr":   ["funnel"],
>     },
>   ],
> }
> ```

---

## 5. MCP 연결 가이드 (일반 클라이언트)

### 방법 1) Remote HTTP MCP URL로 직접 연결 *(권장 · Python 불필요)*

URL 기반 Remote MCP(Streamable HTTP / JSON-RPC)를 지원하는 클라이언트(Cursor, Windsurf, Claude 커넥터, OpenAI 등)는 Python 없이 바로 연결할 수 있습니다.

1. 1회용 페어링 OTP로 Bearer 토큰을 발급받습니다.
   ```bash
   curl -X POST https://<node>.<tailnet>.ts.net/auth/pair \
     -H "Content-Type: application/json" \
     -d '{"otp":"123456","client_name":"Cursor"}'
   # 응답: {"token":"<bearer_token>","token_type":"Bearer","expires_in":0,"unlimited":true}
   ```
2. MCP 클라이언트 설정에 URL과 헤더를 등록합니다.
   ```json
   {
     "mcpServers": {
       "android-a11y": {
         "url": "https://<node>.<tailnet>.ts.net/mcp",
         "headers": {
           "Authorization": "Bearer <bearer_token>"
         }
       }
     }
   }
   ```

### 방법 2) Python stdio 브리지(`mcp_bridge_client.py`)로 연결

로컬 stdio MCP만 지원하는 클라이언트(Claude Desktop, Cursor stdio, Antigravity CLI 등)는 [`mcp_bridge_client.py`](./mcp_bridge_client.py)를 등록합니다.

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
- 시작 시 `/auth/pair`로 Bearer 토큰을 자동 발급받아 `POST /mcp`로 중계합니다.
- 이미 발급받은 토큰(`무제한` 등)을 재사용하려면 `A11Y_MCP_OTP` 대신 `A11Y_MCP_TOKEN`을 지정하세요.

### 방법 3) Python / MCP 등록을 못 하는 AI용 연결·페어링 프롬프트

HTTP 요청 도구(`curl`, `fetch`, Web/API 호출 등)만 사용할 수 있는 AI 에이전트에는 아래 프롬프트에서 `<URL>`과 `<8자리 OTP>`만 바꿔 붙여넣으세요.

> ```text
> 너는 내 안드로이드 스마트폰에 설치된 A11yMCP 서버와 연결해서 기기를 제어하는 에이전트야.
> 아래 정보로 먼저 페어링(인증)하고, 사용 가능한 도구 목록을 확인한 뒤 내 지시를 수행해.
>
> - 서버 Base URL: https://<node>.<tailnet>.ts.net
> - 페어링 OTP (8자리 숫자): <12345678>
>
> [1단계: 페어링 및 토큰 발급]
> POST https://<node>.<tailnet>.ts.net/auth/pair
> Content-Type: application/json
> Body: {"otp": "<12345678>", "client_name": "AI Agent"}
> -> 응답 JSON의 "token" 값을 저장해. (이미 발급된 토큰이 있다면 생략)
>
> [2단계: 활성화된 MCP 도구 목록 조회]
> POST https://<node>.<tailnet>.ts.net/mcp
> Headers: Content-Type: application/json, Authorization: Bearer <발급받은_token>
> Body: {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}
>
> [3단계: 도구 호출 방법]
> POST https://<node>.<tailnet>.ts.net/mcp
> Headers: Content-Type: application/json, Authorization: Bearer <발급받은_token>
> Body: {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"<도구명>","arguments":{...}}}
>
> [작업 규칙]
> 1. 앱 이름을 모르면 추측하지 말고 `a11y_list_apps`로 패키지명을 먼저 조회해.
> 2. **토큰 및 왕복 지연 절감 원칙**: 화면 UI 조회 시 `a11y_dump`에 `{"format": "compact", "diff": true}`를 우선 사용해 변경분만 받고, 반환된 `node_id`로 `a11y_click_node`/`a11y_set_text`를 호출해. 여러 단계의 클릭·입력·대기는 `a11y_batch`로 묶어 1회 호출로 실행하고, 긴 스크롤 목록은 `a11y_read_list`로 한 번에 수집해. (좌표 탭이 필요할 때만 `bounds` 중앙 좌표로 `a11y_tap` 호출, 지연 요소는 `a11y_wait_for_node` 활용)
> 3. 검색창 입력 후 검색 실행은 `a11y_set_text`에 `"submit": true`를 주거나 `a11y_global_action`의 `"enter"`를 사용해.
> 4. 결제·주문 확정·송금·삭제·문자/전화 발신 등 되돌릴 수 없는 작업 전에는 반드시 `a11y_dialog_confirm`으로 내 승인을 받아.
> 5. 작업이 **자체 디스플레이(메인 화면, `display_id: 0`)**에서 수행된 경우에만, 지시된 작업을 모두 마친 뒤 `a11y_launch_app`으로 원래 대화하던 앱(메타뮤즈 또는 피클)으로 다시 돌아와. (가상/데스크탑 디스플레이 모드에서는 메인 화면을 건드리지 않으므로 복귀할 필요 없음)
> 6. Full 버전에서 `a11y_device_status`나 응답에 `lite_fallback: true` 또는 Shizuku가 꺼져(`OFF`) 있는 경우, 먼저 `a11y_shizuku_control` (`{"action": "start"}`)로 Shizuku를 켜기를 시도해 봐.
> 7. 페어링이 성공하면 현재 기기 상태(`a11y_device_status`)를 간단히 보고하고 다음 지시를 기다려.
> ```

### 방법 4) REST API / `curl` 직접 호출

n8n, Make, 단축어, 쉘 스크립트 등에서는 `/api/*` REST 엔드포인트도 사용할 수 있습니다. (`Authorization: Bearer <token>` 또는 `X-OTP: <6자리>`)

| 기능 | Method & Path | 요청 JSON 예시 |
| :--- | :--- | :--- |
| 상태 확인 | `GET /health` | (인증 불필요) |
| 페어링 토큰 발급 | `POST /auth/pair` | `{"otp":"123456","client_name":"n8n"}` |
| 앱 실행 | `POST /api/launch` | `{"package_name":"com.ehyundai.greenfood"}` |
| 화면 UI 트리 덤프 | `GET /api/dump` | - |
| 텍스트/ID 노드 클릭 | `POST /api/click` | `{"text":"예약식"}` 또는 `{"resource_id":"yesReserve"}` |
| 좌표 탭 | `POST /api/tap` | `{"x":360,"y":780}` |
| 스와이프 | `POST /api/swipe` | `{"x1":360,"y1":1200,"x2":360,"y2":400,"duration_ms":300}` |
| 텍스트 입력 (+엔터) | `POST /api/text` | `{"text":"모루이 p10x","submit":true}` |
| 네비게이션/키 액션 | `POST /api/key` | `{"action":"back"}` (`back`/`home`/`enter`/`search`/`lock_screen`) |
| 스크린샷 (PNG Base64) | `GET /api/screenshot` | - |
| 활성 알림 읽기 | `GET /api/notifications` | (선택 Body `{"package_name":"...","limit":20}`) |

---

## 6. 메타뮤즈(Meta Muse) · 피클(Pickle) 연동 가이드

**메타뮤즈(Meta Muse)**와 **피클(Pickle)** 같은 모바일 AI 에이전트 앱은 별도 설정 파일 없이, 위 **[5. MCP 연결 가이드 → 방법 3 (연결·페어링 프롬프트)](#방법-3-python--mcp-등록을-못-하는-ai용-연결페어링-프롬프트)** 내용을 **그대로 복사해서 채팅창에 붙여넣고, Funnel 주소와 1회용 OTP만 함께 알려주면** 자동으로 페어링됩니다.

### 공통 사전 준비
1. **A11yMCP** 앱 `상태·제어` 탭에서 **MCP 서버 시작**을 누릅니다.
2. `Tailscale` 탭에서 **내장 Tailscale Funnel 시작** 후 `https://<node>.<tailnet>.ts.net` 주소를 복사합니다.
3. `인증` 탭에서 토큰 만료시간을 **`무제한`** *(권장)* 으로 설정한 뒤 **1회용 페어링 OTP 생성 (5분 유효)** 을 눌러 8자리 숫자 코드를 발급받습니다.

---

### 6-1. 메타뮤즈 (Meta Muse) 연동 방법
1. **메타뮤즈** 채팅창에 **[방법 3 프롬프트](#방법-3-python--mcp-등록을-못-하는-ai용-연결페어링-프롬프트)** 를 그대로 복사해 보내고, 복사해 둔 **Funnel 주소와 1회용 8자리 OTP**를 함께 전달합니다.
2. 메타뮤즈가 `/auth/pair`로 Bearer 토큰을 자동 발급받아 저장하고, `/mcp`의 `tools/list`로 활성화된 기기 제어 도구를 파악해 페어링을 완료합니다.
3. 연동 완료 후에는 `"마이펫 ㄱㄱ"`, `"네이버쇼핑에서 최저가 찾아줘"`, `"오늘 온 알림 요약해줘"`처럼 자연어로 바로 스마트폰을 제어할 수 있습니다.
4. **자체 디스플레이(메인 화면)** 모드를 쓰는 경우, 프롬프트 5번 규칙에 따라 작업을 모두 마치면 메타뮤즈 앱으로 자동 복귀합니다.

### 6-2. 피클 (Pickle) 연동 방법
1. **피클** 채팅창에 동일하게 **[방법 3 프롬프트](#방법-3-python--mcp-등록을-못-하는-ai용-연결페어링-프롬프트)** 를 그대로 복사해 보내고, **Funnel 주소와 1회용 8자리 OTP**를 함께 전달하면 바로 페어링됩니다.
2. 피클이 자동으로 Bearer 토큰을 발급받아 기억하며, 이후 아침 브리핑·알림 확인·앱 자동화(마이펫, 예약, 메시지 확인 등)를 A11yMCP 도구로 직접 실행합니다.
3. 결제·송금·메시지 발송 등 민감한 동작 전에는 `a11y_dialog_confirm`을 통해 스마트폰 화면에서 직접 승인 팝업을 띄우도록 규칙이 포함되어 있습니다.
4. **자체 디스플레이(메인 화면)** 모드를 쓰는 경우, 프롬프트 5번 규칙에 따라 작업을 모두 마치면 피클 앱으로 자동 복귀합니다.

> **참고**: 프롬프트 내용을 일일이 수정할 필요 없이 **방법 3 본문을 그대로 붙여넣고 Funnel 주소 + 1회용 OTP만 같이 주면** AI가 알아서 `POST /auth/pair` → `POST /mcp (tools/list)` 순으로 페어링을 마칩니다.

### 6-3. 연동 실행 예시 및 세션 관리

연동이 완료되면 각 앱에서 자연어 명령으로 스마트폰 작업을 수행할 수 있으며, **A11yMCP `인증목록` 탭**에서 연결된 에이전트 세션과 요청 횟수를 실시간 확인하고 원할 때 즉시 만료시킬 수 있습니다.

<table>
  <tr>
    <td align="center">
      <img src="./docs/screenshots/06_metamuse_chat.png" width="240" alt="메타뮤즈 최초 페어링 및 기기 상태 보고" /><br />
      <sub>메타뮤즈 최초 페어링 · 기기 상태 보고</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/07_pickle_chat.png" width="240" alt="피클 최초 페어링 및 기기 상태 보고" /><br />
      <sub>피클 최초 페어링 · 기기 상태 보고</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/08_a11ymcp_sessions.png" width="240" alt="A11yMCP 인증목록 세션 관리" /><br />
      <sub>A11yMCP 인증목록 세션 관리</sub>
    </td>
  </tr>
</table>

---

## 7. 온디바이스 빌드 (Termux)

```bash
cd ~/a11ymcp
bash build_apk.sh
# 출력:
#   a11ymcp-full.apk (build/a11y-mcp-full.apk) — 121개 전체 도구 (Shizuku 포함)
#   a11ymcp-lite.apk (build/a11y-mcp-lite.apk) — 82개 최소 권한 도구 (Shizuku 제외)
adb install -r a11ymcp-lite.apk
```
- `tsnet_jni/`를 NDK/clang(`arm64-v8a`)으로 `libtsnet.so`로 빌드한 뒤 `bash build_apk.sh`를 실행하면 Full/Lite 2종의 서명 APK가 한 번에 생성됩니다.

### GitHub Actions 수동 빌드 · 릴리즈
- **[Release APKs](.github/workflows/release.yml)**: `v*` 태그 푸시 또는 **Actions → Release APKs → Run workflow**로 수동 실행할 수 있습니다.
  - 수동 실행 시 `tag` 입력을 비워 두면 한국 시간(`Asia/Seoul`) 오늘 날짜와 최신 `v*` 태그를 기준으로 태그 번호를 자동 증가(`vYYYY.MM.DD-NN`)해 생성하고, 저장소에 커밋된 `a11ymcp-lite.apk` · `a11ymcp-full.apk`를 첨부해 GitHub Release를 발행합니다.
- **[Build A11yMCP APKs](.github/workflows/build-apk.yml)**: **Actions → Build A11yMCP APKs → Run workflow**로 수동 실행해 `libtsnet.so` 및 Full/Lite APK를 CI에서 직접 빌드·아티팩트 업로드할 수 있습니다. (`create_release` 옵션 체크 시 릴리즈 발행 포함)

---

## 8. 라이선스 및 서드파티 고지

### 프로젝트 라이선스
- **A11yMCP**: **MIT License**

### 서드파티 오픈소스 라이브러리 (Third-Party Licenses)
본 프로젝트는 아래 오픈소스 라이브러리를 포함하거나 사용합니다.

| 구성 요소 | 버전 / 경로 | 라이선스 | 용도 |
| :--- | :--- | :--- | :--- |
| **[Tailscale (`tailscale.com`)](https://github.com/tailscale/tailscale)** | `v1.106.6` ([`tsnet_jni/go.mod`](./tsnet_jni/go.mod)) | BSD-3-Clause | 내장 `tsnet` JNI(`libtsnet.so`), Tailscale / Funnel, ACME HTTPS 인증서 자동 발급 |
| **[Shizuku API (`RikkaApps/Shizuku-API`)](https://github.com/RikkaApps/Shizuku-API)** | [`libs/`](./libs) (`shizuku-api`, `shizuku-provider`, `shizuku-aidl`, `rikka-refine-annotation`) | Apache-2.0 | Full 빌드 전용 가상 디스플레이·권한 확장·접근성 자동 복구 연동 |
| **Go / `golang.org/x/*` / `wireguard-go` / `gvisor`** | [`tsnet_jni/go.mod`](./tsnet_jni/go.mod) | BSD-3-Clause / MIT / Apache-2.0 | `libtsnet.so` 네트워킹·암호화·유저스페이스 WireGuard 스택 |
| **Android SDK (API 34)** | 표준 프레임워크 API | Apache-2.0 | UI · AccessibilityService · ForegroundService (`specialUse`) |

> 참고: 앱 UI/안내에서 링크하는 [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) 및 [Tailscale](https://tailscale.com) 서비스·앱은 각 저작권자의 라이선스 및 이용약관을 따릅니다.
