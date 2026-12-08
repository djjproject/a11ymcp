package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public class McpHttpServer {
    public static final int DEFAULT_PORT = 8765;

    private final Context ctx;
    private final OtpAuthManager auth;
    private final int port;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final ArrayDeque<String> logs = new ArrayDeque<>();

    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;

    public McpHttpServer(Context ctx, int port) {
        this.ctx = ctx.getApplicationContext();
        this.auth = OtpAuthManager.getInstance(this.ctx);
        this.port = port;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        serverSocket = new ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"));
        running = true;
        log("Server started on 127.0.0.1:" + port);
        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket sock = serverSocket.accept();
                    pool.execute(() -> handleClient(sock));
                } catch (IOException e) {
                    if (running) {
                        log("Accept error: " + e.getMessage());
                    }
                }
            }
        }, "a11y-mcp-accept");
        acceptThread.start();
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        log("Server stopped");
    }

    public boolean isRunning() {
        return running;
    }

    public synchronized List<String> getRecentLogs() {
        return new ArrayList<>(logs);
    }

    private synchronized void log(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        logs.addLast(ts + " " + msg);
        while (logs.size() > 40) {
            logs.removeFirst();
        }
    }

    private void handleClient(Socket sock) {
        try (Socket s = sock) {
            s.setSoTimeout(15_000);
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.US);
            String rawPath = parts[1];
            int qIdx = rawPath.indexOf('?');
            String path = qIdx >= 0 ? rawPath.substring(0, qIdx) : rawPath;

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            line.substring(0, colon).trim().toLowerCase(Locale.US),
                            line.substring(colon + 1).trim());
                }
            }

            if ("OPTIONS".equals(method)) {
                sendJson(out, 204, "");
                return;
            }

            int contentLength = 0;
            String clVal = headers.get("content-length");
            if (clVal != null) {
                try {
                    contentLength = Integer.parseInt(clVal);
                } catch (NumberFormatException ignored) {
                }
            }
            byte[] bodyBytes = contentLength > 0 ? readExact(in, Math.min(contentLength, 2 * 1024 * 1024)) : new byte[0];
            String bodyStr = new String(bodyBytes, StandardCharsets.UTF_8);

            if ("GET".equals(method) && "/health".equals(path)) {
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("service", "a11y-mcp");
                res.put("accessibility_enabled", McpAccessibilityService.isRunning());
                res.put("notification_listener_enabled", McpNotificationListenerService.isRunning());
                res.put("shizuku_available", ShizukuBridge.isAvailable());
                res.put("shizuku_permission", ShizukuBridge.hasPermission());
                res.put("virtual_display_id", ShizukuBridge.getVirtualDisplayId());
                sendJson(out, 200, res.toString());
                return;
            }

            if ("POST".equals(method) && "/auth/pair".equals(path)) {
                JSONObject req = bodyStr.isEmpty() ? new JSONObject() : new JSONObject(bodyStr);
                String otp = req.optString("otp", "");
                String token = auth.exchangeOtpForToken(otp);
                if (token == null) {
                    log("AUTH FAIL /auth/pair");
                    sendError(out, 401, "Invalid or expired OTP");
                    return;
                }
                log("AUTH OK /auth/pair (sessions=" + auth.getActiveSessionCount() + ")");
                JSONObject res = new JSONObject();
                res.put("token", token);
                res.put("token_type", "Bearer");
                res.put("expires_in", 86400);
                sendJson(out, 200, res.toString());
                return;
            }

            if (!auth.isAuthorized(headers.get("authorization"), headers.get("x-otp"))) {
                log("401 " + method + " " + path);
                sendError(out, 401, "Unauthorized: provide Bearer token or X-OTP");
                return;
            }

            log(method + " " + path);
            if ("POST".equals(method) && "/mcp".equals(path)) {
                handleMcp(out, bodyStr);
                return;
            }

            handleRest(out, method, path, bodyStr);
        } catch (Exception e) {
            log("ERR: " + e.getMessage());
        }
    }

    private void handleMcp(OutputStream out, String bodyStr) throws Exception {
        JSONObject req = new JSONObject(bodyStr);
        Object id = req.opt("id");
        String rpcMethod = req.optString("method", "");
        JSONObject params = req.optJSONObject("params");
        if (params == null) params = new JSONObject();

        if ("notifications/initialized".equals(rpcMethod)) {
            sendJson(out, 204, "");
            return;
        }

        JSONObject result = new JSONObject();
        if ("initialize".equals(rpcMethod)) {
            result.put("protocolVersion", "2024-11-05");
            JSONObject serverInfo = new JSONObject();
            serverInfo.put("name", "android-a11y-mcp");
            serverInfo.put("version", "1.0.0");
            result.put("serverInfo", serverInfo);
            JSONObject caps = new JSONObject();
            caps.put("tools", new JSONObject());
            result.put("capabilities", caps);
        } else if ("tools/list".equals(rpcMethod)) {
            result.put("tools", buildMcpToolsSchema());
        } else if ("tools/call".equals(rpcMethod)) {
            resetScreenOffTimeout();
            String toolName = params.optString("name", "");
            JSONObject args = params.optJSONObject("arguments");
            if (args == null) args = new JSONObject();
            result = executeTool(toolName, args);
        } else {
            JSONObject errResp = new JSONObject();
            errResp.put("jsonrpc", "2.0");
            errResp.put("id", id != null ? id : JSONObject.NULL);
            JSONObject err = new JSONObject();
            err.put("code", -32601);
            err.put("message", "Method not found: " + rpcMethod);
            errResp.put("error", err);
            sendJson(out, 200, errResp.toString());
            return;
        }

        JSONObject okResp = new JSONObject();
        okResp.put("jsonrpc", "2.0");
        okResp.put("id", id != null ? id : JSONObject.NULL);
        okResp.put("result", result);
        sendJson(out, 200, okResp.toString());
    }

    private JSONArray buildMcpToolsSchema() throws Exception {
        JSONArray tools = new JSONArray();
        tools.put(toolDef("a11y_dump", "Dump visible Android accessibility UI hierarchy as JSON.", new JSONObject()));

        JSONObject tapProps = new JSONObject();
        tapProps.put("x", propDef("number", "X pixel coordinate"));
        tapProps.put("y", propDef("number", "Y pixel coordinate"));
        tools.put(toolDef("a11y_tap", "Tap screen at (x, y).", tapProps));

        JSONObject swipeProps = new JSONObject();
        swipeProps.put("x1", propDef("number", "Start X"));
        swipeProps.put("y1", propDef("number", "Start Y"));
        swipeProps.put("x2", propDef("number", "End X"));
        swipeProps.put("y2", propDef("number", "End Y"));
        swipeProps.put("duration_ms", propDef("integer", "Swipe duration in ms (default 300)"));
        tools.put(toolDef("a11y_swipe", "Swipe from (x1,y1) to (x2,y2).", swipeProps));

        JSONObject clickProps = new JSONObject();
        clickProps.put("text", propDef("string", "Substring match on node text"));
        clickProps.put("desc", propDef("string", "Substring match on contentDescription"));
        clickProps.put("resource_id", propDef("string", "Exact or suffix match on viewIdResourceName"));
        tools.put(toolDef("a11y_click_node", "Find and click matching UI node.", clickProps));

        JSONObject textProps = new JSONObject();
        textProps.put("text", propDef("string", "Text to input via ACTION_SET_TEXT"));
        textProps.put("resource_id", propDef("string", "Optional target resourceId"));
        tools.put(toolDef("a11y_set_text", "Set text on focused or matching EditText.", textProps));

        JSONObject keyProps = new JSONObject();
        keyProps.put("action", propDef("string", "back | home | recents | notifications | quick_settings"));
        tools.put(toolDef("a11y_global_action", "Perform global Android navigation action.", keyProps));

        JSONObject launchProps = new JSONObject();
        launchProps.put("package_name", propDef("string", "Target Android package name (e.g. com.ehyundai.greenfood)"));
        launchProps.put("activity", propDef("string", "Optional explicit activity class name"));
        tools.put(toolDef("a11y_launch_app", "Launch an Android app by package name on the display mode configured in the app UI.", launchProps));

        JSONObject notiProps = new JSONObject();
        notiProps.put("package_name", propDef("string", "Optional package name filter"));
        notiProps.put("limit", propDef("integer", "Max notifications to return (default 50)"));
        tools.put(toolDef("a11y_get_notifications", "Read active Android status-bar notifications.", notiProps));

        JSONObject shizukuProps = new JSONObject();
        shizukuProps.put("cmd", propDef("string", "Shell command to run via Shizuku (UID 2000)"));
        tools.put(toolDef("shizuku_exec", "Run a privileged shell command via Shizuku.", shizukuProps));

        tools.put(toolDef("a11y_screenshot", "Take screenshot (Android 11+) and return PNG base64.", new JSONObject()));
        return tools;
    }

    private static JSONObject propDef(String type, String desc) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", type);
        o.put("description", desc);
        return o;
    }

    private static JSONObject toolDef(String name, String desc, JSONObject props) throws Exception {
        JSONObject schema = new JSONObject();
        schema.put("type", "object");
        schema.put("properties", props);
        JSONObject t = new JSONObject();
        t.put("name", name);
        t.put("description", desc);
        t.put("inputSchema", schema);
        return t;
    }

    private JSONObject executeTool(String name, JSONObject args) throws Exception {
        JSONObject res = new JSONObject();
        JSONArray content = new JSONArray();
        if ("a11y_get_notifications".equals(name)) {
            McpNotificationListenerService nSvc = McpNotificationListenerService.getInstance();
            if (nSvc == null) {
                res.put("isError", true);
                content.put(textContent("NotificationListenerService is not enabled on device."));
                res.put("content", content);
                return res;
            }
            JSONArray notis = nSvc.getActiveNotificationsJson(
                    args.optString("package_name", ""),
                    args.optInt("limit", 50));
            content.put(textContent(notis.toString()));
            res.put("content", content);
            return res;
        }

        if ("shizuku_exec".equals(name)) {
            String out = ShizukuBridge.execShell(ctx, args.optString("cmd", ""));
            content.put(textContent(out));
            res.put("content", content);
            return res;
        }
        if ("a11y_launch_app".equals(name)) {
            String pkg = args.optString("package_name", "");
            String act = args.optString("activity", "");
            String mode = ShizukuBridge.getLaunchMode(ctx);
            boolean useVd = !ShizukuBridge.MODE_MAIN.equals(mode);
            boolean ok = launchOnConfiguredDisplay(pkg, act);
            int targetDid = useVd ? ShizukuBridge.getVirtualDisplayId() : 0;
            content.put(textContent("{\"ok\":" + ok + ",\"display_id\":" + targetDid + ",\"mode\":\"" + mode + "\"}"));
            res.put("isError", !ok);
            res.put("content", content);
            return res;
        }

        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc == null) {
            res.put("isError", true);
            content.put(textContent("AccessibilityService is not enabled on device."));
            res.put("content", content);
            return res;
        }
        if (McpAccessibilityService.getTargetDisplayId() < 0) {
            res.put("isError", true);
            content.put(textContent("Virtual display is not active. Call a11y_launch_app first."));
            res.put("content", content);
            return res;
        }

        switch (name) {
            case "a11y_dump": {
                ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
                JSONArray nodes = svc.dumpUiTree();
                content.put(textContent(nodes.toString()));
                break;
            }
            case "a11y_tap": {
                boolean ok = svc.tap((float) args.optDouble("x", 0), (float) args.optDouble("y", 0));
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                }
                content.put(textContent("{\"ok\":" + ok + "}"));
                res.put("isError", !ok);
                break;
            }
            case "a11y_swipe": {
                boolean ok = svc.swipe(
                        (float) args.optDouble("x1", 0),
                        (float) args.optDouble("y1", 0),
                        (float) args.optDouble("x2", 0),
                        (float) args.optDouble("y2", 0),
                        args.optLong("duration_ms", 300L));
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                }
                content.put(textContent("{\"ok\":" + ok + "}"));
                res.put("isError", !ok);
                break;
            }
            case "a11y_click_node": {
                boolean ok = svc.clickNode(
                        args.optString("text", ""),
                        args.optString("desc", ""),
                        args.optString("resource_id", ""));
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                }
                content.put(textContent("{\"ok\":" + ok + "}"));
                res.put("isError", !ok);
                break;
            }
            case "a11y_set_text": {
                boolean ok = svc.setText(args.optString("text", ""), args.optString("resource_id", ""));
                content.put(textContent("{\"ok\":" + ok + "}"));
                res.put("isError", !ok);
                break;
            }
            case "a11y_global_action": {
                boolean ok = svc.performGlobal(args.optString("action", ""));
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                }
                content.put(textContent("{\"ok\":" + ok + "}"));
                res.put("isError", !ok);
                break;
            }
            case "a11y_screenshot": {
                String b64 = svc.takeScreenshotBase64();
                if (b64 == null) {
                    res.put("isError", true);
                    content.put(textContent("Screenshot unavailable (requires Android 11+)."));
                } else {
                    JSONObject img = new JSONObject();
                    img.put("type", "image");
                    img.put("data", b64);
                    img.put("mimeType", "image/png");
                    content.put(img);
                }
                break;
            }
            default:
                res.put("isError", true);
                content.put(textContent("Unknown tool: " + name));
                break;
        }
        res.put("content", content);
        return res;
    }

    private static JSONObject textContent(String text) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("type", "text");
        obj.put("text", text);
        return obj;
    }

    private void handleRest(OutputStream out, String method, String path, String bodyStr) throws Exception {
        resetScreenOffTimeout();
        JSONObject req = bodyStr.isEmpty() ? new JSONObject() : new JSONObject(bodyStr);
        JSONObject res = new JSONObject();
        if ("GET".equals(method) && "/api/notifications".equals(path)) {
            McpNotificationListenerService nSvc = McpNotificationListenerService.getInstance();
            if (nSvc == null) {
                sendError(out, 503, "NotificationListenerService is not enabled");
                return;
            }
            res.put("notifications", nSvc.getActiveNotificationsJson(
                    req.optString("package_name", ""),
                    req.optInt("limit", 50)));
            sendJson(out, 200, res.toString());
            return;
        }

        if ("POST".equals(method) && "/api/launch".equals(path)) {
            String mode = ShizukuBridge.getLaunchMode(ctx);
            boolean useVd = !ShizukuBridge.MODE_MAIN.equals(mode);
            res.put("ok", launchOnConfiguredDisplay(req.optString("package_name", ""), req.optString("activity", "")));
            res.put("display_id", useVd ? ShizukuBridge.getVirtualDisplayId() : 0);
            res.put("mode", mode);
            sendJson(out, 200, res.toString());
            return;
        }

        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc == null) {
            sendError(out, 503, "AccessibilityService is not enabled");
            return;
        }
        if (McpAccessibilityService.getTargetDisplayId() < 0) {
            sendError(out, 503, "Virtual display is not active. Call /api/launch first.");
            return;
        }
        if ("GET".equals(method) && "/api/dump".equals(path)) {
            ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
            res.put("nodes", svc.dumpUiTree());
        } else if ("POST".equals(method) && "/api/tap".equals(path)) {
            boolean ok = svc.tap((float) req.optDouble("x", 0), (float) req.optDouble("y", 0));
            if (ok) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("POST".equals(method) && "/api/swipe".equals(path)) {
            boolean ok = svc.swipe(
                    (float) req.optDouble("x1", 0),
                    (float) req.optDouble("y1", 0),
                    (float) req.optDouble("x2", 0),
                    (float) req.optDouble("y2", 0),
                    req.optLong("duration_ms", 300L));
            if (ok) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("POST".equals(method) && "/api/click".equals(path)) {
            boolean ok = svc.clickNode(req.optString("text", ""), req.optString("desc", ""), req.optString("resource_id", ""));
            if (ok) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("POST".equals(method) && "/api/text".equals(path)) {
            res.put("ok", svc.setText(req.optString("text", ""), req.optString("resource_id", "")));
        } else if ("POST".equals(method) && "/api/key".equals(path)) {
            boolean ok = svc.performGlobal(req.optString("action", ""));
            if (ok) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("GET".equals(method) && "/api/screenshot".equals(path)) {
            String b64 = svc.takeScreenshotBase64();
            if (b64 == null) {
                sendError(out, 501, "Screenshot requires Android 11+");
                return;
            }
            res.put("mime_type", "image/png");
            res.put("base64", b64);
        } else {
            sendError(out, 404, "Not found: " + path);
            return;
        }
        sendJson(out, 200, res.toString());
    }

    @SuppressWarnings("deprecation")
    private void resetScreenOffTimeout() {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm == null || !pm.isInteractive()) {
                return;
            }
            PowerManager.WakeLock wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE,
                    "a11ymcp:user_activity");
            wl.setReferenceCounted(false);
            wl.acquire(100L);
            wl.release();
        } catch (Throwable ignored) {
        }
    }

    private void scheduleVirtualDisplayPinCheck() {
        if (!ShizukuBridge.isPreferVirtualDisplay(ctx) || ShizukuBridge.getVirtualDisplayId() <= 0) {
            return;
        }
        try {
            Thread.sleep(250L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
        pool.execute(() -> {
            try {
                Thread.sleep(900L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
            ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
        });
    }

    private boolean launchOnConfiguredDisplay(String pkg, String activity) {
        if (pkg == null || pkg.trim().isEmpty()) {
            return false;
        }
        String resolvedMode = ShizukuBridge.getLaunchMode(ctx);
        if (ShizukuBridge.MODE_MAIN.equals(resolvedMode)) {
            return ShizukuBridge.launchOnMainDisplay(ctx, pkg, activity);
        }
        boolean desktopMode = ShizukuBridge.MODE_DESKTOP.equals(resolvedMode);
        if (!ShizukuBridge.hasPermission()) {
            return false;
        }
        int vd = ShizukuBridge.getVirtualDisplayId();
        if (vd > 0 && VirtualDisplayOverlay.isOpenForMode(desktopMode)) {
            return ShizukuBridge.launchOnVirtualDisplay(ctx, pkg, activity);
        }
        VirtualDisplayOverlay.open(ctx, pkg.trim(), desktopMode);
        return true;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
        }
        if (b == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) break;
            off += n;
        }
        return buf;
    }

    private static void sendError(OutputStream out, int code, String message) throws Exception {
        JSONObject err = new JSONObject();
        err.put("error", message);
        sendJson(out, code, err.toString());
    }

    private static void sendJson(OutputStream out, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String status = code == 200 ? "200 OK"
                : code == 204 ? "204 No Content"
                : code == 401 ? "401 Unauthorized"
                : code == 404 ? "404 Not Found"
                : code == 501 ? "501 Not Implemented"
                : "503 Service Unavailable";
        String hdr = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Headers: Authorization, Content-Type, X-OTP\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }
}
