package com.djjproject.a11ymcp;

import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Checks GitHub Releases for the latest A11yMCP version and performs self-update
 * (via Shizuku pm install on Full build, or DownloadManager/browser install on Lite build).
 */
public class AppUpdateHelper {
    public static final String REPO = "djjproject/a11ymcp";
    public static final String LATEST_API_URL = "https://api.github.com/repos/" + REPO + "/releases?per_page=10";
    public static final String RELEASES_LIST_API_URL = "https://api.github.com/repos/" + REPO + "/releases?per_page=100";
    public static final String RELEASE_PAGE_URL = "https://github.com/" + REPO + "/releases/latest";

    public static final class ReleaseEntry {
        public String tagName = "";
        public String name = "";
        public String publishedAt = "";
        public String body = "";
        public String downloadUrl = "";
        public String htmlUrl = "";
    }

    public interface ReleaseListCallback {
        void onComplete(boolean ok, java.util.List<ReleaseEntry> releases, String error);
    }

    public static final class UpdateInfo {
        public boolean checking = false;
        public boolean checked = false;
        public String currentVersion = "";
        public long currentCode = 0;
        public String latestTag = "";
        public String latestVersion = "";
        public boolean updateAvailable = false;
        public String downloadUrl = "";
        public String releaseNotes = "";
        public String error = "";
        public long checkedAtMs = 0L;
    }

    public interface InstallCallback {
        void onProgress(String message);
        void onComplete(boolean ok, String message);
    }

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static volatile UpdateInfo cachedInfo = new UpdateInfo();
    private static volatile boolean installRunning = false;
    private static volatile boolean isDownloading = false;

    public static boolean isInstallRunning() {
        return installRunning;
    }

    public static UpdateInfo getCachedInfo(Context ctx) {
        UpdateInfo cur = cachedInfo;
        if (cur.currentVersion == null || cur.currentVersion.isEmpty()) {
            cur.currentVersion = getCurrentVersionName(ctx);
            cur.currentCode = getCurrentVersionCode(ctx);
        }
        return cur;
    }

    public static String getCurrentVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (pi != null && pi.versionName != null) {
                return pi.versionName;
            }
        } catch (Throwable ignored) {
        }
        return "0.0.0";
    }

    @SuppressWarnings("deprecation")
    public static long getCurrentVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (pi != null) {
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? pi.getLongVersionCode() : pi.versionCode;
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    public static String normalizeVersion(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        if (s.endsWith("-lite")) {
            s = s.substring(0, s.length() - 5);
        }
        return s.trim();
    }

    /**
     * Returns > 0 if version a > b, < 0 if a < b, 0 if equal.
     */
    public static int compareVersions(String a, String b) {
        String na = normalizeVersion(a);
        String nb = normalizeVersion(b);
        if (na.equals(nb)) return 0;
        String[] pa = na.split("[.\\-_]+");
        String[] pb = nb.split("[.\\-_]+");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            String sa = i < pa.length ? pa[i] : "0";
            String sb = i < pb.length ? pb[i] : "0";
            try {
                long ia = Long.parseLong(sa);
                long ib = Long.parseLong(sb);
                if (ia != ib) return Long.compare(ia, ib);
            } catch (NumberFormatException e) {
                int c = sa.compareToIgnoreCase(sb);
                if (c != 0) return c;
            }
        }
        return 0;
    }

    public static String getStatusSummary(Context ctx) {
        UpdateInfo info = getCachedInfo(ctx);
        String cur = info.currentVersion != null && !info.currentVersion.isEmpty() ? ("v" + info.currentVersion) : AppLanguage.wrap(ctx).getString(R.string.update_status_unknown);
        if (info.checking) {
            return AppLanguage.wrap(ctx).getString(R.string.update_status_checking_fmt, cur);
        }
        if (!info.checked) {
            return cur;
        }
        if (info.error != null && !info.error.isEmpty()) {
            return AppLanguage.wrap(ctx).getString(R.string.update_status_failed_fmt, cur);
        }
        if (info.updateAvailable && info.latestTag != null && !info.latestTag.isEmpty()) {
            return AppLanguage.wrap(ctx).getString(R.string.update_status_available_fmt, cur, info.latestTag);
        }
        return AppLanguage.wrap(ctx).getString(R.string.update_status_latest_fmt, cur);
    }

    private static final Object checkLock = new Object();
    private static final java.util.List<Runnable> pendingCheckCallbacks = new java.util.ArrayList<>();

    public static void checkLatestAsync(Context rawCtx, boolean force, Runnable onDone) {
        final Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        synchronized (checkLock) {
            UpdateInfo existing = cachedInfo;
            long now = System.currentTimeMillis();
            if (existing.checking) {
                if (onDone != null) {
                    pendingCheckCallbacks.add(onDone);
                }
                return;
            }
            if (!force && existing.checked && existing.error.isEmpty() && (now - existing.checkedAtMs) < 5 * 60_000L) {
                if (onDone != null) mainHandler.post(onDone);
                return;
            }

            UpdateInfo loading = new UpdateInfo();
            loading.checking = true;
            loading.checked = existing.checked;
            loading.currentVersion = getCurrentVersionName(appCtx);
            loading.currentCode = getCurrentVersionCode(appCtx);
            loading.latestTag = existing.latestTag;
            loading.latestVersion = existing.latestVersion;
            loading.updateAvailable = existing.updateAvailable;
            loading.downloadUrl = existing.downloadUrl;
            loading.releaseNotes = existing.releaseNotes;
            cachedInfo = loading;
            if (onDone != null) {
                pendingCheckCallbacks.add(onDone);
                mainHandler.post(onDone);
            }
        }

        new Thread(() -> {
            UpdateInfo next = new UpdateInfo();
            next.currentVersion = getCurrentVersionName(appCtx);
            next.currentCode = getCurrentVersionCode(appCtx);
            next.checked = true;
            next.checkedAtMs = System.currentTimeMillis();
            boolean isLite = McpToolConfig.isLiteFlavor(appCtx);
            String targetAsset = isLite ? "a11ymcp-lite.apk" : "a11ymcp-full.apk";
            next.downloadUrl = "https://github.com/" + REPO + "/releases/latest/download/" + targetAsset;
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(LATEST_API_URL).openConnection();
                conn.setRequestMethod("GET");
                conn.setUseCaches(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("Cache-Control", "no-cache");
                conn.setRequestProperty("Pragma", "no-cache");
                conn.setRequestProperty("User-Agent", "A11yMCP/" + next.currentVersion);
                int code = conn.getResponseCode();
                InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                if (is != null) {
                    byte[] buf = new byte[4096];
                    int r;
                    while ((r = is.read(buf)) > 0) {
                        baos.write(buf, 0, r);
                    }
                    is.close();
                }
                conn.disconnect();
                if (code == 403 || code == 429) {
                    // Unauthenticated api.github.com is rate-limited (60/hr/IP); fallback to web redirect (no rate limit).
                    if (!fallbackCheckViaWebRedirect(next, targetAsset)) {
                        next.error = appCtx.getString(R.string.update_error_rate_limit_fmt, code);
                    }
                } else if (code < 200 || code >= 300) {
                    next.error = "GitHub API HTTP " + code;
                } else {
                    JSONObject obj = pickHighestVersionRelease(new String(baos.toByteArray(), StandardCharsets.UTF_8), targetAsset);
                    if (obj == null) {
                        next.error = appCtx.getString(R.string.update_error_invalid_release);
                    } else {
                        String tag = obj.optString("tag_name", "").trim();
                        next.latestTag = tag;
                        next.latestVersion = normalizeVersion(tag);
                        next.releaseNotes = obj.optString("body", "").trim();
                        JSONArray assets = obj.optJSONArray("assets");
                        if (assets != null) {
                            for (int i = 0; i < assets.length(); i++) {
                                JSONObject a = assets.optJSONObject(i);
                                if (a != null && targetAsset.equalsIgnoreCase(a.optString("name", ""))) {
                                    String dl = a.optString("browser_download_url", "");
                                    if (!dl.isEmpty()) {
                                        next.downloadUrl = dl;
                                    }
                                    break;
                                }
                            }
                        }
                        next.updateAvailable = !next.latestVersion.isEmpty()
                                && compareVersions(next.latestVersion, next.currentVersion) > 0;
                    }
                }
            } catch (Throwable t) {
                next.error = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            }
            java.util.List<Runnable> callbacks;
            synchronized (checkLock) {
                cachedInfo = next;
                callbacks = new java.util.ArrayList<>(pendingCheckCallbacks);
                pendingCheckCallbacks.clear();
            }
            for (Runnable cb : callbacks) {
                if (cb != null) {
                    mainHandler.post(cb);
                }
            }
        }, "a11ymcp-update-check").start();
    }

    public static void fetchRecentReleasesAsync(Context rawCtx, ReleaseListCallback cb) {
        final Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        final boolean isLite = McpToolConfig.isLiteFlavor(appCtx);
        final String targetAsset = isLite ? "a11ymcp-lite.apk" : "a11ymcp-full.apk";
        new Thread(() -> {
            java.util.List<ReleaseEntry> list = new java.util.ArrayList<>();
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(RELEASES_LIST_API_URL).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "A11yMCP/" + getCurrentVersionName(appCtx));
                int code = conn.getResponseCode();
                InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                if (is != null) {
                    byte[] buf = new byte[4096];
                    int r;
                    while ((r = is.read(buf)) > 0) {
                        baos.write(buf, 0, r);
                    }
                    is.close();
                }
                conn.disconnect();
                if (code < 200 || code >= 300) {
                    if ((code == 403 || code == 429) && fallbackFetchReleasesViaWeb(appCtx, list, targetAsset)) {
                        if (cb != null) mainHandler.post(() -> cb.onComplete(true, list, ""));
                        return;
                    }
                    final String errMsg = (code == 403 || code == 429)
                            ? appCtx.getString(R.string.update_error_rate_limit_fmt, code)
                            : ("GitHub API HTTP " + code);
                    if (cb != null) mainHandler.post(() -> cb.onComplete(false, list, errMsg));
                    return;
                }
                JSONArray arr = new JSONArray(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null || obj.optBoolean("draft", false)) continue;
                    ReleaseEntry entry = new ReleaseEntry();
                    entry.tagName = obj.optString("tag_name", "").trim();
                    entry.name = obj.optString("name", entry.tagName).trim();
                    String pub = obj.optString("published_at", "").trim();
                    entry.publishedAt = formatUtcIsoToLocalDate(pub);
                    entry.body = obj.optString("body", "").trim();
                    entry.htmlUrl = obj.optString("html_url", RELEASE_PAGE_URL).trim();
                    JSONArray assets = obj.optJSONArray("assets");
                    if (assets != null) {
                        for (int j = 0; j < assets.length(); j++) {
                            JSONObject a = assets.optJSONObject(j);
                            if (a != null && targetAsset.equalsIgnoreCase(a.optString("name", ""))) {
                                entry.downloadUrl = a.optString("browser_download_url", "");
                                break;
                            }
                        }
                    }
                    list.add(entry);
                }
                if (cb != null) mainHandler.post(() -> cb.onComplete(true, list, ""));
            } catch (Throwable t) {
                String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                if (cb != null) mainHandler.post(() -> cb.onComplete(false, list, err));
            }
        }, "a11ymcp-releases-list").start();
    }

    private static boolean fallbackCheckViaWebRedirect(UpdateInfo next, String targetAsset) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(RELEASE_PAGE_URL).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("HEAD");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "A11yMCP/" + next.currentVersion);
            int code = conn.getResponseCode();
            String loc = conn.getHeaderField("Location");
            conn.disconnect();
            if (loc != null && loc.contains("/releases/tag/")) {
                String tag = loc.substring(loc.lastIndexOf("/releases/tag/") + "/releases/tag/".length()).trim();
                int q = tag.indexOf('?');
                if (q >= 0) tag = tag.substring(0, q);
                int h = tag.indexOf('#');
                if (h >= 0) tag = tag.substring(0, h);
                if (!tag.isEmpty()) {
                    next.latestTag = tag;
                    next.latestVersion = normalizeVersion(tag);
                    next.downloadUrl = "https://github.com/" + REPO + "/releases/download/" + tag + "/" + targetAsset;
                    next.updateAvailable = !next.latestVersion.isEmpty()
                            && compareVersions(next.latestVersion, next.currentVersion) > 0;
                    next.error = "";
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean fallbackFetchReleasesViaWeb(Context appCtx, java.util.List<ReleaseEntry> out, String targetAsset) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL("https://github.com/" + REPO + "/releases").openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "A11yMCP-Updater");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                conn.disconnect();
                return false;
            }
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int r;
            while ((r = is.read(buf)) > 0) {
                baos.write(buf, 0, r);
            }
            is.close();
            conn.disconnect();
            String html = new String(baos.toByteArray(), StandardCharsets.UTF_8);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("/" + REPO + "/releases/tag/([^\"'?#\\s<>]+)")
                    .matcher(html);
            java.util.Set<String> seen = new java.util.LinkedHashSet<>();
            while (m.find() && seen.size() < 30) {
                String tag = m.group(1);
                if (tag != null && !tag.isEmpty() && seen.add(tag)) {
                    ReleaseEntry e = new ReleaseEntry();
                    e.tagName = tag;
                    e.name = "A11yMCP " + tag;
                    e.htmlUrl = "https://github.com/" + REPO + "/releases/tag/" + tag;
                    e.downloadUrl = "https://github.com/" + REPO + "/releases/download/" + tag + "/" + targetAsset;
                    e.body = appCtx.getString(R.string.update_release_web_fallback_note);
                    out.add(e);
                }
            }
            return !out.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void cleanupStaleUpdateApk(Context rawCtx) {
        if (rawCtx == null) return;
        final Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        new Thread(() -> {
            try {
                if (isDownloading || installRunning) return;
                File apk = getDownloadedApkFile(appCtx);
                if (!apk.exists()) return;

                boolean shouldDelete = false;
                try {
                    PackageManager pm = appCtx.getPackageManager();
                    PackageInfo pkgInfo = pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                    PackageInfo curInfo = pm.getPackageInfo(appCtx.getPackageName(), 0);
                    if (pkgInfo == null) {
                        shouldDelete = true;
                    } else {
                        long apkVer = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                                ? pkgInfo.getLongVersionCode() : pkgInfo.versionCode;
                        long curVer = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                                ? curInfo.getLongVersionCode() : curInfo.versionCode;
                        if (apkVer <= curVer) {
                            shouldDelete = true;
                        }
                    }
                } catch (Throwable t) {
                    shouldDelete = true;
                }

                long ageMs = System.currentTimeMillis() - apk.lastModified();
                if (ageMs > 24L * 60L * 60L * 1000L) {
                    shouldDelete = true;
                }

                if (shouldDelete) {
                    apk.delete();
                }
            } catch (Throwable ignored) {
            }
        }, "apk-cleanup").start();
    }

    public static File getDownloadedApkFile(Context rawCtx) {
        Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        File dir = appCtx.getExternalCacheDir();
        if (dir == null) dir = appCtx.getCacheDir();
        return new File(dir, "a11ymcp-update.apk");
    }

    private static File downloadApkFile(Context appCtx, String downloadUrl, InstallCallback cb) throws Exception {
        isDownloading = true;
        postProgress(cb, appCtx.getString(R.string.update_progress_download_start));
        File apkFile = getDownloadedApkFile(appCtx);
        if (apkFile.exists()) apkFile.delete();

        HttpURLConnection conn = null;
        try {
            conn = openFollowingRedirects(downloadUrl);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException(appCtx.getString(R.string.update_error_download_http_fmt, code));
            }
            long total = conn.getContentLengthLong();
            long downloaded = 0L;
            long lastNotify = 0L;
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream fos = new FileOutputStream(apkFile)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    downloaded += n;
                    long now = System.currentTimeMillis();
                    if (now - lastNotify >= 250L) {
                        lastNotify = now;
                        if (total > 0) {
                            int pct = (int) Math.min(100, (downloaded * 100L) / total);
                            postProgress(cb, appCtx.getString(R.string.update_progress_download_percent_fmt, pct));
                        } else {
                            postProgress(cb, appCtx.getString(R.string.update_progress_download_kb_fmt, downloaded / 1024));
                        }
                    }
                }
            }
        } finally {
            isDownloading = false;
            if (conn != null) conn.disconnect();
        }

        long size = apkFile.length();
        if (size < 100_000L) {
            throw new IllegalStateException(appCtx.getString(R.string.update_error_download_size_fmt, size));
        }
        verifyDownloadedApk(appCtx, apkFile, downloadUrl);
        return apkFile;
    }

    private static boolean releaseHasAsset(JSONObject item, String targetAsset) {
        if (item == null || targetAsset == null || targetAsset.isEmpty()) return false;
        JSONArray assets = item.optJSONArray("assets");
        if (assets == null) return false;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a != null && targetAsset.equalsIgnoreCase(a.optString("name", ""))
                    && !a.optString("browser_download_url", "").isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static JSONObject pickHighestVersionRelease(String rawJson, String targetAsset) throws Exception {
        if (rawJson == null) return null;
        String trimmed = rawJson.trim();
        if (trimmed.startsWith("{")) {
            return new JSONObject(trimmed);
        }
        JSONArray arr = new JSONArray(trimmed);
        JSONObject bestWithAsset = null;
        String bestWithAssetVer = "";
        JSONObject bestAny = null;
        String bestAnyVer = "";
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null || item.optBoolean("draft", false) || item.optBoolean("prerelease", false)) {
                continue;
            }
            String ver = normalizeVersion(item.optString("tag_name", ""));
            if (ver.isEmpty()) continue;
            if (releaseHasAsset(item, targetAsset)) {
                if (bestWithAsset == null || compareVersions(ver, bestWithAssetVer) > 0) {
                    bestWithAsset = item;
                    bestWithAssetVer = ver;
                }
            }
            if (bestAny == null || compareVersions(ver, bestAnyVer) > 0) {
                bestAny = item;
                bestAnyVer = ver;
            }
        }
        return bestWithAsset != null ? bestWithAsset : bestAny;
    }

    private static String extractVersionFromDownloadUrl(String downloadUrl) {
        if (downloadUrl == null) return "";
        int idx = downloadUrl.indexOf("/releases/download/");
        if (idx < 0) return "";
        String rest = downloadUrl.substring(idx + "/releases/download/".length());
        int slash = rest.indexOf('/');
        if (slash <= 0) return "";
        return normalizeVersion(rest.substring(0, slash));
    }

    @SuppressWarnings("deprecation")
    private static void verifyDownloadedApk(Context appCtx, File apkFile, String downloadUrl) {
        try {
            PackageManager pm = appCtx.getPackageManager();
            PackageInfo archiveInfo = Build.VERSION.SDK_INT >= 33
                    ? pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), PackageManager.PackageInfoFlags.of(0))
                    : pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            if (archiveInfo == null) {
                apkFile.delete();
                throw new IllegalStateException(appCtx.getString(R.string.update_error_apk_parse));
            }
            if (archiveInfo.packageName != null && !archiveInfo.packageName.equals(appCtx.getPackageName())) {
                apkFile.delete();
                throw new IllegalStateException(appCtx.getString(R.string.update_error_package_mismatch_fmt, archiveInfo.packageName));
            }
            String apkVer = normalizeVersion(archiveInfo.versionName);
            String expectedVer = extractVersionFromDownloadUrl(downloadUrl);
            if (expectedVer.isEmpty()) {
                UpdateInfo cur = cachedInfo;
                if (cur != null && cur.updateAvailable && cur.latestVersion != null) {
                    expectedVer = normalizeVersion(cur.latestVersion);
                }
            }
            if (!apkVer.isEmpty() && !expectedVer.isEmpty() && compareVersions(apkVer, expectedVer) < 0) {
                apkFile.delete();
                throw new IllegalStateException(
                        appCtx.getString(R.string.update_error_release_old_fmt, apkVer, expectedVer));
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Throwable ignored) {
        }
    }

    private static void verifyApkZipAndSignature(Context appCtx, File apkFile) {
        // 1) Structural ZIP check: must contain non-empty AndroidManifest.xml and classes.dex
        java.util.zip.ZipFile zf = null;
        try {
            zf = new java.util.zip.ZipFile(apkFile);
            java.util.zip.ZipEntry mf = zf.getEntry("AndroidManifest.xml");
            java.util.zip.ZipEntry dex = zf.getEntry("classes.dex");
            if (mf == null || mf.getSize() <= 0 || dex == null || dex.getSize() <= 0) {
                apkFile.delete();
                throw new IllegalStateException("Downloaded APK is missing manifest or classes.dex");
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Throwable t) {
            apkFile.delete();
            throw new IllegalStateException("Downloaded APK zip integrity check failed: " + t.getMessage());
        } finally {
            if (zf != null) {
                try { zf.close(); } catch (Throwable ignored) {}
            }
        }

        // 2) Signing certificate match against currently installed package (prevents INSTALL_FAILED_UPDATE_INCOMPATIBLE)
        try {
            PackageManager pm = appCtx.getPackageManager();
            if (Build.VERSION.SDK_INT >= 28) {
                int flags = PackageManager.GET_SIGNING_CERTIFICATES;
                PackageInfo curInfo = pm.getPackageInfo(appCtx.getPackageName(), flags);
                PackageInfo newInfo = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), flags);
                if (curInfo != null && curInfo.signingInfo != null && newInfo != null && newInfo.signingInfo != null) {
                    android.content.pm.Signature[] curSigs = curInfo.signingInfo.getApkContentsSigners();
                    android.content.pm.Signature[] newSigs = newInfo.signingInfo.getApkContentsSigners();
                    if (curSigs != null && curSigs.length > 0 && newSigs != null && newSigs.length > 0) {
                        boolean match = false;
                        for (android.content.pm.Signature cs : curSigs) {
                            for (android.content.pm.Signature ns : newSigs) {
                                if (cs != null && cs.equals(ns)) {
                                    match = true;
                                    break;
                                }
                            }
                            if (match) break;
                        }
                        if (!match) {
                            apkFile.delete();
                            throw new IllegalStateException("Downloaded APK signing certificate does not match installed app");
                        }
                    }
                }
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Throwable ignored) {
        }
    }

    private static String buildDetachedUpdateScript(int userId, String pkg, String tmpApk, String outLog, String errFlag, String statusFile, String updScript, int delaySec) {
        String a11yComp = pkg + "/com.djjproject.a11ymcp.McpAccessibilityService";
        String bridgeComp = pkg + "/com.djjproject.a11ymcp.McpBridgeService";
        String mainComp = pkg + "/com.djjproject.a11ymcp.MainActivity";
        StringBuilder sb = new StringBuilder();
        sb.append("#!/system/bin/sh\n");
        sb.append("trap '' HUP TERM INT\n");
        if (delaySec > 0) {
            sb.append("sleep ").append(delaySec).append("\n");
        }
        sb.append("pm install --user ").append(userId).append(" -r -g '").append(tmpApk).append("' > '").append(outLog).append("' 2>&1\n");
        sb.append("RC=$?\n");
        sb.append("if [ $RC -ne 0 ]; then\n");
        sb.append("  pm install --user ").append(userId).append(" -r '").append(tmpApk).append("' > '").append(outLog).append("' 2>&1\n");
        sb.append("  RC=$?\n");
        sb.append("fi\n");
        sb.append("rm -f '").append(tmpApk).append("'\n");
        sb.append("if [ $RC -eq 0 ]; then\n");
        // Ensure AccessibilityService remains enabled after package replace
        sb.append("  CUR_A11Y=$(settings get secure enabled_accessibility_services 2>/dev/null || true)\n");
        sb.append("  case \":$CUR_A11Y:\" in\n");
        sb.append("    *\":").append(a11yComp).append(":\"* ) ;;\n");
        sb.append("    *)\n");
        sb.append("      if [ -z \"$CUR_A11Y\" ] || [ \"$CUR_A11Y\" = \"null\" ]; then\n");
        sb.append("        settings put secure enabled_accessibility_services '").append(a11yComp).append("' >/dev/null 2>&1\n");
        sb.append("      else\n");
        sb.append("        settings put secure enabled_accessibility_services \"$CUR_A11Y:").append(a11yComp).append("\" >/dev/null 2>&1\n");
        sb.append("      fi\n");
        sb.append("      ;;\n");
        sb.append("  esac\n");
        sb.append("  settings put secure accessibility_enabled 1 >/dev/null 2>&1\n");
        // Relaunch foreground MCP server + MainActivity with retries until alive
        sb.append("  for d in 1 2 2 3; do\n");
        sb.append("    sleep $d\n");
        sb.append("    am start-foreground-service --user ").append(userId).append(" -n ").append(bridgeComp).append(" >/dev/null 2>&1 || am startservice --user ").append(userId).append(" -n ").append(bridgeComp).append(" >/dev/null 2>&1\n");
        sb.append("    am start --user ").append(userId).append(" --display 0 -f 0x10200000 -n ").append(mainComp).append(" >/dev/null 2>&1\n");
        sb.append("    if pidof ").append(pkg).append(" >/dev/null 2>&1; then\n");
        sb.append("      sleep 1\n");
        sb.append("      am start-foreground-service --user ").append(userId).append(" -n ").append(bridgeComp).append(" >/dev/null 2>&1 || true\n");
        sb.append("      break\n");
        sb.append("    fi\n");
        sb.append("  done\n");
        sb.append("  echo 'OK' > '").append(statusFile).append("'\n");
        sb.append("else\n");
        sb.append("  echo $RC > '").append(errFlag).append("'\n");
        sb.append("  echo \"FAIL:$RC\" > '").append(statusFile).append("'\n");
        sb.append("  am start-foreground-service --user ").append(userId).append(" -n ").append(bridgeComp).append(" >/dev/null 2>&1 || true\n");
        sb.append("fi\n");
        sb.append("rm -f '").append(updScript).append("'\n");
        return sb.toString();
    }

    /**
     * Remote-safe self-update entry point for MCP tool a11y_self_update.
     * Pre-verifies Shizuku, downloads and validates APK (ZIP/DEX/package/version/signing cert),
     * stages to /data/local/tmp, and launches a setsid-detached script with delay_sec so the MCP
     * HTTP response flushes cleanly before pm install -r replaces the app and restores services.
     */
    public static JSONObject runRemoteSafeSelfUpdate(Context rawCtx, boolean checkOnly, boolean force, int delaySec) {
        JSONObject out = new JSONObject();
        final Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        try {
            boolean shizukuReady = ShizukuBridge.isAvailable();
            out.put("shizuku_ready", shizukuReady);
            out.put("is_lite", McpToolConfig.isLiteFlavor(appCtx));
            out.put("current_version", getCurrentVersionName(appCtx));
            out.put("current_code", getCurrentVersionCode(appCtx));

            // 1) Synchronously fetch latest GitHub release metadata
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            checkLatestAsync(appCtx, true, () -> {
                UpdateInfo cur = cachedInfo;
                if (cur != null && !cur.checking) {
                    latch.countDown();
                }
            });
            latch.await(15L, java.util.concurrent.TimeUnit.SECONDS);

            UpdateInfo info = cachedInfo;
            if (info == null || info.checking) {
                out.put("ok", false);
                out.put("error", "release_check_timeout");
                return out;
            }
            if (info.error != null && !info.error.isEmpty()) {
                out.put("ok", false);
                out.put("error", info.error);
                return out;
            }
            out.put("latest_tag", info.latestTag != null ? info.latestTag : "");
            out.put("latest_version", info.latestVersion != null ? info.latestVersion : "");
            out.put("update_available", info.updateAvailable);
            out.put("download_url", info.downloadUrl != null ? info.downloadUrl : "");

            if (checkOnly) {
                out.put("ok", true);
                out.put("status", "checked");
                return out;
            }
            if (!info.updateAvailable && !force) {
                out.put("ok", true);
                out.put("status", "already_latest");
                return out;
            }
            if (!shizukuReady) {
                out.put("ok", false);
                out.put("error", "shizuku_required_for_remote_update");
                out.put("hint", "Shizuku must be running and authorized for unattended remote self-update.");
                return out;
            }
            if (installRunning) {
                out.put("ok", false);
                out.put("error", "update_already_running");
                return out;
            }

            // Verify Shizuku shell is responsive before downloading
            String pingJson = ShizukuBridge.execShell(appCtx, "id");
            if (new JSONObject(pingJson).optInt("exit", -1) != 0) {
                out.put("ok", false);
                out.put("error", "shizuku_shell_unreachable");
                return out;
            }

            installRunning = true;
            try {
                // 2) Download & verify APK (HTTP, size, PackageArchiveInfo, packageName, version, ZIP/DEX, signing cert)
                File apkFile = downloadApkFile(appCtx, info.downloadUrl, null);
                verifyApkZipAndSignature(appCtx, apkFile);
                long apkBytes = apkFile.length();
                out.put("apk_bytes", apkBytes);

                // 3) Stage into /data/local/tmp and verify exact byte size
                String escaped = apkFile.getAbsolutePath().replace("'", "'\\''");
                int userId = android.os.Process.myUid() / 100000;
                String pkg = appCtx.getPackageName();
                String tmpApk = "/data/local/tmp/a11ymcp_update.apk";
                String outLog = "/data/local/tmp/a11ymcp_update.out";
                String errFlag = "/data/local/tmp/a11ymcp_update.err";
                String statusFile = "/data/local/tmp/a11ymcp_update.status";
                String updScript = "/data/local/tmp/a11ymcp_update.sh";

                String cpJson = ShizukuBridge.execShell(appCtx,
                        "rm -f '" + tmpApk + "' '" + outLog + "' '" + errFlag + "' '" + statusFile + "' && "
                                + "cp '" + escaped + "' '" + tmpApk + "' && chmod 644 '" + tmpApk + "' && wc -c < '" + tmpApk + "'");
                JSONObject cpRes = new JSONObject(cpJson);
                if (cpRes.optInt("exit", -1) != 0) {
                    out.put("ok", false);
                    out.put("error", "stage_failed");
                    out.put("detail", cpRes.optString("stderr", cpRes.optString("stdout", "")).trim());
                    return out;
                }
                long stagedBytes = -1L;
                try {
                    stagedBytes = Long.parseLong(cpRes.optString("stdout", "").trim());
                } catch (Throwable ignored) {}
                if (stagedBytes != apkBytes) {
                    ShizukuBridge.execShell(appCtx, "rm -f '" + tmpApk + "'");
                    out.put("ok", false);
                    out.put("error", "staged_size_mismatch");
                    out.put("expected_bytes", apkBytes);
                    out.put("staged_bytes", stagedBytes);
                    return out;
                }

                // 4) Launch detached fail-safe script with delay so MCP HTTP response returns cleanly first
                int effDelay = Math.max(1, Math.min(10, delaySec > 0 ? delaySec : 2));
                markPendingUpdateRelaunch(appCtx);
                String scriptBody = buildDetachedUpdateScript(userId, pkg, tmpApk, outLog, errFlag, statusFile, updScript, effDelay);
                String b64Script = android.util.Base64.encodeToString(
                        scriptBody.getBytes(StandardCharsets.UTF_8),
                        android.util.Base64.NO_WRAP);
                String launchCmd = "echo '" + b64Script + "' | base64 -d > '" + updScript + "' && chmod 700 '" + updScript + "' && "
                        + "(if command -v setsid >/dev/null 2>&1; then setsid sh '" + updScript + "' </dev/null >/dev/null 2>&1 & "
                        + "else nohup sh '" + updScript + "' </dev/null >/dev/null 2>&1 & fi) ; sleep 0.2";
                JSONObject launchRes = new JSONObject(ShizukuBridge.execShell(appCtx, launchCmd));
                if (launchRes.optInt("exit", -1) != 0) {
                    out.put("ok", false);
                    out.put("error", "detached_launch_failed");
                    out.put("detail", launchRes.optString("stderr", "").trim());
                    return out;
                }

                out.put("ok", true);
                out.put("status", "update_scheduled");
                out.put("delay_sec", effDelay);
                out.put("note", "Verified APK staged. Detached pm install -r will run in " + effDelay + "s and auto-restore AccessibilityService + McpBridgeService.");
                return out;
            } finally {
                installRunning = false;
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            } catch (Exception ignored) {}
            return out;
        }
    }

    public static void installViaShizukuAsync(Context rawCtx, String downloadUrl, InstallCallback cb) {
        final Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        if (installRunning) {
            if (cb != null) mainHandler.post(() -> cb.onComplete(false, appCtx.getString(R.string.update_error_install_running)));
            return;
        }
        installRunning = true;
        new Thread(() -> {
            try {
                File apkFile = downloadApkFile(appCtx, downloadUrl, cb);
                verifyApkZipAndSignature(appCtx, apkFile);
                long size = apkFile.length();
                postProgress(cb, appCtx.getString(R.string.update_progress_install_shizuku));
                String escaped = apkFile.getAbsolutePath().replace("'", "'\\''");
                int userId = android.os.Process.myUid() / 100000;
                String pkg = appCtx.getPackageName();
                String tmpApk = "/data/local/tmp/a11ymcp_update.apk";
                String outLog = "/data/local/tmp/a11ymcp_update.out";
                String errFlag = "/data/local/tmp/a11ymcp_update.err";

                // 1) Stage APK into /data/local/tmp so pm install & detached relaunch never lose access
                String cpJson = ShizukuBridge.execShell(appCtx,
                        "rm -f '" + tmpApk + "' '" + outLog + "' '" + errFlag + "' && cp '" + escaped + "' '" + tmpApk + "' && chmod 644 '" + tmpApk + "'");
                JSONObject cpRes = new JSONObject(cpJson);
                if (cpRes.optInt("exit", -1) != 0) {
                    String cpErr = cpRes.optString("stderr", cpRes.optString("stdout", "cp failed")).trim();
                    postComplete(cb, false, appCtx.getString(R.string.update_error_apk_stage_fmt, cpErr));
                    return;
                }

                // 2) Mark pending relaunch on disk (for MY_PACKAGE_REPLACED safety net) and run
                //    a standalone setsid-detached script so killing :shizuku during self-update never
                //    terminates the relaunch shell, with retry loop until app process is back up.
                markPendingUpdateRelaunch(appCtx);
                String updScript = "/data/local/tmp/a11ymcp_update.sh";
                String scriptBody = "#!/system/bin/sh\n"
                        + "trap '' HUP TERM\n"
                        + "pm install --user " + userId + " -r '" + tmpApk + "' > '" + outLog + "' 2>&1\n"
                        + "RC=$?\n"
                        + "rm -f '" + tmpApk + "'\n"
                        + "if [ $RC -eq 0 ]; then\n"
                        + "  for d in 1 1 2 2; do\n"
                        + "    sleep $d\n"
                        + "    am start --user " + userId + " --display 0 -f 0x10200000 -n " + pkg + "/com.djjproject.a11ymcp.MainActivity >/dev/null 2>&1\n"
                        + "    if pidof " + pkg + " >/dev/null 2>&1; then\n"
                        + "      sleep 0.8\n"
                        + "      am start --user " + userId + " --display 0 -f 0x10200000 -n " + pkg + "/com.djjproject.a11ymcp.MainActivity >/dev/null 2>&1\n"
                        + "      break\n"
                        + "    fi\n"
                        + "  done\n"
                        + "else\n"
                        + "  echo $RC > '" + errFlag + "'\n"
                        + "fi\n"
                        + "rm -f '" + updScript + "'\n";
                String b64Script = android.util.Base64.encodeToString(
                        scriptBody.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        android.util.Base64.NO_WRAP);
                String launchCmd = "echo '" + b64Script + "' | base64 -d > '" + updScript + "' && chmod 700 '" + updScript + "' && "
                        + "(if command -v setsid >/dev/null 2>&1; then setsid sh '" + updScript + "' </dev/null >/dev/null 2>&1 & "
                        + "else nohup sh '" + updScript + "' </dev/null >/dev/null 2>&1 & fi) ; sleep 0.2";
                ShizukuBridge.execShell(appCtx, launchCmd);

                // 3) If install succeeds, Android kills our process and detached shell relaunches MainActivity.
                //    Poll up to 25s for failure flag in case pm install rejected the APK.
                for (int i = 0; i < 50; i++) {
                    Thread.sleep(500L);
                    String chkJson = ShizukuBridge.execShell(appCtx,
                            "if [ -f '" + errFlag + "' ]; then cat '" + outLog + "'; else echo PENDING; fi");
                    String chkOut = new JSONObject(chkJson).optString("stdout", "").trim();
                    if (!"PENDING".equals(chkOut) && !chkOut.isEmpty()) {
                        postComplete(cb, false, appCtx.getString(R.string.update_error_shizuku_install_fmt, chkOut));
                        return;
                    }
                }
                postComplete(cb, true, appCtx.getString(R.string.update_complete_shizuku));
            } catch (Throwable t) {
                postComplete(cb, false, appCtx.getString(R.string.update_error_install_fmt, t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
            } finally {
                installRunning = false;
            }
        }, "a11ymcp-shizuku-update").start();
    }

    public static void downloadAndInstallPromptAsync(Context rawCtx, String downloadUrl, InstallCallback cb) {
        final Context appCtx = AppLanguage.wrap(rawCtx.getApplicationContext());
        if (installRunning) {
            if (cb != null) mainHandler.post(() -> cb.onComplete(false, appCtx.getString(R.string.update_error_download_running)));
            return;
        }
        installRunning = true;
        new Thread(() -> {
            try {
                downloadApkFile(appCtx, downloadUrl, cb);
                postProgress(cb, appCtx.getString(R.string.update_progress_install_open));
                mainHandler.post(() -> {
                    try {
                        Uri apkUri = ApkFileProvider.getApkUri(appCtx);
                        Intent installIntent = new Intent(Intent.ACTION_VIEW);
                        installIntent.setDataAndType(apkUri, "application/vnd.android.package-archive");
                        installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        appCtx.startActivity(installIntent);
                        boolean canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                                || appCtx.getPackageManager().canRequestPackageInstalls();
                        String doneMsg = canInstall
                                ? appCtx.getString(R.string.update_complete_installer)
                                : appCtx.getString(R.string.update_complete_installer_source_permission);
                        if (cb != null) cb.onComplete(true, doneMsg);
                    } catch (Throwable t) {
                        // Fallback to browser download if PackageInstaller launch fails
                        try {
                            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl));
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            appCtx.startActivity(i);
                            if (cb != null) cb.onComplete(true, appCtx.getString(R.string.update_complete_browser_download));
                        } catch (Throwable t2) {
                            String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                            if (cb != null) cb.onComplete(false, appCtx.getString(R.string.update_error_installer_open_fmt, err));
                        }
                    }
                });
            } catch (Throwable t) {
                postComplete(cb, false, appCtx.getString(R.string.update_error_download_fmt, t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
            } finally {
                installRunning = false;
            }
        }, "a11ymcp-apk-download").start();
    }

    public static boolean downloadForUserInstall(Context ctx, String downloadUrl, String fileName) {
        try {
            DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(downloadUrl));
                req.setTitle(fileName);
                req.setDescription(AppLanguage.wrap(ctx).getString(R.string.update_notification_download_desc));
                req.setMimeType("application/vnd.android.package-archive");
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                dm.enqueue(req);
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr) throws Exception {
        String cur = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(cur).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", "A11yMCP-Updater");
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new Exception("Redirect missing Location");
                }
                cur = loc;
                continue;
            }
            return conn;
        }
        throw new Exception("Too many redirects");
    }

    public static CharSequence renderMarkdown(String md, boolean isDark) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (md == null || md.trim().isEmpty()) {
            return out;
        }
        int codeBg = isDark ? 0xFF2B313C : 0xFFE8EEF7;
        int codeFg = isDark ? 0xFFD3E3FD : 0xFF1A56B0;
        int quoteFg = isDark ? 0xFFAAB0BC : 0xFF5E6368;
        int headingFg = isDark ? 0xFFA8C7FA : 0xFF1A73E8;

        String[] lines = md.replace("\r\n", "\n").split("\n");
        boolean prevBlank = true;
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) {
                if (!prevBlank && out.length() > 0) {
                    out.append('\n');
                }
                prevBlank = true;
                continue;
            }
            if (out.length() > 0 && !prevBlank) {
                out.append('\n');
            }
            prevBlank = false;

            if (trimmed.equals("---") || trimmed.equals("***")) {
                continue;
            }

            if (trimmed.startsWith("### ")) {
                int start = out.length();
                appendInlineMarkdown(out, trimmed.substring(4).trim(), codeBg, codeFg);
                int end = out.length();
                out.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(1.08f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(headingFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("## ")) {
                int start = out.length();
                appendInlineMarkdown(out, trimmed.substring(3).trim(), codeBg, codeFg);
                int end = out.length();
                out.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(1.16f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(headingFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("# ")) {
                int start = out.length();
                appendInlineMarkdown(out, trimmed.substring(2).trim(), codeBg, codeFg);
                int end = out.length();
                out.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(1.24f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(headingFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("> ")) {
                int start = out.length();
                out.append("│ ");
                appendInlineMarkdown(out, trimmed.substring(2).trim(), codeBg, codeFg);
                int end = out.length();
                out.setSpan(new ForegroundColorSpan(quoteFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                int indent = 0;
                while (indent < raw.length() && raw.charAt(indent) == ' ') indent++;
                out.append(indent >= 2 ? "  ◦ " : "• ");
                appendInlineMarkdown(out, trimmed.substring(2).trim(), codeBg, codeFg);
            } else {
                appendInlineMarkdown(out, trimmed, codeBg, codeFg);
            }
        }
        return out;
    }

    private static void appendInlineMarkdown(SpannableStringBuilder out, String text, int codeBg, int codeFg) {
        int len = text.length();
        int i = 0;
        while (i < len) {
            // Inline code: `...`
            if (text.charAt(i) == '`') {
                int end = text.indexOf('`', i + 1);
                if (end > i + 1) {
                    int s = out.length();
                    out.append(text.substring(i + 1, end));
                    int e = out.length();
                    out.setSpan(new TypefaceSpan("monospace"), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new BackgroundColorSpan(codeBg), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new ForegroundColorSpan(codeFg), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new RelativeSizeSpan(0.92f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }
            // Bold: **...**
            if (i + 1 < len && text.charAt(i) == '*' && text.charAt(i + 1) == '*') {
                int end = text.indexOf("**", i + 2);
                if (end > i + 2) {
                    int s = out.length();
                    appendInlineMarkdown(out, text.substring(i + 2, end), codeBg, codeFg);
                    int e = out.length();
                    out.setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            // Markdown link: [label](url)
            if (text.charAt(i) == '[') {
                int closeBracket = text.indexOf(']', i + 1);
                if (closeBracket > i + 1 && closeBracket + 1 < len && text.charAt(closeBracket + 1) == '(') {
                    int closeParen = text.indexOf(')', closeBracket + 2);
                    if (closeParen > closeBracket + 2) {
                        int s = out.length();
                        out.append(text.substring(i + 1, closeBracket));
                        int e = out.length();
                        out.setSpan(new ForegroundColorSpan(codeFg), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        i = closeParen + 1;
                        continue;
                    }
                }
            }
            out.append(text.charAt(i));
            i++;
        }
    }

    private static void postProgress(InstallCallback cb, String msg) {
        if (cb != null) mainHandler.post(() -> cb.onProgress(msg));
    }

    private static void postComplete(InstallCallback cb, boolean ok, String msg) {
        if (cb != null) mainHandler.post(() -> cb.onComplete(ok, msg));
    }

    private static String formatUtcIsoToLocalDate(String isoUtc) {
        if (isoUtc == null || isoUtc.isEmpty()) return "";
        try {
            java.text.SimpleDateFormat inFmt = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
            inFmt.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            java.util.Date d = inFmt.parse(isoUtc);
            if (d != null) {
                java.text.SimpleDateFormat outFmt = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
                outFmt.setTimeZone(java.util.TimeZone.getDefault());
                return outFmt.format(d);
            }
        } catch (Throwable ignored) {
        }
        return isoUtc.length() >= 10 ? isoUtc.substring(0, 10) : isoUtc;
    }

    private static final String PREF_UPDATE = "a11ymcp_update_state";
    private static final String KEY_PENDING_RELAUNCH_MS = "pending_update_relaunch_ms";

    public static void markPendingUpdateRelaunch(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.getApplicationContext()
                    .getSharedPreferences(PREF_UPDATE, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_PENDING_RELAUNCH_MS, System.currentTimeMillis())
                    .commit();
        } catch (Throwable ignored) {
        }
    }

    public static boolean consumePendingUpdateRelaunch(Context ctx) {
        if (ctx == null) return false;
        try {
            android.content.SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences(PREF_UPDATE, Context.MODE_PRIVATE);
            long ts = sp.getLong(KEY_PENDING_RELAUNCH_MS, 0L);
            if (ts <= 0L) return false;
            sp.edit().remove(KEY_PENDING_RELAUNCH_MS).commit();
            return (System.currentTimeMillis() - ts) < 180_000L;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
