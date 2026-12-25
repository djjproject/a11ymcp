# A11yMCP — 121 MCP Tools Reference

> **AI 에이전트용 요약**  
> MCP 엔드포인트: `POST /mcp` (`Authorization: Bearer <token>` 또는 `X-OTP: <8자리>`)  
> **고속 제어 팁 (`include_diff` · `diff_wait_ms`)**: UI 조작 및 앱 실행 도구(`a11y_tap`·`a11y_click_node`·`a11y_set_text`·`a11y_swipe`·`a11y_global_action`·`a11y_scroll_to`·`a11y_launch_app`·`a11y_open_url` 등)는 외부 MCP 호출 시 기본 `include_diff: true`로 동작해 이벤트 기반 안정화 대기(`settle_ms`) 후 **`ui_diff`**(변경 diff 또는 전환된 화면의 전체 compact 트리)를 함께 반환합니다. 액션·앱 실행 직후 별도 `a11y_dump`를 호출하지 말고 `ui_diff`로 바로 다음 단계를 이어가세요. 기본 `diff_interactive_only: true` 및 단축 안정화 대기(일반 `250ms`/앱 실행 `300ms`)로 경량·고속 반환하며, 느린 WebView/네트워크 로딩은 `diff_wait_until`(목표 텍스트 등장 즉시 반환) 또는 `diff_wait_gone`(로딩 문구 소멸 즉시 반환, `diff_wait_ms` 최대 10000ms)으로 조기 종료할 수 있습니다. 정적 텍스트가 필요하면 `diff_interactive_only: false`를 지정하고, 연타 등 생략이 필요하면 `include_diff: false`를 전달하세요(`goja` 루틴·`a11y_batch` 중간 스텝은 기본 `false`).  
> 마지막 제어 도구 호출 시 **`finish: true`** 를 전달하면 화면 락 해제 · 엣지라이팅 종료 · 완료 햅틱/알림음이 한 번에 처리됩니다.  
> **Full**: 129개 전체 · **Lite**: 90개 (Shizuku 불필요)

## UI 조작 · 앱 실행 (26개)
- **`a11y_dump`** (`Lite` · `Full`)  
  현재 화면 UI 트리 덤프 (`format: "compact"`, `diff: true`, `interactive_only: true`, `package_name`/`exclude_systemui` 대상 앱 전용 직렬화, `max_nodes` 상한 절삭, 이벤트 시퀀스 캐시 · 세대형 `node_id` · `stable_key`)
- **`a11y_tap`** (`Lite` · `Full`)  
  지정 좌표 탭 (`include_diff` 기본 `true`로 변경 `ui_diff` 동봉, `return_screenshot` 지원)
- **`a11y_double_tap`** (`Lite` · `Full`)  
  빠른 2회 탭 (더블 탭)
- **`a11y_multi_tap`** (`Lite` · `Full`)  
  같은 좌표 연속 N회 연타 탭 (`count`, `interval_ms`)
- **`a11y_tap_sequence`** (`Lite` · `Full`)  
  여러 좌표 순차 클릭 (`steps: [{x, y, wait_ms?}]`)
- **`a11y_long_press`** (`Lite` · `Full`)  
  지정 좌표 길게 누르기 (롱클릭)
- **`a11y_swipe`** (`Lite` · `Full`)  
  시작~끝 좌표 스와이프
- **`a11y_pinch_zoom`** (`Lite` · `Full`)  
  2손가락 핀치 줌 (확대/축소)
- **`a11y_click_node`** (`Lite` · `Full`)  
  `node_id` · `stable_key`(`@xxxxxxxx`) 또는 텍스트·설명·리소스 ID로 UI 노드 클릭 (`wait_ms` 내장 대기, `fallback_tap` 기본 `true`, `return_clipboard: true` 클릭 직후 클립보드 동시 반환, `include_diff` 기본 `true`, 실패 시 `screen_summary` 동봉)
- **`a11y_set_text`** (`Lite` · `Full`)  
  입력창에 텍스트 입력 (`submit`, `node_id`, `wait_ms` 내장 대기, Android 13+ `ime_fallback`·`append`, `then_click_text`/`then_click_desc`/`then_click_resource_id`/`then_click_node_id` 1액션 입력+클릭 통합, `include_diff`/`diff_wait_until`/`diff_wait_gone` 지원)
- **`a11y_wait_for_node`** (`Lite` · `Full`)  
  접근성 이벤트 기반으로 특정 노드가 화면에 나타나자마자 즉시 감지·반환
- **`a11y_scroll_to`** (`Lite` · `Full`)  
  특정 노드가 보일 때까지 이벤트 기반 안정화 대기로 고속 자동 스크롤 (`include_diff` 지원, 실패 시 `screen_summary` 동봉)
- **`a11y_scroll`** (`Lite` · `Full`)  
  제스처 스와이프 없이 접근성 `ACTION_SCROLL_FORWARD`/`BACKWARD`만 1회 고속 실행 (`direction`, `resource_id`, `node_id`, `stable_key`, `include_diff` 지원, 바텀시트 WebView 안전)
- **`a11y_global_action`** (`Lite` · `Full`)  
  시스템/키 액션 (`back`·`home`·`recents`·`notifications`·`quick_settings`·`lock_screen`·`enter`·`search`·`tab`·`del`, `include_diff` 지원)
- **`a11y_launch_app`** (`Lite` · `Full`)  
  패키지명으로 앱 실행 (`package_name` 또는 `package`/`pkg` 별칭 허용 · 누락 시 `missing_package_name` 에러, `async: true` 웜스타트/직후 `wait_for_node`용 비블로킹 지원 · 무거운 콜드스타트는 `include_diff: false` 권장, `user_id` 선택 가능, 앱 UI의 디스플레이·창 표시 모드(`ON`/`알약`/`버블`/`OFF`) 자동 준수, 이벤트 기반 도착 대기 + `include_diff`/`diff_wait_ms`/`diff_max_nodes` 지원)
- **`a11y_virtual_display_visibility`** (`Full`)  
  사용자 명시 요청 시 가상 디스플레이 PiP 창 표시/최소화 전환 (실행 중인 앱 유지 · 자동 오버라이드 금지)
- **`a11y_virtual_display_close`** (`Full`)  
  가상 디스플레이 닫기 및 종료 (PiP 창·버블·헤드리스 디스플레이 해제)
- **`a11y_set_display_mode`** (`Full`)  
  앱 실행 디스플레이 모드(`virtual` · `desktop` · `main`) 조회·전환
- **`a11y_return_to`** (`Full`)  
  A11yMCP 앱을 전면으로 올리고 지정 탭(`current`·`home`·`automation`·`schedules` 등)으로 이동
- **`a11y_force_stop_app`** (`Full`)  
  앱 강제 종료
- **`a11y_list_apps`** (`Lite` · `Full`)  
  설치된 앱 목록 및 패키지명 검색
- **`a11y_app_usage`** (`Full`)  
  앱 사용 시간 통계 조회
- **`a11y_open_url`** (`Lite` · `Full`)  
  URL 또는 앱 딥링크 열기 (`package_name`/`package` 별칭 허용 · URL 누락 시 `missing_url` 에러, `async: true` 웜스타트/직후 `wait_for_node`용 비블로킹 지원 · 크롬 콜드스타트는 `include_diff: false` + `diff_wait_until` 권장, `wait_package` 이벤트 기반 대기 + `include_diff`/`diff_wait_ms`/`diff_max_nodes` 지원)
- **`a11y_inspect_deeplinks`** (`Full`)  
  현재 액티비티 Intent·딥링크·등록 스킴·최근 START 로그 추출
- **`a11y_share_text`** (`Lite` · `Full`)  
  다른 앱으로 텍스트 공유 인텐트 전송
- **`a11y_screenshot`** (`Lite` · `Full`)  
  현재 화면 스크린샷 캡처 (`grid`, `crop`, `zoom`, `format: jpeg|webp|png`, `quality`, `mask_passwords`, `ocr: true`/`ocr_lang` 영역 OCR 1회 통합, `save_path` 원본 해상도 원자적 저장·MediaStore 스캔, `return_image: false` 이미지 생략, `screenshot_id` 화면 변경 가드 지원; `return_screenshot`은 기본 720px JPEG q=70)

- **`a11y_pixel_color`** (`Lite` · `Full`)  
  현재 활성 디스플레이(가상 디스플레이 또는 Android 11+ 메인 화면)에서 이미지 인코딩/Base64 변환 없이 지정 좌표의 픽셀 색상을 고속 샘플링합니다.  
  파라미터: `points` (`[{x, y}, ...]` 또는 `[[x, y], ...]`, 1회 캡처당 최대 512개), `x`·`y` (단일 좌표 편의 입력), `radius` (`0~10`, 기본 `0`=1×1 정확 픽셀, `1`=3×3 평균 + `min_luma`/`max_luma`).  
  반환: `width`, `height`, `display_id`, `count`, `pixels[]` (`x`, `y`, `hex`, `r`, `g`, `b`, `luma`, `radius>0` 시 `min_luma`/`max_luma`/`samples`).
- **`a11y_guide_user`** (`Lite` · `Full`)  
  캡차·2FA·지문 등 수동 조작 위치(`x`, `y`, `pointer_label`)와 안내 배너(`title`, `message`, `banner_x`, `banner_y`, `banner_position`, `compact` 슬림 배너, 자유 드래그 이동)를 표시 (`watch_gone`/`watch_text` 화면 변화 자동 완료, `keep_open`·`action: update|close` 무깜빡임 인플레이스 갱신, `async: true`/`action: start|status` 비동기 실행·상태 조회, `timeout_sec`)
- **`a11y_release`** (`Lite` · `Full`)  
  현재 클라이언트의 화면 점유(Screen Lease) 즉시 반납
- **`a11y_batch`** (`Lite` · `Full`)  
  최대 50개 UI 제어·대기·조회 액션을 중간 대기 없이 1회 호출로 일괄 실행 (`steps[].tool` 21개 enum 스키마 노출·`a11y_clipboard_get`/`a11y_clipboard_set` 및 `clipboards[]` 수집 지원, 스텝별 `if_text`/`if_desc`/`if_resource_id`/`if_not_*`/`if_wait_ms` 조건 분기 · `optional: true` · `errors_only: true` 결과 압축 · `return_final_tree` + `diff_wait_until`/`diff_wait_gone`/`diff_max_nodes` 지원)
- **`a11y_read_list`** (`Lite` · `Full`)  
  스크롤 가능한 목록을 자동 스크롤·위치 기반 중복 병합하여 수집

## 예약 자동화 작업 (5개)
- **`a11y_schedule_list`** (`Lite` · `Full`)  
  등록된 예약 자동화 작업 목록·다음 실행·최근 상태 조회
- **`a11y_schedule_create`** (`Lite` · `Full`)  
  새 예약 작업 생성 (`batch` 로컬 배치 / `webhook` 외부 AI 트리거)
- **`a11y_schedule_update`** (`Lite` · `Full`)  
  기존 예약 작업 수정 및 알람 재동기화 (`enabled`·시간·스텝 등)
- **`a11y_schedule_delete`** (`Lite` · `Full`)  
  예약 작업 삭제 및 알람 취소
- **`a11y_schedule_run_now`** (`Lite` · `Full`)  
  예약 작업 즉시 1회 테스트 실행 및 결과 반환

## 알림 · 대화상자(HITL) · 클립보드 (10개)
- **`a11y_get_notifications`** (`Lite` · `Full`)  
  상태바 활성 알림 목록 조회
- **`a11y_wait_for_notification`** (`Lite` · `Full`)  
  지정한 패키지·제목·본문 조건의 알림 도착 즉시 대기 (`timeout_ms`)
- **`a11y_notification_click`** (`Lite` · `Full`)  
  수신된 알림의 본문(`contentIntent`)을 즉시 클릭해 해당 화면으로 이동
- **`a11y_notification_trigger_list`** (`Lite` · `Full`)  
  등록된 알림 기반 자동화 트리거 목록 조회
- **`a11y_notification_trigger_save`** (`Lite` · `Full`)  
  특정 알림 도착 시에만 루틴을 실행하는 락 프리 알림 트리거 등록/수정
- **`a11y_notification_trigger_delete`** (`Lite` · `Full`)  
  등록된 알림 트리거 삭제
- **`a11y_trigger_list`** (`Lite` · `Full`)  
  통합 이벤트 트리거 목록 조회 (13종 소스 필터 지원)
- **`a11y_trigger_save`** (`Lite` · `Full`)  
  통합 트리거(알림·앱·화면·전원·배터리·Wi-Fi·BT·Webhook·브로드캐스트·통화·폴더·퀵타일·위치) 및 공통 가드(쿨다운·일1회·시간대·요일·충전·Wi-Fi) 저장
- **`a11y_trigger_delete`** (`Lite` · `Full`)  
  통합 자동화 트리거 삭제
- **`a11y_notification_action`** (`Lite` · `Full`)  
  알림 액션 버튼 클릭 또는 인라인 답장 전송
- **`a11y_cancel_notification`** (`Lite` · `Full`)  
  특정 상태바 알림 지우기
- **`a11y_dialog_confirm`** (`Lite` · `Full`)  
  사용자 확인 팝업 표시 (예/아니오 승인)
- **`a11y_dialog_input`** (`Lite` · `Full`)  
  사용자 텍스트 입력 팝업 표시 (`input_type`: `text`(기본 한 줄) · `multiline` · `number` · `decimal` · `phone` · `password` · `pin` · `email` · `url`, `multiline` · `min_lines` · `max_lines` 지원)
- **`a11y_dialog_choice`** (`Lite` · `Full`)  
  사용자 선택 목록 팝업 표시
- **`a11y_clipboard_get`** (`Lite` · `Full`)  
  클립보드 텍스트 읽기
- **`a11y_clipboard_set`** (`Lite` · `Full`)  
  클립보드 텍스트 쓰기
- **`a11y_toast`** (`Lite` · `Full`)  
  화면 토스트 메시지 표시
- **`a11y_notify`** (`Lite` · `Full`)  
  로컬 상태바 알림 발송

## 기기 제어 · 연결 · 미디어 · 카메라 (22개)
- **`a11y_device_status`** (`Lite` · `Full`)  
  배터리·화면·네트워크 등 기기 상태 + 저장된 루틴 요약(`saved_routines`: `id`, `name`, `tags`) 함께 조회
- **`a11y_wake_screen`** (`Lite` · `Full`)  
  꺼진 화면 깨우기
- **`a11y_set_volume`** (`Lite` · `Full`)  
  볼륨 및 벨소리/진동/무음 모드 제어
- **`a11y_set_brightness`** (`Lite` · `Full`)  
  화면 밝기 및 자동 밝기 제어
- **`a11y_set_screen_timeout`** (`Lite` · `Full`)  
  화면 자동 꺼짐 시간 설정
- **`a11y_power_save`** (`Full`)  
  절전 모드 ON/OFF
- **`a11y_set_rotation`** (`Lite` · `Full`)  
  화면 자동 회전/방향 고정 제어
- **`a11y_flashlight`** (`Lite` · `Full`)  
  후면 손전등(플래시) ON/OFF
- **`a11y_set_connectivity`** (`Full`)  
  Wi-Fi·블루투스·NFC·모바일 데이터·방해금지·비행기 모드 제어
- **`a11y_wifi_info`** (`Lite` · `Full`)  
  현재 Wi-Fi 연결 정보 및 주변 SSID 조회
- **`a11y_wifi_connect`** (`Full`)  
  Wi-Fi 연결·저장 목록 조회·삭제
- **`a11y_bluetooth_devices`** (`Full`)  
  페어링된 블루투스 기기 조회 및 주변 스캔 (`scan: true`)
- **`a11y_bluetooth_action`** (`Full`)  
  블루투스 페어링·해제·연결·연결 해제
- **`a11y_media_control`** (`Lite` · `Full`)  
  미디어 재생/일시정지/다음곡/이전곡 제어
- **`a11y_play_sound`** (`Lite` · `Full`)  
  알림음·벨소리·로컬 오디오 재생
- **`a11y_record_audio`** (`Full`)  
  마이크 음성 녹음 시작/중지
- **`a11y_take_photo`** (`Full`)  
  전면/후면 카메라 사진 촬영
- **`a11y_sensors`** (`Full`)  
  센서 조회 (만보기·조도·근접·가속도 등)
- **`a11y_set_alarm`** (`Lite` · `Full`)  
  시계 알람 설정
- **`a11y_set_timer`** (`Lite` · `Full`)  
  타이머 설정
- **`a11y_vibrate`** (`Lite` · `Full`)  
  지정 시간 진동 울리기
- **`a11y_speak`** (`Lite` · `Full`)  
  TTS 음성으로 텍스트 읽기

## 개인정보 · 통신 · 파일 · 고급 (23개)
- **`a11y_get_location`** (`Full`)  
  현재 GPS/네트워크 위치 좌표 조회
- **`a11y_geocode`** (`Full`)  
  주소 ↔ 위경도 좌표 변환
- **`a11y_search_contacts`** (`Full`)  
  주소록 연락처 검색 (`contact_id`, `raw_contact_id` 포함)
- **`a11y_add_contact`** (`Full`)  
  새 연락처 추가 (`raw_contact_id` 반환)
- **`a11y_update_contact`** (`Full`)  
  기존 연락처 부분 수정 (이름·번호·이메일·메모)
- **`a11y_delete_contact`** (`Full`)  
  연락처 삭제 (`raw_contact_id` / `contact_id`)
- **`a11y_calendar_events`** (`Full`)  
  캘린더 일정 조회 (`timezone`, `device_timezone` 포함)
- **`a11y_calendar_add`** (`Full`)  
  캘린더 일정 추가 (`timezone` 선택 지정 가능)
- **`a11y_calendar_update`** (`Full`)  
  캘린더 일정 부분 수정 (`event_id` 기준, `timezone` 포함)
- **`a11y_calendar_delete`** (`Full`)  
  캘린더 일정 삭제
- **`a11y_get_sms`** (`Full`)  
  수신/발신 SMS · 장문(LMS) · MMS 문자 읽기 (첨부 메타 포함)
- **`a11y_get_mms_attachment`** (`Full`)  
  MMS 첨부파일(이미지·PDF·vCard 등) 읽기 / 저장 (`part_id` 기준)
- **`a11y_send_sms`** (`Full`)  
  SMS 문자 및 MMS(첨부파일 포함) 직접 발송 (`attachments` 파일 경로/`content://` URI 배열, `attachment` 단일 별칭, `subject`, `mms`, `mime_type`, `compress_image` 기본 `true`로 600KB 이하 이미지 자동 압축)
- **`a11y_get_call_log`** (`Full`)  
  최근 통화 기록 조회
- **`a11y_call`** (`Full`)  
  전화 걸기
- **`a11y_end_call`** (`Full`)  
  진행 중인 통화 종료
- **`a11y_file_list`** (`Lite` · `Full`)  
  지정 폴더 파일 목록 조회
- **`a11y_file_read`** (`Lite` · `Full`)  
  텍스트 파일 내용 읽기
- **`a11y_file_write`** (`Lite` · `Full`)  
  텍스트 파일 쓰기/추가
- **`a11y_file_manage`** (`Lite` · `Full`)  
  파일 삭제·이동·복사 및 저장공간 조회
- **`a11y_send_broadcast`** (`Lite` · `Full`)  
  커스텀 브로드캐스트 인텐트 전송
- **`shizuku_exec`** (`Full`)  
  Shizuku(UID 2000) 쉘 명령 실행 (`cmd` 또는 `command` 별칭 허용 · 누락 시 `missing_cmd` 에러)
- **`a11y_shizuku_control`** (`Full`)  
  Shizuku 시작 · 중지 · 상태 확인 (설치된 Shizuku 리시버 자동 감지, `인증` 탭에 저장한 Shizuku Auth Token 전달, 중지 시 Lite 자동 폴백)
- **`a11y_wol`** (`Lite` · `Full`)  
  같은 LAN의 PC/NAS를 깨우는 Wake-on-LAN 매직 패킷(UDP) 전송
- **`a11y_ping`** (`Lite` · `Full`)  
  지정 호스트/IP 도달 여부 및 지연시간(ICMP/TCP RTT) 측정
- **`a11y_http_request`** (`Lite` · `Full`)  
  단말 네트워크(집/회사 LAN 및 외부 URL) HTTP/HTTPS 요청 (루프백 MCP 포트 차단)
- **`a11y_zip`** (`Lite` · `Full`)  
  순수 Java 기반 ZIP 압축 · 해제 · 목록 조회 (Zip Slip / 200MB·2000파일 가드)
- **`a11y_file_info`** (`Lite` · `Full`)  
  파일 존재/크기/MIME/SHA-256 해시 및 최대 4MB Base64 읽기
- **`a11y_app_info`** (`Lite` · `Full`)  
  설치된 앱 버전·타겟 SDK·설치일·부여 권한 상세 조회
- **`a11y_logcat`** (`Full`)  
  Shizuku/WADB 쉘 기반 Android `logcat` 필터링 원격 조회
- **`a11y_generate_qr`** (`Lite` · `Full`)  
  순수 Java 기반 QR 코드 PNG 이미지 생성 (파일 저장 및 Base64 반환)
- **`a11y_local_llm`** (`Lite` · `Full`)  
  온디바이스 로컬 GGUF LLM 추론 및 전체 `a11y_*` 자율 MCP 제어 에이전트 (`llama.cpp`, Vulkan → OpenCL → CPU 단계적 폴백, `action: "generate" | "agent" | "status" | "unload"`, 핵심 15종 + 전체 이름 카탈로그 · `a11y_find_tools` · 온디맨드 화면 수집 · `max_steps` 1~30, 추천 모델 9종 및 비동기 메모리 해제/네이티브 GPU·PSS·RSS 대시보드 지원)
- **`a11y_ocr`** (`Lite` · `Full`)  
  Google Play 서비스 ML Kit v2 온디바이스 OCR (한국어·라틴·일본어·중국어·데바나가리 5개 문자권 지원, 이미지 전송 없이 텍스트와 실제 화면 탭 좌표 `lines[].bounds`/`cx`/`cy` 반환; Play 서비스 불가 시 외부 `tesseract` 폴백)
- **`a11y_media_tags`** (`Lite` · `Full`)  
  사진 EXIF 및 오디오·비디오 ID3/코덱/길이 메타데이터 조회
- **`a11y_record_video`** (`Full`)  
  카메라 동영상 녹화 시작/중지/상태 (`Camera2` + `MediaRecorder`)
- **`a11y_dialog_datetime`** (`Lite` · `Full`)  
  날짜·시간 선택 팝업 표시 및 선택 결과 반환
- **`a11y_dialog_web`** (`Lite` · `Full`)  
  HTML 리포트 또는 웹 URL 인앱 WebView 팝업 표시
- **`a11y_answer_call`** (`Full`)  
  수신 전화 받기 또는 벨소리 즉시 무음 처리
- **`a11y_call_state`** (`Full`)  
  현재 통화 상태(`IDLE`/`RINGING`/`OFFHOOK`) 및 오디오 모드 조회
- **`a11y_audio_route`** (`Full`)  
  스피커폰·마이크 음소거 제어 및 연결된 오디오 출력 기기 조회
- **`a11y_tethering`** (`Full`)  
  Wi-Fi 핫스팟 상태 조회 및 ON/OFF 제어
- **`a11y_data_usage`** (`Full`)  
  모바일·Wi-Fi 데이터 사용량, 통신사, 네트워크 타입(5G/LTE), 신호 세기 조회
- **`a11y_script_api`** (`Lite` · `Full`)  
  `goja` JavaScript 런타임 내장 함수·제약·예제 조회 (`a11ymcp://script-api` 리소스 동일)
- **`a11y_script_run`** (`Lite` · `Full`)  
  내장 `goja` 엔진으로 JS 자동화 스크립트 즉시 실행 (`call()`, `sleep()`, `getVar()`/`setVar()`)
- **`a11y_automation_list`** (`Lite` · `Full`)  
  저장된 단독 실행 자동화 루틴 목록 및 최근 실행 상태 조회
- **`a11y_automation_save`** (`Lite` · `Full`)  
  검증된 JS 자동화 루틴 저장/수정 (AI 없이 단독·바로가기 실행)
- **`a11y_automation_delete`** (`Lite` · `Full`)  
  저장된 자동화 루틴 삭제
- **`a11y_automation_run`** (`Lite` · `Full`)  
  저장된 자동화 루틴 즉시 실행 및 결과/로그 반환
- **`a11y_automation_stop`** (`Lite` · `Full`)  
  실행 중인 스크립트/자동화 루틴 즉시 강제 중지
- **`a11y_ai_traces`** (`Lite` · `Full`)  
  자동 보관된 최근 100개 AI 실행 기록 조회·검색(스텝별 `duration_ms`·`ok` 및 `total_duration_ms`/`slowest_step` 통계 포함) 및 반복 패턴 루틴 자동 제안(`suggest_routines: true`, `min_repeats`, `finish: true` 시 `routine_suggestion` 자동 첨부)·자동 생성 `goja` JS 코드 반환 (`trace_id`, `query`, `package_name`, `limit`, `offset`, `include_steps`, `include_code`)


### `a11y_webview` (Full & Lite · 고속 모드 26종 포함)
- 내장 백그라운드 WebView에서 비로그인 웹페이지 로드(`open`), 텍스트/링크 재조회(`text`), DOM 클릭(`click`: `selector` 또는 `text`), JS 실행(`eval`: `script`), 팝업 크게 보기(`show_popup`), 종료(`close`)를 수행합니다.

### 주요 도구 신규 옵션 (v2026.12.20-19 ~ 20)
- `a11y_launch_app` / `a11y_open_url`: `wait_settled` (boolean, 기본 `true` — 스플래시 통과 대기), `wait_loading` (boolean, 기본 `false` — `ProgressBar` 소멸 대기)
- `a11y_click_node`: `wait_loading` (boolean, 기본 `false`), 민감 액션 사전 승인 ON 시 `user_declined` 반환 가능
- `a11y_dump`: 이상 시 `diagnostics`, 포커스 입력창 존재 시 `focus` (`password` 마스킹) 자동 포함
- `a11y_screenshot`: 실패 시 `secure_window` / `rate_limited` / `invalid_display` / `no_accessibility_access` / `invalid_window` / `timeout` 표준 코드 반환
- `a11y_list_apps`: 핑거프린트 캐시 적용(`cached`, `fingerprint` 반환)

### `a11y_result_sheet` (Full & Lite)
- 다른 앱 위에 제목·부제·스크롤 가능한 본문(최대 높이 제한)·우측 상단 `✕` 닫기 버튼이 포함된 비블로킹 하단 결과 시트를 띄웁니다 (`title`, `body`, `subtitle`, `copy_text`, `auto_dismiss_ms`, `dismiss`). 오버레이 권한이 없거나 그리기 실패 시 자동으로 알림(`fallback_notified: true`)으로 폴백합니다.

### `a11y_handover` (Full & Lite · 고속 모드 26종 포함)
- 캡차·인증번호·로그인 화면에서 비블로킹 상단 배너를 띄워 사용자에게 직접 조작을 맡기고, 사용자가 `[완료 (AI 이어하기)]`를 누르면 `{"ok":true,"status":"resumed"}`(및 선택적 `ui_diff`)를 반환합니다 (`reason`, `timeout_sec`, `include_diff`).

### 고속 모드 (`v2026.12.21-09 ~ 10`)
- 메인(`main`)·가상(`virtual`)·데스크탑(`desktop`) 모든 디스플레이 모드에서 활성화되며, 핵심 26개 도구만 필수 파라미터 위주의 초경량 스키마로 노출합니다(`a11y_dialog_*`, `a11y_handover`, `a11y_guide_user`, `a11y_return_to`, `a11y_set_tool_mode` 포함).
- `a11y_dump` / `ui_diff`는 `1005:C "매장명 | 배달팁 0원"` 초압축 포맷(`exclude_systemui=true`, `max_nodes=60`)으로 반환하며, `interactive_only=true`에서도 클릭 가능한 카드 내부의 비클릭 하위 `TextView` 텍스트(최대 6개·120자)를 자동 병합합니다.
- 전체 도구가 필요하면 AI가 `a11y_set_tool_mode(mode="default")` 호출 후 `tools/list`를 재조회하고, 끝나면 `mode="fast"`로 복귀할 수 있습니다.
