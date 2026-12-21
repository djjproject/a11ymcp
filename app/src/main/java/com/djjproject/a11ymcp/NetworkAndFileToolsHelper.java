package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Base64;
import android.webkit.MimeTypeMap;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Implements Wave 4 network, file/ZIP, app info, and remote logcat MCP tools.
 */
public final class NetworkAndFileToolsHelper {
    private static final long MAX_BASE64_BYTES = 4L * 1024L * 1024L;
    private static final long MAX_ZIP_EXTRACT_BYTES = 200L * 1024L * 1024L;
    private static final int MAX_ZIP_EXTRACT_FILES = 2000;

    private NetworkAndFileToolsHelper() {
    }

    public static JSONObject wol(String mac, String broadcastIp, int port) throws Exception {
        JSONObject out = new JSONObject();
        if (mac == null || mac.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "mac is required");
            return out;
        }
        String hex = mac.trim().replaceAll("[:-]", "").toUpperCase(Locale.US);
        if (!hex.matches("^[0-9A-F]{12}$")) {
            out.put("ok", false);
            out.put("error", "Invalid MAC address format");
            return out;
        }
        byte[] macBytes = new byte[6];
        for (int i = 0; i < 6; i++) {
            macBytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        byte[] packet = new byte[6 + 16 * 6];
        for (int i = 0; i < 6; i++) {
            packet[i] = (byte) 0xFF;
        }
        for (int i = 0; i < 16; i++) {
            System.arraycopy(macBytes, 0, packet, 6 + i * 6, 6);
        }
        String targetIp = (broadcastIp != null && !broadcastIp.trim().isEmpty())
                ? broadcastIp.trim() : "255.255.255.255";
        int targetPort = (port > 0 && port <= 65535) ? port : 9;
        try (DatagramSocket sock = new DatagramSocket()) {
            sock.setBroadcast(true);
            InetAddress addr = InetAddress.getByName(targetIp);
            sock.send(new DatagramPacket(packet, packet.length, addr, targetPort));
        }
        out.put("ok", true);
        out.put("mac", hex.replaceAll("(.{2})(?=.)", "$1:"));
        out.put("broadcast_ip", targetIp);
        out.put("port", targetPort);
        return out;
    }

    public static JSONObject ping(String host, int port, int count, int timeoutMs) throws Exception {
        JSONObject out = new JSONObject();
        if (host == null || host.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "host is required");
            return out;
        }
        String cleanHost = host.trim();
        if (!cleanHost.matches("^[A-Za-z0-9._:\\-]+$")) {
            out.put("ok", false);
            out.put("error", "Invalid host");
            return out;
        }
        int cnt = Math.max(1, Math.min(10, count <= 0 ? 3 : count));
        int tmo = Math.max(300, Math.min(10_000, timeoutMs <= 0 ? 3000 : timeoutMs));
        InetAddress addr = InetAddress.getByName(cleanHost);
        String resolvedIp = addr.getHostAddress();
        out.put("host", cleanHost);
        out.put("resolved_ip", resolvedIp);

        if (port > 0 && port <= 65535) {
            int okCount = 0;
            double totalMs = 0.0;
            for (int i = 0; i < cnt; i++) {
                long t0 = System.nanoTime();
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(addr, port), tmo);
                    double ms = (System.nanoTime() - t0) / 1_000_000.0;
                    totalMs += ms;
                    okCount++;
                } catch (Exception ignored) {
                }
            }
            int loss = Math.round(((cnt - okCount) * 100f) / cnt);
            out.put("ok", true);
            out.put("mode", "tcp");
            out.put("port", port);
            out.put("reachable", okCount > 0);
            out.put("packet_loss_pct", loss);
            if (okCount > 0) {
                out.put("avg_ms", Math.round((totalMs / okCount) * 100.0) / 100.0);
            }
            return out;
        }

        int waitSec = Math.max(1, (int) Math.ceil(tmo / 1000.0));
        Process proc = new ProcessBuilder("/system/bin/ping", "-c", String.valueOf(cnt),
                "-W", String.valueOf(waitSec), resolvedIp).redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        int exit = proc.waitFor();
        String raw = sb.toString();
        double avgMs = -1;
        int lossPct = exit == 0 ? 0 : 100;
        Matcher lm = Pattern.compile("(\\d+)%\\s+packet\\s+loss").matcher(raw);
        if (lm.find()) {
            lossPct = Integer.parseInt(lm.group(1));
        }
        Matcher rm = Pattern.compile("=\\s*[\\d.]+/([\\d.]+)/[\\d.]+").matcher(raw);
        if (rm.find()) {
            avgMs = Double.parseDouble(rm.group(1));
        }
        boolean reachable = lossPct < 100;
        if (!reachable && exit != 0) {
            long t0 = System.nanoTime();
            if (addr.isReachable(tmo)) {
                reachable = true;
                lossPct = 0;
                avgMs = Math.round(((System.nanoTime() - t0) / 1_000_000.0) * 100.0) / 100.0;
            }
        }
        out.put("ok", true);
        out.put("mode", "icmp");
        out.put("reachable", reachable);
        out.put("packet_loss_pct", lossPct);
        if (avgMs >= 0) {
            out.put("avg_ms", Math.round(avgMs * 100.0) / 100.0);
        }
        return out;
    }

    public static JSONObject httpRequest(int selfPort, String urlStr, String method,
                                         JSONObject headers, String body,
                                         int timeoutMs, int maxResponseBytes) throws Exception {
        JSONObject out = new JSONObject();
        if (urlStr == null || urlStr.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "url is required");
            return out;
        }
        URL url = new URL(urlStr.trim());
        String scheme = url.getProtocol().toLowerCase(Locale.US);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            out.put("ok", false);
            out.put("error", "Only http and https schemes are allowed");
            return out;
        }
        String host = url.getHost() != null ? url.getHost().toLowerCase(Locale.US) : "";
        int effectivePort = url.getPort() > 0 ? url.getPort() : ("https".equals(scheme) ? 443 : 80);
        boolean isLoopbackHost = "127.0.0.1".equals(host) || "localhost".equals(host)
                || "::1".equals(host) || "[::1]".equals(host) || "0.0.0.0".equals(host);
        if (isLoopbackHost && effectivePort == selfPort) {
            out.put("ok", false);
            out.put("error", "self_ssrf_blocked");
            out.put("hint", "Access to local A11yMCP server port is blocked.");
            return out;
        }

        String httpMethod = (method != null && !method.trim().isEmpty())
                ? method.trim().toUpperCase(Locale.US) : "GET";
        if (!"GET".equals(httpMethod) && !"POST".equals(httpMethod) && !"PUT".equals(httpMethod)
                && !"PATCH".equals(httpMethod) && !"DELETE".equals(httpMethod) && !"HEAD".equals(httpMethod)) {
            out.put("ok", false);
            out.put("error", "Unsupported HTTP method: " + httpMethod);
            return out;
        }

        int tmo = Math.max(500, Math.min(30_000, timeoutMs <= 0 ? 10_000 : timeoutMs));
        int maxBytes = Math.max(1024, Math.min(524_288, maxResponseBytes <= 0 ? 131_072 : maxResponseBytes));

        long t0 = System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(tmo);
        conn.setReadTimeout(tmo);
        conn.setRequestMethod(httpMethod);
        conn.setInstanceFollowRedirects(true);
        if (headers != null) {
            Iterator<String> keys = headers.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = headers.optString(k, "");
                if (!k.isEmpty()) {
                    conn.setRequestProperty(k, v);
                }
            }
        }
        if (body != null && !"GET".equals(httpMethod) && !"HEAD".equals(httpMethod)) {
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
        }
        int status = conn.getResponseCode();
        InputStream in = (status >= 400) ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        boolean truncated = false;
        if (in != null) {
            try (InputStream is = in) {
                byte[] chunk = new byte[8192];
                int total = 0;
                int n;
                while ((n = is.read(chunk)) != -1) {
                    int remaining = maxBytes - total;
                    if (remaining <= 0) {
                        truncated = true;
                        break;
                    }
                    if (n > remaining) {
                        buf.write(chunk, 0, remaining);
                        truncated = true;
                        break;
                    }
                    buf.write(chunk, 0, n);
                    total += n;
                }
            }
        }
        JSONObject respHeaders = new JSONObject();
        for (Map.Entry<String, List<String>> e : conn.getHeaderFields().entrySet()) {
            if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                respHeaders.put(e.getKey(), String.join(", ", e.getValue()));
            }
        }
        conn.disconnect();
        long elapsed = System.currentTimeMillis() - t0;

        out.put("ok", true);
        out.put("status", status);
        out.put("headers", respHeaders);
        out.put("body", new String(buf.toByteArray(), StandardCharsets.UTF_8));
        out.put("truncated", truncated);
        out.put("elapsed_ms", elapsed);
        return out;
    }

    public static JSONObject zipAction(String action, String zipPath, JSONArray sourcePaths,
                                       String destDir, boolean overwrite) throws Exception {
        JSONObject out = new JSONObject();
        if (action == null || zipPath == null || zipPath.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "action and zip_path are required");
            return out;
        }
        String act = action.trim().toLowerCase(Locale.US);
        File zFile = new File(zipPath.trim());

        if ("list".equals(act)) {
            if (!zFile.exists() || !zFile.isFile()) {
                out.put("ok", false);
                out.put("error", "Zip file not found");
                return out;
            }
            JSONArray entries = new JSONArray();
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zFile)))) {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    JSONObject eo = new JSONObject();
                    eo.put("name", e.getName());
                    eo.put("size", e.getSize());
                    eo.put("is_dir", e.isDirectory());
                    entries.put(eo);
                    zis.closeEntry();
                }
            }
            out.put("ok", true);
            out.put("count", entries.length());
            out.put("entries", entries);
            return out;
        }

        if ("compress".equals(act)) {
            if (sourcePaths == null || sourcePaths.length() == 0) {
                out.put("ok", false);
                out.put("error", "source_paths is required for compress");
                return out;
            }
            if (zFile.exists() && !overwrite) {
                out.put("ok", false);
                out.put("error", "Destination zip exists (set overwrite=true)");
                return out;
            }
            File parent = zFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            int[] count = new int[] { 0 };
            try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(zFile)))) {
                for (int i = 0; i < sourcePaths.length(); i++) {
                    String sp = sourcePaths.optString(i, "").trim();
                    if (sp.isEmpty()) continue;
                    File src = new File(sp);
                    if (!src.exists()) {
                        out.put("ok", false);
                        out.put("error", "Source not found: " + sp);
                        return out;
                    }
                    addFileToZip(zos, src, src.getName(), count);
                }
            }
            out.put("ok", true);
            out.put("zip_path", zFile.getAbsolutePath());
            out.put("files_added", count[0]);
            out.put("size", zFile.length());
            return out;
        }

        if ("extract".equals(act)) {
            if (!zFile.exists() || !zFile.isFile()) {
                out.put("ok", false);
                out.put("error", "Zip file not found");
                return out;
            }
            if (destDir == null || destDir.trim().isEmpty()) {
                out.put("ok", false);
                out.put("error", "dest_dir is required for extract");
                return out;
            }
            File destRoot = new File(destDir.trim());
            if (!destRoot.exists()) {
                destRoot.mkdirs();
            }
            String canonicalDest = destRoot.getCanonicalPath();
            String destPrefix = canonicalDest.endsWith(File.separator)
                    ? canonicalDest : (canonicalDest + File.separator);

            long totalBytes = 0L;
            int fileCount = 0;
            byte[] buf = new byte[8192];
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zFile)))) {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    File target = new File(destRoot, e.getName());
                    String canonicalTarget = target.getCanonicalPath();
                    if (!canonicalTarget.equals(canonicalDest) && !canonicalTarget.startsWith(destPrefix)) {
                        out.put("ok", false);
                        out.put("error", "zip_slip_blocked: " + e.getName());
                        return out;
                    }
                    if (e.isDirectory()) {
                        target.mkdirs();
                    } else {
                        fileCount++;
                        if (fileCount > MAX_ZIP_EXTRACT_FILES) {
                            out.put("ok", false);
                            out.put("error", "zip_bomb_blocked: exceeded max files (" + MAX_ZIP_EXTRACT_FILES + ")");
                            return out;
                        }
                        File p = target.getParentFile();
                        if (p != null && !p.exists()) p.mkdirs();
                        if (target.exists() && !overwrite) {
                            zis.closeEntry();
                            continue;
                        }
                        try (FileOutputStream fos = new FileOutputStream(target)) {
                            int n;
                            while ((n = zis.read(buf)) != -1) {
                                totalBytes += n;
                                if (totalBytes > MAX_ZIP_EXTRACT_BYTES) {
                                    out.put("ok", false);
                                    out.put("error", "zip_bomb_blocked: exceeded 200MB limit");
                                    return out;
                                }
                                fos.write(buf, 0, n);
                            }
                        }
                    }
                    zis.closeEntry();
                }
            }
            out.put("ok", true);
            out.put("dest_dir", canonicalDest);
            out.put("files_extracted", fileCount);
            out.put("bytes_extracted", totalBytes);
            return out;
        }

        out.put("ok", false);
        out.put("error", "Unknown action: " + act);
        return out;
    }

    private static void addFileToZip(ZipOutputStream zos, File file, String entryName, int[] count) throws Exception {
        if (file.isDirectory()) {
            String dirName = entryName.endsWith("/") ? entryName : (entryName + "/");
            zos.putNextEntry(new ZipEntry(dirName));
            zos.closeEntry();
            File[] children = file.listFiles();
            if (children != null) {
                for (File c : children) {
                    addFileToZip(zos, c, dirName + c.getName(), count);
                }
            }
            return;
        }
        zos.putNextEntry(new ZipEntry(entryName));
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                zos.write(buf, 0, n);
            }
        }
        zos.closeEntry();
        count[0]++;
    }

    public static JSONObject fileInfo(String path, boolean includeSha256, boolean readBase64) throws Exception {
        JSONObject out = new JSONObject();
        if (path == null || path.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "path is required");
            return out;
        }
        File f = new File(path.trim());
        boolean exists = f.exists();
        out.put("ok", true);
        out.put("path", f.getAbsolutePath());
        out.put("exists", exists);
        if (!exists) {
            return out;
        }
        boolean isDir = f.isDirectory();
        long size = isDir ? 0L : f.length();
        out.put("is_dir", isDir);
        out.put("size", size);
        out.put("modified_ms", f.lastModified());
        if (!isDir) {
            String mime = URLConnection.guessContentTypeFromName(f.getName());
            if (mime == null) {
                String ext = MimeTypeMap.getFileExtensionFromUrl(f.getName());
                if (ext != null && !ext.isEmpty()) {
                    mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.US));
                }
            }
            out.put("mime", mime != null ? mime : "application/octet-stream");
            if (includeSha256) {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                try (FileInputStream fis = new FileInputStream(f)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = fis.read(buf)) != -1) {
                        md.update(buf, 0, n);
                    }
                }
                byte[] d = md.digest();
                StringBuilder hex = new StringBuilder(d.length * 2);
                for (byte b : d) {
                    hex.append(String.format(Locale.US, "%02x", b & 0xff));
                }
                out.put("sha256", hex.toString());
            }
            if (readBase64) {
                if (size > MAX_BASE64_BYTES) {
                    out.put("ok", false);
                    out.put("error", "file_too_large_for_base64");
                    out.put("max_bytes", MAX_BASE64_BYTES);
                    return out;
                }
                byte[] bytes = new byte[(int) size];
                try (FileInputStream fis = new FileInputStream(f)) {
                    int off = 0;
                    while (off < bytes.length) {
                        int n = fis.read(bytes, off, bytes.length - off);
                        if (n < 0) break;
                        off += n;
                    }
                }
                out.put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP));
            }
        }
        return out;
    }

    public static JSONObject appInfo(Context ctx, String pkg, boolean includePermissions) throws Exception {
        JSONObject out = new JSONObject();
        if (pkg == null || pkg.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "package is required");
            return out;
        }
        String pkgName = pkg.trim();
        PackageManager pm = ctx.getPackageManager();
        try {
            int flags = includePermissions ? PackageManager.GET_PERMISSIONS : 0;
            PackageInfo pi = pm.getPackageInfo(pkgName, flags);
            ApplicationInfo ai = pi.applicationInfo;
            out.put("ok", true);
            out.put("installed", true);
            out.put("package", pkgName);
            out.put("label", ai != null ? String.valueOf(pm.getApplicationLabel(ai)) : pkgName);
            out.put("version_name", pi.versionName != null ? pi.versionName : "");
            long vCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? pi.getLongVersionCode() : pi.versionCode;
            out.put("version_code", vCode);
            out.put("target_sdk", ai != null ? ai.targetSdkVersion : 0);
            out.put("first_install_ms", pi.firstInstallTime);
            out.put("last_update_ms", pi.lastUpdateTime);
            out.put("enabled", ai != null && ai.enabled);
            if (includePermissions) {
                JSONArray granted = new JSONArray();
                if (pi.requestedPermissions != null && pi.requestedPermissionsFlags != null) {
                    int len = Math.min(pi.requestedPermissions.length, pi.requestedPermissionsFlags.length);
                    for (int i = 0; i < len; i++) {
                        if ((pi.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0) {
                            granted.put(pi.requestedPermissions[i]);
                        }
                    }
                }
                out.put("granted_permissions", granted);
            }
        } catch (PackageManager.NameNotFoundException e) {
            out.put("ok", true);
            out.put("installed", false);
            out.put("package", pkgName);
        }
        return out;
    }

    public static JSONObject logcat(Context ctx, int lines, String tag, String level, String query) throws Exception {
        JSONObject out = new JSONObject();
        int nLines = Math.max(1, Math.min(500, lines <= 0 ? 100 : lines));
        String lvl = (level != null && !level.trim().isEmpty()) ? level.trim().toUpperCase(Locale.US) : "W";
        if (!lvl.matches("^[VDIWEF]$")) {
            lvl = "W";
        }
        String cleanTag = tag != null ? tag.trim() : "";
        if (!cleanTag.isEmpty() && !cleanTag.matches("^[A-Za-z0-9_.:\\-]+$")) {
            out.put("ok", false);
            out.put("error", "Invalid tag characters");
            return out;
        }
        String filterSpec = cleanTag.isEmpty()
                ? ("'*:" + lvl + "'")
                : ("'" + cleanTag + ":" + lvl + "' '*:S'");
        String cleanQuery = query != null ? query.trim() : "";
        String cmd;
        if (cleanQuery.isEmpty()) {
            cmd = "logcat -d -v time " + filterSpec + " | tail -n " + nLines;
        } else {
            String escapedQuery = cleanQuery.replace("'", "'\\''");
            cmd = "logcat -d -v time " + filterSpec + " | grep -i -F -- '" + escapedQuery + "' | tail -n " + nLines;
        }
        String raw = ShellBackendRegistry.get().execShell(ctx, cmd);
        JSONObject sh = new JSONObject(raw);
        int exitCode = sh.optInt("exit", sh.optInt("exit_code", -1));
        boolean shOk = sh.has("ok") ? sh.optBoolean("ok", false) : (exitCode == 0);
        if (!shOk) {
            String errMsg = sh.optString("error", "").trim();
            if (errMsg.isEmpty()) errMsg = sh.optString("stderr", "").trim();
            if (errMsg.isEmpty()) errMsg = "logcat failed (exit=" + exitCode + ")";
            out.put("ok", false);
            out.put("exit", exitCode);
            out.put("error", errMsg);
            return out;
        }
        String stdout = sh.optString("stdout", "").replace("\r\n", "\n");
        String qLow = cleanQuery.toLowerCase(Locale.US);
        List<String> matched = new ArrayList<>();
        for (String line : stdout.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            if (qLow.isEmpty() || line.toLowerCase(Locale.US).contains(qLow)) {
                matched.add(line);
            }
        }
        if (matched.size() > nLines) {
            matched = matched.subList(matched.size() - nLines, matched.size());
        }
        out.put("ok", true);
        out.put("lines", matched.size());
        out.put("output", String.join("\n", matched));
        return out;
    }
}
