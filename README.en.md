<p align="center">
  <a href="./README.md"><img src="https://img.shields.io/badge/🇰🇷%20한국어-5F6368?style=for-the-badge" alt="한국어" /></a>
  <a href="./README.en.md"><img src="https://img.shields.io/badge/🇺🇸%20English-1A73E8?style=for-the-badge" alt="English" /></a>
</p>

<p align="center">
  <img src="./docs/hero_banner.jpg" alt="A11yMCP — On-Device Android MCP Server" width="100%" />
</p>

# A11yMCP

> **On-Device Android MCP Server** powered by `AccessibilityService` · `NotificationListenerService` · Shizuku Virtual Display (PiP)

<p align="center">
  <a href="https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-lite.apk"><img src="https://img.shields.io/badge/Download-A11yMCP%20Lite%20APK%20(Recommended)-2E7D32?style=for-the-badge&logo=android&logoColor=white" alt="Download A11yMCP Lite APK" /></a>
  <a href="https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-full.apk"><img src="https://img.shields.io/badge/Download-A11yMCP%20Full%20APK-1A73E8?style=for-the-badge&logo=android&logoColor=white" alt="Download A11yMCP Full APK" /></a>
  <a href="https://github.com/djjproject/a11ymcp/releases/latest"><img src="https://img.shields.io/badge/GitHub-Latest%20Release-24292F?style=for-the-badge&logo=github&logoColor=white" alt="Latest Release" /></a>
  <a href="https://djjproject.github.io/a11ymcp"><img src="https://img.shields.io/badge/Docs-Project%20Page-F57C00?style=for-the-badge&logo=githubpages&logoColor=white" alt="Project Page" /></a>
</p>

- **⭐ Recommended install: [One-click setup via Connect USB Device](https://djjproject.github.io/a11ymcp/#installer)** — connect your phone over USB from desktop Chrome/Edge and it installs **A11yMCP Full + Shizuku together**. (No adb or PC software needed)
- **A11yMCP Lite (Recommended · 82 tools · No Shizuku required)**: [Download `a11ymcp-lite.apk`](https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-lite.apk)
- **A11yMCP Full (All 121 tools · Shizuku Virtual Display PiP included)**: [Download `a11ymcp-full.apk`](https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-full.apk)
  - Recommended Shizuku for Full: [Shizuku-Next `v14.0.43-next` (Download `shizuku-next.apk`)](https://github.com/rushiranpise/Shizuku-Next/releases/download/v14.0.43-next/shizuku-next.apk)

Control your Android device safely from external AI agents via a local HTTP/MCP server (default `127.0.0.1:8765`) and built-in **Tailscale Funnel (`tsnet`)**.\
Protected by **TOTP + One-Time Pairing OTP + Bearer Sessions (24h / Unlimited)** and **per-tool ON/OFF toggles**.

| Feature | **A11yMCP Lite** *(Recommended)* | **A11yMCP (Full)** |
| :--- | :--- | :--- |
| APK File | `a11ymcp-lite.apk` | `a11ymcp-full.apk` |
| Package Name | `com.djjproject.a11ymcplite` | `com.djjproject.a11ymcp` |
| Tool Count | **82 tools** (Accessibility, Network, QR & Dialogs) | **All 121 tools** (Shizuku & Extended Permissions) |
| Shizuku / Virtual Display | Not required (Main display only) | Supported (PiP · Bubble · Focus/IME Isolation) |
| Highlights | Minimal permissions to avoid Play Protect warnings | Full device control + background virtual screen |

> Because the package names are separate, **Full and Lite can be installed side-by-side on the same device**. Both default to port `8765`. To run both servers at once, choose a different port such as `8766` in one app.

---

## Table of Contents
0. [Demo Video](#0-demo-video)
1. [Authentication & Security](#1-authentication--security)
2. [All 121 MCP Tools](#2-all-121-mcp-tools)
3. [Virtual Display PiP & Focus Isolation](#3-virtual-display-pip--focus-isolation)
4. [Setup Guide (Step by Step)](#4-setup-guide-step-by-step)
5. [Connecting MCP Clients](#5-connecting-mcp-clients)
6. [Meta Muse & Pickle Integration Guide](#6-meta-muse--pickle-integration-guide)
7. [On-Device Build (Termux)](#7-on-device-build-termux)
8. [License & Third-Party Notices](#8-license--third-party-notices)

---

## 0. Demo Video

<p align="center">
  <a href="https://youtu.be/IF-ovnbi1Gk">
    <img src="https://img.youtube.com/vi/IF-ovnbi1Gk/hqdefault.jpg" alt="Naver MyPet Auto-Feeding Demo" width="480" />
  </a><br />
  <a href="https://youtu.be/IF-ovnbi1Gk"><b>▶ Naver MyPet Auto-Feeding</b></a>
</p>

---

## 1. Authentication & Security

- **New Auth Request ON/OFF Gate (`OFF` by default)**: New `/auth/pair`, `X-OTP`, and OAuth approval (`/authorize`, `/verify`) requests are blocked with **`HTTP 403`** by default. *(Existing valid Bearer/OAuth sessions remain unaffected.)* Tapping **Generate One-Time Pairing OTP (5m)** automatically opens a **5-minute pairing window** (closed immediately on first use or expiration), and you can toggle always-ON/OFF anytime in `Auth(OTP)` while monitoring live status in the app status card and `/health`.
- **One-Time Pairing OTP**: Generate a 5-minute 8-digit numeric pairing code in `Auth(OTP)` or `Auth(OAuth)` (invalidated immediately upon first use, closing the temporary auth window).
- **Brute-Force Protection**: **5 consecutive failed OTP attempts trigger an exponential backoff lockout (30s → 60s → … up to 15m)** (`HTTP 429 Too Many Requests`). Generating a new one-time OTP unlocks immediately. *(Existing valid sessions remain unaffected.)*
- **OAuth 2.0 (PKCE S256 & Device Flow)**: Supports `/.well-known/oauth-protected-resource`, `/.well-known/oauth-authorization-server`, `POST /register` (DCR with client deduplication, auto-pruning, and clear-all action), `GET/POST /authorize` (PKCE S256 required), `POST /token` (Refresh rotation with 60s grace), `POST /oauth/device` & `GET/POST /verify`. Scopes are separated into `phone:read` (read-only) and `phone:control` (full control), with selectable TTL presets (`1h/30d`, `24h/90d` default, `15m/7d`) in the `Auth(OAuth)` tab.
- **Bearer Session Tokens (24h / Unlimited)**: Issued via `POST /auth/pair` (256-bit token). Revoke individual or all OTP/OAuth sessions in the `Sessions` tab.
- **Per-Tool ON/OFF Toggles**: Toggle individual tools or categories under `Permissions` → **`MCP Tool ON/OFF Settings`**. Disabled tools are hidden from `tools/list` and blocked at invocation.
- **App Screen Capture Protection (`OFF` by default)**: Toggle `FLAG_SECURE` and Android Recents preview hiding (`setRecentsScreenshotEnabled(false)`) under `Status & Control` → `Safety Guard · Security · Alerts` to protect OTPs and tokens when needed.

---

## 2. All 121 MCP Tools

### UI Automation & App Launch (26)

| Tool | Description | Lite |
| :--- | :--- | :---: |
| `a11y_dump` | Dump current screen UI hierarchy (`format: "compact"`, `diff: true`, generation `node_id`, invisible char strip) | O |
| `a11y_tap` | Tap at screen coordinates | O |
| `a11y_double_tap` | Quick double tap at coordinates | O |
| `a11y_multi_tap` | Rapidly tap same coordinates N times (`count`, `interval_ms`) | O |
| `a11y_tap_sequence` | Tap multiple coordinates sequentially (`steps: [{x, y, wait_ms?}]`) | O |
| `a11y_long_press` | Long press at coordinates | O |
| `a11y_swipe` | Swipe from start to end coordinates | O |
| `a11y_pinch_zoom` | Two-finger pinch zoom (in/out) | O |
| `a11y_click_node` | Click a UI node by text, content-desc, or resource ID | O |
| `a11y_set_text` | Set text in an input field (supports `submit`, `node_id`, Android 13+ `ime_fallback` & `append`) | O |
| `a11y_wait_for_node` | Wait until a matching UI node appears | O |
| `a11y_scroll_to` | Auto-scroll until a matching UI node is visible | O |
| `a11y_global_action` | System/key actions (`back`, `home`, `recents`, `notifications`, `quick_settings`, `lock_screen`, `enter`, `search`, `tab`, `del`) | O |
| `a11y_launch_app` | Launch an app by package name (optional `show_window` to show/hide Virtual Display) | O |
| `a11y_virtual_display_visibility` | Show or hide the Virtual Display PiP window without stopping apps | Full |
| `a11y_virtual_display_close` | Close and destroy the active Virtual Display (PiP window, bubble, headless display) | Full |
| `a11y_set_display_mode` | Get or switch app launch display mode (`virtual`, `desktop`, `main`) | Full |
| `a11y_return_to` | Bring A11yMCP to the foreground and optionally navigate to a tab (`current`, `home`, `automation`, `schedules`, etc.) | Full · Lite |
| `a11y_force_stop_app` | Force-stop a running app | Full |
| `a11y_list_apps` | Search installed apps and package names | O |
| `a11y_app_usage` | Query app usage time statistics | Full |
| `a11y_open_url` | Open a URL or app deep link | O |
| `a11y_inspect_deeplinks` | Inspect current activity Intent, deep links, schemes, and recent START logs | Full |
| `a11y_share_text` | Send share-text intent to another app | O |
| `a11y_screenshot` | Capture current display screenshot (`grid`, `crop`, `zoom`, `screenshot_id` stale guard) | O |
| `a11y_release` | Release this client's active screen lease immediately | O |
| `a11y_batch` | Execute up to 20 UI/wait/query steps in a single call (`return_final_tree` supported) | O |
| `a11y_read_list` | Automatically scroll and collect deduplicated merged list items | O |

### Scheduled Automation Tasks (5)

| Tool | Description | Lite |
| :--- | :--- | :---: |
| `a11y_schedule_list` | List all registered scheduled tasks with next/last run times and status | O |
| `a11y_schedule_create` | Create a new scheduled task (`batch` local steps or `webhook` AI trigger) | O |
| `a11y_schedule_update` | Update an existing scheduled task and reschedule its alarm | O |
| `a11y_schedule_delete` | Delete a scheduled task and cancel its alarm | O |
| `a11y_schedule_run_now` | Trigger a scheduled task immediately once for testing | O |

### Notifications, HITL Dialogs & Clipboard (10)

| Tool | Description | Lite |
| :--- | :--- | :---: |
| `a11y_get_notifications` | List active status bar notifications | O |
| `a11y_wait_for_notification` | Wait immediately for a notification matching package/title/text (`timeout_ms`) | O |
| `a11y_notification_click` | Directly invoke the notification body (`contentIntent`) to open its target screen | O |
| `a11y_notification_trigger_list` | List registered notification-driven automation triggers | O |
| `a11y_notification_trigger_save` | Register or update a lock-free trigger that runs a routine on matching notification | O |
| `a11y_notification_trigger_delete` | Delete a registered notification trigger by ID | O |
| `a11y_trigger_list` | List unified event-driven triggers across all 12 trigger sources | O |
| `a11y_trigger_save` | Save/update unified triggers (notification, app, screen, power, battery, Wi-Fi, Bluetooth, Webhook, broadcast, call, folder watch, Quick Tile) with common guards | O |
| `a11y_trigger_delete` | Delete a unified automation trigger by ID | O |
| `a11y_notification_action` | Click notification action button or send inline reply | O |
| `a11y_cancel_notification` | Dismiss a specific notification | O |
| `a11y_dialog_confirm` | Show on-screen Yes/No confirmation popup (HITL) | O |
| `a11y_dialog_input` | Show on-screen text input popup | O |
| `a11y_dialog_choice` | Show on-screen option picker popup | O |
| `a11y_clipboard_get` | Read clipboard text | O |
| `a11y_clipboard_set` | Write clipboard text | O |
| `a11y_toast` | Show a toast message on screen | O |
| `a11y_notify` | Post a local status bar notification | O |

### Device Control, Connectivity, Media & Camera (22)

| Tool | Description | Lite |
| :--- | :--- | :---: |
| `a11y_device_status` | Query battery, screen, network, and device status | O |
| `a11y_wake_screen` | Wake up the screen | O |
| `a11y_set_volume` | Control volume and ringer/vibrate/silent mode | O |
| `a11y_set_brightness` | Control screen brightness and auto-brightness | O |
| `a11y_set_screen_timeout` | Configure screen-off timeout | O |
| `a11y_power_save` | Toggle battery saver mode | Full |
| `a11y_set_rotation` | Control auto-rotate / screen orientation | O |
| `a11y_flashlight` | Toggle rear flashlight | O |
| `a11y_set_connectivity` | Control Wi-Fi, Bluetooth, NFC, mobile data, DND, airplane mode | Full |
| `a11y_wifi_info` | Get current Wi-Fi info and scan nearby SSIDs | O |
| `a11y_wifi_connect` | Connect to Wi-Fi, list saved networks, or forget | Full |
| `a11y_bluetooth_devices` | List paired Bluetooth devices and scan (`scan: true`) | Full |
| `a11y_bluetooth_action` | Pair, unpair, connect, or disconnect Bluetooth devices | Full |
| `a11y_media_control` | Play/pause/next/previous media control | O |
| `a11y_play_sound` | Play notification, ringtone, or local audio | O |
| `a11y_record_audio` | Start/stop microphone audio recording | Full |
| `a11y_take_photo` | Capture front/rear camera photo | Full |
| `a11y_sensors` | Read hardware sensors (steps, light, proximity, accelerometer, etc.) | Full |
| `a11y_set_alarm` | Set a clock alarm | O |
| `a11y_set_timer` | Set a countdown timer | O |
| `a11y_vibrate` | Vibrate for a specified duration | O |
| `a11y_speak` | Speak text via TTS | O |

### Personal Data, Messaging, Files & Advanced (23)

| Tool | Description | Lite |
| :--- | :--- | :---: |
| `a11y_get_location` | Get current GPS/network location coordinates | Full |
| `a11y_geocode` | Convert between address and GPS coordinates | Full |
| `a11y_search_contacts` | Search contacts (returns `contact_id`, `raw_contact_id`) | Full |
| `a11y_add_contact` | Add a new contact (returns `raw_contact_id`) | Full |
| `a11y_update_contact` | Partially update a contact (name, phone, email, note) | Full |
| `a11y_delete_contact` | Delete a contact (`raw_contact_id` / `contact_id`) | Full |
| `a11y_calendar_events` | Query calendar events (includes `timezone`, `device_timezone`) | Full |
| `a11y_calendar_add` | Create a calendar event (optional `timezone`) | Full |
| `a11y_calendar_update` | Partially update a calendar event by `event_id` (including `timezone`) | Full |
| `a11y_calendar_delete` | Delete a calendar event | Full |
| `a11y_get_sms` | Read recent SMS, LMS, and MMS messages (with attachment metadata) | Full |
| `a11y_get_mms_attachment` | Fetch MMS attachments (images as MCP image content, or save files) | Full |
| `a11y_send_sms` | Send an SMS message | Full |
| `a11y_get_call_log` | Read recent call log history | Full |
| `a11y_call` | Place a phone call | Full |
| `a11y_end_call` | End an active phone call | Full |
| `a11y_file_list` | List files in a directory | O |
| `a11y_file_read` | Read text file contents | O |
| `a11y_file_write` | Write or append text to a file | O |
| `a11y_file_manage` | Delete, move, copy files and check storage space | O |
| `a11y_send_broadcast` | Send a custom broadcast Intent | O |
| `shizuku_exec` | Execute a shell command via Shizuku (UID 2000) | Full |
| `a11y_shizuku_control` | Start, stop, or check Shizuku status (auto-detects START/STOP receivers, sends Shizuku Auth Token saved in `Auth` tab, Lite fallback when stopped) | Full |
| `a11y_wol` | Send a Wake-on-LAN UDP magic packet to wake a LAN host | O |
| `a11y_ping` | Check host/IP reachability and round-trip latency (ICMP/TCP) | O |
| `a11y_http_request` | Perform HTTP/HTTPS requests over device network (blocks self loopback MCP port) | O |
| `a11y_zip` | List, compress, or extract ZIP archives (Zip Slip & 200MB/2000-file limits) | O |
| `a11y_file_info` | Get file size, MIME type, SHA-256 digest, and Base64 content (up to 4MB) | O |
| `a11y_app_info` | Inspect installed package version, target SDK, timestamps, and granted permissions | O |
| `a11y_logcat` | Read filtered Android `logcat` output via Shizuku/WADB | Full |
| `a11y_generate_qr` | Generate QR code PNG images in pure Java (file and/or Base64) | O |
| `a11y_ocr` | Conditional on-device OCR (returns `ocr_model_not_installed` if no model is installed) | O |
| `a11y_media_tags` | Read image EXIF and audio/video ID3/codec/duration tags | O |
| `a11y_record_video` | Start/stop/check short MP4 video recording (`Camera2` + `MediaRecorder`) | Full |
| `a11y_dialog_datetime` | Show a date/time picker popup and return the selected value | O |
| `a11y_dialog_web` | Display an HTML report or web URL in an in-app `WebView` dialog | O |
| `a11y_answer_call` | Answer an incoming ringing call or silence the ringer | Full |
| `a11y_call_state` | Query current call state (`IDLE`/`RINGING`/`OFFHOOK`) and audio mode | Full |
| `a11y_audio_route` | Toggle speakerphone/mic mute and inspect output audio devices | Full |
| `a11y_tethering` | Check or toggle Wi-Fi hotspot state | Full |
| `a11y_data_usage` | Query mobile/Wi-Fi data usage, carrier, network type (5G/LTE), and signal level | Full |
| `a11y_script_api` | Return `goja` JS runtime API signatures, blocked recursive tools, and examples (`a11ymcp://script-api`) | O |
| `a11y_script_run` | Execute JS automation script in embedded `goja` runtime (`call()`, `sleep()`, `getVar()`, `setVar()`) | O |
| `a11y_automation_list` | List saved standalone JS automation routines and last run status | O |
| `a11y_automation_save` | Save or update a reusable JS automation routine for standalone/shortcut execution | O |
| `a11y_automation_delete` | Delete a saved automation routine | O |
| `a11y_automation_run` | Run a saved automation routine immediately via `ScriptRunner` | O |
| `a11y_automation_stop` | Immediately interrupt and stop the currently running script/routine | O |

- **Backup & Restore (`.zip`), Single-item Share (`.a11ymcp`) & Reset All**: Back up or restore (merge/overwrite) all routines, scheduled tasks, notification triggers, and script variables as a `.zip` in `Automate → Backup`, or wipe them all with **Reset all automations**. Share/import individual routines, scheduled tasks (schedule config only), or notification triggers (trigger config only) via the card `⋮` menu, `Import`, clipboard JSON, or `ACTION_VIEW` `.a11ymcp` files, and jump directly from a scheduled task to its linked routine with **Go to target**.
- **Unlimited Script Execution & Boot Auto-Restore**: Scripts/routines default to unlimited execution (`timeout_sec = 0`), with a full-screen log/script viewer (line-wrapping enabled for logs). If the MCP server or Tailscale Funnel was running prior to reboot, it automatically restarts on `BOOT_COMPLETED`.

---

## 3. Virtual Display PiP & Focus Isolation

- **Display Modes (`Full` only)**: Choose between `Main Display`, `Virtual Display (Device Resolution PiP)`, and `Desktop Display (1920x1080 PiP)` in the app UI. All UI MCP tools run strictly on the selected display. **If Shizuku is unavailable or unpermitted, Full automatically falls back to Main Display (Lite fallback mode)** and resumes Virtual/Desktop display once Shizuku reconnects.
- **Virtual Display Window Visibility (`ON` by default) & Close**: Toggle between the full PiP popup and minimized **Dynamic Island pill** mode anytime from `Status & Control` or via MCP (`a11y_virtual_display_visibility`, or `show_window` on `a11y_launch_app`/`a11y_open_url`) without stopping apps. (When `OFF`, a top-center Gemini-glow pill displays the current step and target app — tap it anytime to expand the PiP window.) When VD mode is selected and Shizuku/WADB is unavailable or VD creation fails, A11yMCP blocks silent Display 0 fallback and returns `virtual_display_unavailable`. Call `a11y_virtual_display_close` to close and destroy the Virtual Display.
- **Virtual Focus Isolation (`ON` by default)**: Uses `VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED` + `IWindowManager.setDontMoveToTop`/`setCanStealTopFocus` so background automation never steals focus or keyboard input from your main screen.
- **Running While Screen Off / Locked (Main Display vs Virtual Display)**:
  - **Main Display (Display 0, Lite / Full)**:
    - If screen lock is set to **None**, calling `a11y_wake_screen` wakes the screen for immediate automation. (On Full + Shizuku, `KEYCODE_WAKEUP(224)` is used first so Samsung One UI wakes reliably even from Deep Doze.)
    - If screen lock is **Swipe**, call `a11y_wake_screen(dismiss_keyguard: true)` to wake the screen and dismiss the non-secure keyguard (`wm dismiss-keyguard` / upward swipe) in one step, and optionally lock again via `a11y_global_action(action="lock_screen")`.
    - When **PIN / Pattern / Password / Biometrics** is enabled, Android security prevents apps or Shizuku from bypassing the keyguard on Display 0. For unattended Main Display devices, set screen lock to **None** or **Swipe**.
  - **Virtual Display (Full only, `Run While Screen Off / Locked` ON)**:
    - Even with PIN/password lock enabled, **Run While Screen Off / Locked** is `ON` by default in Full builds (toggleable in `Status & Control`). It uses `FLAG_PRIVATE | FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED` + headless `ImageReader` surface + `PARTIAL_WAKE_LOCK` (with Doze whitelist) to wake only the virtual display to `STATE_ON` **without unlocking the main screen**, allowing `a11y_dump` and `a11y_click_node` to run normally.
- **24/7 Background Stability**: `McpBridgeService` runs as a `specialUse` foreground service (avoiding Android 15+ `dataSync` 6-hour timeouts), holds `PARTIAL_WAKE_LOCK` + `WifiLock` while Funnel is active, automatically restores Tailscale Funnel on `START_STICKY` restarts, and runs a 60-second watchdog for silent disconnects. (For unattended phones, also set `A11yMCP` battery to **Unrestricted** and disable Wi-Fi power saving.)
- **Virtual Display Backend & Drift Recovery (`Full`)**: Choose **Virtual Display Backend** (`auto` default: Android 14+ VDM first with Legacy fallback, `legacy`, or `vdm` forced) and toggle **Display 0 Drift Auto-Recovery** (`ON` by default, 3-second `VdDriftWatchdog` moves drifted VD apps back from Display 0) under the `Display` card.
- **Auto-Mute During Virtual Control (`Full`)**: Enable **Auto-Mute During Virtual Control** (`OFF` by default) in the `Display` card to mute only the active VD app via per-app `PLAY_AUDIO` AppOp without affecting system media volume, automatically restoring prior audio state on app switch, VD close, or crash recovery.
- **Floating Dynamic Island Pill & Black-Frame Filter (`Full`)**: Tap `—` on the PiP overlay to collapse into a 216×36dp rotating Gemini-glow pill (showing current step & target app, flashing 3× on completion); tap again to restore size and position. Transient black frames under 400ms during activity transitions are covered by the last good frame.
- **Completion Cue & `finish: true` (`Full` / `Lite`)**: Pass `finish: true` on the final MCP tool call to release the screen lease, stop edge lighting, flash the Dynamic Island pill 3×, and trigger the completion haptic/chime (`Screen Overlay` card toggle, ON by default) in one step.
- **WebView/Compose, Launch Wait, & Korea Sensitive Preset (`Full` / `Lite`)**: Transparent Compose `AndroidView` wrappers are passed through during dumps/taps, `a11y_set_text(ime_fallback=true)` reports `commit_mode` even when `offset == -1`, `a11y_launch_app`/`a11y_open_url` support `wait_package`/`timeout_ms`, **Block 26 Korean Finance/Auth Apps** preset is available in `Permissions`, swipe keyguard uses `requestDismissKeyguard` (returning `credential_required` on PIN/biometric locks), and `Tailscale` includes a **Reset Tailscale Node** button with System→Public→DoH DNS fallback.
- **Control Edge Lighting & Android 16 Live Updates (`Full` / `Lite`)**: When controlling the full-screen `Main Display (Display 0)`, a Google AI-style rotating multi-color edge glow and a bottom **`A11yMCP 제어 중`** pill appear around the screen outline (automatically excluded on Virtual Display, fades out after 5s idle or on `lock_screen`, toggleable in `Status & Control`). Active/paused states also update the ongoing notification and promote to an **Android 16 (API 36+) Live Updates status-bar chip** when supported.
- **Keep Awake on MCP Activity**: Automatically resets the screen timeout whenever MCP requests arrive.

<table>
  <tr>
    <td align="center">
      <img src="./docs/screenshots/09_pip_naver.png" width="240" alt="Virtual Display PiP running Chrome" /><br />
      <sub>Virtual Display PiP Example (Chrome)</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/61_edge_lighting_active.png" width="240" alt="Control Edge Lighting active on Main Display" /><br />
      <sub>Control Edge Lighting Active (Chrome · Naver)</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/59_status_edge_lighting.png" width="240" alt="Virtual execution and Edge Lighting settings" /><br />
      <sub>Virtual Execution & Control Edge Lighting (`Status & Control`)</sub>
    </td>
  </tr>
</table>

---

## 4. Setup Guide (Step by Step)

### Step 1) Install APK & Enable Permissions (`Permissions` Tab)

1. Install [`a11ymcp-lite.apk`](https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-lite.apk) *(recommended)* or [`a11ymcp-full.apk`](https://github.com/djjproject/a11ymcp/releases/latest/download/a11ymcp-full.apk) and open the app.
2. In the **`Permissions`** tab, enable:
   - **Accessibility Settings** → Turn ON `A11yMCP Accessibility` *(On Full + Shizuku, if the OS revokes or unbinds accessibility, it is automatically re-enabled/rebound on app resume, 60s watchdog, and UI tool calls)*
   - **Notification Access** → Turn ON `A11yMCP Notifications`
   - *(Full only)* **Display over other apps (PiP)** · **Request Shizuku Permission** · **Grant Extended Permissions**
     - **Recommended Shizuku version**: [Shizuku-Next `v14.0.43-next` (Download `shizuku-next.apk`)](https://github.com/rushiranpise/Shizuku-Next/releases/download/v14.0.43-next/shizuku-next.apk) (recommended for latest Android / wireless debugging)
3. Open **`MCP Tool ON/OFF Settings`** to enable only the tools you want AI agents to access, and use **`Per-App A11y Access Control`** (with cached app icons) to block specific apps (**Blocklist mode**, with installed `A11yMCP` package(s) blocked by default) or restrict automation to chosen apps (**Allowlist mode**). Blocked apps remain protected from UI reads (`a11y_dump`), taps, and screenshots even if opened via another launcher, notification, or deep link.
4. *(In-App Updates · Stale APK Cleanup · Quick Sidebar)* The app checks GitHub Releases automatically on every resume and cleans up stale/installed `a11ymcp-update.apk` files on startup, showing the version with `(최신버전)` or `(업데이트 있음)` plus a quick-jump update icon button in the header. Use the top-right GitHub button to open the repository directly and the tile button next to it to open a right-side menu drawer for all 8 tabs (`Status & Control`, `Auth`, `Tailscale`, `Permissions`, `Scheduled Tasks`, `Sessions`, `Logs`, `Version`). Open the **`Version`** tab to view formatted Markdown release notes, update (Full: one-tap silent install via Shizuku; Lite: in-app APK download with live progress and automatic system package installer launch), and browse **Previous Releases** (5 items at a time with expandable notes). Tailscale URLs in the status card and `Tailscale` tab are clickable hyperlinks.

<table>
  <tr>
    <td align="center">
      <img src="./docs/screenshots/04_permissions.png" width="260" alt="Permissions Tab" /><br />
      <sub>Permissions Tab</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/05_tool_toggles.png" width="240" alt="MCP Tool Toggles" /><br />
      <sub>Per-Tool ON/OFF Settings</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/60_app_access_control.png" width="240" alt="Per-App A11y Access Control" /><br />
      <sub>Per-App A11y Control (Blocklist / Allowlist)</sub>
    </td>
  </tr>
</table>

---

### Step 2) Start MCP Server (`Control`) & Generate OTP (`Auth` Tab)

1. Launching the app automatically starts the **MCP server (default `127.0.0.1:8765`) and built-in Tailscale Funnel**.
   - If the port is busy, go to **Control → Server Control → Change MCP port**, enter an unused port (1024–65535), and tap **Save and start**. Stop the server first if it is running. System ports (`0–1023`) and [common service ports](app/src/main/java/com/djjproject/a11ymcp/McpBridgeService.java) such as `3306`, `5432` and `8080` are excluded even when free. The app saves the new port only after the server starts.
   - For example, selecting `8766` changes the local MCP URL to `http://127.0.0.1:8766/mcp`. For the Python bridge, set `A11Y_MCP_URL=http://127.0.0.1:8766`. If you stopped Tailscale, restart it from the Tailscale tab.
2. *(Full only)* Configure display mode (default `Virtual · Device Resolution PiP`, window visible `ON`), virtual focus isolation (default `ON`), screen-off/locked execution (default `ON`), and edge lighting (default `ON`) if needed.
3. In the **`Auth`** tab, choose session expiration (`24h` or `Unlimited`) and tap **Generate One-Time Pairing OTP (valid 5m)** to copy the 8-digit code, or tap **AI용 MCP 연결 프롬프트 복사** right below to generate a fresh 1-time 8-digit OTP and copy the concise connection prompt (`README.md` link + current Tailscale URL + OTP).

<table>
  <tr>
    <td align="center">
      <img src="./docs/screenshots/01_status_control.png" width="260" alt="Status and Control Tab" /><br />
      <sub>Status & Control</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/02_auth_pairing.png" width="260" alt="Auth TOTP and Pairing" /><br />
      <sub>Auth (TOTP & One-Time Pairing OTP)</sub>
    </td>
  </tr>
</table>

---

### Step 3) Expose Public HTTPS URL (`Tailscale` Tab)

1. In the **`Tailscale`** tab, enter a hostname (e.g. `a11y-mcp`), choose the connection mode (**`Funnel (Public Internet)`** or **`Tailnet Only (Private)`**), and start it. (Tailnet-only mode restricts access to devices on your Tailnet and does not require Funnel ACLs.)
2. Leave Auth Key blank to generate a login URL and approve it in your browser.
3. Once connected, tap **Copy Funnel URL** (`https://<node>.<tailnet>.ts.net`).
4. Built-in Funnel automatically reconnects when Wi-Fi↔mobile network switches or VPN connects/disconnects (including IPv6 route changes).

<p align="center">
  <img src="./docs/screenshots/03_tailscale_funnel.png" width="280" alt="Tailscale Funnel Tab" /><br />
  <sub>Built-in Tailscale Funnel (tsnet)</sub>
</p>

> **One-Time Tailscale Admin Console Setup**
> 1. DNS (`https://login.tailscale.com/admin/dns`) → Enable **HTTPS**
> 2. ACL (`https://login.tailscale.com/admin/acls/file`) → Paste the Funnel ACL template (use the in-app **Copy Funnel ACL** button or the JSONC below) and save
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

## 5. Connecting MCP Clients

### Option 1) Direct Remote HTTP MCP URL *(Recommended · No Python needed)*

Clients supporting URL-based Remote MCP (Streamable HTTP / JSON-RPC) such as Cursor, Windsurf, Claude Connectors, and OpenAI can connect directly:

1. Exchange your 8-digit pairing OTP (or 6-digit TOTP) for a Bearer token:
   ```bash
   curl -X POST https://<node>.<tailnet>.ts.net/auth/pair \
     -H "Content-Type: application/json" \
     -d '{"otp":"123456","client_name":"Cursor"}'
   # Response: {"token":"<bearer_token>","token_type":"Bearer","expires_in":0,"unlimited":true}
   ```
2. Add the URL and header to your MCP client config:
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

### Option 2) Python stdio Bridge (`mcp_bridge_client.py`)

For stdio-only MCP clients (Claude Desktop, Cursor stdio, Antigravity CLI, etc.), register [`mcp_bridge_client.py`](./mcp_bridge_client.py):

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
- Automatically pairs via `/auth/pair` at startup and relays requests to `POST /mcp`.
- To reuse an existing token (e.g. `Unlimited`), set `A11Y_MCP_TOKEN` instead of `A11Y_MCP_OTP`.

### Option 3) Pairing Prompt for AI Agents Without MCP Config

For AI agents that only have HTTP request capabilities (`curl`, `fetch`, Web/API tools), copy and paste the prompt below together with your Funnel URL and 8-digit OTP:

> ```text
> You are an AI agent connected to the A11yMCP server running on my Android smartphone.
> First pair (authenticate) using the details below, inspect the available tools, and then follow my instructions.
>
> - Server Base URL: https://<node>.<tailnet>.ts.net
> - Pairing OTP (8 digits): <12345678>
>
> [Step 1: Pair & Obtain Bearer Token]
> POST https://<node>.<tailnet>.ts.net/auth/pair
> Content-Type: application/json
> Body: {"otp": "<12345678>", "client_name": "AI Agent"}
> -> Save the "token" value from the JSON response. (Skip if you already have a valid token.)
>
> [Step 2: List Enabled MCP Tools]
> POST https://<node>.<tailnet>.ts.net/mcp
> Headers: Content-Type: application/json, Authorization: Bearer <token>
> Body: {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}
>
> [Step 3: Call Tools]
> POST https://<node>.<tailnet>.ts.net/mcp
> Headers: Content-Type: application/json, Authorization: Bearer <token>
> Body: {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"<tool_name>","arguments":{...}}}
>
> [Rules]
> 1. Never guess app package names — always call `a11y_list_apps` first.
> 2. **Token & Round-Trip Efficiency**: Prefer `a11y_dump` with `{"format": "compact", "diff": true}` to receive compact deltas, and target elements by `node_id` via `a11y_click_node`/`a11y_set_text`. Group multi-step click/type/wait sequences into a single `a11y_batch` call, and collect long scrollable lists in one shot with `a11y_read_list`. (Fall back to `a11y_tap` on `bounds` center only when needed, and use `a11y_wait_for_node` for delayed UI elements.)
> 3. After typing into a search box, submit with `"submit": true` in `a11y_set_text` or `"enter"` in `a11y_global_action`.
> 4. Always ask for my on-screen approval via `a11y_dialog_confirm` before irreversible actions (payments, placing orders, money transfers, deletions, sending SMS/calls).
> 5. Only when actions are performed on the **Main Display (`display_id: 0`)**, return to the chat app we were talking in (Meta Muse or Pickle) via `a11y_launch_app` after finishing all tasks. (Not needed in Virtual/Desktop display modes.)
> 6. On the Full build, if `a11y_device_status` or a response shows `lite_fallback: true` or Shizuku is `OFF`, try starting Shizuku first via `a11y_shizuku_control` (`{"action": "start"}`).
> 7. Once paired, report current device status (`a11y_device_status`) briefly and wait for my next instruction.
> ```

### Option 4) Direct REST API / `curl`

Workflow tools like n8n, Make, Shortcuts, or shell scripts can also call `/api/*` directly (`Authorization: Bearer <token>` or `X-OTP: <6-digit>`):

| Action | Method & Path | Example JSON Body |
| :--- | :--- | :--- |
| Health Check | `GET /health` | (No auth required) |
| Pair & Issue Token | `POST /auth/pair` | `{"otp":"123456","client_name":"n8n"}` |
| Launch App | `POST /api/launch` | `{"package_name":"com.android.chrome"}` |
| Dump UI Tree | `GET /api/dump` | - |
| Click Node | `POST /api/click` | `{"text":"Search"}` or `{"resource_id":"search_btn"}` |
| Tap Coordinates | `POST /api/tap` | `{"x":360,"y":780}` |
| Swipe | `POST /api/swipe` | `{"x1":360,"y1":1200,"x2":360,"y2":400,"duration_ms":300}` |
| Set Text (+Enter) | `POST /api/text` | `{"text":"hello","submit":true}` |
| Global / Key Action | `POST /api/key` | `{"action":"back"}` (`back`/`home`/`enter`/`search`/`lock_screen`) |
| Screenshot (PNG Base64) | `GET /api/screenshot` | - |
| Active Notifications | `GET /api/notifications` | (Optional body `{"package_name":"...","limit":20}`) |

---

## 6. Meta Muse & Pickle Integration Guide

Mobile AI agent apps such as **Meta Muse** and **Pickle** require no config files — simply **copy and paste [Option 3 (Pairing Prompt)](#option-3-pairing-prompt-for-ai-agents-without-mcp-config) as-is into the chat along with your Funnel URL and 1-time OTP**, and pairing completes automatically.

### Prerequisites
1. Start the MCP server in **A11yMCP** → `Status & Control`.
2. Start **Built-in Tailscale Funnel** in the `Tailscale` tab and copy your `https://<node>.<tailnet>.ts.net` URL.
3. In the `Auth` tab, set expiration to **`Unlimited`** *(recommended)* and generate a **One-Time Pairing OTP (5m)**.

---

### 6-1. Meta Muse
1. Copy and send **[Option 3 Prompt](#option-3-pairing-prompt-for-ai-agents-without-mcp-config)** as-is in Meta Muse chat, together with your **Funnel URL and 8-digit OTP**.
2. Meta Muse automatically pairs via `/auth/pair`, stores the Bearer token, and inspects available tools via `tools/list`.
3. When running in **Main Display** mode, Rule 5 automatically returns to Meta Muse once tasks finish.

### 6-2. Pickle
1. Copy and send **[Option 3 Prompt](#option-3-pairing-prompt-for-ai-agents-without-mcp-config)** as-is in Pickle chat, together with your **Funnel URL and 8-digit OTP**.
2. Pickle automatically saves the Bearer token and can run briefings, notification summaries, and app automations via A11yMCP.
3. Sensitive actions prompt on-screen approval via `a11y_dialog_confirm`, and **Main Display** tasks automatically return to Pickle when finished.

### 6-3. Examples & Session Management

Monitor active client sessions and request counts in real time from the **A11yMCP `Sessions` tab**, and revoke any session with one tap.

<table>
  <tr>
    <td align="center">
      <img src="./docs/screenshots/06_metamuse_chat.png" width="240" alt="Meta Muse pairing and status" /><br />
      <sub>Meta Muse Pairing & Device Status</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/07_pickle_chat.png" width="240" alt="Pickle pairing and status" /><br />
      <sub>Pickle Pairing & Device Status</sub>
    </td>
    <td align="center">
      <img src="./docs/screenshots/08_a11ymcp_sessions.png" width="240" alt="A11yMCP Sessions Tab" /><br />
      <sub>A11yMCP Session Management</sub>
    </td>
  </tr>
</table>

---

## 7. On-Device Build (Termux)

```bash
cd ~/a11ymcp
bash build_apk.sh
# Output:
#   a11ymcp-full.apk (build/a11y-mcp-full.apk) — All 121 tools (with Shizuku)
#   a11ymcp-lite.apk (build/a11y-mcp-lite.apk) — 82 minimal-permission tools (no Shizuku)
adb install -r a11ymcp-lite.apk
```
- Build `libtsnet.so` from `tsnet_jni/` (`arm64-v8a`, NDK/clang), then run `bash build_apk.sh` to build both signed Full and Lite APKs at once. Package `versionName` and `versionCode` are injected automatically from `VERSION` and git commit count.

### GitHub Actions Manual Build & Release
- **[Release APKs](.github/workflows/release.yml)**: Triggered automatically on `v*` tag pushes or manually via **Actions → Release APKs → Run workflow**.
  - When `tag` is left empty on manual run, it auto-increments from the latest `v*` tag for today's KST (`Asia/Seoul`) date (`vYYYY.MM.DD-NN`), creates the tag, and publishes a GitHub Release with the committed `a11ymcp-lite.apk` and `a11ymcp-full.apk`.
- **[Build A11yMCP APKs](.github/workflows/build-apk.yml)**: Manually triggerable via **Actions → Build A11yMCP APKs → Run workflow** to build `libtsnet.so` plus Full/Lite APKs on CI and upload them as workflow artifacts (with an optional `create_release` toggle).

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
