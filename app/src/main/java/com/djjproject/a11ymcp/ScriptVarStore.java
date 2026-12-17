package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import org.json.JSONObject;

/**
 * Persistent JSON key-value store for goja script variables (getVar / setVar / delVar).
 * Enforces max 200 keys and 256KB serialized size.
 */
public final class ScriptVarStore {
    private static final String PREFS = "a11y_script_vars";
    private static final String KEY_JSON = "vars_json";
    private static final int MAX_KEYS = 200;
    private static final int MAX_BYTES = 256 * 1024;
    private static final Object LOCK = new Object();

    private ScriptVarStore() {
    }

    public static JSONObject loadAll(Context ctx) {
        if (ctx == null) return new JSONObject();
        synchronized (LOCK) {
            try {
                SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                String raw = sp.getString(KEY_JSON, "{}");
                if (raw == null || raw.trim().isEmpty()) return new JSONObject();
                return new JSONObject(raw);
            } catch (Exception e) {
                return new JSONObject();
            }
        }
    }

    public static void applyPatch(Context ctx, JSONObject patch) {
        if (ctx == null || patch == null || patch.length() == 0) return;
        synchronized (LOCK) {
            try {
                JSONObject cur = loadAll(ctx);
                Iterator<String> keys = patch.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    if (k == null || k.isEmpty()) continue;
                    if (patch.isNull(k)) {
                        cur.remove(k);
                    } else {
                        if (!cur.has(k) && cur.length() >= MAX_KEYS) {
                            continue;
                        }
                        cur.put(k, patch.opt(k));
                    }
                }
                String serialized = cur.toString();
                if (serialized.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES) {
                    ctx.getApplicationContext()
                            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .putString(KEY_JSON, serialized)
                            .apply();
                }
            } catch (Exception ignored) {
            }
        }
    }

    public static void clearAll(Context ctx) {
        if (ctx == null) return;
        synchronized (LOCK) {
            ctx.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_JSON, "{}")
                    .apply();
        }
    }
}
