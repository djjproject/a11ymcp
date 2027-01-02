package com.djjproject.a11ymcp;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Local AndroidKeyStore-backed AES-256-GCM secret vault.
 * Secrets are stored in a dedicated SQLite DB (excluded from .zip backups) and
 * are only decrypted inside in-process callbacks for policy-checked blind UI injection.
 */
public final class SecretVaultStore {
    public static final String PREFS_SECURITY = "a11y_mcp_security";
    public static final String KEY_VAULT_MCP_ENABLED = "secret_vault_mcp_enabled";

    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEY_ALIAS = "a11ymcp_secret_vault_v1";
    private static final String CIPHER_TRANSFORM = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    private static final String DB_NAME = "a11y_secret_vault.db";
    private static final int DB_VERSION = 2;
    private static final String TABLE = "vault_secrets";
    private static final String COL_KEY = "k";
    private static final String COL_LABEL = "label";
    private static final String COL_ENTRY_TYPE = "entry_type";
    private static final String COL_ALLOWED_PKGS = "allowed_pkgs";
    private static final String COL_REQUIRE_CONFIRM = "require_confirm";
    private static final String COL_PASSWORD_ONLY = "password_only";
    private static final String COL_EXTRA_JSON = "extra_json";
    private static final String COL_IV = "iv";
    private static final String COL_CIPHERTEXT = "ciphertext";
    private static final String COL_UPDATED_AT = "updated_at";

    public static final String ENTRY_TYPE_SECRET = "secret";

    private static final String NOTIF_CHANNEL_ID = "a11ymcp_vault_prompt";
    private static final AtomicInteger NOTIF_SEQ = new AtomicInteger(42000);
    private static final AtomicInteger ACTIVE_VAULT_UI = new AtomicInteger(0);

    private static final Pattern KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final Pattern PKG_PATTERN =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");

    private static final Object LOCK = new Object();
    private static volatile DbHelper helperInstance = null;

    public static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "a11y-vault-io");
        t.setDaemon(true);
        return t;
    });

    private static final ConcurrentHashMap<String, PendingPrompt> PENDING_PROMPTS =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, PendingConfirm> PENDING_CONFIRMS =
            new ConcurrentHashMap<>();

    private SecretVaultStore() {
    }

    public interface SecretConsumer {
        JSONObject consume(String plaintext, SecretMeta meta) throws Exception;
    }

    public static final class InvalidPackageException extends Exception {
        public final String invalidToken;

        public InvalidPackageException(String invalidToken) {
            super("Invalid package name: " + invalidToken);
            this.invalidToken = invalidToken != null ? invalidToken : "";
        }
    }

    public static final class VaultDbException extends Exception {
        public VaultDbException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static final class SecretMeta {
        public final String key;
        public final String label;
        public final String entryType;
        public final List<String> allowedPackages;
        public final boolean requireConfirm;
        public final boolean passwordOnly;
        public final String extraJson;
        public final long updatedAt;

        SecretMeta(
                String key,
                String label,
                String entryType,
                List<String> allowedPackages,
                boolean requireConfirm,
                boolean passwordOnly,
                String extraJson,
                long updatedAt) {
            this.key = key;
            this.label = label != null ? label : "";
            this.entryType = (entryType != null && !entryType.isEmpty()) ? entryType : ENTRY_TYPE_SECRET;
            this.allowedPackages = allowedPackages != null
                    ? Collections.unmodifiableList(allowedPackages)
                    : Collections.emptyList();
            this.requireConfirm = requireConfirm;
            this.passwordOnly = passwordOnly;
            this.extraJson = extraJson != null ? extraJson : "";
            this.updatedAt = updatedAt;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("key", key);
                if (!label.isEmpty()) o.put("label", label);
                o.put("entry_type", entryType);
                o.put("allowed_packages", new JSONArray(allowedPackages));
                o.put("require_confirm", requireConfirm);
                o.put("password_only", passwordOnly);
                o.put("has_value", true);
                o.put("updated_at", updatedAt);
            } catch (Throwable ignored) {
            }
            return o;
        }

        public boolean isPackageAllowed(String targetPkg) {
            if (allowedPackages.isEmpty()) return true;
            if (targetPkg == null || targetPkg.trim().isEmpty()) return false;
            String fg = targetPkg.trim();
            for (String allowed : allowedPackages) {
                if (fg.equals(allowed)) return true;
            }
            return false;
        }

        public String allowedPackagesCsv() {
            return joinPackages(allowedPackages);
        }
    }

    public static final class PromptResult {
        public final boolean ok;
        public final boolean saved;
        public final boolean cancelled;
        public final boolean timedOut;
        public final String errorCode;
        public final String errorMessage;

        PromptResult(boolean ok, boolean saved, boolean cancelled, boolean timedOut,
                     String errorCode, String errorMessage) {
            this.ok = ok;
            this.saved = saved;
            this.cancelled = cancelled;
            this.timedOut = timedOut;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
        }
    }

    public static final class ConfirmResult {
        public final boolean approved;
        public final boolean declined;
        public final boolean timedOut;
        public final String errorCode;
        public final String errorMessage;

        ConfirmResult(boolean approved, boolean declined, boolean timedOut,
                      String errorCode, String errorMessage) {
            this.approved = approved;
            this.declined = declined;
            this.timedOut = timedOut;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
        }
    }

    private static final class PendingPrompt {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean settled = new AtomicBoolean(false);
        final int notifId;
        volatile WeakReference<VaultInputActivity> activityRef = new WeakReference<>(null);
        volatile PromptResult result = null;

        PendingPrompt(int notifId) {
            this.notifId = notifId;
        }
    }

    private static final class PendingConfirm {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean settled = new AtomicBoolean(false);
        final int notifId;
        volatile WeakReference<VaultConfirmActivity> activityRef = new WeakReference<>(null);
        volatile ConfirmResult result = null;

        PendingConfirm(int notifId) {
            this.notifId = notifId;
        }
    }

    private static final class DbHelper extends SQLiteOpenHelper {
        DbHelper(Context ctx) {
            super(ctx.getApplicationContext(), DB_NAME, null, DB_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                    + COL_KEY + " TEXT PRIMARY KEY NOT NULL, "
                    + COL_LABEL + " TEXT NOT NULL DEFAULT '', "
                    + COL_ENTRY_TYPE + " TEXT NOT NULL DEFAULT 'secret', "
                    + COL_ALLOWED_PKGS + " TEXT NOT NULL DEFAULT '', "
                    + COL_REQUIRE_CONFIRM + " INTEGER NOT NULL DEFAULT 1, "
                    + COL_PASSWORD_ONLY + " INTEGER NOT NULL DEFAULT 1, "
                    + COL_EXTRA_JSON + " TEXT NOT NULL DEFAULT '', "
                    + COL_IV + " BLOB NOT NULL, "
                    + COL_CIPHERTEXT + " BLOB NOT NULL, "
                    + COL_UPDATED_AT + " INTEGER NOT NULL DEFAULT 0)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            onCreate(db);
            if (oldVersion < 2) {
                safeAlterAddColumn(db, "ALTER TABLE " + TABLE + " ADD COLUMN " + COL_ENTRY_TYPE + " TEXT NOT NULL DEFAULT 'secret'");
                safeAlterAddColumn(db, "ALTER TABLE " + TABLE + " ADD COLUMN " + COL_PASSWORD_ONLY + " INTEGER NOT NULL DEFAULT 1");
                safeAlterAddColumn(db, "ALTER TABLE " + TABLE + " ADD COLUMN " + COL_EXTRA_JSON + " TEXT NOT NULL DEFAULT ''");
            }
        }

        private static void safeAlterAddColumn(SQLiteDatabase db, String sql) {
            try {
                db.execSQL(sql);
            } catch (Throwable ignored) {
                // Column may already exist on upgraded schemas.
            }
        }
    }

    public static boolean isMcpEnabled(Context ctx) {
        if (ctx == null) return false;
        SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_SECURITY, Context.MODE_PRIVATE);
        return sp.getBoolean(KEY_VAULT_MCP_ENABLED, false);
    }

    public static void setMcpEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(PREFS_SECURITY, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_VAULT_MCP_ENABLED, enabled)
                .apply();
    }

    static void onVaultUiVisible(boolean visible) {
        if (visible) {
            ACTIVE_VAULT_UI.incrementAndGet();
        } else {
            while (true) {
                int cur = ACTIVE_VAULT_UI.get();
                if (cur <= 0) break;
                if (ACTIVE_VAULT_UI.compareAndSet(cur, cur - 1)) break;
            }
        }
    }

    public static boolean isVaultUiActive() {
        return ACTIVE_VAULT_UI.get() > 0;
    }

    private static DbHelper getHelper(Context ctx) {
        DbHelper h = helperInstance;
        if (h == null) {
            synchronized (LOCK) {
                h = helperInstance;
                if (h == null) {
                    h = new DbHelper(ctx);
                    helperInstance = h;
                }
            }
        }
        return h;
    }

    public static boolean isValidKey(String key) {
        return key != null && KEY_PATTERN.matcher(key.trim()).matches();
    }

    public static boolean isValidPackageName(String pkg) {
        return pkg != null && PKG_PATTERN.matcher(pkg.trim()).matches();
    }

    public static List<String> parsePackagesStrict(String rawCsv) throws InvalidPackageException {
        if (rawCsv == null || rawCsv.trim().isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> set = new LinkedHashSet<>();
        String[] parts = rawCsv.split("[,\\s]+");
        for (String p : parts) {
            String trimmed = p.trim();
            if (trimmed.isEmpty()) continue;
            if (!PKG_PATTERN.matcher(trimmed).matches()) {
                throw new InvalidPackageException(trimmed);
            }
            set.add(trimmed);
        }
        return new ArrayList<>(set);
    }

    public static List<String> parsePackagesJsonStrict(JSONArray arr) throws InvalidPackageException {
        if (arr == null || arr.length() == 0) {
            return Collections.emptyList();
        }
        Set<String> set = new LinkedHashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            Object raw = arr.opt(i);
            if (!(raw instanceof String)) {
                throw new InvalidPackageException(String.valueOf(raw));
            }
            String trimmed = ((String) raw).trim();
            if (trimmed.isEmpty()) {
                throw new InvalidPackageException("");
            }
            if (!PKG_PATTERN.matcher(trimmed).matches()) {
                throw new InvalidPackageException(trimmed);
            }
            set.add(trimmed);
        }
        return new ArrayList<>(set);
    }

    private static List<String> parsePackagesStored(String rawCsv) {
        if (rawCsv == null || rawCsv.trim().isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> set = new LinkedHashSet<>();
        String[] parts = rawCsv.split("[,\\s]+");
        for (String p : parts) {
            String trimmed = p.trim();
            if (!trimmed.isEmpty() && PKG_PATTERN.matcher(trimmed).matches()) {
                set.add(trimmed);
            }
        }
        return new ArrayList<>(set);
    }

    public static String joinPackages(List<String> pkgs) {
        if (pkgs == null || pkgs.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pkgs.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(pkgs.get(i));
        }
        return sb.toString();
    }

    private static byte[] buildAadV2(
            String key,
            String entryType,
            String pkgCsv,
            boolean requireConfirm,
            boolean passwordOnly) {
        String safeType = (entryType != null && !entryType.isEmpty()) ? entryType : ENTRY_TYPE_SECRET;
        String aadStr = "v2\0" + key + "\0" + safeType + "\0" + (pkgCsv != null ? pkgCsv : "")
                + "\0" + (requireConfirm ? "1" : "0") + "\0" + (passwordOnly ? "1" : "0");
        return aadStr.getBytes(StandardCharsets.UTF_8);
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    private static byte[][] encrypt(byte[] aad, String plaintext) throws Exception {
        byte[] plainBytes = plaintext.getBytes(StandardCharsets.UTF_8);
        try {
            SecretKey secretKey = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey);
            cipher.updateAAD(aad);
            byte[] ciphertext = cipher.doFinal(plainBytes);
            byte[] iv = cipher.getIV();
            return new byte[][]{iv, ciphertext};
        } finally {
            Arrays.fill(plainBytes, (byte) 0);
        }
    }

    private static String decrypt(byte[] aad, byte[] iv, byte[] ciphertext) throws Exception {
        SecretKey secretKey = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORM);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(aad);
        byte[] plainBytes = cipher.doFinal(ciphertext);
        try {
            return new String(plainBytes, StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(plainBytes, (byte) 0);
        }
    }

    private static String decryptWithMigrationFallback(
            String key,
            String entryType,
            String pkgCsv,
            boolean requireConfirm,
            boolean passwordOnly,
            byte[] iv,
            byte[] ciphertext) throws Exception {
        byte[] aadV2 = buildAadV2(key, entryType, pkgCsv, requireConfirm, passwordOnly);
        try {
            return decrypt(aadV2, iv, ciphertext);
        } catch (Exception v2Err) {
            // Legacy v1 compatibility (AAD = key only)
            return decrypt(key.getBytes(StandardCharsets.UTF_8), iv, ciphertext);
        }
    }

    private static SecretMeta readMetaFromCursor(Cursor c) {
        return new SecretMeta(
                c.getString(0),
                c.getString(1),
                c.getString(2),
                parsePackagesStored(c.getString(3)),
                c.getInt(4) != 0,
                c.getInt(5) != 0,
                c.getString(6),
                c.getLong(7));
    }

    public static SecretMeta getMetaStrict(Context ctx, String rawKey) throws VaultDbException {
        if (ctx == null || !isValidKey(rawKey)) return null;
        String key = rawKey.trim();
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.query(TABLE,
                        new String[]{COL_KEY, COL_LABEL, COL_ENTRY_TYPE, COL_ALLOWED_PKGS,
                                COL_REQUIRE_CONFIRM, COL_PASSWORD_ONLY, COL_EXTRA_JSON, COL_UPDATED_AT},
                        COL_KEY + "=?",
                        new String[]{key},
                        null, null, null);
                if (c.moveToFirst()) {
                    return readMetaFromCursor(c);
                }
                return null;
            } catch (Throwable t) {
                throw new VaultDbException("Vault read failed", t);
            } finally {
                if (c != null) c.close();
            }
        }
    }

    public static SecretMeta getMeta(Context ctx, String rawKey) {
        try {
            return getMetaStrict(ctx, rawKey);
        } catch (VaultDbException ignored) {
            return null;
        }
    }

    public static List<SecretMeta> listMetadataStrict(Context ctx) throws VaultDbException {
        List<SecretMeta> out = new ArrayList<>();
        if (ctx == null) return out;
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.query(TABLE,
                        new String[]{COL_KEY, COL_LABEL, COL_ENTRY_TYPE, COL_ALLOWED_PKGS,
                                COL_REQUIRE_CONFIRM, COL_PASSWORD_ONLY, COL_EXTRA_JSON, COL_UPDATED_AT},
                        null, null, null, null,
                        COL_KEY + " ASC");
                while (c.moveToNext()) {
                    out.add(readMetaFromCursor(c));
                }
                return out;
            } catch (Throwable t) {
                throw new VaultDbException("Vault list failed", t);
            } finally {
                if (c != null) c.close();
            }
        }
    }

    public static int getCount(Context ctx) {
        if (ctx == null) return 0;
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.rawQuery("SELECT COUNT(*) FROM " + TABLE, null);
                if (c.moveToFirst()) return c.getInt(0);
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
        return 0;
    }

    /**
     * Encrypts and stores a secret with policy metadata bound into GCM AAD.
     * Empty allowedPackages automatically forces requireConfirm=true.
     * When updating an existing key with plaintext==null, the secret is decrypted with the
     * previous AAD and re-encrypted with the new AAD inside a single SQLite transaction.
     */
    public static SecretMeta put(
            Context ctx,
            String rawKey,
            String label,
            String plaintext,
            List<String> allowedPackages,
            boolean requireConfirm,
            boolean passwordOnly) throws Exception {
        if (ctx == null) throw new IllegalArgumentException("Context required");
        if (!isValidKey(rawKey)) throw new IllegalArgumentException("invalid_key");
        String key = rawKey.trim();
        String safeLabel = label != null ? label.trim() : "";
        List<String> safePkgs = allowedPackages != null ? allowedPackages : Collections.emptyList();
        for (String p : safePkgs) {
            if (!isValidPackageName(p)) {
                throw new InvalidPackageException(p);
            }
        }
        String pkgCsv = joinPackages(safePkgs);
        boolean effectiveConfirm = requireConfirm || safePkgs.isEmpty();
        long now = System.currentTimeMillis();

        synchronized (LOCK) {
            SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
            db.beginTransaction();
            try {
                String entryType = ENTRY_TYPE_SECRET;
                String extraJson = "";
                String secretToEncrypt = plaintext;

                if (plaintext == null) {
                    Cursor c = null;
                    byte[] oldIv;
                    byte[] oldCt;
                    String oldPkgCsv;
                    boolean oldReqConfirm;
                    boolean oldPwdOnly;
                    try {
                        c = db.query(TABLE,
                                new String[]{COL_ENTRY_TYPE, COL_ALLOWED_PKGS, COL_REQUIRE_CONFIRM,
                                        COL_PASSWORD_ONLY, COL_EXTRA_JSON, COL_IV, COL_CIPHERTEXT},
                                COL_KEY + "=?",
                                new String[]{key},
                                null, null, null);
                        if (!c.moveToFirst()) {
                            throw new IllegalArgumentException("secret_not_found");
                        }
                        entryType = c.getString(0);
                        oldPkgCsv = c.getString(1);
                        oldReqConfirm = c.getInt(2) != 0;
                        oldPwdOnly = c.getInt(3) != 0;
                        extraJson = c.getString(4);
                        oldIv = c.getBlob(5);
                        oldCt = c.getBlob(6);
                    } finally {
                        if (c != null) c.close();
                    }
                    secretToEncrypt = decryptWithMigrationFallback(
                            key, entryType, oldPkgCsv, oldReqConfirm, oldPwdOnly, oldIv, oldCt);
                }

                byte[] newAad = buildAadV2(key, entryType, pkgCsv, effectiveConfirm, passwordOnly);
                byte[][] enc = encrypt(newAad, secretToEncrypt);

                ContentValues cv = new ContentValues();
                cv.put(COL_KEY, key);
                cv.put(COL_LABEL, safeLabel);
                cv.put(COL_ENTRY_TYPE, (entryType != null && !entryType.isEmpty()) ? entryType : ENTRY_TYPE_SECRET);
                cv.put(COL_ALLOWED_PKGS, pkgCsv);
                cv.put(COL_REQUIRE_CONFIRM, effectiveConfirm ? 1 : 0);
                cv.put(COL_PASSWORD_ONLY, passwordOnly ? 1 : 0);
                cv.put(COL_EXTRA_JSON, extraJson != null ? extraJson : "");
                cv.put(COL_IV, enc[0]);
                cv.put(COL_CIPHERTEXT, enc[1]);
                cv.put(COL_UPDATED_AT, now);
                db.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                db.setTransactionSuccessful();
                return new SecretMeta(
                        key, safeLabel, entryType, parsePackagesStored(pkgCsv),
                        effectiveConfirm, passwordOnly, extraJson, now);
            } finally {
                db.endTransaction();
            }
        }
    }

    public static boolean deleteStrict(Context ctx, String rawKey) throws VaultDbException {
        if (ctx == null || !isValidKey(rawKey)) return false;
        String key = rawKey.trim();
        synchronized (LOCK) {
            try {
                SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
                return db.delete(TABLE, COL_KEY + "=?", new String[]{key}) > 0;
            } catch (Throwable t) {
                throw new VaultDbException("Vault delete failed", t);
            }
        }
    }

    public static int clearAllStrict(Context ctx) throws VaultDbException {
        if (ctx == null) return 0;
        synchronized (LOCK) {
            try {
                SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
                return db.delete(TABLE, null, null);
            } catch (Throwable t) {
                throw new VaultDbException("Vault clear failed", t);
            }
        }
    }

    /**
     * Decrypts a secret in memory for immediate internal use (blind UI injection).
     * Callers must never serialize or log the plaintext value passed to the consumer.
     */
    static JSONObject useSecret(Context ctx, String rawKey, SecretConsumer consumer) throws Exception {
        if (ctx == null || !isValidKey(rawKey)) {
            return errorJson("invalid_key", "Key must match [A-Za-z0-9._-]{1,64}.");
        }
        String key = rawKey.trim();
        SecretMeta meta;
        String pkgCsv;
        byte[] iv;
        byte[] ciphertext;
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.query(TABLE,
                        new String[]{COL_KEY, COL_LABEL, COL_ENTRY_TYPE, COL_ALLOWED_PKGS,
                                COL_REQUIRE_CONFIRM, COL_PASSWORD_ONLY, COL_EXTRA_JSON,
                                COL_IV, COL_CIPHERTEXT, COL_UPDATED_AT},
                        COL_KEY + "=?",
                        new String[]{key},
                        null, null, null);
                if (!c.moveToFirst()) {
                    return errorJson("secret_not_found", "No secret found for key.");
                }
                pkgCsv = c.getString(3);
                meta = new SecretMeta(
                        c.getString(0),
                        c.getString(1),
                        c.getString(2),
                        parsePackagesStored(pkgCsv),
                        c.getInt(4) != 0,
                        c.getInt(5) != 0,
                        c.getString(6),
                        c.getLong(9));
                iv = c.getBlob(7);
                ciphertext = c.getBlob(8);
            } catch (Throwable t) {
                return errorJson("vault_db_error", "Failed to read secret vault database.");
            } finally {
                if (c != null) c.close();
            }
        }

        String plaintext;
        try {
            plaintext = decryptWithMigrationFallback(
                    meta.key, meta.entryType, pkgCsv, meta.requireConfirm, meta.passwordOnly, iv, ciphertext);
        } catch (Throwable t) {
            return errorJson("vault_key_unavailable",
                    "Could not decrypt secret. Vault key or metadata integrity check failed.");
        }
        return consumer.consume(plaintext, meta);
    }

    public static boolean isDeviceInteractiveAndUnlocked(Context ctx) {
        if (ctx == null) return false;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) {
                return false;
            }
            KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) {
                return false;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureNotificationChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    NOTIF_CHANNEL_ID,
                    AppLanguage.wrap(ctx).getString(R.string.vault_notif_channel_name),
                    NotificationManager.IMPORTANCE_HIGH);
            ch.enableVibration(true);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {
        }
    }

    private static boolean canDrawOverlays(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return Settings.canDrawOverlays(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void launchWithBalFallback(
            Context ctx, Intent intent, int notifId, String title, String body) {
        Context appCtx = ctx.getApplicationContext();
        boolean launchedDirect = false;
        try {
            appCtx.startActivity(intent);
            launchedDirect = true;
        } catch (Throwable ignored) {
        }
        if (!launchedDirect || !canDrawOverlays(appCtx)) {
            postHeadsUpPromptNotification(appCtx, intent, notifId, title, body);
        }
    }

    private static void postHeadsUpPromptNotification(
            Context ctx, Intent intent, int notifId, String title, String body) {
        try {
            ensureNotificationChannel(ctx);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                piFlags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getActivity(ctx, notifId, intent, piFlags);
            Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? new Notification.Builder(ctx, NOTIF_CHANNEL_ID)
                    : new Notification.Builder(ctx).setPriority(Notification.PRIORITY_HIGH);
            b.setSmallIcon(R.drawable.ic_sub_safety)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_CALL);
            nm.notify(notifId, b.build());
        } catch (SecurityException ignored) {
            // POST_NOTIFICATIONS not granted on Android 13+
        } catch (Throwable ignored) {
        }
    }

    private static void cancelVaultNotification(Context ctx, int notifId) {
        if (ctx == null || notifId <= 0) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getApplicationContext()
                    .getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(notifId);
        } catch (Throwable ignored) {
        }
    }

    public static PromptResult requestUserSecretInput(
            Context ctx,
            String key,
            String label,
            String hint,
            String inputType,
            List<String> allowedPackages,
            Boolean requireConfirmOverride,
            Boolean passwordOnlyOverride,
            String clientName,
            int timeoutSec) {
        if (ctx == null) {
            return new PromptResult(false, false, false, false, "no_context", "Application context unavailable.");
        }
        if (!isValidKey(key)) {
            return new PromptResult(false, false, false, false, "invalid_key",
                    "Key must match [A-Za-z0-9._-]{1,64}.");
        }
        if (!isDeviceInteractiveAndUnlocked(ctx)) {
            return new PromptResult(false, false, false, false, "device_locked",
                    "Device screen is off or locked. Unlock the device and try again.");
        }
        int clampedTimeout = Math.max(15, Math.min(300, timeoutSec));
        String reqId = UUID.randomUUID().toString();
        int notifId = NOTIF_SEQ.incrementAndGet();
        PendingPrompt pending = new PendingPrompt(notifId);
        PENDING_PROMPTS.put(reqId, pending);
        String safeClient = (clientName != null && !clientName.trim().isEmpty()) ? clientName.trim() : "MCP Client";
        try {
            Context appCtx = ctx.getApplicationContext();
            Intent i = new Intent(appCtx, VaultInputActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            i.putExtra(VaultInputActivity.EXTRA_REQ_ID, reqId);
            i.putExtra(VaultInputActivity.EXTRA_KEY, key.trim());
            i.putExtra(VaultInputActivity.EXTRA_LABEL, label != null ? label.trim() : "");
            i.putExtra(VaultInputActivity.EXTRA_HINT, hint != null ? hint.trim() : "");
            i.putExtra(VaultInputActivity.EXTRA_INPUT_TYPE, inputType != null ? inputType.trim() : "password");
            i.putExtra(VaultInputActivity.EXTRA_ALLOWED_PKGS, joinPackages(allowedPackages));
            if (requireConfirmOverride != null) {
                i.putExtra(VaultInputActivity.EXTRA_REQUIRE_CONFIRM, requireConfirmOverride.booleanValue());
            }
            if (passwordOnlyOverride != null) {
                i.putExtra(VaultInputActivity.EXTRA_PASSWORD_ONLY, passwordOnlyOverride.booleanValue());
            }
            i.putExtra(VaultInputActivity.EXTRA_CLIENT_NAME, safeClient);
            i.putExtra(VaultInputActivity.EXTRA_EDIT_MODE, false);

            Context loc = AppLanguage.wrap(appCtx);
            launchWithBalFallback(
                    appCtx,
                    i,
                    notifId,
                    loc.getString(R.string.vault_notif_prompt_title),
                    loc.getString(R.string.vault_notif_prompt_body, safeClient, key.trim()));

            boolean done = pending.latch.await(clampedTimeout, TimeUnit.SECONDS);
            if (!done || pending.result == null) {
                if (pending.settled.compareAndSet(false, true)) {
                    VaultInputActivity act = pending.activityRef.get();
                    if (act != null) {
                        new Handler(Looper.getMainLooper()).post(act::finishFromTimeout);
                    }
                    return new PromptResult(false, false, false, true, "timeout",
                            "Timed out waiting for user input (" + clampedTimeout + "s).");
                }
                return pending.result != null
                        ? pending.result
                        : new PromptResult(false, false, false, true, "timeout",
                                "Timed out waiting for user input.");
            }
            return pending.result;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            if (pending.settled.compareAndSet(false, true)) {
                VaultInputActivity act = pending.activityRef.get();
                if (act != null) {
                    new Handler(Looper.getMainLooper()).post(act::finishFromTimeout);
                }
            }
            return new PromptResult(false, false, true, false, "interrupted", "Prompt interrupted.");
        } catch (Throwable t) {
            return new PromptResult(false, false, false, false, "launch_failed",
                    "Could not open secure input sheet.");
        } finally {
            PENDING_PROMPTS.remove(reqId);
            cancelVaultNotification(ctx, notifId);
        }
    }

    static void registerPromptActivity(String reqId, VaultInputActivity activity) {
        if (reqId == null) return;
        PendingPrompt pending = PENDING_PROMPTS.get(reqId);
        if (pending != null) {
            pending.activityRef = new WeakReference<>(activity);
        }
    }

    static boolean isPromptActive(String reqId) {
        if (reqId == null) return false;
        PendingPrompt pending = PENDING_PROMPTS.get(reqId);
        return pending != null && !pending.settled.get();
    }

    static void completePrompt(String reqId, PromptResult result) {
        if (reqId == null) return;
        PendingPrompt pending = PENDING_PROMPTS.get(reqId);
        if (pending != null && pending.settled.compareAndSet(false, true)) {
            pending.result = result;
            pending.latch.countDown();
        }
    }

    public static ConfirmResult requestFillApproval(
            Context ctx,
            String key,
            String label,
            String targetPkg,
            String targetAppName,
            boolean isPasswordField,
            String clientName,
            int timeoutSec) {
        if (ctx == null) {
            return new ConfirmResult(false, false, false, "no_context", "Application context unavailable.");
        }
        if (!isDeviceInteractiveAndUnlocked(ctx)) {
            return new ConfirmResult(false, false, false, "device_locked",
                    "Device screen is off or locked. Unlock the device and try again.");
        }
        int clampedTimeout = Math.max(15, Math.min(120, timeoutSec));
        String reqId = UUID.randomUUID().toString();
        int notifId = NOTIF_SEQ.incrementAndGet();
        PendingConfirm pending = new PendingConfirm(notifId);
        PENDING_CONFIRMS.put(reqId, pending);
        String safeClient = (clientName != null && !clientName.trim().isEmpty()) ? clientName.trim() : "MCP Client";
        try {
            Context appCtx = ctx.getApplicationContext();
            Intent i = new Intent(appCtx, VaultConfirmActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            i.putExtra(VaultConfirmActivity.EXTRA_REQ_ID, reqId);
            i.putExtra(VaultConfirmActivity.EXTRA_KEY, key != null ? key : "");
            i.putExtra(VaultConfirmActivity.EXTRA_LABEL, label != null ? label : "");
            i.putExtra(VaultConfirmActivity.EXTRA_TARGET_PKG, targetPkg != null ? targetPkg : "");
            i.putExtra(VaultConfirmActivity.EXTRA_TARGET_APP, targetAppName != null ? targetAppName : "");
            i.putExtra(VaultConfirmActivity.EXTRA_IS_PASSWORD_FIELD, isPasswordField);
            i.putExtra(VaultConfirmActivity.EXTRA_CLIENT_NAME, safeClient);

            Context loc = AppLanguage.wrap(appCtx);
            String appDisplay = (targetAppName != null && !targetAppName.isEmpty())
                    ? targetAppName : (targetPkg != null ? targetPkg : "");
            launchWithBalFallback(
                    appCtx,
                    i,
                    notifId,
                    loc.getString(R.string.vault_notif_confirm_title),
                    loc.getString(R.string.vault_notif_confirm_body, safeClient, key != null ? key : "", appDisplay));

            boolean done = pending.latch.await(clampedTimeout, TimeUnit.SECONDS);
            if (!done || pending.result == null) {
                if (pending.settled.compareAndSet(false, true)) {
                    VaultConfirmActivity act = pending.activityRef.get();
                    if (act != null) {
                        new Handler(Looper.getMainLooper()).post(act::finishFromTimeout);
                    }
                    return new ConfirmResult(false, false, true, "timeout",
                            "Timed out waiting for fill approval (" + clampedTimeout + "s).");
                }
                return pending.result != null
                        ? pending.result
                        : new ConfirmResult(false, false, true, "timeout", "Timed out waiting for fill approval.");
            }
            return pending.result;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            if (pending.settled.compareAndSet(false, true)) {
                VaultConfirmActivity act = pending.activityRef.get();
                if (act != null) {
                    new Handler(Looper.getMainLooper()).post(act::finishFromTimeout);
                }
            }
            return new ConfirmResult(false, true, false, "interrupted", "Approval interrupted.");
        } catch (Throwable t) {
            return new ConfirmResult(false, false, false, "launch_failed",
                    "Could not open confirmation sheet.");
        } finally {
            PENDING_CONFIRMS.remove(reqId);
            cancelVaultNotification(ctx, notifId);
        }
    }

    static void registerConfirmActivity(String reqId, VaultConfirmActivity activity) {
        if (reqId == null) return;
        PendingConfirm pending = PENDING_CONFIRMS.get(reqId);
        if (pending != null) {
            pending.activityRef = new WeakReference<>(activity);
        }
    }

    static boolean isConfirmActive(String reqId) {
        if (reqId == null) return false;
        PendingConfirm pending = PENDING_CONFIRMS.get(reqId);
        return pending != null && !pending.settled.get();
    }

    static void completeConfirm(String reqId, ConfirmResult result) {
        if (reqId == null) return;
        PendingConfirm pending = PENDING_CONFIRMS.get(reqId);
        if (pending != null && pending.settled.compareAndSet(false, true)) {
            pending.result = result;
            pending.latch.countDown();
        }
    }

    private static JSONObject errorJson(String code, String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error_code", code);
            o.put("error", message);
        } catch (Throwable ignored) {
        }
        return o;
    }
}
