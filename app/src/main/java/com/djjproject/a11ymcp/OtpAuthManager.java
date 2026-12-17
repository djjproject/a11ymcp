package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class OtpAuthManager {
    public static final class SessionInfo {
        public final String token;
        public volatile String clientLabel;
        public final long createdAt;
        public final long expiresAt;
        public volatile long lastUsedAt;
        public final AtomicInteger requestCount = new AtomicInteger(0);

        SessionInfo(String token, String clientLabel, long createdAt, long expiresAt) {
            this.token = token;
            this.clientLabel = clientLabel;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.lastUsedAt = createdAt;
        }

        public boolean isUnlimited() {
            return expiresAt == Long.MAX_VALUE;
        }

        public String getMaskedToken() {
            if (token == null || token.length() < 12) return "****";
            return token.substring(0, 8) + "…" + token.substring(token.length() - 4);
        }
    }

    private static final String PREFS = "a11y_mcp_auth";
    private static final String KEY_SESSION_UNLIMITED = "session_unlimited";
    private static final String KEY_AUTH_ACCEPT_ALWAYS = "auth_accept_always";
    private static final String KEY_SAVED_SESSIONS = "saved_sessions_json";
    private static final String KEY_OTP_FAILURES = "otp_failures";
    private static final String KEY_OTP_LOCKOUT_LEVEL = "otp_lockout_level";
    private static final String KEY_OTP_LOCKED_UNTIL = "otp_locked_until";
    private static final int PAIRING_OTP_DIGITS = 8;
    private static final long PAIRING_TTL_MS = 5 * 60_000L;
    private static final long SESSION_TTL_MS = 24 * 60 * 60_000L;
    private static final int OTP_MAX_FAILURES = 5;
    private static final long OTP_LOCKOUT_BASE_MS = 30_000L;
    private static final long OTP_LOCKOUT_MAX_MS = 15 * 60_000L;

    private static OtpAuthManager instance;

    private final SharedPreferences prefs;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, SessionInfo> sessions = new ConcurrentHashMap<>();

    private volatile String pairingOtp = null;
    private volatile long pairingExpiresAt = 0L;
    private int consecutiveOtpFailures = 0;
    private int lockoutLevel = 0;
    private long otpLockedUntil = 0L;

    private OtpAuthManager(Context ctx) {
        this.prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.consecutiveOtpFailures = prefs.getInt(KEY_OTP_FAILURES, 0);
        this.lockoutLevel = prefs.getInt(KEY_OTP_LOCKOUT_LEVEL, 0);
        this.otpLockedUntil = prefs.getLong(KEY_OTP_LOCKED_UNTIL, 0L);
        loadSavedSessions();
    }

    public boolean isSessionUnlimited() {
        return prefs.getBoolean(KEY_SESSION_UNLIMITED, false);
    }

    public void setSessionUnlimited(boolean unlimited) {
        prefs.edit().putBoolean(KEY_SESSION_UNLIMITED, unlimited).apply();
    }

    public boolean isAuthAlwaysEnabled() {
        return prefs.getBoolean(KEY_AUTH_ACCEPT_ALWAYS, false);
    }

    public synchronized void setAuthAlwaysEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTH_ACCEPT_ALWAYS, enabled).apply();
        if (!enabled) {
            pairingOtp = null;
            pairingExpiresAt = 0L;
        }
    }

    public boolean isAuthWindowActive() {
        return pairingOtp != null && System.currentTimeMillis() <= pairingExpiresAt;
    }

    public boolean isAuthAcceptingRequests() {
        return isAuthAlwaysEnabled() || isAuthWindowActive();
    }

    public String getAuthAcceptMode() {
        if (isAuthAlwaysEnabled()) return "always";
        if (isAuthWindowActive()) return "pairing_window";
        return "off";
    }

    public int getAuthWindowSecondsRemaining() {
        if (isAuthAlwaysEnabled()) return -1;
        return getPairingSecondsRemaining();
    }

    public static synchronized OtpAuthManager getInstance(Context ctx) {
        if (instance == null) {
            instance = new OtpAuthManager(ctx);
        }
        return instance;
    }

    public synchronized String generatePairingOtp() {
        StringBuilder sb = new StringBuilder(PAIRING_OTP_DIGITS);
        for (int i = 0; i < PAIRING_OTP_DIGITS; i++) {
            sb.append(random.nextInt(10));
        }
        pairingOtp = sb.toString();
        pairingExpiresAt = System.currentTimeMillis() + PAIRING_TTL_MS;
        resetOtpLockout();
        return pairingOtp;
    }

    public synchronized boolean isOtpLocked() {
        return System.currentTimeMillis() < otpLockedUntil;
    }

    public synchronized int getOtpLockoutSecondsRemaining() {
        long rem = (otpLockedUntil - System.currentTimeMillis() + 999L) / 1000L;
        return rem > 0 ? (int) rem : 0;
    }

    public synchronized void resetOtpLockout() {
        consecutiveOtpFailures = 0;
        lockoutLevel = 0;
        otpLockedUntil = 0L;
        prefs.edit()
                .putInt(KEY_OTP_FAILURES, 0)
                .putInt(KEY_OTP_LOCKOUT_LEVEL, 0)
                .putLong(KEY_OTP_LOCKED_UNTIL, 0L)
                .apply();
    }

    private void recordOtpFailure(long now) {
        consecutiveOtpFailures++;
        if (consecutiveOtpFailures >= OTP_MAX_FAILURES) {
            long delay = OTP_LOCKOUT_BASE_MS << Math.min(lockoutLevel, 6);
            if (delay > OTP_LOCKOUT_MAX_MS || delay <= 0) {
                delay = OTP_LOCKOUT_MAX_MS;
            }
            otpLockedUntil = now + delay;
            consecutiveOtpFailures = 0;
            lockoutLevel = Math.min(lockoutLevel + 1, 6);
        }
        prefs.edit()
                .putInt(KEY_OTP_FAILURES, consecutiveOtpFailures)
                .putInt(KEY_OTP_LOCKOUT_LEVEL, lockoutLevel)
                .putLong(KEY_OTP_LOCKED_UNTIL, otpLockedUntil)
                .apply();
    }

    public String getActivePairingOtp() {
        if (pairingOtp != null && System.currentTimeMillis() <= pairingExpiresAt) {
            return pairingOtp;
        }
        return null;
    }

    public int getPairingSecondsRemaining() {
        if (pairingOtp == null) return 0;
        long rem = (pairingExpiresAt - System.currentTimeMillis()) / 1000L;
        return rem > 0 ? (int) rem : 0;
    }

    public synchronized boolean verifyOtp(String code) {
        long now = System.currentTimeMillis();
        if (!isAuthAcceptingRequests()) {
            return false;
        }
        if (now < otpLockedUntil) {
            return false;
        }
        if (code == null) {
            recordOtpFailure(now);
            return false;
        }
        String clean = code.replaceAll("[\\s-]+", "");
        if (clean.length() == PAIRING_OTP_DIGITS) {
            if (pairingOtp != null && now <= pairingExpiresAt && constantTimeEquals(clean, pairingOtp)) {
                pairingOtp = null;
                pairingExpiresAt = 0L;
                resetOtpLockout();
                return true;
            }
        }
        recordOtpFailure(now);
        return false;
    }

    public String exchangeOtpForToken(String otp) {
        return exchangeOtpForToken(otp, "");
    }

    public String exchangeOtpForToken(String otp, String clientLabel) {
        if (!verifyOtp(otp)) {
            return null;
        }
        byte[] tokBytes = new byte[32];
        random.nextBytes(tokBytes);
        StringBuilder sb = new StringBuilder(64);
        for (byte b : tokBytes) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        String token = sb.toString();
        long now = System.currentTimeMillis();
        String label = formatFriendlyClientName(clientLabel);
        long exp = isSessionUnlimited() ? Long.MAX_VALUE : (now + SESSION_TTL_MS);
        sessions.put(token, new SessionInfo(token, label, now, exp));
        saveSessions();
        return token;
    }

    public boolean updateClientLabel(String token, String newLabel, boolean onlyIfGeneric) {
        if (token == null || token.isEmpty() || newLabel == null) return false;
        String clean = newLabel.trim();
        if (clean.isEmpty()) return false;
        if (clean.length() > 48) clean = clean.substring(0, 48) + "…";
        SessionInfo info = sessions.get(token);
        if (info == null) return false;
        if (onlyIfGeneric && !isGenericClientName(info.clientLabel)) return false;
        if (clean.equals(info.clientLabel)) return false;
        info.clientLabel = clean;
        saveSessions();
        return true;
    }

    public static String formatFriendlyClientName(String raw) {
        if (raw == null) return "MCP Client";
        String s = raw.trim();
        if (s.isEmpty()) return "MCP Client";
        String low = s.toLowerCase(Locale.US);
        if (low.startsWith("python-urllib") || low.startsWith("python-requests") || low.startsWith("python/")) {
            return "Python CLI";
        }
        if (low.startsWith("curl/")) return "curl";
        if (low.startsWith("go-http-client/")) return "Go Client";
        if (low.startsWith("okhttp/")) return "OkHttp";
        if (low.startsWith("node-fetch") || low.startsWith("undici")) return "Node.js";
        if (low.startsWith("mozilla/")) return "Web Browser";
        if ("127.0.0.1".equals(s) || "::1".equals(s)) return "Localhost";
        if (s.startsWith("cli_") && s.length() > 12) return "OAuth Client";
        if (s.length() > 48) return s.substring(0, 48) + "…";
        return s;
    }

    public static boolean isGenericClientName(String name) {
        if (name == null || name.trim().isEmpty()) return true;
        String s = name.trim();
        String low = s.toLowerCase(Locale.US);
        return "mcp client".equals(low)
                || "mcp oauth client".equals(low)
                || "oauth client".equals(low)
                || "x-otp client".equals(low)
                || "python cli".equals(low)
                || "curl".equals(low)
                || "go client".equals(low)
                || "okhttp".equals(low)
                || "node.js".equals(low)
                || "web browser".equals(low)
                || "localhost".equals(low)
                || s.startsWith("cli_")
                || low.startsWith("python-")
                || low.startsWith("curl/")
                || low.startsWith("mozilla/")
                || low.startsWith("okhttp/")
                || s.matches("^\\d{1,3}(\\.\\d{1,3}){3}$");
    }

    public SessionInfo validateBearerToken(String token) {
        if (token == null || token.isEmpty()) return null;
        pruneExpiredSessions();
        SessionInfo info = sessions.get(token);
        long now = System.currentTimeMillis();
        if (info != null && (info.isUnlimited() || info.expiresAt > now)) {
            info.lastUsedAt = now;
            info.requestCount.incrementAndGet();
            return info;
        }
        return null;
    }

    public boolean isAuthorized(String authHeader, String otpHeader) {
        pruneExpiredSessions();
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = authHeader.substring(7).trim();
            if (validateBearerToken(token) != null) {
                return true;
            }
        }
        if (otpHeader != null && !otpHeader.trim().isEmpty()) {
            return verifyOtp(otpHeader.trim());
        }
        return false;
    }

    public int getActiveSessionCount() {
        pruneExpiredSessions();
        return sessions.size();
    }

    public List<SessionInfo> getActiveSessions() {
        pruneExpiredSessions();
        List<SessionInfo> list = new ArrayList<>(sessions.values());
        Collections.sort(list, (a, b) -> Long.compare(b.lastUsedAt, a.lastUsedAt));
        return list;
    }

    public boolean revokeSession(String token) {
        if (token == null) return false;
        boolean removed = sessions.remove(token) != null;
        if (removed) saveSessions();
        return removed;
    }

    public void revokeAllSessions() {
        sessions.clear();
        saveSessions();
    }

    private void pruneExpiredSessions() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        Iterator<Map.Entry<String, SessionInfo>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            SessionInfo info = it.next().getValue();
            if (!info.isUnlimited() && info.expiresAt <= now) {
                it.remove();
                changed = true;
            }
        }
        if (changed) saveSessions();
    }

    private void loadSavedSessions() {
        String raw = prefs.getString(KEY_SAVED_SESSIONS, "");
        if (raw == null || raw.isEmpty()) return;
        long now = System.currentTimeMillis();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String tok = o.optString("token", "");
                String lbl = o.optString("client_label", "MCP Client");
                long created = o.optLong("created_at", now);
                long exp = o.optLong("expires_at", 0L);
                if (!tok.isEmpty() && (exp == Long.MAX_VALUE || exp > now)) {
                    SessionInfo si = new SessionInfo(tok, lbl, created, exp);
                    si.lastUsedAt = o.optLong("last_used_at", created);
                    sessions.put(tok, si);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void saveSessions() {
        try {
            JSONArray arr = new JSONArray();
            for (SessionInfo s : sessions.values()) {
                JSONObject o = new JSONObject();
                o.put("token", s.token);
                o.put("client_label", s.clientLabel);
                o.put("created_at", s.createdAt);
                o.put("expires_at", s.expiresAt);
                o.put("last_used_at", s.lastUsedAt);
                arr.put(o);
            }
            prefs.edit().putString(KEY_SAVED_SESSIONS, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }
}
