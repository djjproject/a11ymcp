package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * OAuth 2.0 Authorization Server (DCR, Authorization Code + PKCE S256, Device Flow,
 * Refresh Token Rotation, and phone:read / phone:control scopes).
 * Persists only SHA-256 token hashes atomically to disk.
 */
public final class OAuthManager {
    public static final long ACCESS_TOKEN_TTL_MS = 24L * 60 * 60_000L;     // 24 hours (balanced, default)
    public static final long REFRESH_TOKEN_TTL_MS = 90L * 24 * 60 * 60_000L; // 90 days (balanced, default)
    public static final String PRESET_STANDARD = "standard"; // 1h / 30d
    public static final String PRESET_BALANCED = "balanced"; // 24h / 90d
    public static final String PRESET_STRICT = "strict";     // 15m / 7d
    private static final String KEY_OAUTH_TTL_PRESET = "oauth_ttl_preset";
    private static final long AUTH_REQUEST_TTL_MS = 10 * 60_000L;
    private static final long AUTH_CODE_TTL_MS = 5 * 60_000L;
    private static final long DEVICE_CODE_TTL_MS = 10 * 60_000L;
    private static final long REFRESH_GRACE_MS = 60_000L;
    private static final int DEVICE_POLL_INTERVAL_SEC = 5;
    private static final String USER_CODE_CHARS = "BCDFGHJKLMNPQRSTVWXZ23456789";

    public static final class OAuthClient {
        public final String clientId;
        public volatile String clientName;
        public final List<String> redirectUris;
        public final long createdAt;

        OAuthClient(String clientId, String clientName, List<String> redirectUris, long createdAt) {
            this.clientId = clientId;
            this.clientName = clientName;
            this.redirectUris = Collections.unmodifiableList(new ArrayList<>(redirectUris));
            this.createdAt = createdAt;
        }
    }

    public static final class AuthRequest {
        public final String requestId;
        public final String clientId;
        public volatile String clientName;
        public final String redirectUri;
        public final Set<String> requestedScopes;
        public final String state;
        public final String codeChallenge;
        public final String csrfToken;
        public final long expiresAt;

        AuthRequest(String requestId, String clientId, String clientName, String redirectUri,
                    Set<String> requestedScopes, String state, String codeChallenge,
                    String csrfToken, long expiresAt) {
            this.requestId = requestId;
            this.clientId = clientId;
            this.clientName = clientName;
            this.redirectUri = redirectUri;
            this.requestedScopes = Collections.unmodifiableSet(new LinkedHashSet<>(requestedScopes));
            this.state = state;
            this.codeChallenge = codeChallenge;
            this.csrfToken = csrfToken;
            this.expiresAt = expiresAt;
        }
    }

    private static final class AuthCode {
        final String codeHash;
        final String clientId;
        final String redirectUri;
        final Set<String> scopes;
        final String codeChallenge;
        final long expiresAt;

        AuthCode(String codeHash, String clientId, String redirectUri, Set<String> scopes,
                 String codeChallenge, long expiresAt) {
            this.codeHash = codeHash;
            this.clientId = clientId;
            this.redirectUri = redirectUri;
            this.scopes = scopes;
            this.codeChallenge = codeChallenge;
            this.expiresAt = expiresAt;
        }
    }

    public static final class DeviceCode {
        public final String deviceCodeHash;
        public final String userCode;
        public final String clientId;
        public volatile String clientName;
        public Set<String> scopes;
        public final long expiresAt;
        public volatile boolean approved = false;
        public volatile boolean denied = false;
        public volatile long lastPollAt = 0L;

        DeviceCode(String deviceCodeHash, String userCode, String clientId, String clientName,
                   Set<String> scopes, long expiresAt) {
            this.deviceCodeHash = deviceCodeHash;
            this.userCode = userCode;
            this.clientId = clientId;
            this.clientName = clientName;
            this.scopes = scopes;
            this.expiresAt = expiresAt;
        }
    }

    public static final class TokenRecord {
        public final String tokenId;
        public volatile String accessTokenHash;
        public volatile String refreshTokenHash;
        public volatile String prevRefreshTokenHash;
        public volatile long prevRefreshGraceUntil;
        public final String clientId;
        public volatile String clientName;
        public final Set<String> scopes;
        public final long createdAt;
        public volatile long accessExpiresAt;
        public volatile long refreshExpiresAt;
        public volatile long lastUsedAt;
        public final AtomicInteger requestCount = new AtomicInteger(0);

        TokenRecord(String tokenId, String accessTokenHash, String refreshTokenHash,
                    String clientId, String clientName, Set<String> scopes,
                    long createdAt, long accessExpiresAt, long refreshExpiresAt) {
            this.tokenId = tokenId;
            this.accessTokenHash = accessTokenHash;
            this.refreshTokenHash = refreshTokenHash;
            this.clientId = clientId;
            this.clientName = clientName;
            this.scopes = Collections.unmodifiableSet(new LinkedHashSet<>(scopes));
            this.createdAt = createdAt;
            this.accessExpiresAt = accessExpiresAt;
            this.refreshExpiresAt = refreshExpiresAt;
            this.lastUsedAt = createdAt;
        }

        public String getMaskedId() {
            if (tokenId == null || tokenId.length() < 8) return "****";
            return tokenId.substring(0, 8) + "…";
        }
    }

    public static final class TokenPair {
        public final String accessToken;
        public final String refreshToken;
        public final TokenRecord record;

        TokenPair(String accessToken, String refreshToken, TokenRecord record) {
            this.accessToken = accessToken;
            this.refreshToken = refreshToken;
            this.record = record;
        }
    }

    public static final class PollResult {
        public final String error;
        public final TokenPair tokens;

        private PollResult(String error, TokenPair tokens) {
            this.error = error;
            this.tokens = tokens;
        }

        static PollResult err(String error) {
            return new PollResult(error, null);
        }

        static PollResult ok(TokenPair tokens) {
            return new PollResult(null, tokens);
        }
    }

    private static OAuthManager instance;

    private final Context appCtx;
    private final File storeFile;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, OAuthClient> clients = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AuthRequest> authRequests = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AuthCode> authCodes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, DeviceCode> deviceCodes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, DeviceCode> userCodeIndex = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TokenRecord> tokensById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TokenRecord> tokensByAccessHash = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TokenRecord> tokensByRefreshHash = new ConcurrentHashMap<>();
    private final Map<String, String> retiredRefreshToClient = new java.util.LinkedHashMap<String, String>(64, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 512;
        }
    };

    private OAuthManager(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
        this.storeFile = new File(this.appCtx.getFilesDir(), "oauth_store.json");
        loadStore();
    }

    public static String getTtlPreset(Context ctx) {
        if (ctx == null) return PRESET_BALANCED;
        String p = ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_OAUTH_TTL_PRESET, PRESET_BALANCED);
        return normalizeTtlPreset(p);
    }

    private static String normalizeTtlPreset(String p) {
        if (PRESET_STANDARD.equals(p) || PRESET_STRICT.equals(p)) {
            return p;
        }
        return PRESET_BALANCED;
    }

    public static void setTtlPreset(Context ctx, String preset) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_OAUTH_TTL_PRESET, normalizeTtlPreset(preset))
                .apply();
    }

    public static long getAccessTtlMs(Context ctx) {
        String p = getTtlPreset(ctx);
        if (PRESET_STRICT.equals(p)) return 15L * 60_000L;
        if (PRESET_STANDARD.equals(p)) return 60L * 60_000L;
        return ACCESS_TOKEN_TTL_MS;
    }

    public static long getRefreshTtlMs(Context ctx) {
        String p = getTtlPreset(ctx);
        if (PRESET_STRICT.equals(p)) return 7L * 24 * 60 * 60_000L;
        if (PRESET_STANDARD.equals(p)) return 30L * 24 * 60 * 60_000L;
        return REFRESH_TOKEN_TTL_MS;
    }

    public static synchronized OAuthManager getInstance(Context ctx) {
        if (instance == null) {
            instance = new OAuthManager(ctx);
        }
        return instance;
    }

    public synchronized OAuthClient registerClient(String clientName, List<String> redirectUris) {
        if (redirectUris == null || redirectUris.isEmpty()) {
            return null;
        }
        List<String> cleanUris = new ArrayList<>();
        for (String u : redirectUris) {
            if (!isAllowedRedirectUri(u)) {
                return null;
            }
            cleanUris.add(u.trim());
        }
        String name = (clientName != null && !clientName.trim().isEmpty())
                ? clientName.trim() : "MCP OAuth Client";
        if (name.length() > 64) {
            name = name.substring(0, 64) + "…";
        }
        for (OAuthClient existing : clients.values()) {
            if (name.equals(existing.clientName) && cleanUris.equals(existing.redirectUris)) {
                return existing;
            }
        }
        String clientId = "cli_" + randomHex(12);
        OAuthClient client = new OAuthClient(clientId, name, cleanUris, System.currentTimeMillis());
        clients.put(clientId, client);
        saveStore();
        return client;
    }

    public OAuthClient getClient(String clientId) {
        if (clientId == null) return null;
        return clients.get(clientId);
    }

    public int getClientCount() {
        return clients.size();
    }

    public synchronized AuthRequest createAuthRequest(
            String clientId, String redirectUri, String scope, String state,
            String codeChallenge, String codeChallengeMethod) {
        pruneTransient();
        if (clientId == null || clientId.trim().isEmpty() || !isAllowedRedirectUri(redirectUri)) {
            return null;
        }
        String cleanClientId = clientId.trim();
        OAuthClient client = clients.get(cleanClientId);
        if (client == null) {
            List<String> uris = new ArrayList<>();
            uris.add(redirectUri);
            client = new OAuthClient(cleanClientId, cleanClientId, uris, System.currentTimeMillis());
            clients.put(cleanClientId, client);
            saveStore();
        } else if (!client.redirectUris.contains(redirectUri)) {
            client.redirectUris.add(redirectUri);
            saveStore();
        }
        String cleanChallenge = codeChallenge != null ? codeChallenge.trim() : "";
        String cleanMethod = codeChallengeMethod != null ? codeChallengeMethod.trim() : "";
        if (!cleanMethod.isEmpty() && (!"S256".equals(cleanMethod) || cleanChallenge.isEmpty())) {
            return null;
        }
        if (cleanMethod.isEmpty() && !cleanChallenge.isEmpty()) {
            return null;
        }
        Set<String> scopes = McpScopeConfig.parseScopes(scope);
        String reqId = randomHex(16);
        String csrf = randomHex(16);
        AuthRequest req = new AuthRequest(
                reqId, cleanClientId, client.clientName, redirectUri, scopes,
                state != null ? state : "", cleanChallenge, csrf,
                System.currentTimeMillis() + AUTH_REQUEST_TTL_MS);
        authRequests.put(reqId, req);
        return req;
    }

    public AuthRequest getAuthRequest(String requestId) {
        pruneTransient();
        return requestId != null ? authRequests.get(requestId) : null;
    }

    public synchronized String approveAuthRequest(
            String requestId, String csrfToken, String pairingCode,
            boolean readOnlyDownscope, OtpAuthManager otpAuth) {
        pruneTransient();
        AuthRequest req = authRequests.get(requestId);
        if (req == null || !OtpAuthManager.constantTimeEquals(req.csrfToken, csrfToken)) {
            return null;
        }
        if (!otpAuth.verifyOtp(pairingCode)) {
            return null;
        }
        authRequests.remove(requestId);
        Set<String> finalScopes = new LinkedHashSet<>();
        if (readOnlyDownscope || !req.requestedScopes.contains(McpScopeConfig.SCOPE_CONTROL)) {
            finalScopes.add(McpScopeConfig.SCOPE_READ);
        } else {
            finalScopes.add(McpScopeConfig.SCOPE_READ);
            finalScopes.add(McpScopeConfig.SCOPE_CONTROL);
        }
        String rawCode = randomHex(24);
        String codeHash = sha256Hex(rawCode);
        AuthCode ac = new AuthCode(
                codeHash, req.clientId, req.redirectUri, finalScopes,
                req.codeChallenge, System.currentTimeMillis() + AUTH_CODE_TTL_MS);
        authCodes.put(codeHash, ac);
        return rawCode;
    }

    public synchronized TokenPair exchangeAuthCode(
            String rawCode, String clientId, String redirectUri, String codeVerifier) {
        pruneTransient();
        if (rawCode == null || rawCode.isEmpty()) {
            return null;
        }
        String codeHash = sha256Hex(rawCode);
        AuthCode ac = authCodes.remove(codeHash);
        if (ac == null || System.currentTimeMillis() > ac.expiresAt) {
            return null;
        }
        if (clientId != null && !clientId.isEmpty() && !ac.clientId.equals(clientId)) {
            return null;
        }
        if (redirectUri == null || !ac.redirectUri.equals(redirectUri)) {
            return null;
        }
        if (ac.codeChallenge != null && !ac.codeChallenge.isEmpty()) {
            if (codeVerifier == null || codeVerifier.isEmpty()) {
                return null;
            }
            String expectedChallenge = computeS256Challenge(codeVerifier);
            if (!OtpAuthManager.constantTimeEquals(expectedChallenge, ac.codeChallenge)) {
                return null;
            }
        }
        OAuthClient client = clients.get(ac.clientId);
        String clientName = client != null ? client.clientName : ac.clientId;
        return issueTokenPair(ac.clientId, clientName, ac.scopes);
    }

    public synchronized TokenPair refreshToken(String rawRefreshToken, String clientId) {
        pruneExpiredTokens();
        if (rawRefreshToken == null || rawRefreshToken.isEmpty()) {
            return null;
        }
        String hash = sha256Hex(rawRefreshToken);
        long now = System.currentTimeMillis();
        TokenRecord rec = tokensByRefreshHash.get(hash);
        if (rec == null) {
            String compromisedClient = retiredRefreshToClient.get(hash);
            if (compromisedClient != null) {
                revokeAllForClient(compromisedClient);
            }
            return null;
        }
        if (rec.refreshExpiresAt <= now) {
            revokeToken(rec.tokenId);
            return null;
        }
        if (clientId != null && !clientId.isEmpty() && !rec.clientId.equals(clientId)) {
            return null;
        }
        boolean isCurrent = hash.equals(rec.refreshTokenHash);
        boolean isPrevInGrace = hash.equals(rec.prevRefreshTokenHash) && now <= rec.prevRefreshGraceUntil;
        if (!isCurrent && !isPrevInGrace) {
            revokeAllForClient(rec.clientId);
            return null;
        }

        // Rotate tokens
        String newAccess = "a11y_at_" + randomHex(24);
        String newRefresh = "a11y_rt_" + randomHex(24);
        String newAccessHash = sha256Hex(newAccess);
        String newRefreshHash = sha256Hex(newRefresh);

        tokensByAccessHash.remove(rec.accessTokenHash);
        if (rec.prevRefreshTokenHash != null) {
            tokensByRefreshHash.remove(rec.prevRefreshTokenHash);
            retiredRefreshToClient.put(rec.prevRefreshTokenHash, rec.clientId);
        }
        rec.prevRefreshTokenHash = rec.refreshTokenHash;
        rec.prevRefreshGraceUntil = now + REFRESH_GRACE_MS;
        rec.accessTokenHash = newAccessHash;
        rec.refreshTokenHash = newRefreshHash;
        rec.accessExpiresAt = now + getAccessTtlMs(appCtx);
        rec.refreshExpiresAt = now + getRefreshTtlMs(appCtx);
        rec.lastUsedAt = now;

        tokensByAccessHash.put(newAccessHash, rec);
        tokensByRefreshHash.put(newRefreshHash, rec);
        saveStore();
        return new TokenPair(newAccess, newRefresh, rec);
    }

    private synchronized void revokeAllForClient(String clientId) {
        if (clientId == null || clientId.isEmpty()) return;
        List<String> toRevoke = new ArrayList<>();
        for (TokenRecord t : tokensById.values()) {
            if (clientId.equals(t.clientId)) {
                toRevoke.add(t.tokenId);
            }
        }
        for (String tid : toRevoke) {
            revokeToken(tid);
        }
        Iterator<Map.Entry<String, String>> it = retiredRefreshToClient.entrySet().iterator();
        while (it.hasNext()) {
            if (clientId.equals(it.next().getValue())) {
                it.remove();
            }
        }
    }

    public synchronized DeviceCode createDeviceCode(String clientId, String scope, String fallbackName) {
        pruneTransient();
        OAuthClient client = clientId != null ? clients.get(clientId) : null;
        String cid = client != null ? client.clientId : (clientId != null && !clientId.isEmpty() ? clientId : "device_client");
        String cname = client != null ? client.clientName
                : (fallbackName != null && !fallbackName.isEmpty() ? fallbackName : OtpAuthManager.formatFriendlyClientName(cid));
        Set<String> scopes = McpScopeConfig.parseScopes(scope);

        String rawDeviceCode = randomHex(24);
        String deviceHash = sha256Hex(rawDeviceCode);
        String userCode = generateUserCode();
        DeviceCode dc = new DeviceCode(
                deviceHash, userCode, cid, cname, scopes,
                System.currentTimeMillis() + DEVICE_CODE_TTL_MS);
        deviceCodes.put(deviceHash, dc);
        userCodeIndex.put(normalizeUserCode(userCode), dc);
        // Return a copy carrying the raw deviceCode in deviceCodeHash field only for the caller
        DeviceCode view = new DeviceCode(rawDeviceCode, userCode, cid, cname, scopes, dc.expiresAt);
        return view;
    }

    public DeviceCode getDeviceByUserCode(String userCode) {
        pruneTransient();
        if (userCode == null) return null;
        return userCodeIndex.get(normalizeUserCode(userCode));
    }

    public synchronized boolean approveDeviceCode(
            String userCode, String pairingCode, boolean readOnlyDownscope, OtpAuthManager otpAuth) {
        pruneTransient();
        DeviceCode dc = userCodeIndex.get(normalizeUserCode(userCode));
        if (dc == null || System.currentTimeMillis() > dc.expiresAt) {
            return false;
        }
        if (!otpAuth.verifyOtp(pairingCode)) {
            return false;
        }
        Set<String> finalScopes = new LinkedHashSet<>();
        if (readOnlyDownscope || !dc.scopes.contains(McpScopeConfig.SCOPE_CONTROL)) {
            finalScopes.add(McpScopeConfig.SCOPE_READ);
        } else {
            finalScopes.add(McpScopeConfig.SCOPE_READ);
            finalScopes.add(McpScopeConfig.SCOPE_CONTROL);
        }
        dc.scopes = Collections.unmodifiableSet(finalScopes);
        dc.approved = true;
        return true;
    }

    public synchronized PollResult pollDeviceCode(String rawDeviceCode, String clientId) {
        pruneTransient();
        if (rawDeviceCode == null || rawDeviceCode.isEmpty()) {
            return PollResult.err("invalid_request");
        }
        String hash = sha256Hex(rawDeviceCode);
        DeviceCode dc = deviceCodes.get(hash);
        long now = System.currentTimeMillis();
        if (dc == null || now > dc.expiresAt) {
            deviceCodes.remove(hash);
            return PollResult.err("expired_token");
        }
        if (clientId != null && !clientId.isEmpty()
                && !"device_client".equals(dc.clientId)
                && !dc.clientId.equals(clientId)) {
            return PollResult.err("invalid_client");
        }
        if (dc.denied) {
            deviceCodes.remove(hash);
            userCodeIndex.remove(normalizeUserCode(dc.userCode));
            return PollResult.err("access_denied");
        }
        if (!dc.approved) {
            if (dc.lastPollAt > 0 && (now - dc.lastPollAt) < (DEVICE_POLL_INTERVAL_SEC - 1) * 1000L) {
                dc.lastPollAt = now;
                return PollResult.err("slow_down");
            }
            dc.lastPollAt = now;
            return PollResult.err("authorization_pending");
        }
        deviceCodes.remove(hash);
        userCodeIndex.remove(normalizeUserCode(dc.userCode));
        return PollResult.ok(issueTokenPair(dc.clientId, dc.clientName, dc.scopes));
    }

    public TokenRecord validateAccessToken(String rawToken) {
        if (rawToken == null || rawToken.isEmpty()) return null;
        pruneExpiredTokens();
        String hash = sha256Hex(rawToken);
        TokenRecord rec = tokensByAccessHash.get(hash);
        long now = System.currentTimeMillis();
        if (rec != null && rec.accessExpiresAt > now) {
            rec.lastUsedAt = now;
            rec.requestCount.incrementAndGet();
            return rec;
        }
        return null;
    }

    public List<TokenRecord> getActiveTokens() {
        pruneExpiredTokens();
        List<TokenRecord> list = new ArrayList<>(tokensById.values());
        Collections.sort(list, (a, b) -> Long.compare(b.lastUsedAt, a.lastUsedAt));
        return list;
    }

    public synchronized boolean updateTokenClientName(String tokenId, String newName, boolean onlyIfGeneric) {
        if (tokenId == null || newName == null) return false;
        String clean = newName.trim();
        if (clean.isEmpty()) return false;
        if (clean.length() > 48) clean = clean.substring(0, 48) + "…";
        TokenRecord rec = tokensById.get(tokenId);
        if (rec == null) return false;
        if (onlyIfGeneric && !OtpAuthManager.isGenericClientName(rec.clientName)) return false;
        if (clean.equals(rec.clientName)) return false;
        rec.clientName = clean;
        saveStore();
        return true;
    }

    public synchronized boolean revokeToken(String tokenId) {
        if (tokenId == null) return false;
        TokenRecord rec = tokensById.remove(tokenId);
        if (rec == null) return false;
        tokensByAccessHash.remove(rec.accessTokenHash);
        tokensByRefreshHash.remove(rec.refreshTokenHash);
        if (rec.prevRefreshTokenHash != null) {
            tokensByRefreshHash.remove(rec.prevRefreshTokenHash);
        }
        pruneOrphanClientLocked(rec.clientId);
        saveStore();
        return true;
    }

    public synchronized void revokeAllTokens() {
        tokensById.clear();
        tokensByAccessHash.clear();
        tokensByRefreshHash.clear();
        clients.clear();
        saveStore();
    }

    public synchronized int clearAllClients() {
        int count = clients.size();
        clients.clear();
        authRequests.clear();
        authCodes.clear();
        saveStore();
        return count;
    }

    private void pruneOrphanClientLocked(String clientId) {
        if (clientId == null || clientId.isEmpty()) return;
        for (TokenRecord t : tokensById.values()) {
            if (clientId.equals(t.clientId)) {
                return;
            }
        }
        clients.remove(clientId);
    }

    private TokenPair issueTokenPair(String clientId, String clientName, Set<String> scopes) {
        long now = System.currentTimeMillis();
        String tokenId = "tok_" + randomHex(10);
        String rawAccess = "a11y_at_" + randomHex(24);
        String rawRefresh = "a11y_rt_" + randomHex(24);
        String accessHash = sha256Hex(rawAccess);
        String refreshHash = sha256Hex(rawRefresh);

        TokenRecord rec = new TokenRecord(
                tokenId, accessHash, refreshHash, clientId, clientName, scopes,
                now, now + getAccessTtlMs(appCtx), now + getRefreshTtlMs(appCtx));
        tokensById.put(tokenId, rec);
        tokensByAccessHash.put(accessHash, rec);
        tokensByRefreshHash.put(refreshHash, rec);
        saveStore();
        return new TokenPair(rawAccess, rawRefresh, rec);
    }

    private void pruneTransient() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, AuthRequest>> it1 = authRequests.entrySet().iterator();
        while (it1.hasNext()) {
            if (now > it1.next().getValue().expiresAt) it1.remove();
        }
        Iterator<Map.Entry<String, AuthCode>> it2 = authCodes.entrySet().iterator();
        while (it2.hasNext()) {
            if (now > it2.next().getValue().expiresAt) it2.remove();
        }
        Iterator<Map.Entry<String, DeviceCode>> it3 = deviceCodes.entrySet().iterator();
        while (it3.hasNext()) {
            DeviceCode dc = it3.next().getValue();
            if (now > dc.expiresAt) {
                it3.remove();
                userCodeIndex.remove(normalizeUserCode(dc.userCode));
            }
        }
    }

    private synchronized void pruneExpiredTokens() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        Iterator<Map.Entry<String, TokenRecord>> it = tokensById.entrySet().iterator();
        while (it.hasNext()) {
            TokenRecord rec = it.next().getValue();
            if (rec.refreshExpiresAt <= now) {
                it.remove();
                tokensByAccessHash.remove(rec.accessTokenHash);
                tokensByRefreshHash.remove(rec.refreshTokenHash);
                if (rec.prevRefreshTokenHash != null) {
                    tokensByRefreshHash.remove(rec.prevRefreshTokenHash);
                }
                changed = true;
            }
        }
        Iterator<Map.Entry<String, OAuthClient>> cit = clients.entrySet().iterator();
        while (cit.hasNext()) {
            OAuthClient c = cit.next().getValue();
            if (now - c.createdAt > AUTH_REQUEST_TTL_MS) {
                boolean hasToken = false;
                for (TokenRecord t : tokensById.values()) {
                    if (c.clientId.equals(t.clientId)) {
                        hasToken = true;
                        break;
                    }
                }
                if (!hasToken) {
                    cit.remove();
                    changed = true;
                }
            }
        }
        if (changed) saveStore();
    }

    private synchronized void loadStore() {
        if (!storeFile.exists()) return;
        long now = System.currentTimeMillis();
        try (FileInputStream fis = new FileInputStream(storeFile)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            JSONObject root = new JSONObject(bos.toString(StandardCharsets.UTF_8.name()));
            JSONArray cArr = root.optJSONArray("clients");
            if (cArr != null) {
                for (int i = 0; i < cArr.length(); i++) {
                    JSONObject o = cArr.optJSONObject(i);
                    if (o == null) continue;
                    String cid = o.optString("client_id", "");
                    String cname = o.optString("client_name", "");
                    long created = o.optLong("created_at", now);
                    JSONArray uris = o.optJSONArray("redirect_uris");
                    List<String> list = new ArrayList<>();
                    if (uris != null) {
                        for (int j = 0; j < uris.length(); j++) {
                            list.add(uris.optString(j, ""));
                        }
                    }
                    if (!cid.isEmpty() && !list.isEmpty()) {
                        clients.put(cid, new OAuthClient(cid, cname, list, created));
                    }
                }
            }
            JSONArray tArr = root.optJSONArray("tokens");
            if (tArr != null) {
                for (int i = 0; i < tArr.length(); i++) {
                    JSONObject o = tArr.optJSONObject(i);
                    if (o == null) continue;
                    String tid = o.optString("token_id", "");
                    String aHash = o.optString("access_hash", "");
                    String rHash = o.optString("refresh_hash", "");
                    long rExp = o.optLong("refresh_expires_at", 0L);
                    if (tid.isEmpty() || aHash.isEmpty() || rHash.isEmpty() || rExp <= now) {
                        continue;
                    }
                    Set<String> scopes = new LinkedHashSet<>();
                    JSONArray sArr = o.optJSONArray("scopes");
                    if (sArr != null) {
                        for (int j = 0; j < sArr.length(); j++) {
                            scopes.add(sArr.optString(j, ""));
                        }
                    }
                    TokenRecord rec = new TokenRecord(
                            tid, aHash, rHash,
                            o.optString("client_id", ""),
                            o.optString("client_name", "OAuth Client"),
                            scopes,
                            o.optLong("created_at", now),
                            o.optLong("access_expires_at", now),
                            rExp);
                    rec.lastUsedAt = o.optLong("last_used_at", rec.createdAt);
                    tokensById.put(tid, rec);
                    tokensByAccessHash.put(aHash, rec);
                    tokensByRefreshHash.put(rHash, rec);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private synchronized void saveStore() {
        try {
            JSONObject root = new JSONObject();
            JSONArray cArr = new JSONArray();
            for (OAuthClient c : clients.values()) {
                JSONObject o = new JSONObject();
                o.put("client_id", c.clientId);
                o.put("client_name", c.clientName);
                o.put("created_at", c.createdAt);
                JSONArray uris = new JSONArray();
                for (String u : c.redirectUris) uris.put(u);
                o.put("redirect_uris", uris);
                cArr.put(o);
            }
            root.put("clients", cArr);

            JSONArray tArr = new JSONArray();
            for (TokenRecord t : tokensById.values()) {
                JSONObject o = new JSONObject();
                o.put("token_id", t.tokenId);
                o.put("access_hash", t.accessTokenHash);
                o.put("refresh_hash", t.refreshTokenHash);
                o.put("client_id", t.clientId);
                o.put("client_name", t.clientName);
                o.put("created_at", t.createdAt);
                o.put("access_expires_at", t.accessExpiresAt);
                o.put("refresh_expires_at", t.refreshExpiresAt);
                o.put("last_used_at", t.lastUsedAt);
                JSONArray sArr = new JSONArray();
                for (String s : t.scopes) sArr.put(s);
                o.put("scopes", sArr);
                tArr.put(o);
            }
            root.put("tokens", tArr);

            File tmp = new File(storeFile.getParentFile(), "oauth_store.json.tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            tmp.renameTo(storeFile);
        } catch (Exception ignored) {
        }
    }

    private String randomHex(int bytesLen) {
        byte[] b = new byte[bytesLen];
        random.nextBytes(b);
        StringBuilder sb = new StringBuilder(bytesLen * 2);
        for (byte x : b) {
            sb.append(String.format(Locale.US, "%02x", x & 0xff));
        }
        return sb.toString();
    }

    private String generateUserCode() {
        StringBuilder sb = new StringBuilder(9);
        for (int i = 0; i < 8; i++) {
            if (i == 4) sb.append('-');
            sb.append(USER_CODE_CHARS.charAt(random.nextInt(USER_CODE_CHARS.length())));
        }
        return sb.toString();
    }

    private static String normalizeUserCode(String code) {
        if (code == null) return "";
        return code.toUpperCase(Locale.US).replaceAll("[^A-Z0-9]", "");
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte x : digest) {
                sb.append(String.format(Locale.US, "%02x", x & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String computeS256Challenge(String verifier) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean isAllowedRedirectUri(String rawUri) {
        if (rawUri == null || rawUri.trim().isEmpty()) return false;
        try {
            Uri uri = Uri.parse(rawUri.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) return false;
            if ("https".equalsIgnoreCase(scheme)) {
                return true;
            }
            if ("http".equalsIgnoreCase(scheme)) {
                return "127.0.0.1".equals(host)
                        || "localhost".equalsIgnoreCase(host)
                        || "[::1]".equals(host)
                        || "::1".equals(host);
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
