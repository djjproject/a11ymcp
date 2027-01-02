package com.djjproject.a11ymcp;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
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
import java.util.concurrent.TimeUnit;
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
 * are only decrypted inside in-process callbacks for blind UI injection.
 */
public final class SecretVaultStore {
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEY_ALIAS = "a11ymcp_secret_vault_v1";
    private static final String CIPHER_TRANSFORM = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    private static final String DB_NAME = "a11y_secret_vault.db";
    private static final int DB_VERSION = 1;
    private static final String TABLE = "vault_secrets";
    private static final String COL_KEY = "k";
    private static final String COL_LABEL = "label";
    private static final String COL_ALLOWED_PKGS = "allowed_pkgs";
    private static final String COL_REQUIRE_CONFIRM = "require_confirm";
    private static final String COL_IV = "iv";
    private static final String COL_CIPHERTEXT = "ciphertext";
    private static final String COL_UPDATED_AT = "updated_at";

    private static final Pattern KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final Pattern PKG_PATTERN = Pattern.compile("^[A-Za-z0-9._]+$");

    private static final Object LOCK = new Object();
    private static volatile DbHelper helperInstance = null;

    private static final ConcurrentHashMap<String, PendingPrompt> PENDING_PROMPTS =
            new ConcurrentHashMap<>();

    private SecretVaultStore() {
    }

    public interface SecretConsumer {
        JSONObject consume(String plaintext, SecretMeta meta) throws Exception;
    }

    public static final class SecretMeta {
        public final String key;
        public final String label;
        public final List<String> allowedPackages;
        public final boolean requireConfirm;
        public final long updatedAt;

        SecretMeta(String key, String label, List<String> allowedPackages, boolean requireConfirm, long updatedAt) {
            this.key = key;
            this.label = label != null ? label : "";
            this.allowedPackages = allowedPackages != null
                    ? Collections.unmodifiableList(allowedPackages)
                    : Collections.emptyList();
            this.requireConfirm = requireConfirm;
            this.updatedAt = updatedAt;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("key", key);
                if (!label.isEmpty()) o.put("label", label);
                o.put("allowed_packages", new JSONArray(allowedPackages));
                o.put("require_confirm", requireConfirm);
                o.put("has_value", true);
                o.put("updated_at", updatedAt);
            } catch (Throwable ignored) {
            }
            return o;
        }

        public boolean isPackageAllowed(String foregroundPkg) {
            if (allowedPackages.isEmpty()) return true;
            if (foregroundPkg == null || foregroundPkg.trim().isEmpty()) return false;
            String fg = foregroundPkg.trim();
            for (String allowed : allowedPackages) {
                if (fg.equals(allowed)) return true;
            }
            return false;
        }

        public String allowedPackagesCsv() {
            if (allowedPackages.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < allowedPackages.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(allowedPackages.get(i));
            }
            return sb.toString();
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

    private static final class PendingPrompt {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile PromptResult result = null;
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
                    + COL_ALLOWED_PKGS + " TEXT NOT NULL DEFAULT '', "
                    + COL_REQUIRE_CONFIRM + " INTEGER NOT NULL DEFAULT 0, "
                    + COL_IV + " BLOB NOT NULL, "
                    + COL_CIPHERTEXT + " BLOB NOT NULL, "
                    + COL_UPDATED_AT + " INTEGER NOT NULL DEFAULT 0)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            onCreate(db);
        }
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

    public static List<String> parsePackagesList(String rawCsv) {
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

    public static List<String> parsePackagesJson(JSONArray arr) {
        if (arr == null || arr.length() == 0) {
            return Collections.emptyList();
        }
        Set<String> set = new LinkedHashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            String p = arr.optString(i, "").trim();
            if (!p.isEmpty() && PKG_PATTERN.matcher(p).matches()) {
                set.add(p);
            }
        }
        return new ArrayList<>(set);
    }

    private static String joinPackages(List<String> pkgs) {
        if (pkgs == null || pkgs.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pkgs.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(pkgs.get(i));
        }
        return sb.toString();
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

    private static byte[][] encrypt(String key, String plaintext) throws Exception {
        byte[] plainBytes = plaintext.getBytes(StandardCharsets.UTF_8);
        try {
            SecretKey secretKey = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey);
            cipher.updateAAD(key.getBytes(StandardCharsets.UTF_8));
            byte[] ciphertext = cipher.doFinal(plainBytes);
            byte[] iv = cipher.getIV();
            return new byte[][]{iv, ciphertext};
        } finally {
            Arrays.fill(plainBytes, (byte) 0);
        }
    }

    private static String decrypt(String key, byte[] iv, byte[] ciphertext) throws Exception {
        SecretKey secretKey = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORM);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(key.getBytes(StandardCharsets.UTF_8));
        byte[] plainBytes = cipher.doFinal(ciphertext);
        try {
            return new String(plainBytes, StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(plainBytes, (byte) 0);
        }
    }

    public static SecretMeta getMeta(Context ctx, String rawKey) {
        if (ctx == null || !isValidKey(rawKey)) return null;
        String key = rawKey.trim();
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.query(TABLE,
                        new String[]{COL_KEY, COL_LABEL, COL_ALLOWED_PKGS, COL_REQUIRE_CONFIRM, COL_UPDATED_AT},
                        COL_KEY + "=?",
                        new String[]{key},
                        null, null, null);
                if (c.moveToFirst()) {
                    return new SecretMeta(
                            c.getString(0),
                            c.getString(1),
                            parsePackagesList(c.getString(2)),
                            c.getInt(3) != 0,
                            c.getLong(4));
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
        return null;
    }

    public static List<SecretMeta> listMetadata(Context ctx) {
        List<SecretMeta> out = new ArrayList<>();
        if (ctx == null) return out;
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.query(TABLE,
                        new String[]{COL_KEY, COL_LABEL, COL_ALLOWED_PKGS, COL_REQUIRE_CONFIRM, COL_UPDATED_AT},
                        null, null, null, null,
                        COL_KEY + " ASC");
                while (c.moveToNext()) {
                    out.add(new SecretMeta(
                            c.getString(0),
                            c.getString(1),
                            parsePackagesList(c.getString(2)),
                            c.getInt(3) != 0,
                            c.getLong(4)));
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
        return out;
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
     * Encrypts and stores a secret. When updating an existing key and plaintext is null,
     * only the metadata (label, allowedPackages, requireConfirm) is updated.
     */
    public static SecretMeta put(
            Context ctx,
            String rawKey,
            String label,
            String plaintext,
            List<String> allowedPackages,
            boolean requireConfirm) throws Exception {
        if (ctx == null) throw new IllegalArgumentException("Context required");
        if (!isValidKey(rawKey)) throw new IllegalArgumentException("invalid_key");
        String key = rawKey.trim();
        String safeLabel = label != null ? label.trim() : "";
        String pkgCsv = joinPackages(allowedPackages);
        long now = System.currentTimeMillis();

        synchronized (LOCK) {
            SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put(COL_LABEL, safeLabel);
            cv.put(COL_ALLOWED_PKGS, pkgCsv);
            cv.put(COL_REQUIRE_CONFIRM, requireConfirm ? 1 : 0);
            cv.put(COL_UPDATED_AT, now);

            if (plaintext == null) {
                int updated = db.update(TABLE, cv, COL_KEY + "=?", new String[]{key});
                if (updated == 0) {
                    throw new IllegalArgumentException("secret_not_found");
                }
            } else {
                byte[][] enc = encrypt(key, plaintext);
                cv.put(COL_KEY, key);
                cv.put(COL_IV, enc[0]);
                cv.put(COL_CIPHERTEXT, enc[1]);
                db.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            }
        }
        return new SecretMeta(key, safeLabel, parsePackagesList(pkgCsv), requireConfirm, now);
    }

    public static boolean delete(Context ctx, String rawKey) {
        if (ctx == null || !isValidKey(rawKey)) return false;
        String key = rawKey.trim();
        synchronized (LOCK) {
            try {
                SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
                return db.delete(TABLE, COL_KEY + "=?", new String[]{key}) > 0;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    public static int clearAll(Context ctx) {
        if (ctx == null) return 0;
        synchronized (LOCK) {
            try {
                SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
                return db.delete(TABLE, null, null);
            } catch (Throwable ignored) {
                return 0;
            }
        }
    }

    /**
     * Decrypts a secret in memory for immediate internal use (e.g. blind UI injection).
     * Callers must never serialize or log the plaintext value passed to the consumer.
     */
    static JSONObject useSecret(Context ctx, String rawKey, SecretConsumer consumer) throws Exception {
        if (ctx == null || !isValidKey(rawKey)) {
            return errorJson("invalid_key", "Key must match [A-Za-z0-9._-]{1,64}.");
        }
        String key = rawKey.trim();
        SecretMeta meta;
        byte[] iv;
        byte[] ciphertext;
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.query(TABLE,
                        new String[]{COL_KEY, COL_LABEL, COL_ALLOWED_PKGS, COL_REQUIRE_CONFIRM,
                                COL_IV, COL_CIPHERTEXT, COL_UPDATED_AT},
                        COL_KEY + "=?",
                        new String[]{key},
                        null, null, null);
                if (!c.moveToFirst()) {
                    return errorJson("secret_not_found", "No secret found for key: " + key);
                }
                meta = new SecretMeta(
                        c.getString(0),
                        c.getString(1),
                        parsePackagesList(c.getString(2)),
                        c.getInt(3) != 0,
                        c.getLong(6));
                iv = c.getBlob(4);
                ciphertext = c.getBlob(5);
            } finally {
                if (c != null) c.close();
            }
        }

        String plaintext;
        try {
            plaintext = decrypt(key, iv, ciphertext);
        } catch (Throwable t) {
            return errorJson("vault_key_unavailable",
                    "Could not decrypt secret. The Android Keystore key may have been reset or invalidated.");
        }
        return consumer.consume(plaintext, meta);
    }

    public static PromptResult requestUserSecretInput(
            Context ctx,
            String key,
            String label,
            String hint,
            String inputType,
            List<String> allowedPackages,
            Boolean requireConfirmOverride,
            String clientName,
            int timeoutSec) {
        if (ctx == null) {
            return new PromptResult(false, false, false, false, "no_context", "Application context unavailable.");
        }
        if (!isValidKey(key)) {
            return new PromptResult(false, false, false, false, "invalid_key",
                    "Key must match [A-Za-z0-9._-]{1,64}.");
        }
        int clampedTimeout = Math.max(15, Math.min(300, timeoutSec));
        String reqId = UUID.randomUUID().toString();
        PendingPrompt pending = new PendingPrompt();
        PENDING_PROMPTS.put(reqId, pending);
        try {
            Intent i = new Intent(ctx.getApplicationContext(), VaultInputActivity.class);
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
            i.putExtra(VaultInputActivity.EXTRA_CLIENT_NAME,
                    (clientName != null && !clientName.trim().isEmpty()) ? clientName.trim() : "MCP Client");
            i.putExtra(VaultInputActivity.EXTRA_EDIT_MODE, false);
            ctx.getApplicationContext().startActivity(i);

            boolean done = pending.latch.await(clampedTimeout, TimeUnit.SECONDS);
            if (!done || pending.result == null) {
                return new PromptResult(false, false, false, true, "timeout",
                        "Timed out waiting for user input (" + clampedTimeout + "s).");
            }
            return pending.result;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return new PromptResult(false, false, true, false, "interrupted", "Prompt interrupted.");
        } catch (Throwable t) {
            return new PromptResult(false, false, false, false, "launch_failed",
                    "Could not open secure input sheet: " + t.getMessage());
        } finally {
            PENDING_PROMPTS.remove(reqId);
        }
    }

    static void completePrompt(String reqId, PromptResult result) {
        if (reqId == null) return;
        PendingPrompt pending = PENDING_PROMPTS.get(reqId);
        if (pending != null) {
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
