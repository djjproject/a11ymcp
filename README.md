<div align="center">

<img src="./docs/logo.svg?v=32" width="104" alt="A11yMCP Icon" />

# A11yMCP

**안드로이드 스마트폰을 AI 에이전트와 연결하는 MCP 서버 앱**

[![Release](https://img.shields.io/github/v/release/djjproject/a11ymcp?color=06b6d4)](https://github.com/djjproject/a11ymcp/releases/latest)
[![Tools](https://img.shields.io/badge/MCP%20Tools-124%20Full%20%2F%2085%20Lite-34d399)](./docs/TOOLS.md)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)

**[웹 설치 · 연동 마법사](https://djjproject.github.io/a11ymcp/)** · **[최신 APK](https://github.com/djjproject/a11ymcp/releases/latest)** · **[AI 에이전트 통합 가이드](./docs/AI_GUIDE.md)** · **[127개 도구 명세](./docs/TOOLS.md)** · **[REST API / Webhook](./docs/API.md)** · **[루틴 제작 가이드](./docs/ROUTINES.md)** · **[English](./README.en.md)**

</div>

<p align="center">
  <img src="./docs/hero_banner.jpg?v=34" alt="A11yMCP — On-Device Android MCP Server" width="100%" />
</p>


> **AI 에이전트 안내**  
> AI에게 전달할 단일 통합 가이드(연결·고속 제어 규칙·프롬프트)는 **[docs/AI_GUIDE.md](./docs/AI_GUIDE.md)** 를 참고하세요. 세부 문서는 **[docs/TOOLS.md](./docs/TOOLS.md)**(127개 도구), **[docs/API.md](./docs/API.md)**(HTTP/Webhook), **[docs/ROUTINES.md](./docs/ROUTINES.md)**(`goja` JS 루틴 제작·변환)로 분리되어 있습니다.

---

## 핵심 기능 요약

### 제어 · 디스플레이 · 안전
- **3가지 디스플레이 모드 & PiP 왕복 (`Full`)**  
  `자체 (Display 0)` · `가상 (기기 해상도 PiP)` · `데스크탑 (1920×1080 PiP)` 전환 시 포커스 격리가 자동 조절(가상/데스크탑 ON · 자체 OFF)되며, PiP 전체화면 이동 후 떠 있는 **`PiP로`** 플로팅 버튼으로 다시 PiP로 보낼 수 있습니다.
- **Dynamic Island 알약 & 화면 꺼짐/잠금 시 실행**  
  PiP를 상단 알약으로 접어두고, 메인 화면 잠금을 풀지 않은 채 백그라운드에서 앱을 조작합니다.
- **다이나믹 아일랜드 엣지라이팅 & AMOLED 올블랙**  
  `Display 0` 제어 중 Gemini 5색 회전 테두리를 표시하며, 올블랙은 **더블탭 / 하단 `✕` 필 탭**으로 즉시 해제합니다.
- **고속 AI 제어 파이프라인 (`ui_diff` 동봉 & 이벤트 기반 대기)**  
  탭·클릭·입력·스와이프·앱 실행(`a11y_launch_app`/`a11y_open_url` `async=true` 및 `a11y_click_node(return_clipboard=true)` 지원) 응답에 안정화 직후의 `ui_diff`(`diff_max_nodes` 상한·`diff_wait_until`/`diff_wait_gone` 조기 종료)를 바로 동봉해 별도 `a11y_dump` 왕복 턴을 없애고, `a11y_dump`의 `package_name`/`exclude_systemui` 필터와 `a11y_ai_traces` 반복 패턴 루틴 자동 제안으로 지연과 왕복을 최소화합니다.
- **유저 가이드 오버레이 (`a11y_guide_user`)**  
  지문 인증·캡차 등 수동 개입 구간에 터치 통과 포인터와 드래그 가능한 안내 배너를 띄웁니다. 화면 변화 자동 완료(`watch_gone`/`watch_text`), 한 줄 슬림 배너(`compact`), 깜빡임 없는 인플레이스 갱신(`keep_open`·`action`)을 지원합니다.
- **안전 가드**  
  볼륨 다운 3연타 킬스위치, 송금·이체 차단(`RiskGuard`), 한국 금융·인증 앱 26종 차단 프리셋을 제공합니다.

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
- **예약 작업 · 탭 기억 · 드래그 순서 변경**  
  디지털 시계 `TimePicker`로 매일/매주/간격/1회 주기를 설정하고 **대상 바로가기** 후 뒤로가기로 원래 탭에 복귀합니다. 마지막 조회 탭을 기억하며, 즐겨찾기·루틴·예약작업·트리거 카드를 길게 눌러 위아래 순서를 바꿀 수 있습니다.
- **Home Assistant 스타일 통합 트리거**  
  12종 이벤트 소스(`WHEN` OR) × 8종 조건(`AND IF` AND/OR) × 검색형 대상 루틴 선택(`THEN DO`)을 지원합니다.
- **백업 · 복구 (`.zip`) & 공유 (`.a11ymcp`)**  
  루틴·예약·트리거·변수를 일괄 백업/복구(병합·덮어쓰기)하거나 항목별로 공유합니다.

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
- **[127개 MCP 도구 목록 (`docs/TOOLS.md`)](./docs/TOOLS.md)**  
  AI가 바로 읽고 호출할 수 있는 전체 도구 카탈로그 (Full 127개 / Lite 88개)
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
| **[Shizuku API (`RikkaApps/Shizuku-API`)](https://github.com/RikkaApps/Shizuku-API)** | [`libs/`](./libs) (`shizuku-api`, `shizuku-provider`, `shizuku-aidl`, `rikka-refine-annotation`) | Apache-2.0 | Full 빌드 전용 가상 디스플레이·권한 확장·접근성 자동 복구 연동 |
| **Go / `golang.org/x/*` / `wireguard-go` / `gvisor`** | [`tsnet_jni/go.mod`](./tsnet_jni/go.mod) | BSD-3-Clause / MIT / Apache-2.0 | `libtsnet.so` 네트워킹·암호화·유저스페이스 WireGuard 스택 |
| **Android SDK (API 34)** | 표준 프레임워크 API | Apache-2.0 | UI · AccessibilityService · ForegroundService (`specialUse`) |

> 참고: 앱 UI/안내에서 링크하는 [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) 및 [Tailscale](https://tailscale.com) 서비스·앱은 각 저작권자의 라이선스 및 이용약관을 따릅니다.


## 최근 추가 기능 (v2026.12.20-19 ~ v2026.12.20-20)
- **자체 디스플레이 고속 실행 (폰유즈 도구 제한)**: 디스플레이 선택 하단에서 **자체 디스플레이 + 고속 모드**를 켜면 폰유즈 필수 도구 20개만 MCP에 노출해 AI 최초 응답 지연을 크게 줄입니다. (로컬 예약 루틴은 영향 없음)
- **AI 연결 프롬프트 가이드 URL**: `docs/AI_GUIDE.md` raw 링크를 직접 연결합니다.
- **관측·대기 안정화 엔진**: 스플래시 자동 통과(`wait_settled=true`), `ProgressBar` 소멸 대기(`wait_loading=true`), 자체 오버레이/창 이동(`windowMoving`) 노이즈 필터, 덤프 `diagnostics`·`focus` 요약(`password` 마스킹), 스크린샷 표준 에러 코드(`secure_window`, `rate_limited` 등), 설치 앱 목록 핑거프린트 캐시.
- **PiP 권한 온보딩 가이드 & 민감 액션 사전 승인 시트**: 접근성/오버레이/알림 권한 설정 시 PiP 안내 창 표시 및 자동 복귀, 송금·결제 등 민감 버튼 클릭 전 선택형 승인 바텀시트(기본 OFF, MCP 제어 전용).
- **내장 백그라운드 WebView (`a11y_webview`)**: 크롬 콜드스타트 없이 비로그인 웹페이지 텍스트 추출·JS 평가·DOM 클릭·팝업 보기 지원.

- **v2026.12.20-22**: `android:isAccessibilityTool="true"` (Android 14+ 민감 노드 가시성 확보), 배터리 최적화 제외 3단계 폴백 + 상태 버튼, 접근성 설정 직행 하이라이트(`:settings:fragment_args_key`), 비블로킹 작업 결과 바텀시트(`a11y_result_sheet`, `createWindowContext` + 알림 자동 폴백).

- **v2026.12.20-23**: Android 13+ 제한된 설정 허용(앱 정보) 1탭 버튼 + PiP 안내 보강, 캡차·인증번호 사용자 인계/이어하기(`a11y_handover`, 폰유즈 고속 모드 20개 포함), 제어 중 상단 `[■ 중지]` 1탭 긴급 정지 버튼.
