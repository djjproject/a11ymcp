# A11yMCP Automation Routines Guide (`goja` JavaScript)

A11yMCP embeds the **`goja` (ES5.1 / ES6+ JavaScript)** runtime so verified automation routines run standalone on-device with zero AI tokens.  
Since the app's `Routines` tab provides `Edit` and `Import (JSON)`, create new routines using either method:

- **Method 1 (Recommended)**: Give your requirements—or an existing **Automate (`.flo`) / Python (`.py`)** file—to a connected AI agent to convert into `goja` JS → test via `a11y_script_run` → save via `a11y_automation_save`.
- **Method 2**: Author a bundle JSON and import it via **`Import`** in the top-right of the `Routines` tab.

---

## 1. Runtime Specs & Limits

| Item | Limit / Default | Notes |
| :--- | :--- | :--- |
| Script Engine | `goja` (ES5.1 / ES6+) | Python cannot run directly (convert to JS) |
| Code Size Limit | Max **512KB** (UTF-8) | Returns `code exceeds 512KB limit` if exceeded |
| Timeout (`timeout_sec`) | Default `0` (unlimited) or `>= 5` | Specified in seconds |
| Log Buffer (`log(...)`) | Max **200 lines** (last 50 cached in app) | Visible in run result and app Logs tab |
| Persistent KV (`getVar`/`setVar`/`listVars`) | **SQLite (unlimited keys/size)** | On-demand RPC per key; persists across runs |
| Subroutine Nesting (`runRoutine`) | Max depth **8** | Runs in the same `goja` context (no deadlock) |
| Concurrency | **Serialized** (`EXEC_LOCK`) | One script/routine executes at a time |
| Pause State | Blocked when `McpHttpServer.isPaused()` | Returns `paused`; Volume-Down ×3 aborts immediately |
| Screen Lease (`ScreenLeaseManager`) | **Auto-detects screen routines** | Non-screen routines run immediately; trigger conflicts skip immediately; scheduled conflicts wait up to 60s |

---

## 2. Built-In Global Functions (`a11y_script_api`)

| Signature | Description |
| :--- | :--- |
| `call(toolName, args?)` | Synchronously calls an MCP tool and returns the parsed JSON object. |
| `runRoutine(idOrName, args?)` | Synchronously executes another saved routine in the same `goja` context (no deadlock, max depth 8). |
| `sleep(ms)` | Sleeps for `ms` milliseconds; wakes immediately on stop or `VolumePause`. |
| `log(...items)` | Appends to the execution log (max 200 lines). Recommended in every branch (`if`/`else`/`catch`). |
| `getVar(key, defaultVal?)` | Reads a value from persistent SQLite KV storage, returning `defaultVal` if missing. |
| `setVar(key, value)` | Stores a JSON-serializable value in persistent KV storage. |
| `delVar(key)` | Deletes a key from persistent KV storage. |
| `listVars(query?)` | Lists variable keys (`string[]`) stored in persistent KV storage. |
| `nowMs()` | Returns current Unix epoch time in milliseconds (`number`). |
| `waitForText(text, timeoutMs?)` | Shorthand wrapper for `a11y_wait_for_node`. |
| `env` | Read-only metadata object: `{ flavor, run_id, source, display_mode, display_id, args }` |

### `env` Fields
- `flavor`: `"full"` or `"lite"`
- `run_id`: Current execution ID (e.g. `"run_a1b2c3d4e5f6"`)
- `source`: Trigger source (`"ai"`, `"user"`, `"schedule"`, `"trigger:*"`, etc.)
- `display_mode`: Active display mode (`"virtual"`, `"desktop"`, `"main"`, `"headless"`, `"headless_desktop"`)
- `display_id`: Bound dedicated headless virtual display ID (`integer`) when `display_mode` is `"headless"` or `"headless_desktop"`, otherwise `null`
- `args`: Arguments object passed via `a11y_automation_run` or `runRoutine` (`{}`)

---

## 3. Blocked Recursive Tools (`blocked_recursive_tools`)

To prevent infinite recursion and deadlocks, `call(...)` inside routines blocks these 7 tools by default (configurable in **Automation → Routine Settings**; `a11y_schedule_update` is allowed by default):

- `a11y_script_run`
- `a11y_automation_run` *(always use `runRoutine()` to call another routine)*
- `a11y_automation_save`
- `a11y_automation_delete`
- `a11y_schedule_run_now`
- `a11y_schedule_create`
- `a11y_schedule_delete`

---

### 3.1 Screen Lease & Conflict Policy by Execution Source

A11yMCP uses **`ScreenLeaseManager`** to prevent external AI agents and local routines from fighting over the screen.

#### How Screen Routines Are Auto-Detected
A routine is classified as a **screen routine** (acquiring the screen lease) if any of the following hold:
1. Its code references any screen read/control MCP tool (`a11y_dump`, `a11y_screenshot`, `a11y_pixel_color`, `a11y_wait_for_node`, `a11y_ocr`, `a11y_tap`, `a11y_double_tap`, `a11y_multi_tap`, `a11y_tap_sequence`, `a11y_long_press`, `a11y_swipe`, `a11y_pinch_zoom`, `a11y_click_node`, `a11y_set_text`, `a11y_scroll`, `a11y_scroll_to`, `a11y_global_action`, `a11y_launch_app`, `a11y_open_url`, `a11y_force_stop_app`, `a11y_set_display_mode`, `a11y_virtual_display_visibility`, `a11y_virtual_display_create`, `a11y_virtual_display_close`, `a11y_handover`, `a11y_guide_user`, `a11y_batch`, `a11y_wake_screen`, `a11y_read_list`, `a11y_return_to`, `a11y_notification_click`).
2. It calls `waitForText(...)` or `runRoutine(...)` *(conservatively treated as screen-using since a subroutine may touch the screen)*.
3. Its `display_mode` is explicitly set to something other than `"default"` (`"virtual"`, `"desktop"`, `"main"`, `"headless"`, `"headless_desktop"`).

> **Non-screen routines**: Background routines (HTTP requests, `getVar`/`setVar`, notification reads/sends, battery/device status, clipboard/file ops) do **not** acquire the screen lease and run immediately even while an AI or another routine is using the screen. *(If a dynamically constructed tool name invokes a screen tool at runtime, the lease is checked then and returns `busy` on conflict.)*

#### Behavior When Screen Is Busy (`env.source`)

| Source (`env.source`) | Behavior on Screen Conflict | Notes |
| :--- | :--- | :--- |
| **Trigger (`trigger:*`)** | **Skips immediately** (`ok: false, skipped: true, error_code: "busy"`) | Skipped before firing, so **`one_shot`, `cooldown`, `once_per_day`, and `trigger_count` are NOT consumed** |
| **Schedule (`schedule`)** | **Waits up to 60s** (0.5s polling) and runs once the lease clears | Does not hold `EXEC_LOCK` while waiting; fails with `busy` after 60s |
| **Manual (`user`)** | **Preempts immediately** if AI holds an idle lease (`inFlight=false`), or waits up to **3s** if a tool call is in-flight | Shows toast on failure; auto-ensures local MCP server & `libtsnet.so` |
| **AI (`ai`)** | Passes without deadlock if the same AI client holds the lease; otherwise returns `busy` immediately | Applies to both `a11y_script_run` and `a11y_automation_run` |

#### Design Best Practices
- **Keep `display_mode: "default"` on non-screen routines**: Setting `virtual`/`main` (or mentioning screen tool names in comments) forces a background routine to acquire the screen lease unnecessarily.
- **Separate non-screen trigger routines**: Keep fast logging/filtering triggers independent from screen subroutines so they never stall or skip during screen sessions.

---

## 4. `a11y_automation_save` Parameters

| Parameter | Type | Required | Description |
| :--- | :--- | :---: | :--- |
| `id` | `string` | Optional | Existing routine ID to update (e.g. `auto_9f8e7d6c`). Omit to create a new routine |
| `name` | `string` | Recommended | Display name in the app |
| `description` | `string` | Optional | Routine description *(preserve existing `description` when editing)* |
| `code` | `string` | Required | `goja` JS code verified with `a11y_script_run` |
| `timeout_sec` | `integer` | Optional | `0` (unlimited, default) or `>= 5` |
| `tags` | `string[]` | Optional | Tags for filtering/search |
| `display_mode` | `string` | Optional | Per-routine display mode: `default` (app setting), `virtual`, `desktop`, `main` (restored after run), `headless` (auto-creates/closes dedicated headless VD + auto-routes UI/app calls), or `headless_desktop` (1920×1080 headless VD) |

### Routine MCP Tools
- `a11y_script_api`: Inspect built-in API signatures, blocked tools, and examples
- `a11y_script_run`: Test-run JS code before saving (`code`, `timeout_sec?`, `vars?`)
- `a11y_automation_list`: List saved routines (`include_code?: boolean`)
- `a11y_automation_save`: Create or update a routine
- `a11y_automation_run`: Run a saved routine (`id`, `args?`)
- `a11y_automation_delete`: Delete a routine (`id`)
- `a11y_automation_stop`: Force-stop a running script/routine

---

## 5. Reading & Decoding Automate `.flo` Files

Automate `.flo` exports use a **proprietary binary serialization format** (not JSON/XML). Always decode the binary structure before converting to `goja` JS:

### 5.1 Parsing `.flo` with `automate-flo`
- Use **`parse_flow(data: bytes)`** from the Python `automate-flo` package (there is no `read_flow` function).
- `automate_flo.format.REGISTRY` only includes basic blocks and expressions (`1`, `102`, `104`, `106`). Real `.flo` files often include unregistered block/expression `type_id`s—**register missing `type_id`s in `REGISTRY` before calling `parse_flow()`** to avoid `NotImplementedError: Unknown/unhandled type id ...`.
- Blocks like `FlowStart` (`1173`) and `Fork` (`1060`) read raw `u8` values mid-stream; match them exactly with `ByteReader.read_u8()`, `read_uvarint()`, and `read_svarint()`.
- `Decision` blocks (`Interact`, `InteractTouch`, `Inspect`, `DialogConfirm`, `DialogChoice`, `DialogInput`, `ExpressionDecision`) branch via **`on_positive` (YES) / `on_negative` (NO)** instead of `on_complete`—trace both edges when reconstructing control flow.

### 5.2 Common `.flo` Block `type_id` Mapping

| `type_id` | Automate Block | Key Fields / Behavior | A11yMCP `goja` JS / App Equivalent |
| :---: | :--- | :--- | :--- |
| `1050` | `DeviceUnlocked` | Lock state check (`continuity=0` immediate) | `call("a11y_device_status", {})` |
| `1060` | `Fork` | Parallel fiber (`onChildFiber`, `stopWithParent`) | Sequential routine or separate trigger/schedule |
| `1169` | `TimeAwait` | `timeOfDay` (sec since midnight), `weekdays` bitmask (Sun=1..Sat=64) | App **`Schedules`** tab (`a11y_schedule_create`) |
| `1173` | `FlowStart` | Invoke another flow (`flowUri`, `payload`) | `runRoutine("target_routine", args)` |
| `1191` | `NotificationInteract` | `[key, action, argX]` (`action=2` click) | `call("a11y_notification_click", ...)` |
| `1192` | `NotificationPosted` | Wait for notification (`packageName`, `title`, `varMessage`) | App **`Triggers`** tab or `a11y_get_notifications` |
| `1195` | `FiberStopped` | Wait for child fiber (`fiberUri`) | Synchronous return value of `runRoutine()` |
| `1229` | `Interact` | `action`: click=`16`, scroll=`4096`/`8192`, setText=`2097152`; global: back=`16777217`, home=`16777218`, recents=`16777219` | `a11y_click_node`, `a11y_scroll`, `a11y_set_text`, `a11y_global_action` |
| `1263` | `Catch` | Exception branch (`on_failure`, `failureMessage`) | JS `try { ... } catch (e) { log(String(e)); }` |
| `1278` | `Subroutine` | Internal subroutine (`entry`) | JS function or `runRoutine("shared_routine", args)` |
| `1325` | `InteractTouch` | `gesture` (1=tap, 2=long, 3=double, 4=swipe), `x0,y0,x1,y1` in **screen % (`0..100`)** | Convert % to px via `a11y_device_status` resolution, then `a11y_tap` / `a11y_swipe` |
| `1354` | `Inspect` | `package`, `xpath`, `result` | `call("a11y_dump", { format: "compact", diff: false })` / `waitForText()` |

### 5.3 Common `.flo` Value & Expression `type_id` Reference

| `type_id` | Meaning / Operator | Decoding |
| :---: | :--- | :--- |
| `16` | `IntObj` (integer literal) | `reader.read_svarint()` |
| `101` | Floating-point literal (`double`) | 8-byte big-endian IEEE 754 `double` |
| `110` / `130` / `121` | `+` / `*` / `/` | Binary expression `(a, b)` |
| `119` | `++` (string concat) | Binary expression `(a, b)` |
| `122` / `123` / `124` | `=` / `>=` / `>` | Binary comparison `(a, b)` *(`<`/`<=` are encoded by swapping operands)* |
| `111` / `136` | `&&` / `||` | Logical operator `(a, b)` |
| `120` | `cond(test, t, f)` | Ternary `(test, t, f)` |
| `137` | `sub(arr, idx)` | Array indexing `arr[idx]` |
| `317` / `329` / `333` / `346` | `join` / `replaceAll` / `split` / `substr` | String helpers *(Automate `split` uses Java regex)* |

### 5.4 Dumping `.flo` Structure in Python (Snippet)

```python
from pathlib import Path
from automate_flo.format import parse_flow, REGISTRY
from automate_flo.base import Action, Decision, IntermittentDecision

# 1) Register any missing type_ids in REGISTRY before parsing
data = Path("sample.flo").read_bytes()
blocks = parse_flow(data)

# 2) Print block index, class, outgoing edges, and fields
for idx, blk in enumerate(blocks):
    cls = type(blk).__name__
    edges = {}
    for attr in ("on_complete", "on_positive", "on_negative", "on_failure"):
        target = getattr(blk, attr, None)
        if target is not None:
            edges[attr] = blocks.index(target) if target in blocks else str(target)
    print(f"[{idx:03d}] {cls} | edges={edges} | fields={getattr(blk, 'fields', None)}")
```

### 5.5 `.flo` XPath & UI Pattern Conversion Notes
- **XPath attributes**: Convert `@android:id='@pkg:id/btn'`, `@android:contentDescription='Add'`, `@android:text='OK'` to `resource_id: "pkg:id/btn"`, `content_desc: "Add"`, `text: "OK"` (strip leading `@`).
- **Parent click (`/..`)**: Trailing `/..` indicates a non-clickable child inside a clickable parent; `a11y_click_node` automatically climbs to clickable ancestors.
- **Flutter `EditText`**: If the flow does `Interact(Click=16)` → `Delay` → `Interact(ACTION_SET_TEXT)`, focus the field with a click before `a11y_set_text`.
- **React Native back-stack & IME**: `(//android.widget.EditText)[last()]` avoids hidden back-stack inputs; inspect the active top screen with `a11y_dump`, and swipe in the upper half (`y = 24%..50%`) when the keyboard is open.
- **Percentage coordinates (`InteractTouch`)**: Convert `0..100` percentages to pixels using `Math.round(width * pct / 100)` from `a11y_device_status`.

---

## 6. Automate / Python (`.py`) → `goja` JS Mapping

| Python / Automate Pattern | `goja` JS Equivalent |
| :--- | :--- |
| `time.sleep(1.5)` | `sleep(1500);` |
| `print("msg", x)` / `logging.info(...)` | `log("msg", x);` |
| `datetime.now().strftime("%Y-%m-%d")` | `new Date().toISOString().slice(0, 10)` *(UTC)* |
| `time.time() * 1000` | `nowMs()` |
| Launch app (`am start`) | `call("a11y_launch_app", { package_name: "com.example.app", wait_package: "com.example.app" });` |
| Dump UI / inspect nodes | `call("a11y_dump", { format: "compact", diff: false });` *(JSON array via `{ format: "json", diff: false }` → `res.nodes` / `res.items`)* |
| Wait for text | `waitForText("OK", 5000);` |
| Click node | `call("a11y_click_node", { text: "OK" });` |
| Tap coordinates (fallback) | `call("a11y_tap", { x: 540, y: 1200 });` |
| Input text + submit | `call("a11y_set_text", { text: "query", submit: true });` |
| Persist state | `setVar("key", { count: 1 });` / `getVar("key", {})` |
| Shared subroutine | `runRoutine("shared_routine", { ... });` |
| User confirmation | `call("a11y_dialog_confirm", { title: "Confirm", message: "Proceed?" });` |
| Close Virtual Display | `call("a11y_virtual_display_close", {});` *(in `finally` if needed)* |

---

## 7. AI Agent Routine-Generation Prompt Template

```text
Convert the attached Automate (.flo) or Python (.py) script into an A11yMCP embedded goja JavaScript routine.

[Procedure]
1. If the input is a binary `.flo` file, do NOT read it as plain text—first decode blocks, expressions (type_id), and YES/NO branches using `automate-flo`'s `parse_flow()` per Section 5 of `docs/ROUTINES.md`.
2. Call `a11y_script_api` to verify built-in APIs and blocked tools, and call `a11y_list_apps` if any package name is uncertain.
3. Follow these rules in the converted code:
   - Use `call()`, `sleep()`, `waitForText()`, `getVar()`, `setVar()`, `nowMs()`, `runRoutine()`
   - Add `log(...)` in every branch (`if`/`else`/`catch`)
   - Prompt with `a11y_dialog_confirm` before irreversible actions (payments, orders, transfers, deletions, SMS/calls)
   - Never call recursive-blocked tools (`a11y_script_run`, `a11y_automation_run`, etc.)
   - Keep `display_mode: "default"` on non-screen background routines and avoid unnecessary screen tool references/`runRoutine` calls
4. Test-run via `a11y_script_run` and verify outputs/logs.
5. Save via `a11y_automation_save` (preserving `description` on updates) and summarize the saved routine name, ID, and `display_mode`.

[Source Python / Automate Code]
<Attach .flo or paste decoded flow / .py code here>
```

---

## 8. Practical Examples

### 8.1 Daily Check-In (Once-Per-Day Deduplication)
```javascript
const today = new Date().toISOString().slice(0, 10);
if (getVar("last_checkin") === today) {
  log("Already checked in today:", today);
  return { skipped: true, date: today };
}

log("Launching check-in app");
call("a11y_launch_app", {
  package_name: "com.example.app",
  wait_package: "com.example.app"
});
sleep(1200);

const w = waitForText("Check In", 5000);
if (!w || w.isError) {
  log("Check-in button not found", w);
  return { ok: false, reason: "button_not_found" };
}

const r = call("a11y_click_node", { text: "Check In" });
if (r && !r.isError) {
  setVar("last_checkin", today);
  log("Check-in succeeded:", today);
} else {
  log("Check-in click failed:", r);
}
return r;
```

### 8.2 Low-Battery Power Saver Guard (`display_mode: "default"`)
```javascript
const st = call("a11y_device_status", {});
log("Current battery:", st.battery_pct, "%");

if (typeof st.battery_pct === "number" && st.battery_pct < 20) {
  log("Below 20% -> enabling power saver");
  call("a11y_power_save", { enabled: true });
} else {
  log("Battery healthy -> no change");
}
return { battery_pct: st.battery_pct };
```

### 8.3 Using `env.args` and Shared Subroutine (`runRoutine`)
```javascript
const targetPkg = (env.args && env.args.package_name) ? env.args.package_name : "com.android.chrome";
log("Launching:", targetPkg, "display_mode:", env.display_mode);

try {
  call("a11y_launch_app", { package_name: targetPkg, wait_package: targetPkg });
  sleep(1000);
  const res = runRoutine("common_dismiss_popup", { max_retry: 2 });
  log("Subroutine result:", res);
  return { ok: true, targetPkg: targetPkg, sub: res };
} catch (e) {
  log("Error:", String(e));
  return { ok: false, error: String(e) };
} finally {
  if (env.display_mode === "virtual") {
    log("Closing Virtual Display");
    call("a11y_virtual_display_close", {});
  }
}
```

---

## 9. Manual File Import (`Routines` → `Import`)

The `Import` button (`AutomationBackupHelper`) requires a bundle JSON (`.a11ymcp` or `.json`) with top-level `"format": "a11ymcp_automation_bundle"` and a `"routines"` array (or a full backup `.zip`). *(Passing a bare routine object returns `Invalid .a11ymcp format`.)*

```json
{
  "format": "a11ymcp_automation_bundle",
  "version": 1,
  "type": "routine",
  "exported_at": "2026-12-19 15:00:00",
  "exported_at_ms": 1797660000000,
  "app_version": "2026.12.19-06",
  "routines": [
    {
      "id": "auto_example_01",
      "name": "Battery Check",
      "description": "Enable power saver when battery drops below 20%",
      "code": "const st = call('a11y_device_status', {}); const pct = st && st.battery ? st.battery.level : 100; log('Battery:', pct); if (pct < 20) call('a11y_power_save', { enabled: true }); return st;",
      "timeout_sec": 30,
      "display_mode": "default",
      "tags": ["battery", "utility"],
      "last_run_ms": 0,
      "last_duration_ms": 0,
      "last_status": "Idle",
      "last_logs": []
    }
  ],
  "scheduled_tasks": []
}
```

- Top-level `"format"` must be `"a11ymcp_automation_bundle"` with ≥ 1 object in `"routines"`.
- Matching `id` overwrites by default (or clones with a new ID depending on conflict option).
- `display_mode`: `default`, `virtual`, `desktop`, `main`, `headless`, or `headless_desktop`.
- Bundles may also include `"scheduled_tasks"`, `"notification_triggers"`, and `"script_vars"`.

---

## 10. Production Checklist & Best Practices

### 1) Import Schema & Stable IDs
- Always wrap even single-routine exports in `"format": "a11ymcp_automation_bundle"` + `"routines": [...]`.
- Keep a fixed `id` across revisions so re-imports update in place instead of creating duplicates.
- Prefix routine titles with a clear emoji (e.g. `🔋 Battery Briefing`) for fast visual scanning.

### 2) Defensive Array Unwrapping (`a11y_dump`)
Since `v2026.12.19-07`, JSON array tool responses auto-parse into `res.nodes` / `res.items`. Use this helper for backward compatibility:
```js
function unwrapNodes(res) {
  if (!res) return [];
  if (Array.isArray(res.nodes)) return res.nodes;
  if (Array.isArray(res.items)) return res.items;
  if (typeof res.text === 'string' && res.text.trim().startsWith('[')) {
    try { return JSON.parse(res.text); } catch (e) {}
  }
  return [];
}
```

### 2-1) Security Guard Bypass Policy for Routines
- The 3 MCP security guards under `Control/Status → Safety` (Risk Action Guard, Sensitive Action Confirmation, App Screen Capture Protection) apply only to external MCP calls by default; local/scheduled/triggered routines bypass them unless **`Apply guards to routines`** is enabled.
- `a11y_dialog_input` supports `input_type` (`text`, `multiline`, `number`, `decimal`, `phone`, `password`, `pin`, `email`, `url`) and `multiline: true` (auto-growing height).

### 3) Background Clipboard Reads (Shizuku Dependency)
- Android 10+ restricts `ClipboardManager` to the foreground app.
- On **Full + Shizuku**, A11yMCP reads the clipboard in the background via the `UID 2000` `IClipboard` binder. On **Lite / without Shizuku**, it falls back to the standard foreground API—note this in your routine description if background clipboard reads are required.

### 4) UX & Speed Tuning When Converting `.flo`
- Use `display_mode: "main"` for interactive foreground helpers where the user watches or copies content.
- Replace fixed `.flo` delays with deduplicated `Set`/`Map` exit conditions when scrolling lists.
- Add haptic cues (`a11y_vibrate`, e.g. `100ms` per capture, `250ms` on finish) for non-visual background workflows.

---

## 11. Sharing & Publishing to the Routine Store (`djjproject/a11ymcp-routines`)
- Browse, preview syntax-highlighted code, install, update, and rate/comment (1–5 stars via 1-tap GitHub OAuth `a11ymcp://oauth/callback`) from the **`Automation → Store`** tab or web store (`https://djjproject.github.io/a11ymcp-routines/`).
- Share any routine via **`⋮` → `Share to Store`** with category (`Other`, `Finance & Pay`, `Shopping & Perks`, `Vouchers & Coupons`, `Tools & Utility`, `Notify & Social`, `System & Security`, `Examples & Tutorials`), description, tags, and optional **linked schedules & triggers** (installed **OFF by default** for safety). GitHub Actions publishes automatically in ~20–30s.
- **Versioning & Forking**: Re-sharing your own routine increments `store_version` (`v1` → `v2`) and shows an **`Update`** button to existing installers. Anyone can **`Fork & Edit`** another user's routine to publish an independent improved version with automatic **`🍴 Forked from @author`** lineage and fork counts.
- **Author Controls & Deep-Link Sharing**: Only the original author can change category or delete from the store. Use **`Share Link`** to copy `https://djjproject.github.io/a11ymcp-routines/r/<id>/` (dynamic OG thumbnail + `a11ymcp://store/routine/<id>` deep link).
- **Security**: Never hardcode passwords, tokens, or personal data—always use `getVar`/`setVar` or `a11y_dialog_input`.

---

## 12. Related Docs
- [131 MCP Tools Reference (`docs/TOOLS.md`)](./TOOLS.md)
- [REST API & Webhook Guide (`docs/API.md`)](./API.md)

## On-Device Local LLM Calls (`a11y_local_llm`)
Download a GGUF model (Qwen 2.5 1.5B, EXAONE 3.5 2.4B, Gemma 4 E2B/E4B, or custom GGUF) in **`[Settings → Local LLM]`** to run offline on-device inference (Vulkan GPU first, OpenCL/CPU fallback; lazy-loaded and auto-unloaded when idle) directly from routines with zero external API keys:

```js
// Example: classify a notification or extract structured JSON from text
var llm = call("a11y_local_llm", {
  system: "Extract amount and merchant as JSON from the Android notification.",
  prompt: notificationText,
  max_tokens: 128,
  temperature: 0.1,
  json: true
});
if (llm.ok) {
  var parsed = JSON.parse(llm.text);
  log("Extracted: " + JSON.stringify(parsed));
}
```
