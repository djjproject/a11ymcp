# A11yMCP — MCP Streamable HTTP, REST API & Notification Webhook

Include `Authorization: Bearer <token>` or `X-OTP: <8-digit>` in all `/mcp` and `/api/*` requests.

## MCP Streamable HTTP (`2025-03-26`)

- **`POST /mcp`** — JSON-RPC 2.0 requests (`initialize`, `tools/list`, `tools/call`, `resources/list`, `resources/read`, `notifications/*`).
  - `initialize` negotiates protocol version (`2025-03-26` / `2024-11-05` backward-compatible) and returns the `Mcp-Session-Id` response header.
  - `notifications/*` requests return `202 Accepted`.
  - Standard tools return `application/json` immediately. Sending `Accept: text/event-stream` on long-running tools (`a11y_local_llm(action="agent")` or calls with `_meta.progressToken`) streams `notifications/progress` with 15s keepalives over SSE.
- **`GET /mcp`** (`Accept: text/event-stream`) — Server→client SSE stream (25s keepalive, pushes `notifications/tools/list_changed`). Sending `Mcp-Session-Id` + `Last-Event-ID` replays missed events from the per-session ring buffer (last 200 events).
- **`DELETE /mcp`** (`Mcp-Session-Id`) — Terminates the MCP session and closes active SSE streams (`204 No Content`).

## REST API

**Health Check** · `GET /health`
```text
(No authentication required)
```

**Mint Pairing Token** · `POST /auth/pair`
```json
{"otp": "12345678", "client_name": "n8n"}
```

**Launch App** · `POST /api/launch` (aliases: `package_name`, `package`, `pkg`)
```json
{"package_name": "com.example.app"}
```

**Dump UI Tree** · `GET /api/dump`
```text
(No parameters)
```

**Click Node by Text/ID** · `POST /api/click`
```json
{"text": "OK"}
```

**Tap Coordinates** · `POST /api/tap`
```json
{"x": 360, "y": 780}
```

**Swipe** · `POST /api/swipe`
```json
{"x1": 360, "y1": 1200, "x2": 360, "y2": 400, "duration_ms": 300}
```

**Input Text (+ Submit)** · `POST /api/text`
```json
{"text": "search query", "submit": true}
```

**Navigation / Key Action** · `POST /api/key`
```json
{"action": "back"}
```

**Screenshot (PNG Base64)** · `GET /api/screenshot`
```text
(No parameters)
```

**Read Active Notifications** · `GET /api/notifications`
```json
{"package_name": "com.kakao.talk", "limit": 20}
```

## Notification Webhook (Real-Time Push)

Configure a target URL (`http://` or `https://`) under `Settings → Permissions & Policy → Notification Webhook` to receive `POST` JSON payloads whenever notifications arrive.  
When built-in Tailscale (`tsnet`) is active, internal `*.ts.net` and `100.x.x.x` endpoints are also reachable directly. If a secret key is configured, requests include `X-A11yMCP-Signature: sha256=<HMAC-SHA256>`.

```json
{
  "event": "notification",
  "id": "notification_unique_key",
  "package": "com.kakao.talk",
  "app": "KakaoTalk",
  "title": "Sender Name",
  "text": "Message body",
  "room": "Chat room name",
  "timestamp": 1734527954000,
  "replyable": true,
  "reply_key": "reply_key_token"
}
```

## AI Agent Connection & Pairing Prompt (HTTP-Only Agents)

For AI agents that only have HTTP tools (`curl`, `fetch`, etc.), replace `<node>.<tailnet>` and `<12345678>` and paste this prompt:

```text
You are an AI agent connected to the A11yMCP server running on my Android smartphone.
First pair/authenticate with the info below, fetch the available tools, and then follow my instructions.

- Server Base URL: https://<node>.<tailnet>.ts.net
- Pairing OTP (8 digits): <12345678> (auto-allowed for 5 minutes after generation even if the general auth gate is OFF)

[Step 1: Pair & Mint Bearer Token]
POST https://<node>.<tailnet>.ts.net/auth/pair
Content-Type: application/json
Body: {"otp": "<12345678>", "client_name": "AI Agent"}
-> Save the "token" value from the JSON response. (Skip if you already have a token.)

[Step 2: List Enabled MCP Tools]
POST https://<node>.<tailnet>.ts.net/mcp
Headers: Content-Type: application/json, Authorization: Bearer <token>
Body: {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}

[Step 3: Call a Tool]
POST https://<node>.<tailnet>.ts.net/mcp
Headers: Content-Type: application/json, Authorization: Bearer <token>
Body: {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"<tool_name>","arguments":{...}}}

[Operating Rules]
1. Never guess app package names — query them with `a11y_list_apps` first.
2. **Display Mode & Cleanup**:
   - Unless instructed otherwise, run apps in **Virtual Display (`virtual`)** to avoid disturbing the main screen, and close it with `a11y_virtual_display_close` (or `close_vd: true`) when done. For parallel headless execution (Full + Shizuku), create up to 3 extra displays via `a11y_virtual_display_create`, list them via `a11y_virtual_display_list`, pass `display_id` to target tools, and close with `a11y_virtual_display_close(display_id=... | close_all=true)`.
   - Always include **`"finish": true`** on your final tool call to release the screen lease, stop edge lighting, and trigger completion feedback in one turn.
   - If asked to inspect a screen I already have open, do not `force_stop` the app.
   - Return to the previous app only when operating directly on `main` (`display_id: 0`).
3. **Token & Latency Optimization**:
   - Use `a11y_dump({"format":"compact"})` by default (`diff: false` on screen change/first dump, `diff: true` on consecutive actions on the same screen).
   - Prefer **`clickable: true`** nodes with `a11y_click_node`, falling back to `a11y_tap` on center `bounds` only if needed.
   - Use `a11y_batch` for multi-step sequences, `a11y_read_list` for scrollable lists, and `a11y_wait_for_node` for appearing elements.
   - Reserve `a11y_screenshot` for visual-only custom views where the accessibility tree is unavailable.
4. **Browser & Search Edge Cases**:
   - Use `a11y_set_text({"submit": true})` or `a11y_global_action({"action": "enter"})` to submit searches.
   - If Chrome's URL bar (`#url_bar`) becomes unresponsive, force-stop and relaunch. If GPS ("My location") does not resolve inside VD, search by region name directly.
5. **Approval Policy**:
   - Before irreversible actions (payments, order confirmation, transfers, deletion, SMS/calls), ask for confirmation in chat (or via `a11y_dialog_confirm` inside a `goja` routine).
6. **Routines, Schedules & Unified Triggers**:
   - For recurring or always-on automations, inspect `a11y_script_api` first, then use `a11y_automation_save` / `a11y_schedule_create` / `a11y_trigger_save` (13 sources `WHEN` OR + 8 conditions `AND IF` AND/OR).
   - Log every branch with `log(...)`, preserve existing `description` when editing, and call shared routines via `runRoutine()`.
7. **Shizuku Recovery**:
   - On Full edition, if `lite_fallback: true` or Shizuku is `OFF`, try `a11y_shizuku_control({"action":"start"})` first.
8. Once paired, call `a11y_device_status` to briefly report device state and wait for my next instruction.
```
