package com.djjproject.a11ymcp;

import android.content.Context;
import java.io.File;
import org.json.JSONObject;

public class TsnetBridge {
    private static volatile boolean loadAttempted = false;
    private static volatile boolean loaded = false;
    private static volatile String loadError = null;
    private static final Object loadLock = new Object();

    public static boolean ensureLoaded() {
        if (loadAttempted) return loaded;
        synchronized (loadLock) {
            if (loadAttempted) return loaded;
            try {
                System.loadLibrary("tsnet");
                loaded = true;
            } catch (Throwable t) {
                loadError = t.getMessage();
                loaded = false;
            } finally {
                loadAttempted = true;
            }
            return loaded;
        }
    }

    public static void preloadAsync(Runnable onLoaded) {
        if (loadAttempted) {
            if (onLoaded != null) onLoaded.run();
            return;
        }
        new Thread(() -> {
            ensureLoaded();
            if (onLoaded != null) onLoaded.run();
        }, "tsnet-preload").start();
    }

    public static boolean isNativeLoaded() {
        return loaded;
    }

    public static boolean isLoadAttempted() {
        return loadAttempted;
    }

    public static String getLoadError() {
        return loadError;
    }

    public static native String nativeStart(
            String stateDir, String hostname, String authKey, String targetUrl, boolean useFunnel);

    public static native void nativeStop();

    public static native String nativeGetStatus();

    public static native String nativeSendWebhook(String url, String body, String headersJson);

    public static String sendWebhook(String url, String body, String headersJson) {
        if (!loaded) {
            return null;
        }
        try {
            return nativeSendWebhook(url, body, headersJson != null ? headersJson : "{}");
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    public static String start(Context ctx, String hostname, String authKey, boolean useFunnel) {
        if (!ensureLoaded()) {
            return "libtsnet.so load failed: " + loadError;
        }
        File dir = new File(ctx.getFilesDir(), "tsnet_state");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        String target = "http://127.0.0.1:" + McpHttpServer.DEFAULT_PORT;
        return nativeStart(dir.getAbsolutePath(), hostname, authKey != null ? authKey : "", target, useFunnel);
    }

    public static void stop() {
        if (loaded) {
            nativeStop();
        }
    }

    public static Status getStatus() {
        Status st = new Status();
        if (!loadAttempted) {
            st.state = "Loading…";
            return st;
        }
        if (!loaded) {
            st.state = "Unavailable";
            st.error = loadError != null ? loadError : "libtsnet.so not loaded";
            return st;
        }
        try {
            JSONObject obj = new JSONObject(nativeGetStatus());
            st.running = obj.optBoolean("running", false);
            st.state = obj.optString("state", "Stopped");
            st.authUrl = obj.optString("auth_url", "");
            st.funnelUrl = obj.optString("funnel_url", "");
            st.error = obj.optString("error", "");
        } catch (Exception e) {
            st.error = e.getMessage();
        }
        return st;
    }

    public static class Status {
        public boolean running;
        public String state = "Stopped";
        public String authUrl = "";
        public String funnelUrl = "";
        public String error = "";
    }
}
