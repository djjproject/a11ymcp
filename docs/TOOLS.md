# A11yMCP — 136 MCP Tools Reference

> **AI Agent Summary**  
> MCP Endpoint: `POST /mcp` (`Authorization: Bearer <token>` or `X-OTP: <8-digit>`)  
> **High-Speed Control Tip (`include_diff` · `diff_wait_ms`)**: UI action and app launch tools (`a11y_tap`, `a11y_click_node`, `a11y_set_text`, `a11y_swipe`, `a11y_global_action`, `a11y_scroll_to`, `a11y_launch_app`, `a11y_open_url`, etc.) default to `include_diff: true` for external MCP callers, returning **`ui_diff`** (incremental diff or full compact tree on screen transition) right after event-driven settle (`settle_ms`). Read `ui_diff` and continue directly without an extra `a11y_dump`. Defaults (`diff_interactive_only: true`, shortened settle: `250ms` actions / `300ms` launches) keep responses fast and compact; for slow WebViews/network loads, pass `diff_wait_until` (returns immediately when target text appears) or `diff_wait_gone` (returns immediately when loading text disappears; `diff_wait_ms` up to `10000ms`). Pass `diff_interactive_only: false` when static text is needed, or `include_diff: false` to skip diffs (default `false` in `goja` routines and intermediate `a11y_batch` steps).  
> Pass **`finish: true`** on your final control tool call to release the screen lease, stop edge lighting, and trigger completion feedback in one turn.  
> **Full**: all 136 tools · **Lite**: 95 tools (no Shizuku required)

## UI Control & App Launch (28)
- **`a11y_dump`** (`Lite` · `Full`)  
  Dump the current UI tree (`format: "compact"`, `diff: true`, `interactive_only: true`, `package_name`/`exclude_systemui` target-app filtering, `max_nodes` cap, event-sequence cache, generational `node_id`, and `stable_key`).
- **`a11y_tap`** (`Lite` · `Full`)  
  Tap coordinates (`include_diff` defaults to `true`, supports `return_screenshot`).
- **`a11y_double_tap`** (`Lite` · `Full`)  
  Fast double tap at coordinates.
- **`a11y_multi_tap`** (`Lite` · `Full`)  
  Repeat tap at the same coordinates N times (`count`, `interval_ms`).
- **`a11y_tap_sequence`** (`Lite` · `Full`)  
  Tap multiple coordinates sequentially (`steps: [{x, y, wait_ms?}]`).
- **`a11y_long_press`** (`Lite` · `Full`)  
  Long press at coordinates.
- **`a11y_swipe`** (`Lite` · `Full`)  
  Swipe from start to end coordinates.
- **`a11y_pinch_zoom`** (`Lite` · `Full`)  
  Two-finger pinch zoom (in/out).
- **`a11y_click_node`** (`Lite` · `Full`)  
  Click a UI node by `node_id`, `stable_key` (`@xxxxxxxx`), text, description, or resource ID (built-in `wait_ms`, `fallback_tap` default `true`, `return_clipboard: true` reads clipboard immediately after click, `include_diff` default `true`, attaches `screen_summary` on failure).
- **`a11y_set_text`** (`Lite` · `Full`)  
  Enter text into an input field (`submit`, `node_id`, built-in `wait_ms`, Android 13+ `ime_fallback`/`append`, 1-action input+click via `then_click_text`/`then_click_desc`/`then_click_resource_id`/`then_click_node_id`, plus `include_diff`/`diff_wait_until`/`diff_wait_gone`).
- **`a11y_wait_for_node`** (`Lite` · `Full`)  
  Event-driven wait that returns immediately when a matching node appears on screen.
- **`a11y_scroll_to`** (`Lite` · `Full`)  
  Auto-scroll with event-driven settle until a target node is visible (`include_diff` supported, attaches `screen_summary` on failure).
- **`a11y_scroll`** (`Lite` · `Full`)  
  Single fast accessibility scroll (`ACTION_SCROLL_FORWARD`/`BACKWARD`) without gesture swipes (`direction`, `resource_id`, `node_id`, `stable_key`, `include_diff`; safe on bottom-sheet WebViews).
- **`a11y_global_action`** (`Lite` · `Full`)  
  System/key actions (`back`, `home`, `recents`, `notifications`, `quick_settings`, `lock_screen`, `enter`, `search`, `tab`, `del`; supports `include_diff`).
- **`a11y_launch_app`** (`Lite` · `Full`)  
  Launch an app by package name (`package_name`/`package`/`pkg` aliases; `async: true` non-blocking for warm starts or when followed by `wait_for_node`; `include_diff: false` recommended for heavy cold starts; optional `user_id`; automatically respects app UI display & VD window mode; supports `include_diff`/`diff_wait_ms`/`diff_max_nodes`).
- **`a11y_virtual_display_visibility`** (`Full`)  
  Show or minimize the Virtual Display PiP window when explicitly requested by the user (keeps running app alive; do not override automatically).
- **`a11y_virtual_display_create`** (`Full` · Shizuku)  
  Create an additional independent headless Virtual Display session (default 3, configurable 2–8 extra in app UI, up to 9 total including primary; optional `label`, `package_name`, `width`, `height`, `dpi`, `desktop_mode`). Pass the returned `display_id` to `a11y_launch_app` and UI tools (`a11y_dump`, `a11y_click_node`, `a11y_screenshot`, etc.).
- **`a11y_virtual_display_list`** (`Full` · Shizuku · `READ`)  
  List all active Virtual Display sessions (primary + extra headless displays) with `display_id`, `label`, `package`, `pulled_out_package`, and dimensions.
- **`a11y_virtual_display_close`** (`Full`)  
  Close and tear down a Virtual Display session (primary by default, a specific `display_id`, or all with `close_all: true`).
- **`a11y_set_display_mode`** (`Full`)  
  Query or switch the app launch display mode (`virtual`, `desktop`, `main`).
- **`a11y_return_to`** (`Full`)  
  Bring A11yMCP to the foreground and navigate to a specific tab (`current`, `home`, `automation`, `schedules`, etc.).
- **`a11y_force_stop_app`** (`Full`)  
  Force-stop an app.
- **`a11y_list_apps`** (`Lite` · `Full`)  
  List or search installed apps and package names.
- **`a11y_app_usage`** (`Full`)  
  Query app usage time statistics.
- **`a11y_open_url`** (`Lite` · `Full`)  
  Open a URL or app deep link (`package_name`/`package` aliases; `async: true` for warm starts; `include_diff: false` + `diff_wait_until` recommended for Chrome cold starts; supports `wait_package`, `include_diff`, `diff_wait_ms`, `diff_max_nodes`).
- **`a11y_inspect_deeplinks`** (`Full`)  
  Extract current activity Intent, deep links, registered URI schemes, and recent START logs.
- **`a11y_share_text`** (`Lite` · `Full`)  
  Send a text share Intent to another app.
- **`a11y_screenshot`** (`Lite` · `Full`)  
  Capture current screen (`grid`, `crop`, `zoom`, `format: jpeg|webp|png`, `quality`, `mask_passwords`, integrated region `ocr: true`/`ocr_lang`, atomic full-res `save_path` with MediaStore scan, `return_image: false`, `screenshot_id` change guard; `return_screenshot` defaults to 720px JPEG q=70).
- **`a11y_pixel_color`** (`Lite` · `Full`)  
  High-speed pixel color sampling on the active display (VD or Android 11+ main screen) with zero image encoding/Base64 tokens.  
  Parameters: `points` (`[{x, y}, ...]` or `[[x, y], ...]`, up to 512 per capture), `x`/`y` (single-point shorthand), `radius` (`0–10`, default `0` = exact 1×1 pixel, `1` = 3×3 average + `min_luma`/`max_luma`).  
  Returns: `width`, `height`, `display_id`, `count`, `pixels[]` (`x`, `y`, `hex`, `r`, `g`, `b`, `luma`, plus `min_luma`/`max_luma`/`samples` when `radius > 0`).
- **`a11y_guide_user`** (`Lite` · `Full`)  
  Show a touch pass-through pointer (`x`, `y`, `pointer_label`) and draggable guidance banner (`title`, `message`, `banner_x`, `banner_y`, `banner_position`, `compact` slim mode) for CAPTCHA/2FA/biometrics (`watch_gone`/`watch_text` auto-complete on screen change, `keep_open` + `action: update|close` flicker-free updates, `async: true`/`action: start|status`, `timeout_sec`).
- **`a11y_release`** (`Lite` · `Full`)  
  Immediately release the current client's Screen Lease.
- **`a11y_batch`** (`Lite` · `Full`)  
  Execute up to 50 UI control/wait/read steps in a single call with zero intermediate settle delay (`steps[].tool` exposes 21 enum tools; supports `a11y_clipboard_get`/`a11y_clipboard_set` & `clipboards[]`, per-step `if_text`/`if_desc`/`if_resource_id`/`if_not_*`/`if_wait_ms` branching, `optional: true`, `errors_only: true`, `return_final_tree` + `diff_wait_until`/`diff_wait_gone`/`diff_max_nodes`).
- **`a11y_read_list`** (`Lite` · `Full`)  
  Auto-scroll a scrollable list and collect deduplicated items by position.

## Scheduled Automation Tasks (5)
- **`a11y_schedule_list`** (`Lite` · `Full`)  
  List registered scheduled tasks, next run times, and last run statuses.
- **`a11y_schedule_create`** (`Lite` · `Full`)  
  Create a new scheduled task (`batch` local routine/batch or `webhook` external AI trigger).
- **`a11y_schedule_update`** (`Lite` · `Full`)  
  Update an existing scheduled task and resync alarms (`enabled`, time, steps, etc.).
- **`a11y_schedule_delete`** (`Lite` · `Full`)  
  Delete a scheduled task and cancel its alarm.
- **`a11y_schedule_run_now`** (`Lite` · `Full`)  
  Run a scheduled task once immediately and return the result.

## Notifications, Dialogs (HITL) & Clipboard (18)
- **`a11y_get_notifications`** (`Lite` · `Full`)  
  List active status bar notifications.
- **`a11y_wait_for_notification`** (`Lite` · `Full`)  
  Wait until a notification matching package, title, or text arrives (`timeout_ms`).
- **`a11y_notification_click`** (`Lite` · `Full`)  
  Trigger a notification's `contentIntent` to jump directly to its target screen.
- **`a11y_notification_trigger_list`** (`Lite` · `Full`)  
  List registered notification-based automation triggers.
- **`a11y_notification_trigger_save`** (`Lite` · `Full`)  
  Save or update a lock-free notification trigger that runs a routine on matching notifications.
- **`a11y_notification_trigger_delete`** (`Lite` · `Full`)  
  Delete a registered notification trigger.
- **`a11y_trigger_list`** (`Lite` · `Full`)  
  List unified event triggers (supports filtering across 13 event sources).
- **`a11y_trigger_save`** (`Lite` · `Full`)  
  Save a unified trigger (notification, app, screen, power, battery, Wi-Fi, BT, webhook, broadcast, call, folder, quick tile, location) with shared guards (cooldown, once-per-day, time window, days, charging, Wi-Fi).
- **`a11y_trigger_delete`** (`Lite` · `Full`)  
  Delete a unified automation trigger.
- **`a11y_notification_action`** (`Lite` · `Full`)  
  Click a notification action button or send an inline reply.
- **`a11y_cancel_notification`** (`Lite` · `Full`)  
  Dismiss a specific status bar notification.
- **`a11y_dialog_confirm`** (`Lite` · `Full`)  
  Show a Yes/No confirmation dialog to the user.
- **`a11y_dialog_input`** (`Lite` · `Full`)  
  Show a text input dialog (`input_type`: `text` [default single-line], `multiline`, `number`, `decimal`, `phone`, `password`, `pin`, `email`, `url`; supports `multiline`, `min_lines`, `max_lines`).
- **`a11y_dialog_choice`** (`Lite` · `Full`)  
  Show a single-choice selection list dialog to the user.
- **`a11y_clipboard_get`** (`Lite` · `Full`)  
  Read clipboard text.
- **`a11y_clipboard_set`** (`Lite` · `Full`)  
  Write text to the clipboard.
- **`a11y_toast`** (`Lite` · `Full`)  
  Show an on-screen toast message.
- **`a11y_notify`** (`Lite` · `Full`)  
  Post a local status bar notification.

## Device Control, Connectivity, Media & Camera (23)
- **`a11y_device_status`** (`Lite` · `Full`)  
  Query battery, screen, network, and display state plus `saved_routines` summary (`id`, `name`, `tags`).
- **`a11y_self_update`** (`Full` · Shizuku required for unattended install)  
  Check latest GitHub Release (`check_only: true`) or perform a remote-safe unattended self-update (`force?: boolean`, `delay_sec?: 1..10`, default `2`). Pre-verifies Shizuku shell, APK ZIP/DEX integrity, package/version, and signing certificate match before staging and running an atomic detached `pm install -r` that auto-restores `McpAccessibilityService` and `McpBridgeService`.
- **`a11y_wake_screen`** (`Lite` · `Full`)  
  Wake up a sleeping screen.
- **`a11y_set_volume`** (`Lite` · `Full`)  
  Adjust volume levels and ring/vibrate/silent mode.
- **`a11y_set_brightness`** (`Lite` · `Full`)  
  Adjust screen brightness and auto-brightness.
- **`a11y_set_screen_timeout`** (`Lite` · `Full`)  
  Set screen auto-off timeout.
- **`a11y_power_save`** (`Full`)  
  Toggle battery saver mode ON/OFF.
- **`a11y_set_rotation`** (`Lite` · `Full`)  
  Control auto-rotation or lock screen orientation.
- **`a11y_flashlight`** (`Lite` · `Full`)  
  Toggle rear camera flashlight ON/OFF.
- **`a11y_set_connectivity`** (`Full`)  
  Toggle Wi-Fi, Bluetooth, NFC, mobile data, Do Not Disturb, or airplane mode.
- **`a11y_wifi_info`** (`Lite` · `Full`)  
  Query current Wi-Fi connection info and nearby SSIDs.
- **`a11y_wifi_connect`** (`Full`)  
  Connect to Wi-Fi, list saved networks, or forget a network.
- **`a11y_bluetooth_devices`** (`Full`)  
  List paired Bluetooth devices and scan nearby (`scan: true`).
- **`a11y_bluetooth_action`** (`Full`)  
  Pair, unpair, connect, or disconnect a Bluetooth device.
- **`a11y_media_control`** (`Lite` · `Full`)  
  Control media playback (play/pause/next/previous).
- **`a11y_play_sound`** (`Lite` · `Full`)  
  Play a notification sound, ringtone, or local audio file.
- **`a11y_record_audio`** (`Full`)  
  Start or stop microphone audio recording.
- **`a11y_take_photo`** (`Full`)  
  Capture a photo with the front or rear camera.
- **`a11y_sensors`** (`Full`)  
  Read device sensors (step counter, light, proximity, accelerometer, etc.).
- **`a11y_set_alarm`** (`Lite` · `Full`)  
  Set a clock alarm.
- **`a11y_set_timer`** (`Lite` · `Full`)  
  Set a countdown timer.
- **`a11y_vibrate`** (`Lite` · `Full`)  
  Vibrate for a specified duration.
- **`a11y_speak`** (`Lite` · `Full`)  
  Speak text aloud via TTS.

## Personal Data, Communications, Files & Advanced (45+)
- **`a11y_get_location`** (`Full`)  
  Get current GPS/network latitude and longitude.
- **`a11y_geocode`** (`Full`)  
  Convert between street addresses and lat/lng coordinates.
- **`a11y_search_contacts`** (`Full`)  
  Search contacts (returns `contact_id`, `raw_contact_id`).
- **`a11y_add_contact`** (`Full`)  
  Add a new contact (returns `raw_contact_id`).
- **`a11y_update_contact`** (`Full`)  
  Partially update an existing contact (name, phone, email, note).
- **`a11y_delete_contact`** (`Full`)  
  Delete a contact (`raw_contact_id` / `contact_id`).
- **`a11y_calendar_events`** (`Full`)  
  Query calendar events (includes `timezone`, `device_timezone`).
- **`a11y_calendar_add`** (`Full`)  
  Add a calendar event (supports optional `timezone`).
- **`a11y_calendar_update`** (`Full`)  
  Partially update a calendar event by `event_id` (supports `timezone`).
- **`a11y_calendar_delete`** (`Full`)  
  Delete a calendar event.
- **`a11y_get_sms`** (`Full`)  
  Read received/sent SMS, LMS, and MMS messages (includes attachment metadata).
- **`a11y_get_mms_attachment`** (`Full`)  
  Read or save an MMS attachment (image, PDF, vCard, etc.) by `part_id`.
- **`a11y_send_sms`** (`Full`)  
  Send SMS or MMS with attachments (`attachments` file path/`content://` URI array, single `attachment` alias, `subject`, `mms`, `mime_type`, `compress_image` default `true` auto-compressing images ≤ 600KB).
- **`a11y_get_call_log`** (`Full`)  
  Query recent call history.
- **`a11y_call`** (`Full`)  
  Place a phone call.
- **`a11y_end_call`** (`Full`)  
  End an active phone call.
- **`a11y_file_list`** (`Lite` · `Full`)  
  List files in a directory.
- **`a11y_file_read`** (`Lite` · `Full`)  
  Read a text file.
- **`a11y_file_write`** (`Lite` · `Full`)  
  Write or append to a text file.
- **`a11y_file_manage`** (`Lite` · `Full`)  
  Delete, move, or copy files and query storage space.
- **`a11y_send_broadcast`** (`Lite` · `Full`)  
  Send a custom broadcast Intent.
- **`shizuku_exec`** (`Full`)  
  Execute a Shizuku (UID 2000) shell command (`cmd` or `command` alias; returns `missing_cmd` if omitted).
- **`a11y_shizuku_control`** (`Full`)  
  Start, stop, or check Shizuku status (auto-detects installed Shizuku receiver, passes saved Shizuku Auth Token, auto-falls back to Lite when stopped).
- **`a11y_wol`** (`Lite` · `Full`)  
  Send a Wake-on-LAN UDP magic packet to wake a LAN PC/NAS.
- **`a11y_ping`** (`Lite` · `Full`)  
  Check host/IP reachability and measure ICMP/TCP RTT latency.
- **`a11y_http_request`** (`Lite` · `Full`)  
  Perform HTTP/HTTPS requests from the device's network (LAN & external URLs; blocks loopback MCP port).
- **`a11y_zip`** (`Lite` · `Full`)  
  Pure-Java ZIP compress, extract, and list (Zip Slip & 200MB/2000-file guards).
- **`a11y_file_info`** (`Lite` · `Full`)  
  Check file existence, size, MIME type, SHA-256 hash, and Base64 read (up to 4MB).
- **`a11y_app_info`** (`Lite` · `Full`)  
  Inspect installed app version, target SDK, install date, and granted permissions.
- **`a11y_logcat`** (`Full`)  
  Query filtered Android `logcat` remotely via Shizuku/WADB shell.
- **`a11y_vault_list`** (`Lite` · `Full` · opt-in)  
  List stored encrypted secret keys and policy metadata (`key`, `label`, `entry_type`, `allowed_packages`, `require_confirm`, `password_only`, `updated_at`). Never returns plaintext values. Disabled by default until enabled in `Safety -> Secret Vault`.
- **`a11y_vault_prompt`** (`Lite` · `Full` · opt-in)  
  Open a `FLAG_SECURE` bottom-sheet input dialog on the device so the user can enter or update a secret directly into the local AndroidKeyStore (AES-256-GCM) vault (`allowed_packages` required; defaults to current foreground app if omitted; `require_confirm` defaults to `true`; `password_only` defaults to `true`). Never returns the entered value; falls back to a heads-up notification when overlay permission is missing.
- **`a11y_vault_fill`** (`Lite` · `Full` · opt-in)  
  Blind-inject a stored secret by key directly into a verified editable field (`node_id`, `stable_key`, `resource_id`, `wait_ms` up to 10s). Enforces `AppAccessConfig`, atomic target-node package/editability/`password_only` re-checks, and dedicated `VaultConfirmActivity` approval; never returns plaintext, diffs, or follow-up actions. Deletion is app-UI-only.
- **`a11y_generate_qr`** (`Lite` · `Full`)  
  Pure-Java QR code PNG generation (save to file and/or return Base64).
- **`a11y_local_llm`** (`Lite` · `Full`)  
  On-device GGUF LLM inference & autonomous full `a11y_*` MCP agent (`llama.cpp`, Vulkan → OpenCL → CPU fallback, `action: "generate" | "agent" | "status" | "unload"`, 15 core schemas + full catalog + `a11y_find_tools`, on-demand screen dumps, `max_steps` 1–30, 9 recommended models).
- **`a11y_ocr`** (`Lite` · `Full`)  
  Google Play Services ML Kit v2 on-device OCR (Korean, Latin, Japanese, Chinese, Devanagari; returns text and exact screen tap coordinates `lines[].bounds`/`cx`/`cy` without sending images; falls back to external `tesseract` if Play Services unavailable).
- **`a11y_media_tags`** (`Lite` · `Full`)  
  Read photo EXIF and audio/video ID3, codec, and duration metadata.
- **`a11y_record_video`** (`Full`)  
  Start, stop, or check camera video recording (`Camera2` + `MediaRecorder`).
- **`a11y_dialog_datetime`** (`Lite` · `Full`)  
  Show a date/time picker dialog and return the selected value.
- **`a11y_dialog_web`** (`Lite` · `Full`)  
  Show an HTML report or web URL in an in-app WebView popup.
- **`a11y_answer_call`** (`Full`)  
  Answer an incoming call or silence the ringer immediately.
- **`a11y_call_state`** (`Full`)  
  Query current call state (`IDLE`/`RINGING`/`OFFHOOK`) and audio mode.
- **`a11y_audio_route`** (`Full`)  
  Control speakerphone/mic mute and inspect connected audio output devices.
- **`a11y_tethering`** (`Full`)  
  Query Wi-Fi hotspot status and toggle ON/OFF.
- **`a11y_data_usage`** (`Full`)  
  Query mobile/Wi-Fi data usage, carrier, network type (5G/LTE), and signal strength.
- **`a11y_script_api`** (`Lite` · `Full`)  
  Inspect `goja` JavaScript runtime built-in functions, limits, and examples (same as `a11ymcp://script-api` resource).
- **`a11y_script_run`** (`Lite` · `Full`)  
  Run a `goja` JS automation script immediately (`call()`, `sleep()`, `getVar()`/`setVar()`).
- **`a11y_automation_list`** (`Lite` · `Full`)  
  List saved standalone automation routines and their last run statuses.
- **`a11y_automation_save`** (`Lite` · `Full`)  
  Save or update a verified JS automation routine (runs standalone or via home shortcut without AI).
- **`a11y_automation_delete`** (`Lite` · `Full`)  
  Delete a saved automation routine.
- **`a11y_automation_run`** (`Lite` · `Full`)  
  Execute a saved automation routine immediately and return result/logs.
- **`a11y_automation_stop`** (`Lite` · `Full`)  
  Force-stop a currently running script/routine.
- **`a11y_ai_traces`** (`Lite` · `Full`)  
  Query/search the last 100 auto-recorded AI execution traces (with per-step `duration_ms`/`ok`, `total_duration_ms`, `slowest_step`) and auto-suggest repeated patterns as `goja` JS routines (`suggest_routines: true`, `min_repeats`; also auto-attached as `routine_suggestion` on `finish: true`).

---

### `a11y_webview` (Full & Lite · Included in Fast Mode 26)
- Loads unauthenticated web pages in an embedded background WebView (`open`), re-reads text/links (`text`), clicks DOM elements (`click`: `selector` or `text`), evaluates JS (`eval`: `script`), opens a visible popup (`show_popup`), or closes (`close`).

### Notable Tool Options (`v2026.12.20-19 ~ 20`)
- `a11y_launch_app` / `a11y_open_url`: `wait_settled` (boolean, default `true` — auto-passes splash screens), `wait_loading` (boolean, default `false` — waits for `ProgressBar` to disappear).
- `a11y_click_node`: `wait_loading` (boolean, default `false`); may return `user_declined` when Sensitive Action Confirmation is ON.
- `a11y_dump`: automatically includes `diagnostics` on anomalies and `focus` (with password masking) when an input field is focused.
- `a11y_screenshot`: returns standardized error codes (`secure_window`, `rate_limited`, `invalid_display`, `no_accessibility_access`, `invalid_window`, `timeout`) on failure.
- `a11y_list_apps`: uses fingerprint caching (returns `cached`, `fingerprint`).

### `a11y_result_sheet` (Full & Lite)
- Displays a non-blocking bottom result sheet over other apps with title, subtitle, scrollable body, and top-right `✕` close button (`title`, `body`, `subtitle`, `copy_text`, `auto_dismiss_ms`, `dismiss`). Auto-falls back to a notification (`fallback_notified: true`) if overlay permission is unavailable.

### `a11y_handover` (Full & Lite · Included in Fast Mode 26)
- Displays a non-blocking top banner on CAPTCHA/OTP/login screens to hand control to the user; returns `{"ok":true,"status":"resumed"}` (with optional `ui_diff`) as soon as the user taps `[Done (Resume AI)]` (`reason`, `timeout_sec`, `include_diff`).

### Fast Mode (`v2026.12.21-09 ~ 10`)
- Supported in `main`, `virtual`, and `desktop` display modes; exposes 26 core tools with ultra-compact schemas (`a11y_dialog_*`, `a11y_handover`, `a11y_guide_user`, `a11y_return_to`, `a11y_set_tool_mode`, etc.).
- Formats `a11y_dump`/`ui_diff` as ultra-compact indexed lines (`1005:C "Store Name | Free Delivery"`, `exclude_systemui=true`, `max_nodes=60`), automatically merging non-clickable child `TextView` labels inside clickable cards (up to 6 items / 120 chars).
- Call `a11y_set_tool_mode(mode="default")` and re-fetch `tools/list` whenever a full-mode tool is needed, then switch back with `mode="fast"`.
