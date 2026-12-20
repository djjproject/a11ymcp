package com.djjproject.a11ymcp;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * SQLite-backed persistent JSON key-value store for goja script variables
 * (getVar / setVar / delVar / listVars).
 * Automatically migrates legacy SharedPreferences ("a11y_script_vars") on first access.
 */
public final class ScriptVarStore {
    private static final String LEGACY_PREFS = "a11y_script_vars";
    private static final String LEGACY_KEY_JSON = "vars_json";
    private static final String LEGACY_MIGRATED_FLAG = "migrated_to_sqlite_v1";

    private static final String DB_NAME = "a11y_script_vars.db";
    private static final int DB_VERSION = 1;
    private static final String TABLE = "script_vars";
    private static final String COL_KEY = "k";
    private static final String COL_VAL = "v";
    private static final String COL_UPDATED = "updated_at";

    private static final Object LOCK = new Object();
    private static volatile DbHelper helperInstance = null;
    private static volatile boolean migratedChecked = false;
    private static volatile long changeVersion = 1L;

    private ScriptVarStore() {
    }

    public static final class LookupResult {
        public final boolean found;
        public final Object value;

        LookupResult(boolean found, Object value) {
            this.found = found;
            this.value = value;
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
                    + COL_VAL + " TEXT NOT NULL, "
                    + COL_UPDATED + " INTEGER NOT NULL DEFAULT 0)");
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
        ensureMigrated(ctx, h);
        return h;
    }

    private static void ensureMigrated(Context ctx, DbHelper helper) {
        if (migratedChecked || ctx == null) return;
        synchronized (LOCK) {
            if (migratedChecked) return;
            try {
                SharedPreferences sp = ctx.getApplicationContext()
                        .getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE);
                if (!sp.getBoolean(LEGACY_MIGRATED_FLAG, false)) {
                    String raw = sp.getString(LEGACY_KEY_JSON, "");
                    if (raw != null && !raw.trim().isEmpty()) {
                        JSONObject legacy = new JSONObject(raw);
                        if (legacy.length() > 0) {
                            SQLiteDatabase db = helper.getWritableDatabase();
                            long now = System.currentTimeMillis();
                            db.beginTransaction();
                            try {
                                Iterator<String> it = legacy.keys();
                                while (it.hasNext()) {
                                    String k = it.next();
                                    if (k == null || k.isEmpty() || legacy.isNull(k)) continue;
                                    String encoded = encodeValue(legacy.opt(k));
                                    ContentValues cv = new ContentValues();
                                    cv.put(COL_KEY, k);
                                    cv.put(COL_VAL, encoded);
                                    cv.put(COL_UPDATED, now);
                                    db.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                                }
                                db.setTransactionSuccessful();
                                changeVersion++;
                            } finally {
                                db.endTransaction();
                            }
                        }
                    }
                    sp.edit().putBoolean(LEGACY_MIGRATED_FLAG, true).apply();
                }
            } catch (Throwable ignored) {
            } finally {
                migratedChecked = true;
            }
        }
    }

    private static String encodeValue(Object value) {
        JSONArray arr = new JSONArray();
        arr.put(value == null ? JSONObject.NULL : value);
        return arr.toString();
    }

    private static Object decodeValue(String encoded) {
        if (encoded == null) return null;
        try {
            JSONArray arr = new JSONArray(encoded);
            if (arr.length() == 0 || arr.isNull(0)) return null;
            return arr.get(0);
        } catch (Exception e) {
            return encoded;
        }
    }

    public static long getVersion() {
        return changeVersion;
    }

    public static int count(Context ctx) {
        if (ctx == null) return 0;
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.rawQuery("SELECT COUNT(*) FROM " + TABLE, null);
                if (c != null && c.moveToFirst()) {
                    return c.getInt(0);
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.close(); } catch (Throwable ignored) {}
            }
            return 0;
        }
    }

    public static long totalBytes(Context ctx) {
        if (ctx == null) return 0L;
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.rawQuery(
                        "SELECT COALESCE(SUM(LENGTH(CAST(" + COL_KEY + " AS BLOB)) + LENGTH(CAST(" + COL_VAL + " AS BLOB))), 0) FROM " + TABLE,
                        null);
                if (c != null && c.moveToFirst()) {
                    return c.getLong(0);
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.close(); } catch (Throwable ignored) {}
            }
            return 0L;
        }
    }

    public static List<String> listKeys(Context ctx, String queryFilter) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        String q = queryFilter != null ? queryFilter.trim() : "";
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                if (q.isEmpty()) {
                    c = db.query(TABLE, new String[]{COL_KEY}, null, null, null, null, COL_KEY + " COLLATE NOCASE ASC");
                } else {
                    String escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
                    c = db.query(
                            TABLE,
                            new String[]{COL_KEY},
                            COL_KEY + " LIKE ? ESCAPE '\\' COLLATE NOCASE",
                            new String[]{"%" + escaped + "%"},
                            null, null,
                            COL_KEY + " COLLATE NOCASE ASC");
                }
                if (c != null) {
                    while (c.moveToNext()) {
                        String k = c.getString(0);
                        if (k != null && !k.isEmpty()) out.add(k);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.close(); } catch (Throwable ignored) {}
            }
            return out;
        }
    }

    public static LookupResult lookupVar(Context ctx, String key) {
        if (ctx == null || key == null || key.isEmpty()) {
            return new LookupResult(false, null);
        }
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.query(TABLE, new String[]{COL_VAL}, COL_KEY + "=?", new String[]{key}, null, null, null, "1");
                if (c != null && c.moveToFirst()) {
                    return new LookupResult(true, decodeValue(c.getString(0)));
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.close(); } catch (Throwable ignored) {}
            }
            return new LookupResult(false, null);
        }
    }

    public static Object getVar(Context ctx, String key) {
        LookupResult r = lookupVar(ctx, key);
        return r.found ? r.value : null;
    }

    public static boolean setVar(Context ctx, String key, Object value) {
        if (ctx == null || key == null || key.isEmpty()) return false;
        synchronized (LOCK) {
            try {
                SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
                if (value == null || value == JSONObject.NULL) {
                    db.delete(TABLE, COL_KEY + "=?", new String[]{key});
                } else {
                    ContentValues cv = new ContentValues();
                    cv.put(COL_KEY, key);
                    cv.put(COL_VAL, encodeValue(value));
                    cv.put(COL_UPDATED, System.currentTimeMillis());
                    db.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
                changeVersion++;
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    public static boolean delVar(Context ctx, String key) {
        if (ctx == null || key == null || key.isEmpty()) return false;
        synchronized (LOCK) {
            try {
                SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
                db.delete(TABLE, COL_KEY + "=?", new String[]{key});
                changeVersion++;
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    public static JSONObject loadAll(Context ctx) {
        JSONObject out = new JSONObject();
        if (ctx == null) return out;
        synchronized (LOCK) {
            Cursor c = null;
            try {
                SQLiteDatabase db = getHelper(ctx).getReadableDatabase();
                c = db.query(TABLE, new String[]{COL_KEY, COL_VAL}, null, null, null, null, COL_KEY + " COLLATE NOCASE ASC");
                if (c != null) {
                    while (c.moveToNext()) {
                        String k = c.getString(0);
                        String v = c.getString(1);
                        if (k != null && !k.isEmpty()) {
                            Object decoded = decodeValue(v);
                            if (decoded != null) {
                                out.put(k, decoded);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.close(); } catch (Throwable ignored) {}
            }
            return out;
        }
    }

    public static void applyPatch(Context ctx, JSONObject patch) {
        if (ctx == null || patch == null || patch.length() == 0) return;
        synchronized (LOCK) {
            try {
                SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
                long now = System.currentTimeMillis();
                db.beginTransaction();
                try {
                    Iterator<String> keys = patch.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        if (k == null || k.isEmpty()) continue;
                        if (patch.isNull(k)) {
                            db.delete(TABLE, COL_KEY + "=?", new String[]{k});
                        } else {
                            ContentValues cv = new ContentValues();
                            cv.put(COL_KEY, k);
                            cv.put(COL_VAL, encodeValue(patch.opt(k)));
                            cv.put(COL_UPDATED, now);
                            db.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                        }
                    }
                    db.setTransactionSuccessful();
                    changeVersion++;
                } finally {
                    db.endTransaction();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    public static void clearAll(Context ctx) {
        if (ctx == null) return;
        synchronized (LOCK) {
            try {
                SQLiteDatabase db = getHelper(ctx).getWritableDatabase();
                db.delete(TABLE, null, null);
                changeVersion++;
            } catch (Throwable ignored) {
            }
        }
    }
}
