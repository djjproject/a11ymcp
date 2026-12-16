package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import org.json.JSONObject;

/**
 * JNI bridge to the Go ADB TLS 1.3 + SPAKE2 client in libtsnet.so.
 */
public final class WadbClient {
    private static final String PREFS = ShizukuBridge.UI_PREFS;
    private static final String KEY_WADB_PAIRED = "wadb_paired";
    private static final String KEY_WADB_HOST = "wadb_host";
    private static final String KEY_WADB_PORT = "wadb_port";

    private WadbClient() {
    }

    public static native String nativePair(String keyDir, String host, int port, String code);

    public static native String nativeExec(String keyDir, String host, int port, String cmd);

    private static String getKeyDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "wadb_keys");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir.getAbsolutePath();
    }

    public static boolean isPaired(Context ctx) {
        if (ctx == null) return false;
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_WADB_PAIRED, false);
    }

    public static void setPaired(Context ctx, boolean paired) {
        if (ctx == null) return;
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_WADB_PAIRED, paired).apply();
    }

    public static void saveConnectEndpoint(Context ctx, String host, int port) {
        if (ctx == null) return;
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_WADB_HOST, host != null ? host : "127.0.0.1")
                .putInt(KEY_WADB_PORT, port)
                .apply();
    }

    public static String getConnectHost(Context ctx) {
        if (ctx == null) return "127.0.0.1";
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_WADB_HOST, "127.0.0.1");
    }

    public static int getConnectPort(Context ctx) {
        if (ctx == null) return 0;
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_WADB_PORT, 0);
    }

    public static JSONObject pair(Context ctx, String host, int port, String code) {
        JSONObject err = new JSONObject();
        try {
            if (!TsnetBridge.ensureLoaded()) {
                err.put("ok", false);
                err.put("error", "libtsnet.so not loaded");
                return err;
            }
            String raw = nativePair(getKeyDir(ctx), host, port, code);
            JSONObject obj = new JSONObject(raw);
            if (obj.optBoolean("ok", false)) {
                setPaired(ctx, true);
            }
            return obj;
        } catch (UnsatisfiedLinkError ule) {
            try {
                err.put("ok", false);
                err.put("error", "WADB native symbols not present in libtsnet.so");
            } catch (Exception ignored) {
            }
            return err;
        } catch (Throwable t) {
            try {
                err.put("ok", false);
                err.put("error", String.valueOf(t.getMessage()));
            } catch (Exception ignored) {
            }
            return err;
        }
    }

    public static String exec(Context ctx, String cmd) {
        int port = getConnectPort(ctx);
        if (port <= 0) {
            return "{\"exit\":-1,\"stderr\":\"WADB connect port not discovered\"}";
        }
        String host = getConnectHost(ctx);
        try {
            if (!TsnetBridge.ensureLoaded()) {
                return "{\"exit\":-1,\"stderr\":\"libtsnet.so not loaded\"}";
            }
            return nativeExec(getKeyDir(ctx), host, port, cmd);
        } catch (UnsatisfiedLinkError ule) {
            return "{\"exit\":-1,\"stderr\":\"WADB native symbols not present in libtsnet.so\"}";
        } catch (Throwable t) {
            return "{\"exit\":-1,\"stderr\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
        }
    }
}
