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
        public final String clientLabel;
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
    private static final String KEY_TOTP_SECRET = "totp_secret_b32";
    private static final String KEY_SESSION_UNLIMITED = "session_unlimited";
    private static final String KEY_AUTH_ACCEPT_ALWAYS = "auth_accept_always";
    private static final String KEY_SAVED_SESSIONS = "saved_sessions_json";
    private static final String KEY_OTP_FAILURES = "otp_failures";
    private static final String KEY_OTP_LOCKOUT_LEVEL = "otp_lockout_level";
    private static final String KEY_OTP_LOCKED_UNTIL = "otp_locked_until";
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final long TOTP_STEP_MS = 30_000L;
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
        if (prefs.getString(KEY_TOTP_SECRET, null) == null) {
            rotateTotpSecret();
        }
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

    public synchronized String getTotpSecretBase32() {
        String s = prefs.getString(KEY_TOTP_SECRET, null);
        if (s == null) {
            s = rotateTotpSecret();
        }
        return s;
    }

    public synchronized String rotateTotpSecret() {
        byte[] raw = new byte[20];
        random.nextBytes(raw);
        String b32 = encodeBase32(raw);
        prefs.edit().putString(KEY_TOTP_SECRET, b32).apply();
        resetOtpLockout();
        return b32;
    }

    public String getOtpAuthUri() {
        return "otpauth://totp/A11yMCP:Android?secret=" + getTotpSecretBase32() + "&issuer=A11yMCP&digits=6&period=30";
    }

    public String getCurrentTotpCode() {
        long counter = System.currentTimeMillis() / TOTP_STEP_MS;
        return computeTotp(decodeBase32(getTotpSecretBase32()), counter);
    }

    public int getTotpSecondsRemaining() {
        long elapsed = (System.currentTimeMillis() % TOTP_STEP_MS) / 1000L;
        return (int) (30L - elapsed);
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
            recordOtpFailure(now);
            return false;
        }
        if (clean.length() != 6) {
            recordOtpFailure(now);
            return false;
        }

        byte[] key = decodeBase32(getTotpSecretBase32());
        long counter = now / TOTP_STEP_MS;
        for (long delta = -1; delta <= 1; delta++) {
            String expected = computeTotp(key, counter + delta);
            if (constantTimeEquals(clean, expected)) {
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
        String label = (clientLabel != null && !clientLabel.trim().isEmpty()) ? clientLabel.trim() : "MCP Client";
        if (label.length() > 48) {
            label = label.substring(0, 48) + "…";
        }
        long exp = isSessionUnlimited() ? Long.MAX_VALUE : (now + SESSION_TTL_MS);
        sessions.put(token, new SessionInfo(token, label, now, exp));
        saveSessions();
        return token;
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

    private static String computeTotp(byte[] secret, long counter) {
        try {
            byte[] data = ByteBuffer.allocate(8).putLong(counter).array();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                    | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8)
                    | (hash[offset + 3] & 0xff);
            int otp = binary % 1_000_000;
            return String.format(Locale.US, "%06d", otp);
        } catch (Exception e) {
            return "000000";
        }
    }

    private static String encodeBase32(byte[] data) {
        StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                int idx = (buffer >> (bitsLeft - 5)) & 0x1f;
                bitsLeft -= 5;
                out.append(BASE32_ALPHABET.charAt(idx));
            }
        }
        if (bitsLeft > 0) {
            int idx = (buffer << (5 - bitsLeft)) & 0x1f;
            out.append(BASE32_ALPHABET.charAt(idx));
        }
        return out.toString();
    }

    private static byte[] decodeBase32(String b32) {
        String clean = b32.toUpperCase(Locale.US).replaceAll("[^A-Z2-7]", "");
        byte[] out = new byte[(clean.length() * 5) / 8];
        int buffer = 0;
        int bitsLeft = 0;
        int count = 0;
        for (int i = 0; i < clean.length(); i++) {
            int val = BASE32_ALPHABET.indexOf(clean.charAt(i));
            if (val < 0) continue;
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out[count++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xff);
                bitsLeft -= 8;
            }
        }
        return out;
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }
}
