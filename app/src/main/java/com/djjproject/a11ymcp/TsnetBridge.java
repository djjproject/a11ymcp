package com.djjproject.a11ymcp;

import android.content.Context;
import java.io.File;
import org.json.JSONObject;

public class TsnetBridge {
    private static volatile boolean loaded = false;
    private static volatile String loadError = null;

    static {
        try {
            System.loadLibrary("tsnet");
            loaded = true;
        } catch (Throwable t) {
            loadError = t.getMessage();
        }
    }

    public static boolean isNativeLoaded() {
        return loaded;
    }

    public static String getLoadError() {
        return loadError;
    }

    public static native String nativeStart(
            String stateDir, String hostname, String authKey, String targetUrl, boolean useFunnel);

    public static native void nativeStop();

    public static native String nativeGetStatus();

    public static String start(Context ctx, String hostname, String authKey, boolean useFunnel) {
        if (!loaded) {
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
