<div align="center">

<img src="./docs/logo.svg?v=32" width="104" alt="A11yMCP Icon" />

# A11yMCP

**안드로이드 스마트폰을 AI 에이전트와 연결하는 MCP 서버 앱**

[![Release](https://badgen.net/github/release/djjproject/a11ymcp?label=Release&color=06b6d4)](https://github.com/djjproject/a11ymcp/releases/latest)
[![Tools](https://badgen.net/badge/MCP%20Tools/130%20Full%20%7C%2090%20Lite/34d399)](./docs/TOOLS.md)
[![License](https://badgen.net/badge/License/MIT/blue)](./LICENSE)

<p>
  <strong>🌐 언어:</strong> &nbsp;
  <a href="./README.md"><strong><img src="./docs/flags/us.png" width="18" height="13" alt="EN" /> English</strong></a> &nbsp;|&nbsp;
  <strong><img src="./docs/flags/kr.png" width="18" height="13" alt="KO" /> 한국어</strong>
</p>

**[웹 설치 · 연동 마법사](https://djjproject.github.io/a11ymcp/)** · **[루틴 스토어](https://djjproject.github.io/a11ymcp-routines/)** · **[최신 APK](https://github.com/djjproject/a11ymcp/releases/latest)** · **[AI 에이전트 통합 가이드](./docs/AI_GUIDE.md)** · **[130개 도구 명세](./docs/TOOLS.md)** · **[REST API / Webhook](./docs/API.md)** · **[루틴 제작 가이드](./docs/ROUTINES.md)**

</div>

<p align="center">
  <img src="./docs/hero_banner.jpg?v=34" alt="A11yMCP — On-Device Android MCP Server" width="100%" />
</p>


> **AI 에이전트 안내**  
> AI에게 전달할 단일 통합 가이드(연결·고속 제어 규칙·프롬프트)는 **[docs/AI_GUIDE.md](./docs/AI_GUIDE.md)** 를 참고하세요. 세부 문서는 **[docs/TOOLS.md](./docs/TOOLS.md)**(130개 도구), **[docs/API.md](./docs/API.md)**(HTTP/Webhook), **[docs/ROUTINES.md](./docs/ROUTINES.md)**(`goja` JS 루틴 제작·변환)로 분리되어 있습니다.

---

## 동작 영상

<p align="center">
  <a href="https://youtu.be/IF-ovnbi1Gk">
    <img src="https://img.youtube.com/vi/IF-ovnbi1Gk/hqdefault.jpg" alt="네이버 마이펫 밥주기 동작 샘플" width="480" />
  </a><br />
  <a href="https://youtu.be/IF-ovnbi1Gk"><b>▶ 네이버 마이펫 밥주기</b></a>
</p>

---

## 핵심 기능 요약

### 제어 · 디스플레이 · 안전
- **3가지 디스플레이 모드 & 4단 창 표시 (`Full`)**  
  `자체 (Display 0)` · `가상 (기기 해상도 PiP)` · `데스크탑 (1920×1080 PiP)` 전환 시 포커스 격리가 자동 조절되며, 가상 디스플레이 창은 **`ON(PiP) / 알약 / 원형 버블 / OFF(헤드리스)`** 4단으로 전환할 수 있습니다. PiP 전체화면 이동 후에는 단일 **`PiP로`** 플로팅 버튼(탭: PiP로 복귀 · 드래그: 이동 · 길게 누르기: 숨김)으로 바로 되돌릴 수 있습니다.
- **Dynamic Island 알약 · 글래스 네온 버블 & 화면 꺼짐/잠금 시 실행**  
  PiP를 상단 알약이나 커맨드 반응형 원형 네온 버블로 접어두고, 메인 화면 잠금을 풀지 않은 채 백그라운드에서 앱을 조작합니다.
- **다이나믹 아일랜드 엣지라이팅 · AMOLED 올블랙 & 완료음 3종**  
  `Display 0` 제어 중 Gemini 5색 회전 테두리(1탭 `[■ 중지]` 긴급 정지)와 AMOLED 올블랙 오버레이를 제공하며, 작업 완료 시 **글래스 · 벨벳 · 펄스** 3종 스테레오 완료음(알림 볼륨)과 햅틱을 선택해 미리듣기할 수 있습니다.
- **고속 모드 (`Fast Mode`) & 초고속 AI 제어 파이프라인**  
  자체·가상·데스크탑 모든 디스플레이 모드에서 동작하는 **고속 모드(핵심 26개 초경량 스키마)**를 지원하며, `1005:C "매장명 | 배달팁 0원"` 형태의 초압축 출력(클릭 가능한 카드 하위 텍스트 자동 병합), 액션 응답 `ui_diff` 동봉, 고속↔전체 모드 자율 전환(`a11y_set_tool_mode`)으로 턴 수와 토큰을 최소화합니다.
- **사용자 인터랙션 3종 (`a11y_dialog_*` · `a11y_handover` · `a11y_guide_user`)**  
  현재 앱 위 오버레이 선택/입력 팝업(`a11y_dialog_*`), 캡차·OTP 직접 조작 인계(`a11y_handover`), 터치 통과 포인터와 멀티라인 안내 배너(`a11y_guide_user`, `watch_gone`/`watch_text` 자동 완료)를 상황별로 구분해 제공합니다.
- **원격 무인 자동 업데이트 (`a11y_self_update`) & 통합 음성·로컬 LLM 에이전트**  
  원격 기기에서도 `a11y_self_update`로 APK 무결성·서명 인증서를 사전 검증한 뒤 Shizuku 분리 스크립트로 원자적 교체(`pm install -r`) 및 접근성·MCP 서버를 자동 복구합니다. 텍스트/비전 통합 에이전트 탭과 온디바이스 `whisper.cpp` 상시 음성 오버레이로 핸즈프리 제어도 지원합니다.
- **안전 가드 & 화면 리스 제어**  
  볼륨 다운 3연타 킬스위치, **MCP 보안 보호 3종**(위험 액션 가드 `RiskGuard` · 민감 액션 사전 승인 시트 · 앱 화면 캡처 방지)과 **`루틴에서도 위 설정 따르기`** 토글(기본: 루틴 자동 통과), 한국 금융·인증 앱 26종 차단 프리셋, `제어/상태 → 디스플레이`의 **화면 리스 (`잠금` / `허용`)** 토글, 그리고 Full 전용 **Shizuku ON/OFF 글래스 위젯(2×1 · 1×1)** 을 제공합니다.

<table>
  <tr>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/01_status_control.png" width="220" alt="제어 탭" /><br /><sub>제어 (상태 · 디스플레이)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/02_display_settings.png" width="220" alt="디스플레이 설정" /><br /><sub>디스플레이 (PiP · 격리)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/03_safety_guard.png" width="220" alt="안전 가드" /><br /><sub>안전 (킬스위치 · 가드)</sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/62_dynamic_island_pill.png" width="220" alt="다이나믹 아일랜드 알약" /><br /><sub>다이나믹 아일랜드 알약</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/61_edge_lighting_active.png" width="220" alt="엣지라이팅 동작" /><br /><sub>제어 중 엣지라이팅</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/59_status_edge_lighting.png" width="220" alt="화면 오버레이 설정" /><br /><sub>엣지라이팅 · 올블랙 설정</sub></td>
  </tr>
</table>

### 연결 · 인증 · 보안
- **공통 인증 게이트 (`OFF` 기본)**  
  평상시 신규 인증을 `HTTP 403`으로 차단하고, 상단 스위치나 1회용 OTP 발급 시 5분간만 엽니다.
- **OAuth 2.0 & 1회용 8자리 OTP**  
  PKCE S256 · Device Flow와 5분 유효 OTP를 모두 지원하며, 5회 실패 시 지수 백오프로 잠깁니다.
- **내장 Tailscale Funnel (`tsnet`)**  
  별도 앱 설치 없이 `https://<node>.<tailnet>.ts.net` 외부 공개 및 Tailnet 내부망 모드를 전환합니다.

<table>
  <tr>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/02_auth_pairing.png" width="220" alt="OAuth 2.0 인증" /><br /><sub>인증 (공통 게이트 · OAuth)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/02b_auth_otp.png" width="220" alt="OTP 페어링" /><br /><sub>인증 (1회용 OTP)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/03_tailscale_funnel.png" width="220" alt="Tailscale Funnel" /><br /><sub>Tailscale (Funnel · Tailnet)</sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/08_a11ymcp_sessions.png" width="220" alt="세션 목록" /><br /><sub>세션목록 (토큰 관리)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/14_logs.png" width="220" alt="요청 로그" /><br /><sub>로그 (전체 · 서버 · 예약 · 트리거)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/04c_webhook_settings.png" width="220" alt="알림 Webhook" /><br /><sub>알림 Webhook (실시간 Push)</sub></td>
  </tr>
</table>

### 자동화 · 예약 · 트리거 · 백업
- **단독 실행 루틴 (`goja` JS 엔진)**  
  AI 호출 없이 저장된 루틴을 즉시 실행하고 전체화면 로그/스크립트 뷰어로 확인합니다.
- **온디바이스 OCR (ML Kit v2) & 로컬 LLM · 자율 MCP 에이전트 (`llama.cpp` Vulkan + OpenCL + CPU)**  
  `a11y_ocr(from_screen=true)`로 5개 문자권(한·영·일·중·힌디) 텍스트와 실제 화면 탭 좌표를 이미지 토큰 없이 추출합니다. **`[설정 → 로컬 LLM]`**에서 MCP/툴 호출·한국어 특화 추천 GGUF 모델 9종(Hammer 2.1 1.5B/3B, mcp-dispatch Qwen3 1.7B, Qwen 3 1.7B/4B, Qwen 2.5 1.5B, EXAONE 3.5 2.4B, Gemma 4 E2B/E4B 등)을 내려받아 **Vulkan → OpenCL → CPU** 단계적 폴백으로 오프라인 추론하며, 네이티브 GPU/PSS/RSS 모델 메모리 대시보드·비동기 모델 전환/해제·즉시 취소 다운로드·**등록된 전체 `a11y_*` MCP 툴을 제어하는 로컬 AI 에이전트(`a11y_local_llm(action="agent")`, 2단계 툴 카탈로그·온디맨드 화면 수집·`a11y_find_tools`·실행 횟수 1~30·로그 지우기)** 및 **MCP Streamable HTTP (`2025-03-26`, `Mcp-Session-Id`, `GET/DELETE /mcp`, `Last-Event-ID` SSE 재전송)**을 지원합니다.
- **예약 작업 · 탭 기억 · 드래그 순서 변경**  
  디지털 시계 `TimePicker`로 매일/매주/간격/1회 주기를 설정하고 **대상 바로가기** 후 뒤로가기로 원래 탭에 복귀합니다. 마지막 조회 탭을 기억하며, 즐겨찾기·루틴·예약작업·트리거 카드를 길게 눌러 위아래 순서를 바꿀 수 있습니다.
- **Home Assistant 스타일 통합 트리거**  
  12종 이벤트 소스(`WHEN` OR) × 8종 조건(`AND IF` AND/OR) × 검색형 대상 루틴 선택(`THEN DO`)을 지원합니다.
- **백업 · 복구 (`.zip`) & 공유 (`.a11ymcp`) & 루틴 스토어 (`자동화 → 스토어`)**  
  루틴·예약·트리거·변수를 일괄 백업/복구(병합·덮어쓰기)하거나 항목별로 공유하며, GitHub 기반 **루틴 스토어**(`djjproject/a11ymcp-routines`)에서 8종 카테고리별 검색·전체화면 코드 미리보기·SHA-256 검증 설치/업데이트·원클릭 GitHub OAuth 로그인(별점·댓글·루틴 공유·작성자 본인 카테고리 수정/삭제)·HTTPS 딥링크 공유(동적 OG 썸네일)를 지원합니다.

<table>
  <tr>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/10_automation_routines.png" width="185" alt="루틴 목록" /><br /><sub>루틴 목록</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/10b_routine_detail.png" width="185" alt="루틴 상세" /><br /><sub>스크립트 상세</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/11_scheduled_tasks.png" width="185" alt="예약 목록" /><br /><sub>예약작업 목록</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/11b_schedule_editor.png" width="185" alt="예약 편집" /><br /><sub>예약 편집 (시계)</sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12_triggers_list.png" width="185" alt="트리거 목록" /><br /><sub>트리거 목록</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12b_trigger_editor.png" width="185" alt="트리거 편집" /><br /><sub>언제 / 조건 / 실행</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12c_trigger_sources.png" width="185" alt="12종 소스" /><br /><sub>12종 소스 & 정규식</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12d_trigger_conditions.png" width="185" alt="8종 조건" /><br /><sub>8종 추가 조건</sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12e_routine_picker.png" width="185" alt="루틴 선택기" /><br /><sub>검색형 루틴 선택</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/13_automation_backup.png" width="185" alt="백업 복구" /><br /><sub>`.zip` 백업 · 복구</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/04_permissions.png" width="185" alt="권한 설정" /><br /><sub>권한 · 언어 설정</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/16_opensource_licenses.png" width="185" alt="오픈소스 라이선스" /><br /><sub>오픈소스 라이선스</sub></td>
  </tr>
</table>

---

## 빠른 시작 (3단계)

1. **권한 허용**  
   `설정 → 권한·정책`에서 접근성 · 알림 접근 · 오버레이 *(Full은 Shizuku 포함)* 를 허용합니다.
2. **서버 & Funnel 시작**  
   `제어/상태`에서 서버를 켜고, `연결 → Tailscale`에서 내장 Funnel을 시작합니다.
3. **AI에 연결 프롬프트 붙여넣기**  
   `연결 → 인증`에서 **AI용 OAuth 페어링 프롬프트 복사** 또는 **8자리 OTP 생성**을 눌러 채팅창에 전달합니다.

---

## 상세 문서 (분리)

- **[AI 에이전트 통합 가이드 (`docs/AI_GUIDE.md`)](./docs/AI_GUIDE.md)**  
  AI에 링크 1개로 전달하는 연결·고속 제어(`ui_diff`·`diff_wait_ms`·`a11y_batch`)·안전 규칙 및 복사용 프롬프트
- **[137개 MCP 도구 목록 (`docs/TOOLS.md`)](./docs/TOOLS.md)**  
  AI가 바로 읽고 호출할 수 있는 전체 도구 카탈로그 (Full 137개 / Lite 96개)
- **[REST API & 알림 Webhook (`docs/API.md`)](./docs/API.md)**  
  `/api/*` 엔드포인트 JSON 예시 및 HMAC 서명 Webhook 페이로드

---

## 8. 라이선스 및 서드파티 고지

### 프로젝트 라이선스
- **A11yMCP**: **MIT License**

### 서드파티 오픈소스 라이브러리 (Third-Party Licenses)
본 프로젝트는 아래 오픈소스 라이브러리를 포함하거나 사용합니다.

| 구성 요소 | 버전 / 경로 | 라이선스 | 용도 |
| :--- | :--- | :--- | :--- |
| **[Tailscale (`tailscale.com`)](https://github.com/tailscale/tailscale)** | `v1.106.6` ([`tsnet_jni/go.mod`](./tsnet_jni/go.mod)) | BSD-3-Clause | 내장 `tsnet` JNI(`libtsnet.so`), Tailscale / Funnel, ACME HTTPS 인증서 자동 발급 |
| **[Shizuku API (`RikkaApps/Shizuku-API`)](https://github.com/RikkaApps/Shizuku-API)** & **[HiddenApiRefinePlugin](https://github.com/RikkaApps/HiddenApiRefinePlugin)** | [`libs/`](./libs) (`shizuku-api`, `shizuku-provider`, `shizuku-aidl`, `rikka-refine-annotation`) | MIT | Full 빌드 전용 가상 디스플레이·권한 확장·접근성 자동 복구 연동 |
| **[llama.cpp (`ggml-org/llama.cpp`)](https://github.com/ggml-org/llama.cpp)** | [`llama_jni/`](./llama_jni) (`libllama_jni.so`) | MIT | 온디바이스 GGUF LLM 추론 (Vulkan → OpenCL → CPU 단계적 폴백) |
| **Google Play Services ML Kit Text Recognition v2** | [`libs/`](./libs) (`play-services-mlkit-text-recognition-*`, `vision-common 17.3.0`, `common 18.11.0`) | Apache-2.0 / Google APIs ToS | 5개 문자권(한·영·일·중·힌디) 온디바이스 OCR |
| **AndroidX · Play Services Core · Firebase Components / Datatransport** | [`libs/`](./libs) (`core 1.2.0`, `exifinterface 1.0.0`, `lifecycle 2.0.0`, `play-services-base 18.5.0`, `firebase-components/encoders`, `transport-runtime/cct`, `javax.inject`) | Apache-2.0 / Google APIs ToS | 안드로이드 호환성 유틸리티 및 ML Kit 런타임 의존성 |
| **Go / `golang.org/x/*` / `wireguard-go` / `gVisor` / `goja` / `coder/websocket`** | [`tsnet_jni/go.mod`](./tsnet_jni/go.mod) | BSD-3-Clause / MIT / Apache-2.0 / ISC | `libtsnet.so` 네트워킹·암호화·유저스페이스 WireGuard·TCP/IP 스택 |
| **Android SDK (API 34) & Material Symbols** | 표준 프레임워크 API | Apache-2.0 | UI · AccessibilityService · ForegroundService (`specialUse`) · 벡터 아이콘 |
| **[webadb.js](https://github.com/webadb/webadb.js)** · **[Tailwind CSS](https://github.com/tailwindlabs/tailwindcss)** (`3.4.17`) · **[Pretendard](https://github.com/orioncactus/pretendard)** (`1.3.9`) | [`docs/index.html`](./docs/index.html) | MIT / SIL OFL 1.1 | 브라우저 기반 WebUSB 원클릭 설치·세팅 웹페이지 |

> 참고: 앱 UI/웹 설치기에서 링크·설치하는 [Shizuku (`v13.7.0-thedjchi`, Apache-2.0)](https://github.com/thedjchi/Shizuku/releases/tag/v13.7.0-thedjchi) 및 [Tailscale](https://tailscale.com) 서비스·앱은 각 저작권자의 라이선스 및 이용약관을 따릅니다.
