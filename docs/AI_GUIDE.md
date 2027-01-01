# A11yMCP — AI Agent Unified Guide (Single-Link Reference)

> Single-link reference for AI agents connecting to an A11yMCP server to control Android devices with **minimum turns, minimum tokens, and maximum speed**.  
> Pass this document URL in your AI context or system prompt to cover pairing, low-latency control, safety rules, and all detailed references.

---

## 1. Connection & Authentication Summary

- **MCP Endpoint (Streamable HTTP `2025-03-26` · `2024-11-05` compatible)**: `POST /mcp` · `GET /mcp` · `DELETE /mcp` (JSON-RPC 2.0) — 3-tool gateway mode via `POST /mcp?mode=gateway` (or enable **MCP 3-Tool Gateway Mode** in app settings).
  - **Token & TTFT reduction**: Exposes only 3 meta-tools instead of all 130 tool schemas, significantly cutting per-turn prompt tokens and response latency.
- **Streamable HTTP Sessions · `Last-Event-ID` SSE Replay · Progress Streaming**:
  - Include the `Mcp-Session-Id` header issued by `initialize` on subsequent requests to maintain a session (30-min idle TTL, max 32 sessions), and call `DELETE /mcp` to close it (sending an expired session ID returns `404` → re-initialize).
  - Open a server→client SSE stream via `GET /mcp` (`Accept: text/event-stream`; 25s keepalive, max 12 concurrent). Reconnecting with **`Last-Event-ID`** replays missed events in order from the per-session ring buffer (last 200 events). Switching tool mode via `a11y_set_tool_mode` automatically pushes `notifications/tools/list_changed` to active sessions.
  - Standard tools return fast `application/json`. Sending `Accept: text/event-stream` on long-running tools (`a11y_local_llm(action="agent")` or calls with `_meta.progressToken` on `a11y_handover`, `a11y_guide_user`, `a11y_script_run`, `a11y_automation_run`, `a11y_batch`) streams `notifications/progress` with 15s keepalives on demand (`notifications/*` requests return `202 Accepted`). In gateway mode, first query schemas with `a11y_catalog({"query": "click"})` or `a11y_catalog({"tool": "a11y_click_node"})`, then invoke reads via `a11y_read({"tool": "a11y_dump", "arguments": {"interactive_only": true}})` and actions via `a11y_action({"tool": "a11y_click_node", "arguments": {"text": "OK"}})`.
- **HTTP/1.1 Keep-Alive + Gzip Compression (Strongly Recommended)**: A11yMCP supports `Connection: keep-alive`, `TCP_NODELAY`, and `Accept-Encoding: gzip` (auto-compresses JSON ≥ 1KB). Reuse a **persistent session** (`requests.Session` / `httpx.Client` / Node `http.Agent({ keepAlive: true })`) with `Accept-Encoding: gzip` to eliminate repeated TLS handshakes and transfer overhead.
- **Auth Header**: `Authorization: Bearer <token>` or `X-OTP: <8-digit OTP>`
- **Pairing Methods**:
  - **OAuth 2.0 (Recommended)**: `/.well-known/oauth-protected-resource`, `/.well-known/oauth-authorization-server` (PKCE S256 · Device Flow, scopes `phone:read` / `phone:control`)
  - **One-Time 8-Digit OTP**: `POST /auth/pair` (`{"otp":"<8-digit>"}`) to mint a Bearer token (valid for 5 minutes while the pairing gate is open)
- **First Call After Connect**: Call `a11y_device_status` to inspect battery, lock state, display mode, current foreground app, and **`saved_routines`** (`id`, `name`, `tags`) in a single call.

---

## 2. High-Speed UI Control Rules (Reuse Routines First · `ui_diff` · Event-Driven Waits)

0. **Reuse Saved Routines First (`a11y_device_status` / `a11y_automation_list` → `a11y_automation_run`)**  
   - Before manually tapping through repetitive workflows (check-ins, recurring payments, routine tasks), **first check** `saved_routines` in `a11y_device_status` or call `a11y_automation_list`.
   - If a matching routine exists, run it in **1 turn** via **`a11y_automation_run(id=...)`** instead of driving the UI step by step.
   - If no routine exists for a repeatable task, save a clean `goja` JS routine with `a11y_automation_save` afterward so both AI and user can reuse it at 0 tokens.
   - To inspect prior workflows or convert them into routines, search the last 100 recorded AI traces with `a11y_ai_traces` (includes per-step `duration_ms`, `ok`, and `slowest_step` stats), or call **`a11y_ai_traces(suggest_routines=true)`** to get auto-detected repeated patterns with ready-to-save `goja` code. When ending a task (`finish: true`), if a pattern has repeated ≥ 2 times, **`routine_suggestion`** is automatically attached to the response.
1. **Reuse `ui_diff` Directly from Action/Launch Responses (Skip Redundant `a11y_dump`)**  
   - For external MCP clients, these tools default to `include_diff: true`:  
     `a11y_launch_app`, `a11y_open_url`, `a11y_tap`, `a11y_double_tap`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text`, `a11y_global_action`, `a11y_scroll_to`
   - On success, the response includes **`ui_diff`** (incremental diff or full compact tree on screen transition + latest `node_id`) captured immediately after event-driven `onAccessibilityEvent` settle (`settle_ms`).
   - Do **not** reflexively call `a11y_dump` after every action — read `ui_diff` and execute the next step directly.
   - **Ultra-lightweight `ui_diff` (`diff_interactive_only` default `true`, `diff_max_nodes` cap)**: By default, `ui_diff` includes only interactive (clickable/editable/scrollable/checkable) controls to slash payload size and tokens. On dense screens, pass **`diff_max_nodes`** (or `max_nodes`, e.g. `60`–`100`) to cap output (`truncated: true`, `total_nodes`/`total_changes` returned). Pass `diff_interactive_only: false` only when you need static text such as confirmation messages.
   - **Stable Node Keys (`stable_key`, `@xxxxxxxx`) & Selector-First Control**: The 8-char deterministic hash `@xxxxxxxx` (`stable_key`) shown in `a11y_dump`/`ui_diff` survives screen refreshes even when `node_id` changes. Prefer `stable_key` or `resource_id`/`text`/`desc` in `a11y_click_node`, `a11y_set_text` (including `then_click_stable_key`), `a11y_wait_for_node`, and `a11y_scroll` (use 0-based `match_index` when multiple nodes share text). When a UI action fails, `screen_summary` (up to 20 lines) is automatically included so you can skip a follow-up `a11y_dump`.
2. **Early Exit on WebView Loading (`diff_wait_until` / `diff_wait_gone`) & Fast Settle**  
   - Default settle wait is `250ms` for actions and `300ms` for app launches (quiet `55ms`). For slow WebViews or payment/news pages, pass target text (`diff_wait_until`) or loading indicator text (`diff_wait_gone`, e.g. `"Loading..."`) instead of fixed sleeps to **return `ui_diff` the instant the condition matches** (`diff_wait_ms` default `3000ms`, max `10000ms`; response includes `diff_wait_matched: "until" | "gone" | "timeout"`).
   - **Cold-Start (`include_diff: false`) vs Warm-Start (`async: true`) Launch Pattern**: For heavy cold starts (Chrome, shopping apps), prefer **`a11y_launch_app`/`a11y_open_url(..., include_diff: false)`** to guarantee package entry first, then use **`diff_wait_until`/`diff_wait_gone`** on the next step (measured: Chrome cold start averages **3.69s · 100% success** vs 5.80s with `async: true`). Use **`async: true`** for warm starts / deep-link switches or when immediately followed by **`a11y_wait_for_node`**.
   - For soon-to-appear buttons/fields, combine wait+action in 1 turn with `a11y_click_node(..., wait_ms: 3000)` or `a11y_set_text(..., wait_ms: 3000)`, or wait via `a11y_wait_for_node` (`40ms` event-driven). `a11y_click_node` defaults to `fallback_tap: true` for automatic coordinate tap fallback.
3. **1-Action Form Submit (`set_text` + `click`) & Conditional Batch (`a11y_batch`, up to 50 Steps)**  
   - When filling an input and immediately tapping a button, pass **`then_click_text` / `then_click_desc` / `then_click_resource_id` / `then_click_node_id`** (plus optional `then_click_wait_ms`, `diff_wait_until`/`diff_wait_gone`) directly to **`a11y_set_text`** to finish input + click + result diff in 1 call.
   - Group multi-step sequences (up to **50 steps**, 60s) into **`a11y_batch`** (`return_final_tree: true`, `diff_wait_until`/`diff_wait_gone`). Each step supports **`if_text` / `if_desc` / `if_resource_id` / `if_not_text` / `if_wait_ms`** branching and **`optional: true`** ("click if present, else skip") with zero intermediate settle delay (`include_diff: false`, `wait_ms: 0`).
   - **Copy Button + Clipboard in 1 Call**: Use `a11y_click_node(..., return_clipboard: true)` to eliminate a separate `a11y_clipboard_get` round-trip. Inside **`a11y_batch`**, combine multiple `a11y_click_node(return_clipboard: true)` or `a11y_clipboard_get` steps to collect all values in the response's **`clipboards`** array in 1 turn.
   - On bottom-sheet WebViews where swipe gestures dismiss the sheet, use **`a11y_scroll(direction="down"|"up")`** (`ACTION_SCROLL_FORWARD`/`BACKWARD`, ~0.2s). For large 20–50 step batches, pass **`errors_only: true`** to compact the response. Use **`a11y_read_list`** for scrollable list extraction.
4. **Standalone Screen Reads (`unchanged` Summary) & 1-Turn Finish (`finish: true`)**  
   - For an initial screen inspection, prefer `a11y_dump(format="compact", diff=true)`. Pass **`package_name`** (e.g. `"com.kakao.talk"` or `"foreground"`) or **`exclude_systemui: true`** to strip SystemUI/Edge panels, and **`max_nodes`** on dense screens. Even when `unchanged: true`, the response includes **`node_count`** and a recent **`summary`** (up to 20 lines), so re-calling with `diff=false` is unnecessary. When screenshots are needed, use `format: "webp"` or `return_screenshot: true` (default 720px JPEG q=70).
   - Always pass **`finish: true`** on your final control call (releases screen lease, stops edge lighting, triggers completion feedback, and skips trailing `ui_diff`). Pass **`finish: true, close_vd: true`** to also close the Virtual Display in the same turn.

---

## 3. Display Modes, Safety & Routine Rules

- **Respect App UI Display Settings**: `a11y_launch_app` and `a11y_open_url` automatically follow the display mode (`virtual` / `desktop` / `main`) and VD window mode (`on` / `pill` / `bubble` / `off`) configured in the app UI. Do not override VD visibility via `a11y_virtual_display_visibility` unless explicitly requested by the user. Dual Messenger / Work Profile apps can be targeted with `user_id` (e.g. `user_id=95`), and `a11y_inspect_deeplinks` inspects registered deep-link schemes.
- **Multi-Virtual-Display & Parallel Headless Execution (`a11y_virtual_display_create` · `a11y_virtual_display_list`, Full + Shizuku)**:
  - When the user asks to run apps in parallel or in a headless background display (even while the app UI default mode is `main`), call **`a11y_virtual_display_create`** (default 3, configurable **2–8 extra headless VDs** in app UI, up to **9 total** including primary; optional `label`, `package_name`, `width`, `height`, `dpi`, `desktop_mode`) and use the returned **`display_id`** on **`a11y_launch_app`** and UI tools (`a11y_dump`, `a11y_click_node`, `a11y_screenshot`, `a11y_set_text`, `a11y_tap`, `a11y_batch`, `a11y_ocr`, etc.) to target that display independently.
  - Inspect active sessions with **`a11y_virtual_display_list`**, and clean up with **`a11y_virtual_display_close(display_id=...)`** or **`a11y_virtual_display_close(close_all=true)`**.
  - **Same-Package `singleTask` Caveat**: Android's single-task model prevents most apps from running two instances of the **same package** simultaneously across displays (launching the same package on another display moves its existing task instead), unless a separate Android profile (`user_id`, e.g. Dual Messenger / Work Profile) is used.
- **Manual Intervention (`a11y_guide_user`) & Screenshot Protection**:
  - For CAPTCHA, 2FA, or biometrics, call `a11y_guide_user` to show a pass-through pointer and draggable instruction banner (`title`, `message`, `pointer_label`, `banner_x`/`banner_y`/`banner_position`).
  - **Auto-Complete on Screen Change**: Pass `watch_gone` (e.g. `"Confirm fingerprint"`) or `watch_text` (e.g. `"Charge Complete"`) so `a11y_guide_user` automatically completes (`completed_by: "watch_gone" | "watch_text"`) as soon as the screen transitions — including Display 0 system biometric prompts during VD sessions.
  - **Compact Banner · In-Place Update · Async Mode**: Use `compact: true` for brief prompts, `keep_open: true` + `action: "update"`/`"close"` for flicker-free multi-step guides, and **`async: true`** (or `action: "start"`) + **`action: "status"`** (`showing` / `completed` / `cancelled` / `timeout`) to avoid HTTP/routine timeouts.
  - **Save Vision Tokens — On-Device OCR First (`a11y_dump` → `a11y_ocr(from_screen=true)` → `a11y_screenshot`)**: When encountering image banners, coupon popups, custom views, or WebViews with empty `a11y_dump` text, call **`a11y_ocr(from_screen=true)`** before `a11y_screenshot`. Google Play Services ML Kit v2 on-device OCR (`kor` default / `eng`·`latin` / `jpn` / `chi` / `hin`·`devanagari`) returns text and **exact screen tap coordinates (`lines[].bounds`, `lines[].cx`, `lines[].cy`)** as compact JSON with zero image tokens, letting you call `a11y_tap(cx, cy)` immediately. (If the first call returns `ocr_module_downloading`, retry in 5–10s.)
  - `a11y_screenshot` masks password fields by default (`mask_passwords: true`) and should be reserved for visual-only checks (unlabeled icons, colors, photos, CAPTCHAs). When you only need pixel color/brightness at specific coordinates (button state, badge, boundary), prefer zero-image-token **`a11y_pixel_color`** (up to 512 coordinates in `points`, `radius` averaging + `luma`/`min_luma`). For region OCR, use `a11y_ocr(from_screen=true, crop={...})` or `a11y_screenshot(crop={...}, ocr=true, return_image=false)`. For full-res crop saving, pass `save_path` + `return_image: false`.
- **Safety Guards**: Never attempt to bypass `RiskGuard` (blocks sensitive financial/destructive actions) or app blocklists — report clearly to the user. Stop immediately if the user triggers the Volume-Down ×3 kill switch.
- **Standalone Routines (`goja` JS) & Screen Lease Policy**: Inside local scripts, `include_diff` defaults to `false`. Per-routine `display_mode` supports `default`, `virtual`, `desktop`, `main`, **`headless`** (auto-creates & cleans up a dedicated portrait headless VD and auto-injects `display_id` into UI/app calls with zero script changes; exposed as `env.display_id`), and **`headless_desktop`** (1920×1080 headless VD). Non-screen routines (`display_mode: "default"`) run immediately without acquiring the screen lease. For screen routines, **trigger (`trigger:*`) conflicts skip immediately without consuming `one_shot`/cooldown**, and **scheduled (`schedule`) conflicts wait up to 60s**. See [`docs/ROUTINES.md`](./ROUTINES.md) for full specs.
- **Remote-Safe Unattended Self-Update (`a11y_self_update`)**: For remote/headless devices, call `a11y_self_update({"check_only": true})` first to inspect `current_version`, `latest_version`, `update_available`, and `shizuku_ready`. Calling `a11y_self_update({})` (optional `force`, `delay_sec` 1–10) pre-verifies Shizuku, downloads the matching Full/Lite APK, validates ZIP/`classes.dex`/package/version and **signing certificate match**, stages to `/data/local/tmp`, returns `status: "update_scheduled"` over HTTP first, and runs a `setsid`-detached atomic `pm install -r` that automatically restores `McpAccessibilityService`, `McpBridgeService`, and `MainActivity`.
- **On-Device Local LLM & Always-On Whisper Voice (`a11y_local_llm` · Unified Agent/Vision Tab)**: Supports Observation-First screen dumps (`node_id`), app-launch settle waits, automatic Text/Vision (VLM) mode switching, and offline `whisper.cpp` voice commands (Base/Small/Turbo, ARMv8.2 FP16+DotProd + dynamic `audio_ctx`) via floating capsule overlay.
- **On-Device Local LLM (`a11y_local_llm` · `llama.cpp` Vulkan → OpenCL → CPU)**: Download any of 9 recommended GGUF models (Hammer 2.1 1.5B/3B, mcp-dispatch Qwen3 1.7B, Qwen 3 1.7B/4B, Qwen 2.5 1.5B, EXAONE 3.5 2.4B, Gemma 4 E2B/E4B, or custom GGUF) in **`[Settings → Local LLM]`** for zero-token offline inference (Vulkan → OpenCL → CPU fallback, lazy load + idle auto-unload). Call **`call("a11y_local_llm", { action: "generate", system, prompt, max_tokens, temperature, json })`** from MCP or `goja` routines for notification classification, JSON extraction, or popup triage. Use **`action: "agent"`** (`prompt`, `max_steps` 1–30, default 6) to run an autonomous on-device agent loop over all registered `a11y_*` tools (core 15 schemas + full catalog + `a11y_find_tools` on-demand schema lookup, excluding recursive `a11y_local_llm`). Check status via `action: "status"` and free memory via `action: "unload"`.

---

## 4. Copy-Paste AI System Prompt

Paste this block into your AI agent's system prompt or session start message:

```text
Follow these rules when controlling Android via A11yMCP.
(Full reference: https://github.com/djjproject/a11ymcp/blob/master/docs/AI_GUIDE.md)

0. Reuse Saved Routines First: Before driving UI manually, check saved_routines in a11y_device_status or a11y_automation_list. If a matching routine exists, run it in 1 turn via a11y_automation_run.
1. Keep-Alive, Gzip & Lightweight ui_diff: Use HTTP/1.1 Keep-Alive and Accept-Encoding: gzip. Reuse ui_diff from action/launch responses (default diff_interactive_only=true; set diff_max_nodes on dense screens; pass false only when static text is needed) instead of calling a11y_dump again. For heavy app cold starts (e.g. Chrome), call a11y_launch_app/a11y_open_url(include_diff=false) first, then use diff_wait_until/diff_wait_gone; use async=true only for warm starts or when immediately followed by a11y_wait_for_node.
2. Early Exit on WebView Loading & 1-Turn Waits: On slow screens, use diff_wait_until (target text) or diff_wait_gone ("Loading...", etc.) instead of fixed delays (max 10000ms). Combine wait+action with a11y_click_node(..., wait_ms=3000) or a11y_set_text(..., wait_ms=3000).
3. Stable Keys (@xxxxxxxx), On-Device OCR First, 1-Action Forms & Conditional Batch: Prefer stable_key (@xxxxxxxx) or resource_id/text, and read screen_summary on failures instead of re-dumping. For text-empty image banners/popups/WebViews, call a11y_ocr(from_screen=true, lang="kor"|"eng"|"jpn"|"chi"|"hin", optional crop={...}) to get text + tap coords (lines[].cx, cy) before spending image tokens on a11y_screenshot. Use a11y_set_text(then_click_*) for fill+submit, a11y_click_node(return_clipboard=true) for copy+read, a11y_batch (up to 50 steps, if_text/if_not_text/optional/errors_only=true, clipboards[]) for multi-step flows, and a11y_scroll(direction="down"|"up") for bottom-sheet WebViews.
4. Filtered Standalone Dumps & 1-Turn Finish: For initial reads, call a11y_dump(format="compact", diff=true, package_name="foreground" or target pkg, optional max_nodes) to exclude SystemUI/Edge panels (unchanged still includes summary). Always pass finish=true on the final control call (plus close_vd=true to close VD). If routine_suggestion appears, use a11y_ai_traces(suggest_routines=true) to save repeated patterns as routines.
5. Fast Mode User Interaction, Mode Switching & Return Rules:
   - Collect choice/approval/input on-device: Call a11y_dialog_choice / a11y_dialog_confirm / a11y_dialog_input (input_type: text|multiline|number|decimal|phone|password|pin|email|url; omit bring_to_front=false so it overlays the current app without switching to A11yMCP and without Shizuku).
   - Hand off manual screen interaction (CAPTCHA, OTP, secure keypad, login): Call a11y_handover(reason="...", timeout_sec=120) — returns control with fresh ui_diff once the user taps Done.
   - Pointer guidance / auto-detect transition / multi-step guide: Call a11y_guide_user(title, message, watch_gone/watch_text, async=true + action="status" for long waits).
   - Need full toolset while in Fast Mode (26 tools): Call a11y_set_tool_mode(mode="default"), refresh tools/list, then switch back with mode="fast" when done.
   - Finish & return: Pass finish=true (close_vd=true for VD). Return to the previous app via a11y_launch_app(package_name=prev_pkg, include_diff=false, finish=true) or to A11yMCP via a11y_return_to().
6. On-Device Local LLM (a11y_local_llm): Inside standalone goja routines, use call("a11y_local_llm", {action:"generate", system:"...", prompt:"...", max_tokens:128, temperature:0.2, json:true}) for zero-API classification/extraction, or action:"agent" (prompt, max_steps=1..30) for autonomous on-device tool control (status/unload supported; switch to mode="default" first if in Fast Mode).
7. Remote Self-Update (a11y_self_update): Check with a11y_self_update({check_only:true}); apply unattended updates via a11y_self_update({}) when shizuku_ready=true (pre-verifies APK signature and auto-restores AccessibilityService + McpBridgeService).
8. Multi-VD Parallel Headless Execution (Full + Shizuku): For headless/parallel app requests, call a11y_virtual_display_create (default 3, configurable 2–8 extra in app UI) and pass the returned display_id to a11y_launch_app and UI tools (a11y_dump, a11y_click_node, a11y_screenshot, etc.); list via a11y_virtual_display_list and clean up via a11y_virtual_display_close(display_id=... or close_all=true). Note: avoid launching the same package on two displays at once (Android singleTask moves the existing task unless a different user_id is used).
```

---

## 5. Detailed Documentation

- **[131 MCP Tools Reference (`docs/TOOLS.md`)](./TOOLS.md)** — Full (131) / Lite (90) tool list and parameters
- **[REST API & Notification Webhook (`docs/API.md`)](./API.md)** — `/api/*` HTTP endpoints and HMAC-signed Webhook spec
- **[Automation Routines Guide (`docs/ROUTINES.md`)](./ROUTINES.md)** — `goja` JS runtime API, bundle JSON import, Automate `.flo` conversion rules

## Fast Execution, Stabilization & Built-in WebView (`v2026.12.20-19 ~ 20`)
- **Prefer `a11y_webview` for Unauthenticated Web Lookups**: Instead of Chrome cold starts (3–5s), call `a11y_webview(action="open", url="...")` to extract page `text` and `links` in ~1s. Also supports `click`, `eval`, `show_popup`, and `close`. (Use `a11y_open_url` + Chrome VD when logged-in sessions are needed.)
- **Splash & Loading Waits**: `a11y_launch_app` and `a11y_open_url` enable `wait_settled=true` (auto-pass splash/gateway screens) by default. Add `wait_loading=true` (also on `a11y_click_node`) to wait until spinners disappear.
- **Diagnostics & Focus Summary**: `a11y_dump(format="compact")` attaches `diagnostics` (`active_application_unreadable`, `roots_empty`, `window_off_display`, `hierarchy_truncated`) only when anomalies occur, and `focus` (`editable`, `password`, `resource_id`, `text`) only when an input is focused. Check `a11y_screenshot` error codes (`secure_window`, `rate_limited`, `invalid_display`, `timeout`) to avoid pointless retries.
- **3 MCP Security Guards & Routine Bypass**: Risk Action Guard, Sensitive Action Confirmation, and App Screen Capture Protection (under the `Safety` tab) apply only to external MCP calls by default; local/scheduled/triggered routines bypass them unless the user enables `Apply guards to routines`. When Sensitive Action Confirmation is ON, `a11y_click_node` may return `error_code: "user_declined"`.
- **Result Summary Sheet (`a11y_result_sheet`)**: Display long summaries, coupon lists, or routine reports in a non-blocking bottom sheet with a top-right `✕` close button (auto-falls back to a notification if overlay permission is unavailable; not included in Fast Mode's 26 tools).
- **CAPTCHA / OTP / Secure Keypad Handover (`a11y_handover`)**: Call `a11y_handover(reason="Please complete the CAPTCHA", timeout_sec=120)` to show a non-blocking top banner; control returns immediately with optional `ui_diff` when the user taps `[Done (Resume AI)]` (included in Fast Mode).

### Fast Mode (Ultra-Compact Schema) & User Interaction Rules (`v2026.12.21-09 ~ 15`)
- **All Display Modes Supported**: Fast Mode (`tool_mode: "fast"`) works across `main`, `virtual`, and `desktop` display modes.
- **Compact Schema & Indexed Tree**: Exposes 26 core tools with minimal required parameters, formats `a11y_dump`/`ui_diff` as ultra-compact indexed lines (`1005:C "Store Name | Free Delivery | Open"`, `exclude_systemui=true`, `max_nodes=60`), and uses shortened settle waits (`settle_ms` ≤ 120ms, splash ≤ 600ms). Child texts inside clickable cards are auto-merged so you can tap directly with `a11y_click_node(node_id=1005)`. Call `a11y_dump(interactive_only=false)` only if you need non-card static text.
- **Choosing Between the 3 Fast Mode User Interaction Tools**:

| Scenario | Recommended Tool | Behavior & Advantage |
| :--- | :--- | :--- |
| **Collect a choice, approval, or text/number value** (e.g. menu item, payment confirm, quantity) | `a11y_dialog_choice`<br>`a11y_dialog_confirm`<br>`a11y_dialog_input` | With `bring_to_front` omitted (`false`), displays immediately as an overlay popup over the active app **without switching to A11yMCP and without Shizuku**, returning structured JSON |
| **Temporarily hand screen control to the user** (e.g. CAPTCHA, OTP, secure keypad, login) | `a11y_handover` | Shows a non-blocking top banner; returns control with fresh `ui_diff` as soon as the user taps `[Done (Resume AI)]` |
| **Point to a screen location, auto-detect transition, or multi-step guidance** (e.g. fingerprint, highlight button) | `a11y_guide_user` | Pass-through pointer + multiline banner. Auto-completes via `watch_gone`/`watch_text` without tapping Done (use `async: true` + `action: "status"` for long waits) |

- **Finishing & Returning**: Pass **`finish: true`** (and `close_vd: true` for VD) on the final control call. Return to a prior app via **`a11y_launch_app(package_name=prev_pkg, include_diff=false, finish=true)`** or to A11yMCP via **`a11y_return_to()`**.
- **Autonomous Fast ↔ Full Switching (`a11y_set_tool_mode`)**: If a tool outside Fast Mode's 26 tools (routines, schedules, files, shell, SMS, etc.) is needed, call **`a11y_set_tool_mode(mode="default")`**, re-fetch `tools/list`, and switch back with **`a11y_set_tool_mode(mode="fast")`** afterward.

### Connection Troubleshooting (IPv6 & Tailscale Funnel Dual Ingress)
- **IPv6 Timeout**: If `*.ts.net` (Tailscale Funnel) hits `Connection timed out`, prefer **IPv4** (`curl -4` or Python `socket.AF_INET`) to avoid broken client IPv6 routes.
- **Partial Funnel Ingress Outage (Timeout / Empty Response / Transient 401)**:
  - Do **not** immediately assume the phone server is down or credentials expired. Tailscale Funnel typically publishes **2+ public IPv4 ingress IPs** in DNS, and a single ingress node can degrade independently.
  - Follow this recovery order:
    1. **Retry the same request once** (client may connect to another ingress IP).
    2. **Check `/health` per ingress IP**:
       ```bash
       # Resolve A records (e.g. dig +short <host>.ts.net A) and test each IP
       curl -4 -sS -m 5 --resolve <host>.ts.net:443:<IP_1> https://<host>.ts.net/health
       curl -4 -sS -m 5 --resolve <host>.ts.net:443:<IP_2> https://<host>.ts.net/health
       ```
    3. **Pin to the healthy IP** (`--resolve` or fixed IP) and continue the task.
    4. **Report a phone/tunnel outage only if all ingress IPs fail `/health`.**
- **When to Request Re-Pairing / New OTP**: Only ask the user to re-pair or issue a new OTP when all ingress IPs fail to connect or a healthy ingress repeatedly returns `401`.
