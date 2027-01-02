<div align="center">

<img src="./docs/logo.svg?v=32" width="104" alt="A11yMCP Icon" />

# A11yMCP

**Android Accessibility & Shizuku MCP Server for AI Agents**

[![Release](https://badgen.net/github/release/djjproject/a11ymcp?label=Release&color=06b6d4)](https://github.com/djjproject/a11ymcp/releases/latest)
[![Tools](https://badgen.net/badge/MCP%20Tools/130%20Full%20%7C%2090%20Lite/34d399)](./docs/TOOLS.md)
[![License](https://badgen.net/badge/License/MIT/blue)](./LICENSE)

<p>
  <strong>🌐 Language:</strong> &nbsp;
  <strong><img src="./docs/flags/us.png" width="18" height="13" alt="EN" /> English</strong> &nbsp;|&nbsp;
  <a href="./README.ko.md"><strong><img src="./docs/flags/kr.png" width="18" height="13" alt="KO" /> 한국어</strong></a>
</p>

**[Web Setup Wizard](https://djjproject.github.io/a11ymcp/en/)** · **[Routine Store](https://djjproject.github.io/a11ymcp-routines/?lang=en)** · **[Latest APK](https://github.com/djjproject/a11ymcp/releases/latest)** · **[AI Agent Guide](./docs/AI_GUIDE.md)** · **[130 Tools Reference](./docs/TOOLS.md)** · **[REST API / Webhook](./docs/API.md)** · **[Routines Guide](./docs/ROUTINES.md)**

</div>

<p align="center">
  <img src="./docs/hero_banner.jpg?v=34" alt="A11yMCP — On-Device Android MCP Server" width="100%" />
</p>


> **For AI Agents**  
> Share **[docs/AI_GUIDE.md](./docs/AI_GUIDE.md)** as a single link covering pairing, low-latency control (`ui_diff` / `diff_wait_ms`), and system prompt rules. Detailed references: **[docs/TOOLS.md](./docs/TOOLS.md)**, **[docs/API.md](./docs/API.md)**, **[docs/ROUTINES.md](./docs/ROUTINES.md)**.

---

## Demo Video

<p align="center">
  <a href="https://youtu.be/IF-ovnbi1Gk">
    <img src="https://img.youtube.com/vi/IF-ovnbi1Gk/hqdefault.jpg" alt="Naver MyPet Auto-Feeding Demo" width="480" />
  </a><br />
  <a href="https://youtu.be/IF-ovnbi1Gk"><b>▶ Naver MyPet Auto-Feeding</b></a>
</p>

---

## Core Features

### Control · Display · Safety
- **3 Display Modes & 4-Way Window Display (`Full`)**  
  `Main (Display 0)` · `Virtual (Device Resolution PiP)` · `Desktop (1920×1080 PiP)` automatically toggles focus isolation, with 4-way VD window modes (**`ON (PiP) / Pill / Neon Bubble / OFF (Headless)`**) and a clean floating **Return to PiP** pill (tap to return, drag to move, long-press to hide).
- **Dynamic Island Pill · Glass Neon Bubble & Screen-Off Execution**  
  Collapse PiP into a top-center pill or command-reactive circular neon bubble, and run background VD automation without unlocking Display 0.
- **Dynamic Island Edge Lighting · AMOLED Black & 3 Stereo Chimes**  
  Rotating Gemini 5-color border on Display 0 (with 1-tap `[■ Stop]`), AMOLED black overlay, and 3 synthesized stereo completion chimes (**Glass / Velvet / Pulse**) with matched haptics.
- **Fast Mode & Ultra-Low-Latency AI Control**  
  Works across Main, Virtual, and Desktop displays with a 26-tool ultra-slim schema, `1005:C "Store | Free delivery"` compact lines (auto-aggregating non-clickable card text), piggybacked `ui_diff`, and autonomous Fast↔Full mode switching via `a11y_set_tool_mode`.
- **3-Way User Interaction (`a11y_dialog_*` · `a11y_handover` · `a11y_guide_user`)**  
  In-place overlay choice/confirm/input dialogs without switching apps, non-blocking CAPTCHA/OTP handover banner, and touch-passthrough pointer with multiline guide banner (`watch_gone`/`watch_text` auto-finish).
- **Remote-Safe Unattended Self-Update (`a11y_self_update`) & Unified Voice/Local LLM Agent**  
  Update remote headless devices safely via `a11y_self_update` (APK ZIP/DEX & signing certificate verification + atomic detached Shizuku `pm install -r` + automatic `McpAccessibilityService`/`McpBridgeService` recovery), and control the phone hands-free with the unified Text/Vision Local LLM Agent and always-on offline `whisper.cpp` voice overlay.
- **Safety Guards & Screen Lease Toggle**  
  Volume-Down triple-press killswitch, **3 MCP Security Guards** (`RiskGuard`, sensitive action confirmation sheet, and app screenshot block) with an **Apply to routines** toggle (default: bypass for local/scheduled routines), 26 Korean finance/auth app block preset, **Screen Lease (`Lock` / `Allow`)** toggle under `Control/Status → Display`, and Full-only **Shizuku ON/OFF glass widgets (2×1 & 1×1)**.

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
- **On-Device OCR (ML Kit v2) & Local GGUF LLM / Autonomous MCP Agent (`llama.cpp` Vulkan + OpenCL + CPU)**  
  Extract 5-script text (Korean/Latin/Japanese/Chinese/Devanagari) and exact screen tap coordinates via `a11y_ocr(from_screen=true)` without spending vision tokens. Download from 9 curated GGUF presets (Hammer 2.1 1.5B/3B, mcp-dispatch Qwen3 1.7B, Qwen 3 1.7B/4B, Qwen 2.5 1.5B, EXAONE 3.5 2.4B, Gemma 4 E2B/E4B, or custom `.gguf`) in **`Settings → Local LLM`** with **Vulkan → OpenCL → CPU** staged fallback, native GPU/PSS/RSS memory dashboard, non-blocking async model switch/unload, instant-cancel downloads, an autonomous on-device agent controlling all registered `a11y_*` MCP tools (`a11y_local_llm(action="agent")` with a 2-tier tool catalog, on-demand screen capture, `a11y_find_tools`, 1–30 max steps, and log clear), plus **MCP Streamable HTTP (`2025-03-26`, `Mcp-Session-Id`, `GET/DELETE /mcp`, and `Last-Event-ID` SSE replay)**.
- **Scheduled Tasks · Tab Memory · Drag Reorder**  
  Daily/weekly/interval/one-shot schedules with **Go to target** jumps (Back returns to origin tab), last-tab persistence, and long-press vertical drag-and-drop card reordering across Favorites, Routines, Schedules, and Triggers.
- **Home Assistant-Style Triggers**  
  Combine 12 event sources (`WHEN` OR) × 8 state conditions (`AND IF` AND/OR) × searchable routine target (`THEN DO`).
- **Backup & Restore (`.zip` / `.a11ymcp`) & Routine Store (`Automations → Store`)**  
  Export/import routines, schedules, triggers, and script variables together or individually, and browse, preview code in fullscreen, SHA-256-verified install/update, rate, comment, manage your own routines (category edit/delete), or share HTTPS deep links with dynamic OG thumbnails via the GitHub-backed **Routine Store** (`djjproject/a11ymcp-routines`).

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

- **[137 MCP Tools Reference (`docs/TOOLS.md`)](./docs/TOOLS.md)**  
  AI-ready stacked catalog of all 137 Full / 96 Lite MCP tools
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
| **[Shizuku API (`RikkaApps/Shizuku-API`)](https://github.com/RikkaApps/Shizuku-API)** & **[HiddenApiRefinePlugin](https://github.com/RikkaApps/HiddenApiRefinePlugin)** | [`libs/`](./libs) (`shizuku-api`, `shizuku-provider`, `shizuku-aidl`, `rikka-refine-annotation`) | MIT | Full build only: Virtual Display, extended permissions, and Accessibility auto-restore |
| **[llama.cpp (`ggml-org/llama.cpp`)](https://github.com/ggml-org/llama.cpp)** | [`llama_jni/`](./llama_jni) (`libllama_jni.so`) | MIT | On-device GGUF LLM inference (Vulkan → OpenCL → CPU staged fallback) |
| **Google Play Services ML Kit Text Recognition v2** | [`libs/`](./libs) (`play-services-mlkit-text-recognition-*`, `vision-common 17.3.0`, `common 18.11.0`) | Apache-2.0 / Google APIs ToS | 5-script on-device OCR (Korean/Latin/Japanese/Chinese/Devanagari) |
| **AndroidX · Play Services Core · Firebase Components / Datatransport** | [`libs/`](./libs) (`core 1.2.0`, `exifinterface 1.0.0`, `lifecycle 2.0.0`, `play-services-base 18.5.0`, `firebase-components/encoders`, `transport-runtime/cct`, `javax.inject`) | Apache-2.0 / Google APIs ToS | Android compatibility utilities and ML Kit runtime dependencies |
| **Go / `golang.org/x/*` / `wireguard-go` / `gVisor` / `goja` / `coder/websocket`** | [`tsnet_jni/go.mod`](./tsnet_jni/go.mod) | BSD-3-Clause / MIT / Apache-2.0 / ISC | Networking, cryptography, userspace WireGuard, and TCP/IP stack inside `libtsnet.so` |
| **Android SDK (API 34) & Material Symbols** | Standard framework APIs | Apache-2.0 | UI, `AccessibilityService`, `specialUse` `ForegroundService`, and vector icons |
| **[webadb.js](https://github.com/webadb/webadb.js)** · **[Tailwind CSS](https://github.com/tailwindlabs/tailwindcss)** (`3.4.17`) · **[Pretendard](https://github.com/orioncactus/pretendard)** (`1.3.9`) | [`docs/index.html`](./docs/index.html) | MIT / SIL OFL 1.1 | Browser-based WebUSB one-click installer & setup page |

> Note: External apps/services linked or installed from the UI or web installer (such as [Shizuku (`v13.7.0-thedjchi`, Apache-2.0)](https://github.com/thedjchi/Shizuku/releases/tag/v13.7.0-thedjchi) and [Tailscale](https://tailscale.com)) are governed by their respective licenses and terms.
