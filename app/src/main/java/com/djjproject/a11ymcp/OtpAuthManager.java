package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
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

        public String getMaskedToken() {
            if (token == null || token.length() < 12) return "****";
            return token.substring(0, 8) + "…" + token.substring(token.length() - 4);
        }
    }

    private static final String PREFS = "a11y_mcp_auth";
    private static final String KEY_TOTP_SECRET = "totp_secret_b32";
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final long TOTP_STEP_MS = 30_000L;
    private static final long PAIRING_TTL_MS = 5 * 60_000L;
    private static final long SESSION_TTL_MS = 24 * 60 * 60_000L;

    private static OtpAuthManager instance;

    private final SharedPreferences prefs;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, SessionInfo> sessions = new ConcurrentHashMap<>();

    private volatile String pairingOtp = null;
    private volatile long pairingExpiresAt = 0L;

    private OtpAuthManager(Context ctx) {
        this.prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getString(KEY_TOTP_SECRET, null) == null) {
            rotateTotpSecret();
        }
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
        int code = random.nextInt(1_000_000);
        pairingOtp = String.format(Locale.US, "%06d", code);
        pairingExpiresAt = System.currentTimeMillis() + PAIRING_TTL_MS;
        return pairingOtp;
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
        if (code == null) return false;
        String clean = code.trim();
        if (clean.length() != 6) return false;

        long now = System.currentTimeMillis();
        if (pairingOtp != null && now <= pairingExpiresAt && constantTimeEquals(clean, pairingOtp)) {
            pairingOtp = null;
            pairingExpiresAt = 0L;
            return true;
        }

        byte[] key = decodeBase32(getTotpSecretBase32());
        long counter = now / TOTP_STEP_MS;
        for (long delta = -1; delta <= 1; delta++) {
            String expected = computeTotp(key, counter + delta);
            if (constantTimeEquals(clean, expected)) {
                return true;
            }
        }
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
        sessions.put(token, new SessionInfo(token, label, now, now + SESSION_TTL_MS));
        return token;
    }

    public boolean isAuthorized(String authHeader, String otpHeader) {
        pruneExpiredSessions();
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = authHeader.substring(7).trim();
            SessionInfo info = sessions.get(token);
            long now = System.currentTimeMillis();
            if (info != null && info.expiresAt > now) {
                info.lastUsedAt = now;
                info.requestCount.incrementAndGet();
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
        return sessions.remove(token) != null;
    }

    public void revokeAllSessions() {
        sessions.clear();
    }

    private void pruneExpiredSessions() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, SessionInfo>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().expiresAt <= now) {
                it.remove();
            }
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

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) return false;
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }
}
