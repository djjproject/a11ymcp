package com.djjproject.a11ymcp;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/**
 * Asynchronous notification webhook dispatcher with bounded queue (64),
 * HMAC-SHA256 signing, SSRF loopback defense, and Tailnet routing via TsnetBridge.
 */
public final class WebhookDispatcher {
    private static final String PREFS = ShizukuBridge.UI_PREFS;
    private static final String KEY_WEBHOOK_URL = "webhook_url";
    private static final String KEY_WEBHOOK_SECRET = "webhook_secret";
    private static final String KEY_WEBHOOK_ALLOWED_PKGS = "webhook_allowed_pkgs";
    private static final int QUEUE_CAP = 64;
    private static final int MAX_TEXT_LEN = 4000;
    private static final int TIMEOUT_MS = 8000;

    private static final class QueueItem {
        final String overrideUrl;
        final String body;
        QueueItem(String overrideUrl, String body) {
            this.overrideUrl = overrideUrl;
            this.body = body;
        }
    }

    private static final ArrayBlockingQueue<QueueItem> QUEUE = new ArrayBlockingQueue<>(QUEUE_CAP);
    private static volatile boolean workerStarted = false;
    private static volatile Context appCtx = null;

    private static String lastDedupKey = "";
    private static String lastDedupTitle = "";
    private static String lastDedupText = "";

    private static volatile String lastDeliveryStatus = "미전송";
    private static volatile long lastDeliveryMs = 0L;

    private WebhookDispatcher() {
    }

    public static String getUrl(Context ctx) {
        if (ctx == null) return "";
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_WEBHOOK_URL, "").trim();
    }

    public static String getSecret(Context ctx) {
        if (ctx == null) return "";
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_WEBHOOK_SECRET, "");
    }

    public static String getAllowedPackages(Context ctx) {
        if (ctx == null) return "";
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_WEBHOOK_ALLOWED_PKGS, "").trim();
    }

    public static void saveConfig(Context ctx, String url, String secret, String allowedPkgs) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        ed.putString(KEY_WEBHOOK_URL, url != null ? url.trim() : "");
        ed.putString(KEY_WEBHOOK_SECRET, secret != null ? secret.trim() : "");
        ed.putString(KEY_WEBHOOK_ALLOWED_PKGS, allowedPkgs != null ? allowedPkgs.trim() : "");
        ed.apply();
    }

    public static String getLastStatusSummary() {
        return lastDeliveryStatus;
    }

    public static void enqueueNotification(Context ctx, StatusBarNotification sbn) {
        if (ctx == null || sbn == null) return;
        if (McpHttpServer.isPaused()) return;
        String url = getUrl(ctx);
        if (url.isEmpty()) return;

        String pkg = sbn.getPackageName() != null ? sbn.getPackageName() : "";
        if (pkg.isEmpty() || pkg.equals(ctx.getPackageName())) return;
        if (!AppAccessConfig.isAppAllowed(ctx, pkg)) return;
        if (!isPackageAllowedByWebhookFilter(ctx, pkg)) return;

        Notification n = sbn.getNotification();
        if (n == null) return;
        Bundle extras = n.extras;
        if (extras != null && extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) {
            return;
        }

        String key = sbn.getKey() != null ? sbn.getKey() : "";
        String title = charSeq(extras, Notification.EXTRA_TITLE);
        String text = charSeq(extras, Notification.EXTRA_BIG_TEXT);
        if (text.isEmpty()) {
            text = charSeq(extras, Notification.EXTRA_TEXT);
        }
        if (text.length() > MAX_TEXT_LEN) {
            text = text.substring(0, MAX_TEXT_LEN);
        }
        String room = charSeq(extras, Notification.EXTRA_SUB_TEXT);

        synchronized (WebhookDispatcher.class) {
            if (key.equals(lastDedupKey) && title.equals(lastDedupTitle) && text.equals(lastDedupText)) {
                return;
            }
            lastDedupKey = key;
            lastDedupTitle = title;
            lastDedupText = text;
        }

        boolean replyable = false;
        if (n.actions != null) {
            for (Notification.Action a : n.actions) {
                if (a != null && a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) {
                    for (RemoteInput ri : a.getRemoteInputs()) {
                        if (ri != null) {
                            replyable = true;
                            break;
                        }
                    }
                }
                if (replyable) break;
            }
        }

        try {
            JSONObject payload = new JSONObject();
            payload.put("event", "notification");
            payload.put("id", key);
            payload.put("package", pkg);
            payload.put("app", resolveAppLabel(ctx, pkg));
            payload.put("title", RiskGuard.stripInvisible(title));
            payload.put("text", RiskGuard.stripInvisible(text));
            payload.put("room", RiskGuard.stripInvisible(room));
            payload.put("timestamp", sbn.getPostTime());
            payload.put("replyable", replyable);
            payload.put("reply_key", replyable ? key : "");
            enqueueJson(ctx, payload.toString());
        } catch (Exception ignored) {
        }
    }

    public static void sendTest(Context ctx, Runnable onComplete) {
        if (ctx == null) return;
        appCtx = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("event", "test");
                payload.put("id", "test-" + System.currentTimeMillis());
                payload.put("package", appCtx.getPackageName());
                payload.put("app", "A11yMCP");
                payload.put("title", "Webhook Test");
                payload.put("text", "A11yMCP notification webhook test event.");
                payload.put("room", "");
                payload.put("timestamp", System.currentTimeMillis());
                payload.put("replyable", false);
                payload.put("reply_key", "");
                deliverPayload(appCtx, null, payload.toString());
            } catch (Exception e) {
                lastDeliveryStatus = "ERR: " + e.getMessage();
            } finally {
                if (onComplete != null) {
                    onComplete.run();
                }
            }
        }, "webhook-test").start();
    }

    public static boolean enqueueCustomEvent(Context ctx, String overrideUrl, JSONObject payload) {
        if (ctx == null || payload == null) return false;
        String url = (overrideUrl != null && !overrideUrl.trim().isEmpty()) ? overrideUrl.trim() : getUrl(ctx);
        if (url.isEmpty() || !isSafeWebhookUrl(url)) return false;
        appCtx = ctx.getApplicationContext();
        ensureWorkerStarted();
        return QUEUE.offer(new QueueItem(url, payload.toString()));
    }

    private static void enqueueJson(Context ctx, String json) {
        appCtx = ctx.getApplicationContext();
        ensureWorkerStarted();
        QUEUE.offer(new QueueItem(null, json));
    }

    private static synchronized void ensureWorkerStarted() {
        if (workerStarted) return;
        workerStarted = true;
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    QueueItem item = QUEUE.take();
                    Context c = appCtx;
                    if (c != null && !McpHttpServer.isPaused()) {
                        deliverPayload(c, item.overrideUrl, item.body);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Throwable ignored) {
                }
            }
        }, "a11ymcp-webhook");
        t.setDaemon(true);
        t.start();
    }

    private static void deliverPayload(Context ctx, String overrideUrl, String body) {
        String rawUrl = (overrideUrl != null && !overrideUrl.trim().isEmpty()) ? overrideUrl.trim() : getUrl(ctx);
        if (rawUrl.isEmpty()) {
            lastDeliveryStatus = AppLanguage.wrap(ctx).getString(R.string.webhook_err_url_unset);
            return;
        }
        if (!isSafeWebhookUrl(rawUrl)) {
            lastDeliveryStatus = AppLanguage.wrap(ctx).getString(R.string.webhook_err_url_blocked);
            return;
        }

        String secret = getSecret(ctx);
        String sigHeader = "";
        if (!secret.isEmpty()) {
            sigHeader = "sha256=" + hmacSha256Hex(secret, body);
        }

        // Try native tsnet HTTPClient when TsnetBridge is loaded (supports Tailnet *.ts.net & 100.x)
        if (TsnetBridge.isNativeLoaded()) {
            try {
                JSONObject hdrs = new JSONObject();
                if (!sigHeader.isEmpty()) {
                    hdrs.put("X-A11yMCP-Signature", sigHeader);
                }
                String nativeRes = TsnetBridge.sendWebhook(rawUrl, body, hdrs.toString());
                if (nativeRes != null && !nativeRes.isEmpty()) {
                    JSONObject obj = new JSONObject(nativeRes);
                    if (obj.optBoolean("ok", false)) {
                        lastDeliveryMs = System.currentTimeMillis();
                        lastDeliveryStatus = "OK (" + obj.optInt("status", 200) + ")";
                        return;
                    }
                    String err = obj.optString("error", "");
                    if (!err.isEmpty()) {
                        lastDeliveryStatus = "ERR: " + err;
                        return;
                    }
                    lastDeliveryStatus = "HTTP " + obj.optInt("status", 0);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }

        // Fallback: standard HttpURLConnection (with redirect disabled + 8s timeout)
        HttpURLConnection conn = null;
        try {
            URL url = new URL(rawUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (!sigHeader.isEmpty()) {
                conn.setRequestProperty("X-A11yMCP-Signature", sigHeader);
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            lastDeliveryMs = System.currentTimeMillis();
            lastDeliveryStatus = (code >= 200 && code < 300)
                    ? ("OK (" + code + ")")
                    : ("HTTP " + code);
        } catch (Exception e) {
            lastDeliveryStatus = "ERR: " + e.getClass().getSimpleName();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static boolean isSafeWebhookUrl(String rawUrl) {
        try {
            URI uri = new URI(rawUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) return false;
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return false;
            }
            String h = host.toLowerCase(Locale.ROOT);
            if ("localhost".equals(h) || "0.0.0.0".equals(h) || "::".equals(h) || "::1".equals(h)) {
                return false;
            }
            InetAddress[] addrs = InetAddress.getAllByName(host);
            for (InetAddress addr : addrs) {
                if (addr.isLoopbackAddress() || addr.isAnyLocalAddress()) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isPackageAllowedByWebhookFilter(Context ctx, String pkg) {
        String raw = getAllowedPackages(ctx);
        if (raw.isEmpty()) return true;
        String[] parts = raw.split("[,\\s]+");
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (p.endsWith(".*")) {
                String prefix = p.substring(0, p.length() - 1);
                if (pkg.startsWith(prefix)) return true;
            } else if (p.equals(pkg)) {
                return true;
            }
        }
        return false;
    }

    private static String hmacSha256Hex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) {
                sb.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String charSeq(Bundle extras, String key) {
        if (extras == null) return "";
        CharSequence cs = extras.getCharSequence(key);
        return cs != null ? cs.toString() : "";
    }

    private static String resolveAppLabel(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence lbl = pm.getApplicationLabel(ai);
            return lbl != null ? lbl.toString() : pkg;
        } catch (Exception e) {
            return pkg;
        }
    }
}
