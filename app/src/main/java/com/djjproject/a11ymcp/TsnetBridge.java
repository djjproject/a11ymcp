package com.djjproject.a11ymcp;

import android.content.Context;
import java.io.File;
import org.json.JSONObject;

public class TsnetBridge {
    private static volatile boolean loadAttempted = false;
    private static volatile boolean loaded = false;
    private static volatile String lastDnsCsv = "";
    private static volatile String loadError = null;
    private static volatile Context appCtxRef = null;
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

    public static native void nativeSetSystemDns(String dnsCsv);

    public static native String nativeGetStatus();

    public static native String nativeSendWebhook(String url, String body, String headersJson);

    public static native String nativeRunScript(
            String runId, String code, long timeoutMs,
            String rpcUrl, String internalToken, String initialVarsJson, String envJson);

    public static native void nativeInterruptScript(String runId, String reason);

    public static String runScript(
            String runId, String code, long timeoutMs,
            String rpcUrl, String internalToken, String initialVarsJson, String envJson) {
        if (!ensureLoaded()) {
            return null;
        }
        try {
            return nativeRunScript(
                    runId != null ? runId : "",
                    code != null ? code : "",
                    timeoutMs,
                    rpcUrl != null ? rpcUrl : "",
                    internalToken != null ? internalToken : "",
                    initialVarsJson != null ? initialVarsJson : "{}",
                    envJson != null ? envJson : "{}");
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    public static void interruptScript(String runId, String reason) {
        if (!loaded) return;
        try {
            nativeInterruptScript(runId != null ? runId : "", reason != null ? reason : "stopped_by_user");
        } catch (UnsatisfiedLinkError ignored) {
        }
    }

    public static String sendWebhook(String url, String body, String headersJson) {
        if (!ensureLoaded()) {
            return null;
        }
        try {
            return nativeSendWebhook(url, body, headersJson != null ? headersJson : "{}");
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    public static void updateSystemDns(Context ctx) {
        if (ctx != null) appCtxRef = ctx.getApplicationContext();
        if (ctx == null || !loaded) return;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    ctx.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            android.net.Network net = cm.getActiveNetwork();
            if (net == null) return;
            android.net.LinkProperties lp = cm.getLinkProperties(net);
            if (lp == null || lp.getDnsServers() == null) return;
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (java.net.InetAddress addr : lp.getDnsServers()) {
                if (addr == null) continue;
                String host = addr.getHostAddress();
                if (host == null || host.isEmpty()) continue;
                int pct = host.indexOf('%');
                if (pct > 0) host = host.substring(0, pct);
                if (sb.length() > 0) sb.append(',');
                sb.append(host);
                count++;
                if (count >= 6) break;
            }
            String dnsCsv = sb.toString();
            if (dnsCsv.equals(lastDnsCsv)) return;
            lastDnsCsv = dnsCsv;
            nativeSetSystemDns(dnsCsv);
        } catch (Throwable ignored) {
        }
    }

    public static String start(Context ctx, String hostname, String authKey, boolean useFunnel) {
        if (!ensureLoaded()) {
            return "libtsnet.so load failed: " + loadError;
        }
        updateSystemDns(ctx);
        File dir = new File(ctx.getFilesDir(), "tsnet_state");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        String target = McpBridgeService.localBaseUrl(ctx);
        return nativeStart(dir.getAbsolutePath(), hostname, authKey != null ? authKey : "", target, useFunnel);
    }

    public static void stop() {
        if (loaded) {
            nativeStop();
        }
    }

    public static void resetNodeState(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        stop();
        File dir = new File(appCtx.getFilesDir(), "tsnet_state");
        deleteRecursive(dir);
        appCtx.getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove("tsnet_auth_key")
                .putBoolean("tsnet_desired", false)
                .apply();
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursive(c);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    public static String formatStartError(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        String lower = raw.toLowerCase(java.util.Locale.US);
        Context c = appCtxRef;
        if (lower.contains("ipv6") || lower.contains("no ip") || lower.contains("address not available")) {
            return c != null
                    ? AppLanguage.wrap(c).getString(R.string.tsnet_err_ipv6_fmt, raw)
                    : ("IPv6/Tailnet address assignment failed — check device approval in the Tailscale admin console or reset the node. (" + raw + ")");
        }
        if (lower.contains("acme") || lower.contains("certificate") || lower.contains("timeout") || lower.contains("dns")) {
            return c != null
                    ? AppLanguage.wrap(c).getString(R.string.tsnet_err_cert_fmt, raw)
                    : ("HTTPS certificate issuance delayed/failed — check HTTPS/MagicDNS settings in the Tailscale console and your network. (" + raw + ")");
        }
        if (lower.contains("unauthorized") || lower.contains("auth") || lower.contains("expired")) {
            return c != null
                    ? AppLanguage.wrap(c).getString(R.string.tsnet_err_auth_fmt, raw)
                    : ("Tailscale authentication expired — reset the node and sign in again. (" + raw + ")");
        }
        return raw;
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
            st.error = formatStartError(obj.optString("error", ""));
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
