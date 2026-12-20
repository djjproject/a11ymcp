package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Built-in headless/offscreen WebView DOM automation engine (a11y_webview).
 * Enables fast non-login web reading, DOM extraction, JS evaluation, and clicking
 * without Chrome cold-start overhead, with optional popup viewer ("show_popup").
 */
public final class DomWebViewHelper {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WebView sWebView;
    private static volatile CountDownLatch sLoadLatch;
    private static volatile String sCurrentUrl = "";

    private DomWebViewHelper() {
    }

    private static void ensureWebViewOnMain(Context ctx) {
        if (sWebView != null) return;
        WebView wv = new WebView(ctx.getApplicationContext());
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBlockNetworkImage(true); // faster text/DOM load in headless mode
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                sCurrentUrl = url != null ? url : "";
                CountDownLatch l = sLoadLatch;
                if (l != null) {
                    l.countDown();
                }
            }
        });
        sWebView = wv;
    }

    public static JSONObject handle(Context ctx, JSONObject args) throws Exception {
        long t0 = System.currentTimeMillis();
        String action = args != null ? args.optString("action", "open").trim().toLowerCase(java.util.Locale.US) : "open";
        if ("close".equals(action)) {
            CountDownLatch latch = new CountDownLatch(1);
            MAIN.post(() -> {
                try {
                    if (sWebView != null) {
                        sWebView.stopLoading();
                        sWebView.destroy();
                        sWebView = null;
                    }
                    sCurrentUrl = "";
                } catch (Throwable ignored) {
                } finally {
                    latch.countDown();
                }
            });
            latch.await(3, TimeUnit.SECONDS);
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("action", "close");
            return out;
        }

        if ("show_popup".equals(action)) {
            String url = args != null ? args.optString("url", "").trim() : "";
            if (url.isEmpty()) url = sCurrentUrl;
            JSONObject out = new JSONObject();
            if (url == null || url.isEmpty()) {
                out.put("ok", false);
                out.put("error", "No URL loaded. Provide 'url' or call action='open' first.");
                return out;
            }
            Intent i = new Intent(ctx.getApplicationContext(), DomWebViewPopupActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra(DomWebViewPopupActivity.EXTRA_URL, url);
            ctx.getApplicationContext().startActivity(i);
            out.put("ok", true);
            out.put("action", "show_popup");
            out.put("url", url);
            return out;
        }

        int maxChars = args != null ? Math.max(200, Math.min(30_000, args.optInt("max_chars", 8000))) : 8000;
        int waitMs = args != null ? Math.max(0, Math.min(10_000, args.optInt("wait_ms", 500))) : 500;
        int timeoutMs = args != null ? Math.max(1000, Math.min(20_000, args.optInt("timeout_ms", 10_000))) : 10_000;

        if ("open".equals(action) || "load".equals(action)) {
            String url = args != null ? args.optString("url", "").trim() : "";
            if (url.isEmpty()) {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error", "Missing required parameter: url");
                return err;
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                url = "https://" + url;
            }
            final String finalUrl = url;
            CountDownLatch loadLatch = new CountDownLatch(1);
            sLoadLatch = loadLatch;
            MAIN.post(() -> {
                try {
                    ensureWebViewOnMain(ctx);
                    sWebView.loadUrl(finalUrl);
                } catch (Throwable ignored) {
                    loadLatch.countDown();
                }
            });
            boolean finished = loadLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
            sLoadLatch = null;
            if (waitMs > 0) {
                try { Thread.sleep(waitMs); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
            JSONObject page = extractPageSnapshot(ctx, maxChars);
            page.put("ok", true);
            page.put("action", "open");
            page.put("page_finished", finished);
            page.put("elapsed_ms", System.currentTimeMillis() - t0);
            return page;
        }

        if ("text".equals(action) || "snapshot".equals(action)) {
            JSONObject page = extractPageSnapshot(ctx, maxChars);
            page.put("ok", true);
            page.put("action", "text");
            page.put("elapsed_ms", System.currentTimeMillis() - t0);
            return page;
        }

        if ("eval".equals(action)) {
            String script = args != null ? args.optString("script", "") : "";
            if (script.trim().isEmpty()) {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error", "Missing required parameter: script");
                return err;
            }
            String evalRes = evalJsSync(ctx, script, timeoutMs);
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("action", "eval");
            out.put("url", sCurrentUrl);
            out.put("result", evalRes);
            out.put("elapsed_ms", System.currentTimeMillis() - t0);
            return out;
        }

        if ("click".equals(action)) {
            String selector = args != null ? args.optString("selector", "").trim() : "";
            String text = args != null ? args.optString("text", "").trim() : "";
            if (selector.isEmpty() && text.isEmpty()) {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error", "Provide 'selector' or 'text' for action='click'.");
                return err;
            }
            String js;
            if (!selector.isEmpty()) {
                js = "(function(){var el=document.querySelector(" + JSONObject.quote(selector)
                        + "); if(!el) return 'NOT_FOUND'; el.click(); return 'CLICKED:'+(el.innerText||el.tagName||'').slice(0,60);})()";
            } else {
                js = "(function(){var q=" + JSONObject.quote(text.toLowerCase(java.util.Locale.ROOT))
                        + "; var els=document.querySelectorAll('a,button,[role=button],input[type=submit],input[type=button]');"
                        + "for(var i=0;i<els.length;i++){var t=(els[i].innerText||els[i].value||els[i].getAttribute('aria-label')||'').trim();"
                        + "if(t.toLowerCase().indexOf(q)>=0){els[i].click();return 'CLICKED:'+t.slice(0,60);}} return 'NOT_FOUND';})()";
            }
            String clickRes = evalJsSync(ctx, js, 5000);
            boolean clicked = clickRes != null && clickRes.contains("CLICKED:");
            if (clicked && waitMs > 0) {
                try { Thread.sleep(waitMs); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
            JSONObject out = extractPageSnapshot(ctx, maxChars);
            out.put("ok", clicked);
            out.put("action", "click");
            out.put("click_result", clickRes);
            out.put("elapsed_ms", System.currentTimeMillis() - t0);
            return out;
        }

        JSONObject err = new JSONObject();
        err.put("ok", false);
        err.put("error", "Unknown action: " + action + " (supported: open, text, click, eval, show_popup, close)");
        return err;
    }

    private static JSONObject extractPageSnapshot(Context ctx, int maxChars) throws Exception {
        String js = "(function(){"
                + "var title=document.title||'';"
                + "var url=location.href||'';"
                + "var body=(document.body&&document.body.innerText)?document.body.innerText:'';"
                + "body=body.replace(/\\n{3,}/g,'\\n\\n').trim();"
                + "var truncated=body.length>" + maxChars + ";"
                + "if(truncated) body=body.slice(0," + maxChars + ");"
                + "var links=[];var els=document.querySelectorAll('a[href],button');"
                + "for(var i=0;i<els.length&&links.length<30;i++){"
                + "var t=(els[i].innerText||els[i].getAttribute('aria-label')||'').replace(/\\s+/g,' ').trim();"
                + "if(!t||t.length>80) continue;"
                + "var item={text:t,tag:els[i].tagName.toLowerCase()};"
                + "if(els[i].href) item.href=els[i].href;"
                + "links.push(item);}"
                + "return JSON.stringify({url:url,title:title,text:body,truncated:truncated,links:links});"
                + "})()";
        String raw = evalJsSync(ctx, js, 5000);
        JSONObject out = new JSONObject();
        if (raw != null && !raw.isEmpty() && !"null".equals(raw)) {
            try {
                // evaluateJavascript wraps string return values in JSON quotes
                String unwrapped = raw;
                if (unwrapped.startsWith("\"") && unwrapped.endsWith("\"")) {
                    unwrapped = new JSONArray("[" + unwrapped + "]").getString(0);
                }
                JSONObject parsed = new JSONObject(unwrapped);
                sCurrentUrl = parsed.optString("url", sCurrentUrl);
                return parsed;
            } catch (Throwable ignored) {
                out.put("raw", raw);
            }
        }
        out.put("url", sCurrentUrl);
        out.put("text", "");
        return out;
    }

    private static String evalJsSync(Context ctx, String script, int timeoutMs) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> ref = new AtomicReference<>("");
        MAIN.post(() -> {
            try {
                ensureWebViewOnMain(ctx);
                sWebView.evaluateJavascript(script, val -> {
                    ref.set(val != null ? val : "");
                    latch.countDown();
                });
            } catch (Throwable t) {
                ref.set("ERROR:" + t.getMessage());
                latch.countDown();
            }
        });
        latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        return ref.get();
    }
}
