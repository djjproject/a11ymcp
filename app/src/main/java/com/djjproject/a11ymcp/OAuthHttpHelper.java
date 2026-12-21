package com.djjproject.a11ymcp;

import android.net.Uri;
import android.util.Base64;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * HTTP handlers for OAuth 2.0 metadata, DCR, Authorization Code + PKCE S256 consent UI,
 * Device Flow, and Token endpoints.
 */
final class OAuthHttpHelper {
    private OAuthHttpHelper() {
    }

    static String getOrigin(Map<String, String> headers, int localPort) {
        String host = headers.get("x-forwarded-host");
        if (host == null || host.trim().isEmpty()) {
            host = headers.get("host");
        }
        String proto = headers.get("x-forwarded-proto");
        if (host == null || host.trim().isEmpty()) {
            return "http://127.0.0.1:" + localPort;
        }
        host = host.trim();
        if (proto == null || proto.trim().isEmpty()) {
            proto = (host.startsWith("127.0.0.1") || host.startsWith("localhost")) ? "http" : "https";
        } else {
            proto = proto.trim().toLowerCase(Locale.US);
        }
        return proto + "://" + host;
    }

    static void handleProtectedResourceMetadata(OutputStream out, Map<String, String> headers, int port) throws Exception {
        String origin = getOrigin(headers, port);
        JSONObject res = new JSONObject();
        res.put("resource", origin + "/mcp");
        JSONArray servers = new JSONArray();
        servers.put(origin);
        res.put("authorization_servers", servers);
        JSONArray scopes = new JSONArray();
        scopes.put(McpScopeConfig.SCOPE_READ);
        scopes.put(McpScopeConfig.SCOPE_CONTROL);
        res.put("scopes_supported", scopes);
        JSONArray bearerMethods = new JSONArray();
        bearerMethods.put("header");
        res.put("bearer_methods_supported", bearerMethods);
        sendJson(out, 200, res.toString());
    }

    static void handleAuthServerMetadata(OutputStream out, Map<String, String> headers, int port) throws Exception {
        String origin = getOrigin(headers, port);
        JSONObject res = new JSONObject();
        res.put("issuer", origin);
        res.put("authorization_endpoint", origin + "/authorize");
        res.put("token_endpoint", origin + "/token");
        res.put("registration_endpoint", origin + "/register");
        res.put("device_authorization_endpoint", origin + "/oauth/device");
        JSONArray scopes = new JSONArray();
        scopes.put(McpScopeConfig.SCOPE_READ);
        scopes.put(McpScopeConfig.SCOPE_CONTROL);
        res.put("scopes_supported", scopes);
        JSONArray responseTypes = new JSONArray();
        responseTypes.put("code");
        res.put("response_types_supported", responseTypes);
        JSONArray grantTypes = new JSONArray();
        grantTypes.put("authorization_code");
        grantTypes.put("refresh_token");
        grantTypes.put("urn:ietf:params:oauth:grant-type:device_code");
        res.put("grant_types_supported", grantTypes);
        JSONArray pkce = new JSONArray();
        pkce.put("S256");
        res.put("code_challenge_methods_supported", pkce);
        JSONArray authMethods = new JSONArray();
        authMethods.put("none");
        authMethods.put("client_secret_post");
        authMethods.put("client_secret_basic");
        res.put("token_endpoint_auth_methods_supported", authMethods);
        sendJson(out, 200, res.toString());
    }

    static void handleRegister(OutputStream out, String bodyStr, OAuthManager oauth) throws Exception {
        JSONObject req = bodyStr.isEmpty() ? new JSONObject() : new JSONObject(bodyStr);
        String clientName = req.optString("client_name", "");
        JSONArray arr = req.optJSONArray("redirect_uris");
        List<String> uris = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                uris.add(arr.optString(i, ""));
            }
        }
        OAuthManager.OAuthClient client = oauth.registerClient(clientName, uris);
        if (client == null) {
            sendOAuthError(out, 400, "invalid_redirect_uri",
                    "redirect_uris must be non-empty HTTPS or loopback HTTP URIs");
            return;
        }
        JSONObject res = new JSONObject();
        res.put("client_id", client.clientId);
        res.put("client_name", client.clientName);
        JSONArray outUris = new JSONArray();
        for (String u : client.redirectUris) outUris.put(u);
        res.put("redirect_uris", outUris);
        res.put("token_endpoint_auth_method", "none");
        sendJson(out, 201, res.toString());
    }

    static void handleAuthorizeGet(OutputStream out, String queryStr, OAuthManager oauth) throws Exception {
        Map<String, String> q = parseForm(queryStr);
        String responseType = val(q, "response_type");
        String clientId = val(q, "client_id");
        String redirectUri = val(q, "redirect_uri");
        String scope = val(q, "scope");
        String state = val(q, "state");
        String codeChallenge = val(q, "code_challenge");
        String codeChallengeMethod = val(q, "code_challenge_method");

        if (!"code".equals(responseType)) {
            sendOAuthError(out, 400, "unsupported_response_type", "response_type must be code");
            return;
        }
        if (codeChallengeMethod != null && !codeChallengeMethod.isEmpty() && !"S256".equals(codeChallengeMethod)) {
            sendOAuthError(out, 400, "invalid_request", "code_challenge_method=S256 is required");
            return;
        }
        OAuthManager.AuthRequest authReq = oauth.createAuthRequest(
                clientId, redirectUri, scope, state, codeChallenge, codeChallengeMethod);
        if (authReq == null) {
            sendOAuthError(out, 400, "invalid_request", "Invalid client_id, redirect_uri, or PKCE parameters");
            return;
        }
        sendHtml(out, 200, renderConsentPage(authReq, ""));
    }

    static void handleAuthorizePost(OutputStream out, String bodyStr, OAuthManager oauth, OtpAuthManager otpAuth) throws Exception {
        Map<String, String> form = parseForm(bodyStr);
        String requestId = val(form, "request_id");
        String csrfToken = val(form, "csrf_token");
        String action = val(form, "action");
        String pairingCode = val(form, "pairing_code");
        boolean readOnly = "read_only".equals(val(form, "scope_mode"));

        OAuthManager.AuthRequest authReq = oauth.getAuthRequest(requestId);
        if (authReq == null || !OtpAuthManager.constantTimeEquals(authReq.csrfToken, csrfToken)) {
            sendHtml(out, 400, renderSimpleMessage("Authorization Expired",
                    "This authorization request has expired or is invalid. Please retry from your MCP client."));
            return;
        }
        if ("deny".equals(action)) {
            String target = appendQuery(authReq.redirectUri, "error", "access_denied");
            if (!authReq.state.isEmpty()) target = appendQuery(target, "state", authReq.state);
            sendRedirect(out, target);
            return;
        }
        if (!otpAuth.isAuthAcceptingRequests()) {
            sendHtml(out, 403, renderConsentPage(authReq,
                    "Pairing is currently disabled in A11yMCP app. Enable pairing window or Always Accept first."));
            return;
        }
        if (otpAuth.isOtpLocked()) {
            int rem = otpAuth.getOtpLockoutSecondsRemaining();
            sendHtml(out, 429, renderConsentPage(authReq,
                    "Too many failed pairing attempts. Locked for " + rem + "s."));
            return;
        }
        String code = oauth.approveAuthRequest(requestId, csrfToken, pairingCode, readOnly, otpAuth);
        if (code == null) {
            String msg = otpAuth.isOtpLocked()
                    ? "Too many failed pairing attempts. Locked for " + otpAuth.getOtpLockoutSecondsRemaining() + "s."
                    : "Invalid or expired pairing OTP code.";
            sendHtml(out, 401, renderConsentPage(authReq, msg));
            return;
        }
        String target = appendQuery(authReq.redirectUri, "code", code);
        if (!authReq.state.isEmpty()) {
            target = appendQuery(target, "state", authReq.state);
        }
        sendRedirect(out, target);
    }

    private static Map<String, String> parseBodyParams(String bodyStr, Map<String, String> headers) throws Exception {
        String trimmed = bodyStr != null ? bodyStr.trim() : "";
        String ct = headers != null ? headers.get("content-type") : null;
        boolean isJson = (ct != null && ct.toLowerCase(Locale.US).contains("application/json"))
                || (trimmed.startsWith("{") && trimmed.endsWith("}"));
        if (isJson) {
            Map<String, String> form = new HashMap<>();
            if (!trimmed.isEmpty()) {
                JSONObject obj = new JSONObject(trimmed);
                for (java.util.Iterator<String> it = obj.keys(); it.hasNext(); ) {
                    String k = it.next();
                    form.put(k, obj.optString(k, ""));
                }
            }
            return form;
        }
        return parseForm(bodyStr);
    }

    private static String extractClientId(Map<String, String> form, Map<String, String> headers) {
        String clientId = val(form, "client_id");
        String authHdr = headers != null ? headers.get("authorization") : null;
        if (clientId.isEmpty() && authHdr != null && authHdr.regionMatches(true, 0, "Basic ", 0, 6)) {
            try {
                String decoded = new String(Base64.decode(authHdr.substring(6).trim(), Base64.DEFAULT), StandardCharsets.UTF_8);
                int colon = decoded.indexOf(':');
                if (colon > 0) clientId = decoded.substring(0, colon);
            } catch (Exception ignored) {
            }
        }
        return clientId;
    }

    static void handleToken(OutputStream out, String bodyStr, Map<String, String> headers, OAuthManager oauth) throws Exception {
        Map<String, String> form = parseBodyParams(bodyStr, headers);
        String clientId = extractClientId(form, headers);

        String grantType = val(form, "grant_type");
        if ("authorization_code".equals(grantType)) {
            String code = val(form, "code");
            String redirectUri = val(form, "redirect_uri");
            String codeVerifier = val(form, "code_verifier");
            OAuthManager.TokenPair pair = oauth.exchangeAuthCode(code, clientId, redirectUri, codeVerifier);
            if (pair == null) {
                sendOAuthError(out, 400, "invalid_grant", "Invalid authorization_code, redirect_uri, or code_verifier");
                return;
            }
            sendTokenResponse(out, pair);
            return;
        }
        if ("refresh_token".equals(grantType)) {
            String refreshToken = val(form, "refresh_token");
            OAuthManager.TokenPair pair = oauth.refreshToken(refreshToken, clientId);
            if (pair == null) {
                sendOAuthError(out, 400, "invalid_grant", "Invalid or expired refresh_token");
                return;
            }
            sendTokenResponse(out, pair);
            return;
        }
        if ("urn:ietf:params:oauth:grant-type:device_code".equals(grantType)) {
            String deviceCode = val(form, "device_code");
            OAuthManager.PollResult pr = oauth.pollDeviceCode(deviceCode, clientId);
            if (pr.error != null) {
                sendOAuthError(out, 400, pr.error, pr.error);
                return;
            }
            sendTokenResponse(out, pr.tokens);
            return;
        }
        sendOAuthError(out, 400, "unsupported_grant_type", "Unsupported grant_type");
    }

    static void handleDeviceAuth(OutputStream out, String bodyStr, Map<String, String> headers,
                                 int port, OAuthManager oauth) throws Exception {
        Map<String, String> form = parseBodyParams(bodyStr, headers);
        String clientId = extractClientId(form, headers);
        String scope = val(form, "scope");
        String clientName = val(form, "client_name");
        OAuthManager.DeviceCode dc = oauth.createDeviceCode(clientId, scope, clientName);
        String origin = getOrigin(headers, port);
        JSONObject res = new JSONObject();
        res.put("device_code", dc.deviceCodeHash); // raw device_code returned in view
        res.put("user_code", dc.userCode);
        res.put("verification_uri", origin + "/verify");
        res.put("verification_uri_complete", origin + "/verify?user_code=" + urlEnc(dc.userCode));
        res.put("expires_in", 600);
        res.put("interval", 5);
        sendJson(out, 200, res.toString());
    }

    static void handleVerifyGet(OutputStream out, String queryStr) throws Exception {
        Map<String, String> q = parseForm(queryStr);
        String userCode = val(q, "user_code");
        sendHtml(out, 200, renderVerifyPage(userCode, "", false));
    }

    static void handleVerifyPost(OutputStream out, String bodyStr, OAuthManager oauth, OtpAuthManager otpAuth) throws Exception {
        Map<String, String> form = parseForm(bodyStr);
        String userCode = val(form, "user_code");
        String pairingCode = val(form, "pairing_code");
        boolean readOnly = "read_only".equals(val(form, "scope_mode"));

        if (!otpAuth.isAuthAcceptingRequests()) {
            sendHtml(out, 403, renderVerifyPage(userCode,
                    "Pairing is currently disabled in A11yMCP app.", false));
            return;
        }
        if (otpAuth.isOtpLocked()) {
            sendHtml(out, 429, renderVerifyPage(userCode,
                    "Too many failed attempts. Locked for " + otpAuth.getOtpLockoutSecondsRemaining() + "s.", false));
            return;
        }
        OAuthManager.DeviceCode dc = oauth.getDeviceByUserCode(userCode);
        if (dc == null) {
            sendHtml(out, 400, renderVerifyPage(userCode, "Invalid or expired user code.", false));
            return;
        }
        if (!oauth.approveDeviceCode(userCode, pairingCode, readOnly, otpAuth)) {
            sendHtml(out, 401, renderVerifyPage(userCode, "Invalid pairing OTP code.", false));
            return;
        }
        sendHtml(out, 200, renderVerifyPage(userCode, "Device authorized! You may close this page.", true));
    }

    private static void sendTokenResponse(OutputStream out, OAuthManager.TokenPair pair) throws Exception {
        JSONObject res = new JSONObject();
        res.put("access_token", pair.accessToken);
        res.put("token_type", "Bearer");
        int expSec = (int) Math.max(1L, (pair.record.accessExpiresAt - System.currentTimeMillis()) / 1000L);
        res.put("expires_in", expSec);
        res.put("refresh_token", pair.refreshToken);
        res.put("scope", McpScopeConfig.formatScopes(pair.record.scopes));
        sendJson(out, 200, res.toString());
    }

    private static void sendOAuthError(OutputStream out, int code, String error, String desc) throws Exception {
        JSONObject o = new JSONObject();
        o.put("error", error);
        o.put("error_description", desc);
        sendJson(out, code, o.toString());
    }

    static void sendJson(OutputStream out, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + statusText(code) + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Cache-Control: no-store\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Headers: Authorization, Content-Type, X-OTP\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static void sendHtml(OutputStream out, int code, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + statusText(code) + "\r\n"
                + "Content-Type: text/html; charset=utf-8\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Frame-Options: DENY\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static void sendRedirect(OutputStream out, String location) throws IOException {
        String hdr = "HTTP/1.1 302 Found\r\n"
                + "Location: " + location + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static String statusText(int code) {
        switch (code) {
            case 200: return "200 OK";
            case 201: return "201 Created";
            case 204: return "204 No Content";
            case 400: return "400 Bad Request";
            case 401: return "401 Unauthorized";
            case 403: return "403 Forbidden";
            case 404: return "404 Not Found";
            case 429: return "429 Too Many Requests";
            default: return code + " Error";
        }
    }

    static Map<String, String> parseForm(String raw) {
        Map<String, String> map = new HashMap<>();
        if (raw == null || raw.isEmpty()) return map;
        String[] pairs = raw.split("&");
        for (String p : pairs) {
            int eq = p.indexOf('=');
            if (eq > 0) {
                String k = urlDec(p.substring(0, eq));
                String v = urlDec(p.substring(eq + 1));
                map.put(k, v);
            }
        }
        return map;
    }

    private static String val(Map<String, String> m, String k) {
        String v = m.get(k);
        return v != null ? v.trim() : "";
    }

    private static String urlDec(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String urlEnc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String appendQuery(String base, String key, String value) {
        char sep = base.contains("?") ? '&' : '?';
        return base + sep + urlEnc(key) + "=" + urlEnc(value);
    }

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private static String renderConsentPage(OAuthManager.AuthRequest req, String errorMsg) {
        boolean requestedControl = req.requestedScopes.contains(McpScopeConfig.SCOPE_CONTROL);
        String errBlock = (errorMsg != null && !errorMsg.isEmpty())
                ? "<div style='background:#3b1818;color:#ffb4b4;padding:10px 12px;border-radius:8px;margin-bottom:14px;font-size:13px;'>"
                  + escHtml(errorMsg) + "</div>"
                : "";
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>A11yMCP Authorization</title>"
                + "<style>body{font-family:system-ui,-apple-system,sans-serif;background:#0f1115;color:#eef1f6;margin:0;padding:20px;}"
                + ".card{max-width:440px;margin:24px auto;background:#181c23;border:1px solid #2b313d;border-radius:14px;padding:22px;}"
                + "h1{font-size:18px;margin:0 0 8px;}p{color:#a8b0bf;font-size:13px;line-height:1.5;}"
                + ".box{background:#12151b;border:1px solid #252b36;border-radius:10px;padding:12px;margin:12px 0;font-size:13px;}"
                + "label{display:block;margin:8px 0;font-size:13px;}input[type=text]{width:100%;box-sizing:border-box;padding:10px;"
                + "border-radius:8px;border:1px solid #323946;background:#0f1115;color:#fff;font-size:15px;letter-spacing:1px;}"
                + ".btns{display:flex;gap:10px;margin-top:16px;}button{flex:1;padding:11px;border:0;border-radius:10px;font-weight:600;cursor:pointer;}"
                + ".allow{background:#3b82f6;color:#fff;}.deny{background:#2b313d;color:#d0d6e0;}</style></head><body><div class='card'>"
                + "<h1>Authorize MCP Client</h1>"
                + "<p><strong>" + escHtml(req.clientName) + "</strong> is requesting access to your Android device via A11yMCP.</p>"
                + errBlock
                + "<form method='post' action='/authorize'>"
                + "<input type='hidden' name='request_id' value='" + escHtml(req.requestId) + "'>"
                + "<input type='hidden' name='csrf_token' value='" + escHtml(req.csrfToken) + "'>"
                + "<div class='box'><strong>Access Scope</strong>"
                + (requestedControl
                    ? "<label><input type='radio' name='scope_mode' value='full' checked> <strong>Full Control</strong> (<code>phone:read</code> + <code>phone:control</code> — read screen, tap, type, launch apps)</label>"
                      + "<label><input type='radio' name='scope_mode' value='read_only'> <strong>Read-Only</strong> (<code>phone:read</code> — dump/screenshot/notifications only)</label>"
                    : "<label><input type='radio' name='scope_mode' value='read_only' checked> <strong>Read-Only</strong> (<code>phone:read</code>)</label>")
                + "</div>"
                + "<label><strong>Pairing OTP Code</strong> (8-digit one-time code shown in A11yMCP app)"
                + "<input type='text' name='pairing_code' inputmode='numeric' autocomplete='one-time-code' placeholder='8-digit Pairing OTP' required></label>"
                + "<div class='btns'>"
                + "<button class='deny' type='submit' name='action' value='deny'>Deny</button>"
                + "<button class='allow' type='submit' name='action' value='allow'>Approve</button>"
                + "</div></form></div></body></html>";
    }

    private static String renderVerifyPage(String userCode, String msg, boolean success) {
        String banner = (msg != null && !msg.isEmpty())
                ? "<div style='background:" + (success ? "#163524;color:#a7f3d0" : "#3b1818;color:#ffb4b4")
                  + ";padding:10px 12px;border-radius:8px;margin-bottom:14px;font-size:13px;'>" + escHtml(msg) + "</div>"
                : "";
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>A11yMCP Device Verification</title>"
                + "<style>body{font-family:system-ui,-apple-system,sans-serif;background:#0f1115;color:#eef1f6;margin:0;padding:20px;}"
                + ".card{max-width:420px;margin:24px auto;background:#181c23;border:1px solid #2b313d;border-radius:14px;padding:22px;}"
                + "h1{font-size:18px;margin:0 0 8px;}label{display:block;margin:10px 0;font-size:13px;}"
                + "input[type=text]{width:100%;box-sizing:border-box;padding:10px;border-radius:8px;border:1px solid #323946;background:#0f1115;color:#fff;font-size:15px;}"
                + "button{width:100%;padding:11px;border:0;border-radius:10px;background:#3b82f6;color:#fff;font-weight:600;margin-top:14px;cursor:pointer;}</style></head><body>"
                + "<div class='card'><h1>Verify Device Code</h1>" + banner
                + "<form method='post' action='/verify'>"
                + "<label>User Code<input type='text' name='user_code' value='" + escHtml(userCode) + "' placeholder='ABCD-EFGH' required></label>"
                + "<label><input type='radio' name='scope_mode' value='full' checked> Full Control (<code>phone:read</code> + <code>phone:control</code>)</label>"
                + "<label><input type='radio' name='scope_mode' value='read_only'> Read-Only (<code>phone:read</code>)</label>"
                + "<label>Pairing OTP Code<input type='text' name='pairing_code' inputmode='numeric' placeholder='8-digit Pairing OTP' required></label>"
                + "<button type='submit'>Authorize Device</button></form></div></body></html>";
    }

    private static String renderSimpleMessage(String title, String body) {
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>" + escHtml(title) + "</title></head>"
                + "<body style='font-family:system-ui,sans-serif;background:#0f1115;color:#eef1f6;padding:24px;'>"
                + "<h2>" + escHtml(title) + "</h2><p>" + escHtml(body) + "</p></body></html>";
    }
}
