<div align="center">

<img src="./docs/logo.svg?v=32" width="104" alt="A11yMCP Icon" />

# A11yMCP

**Android Accessibility & Shizuku MCP Server for AI Agents**

[![Release](https://img.shields.io/github/v/release/djjproject/a11ymcp?color=06b6d4)](https://github.com/djjproject/a11ymcp/releases/latest)
[![Tools](https://img.shields.io/badge/MCP%20Tools-124%20Full%20%2F%2085%20Lite-34d399)](./docs/TOOLS.md)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)

**[Web Setup Wizard](https://djjproject.github.io/a11ymcp/)** · **[Latest APK](https://github.com/djjproject/a11ymcp/releases/latest)** · **[AI Agent Guide](./docs/AI_GUIDE.md)** · **[127 Tools Reference](./docs/TOOLS.md)** · **[REST API / Webhook](./docs/API.md)** · **[Routines Guide](./docs/ROUTINES.md)** · **[한국어](./README.md)**

</div>

<p align="center">
  <img src="./docs/hero_banner.jpg?v=34" alt="A11yMCP — On-Device Android MCP Server" width="100%" />
</p>


> **For AI Agents**  
> Share **[docs/AI_GUIDE.md](./docs/AI_GUIDE.md)** as a single link covering pairing, low-latency control (`ui_diff` / `diff_wait_ms`), and system prompt rules. Detailed references: **[docs/TOOLS.md](./docs/TOOLS.md)**, **[docs/API.md](./docs/API.md)**, **[docs/ROUTINES.md](./docs/ROUTINES.md)**.

---

## Core Features

### Control · Display · Safety
- **3 Display Modes & PiP Round-Trip (`Full`)**  
  `Main (Display 0)` · `Virtual (Device Resolution PiP)` · `Desktop (1920×1080 PiP)` automatically toggles focus isolation (ON for Virtual/Desktop, OFF for Main), with a floating **Return to PiP** pill after expanding a PiP app to fullscreen.
- **Dynamic Island Pill & Screen-Off Execution**  
  Collapse PiP into a top-center pill, and run background VD automation without unlocking Display 0.
- **Dynamic Island Edge Lighting & AMOLED Black Overlay**  
  Rotating Gemini 5-color border on Display 0; dismiss AMOLED black immediately by **double-tapping** or **tapping the `✕` pill**.
- **Low-Latency AI Control (`ui_diff` Piggyback & Event-Driven Wait)**  
  Action & app-launch responses (`launch_app`/`open_url` `async=true` and `click_node(return_clipboard=true)` supported, plus `tap`, `set_text`, `swipe`, etc.) include compact `ui_diff` (`diff_max_nodes` cap, `diff_wait_until`/`diff_wait_gone` early exit) after a `40ms` `AccessibilityEvent`-driven settle wait, alongside `a11y_dump` `package_name`/`exclude_systemui` filtering and automatic repeated-pattern routine suggestions in `a11y_ai_traces`.
- **User Guide Overlay (`a11y_guide_user`)**  
  Touch-passthrough pointer and draggable instruction banner for biometrics/CAPTCHA, supporting screen-change auto-completion (`watch_gone`/`watch_text`), slim single-line banner (`compact`), and flicker-free in-place updates (`keep_open`/`action`).
- **Safety Guards**  
  Volume-Down triple-press killswitch, transfer/withdrawal guard (`RiskGuard`), and 26 Korean finance/auth app block preset.

<table>
  <tr>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/01_status_control.png" width="220" alt="Control tab" /><br /><sub>Control (Dashboard)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/02_display_settings.png" width="220" alt="Display tab" /><br /><sub>Display (PiP · Isolation)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/03_safety_guard.png" width="220" alt="Safety tab" /><br /><sub>Safety (Killswitch · Guard)</sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/62_dynamic_island_pill.png" width="220" alt="Dynamic Island Pill" /><br /><sub>Dynamic Island Pill</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/61_edge_lighting_active.png" width="220" alt="Edge Lighting Active" /><br /><sub>Control Edge Lighting</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/59_status_edge_lighting.png" width="220" alt="Overlay Settings" /><br /><sub>Edge · Black · Chime</sub></td>
  </tr>
</table>

### Connection · Auth · Security
- **Common Auth Gate (`OFF` by default)**  
  Blocks new pairing requests with `HTTP 403`; opens permanently via switch or for 5 minutes when issuing an OTP.
- **OAuth 2.0 & One-Time 8-Digit OTP**  
  Supports PKCE S256, Device Flow, and 5-minute single-use OTPs with brute-force exponential backoff.
- **Embedded Tailscale Funnel (`tsnet`)**  
  Switch between public `https://<node>.<tailnet>.ts.net` Funnel and private Tailnet mode directly inside the app.

<table>
  <tr>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/02_auth_pairing.png" width="220" alt="OAuth 2.0" /><br /><sub>Auth (Gate · OAuth 2.0)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/02b_auth_otp.png" width="220" alt="OTP" /><br /><sub>Auth (One-Time OTP)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/03_tailscale_funnel.png" width="220" alt="Tailscale Funnel" /><br /><sub>Tailscale (Funnel · Tailnet)</sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/08_a11ymcp_sessions.png" width="220" alt="Sessions" /><br /><sub>Sessions (Tokens)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/14_logs.png" width="220" alt="Logs" /><br /><sub>Logs (Filter Bar)</sub></td>
    <td align="center" valign="top" width="33%"><img src="./docs/screenshots/04c_webhook_settings.png" width="220" alt="Webhook" /><br /><sub>Notification Webhook</sub></td>
  </tr>
</table>

### Automations · Schedules · Triggers · Backup
- **Standalone Routines (`goja` JS Engine)**  
  Run saved JS routines with zero AI latency and inspect full-screen scripts/logs.
- **Scheduled Tasks · Tab Memory · Drag Reorder**  
  Daily/weekly/interval/one-shot schedules with **Go to target** jumps (Back returns to origin tab), last-tab persistence, and long-press vertical drag-and-drop card reordering across Favorites, Routines, Schedules, and Triggers.
- **Home Assistant-Style Triggers**  
  Combine 12 event sources (`WHEN` OR) × 8 state conditions (`AND IF` AND/OR) × searchable routine target (`THEN DO`).
- **Backup & Restore (`.zip` / `.a11ymcp`)**  
  Export/import routines, schedules, triggers, and script variables together or individually.

<table>
  <tr>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/10_automation_routines.png" width="185" alt="Routines" /><br /><sub>Routines</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/10b_routine_detail.png" width="185" alt="Script Detail" /><br /><sub>Script Detail</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/11_scheduled_tasks.png" width="185" alt="Schedules" /><br /><sub>Schedules</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/11b_schedule_editor.png" width="185" alt="TimePicker" /><br /><sub>TimePicker Editor</sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12_triggers_list.png" width="185" alt="Triggers" /><br /><sub>Triggers</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12b_trigger_editor.png" width="185" alt="Trigger Editor" /><br /><sub>When / And if / Then do</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12c_trigger_sources.png" width="185" alt="12 Sources" /><br /><sub>12 Sources & Regex</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12d_trigger_conditions.png" width="185" alt="8 Conditions" /><br /><sub>8 Conditions</sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/12e_routine_picker.png" width="185" alt="Routine Picker" /><br /><sub>Routine Picker</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/13_automation_backup.png" width="185" alt="Backup" /><br /><sub>`.zip` Backup & Restore</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/04_permissions.png" width="185" alt="Permissions" /><br /><sub>Permissions & Language</sub></td>
    <td align="center" valign="top" width="25%"><img src="./docs/screenshots/16_opensource_licenses.png" width="185" alt="Open Source Licenses" /><br /><sub>Open Source Licenses</sub></td>
  </tr>
</table>

---

## Quick Start (3 Steps)

1. **Grant Permissions**  
   Enable Accessibility, Notification Access, Overlay *(plus Shizuku for Full)* in `Settings → Permissions`.
2. **Start Server & Funnel**  
   Start the MCP server in `Control`, then start embedded Funnel in `Connect → Tailscale`.
3. **Paste Pairing Prompt**  
   Copy the **OAuth Pairing Prompt** or generate an **8-digit OTP** in `Connect → Auth` and send it to your AI client.

---

## Detailed Documentation

- **[127 MCP Tools Reference (`docs/TOOLS.md`)](./docs/TOOLS.md)**  
  AI-ready stacked catalog of all 127 Full / 88 Lite MCP tools
- **[REST API & Notification Webhook (`docs/API.md`)](./docs/API.md)**  
  Endpoint examples and HMAC-signed webhook payload specification

---

## 8. License & Third-Party Notices

### Project License
- **A11yMCP**: **MIT License**

### Third-Party Open Source Libraries
This project bundles or depends on the following open-source components:

| Component | Version / Path | License | Purpose |
| :--- | :--- | :--- | :--- |
| **[Tailscale (`tailscale.com`)](https://github.com/tailscale/tailscale)** | `v1.106.6` ([`tsnet_jni/go.mod`](./tsnet_jni/go.mod)) | BSD-3-Clause | Embedded `tsnet` JNI (`libtsnet.so`), Tailscale / Funnel, automatic ACME HTTPS certificates |
| **[Shizuku API (`RikkaApps/Shizuku-API`)](https://github.com/RikkaApps/Shizuku-API)** | [`libs/`](./libs) (`shizuku-api`, `shizuku-provider`, `shizuku-aidl`, `rikka-refine-annotation`) | Apache-2.0 | Full build only: Virtual Display, extended permissions, and Accessibility auto-restore |
| **Go / `golang.org/x/*` / `wireguard-go` / `gvisor`** | [`tsnet_jni/go.mod`](./tsnet_jni/go.mod) | BSD-3-Clause / MIT / Apache-2.0 | Networking, cryptography, and userspace WireGuard stack inside `libtsnet.so` |
| **Android SDK (API 34)** | Standard framework APIs | Apache-2.0 | UI, `AccessibilityService`, and `specialUse` `ForegroundService` |

> Note: External apps/services linked from the UI or docs (such as [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) and [Tailscale](https://tailscale.com)) are governed by their respective licenses and terms.


## Recent Additions (v2026.12.20-19 ~ v2026.12.20-20)
- **Main-Display Fast Mode (Phone-Use Tool Limit)**: Placed right below the Display selector; when Main Display + Fast Mode are active, only 20 core Phone-Use tools are exposed to MCP for faster AI cold start (local routines unaffected).
- **AI Prompt Copy URL**: Points directly to raw `docs/AI_GUIDE.md`.
- **Observation & Wait Stabilization**: Splash/gateway auto-pass (`wait_settled=true`), opt-in `ProgressBar` clear wait (`wait_loading=true`), own-overlay/background event & `windowMoving` filter, `diagnostics` + `focus` (`MinimalFocus`, password-masked) on `a11y_dump`, standardized screenshot error codes (`secure_window`, `rate_limited`, etc.), and fingerprint-cached `a11y_list_apps`.
- **PiP Permission Guide & Sensitive Action Confirmation**: Picture-in-Picture setup guide with auto-return, plus opt-in bottom-sheet confirmation before sensitive MCP clicks (default OFF, scheduled routines exempt).
- **Built-in Background WebView (`a11y_webview`)**: Fast offscreen DOM reading, JS eval, DOM clicking, and optional popup view without Chrome cold start.

- **v2026.12.20-22**: `android:isAccessibilityTool="true"` (Android 14+ sensitive node visibility), 3-step battery optimization exemption fallback button, Accessibility Settings deep highlight (`:settings:fragment_args_key`), and non-blocking `a11y_result_sheet` overlay (`createWindowContext` + notification fallback).

- **v2026.12.20-23**: Android 13+ Restricted Settings (App Info) 1-tap helper, human-in-the-loop CAPTCHA/OTP handover (`a11y_handover`, included in 20-tool Fast Mode), and 1-tap `[■ Stop]` emergency pause pill on active control overlay.
