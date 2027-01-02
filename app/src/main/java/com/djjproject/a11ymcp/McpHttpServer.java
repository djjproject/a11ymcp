package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public class McpHttpServer {
    public static final int DEFAULT_PORT = 8765;
    private static final int MAX_OAUTH_BODY_BYTES = 64 * 1024;
    private static final int MAX_MCP_BODY_BYTES = 1024 * 1024;
    private static final ThreadLocal<Boolean> CLIENT_ACCEPTS_GZIP = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> CLIENT_KEEP_ALIVE = new ThreadLocal<>();
    private static final ThreadLocal<String> RESPONSE_MCP_SESSION_ID = new ThreadLocal<>();
    private static final ThreadLocal<LocalLlmAgent.AgentListener> ACTIVE_AGENT_LISTENER = new ThreadLocal<>();
    private static final long MAX_LOG_FILE_BYTES = 5L * 1024L * 1024L; // 5MB x 2 files = 10MB max
    private static final int MAX_MEMORY_LOG_LINES = 200;
    private static final Object LOG_FILE_LOCK = new Object();
    private static volatile boolean serverPaused = false;
    private static final long SCANNER_LOG_INTERVAL_MS = 60_000L;
    private static final long ABUSE_WINDOW_MS = 60_000L;
    private static final long ABUSE_BAN_MS = 5 * 60_000L;
    private static final int ABUSE_MAX_FAILS = 20;
    private final Object scannerLock = new Object();
    private int scannerSuppressedCount = 0;
    private long scannerLastLogMs = 0L;
    private String scannerLastPath = "";
    private String scannerLastIp = "";
    private final java.util.Map<String, long[]> ipFailWindows = new java.util.HashMap<>();
    private static volatile McpHttpServer activeInstance = null;

    public static final class AuthContext {
        public final String clientId;
        public final String clientName;
        public final Set<String> scopes;
        public final boolean isOAuth;
        public final String rawToken;

        AuthContext(String clientId, String clientName, Set<String> scopes, boolean isOAuth) {
            this(clientId, clientName, scopes, isOAuth, null);
        }

        AuthContext(String clientId, String clientName, Set<String> scopes, boolean isOAuth, String rawToken) {
            this.clientId = clientId;
            this.clientName = clientName;
            this.scopes = scopes;
            this.isOAuth = isOAuth;
            this.rawToken = rawToken;
        }
    }

    private final Context ctx;
    private final OtpAuthManager auth;
    private final OAuthManager oauth;
    private final ScreenLeaseManager leaseManager;
    private final McpSessionManager sessionManager = new McpSessionManager();
    private volatile LocalLlmAgent.AgentListener activeScriptProgressListener = null;
    private final java.util.concurrent.atomic.AtomicInteger activeScriptProgressStep = new java.util.concurrent.atomic.AtomicInteger(0);
    private final int port;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final ArrayDeque<String> logs = new ArrayDeque<>();

    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;

    public McpHttpServer(Context ctx, int port) {
        this.ctx = ctx.getApplicationContext();
        this.auth = OtpAuthManager.getInstance(this.ctx);
        this.oauth = OAuthManager.getInstance(this.ctx);
        ScreenLeaseManager.syncEnabledFromPrefs(this.ctx);
        this.leaseManager = ScreenLeaseManager.getInstance();
        this.port = port;
        serverPaused = McpBridgeService.isPaused(this.ctx);
        loadRecentLogsFromDisk();
    }

    public static boolean isPaused() {
        return serverPaused;
    }

    public static void setPaused(boolean paused) {
        serverPaused = paused;
        if (isPaused()) {
            ScreenLeaseManager.getInstance().clearAll();
            EdgeLightingOverlay.hide();
        }
    }

    public synchronized void start() throws IOException {
        if (running) return;
        ServerSocket listener = new ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"));
        serverSocket = listener;
        running = true;
        activeInstance = this;
        log("Server started on 127.0.0.1:" + port);
        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket sock = listener.accept();
                    pool.execute(() -> handleClient(sock));
                } catch (IOException e) {
                    if (running) {
                        log("Accept error: " + e.getMessage());
                    }
                }
            }
        }, "a11y-mcp-accept");
        acceptThread.start();
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        sessionManager.closeAll();
        log("Server stopped");
    }

    int getPort() {
        return port;
    }

    public boolean isRunning() {
        return running;
    }

    public synchronized List<String> getRecentLogs() {
        return new ArrayList<>(logs);
    }

    private static final java.util.concurrent.ExecutorService LOG_DISK_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicLong vdPinCheckGen =
            new java.util.concurrent.atomic.AtomicLong(0L);

    private void log(String msg) {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        String line = "[" + ts + "] " + msg;
        appendMemoryLine(line);
        final Context appCtx = ctx != null ? ctx.getApplicationContext() : null;
        if (appCtx != null) {
            LOG_DISK_EXEC.execute(() -> appendLogLineToDisk(appCtx, line));
        }
    }

    public synchronized void appendMemoryLine(String line) {
        if (line == null || line.isEmpty()) return;
        logs.addLast(line);
        while (logs.size() > MAX_MEMORY_LOG_LINES) {
            logs.removeFirst();
        }
    }

    private static final int MAX_TAG_MEMORY_LOG_LINES = 300;
    private static final long MAX_TAG_LOG_FILE_BYTES = 5L * 1024L * 1024L; // 5MB x 2 files = 10MB max
    private static final Object TAG_LOG_CACHE_LOCK = new Object();
    private static final ArrayDeque<String> SCHED_LOG_CACHE = new ArrayDeque<>();
    private static final ArrayDeque<String> TRIGGER_LOG_CACHE = new ArrayDeque<>();
    private static boolean schedLogCacheLoaded = false;
    private static boolean triggerLogCacheLoaded = false;

    public static String appendExternalLog(Context ctx, String tag, String msg) {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        String rawTag = tag != null ? tag.trim() : "";
        String cleanTag = !rawTag.isEmpty() ? ("[" + rawTag + "] ") : "";
        String line = "[" + ts + "] " + cleanTag + (msg != null ? msg : "");
        appendLogLineToDisk(ctx, line);
        if ("SCHED".equals(rawTag) || "TRIGGER".equals(rawTag)) {
            String fname = "SCHED".equals(rawTag) ? "sched.log" : "trigger.log";
            appendNamedLogLineToDisk(ctx, fname, MAX_TAG_LOG_FILE_BYTES, line);
            synchronized (TAG_LOG_CACHE_LOCK) {
                ArrayDeque<String> q = "SCHED".equals(rawTag) ? SCHED_LOG_CACHE : TRIGGER_LOG_CACHE;
                if (("SCHED".equals(rawTag) && schedLogCacheLoaded)
                        || ("TRIGGER".equals(rawTag) && triggerLogCacheLoaded)) {
                    q.addLast(line);
                    while (q.size() > MAX_TAG_MEMORY_LOG_LINES) {
                        q.removeFirst();
                    }
                }
            }
        }
        return line;
    }

    public static List<String> getTagLogs(Context ctx, String tag) {
        if (!"SCHED".equals(tag) && !"TRIGGER".equals(tag)) {
            return new ArrayList<>();
        }
        boolean isSched = "SCHED".equals(tag);
        synchronized (TAG_LOG_CACHE_LOCK) {
            ArrayDeque<String> q = isSched ? SCHED_LOG_CACHE : TRIGGER_LOG_CACHE;
            boolean loaded = isSched ? schedLogCacheLoaded : triggerLogCacheLoaded;
            if (!loaded && ctx != null) {
                String fname = isSched ? "sched.log" : "trigger.log";
                List<String> fromDisk = readTailFromNamedLog(ctx, fname, MAX_TAG_MEMORY_LOG_LINES);
                if (fromDisk.isEmpty()) {
                    // Fallback migration: scan existing mcp_server.log* for matching tag lines
                    String needle = "[" + tag + "]";
                    List<String> fallback = readFilteredLinesFromMainLog(ctx, needle, MAX_TAG_MEMORY_LOG_LINES);
                    fromDisk.addAll(fallback);
                }
                q.clear();
                for (String l : fromDisk) {
                    q.addLast(l);
                }
                if (isSched) schedLogCacheLoaded = true;
                else triggerLogCacheLoaded = true;
            }
            return new ArrayList<>(q);
        }
    }

    private static void appendNamedLogLineToDisk(Context ctx, String baseName, long maxBytes, String line) {
        if (ctx == null || line == null) return;
        synchronized (LOG_FILE_LOCK) {
            try {
                File dir = getLogDir(ctx);
                File cur = new File(dir, baseName);
                if (cur.exists() && cur.length() >= maxBytes) {
                    File bak = new File(dir, baseName + ".1");
                    if (bak.exists()) {
                        bak.delete();
                    }
                    cur.renameTo(bak);
                }
                try (FileOutputStream fos = new FileOutputStream(cur, true)) {
                    fos.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static List<String> readTailFromNamedLog(Context ctx, String baseName, int maxLines) {
        List<String> out = new ArrayList<>();
        if (ctx == null || maxLines <= 0) return out;
        synchronized (LOG_FILE_LOCK) {
            try {
                File dir = new File(ctx.getFilesDir(), "logs");
                File cur = new File(dir, baseName);
                File bak = new File(dir, baseName + ".1");
                if (cur.exists()) {
                    readLastLines(cur, maxLines, out);
                }
                if (out.size() < maxLines && bak.exists()) {
                    List<String> older = new ArrayList<>();
                    readLastLines(bak, maxLines - out.size(), older);
                    older.addAll(out);
                    return older;
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static List<String> readFilteredLinesFromMainLog(Context ctx, String needle, int maxLines) {
        ArrayDeque<String> matched = new ArrayDeque<>();
        if (ctx == null || needle == null || maxLines <= 0) return new ArrayList<>();
        synchronized (LOG_FILE_LOCK) {
            try {
                File dir = new File(ctx.getFilesDir(), "logs");
                for (File f : new File[]{new File(dir, "mcp_server.log.1"), new File(dir, "mcp_server.log")}) {
                    if (!f.isFile()) continue;
                    try (java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(new java.io.FileInputStream(f), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            if (line.contains(needle)) {
                                matched.addLast(line);
                                while (matched.size() > maxLines) {
                                    matched.removeFirst();
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return new ArrayList<>(matched);
    }

    private static File getLogDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "logs");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private static void appendLogLineToDisk(Context ctx, String line) {
        if (ctx == null || line == null) return;
        synchronized (LOG_FILE_LOCK) {
            try {
                File dir = getLogDir(ctx);
                File cur = new File(dir, "mcp_server.log");
                if (cur.exists() && cur.length() >= MAX_LOG_FILE_BYTES) {
                    File bak = new File(dir, "mcp_server.log.1");
                    if (bak.exists()) {
                        bak.delete();
                    }
                    cur.renameTo(bak);
                }
                try (FileOutputStream fos = new FileOutputStream(cur, true)) {
                    fos.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private synchronized void loadRecentLogsFromDisk() {
        List<String> tail = readTailFromDisk(ctx, MAX_MEMORY_LOG_LINES);
        logs.clear();
        for (String l : tail) {
            logs.addLast(l);
        }
    }

    public static List<String> readTailFromDisk(Context ctx, int maxLines) {
        List<String> out = new ArrayList<>();
        if (ctx == null || maxLines <= 0) return out;
        synchronized (LOG_FILE_LOCK) {
            try {
                File dir = new File(ctx.getFilesDir(), "logs");
                File cur = new File(dir, "mcp_server.log");
                File bak = new File(dir, "mcp_server.log.1");
                if (cur.exists()) {
                    readLastLines(cur, maxLines, out);
                }
                if (out.size() < maxLines && bak.exists()) {
                    List<String> older = new ArrayList<>();
                    readLastLines(bak, maxLines - out.size(), older);
                    older.addAll(out);
                    return older;
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static void readLastLines(File file, int maxLines, List<String> out) throws IOException {
        long len = file.length();
        if (len <= 0) return;
        long readBytes = Math.min(len, 128L * 1024L);
        byte[] buf = new byte[(int) readBytes];
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            raf.seek(len - readBytes);
            raf.readFully(buf);
        }
        String text = new String(buf, StandardCharsets.UTF_8);
        String[] lines = text.split("\n");
        int start = (len > readBytes && lines.length > 0) ? 1 : 0;
        int from = Math.max(start, lines.length - maxLines);
        for (int i = from; i < lines.length; i++) {
            String s = lines[i];
            if (s != null && !s.isEmpty()) {
                out.add(s);
            }
        }
    }

    public static long getTotalLogSizeBytes(Context ctx) {
        return getLogSizeBytesForFilter(ctx, 0);
    }

    public static long getLogSizeBytesForFilter(Context ctx, int filterMode) {
        if (ctx == null) return 0L;
        String[] names;
        if (filterMode == 1) {
            names = new String[]{"mcp_server.log", "mcp_server.log.1"};
        } else if (filterMode == 2) {
            names = new String[]{"sched.log", "sched.log.1"};
        } else if (filterMode == 3) {
            names = new String[]{"trigger.log", "trigger.log.1"};
        } else {
            names = new String[]{"mcp_server.log", "mcp_server.log.1",
                    "sched.log", "sched.log.1", "trigger.log", "trigger.log.1"};
        }
        synchronized (LOG_FILE_LOCK) {
            File dir = new File(ctx.getFilesDir(), "logs");
            long total = 0L;
            for (String name : names) {
                File f = new File(dir, name);
                if (f.exists()) total += f.length();
            }
            return total;
        }
    }

    public synchronized void clearMemoryLogs() {
        logs.clear();
    }

    public static void clearDiskLogs(Context ctx) {
        clearDiskLogsForFilter(ctx, 0);
    }

    public static void clearDiskLogsForFilter(Context ctx, int filterMode) {
        if (ctx == null) return;
        String[] names;
        if (filterMode == 1) {
            names = new String[]{"mcp_server.log", "mcp_server.log.1"};
        } else if (filterMode == 2) {
            names = new String[]{"sched.log", "sched.log.1"};
        } else if (filterMode == 3) {
            names = new String[]{"trigger.log", "trigger.log.1"};
        } else {
            names = new String[]{"mcp_server.log", "mcp_server.log.1",
                    "sched.log", "sched.log.1", "trigger.log", "trigger.log.1"};
        }
        synchronized (LOG_FILE_LOCK) {
            File dir = new File(ctx.getFilesDir(), "logs");
            for (String name : names) {
                File f = new File(dir, name);
                if (f.exists()) f.delete();
            }
        }
        synchronized (TAG_LOG_CACHE_LOCK) {
            if (filterMode == 0 || filterMode == 2) {
                SCHED_LOG_CACHE.clear();
                schedLogCacheLoaded = true;
            }
            if (filterMode == 0 || filterMode == 3) {
                TRIGGER_LOG_CACHE.clear();
                triggerLogCacheLoaded = true;
            }
        }
    }

    public static long exportLogsForFilterToFile(Context ctx, int filterMode, File destFile) {
        if (ctx == null || destFile == null) return 0L;
        synchronized (LOG_FILE_LOCK) {
            long total = 0L;
            try {
                File dir = new File(ctx.getFilesDir(), "logs");
                File parent = destFile.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                byte[] buf = new byte[16384];
                try (FileOutputStream out = new FileOutputStream(destFile, false)) {
                    if (filterMode == 1) {
                        for (File srcFile : new File[]{new File(dir, "mcp_server.log.1"), new File(dir, "mcp_server.log")}) {
                            if (!srcFile.isFile()) continue;
                            try (java.io.BufferedReader br = new java.io.BufferedReader(
                                    new java.io.InputStreamReader(new java.io.FileInputStream(srcFile), StandardCharsets.UTF_8))) {
                                String line;
                                while ((line = br.readLine()) != null) {
                                    if (line.contains("[SCHED]") || line.contains("[TRIGGER]")) continue;
                                    byte[] b = (line + "\n").getBytes(StandardCharsets.UTF_8);
                                    out.write(b);
                                    total += b.length;
                                }
                            }
                        }
                    } else if (filterMode == 2 || filterMode == 3) {
                        String base = (filterMode == 2) ? "sched.log" : "trigger.log";
                        for (File srcFile : new File[]{new File(dir, base + ".1"), new File(dir, base)}) {
                            if (!srcFile.isFile()) continue;
                            try (java.io.FileInputStream in = new java.io.FileInputStream(srcFile)) {
                                int n;
                                while ((n = in.read(buf)) > 0) {
                                    out.write(buf, 0, n);
                                    total += n;
                                }
                            }
                        }
                        if (total == 0L) {
                            String needle = (filterMode == 2) ? "[SCHED]" : "[TRIGGER]";
                            for (File srcFile : new File[]{new File(dir, "mcp_server.log.1"), new File(dir, "mcp_server.log")}) {
                                if (!srcFile.isFile()) continue;
                                try (java.io.BufferedReader br = new java.io.BufferedReader(
                                        new java.io.InputStreamReader(new java.io.FileInputStream(srcFile), StandardCharsets.UTF_8))) {
                                    String line;
                                    while ((line = br.readLine()) != null) {
                                        if (!line.contains(needle)) continue;
                                        byte[] b = (line + "\n").getBytes(StandardCharsets.UTF_8);
                                        out.write(b);
                                        total += b.length;
                                    }
                                }
                            }
                        }
                    } else {
                        String[][] sections = new String[][]{
                                {"=== SERVER & ALL LOGS ===", "mcp_server.log.1", "mcp_server.log"},
                                {"\n=== SCHEDULED TASK LOGS ([SCHED]) ===", "sched.log.1", "sched.log"},
                                {"\n=== TRIGGER LOGS ([TRIGGER]) ===", "trigger.log.1", "trigger.log"}
                        };
                        for (String[] sec : sections) {
                            File f1 = new File(dir, sec[1]);
                            File f2 = new File(dir, sec[2]);
                            if (!f1.isFile() && !f2.isFile()) continue;
                            byte[] hdr = (sec[0] + "\n").getBytes(StandardCharsets.UTF_8);
                            out.write(hdr);
                            total += hdr.length;
                            for (File srcFile : new File[]{f1, f2}) {
                                if (!srcFile.isFile()) continue;
                                try (java.io.FileInputStream in = new java.io.FileInputStream(srcFile)) {
                                    int n;
                                    while ((n = in.read(buf)) > 0) {
                                        out.write(buf, 0, n);
                                        total += n;
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return total;
        }
    }

    public static long exportMergedLogsToFile(Context ctx, File destFile) {
        if (ctx == null || destFile == null) return 0L;
        synchronized (LOG_FILE_LOCK) {
            long total = 0L;
            try {
                File dir = new File(ctx.getFilesDir(), "logs");
                File bak = new File(dir, "mcp_server.log.1");
                File cur = new File(dir, "mcp_server.log");
                File parent = destFile.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                byte[] buf = new byte[16384];
                try (FileOutputStream out = new FileOutputStream(destFile, false)) {
                    for (File src : new File[]{bak, cur}) {
                        if (!src.isFile()) continue;
                        try (java.io.FileInputStream in = new java.io.FileInputStream(src)) {
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                out.write(buf, 0, n);
                                total += n;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                return 0L;
            }
            return total;
        }
    }

    private void handleClient(Socket sock) {
        try (Socket s = sock) {
            try {
                s.setTcpNoDelay(true);
            } catch (Throwable ignored) {
            }
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            for (int reqNum = 0; reqNum < 64; reqNum++) {
                s.setSoTimeout(reqNum == 0 ? 15_000 : 25_000);
                String requestLine;
                try {
                    requestLine = readLine(in);
                } catch (java.net.SocketTimeoutException ste) {
                    if (reqNum > 0) break;
                    throw ste;
                }
                if (requestLine == null || requestLine.isEmpty()) break;
                String[] parts = requestLine.split(" ");
                if (parts.length < 2) break;
                String method = parts[0].toUpperCase(Locale.US);
                String rawPath = parts[1];
                String httpVer = parts.length >= 3 ? parts[2].toUpperCase(Locale.US) : "HTTP/1.1";
                int qIdx = rawPath.indexOf('?');
                String path = qIdx >= 0 ? rawPath.substring(0, qIdx) : rawPath;
                String queryStr = qIdx >= 0 ? rawPath.substring(qIdx + 1) : "";

                Map<String, String> headers = new HashMap<>();
                String line;
                while ((line = readLine(in)) != null && !line.isEmpty()) {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        headers.put(
                                line.substring(0, colon).trim().toLowerCase(Locale.US),
                                line.substring(colon + 1).trim());
                    }
                }

                String connHdr = headers.get("connection");
                boolean wantKeepAlive = "HTTP/1.1".equals(httpVer)
                        ? (connHdr == null || !connHdr.toLowerCase(Locale.US).contains("close"))
                        : (connHdr != null && connHdr.toLowerCase(Locale.US).contains("keep-alive"));
                boolean isOAuthOrWellKnown = "/register".equals(path)
                        || "/authorize".equals(path)
                        || "/token".equals(path)
                        || "/oauth/device".equals(path)
                        || "/verify".equals(path)
                        || path.startsWith("/.well-known/");
                if (reqNum == 63 || isOAuthOrWellKnown || headers.containsKey("transfer-encoding")) {
                    wantKeepAlive = false;
                }

                String acceptEnc = headers.get("accept-encoding");
                CLIENT_ACCEPTS_GZIP.set(acceptEnc != null && acceptEnc.toLowerCase(Locale.US).contains("gzip"));
                CLIENT_KEEP_ALIVE.set(wantKeepAlive);
                RESPONSE_MCP_SESSION_ID.remove();
                ACTIVE_AGENT_LISTENER.remove();
                boolean keepOpen = handleSingleRequest(s, in, out, method, path, queryStr, headers, wantKeepAlive);
                if (!keepOpen || !wantKeepAlive) break;
            }
        } catch (Exception e) {
            log("ERR: " + e.getMessage());
        } finally {
            CLIENT_ACCEPTS_GZIP.remove();
            CLIENT_KEEP_ALIVE.remove();
            RESPONSE_MCP_SESSION_ID.remove();
            ACTIVE_AGENT_LISTENER.remove();
        }
    }

    private boolean handleSingleRequest(
            Socket s,
            BufferedInputStream in,
            OutputStream out,
            String method,
            String path,
            String queryStr,
            Map<String, String> headers,
            boolean wantKeepAlive) throws Exception {

            if ("OPTIONS".equals(method)) {
                sendJson(out, 204, "");
                return wantKeepAlive;
            }

            boolean isOAuthPath = "/register".equals(path)
                    || "/authorize".equals(path)
                    || "/token".equals(path)
                    || "/oauth/device".equals(path)
                    || "/verify".equals(path);
            int maxBody = isOAuthPath ? MAX_OAUTH_BODY_BYTES : MAX_MCP_BODY_BYTES;

            int contentLength = 0;
            String clVal = headers.get("content-length");
            if (clVal != null) {
                try {
                    contentLength = Integer.parseInt(clVal);
                } catch (NumberFormatException ignored) {
                }
            }
            if (contentLength > maxBody) {
                CLIENT_KEEP_ALIVE.set(false);
                sendError(out, 413, "Request body too large (max " + maxBody + " bytes)");
                return false;
            }
            byte[] bodyBytes = contentLength > 0 ? readExact(in, contentLength) : new byte[0];
            String bodyStr = new String(bodyBytes, StandardCharsets.UTF_8);

            if ("GET".equals(method) && "/.well-known/oauth-protected-resource".equals(path)) {
                OAuthHttpHelper.handleProtectedResourceMetadata(out, headers, port);
                return wantKeepAlive;
            }
            if ("GET".equals(method) && "/.well-known/oauth-authorization-server".equals(path)) {
                OAuthHttpHelper.handleAuthServerMetadata(out, headers, port);
                return wantKeepAlive;
            }
            if ("POST".equals(method) && "/register".equals(path)) {
                OAuthHttpHelper.handleRegister(out, bodyStr, oauth);
                return wantKeepAlive;
            }
            if ("GET".equals(method) && "/authorize".equals(path)) {
                OAuthHttpHelper.handleAuthorizeGet(out, queryStr, oauth);
                return wantKeepAlive;
            }
            if ("POST".equals(method) && "/authorize".equals(path)) {
                OAuthHttpHelper.handleAuthorizePost(out, bodyStr, oauth, auth);
                return wantKeepAlive;
            }
            if ("POST".equals(method) && "/token".equals(path)) {
                OAuthHttpHelper.handleToken(out, bodyStr, headers, oauth);
                return wantKeepAlive;
            }
            if ("POST".equals(method) && "/oauth/device".equals(path)) {
                OAuthHttpHelper.handleDeviceAuth(out, bodyStr, headers, port, oauth);
                return wantKeepAlive;
            }
            if ("GET".equals(method) && "/verify".equals(path)) {
                OAuthHttpHelper.handleVerifyGet(out, queryStr);
                return wantKeepAlive;
            }
            if ("POST".equals(method) && "/verify".equals(path)) {
                OAuthHttpHelper.handleVerifyPost(out, bodyStr, oauth, auth);
                return wantKeepAlive;
            }

            if (("GET".equals(method) || "POST".equals(method)) && path.startsWith("/webhook/")) {
                handleWebhookTrigger(out, method, path, queryStr, headers, bodyStr);
                return wantKeepAlive;
            }

            if ("GET".equals(method) && "/health".equals(path)) {
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("service", "a11y-mcp");
                try {
                    android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
                    if (pi != null) {
                        res.put("version_name", pi.versionName != null ? pi.versionName : "");
                        res.put("version_code", android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P
                                ? pi.getLongVersionCode() : pi.versionCode);
                    }
                } catch (Throwable ignored) {
                }
                res.put("accessibility_enabled", McpAccessibilityService.isRunning());
                McpNotificationListenerService.ListenerState nState = McpNotificationListenerService.getListenerState(ctx);
                res.put("notification_listener_enabled", nState == McpNotificationListenerService.ListenerState.CONNECTED);
                res.put("notification_listener_state", nState.value);
                res.put("notification_listener_granted", McpNotificationListenerService.isGranted(ctx));
                res.put("notification_listener_connected", McpNotificationListenerService.isRunning());
                res.put("shizuku_available", ShizukuBridge.isAvailable());
                res.put("shizuku_permission", ShizukuBridge.hasPermission());
                res.put("effective_display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
                res.put("lite_fallback", !McpToolConfig.isLiteFlavor(ctx) && !ShizukuBridge.hasPermission());
                putToolModeFields(res);
                res.put("virtual_display_id", ShizukuBridge.getVirtualDisplayId());
                res.put("vd_show_window", ShizukuBridge.isVdShowWindow(ctx));
                res.put("vd_window_mode", ShizukuBridge.getVdWindowMode(ctx));
                res.put("vd_backend", ShizukuBridge.getLastVdBackendActive());
                res.put("drift_recoveries", VdDriftWatchdog.getInstance().getRecoveryCount());
                res.put("vd_window_visible", VirtualDisplayOverlay.isWindowVisible());
                res.put("auth_accepting", auth.isAuthAcceptingRequests());
                res.put("auth_mode", auth.getAuthAcceptMode());
                res.put("auth_window_remaining_sec", auth.getAuthWindowSecondsRemaining());
                res.put("paused", serverPaused);
                sendJson(out, 200, res.toString());
                return wantKeepAlive;
            }

            String reqMeta = buildRequestMeta(s, headers, path);

            if ("POST".equals(method) && "/internal/script/call".equals(path)) {
                String remoteHost = s.getInetAddress() != null ? s.getInetAddress().getHostAddress() : "";
                boolean isLoopback = "127.0.0.1".equals(remoteHost) || "::1".equals(remoteHost) || "0:0:0:0:0:0:0:1".equals(remoteHost);
                String tok = headers.get("x-internal-script-token");
                if (!isLoopback || !ScriptRunner.verifyInternalToken(tok)) {
                    sendError(out, 403, "Forbidden internal script RPC");
                    return wantKeepAlive;
                }
                JSONObject req = bodyStr.isEmpty() ? new JSONObject() : new JSONObject(bodyStr);
                String scriptToolName = req.optString("tool", "");
                LocalLlmAgent.AgentListener scriptProg = activeScriptProgressListener;
                if (scriptProg != null && !scriptToolName.isEmpty()) {
                    try {
                        scriptProg.onStep(activeScriptProgressStep.incrementAndGet(), 0, "script: " + scriptToolName);
                    } catch (Throwable ignored) {
                    }
                }
                JSONObject rpcOut = handleInternalScriptCall(scriptToolName, req.optJSONObject("args"));
                sendJson(out, 200, rpcOut.toString());
                return wantKeepAlive;
            }

            if ("POST".equals(method) && "/internal/script/var".equals(path)) {
                String remoteHost = s.getInetAddress() != null ? s.getInetAddress().getHostAddress() : "";
                boolean isLoopback = "127.0.0.1".equals(remoteHost) || "::1".equals(remoteHost) || "0:0:0:0:0:0:0:1".equals(remoteHost);
                String tok = headers.get("x-internal-script-token");
                if (!isLoopback || !ScriptRunner.verifyInternalToken(tok)) {
                    sendError(out, 403, "Forbidden internal script RPC");
                    return wantKeepAlive;
                }
                JSONObject req = bodyStr.isEmpty() ? new JSONObject() : new JSONObject(bodyStr);
                String op = req.optString("op", "").trim().toLowerCase(Locale.US);
                String key = req.optString("key", "");
                JSONObject varOut = new JSONObject();
                if ("get".equals(op)) {
                    ScriptVarStore.LookupResult lr = ScriptVarStore.lookupVar(ctx, key);
                    varOut.put("ok", true);
                    varOut.put("found", lr.found);
                    if (lr.found) {
                        varOut.put("value", lr.value == null ? JSONObject.NULL : lr.value);
                    }
                } else if ("set".equals(op)) {
                    boolean saved = ScriptVarStore.setVar(ctx, key, req.isNull("value") ? null : req.opt("value"));
                    varOut.put("ok", saved);
                } else if ("del".equals(op)) {
                    boolean deleted = ScriptVarStore.delVar(ctx, key);
                    varOut.put("ok", deleted);
                } else if ("keys".equals(op)) {
                    JSONArray kArr = new JSONArray();
                    for (String k : ScriptVarStore.listKeys(ctx, req.optString("query", ""))) {
                        kArr.put(k);
                    }
                    varOut.put("ok", true);
                    varOut.put("keys", kArr);
                } else {
                    varOut.put("ok", false);
                    varOut.put("error", "unknown_op");
                }
                sendJson(out, 200, varOut.toString());
                return wantKeepAlive;
            }

            if ("POST".equals(method) && "/auth/pair".equals(path)) {
                if (!auth.isAuthAcceptingRequests()) {
                    log("403 AUTH DISABLED /auth/pair | " + reqMeta);
                    sendError(out, 403, "Authentication/pairing is currently disabled in A11yMCP app");
                    return wantKeepAlive;
                }
                if (auth.isOtpLocked()) {
                    int rem = auth.getOtpLockoutSecondsRemaining();
                    log("429 AUTH LOCKED /auth/pair (" + rem + "s) | " + reqMeta);
                    sendError(out, 429, "Too many failed OTP attempts. Retry after " + rem + "s");
                    return wantKeepAlive;
                }
                JSONObject req = bodyStr.isEmpty() ? new JSONObject() : new JSONObject(bodyStr);
                String otp = req.optString("otp", "");
                String ua = headers.get("user-agent");
                String clientName = req.optString("client_name", "");
                String rawLabel = !clientName.isEmpty() ? clientName
                        : (ua != null && !ua.isEmpty() ? ua : String.valueOf(s.getInetAddress().getHostAddress()));
                String label = OtpAuthManager.formatFriendlyClientName(rawLabel);
                String token = auth.exchangeOtpForToken(otp, label);
                if (token == null) {
                    if (auth.isOtpLocked()) {
                        int rem = auth.getOtpLockoutSecondsRemaining();
                        log("429 AUTH LOCKED /auth/pair (" + rem + "s) | " + reqMeta);
                        sendError(out, 429, "Too many failed OTP attempts. Locked for " + rem + "s");
                        return wantKeepAlive;
                    }
                    log("AUTH FAIL /auth/pair client=" + label + " | " + reqMeta);
                    sendError(out, 401, "Invalid or expired OTP");
                    return wantKeepAlive;
                }
                log("AUTH OK /auth/pair client=" + label + " (sessions=" + auth.getActiveSessionCount() + ") | " + reqMeta);
                JSONObject res = new JSONObject();
                res.put("token", token);
                res.put("token_type", "Bearer");
                res.put("expires_in", auth.isSessionUnlimited() ? 0 : 86400);
                res.put("unlimited", auth.isSessionUnlimited());
                sendJson(out, 200, res.toString());
                return wantKeepAlive;
            }

            boolean isKnownProtectedPath = "/mcp".equals(path) || path.startsWith("/api/");
            String extIp = extractExternalClientIp(s, headers);
            if (isIpTemporarilyBlocked(extIp)) {
                recordScannerDrop(path, extIp, "429");
                CLIENT_KEEP_ALIVE.set(false);
                sendEmptyStatus(out, 429, "Too Many Requests");
                return false;
            }
            if (!isKnownProtectedPath) {
                recordIpAbuseFailure(extIp);
                recordScannerDrop(path, extIp, "404");
                CLIENT_KEEP_ALIVE.set(false);
                sendEmptyStatus(out, 404, "Not Found");
                return false;
            }

            AuthContext authCtx = resolveAuthContext(headers);
            if (authCtx == null) {
                recordIpAbuseFailure(extIp);
                String xOtp = headers.get("x-otp");
                if (xOtp != null && !xOtp.trim().isEmpty()) {
                    if (!auth.isAuthAcceptingRequests()) {
                        log("403 " + method + " " + path + " (auth disabled) | " + reqMeta);
                        sendError(out, 403, "Authentication/pairing is currently disabled in A11yMCP app");
                        return wantKeepAlive;
                    }
                    if (auth.isOtpLocked()) {
                        int rem = auth.getOtpLockoutSecondsRemaining();
                        log("429 " + method + " " + path + " (OTP locked " + rem + "s) | " + reqMeta);
                        sendError(out, 429, "Too many failed OTP attempts. Retry after " + rem + "s");
                        return wantKeepAlive;
                    }
                }
                log("401 " + method + " " + path + " | " + reqMeta);
                CLIENT_KEEP_ALIVE.set(false);
                sendUnauthorized(out, headers);
                return false;
            }

            if ("GET".equals(method) && "/mcp".equals(path)) {
                handleMcpSseGet(s, out, headers, reqMeta, authCtx);
                return false;
            }
            if ("DELETE".equals(method) && "/mcp".equals(path)) {
                String sid = headers.get("mcp-session-id");
                String owner = authCtx != null ? authCtx.clientId : "";
                boolean deleted = sessionManager.deleteSession(sid, owner);
                log("MCP DELETE /mcp " + (deleted ? "204" : "404") + clientTag(authCtx) + " | " + reqMeta);
                if (deleted) {
                    sendJson(out, 204, "");
                } else {
                    sendError(out, 404, "Unknown or expired Mcp-Session-Id");
                }
                return wantKeepAlive;
            }
            if ("POST".equals(method) && "/mcp".equals(path)) {
                if (serverPaused) {
                    log("503 SERVER_PAUSED /mcp" + clientTag(authCtx) + " | " + reqMeta);
                    sendJson(out, 503, "{\"error_code\":\"server_paused\",\"error\":\"Server is paused by user\"}");
                    return wantKeepAlive;
                }
                boolean gatewayMode = isGatewayModeQuery(queryStr) || McpToolConfig.isGatewayModeEnabled(ctx);
                boolean keepAliveAfterMcp = handleMcp(s, out, headers, bodyStr, reqMeta, authCtx, gatewayMode);
                return wantKeepAlive && keepAliveAfterMcp;
            }
            long restStart = System.currentTimeMillis();
            handleRest(out, method, path, bodyStr, authCtx);
            long restMs = System.currentTimeMillis() - restStart;
            log("REST " + method + " " + path + " (" + restMs + "ms)" + clientTag(authCtx) + " | " + reqMeta);
            return wantKeepAlive;
    }

    private void handleWebhookTrigger(
            OutputStream out,
            String method,
            String path,
            String queryStr,
            Map<String, String> headers,
            String bodyStr) throws Exception {
        String triggerId = path.substring("/webhook/".length()).trim();
        int slash = triggerId.indexOf('/');
        if (slash >= 0) triggerId = triggerId.substring(0, slash);
        if (triggerId.isEmpty()) {
            sendError(out, 404, "Missing trigger ID");
            return;
        }
        NotificationTriggerStore.Trigger tr = NotificationTriggerStore.getById(ctx, triggerId);
        if (tr == null || !NotificationTriggerStore.TYPE_WEBHOOK.equals(tr.getEffectiveType())) {
            sendError(out, 404, "Webhook trigger not found: " + triggerId);
            return;
        }
        String authMode = null;
        AuthContext authCtx = resolveAuthContext(headers);
        if (authCtx != null && authCtx.scopes != null && authCtx.scopes.contains(McpScopeConfig.SCOPE_CONTROL)) {
            authMode = authCtx.isOAuth ? "oauth" : "bearer";
        } else {
            String expectedSecret = tr.getConfig().optString("webhook_secret", "").trim();
            String provided = headers.get("x-webhook-secret");
            if ((provided == null || provided.trim().isEmpty()) && queryStr != null && !queryStr.isEmpty()) {
                for (String kv : queryStr.split("&")) {
                    int eq = kv.indexOf('=');
                    if (eq > 0 && "token".equals(kv.substring(0, eq))) {
                        try {
                            provided = java.net.URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
                        } catch (Exception ignored) {
                            provided = kv.substring(eq + 1);
                        }
                        break;
                    }
                }
            }
            if (!expectedSecret.isEmpty() && provided != null && !provided.trim().isEmpty()) {
                byte[] a = expectedSecret.getBytes(StandardCharsets.UTF_8);
                byte[] b = provided.trim().getBytes(StandardCharsets.UTF_8);
                if (java.security.MessageDigest.isEqual(a, b)) {
                    authMode = "secret";
                }
            }
        }
        if (authMode == null) {
            sendError(out, 401, "Unauthorized webhook call: provide X-Webhook-Secret, ?token=, or Bearer/OAuth token");
            return;
        }
        if (isPaused()) {
            sendError(out, 423, "Remote control is paused");
            return;
        }
        JSONObject ev = new JSONObject();
        ev.put("method", method);
        ev.put("query", queryStr != null ? queryStr : "");
        ev.put("auth_mode", authMode);
        if (bodyStr != null && !bodyStr.trim().isEmpty()) {
            try {
                ev.put("body", new JSONObject(bodyStr));
            } catch (Exception ignored) {
                ev.put("body_raw", bodyStr);
            }
        }
        boolean fired = NotificationTriggerStore.fireById(ctx, tr.id, ev, false);
        log("WEBHOOK " + tr.id + " (" + authMode + ") -> " + (fired ? "FIRED" : "SKIPPED"));
        JSONObject res = new JSONObject();
        res.put("ok", true);
        res.put("fired", fired);
        res.put("trigger_id", tr.id);
        res.put("automation_id", tr.automationId);
        if (!fired) {
            res.put("reason", tr.enabled ? "guard_blocked" : "trigger_disabled");
        }
        sendJson(out, 200, res.toString());
    }

    private AuthContext resolveAuthContext(Map<String, String> headers) {
        String authHeader = headers.get("authorization");
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = authHeader.substring(7).trim();
            OAuthManager.TokenRecord oauthRec = oauth.validateAccessToken(token);
            if (oauthRec != null) {
                return new AuthContext("oauth:" + oauthRec.tokenId, oauthRec.clientName, oauthRec.scopes, true, token);
            }
            OtpAuthManager.SessionInfo session = auth.validateBearerToken(token);
            if (session != null) {
                Set<String> full = new HashSet<>(Arrays.asList(
                        McpScopeConfig.SCOPE_READ, McpScopeConfig.SCOPE_CONTROL));
                return new AuthContext("otp:" + session.getMaskedToken(), session.clientLabel, full, false, token);
            }
        }
        String otpHeader = headers.get("x-otp");
        if (otpHeader != null && !otpHeader.trim().isEmpty() && auth.verifyOtp(otpHeader.trim())) {
            Set<String> full = new HashSet<>(Arrays.asList(
                    McpScopeConfig.SCOPE_READ, McpScopeConfig.SCOPE_CONTROL));
            return new AuthContext("xotp", "X-OTP Client", full, false);
        }
        return null;
    }

    private void sendUnauthorized(OutputStream out, Map<String, String> headers) throws Exception {
        String origin = OAuthHttpHelper.getOrigin(headers, port);
        JSONObject err = new JSONObject();
        err.put("error", "Unauthorized: provide Bearer token or X-OTP");
        byte[] bytes = err.toString().getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 401 Unauthorized\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "WWW-Authenticate: Bearer resource_metadata=\"" + origin + "/.well-known/oauth-protected-resource\"\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Headers: Authorization, Content-Type, X-OTP, X-Webhook-Secret\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private void sendEmptyStatus(OutputStream out, int code, String reason) throws Exception {
        String hdr = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static boolean isLocalOrProxyIp(String ip) {
        if (ip == null || ip.isEmpty()) return true;
        String lower = ip.toLowerCase(Locale.US);
        if ("127.0.0.1".equals(lower) || "::1".equals(lower) || "0:0:0:0:0:0:0:1".equals(lower)) return true;
        if (lower.startsWith("fd7a:") || lower.startsWith("fe80:") || lower.startsWith("100.64.")
                || lower.startsWith("192.168.") || lower.startsWith("10.")) return true;
        return false;
    }

    private static String extractExternalClientIp(Socket sock, Map<String, String> headers) {
        String xff = headers != null ? headers.get("x-forwarded-for") : null;
        if (xff != null && !xff.trim().isEmpty()) {
            String[] parts = xff.split(",");
            for (String p : parts) {
                String candidate = p.trim();
                if (!candidate.isEmpty() && !isLocalOrProxyIp(candidate)) {
                    return candidate;
                }
            }
        }
        String xri = headers != null ? headers.get("x-real-ip") : null;
        if (xri != null && !xri.trim().isEmpty() && !isLocalOrProxyIp(xri.trim())) {
            return xri.trim();
        }
        String sockIp = (sock != null && sock.getInetAddress() != null)
                ? sock.getInetAddress().getHostAddress() : "";
        return isLocalOrProxyIp(sockIp) ? "" : sockIp;
    }

    private boolean isIpTemporarilyBlocked(String ip) {
        if (ip == null || ip.isEmpty()) return false;
        long now = System.currentTimeMillis();
        synchronized (scannerLock) {
            long[] st = ipFailWindows.get(ip);
            if (st == null) return false;
            if (st[2] > now) return true;
            if (now - st[0] > ABUSE_WINDOW_MS && st[2] <= now) {
                ipFailWindows.remove(ip);
            }
            return false;
        }
    }

    private void recordIpAbuseFailure(String ip) {
        if (ip == null || ip.isEmpty()) return;
        long now = System.currentTimeMillis();
        synchronized (scannerLock) {
            if (ipFailWindows.size() > 256) {
                ipFailWindows.entrySet().removeIf(e -> now - e.getValue()[0] > ABUSE_WINDOW_MS && e.getValue()[2] <= now);
            }
            long[] st = ipFailWindows.get(ip);
            if (st == null || now - st[0] > ABUSE_WINDOW_MS) {
                st = new long[]{now, 1L, 0L};
                ipFailWindows.put(ip, st);
            } else {
                st[1]++;
                if (st[1] >= ABUSE_MAX_FAILS && st[2] <= now) {
                    st[2] = now + ABUSE_BAN_MS;
                }
            }
        }
    }

    private void recordScannerDrop(String path, String extIp, String code) {
        long now = System.currentTimeMillis();
        String summaryToLog = null;
        synchronized (scannerLock) {
            scannerSuppressedCount++;
            scannerLastPath = path != null ? path : "";
            scannerLastIp = (extIp != null && !extIp.isEmpty()) ? extIp : "proxy";
            if (now - scannerLastLogMs >= SCANNER_LOG_INTERVAL_MS) {
                summaryToLog = "SCAN " + code + " blocked=" + scannerSuppressedCount
                        + " last=" + scannerLastPath + " ip=" + scannerLastIp;
                scannerSuppressedCount = 0;
                scannerLastLogMs = now;
            }
        }
        if (summaryToLog != null) {
            log(summaryToLog);
        }
    }

    private static String clientTag(AuthContext authCtx) {
        if (authCtx == null || authCtx.clientName == null || authCtx.clientName.trim().isEmpty()) {
            return "";
        }
        return " [" + OtpAuthManager.formatFriendlyClientName(authCtx.clientName) + "]";
    }

    private static boolean isGatewayModeQuery(String queryStr) {
        if (queryStr == null || queryStr.isEmpty()) return false;
        for (String pair : queryStr.split("&")) {
            if ("mode=gateway".equalsIgnoreCase(pair.trim()) || "gateway=1".equalsIgnoreCase(pair.trim()) || "gateway=true".equalsIgnoreCase(pair.trim())) {
                return true;
            }
        }
        return false;
    }

    private void handleMcpSseGet(
            Socket s,
            OutputStream out,
            Map<String, String> headers,
            String reqMeta,
            AuthContext authCtx) throws Exception {
        String accept = headers.get("accept");
        if (accept == null || !accept.toLowerCase(Locale.US).contains("text/event-stream")) {
            CLIENT_KEEP_ALIVE.set(false);
            sendError(out, 405, "GET /mcp requires Accept: text/event-stream");
            return;
        }
        String sid = headers.get("mcp-session-id");
        String owner = authCtx != null ? authCtx.clientId : "";
        McpSessionManager.Session session;
        if (sid != null && !sid.trim().isEmpty()) {
            session = sessionManager.getSession(sid, owner);
            if (session == null) {
                CLIENT_KEEP_ALIVE.set(false);
                sendError(out, 404, "Unknown or expired Mcp-Session-Id. Please re-initialize.");
                return;
            }
        } else {
            session = sessionManager.createSession(owner);
        }
        if (!sessionManager.tryAcquireGlobalSseSlot()) {
            CLIENT_KEEP_ALIVE.set(false);
            sendError(out, 503, "Too many active MCP SSE streams");
            return;
        }

        McpSessionManager.Subscriber sub = session.attachGetSubscriber();
        String lastEventId = headers.get("last-event-id");
        log("MCP GET /mcp SSE opened (sid=" + session.sessionId.substring(0, 8)
                + (lastEventId != null && !lastEventId.isEmpty() ? ", Last-Event-ID=" + lastEventId : "")
                + ")" + clientTag(authCtx) + " | " + reqMeta);
        try {
            s.setSoTimeout(0);
            CLIENT_KEEP_ALIVE.set(false);
            McpSessionManager.writeSseHeaders(out, session.sessionId);
            out.write(": connected\nretry: 3000\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();

            if (lastEventId != null && !lastEventId.trim().isEmpty()) {
                List<McpSessionManager.SseEvent> missed = session.replayAfter(lastEventId);
                for (McpSessionManager.SseEvent ev : missed) {
                    McpSessionManager.writeSseEvent(out, ev);
                }
            }

            while (running && !session.isClosed() && !sub.isClosed() && !s.isClosed()) {
                McpSessionManager.SseEvent ev = sub.poll(25_000L);
                if (!running || session.isClosed() || sub.isClosed()) break;
                if (ev != null) {
                    McpSessionManager.writeSseEvent(out, ev);
                } else {
                    McpSessionManager.writeSseComment(out, "keepalive");
                }
            }
        } catch (IOException ignored) {
            // Client disconnected cleanly
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            session.detachGetSubscriber(sub);
            sessionManager.releaseGlobalSseSlot();
            log("MCP GET /mcp SSE closed (sid=" + session.sessionId.substring(0, 8) + ")");
        }
    }

    private static boolean shouldStreamPostTool(String toolName, JSONObject args, JSONObject params, Map<String, String> headers) {
        String accept = headers != null ? headers.get("accept") : null;
        if (accept == null || !accept.toLowerCase(Locale.US).contains("text/event-stream")) {
            return false;
        }
        if ("a11y_local_llm".equals(toolName)
                && "agent".equalsIgnoreCase(args != null ? args.optString("action", "") : "")) {
            return true;
        }
        JSONObject meta = params != null ? params.optJSONObject("_meta") : null;
        boolean hasProgressToken = meta != null && meta.has("progressToken") && !meta.isNull("progressToken");
        if (!hasProgressToken) return false;
        return "a11y_local_llm".equals(toolName)
                || "a11y_handover".equals(toolName)
                || "a11y_guide_user".equals(toolName)
                || "a11y_script_run".equals(toolName)
                || "a11y_automation_run".equals(toolName)
                || "a11y_batch".equals(toolName);
    }

    private boolean handleMcp(
            Socket s,
            OutputStream out,
            Map<String, String> headers,
            String bodyStr,
            String reqMeta,
            AuthContext authCtx,
            boolean gatewayMode) throws Exception {
        JSONObject req = new JSONObject(bodyStr);
        Object id = req.opt("id");
        String rpcMethod = req.optString("method", "");
        JSONObject params = req.optJSONObject("params");
        if (params == null) params = new JSONObject();

        String reqSessionId = headers != null ? headers.get("mcp-session-id") : null;
        String authOwner = authCtx != null ? authCtx.clientId : "";
        McpSessionManager.Session activeSession = null;
        if (!"initialize".equals(rpcMethod) && reqSessionId != null && !reqSessionId.trim().isEmpty()) {
            activeSession = sessionManager.getSession(reqSessionId, authOwner);
            if (activeSession == null) {
                sendError(out, 404, "Unknown or expired Mcp-Session-Id. Please re-initialize.");
                return true;
            }
            RESPONSE_MCP_SESSION_ID.set(activeSession.sessionId);
        }

        if ("notifications/initialized".equals(rpcMethod) || (rpcMethod.startsWith("notifications/") && id == null)) {
            log("MCP " + rpcMethod + clientTag(authCtx) + " | " + reqMeta);
            sendJson(out, 202, "");
            return true;
        }

        JSONObject result = new JSONObject();
        if ("initialize".equals(rpcMethod)) {
            JSONObject clientInfo = params.optJSONObject("clientInfo");
            String mcpClientName = clientInfo != null ? clientInfo.optString("name", "").trim() : "";
            if (!mcpClientName.isEmpty() && authCtx != null) {
                if (authCtx.isOAuth && authCtx.clientId.startsWith("oauth:")) {
                    oauth.updateTokenClientName(authCtx.clientId.substring(6), mcpClientName, true);
                } else if (authCtx.rawToken != null) {
                    auth.updateClientLabel(authCtx.rawToken, mcpClientName, true);
                }
            }
            String clientProto = params.optString("protocolVersion", "").trim();
            String negotiatedProto = "2024-11-05".equals(clientProto) ? "2024-11-05" : "2025-03-26";
            McpSessionManager.Session newSession = sessionManager.createSession(authOwner);
            RESPONSE_MCP_SESSION_ID.set(newSession.sessionId);
            log("MCP initialize (" + negotiatedProto + ", sid=" + newSession.sessionId.substring(0, 8) + ")"
                    + (!mcpClientName.isEmpty() ? " [" + mcpClientName + "]" : clientTag(authCtx)) + " | " + reqMeta);
            result.put("protocolVersion", negotiatedProto);
            JSONObject serverInfo = new JSONObject();
            serverInfo.put("name", "android-a11y-mcp");
            serverInfo.put("version", "1.0.0");
            result.put("serverInfo", serverInfo);
            JSONObject caps = new JSONObject();
            JSONObject toolsCap = new JSONObject();
            toolsCap.put("listChanged", true);
            caps.put("tools", toolsCap);
            caps.put("resources", new JSONObject());
            result.put("capabilities", caps);
        } else if ("resources/list".equals(rpcMethod)) {
            JSONArray rList = new JSONArray();
            JSONObject r = new JSONObject();
            r.put("uri", "a11ymcp://script-api");
            r.put("name", "A11yMCP goja Script API");
            r.put("mimeType", "application/json");
            r.put("description", "Built-in globals (call, sleep, log, getVar, setVar, delVar, nowMs, env) and examples.");
            rList.put(r);
            result.put("resources", rList);
        } else if ("resources/read".equals(rpcMethod)) {
            String uri = params.optString("uri", "");
            if (!"a11ymcp://script-api".equals(uri)) {
                JSONObject errResp = new JSONObject();
                errResp.put("jsonrpc", "2.0");
                errResp.put("id", id != null ? id : JSONObject.NULL);
                JSONObject err = new JSONObject();
                err.put("code", -32602);
                err.put("message", "Unknown resource URI: " + uri);
                errResp.put("error", err);
                sendJson(out, 200, errResp.toString());
                return true;
            }
            JSONArray contents = new JSONArray();
            JSONObject item = new JSONObject();
            item.put("uri", uri);
            item.put("mimeType", "application/json");
            item.put("text", ScriptRunner.getScriptApiSpec(ctx).toString());
            contents.put(item);
            result.put("contents", contents);
        } else if ("tools/list".equals(rpcMethod)) {
            log("MCP tools/list" + (gatewayMode ? " [gateway]" : "") + clientTag(authCtx) + " | " + reqMeta);
            result.put("tools", gatewayMode ? buildGatewayToolsSchema(authCtx) : buildMcpToolsSchema(authCtx));
        } else if ("tools/call".equals(rpcMethod)) {
            String toolName = params.optString("name", "");
            JSONObject args = params.optJSONObject("arguments");
            if (args == null) args = new JSONObject();
            String summary = summarizeToolArgs(args);
            long t0 = System.currentTimeMillis();
            boolean streamSse = !serverPaused
                    && McpToolConfig.isToolEnabled(ctx, toolName)
                    && McpScopeConfig.hasScope(authCtx.scopes, toolName)
                    && shouldStreamPostTool(toolName, args, params, headers);

            if (streamSse) {
                final McpSessionManager.Session sseSession = activeSession != null
                        ? activeSession
                        : sessionManager.createSession(authOwner);
                final Object sseWriteLock = new Object();
                final java.util.concurrent.atomic.AtomicBoolean sseOpen = new java.util.concurrent.atomic.AtomicBoolean(true);
                JSONObject meta = params.optJSONObject("_meta");
                final Object progressToken = (meta != null && meta.has("progressToken") && !meta.isNull("progressToken"))
                        ? meta.opt("progressToken")
                        : (id != null ? id : "progress");

                CLIENT_KEEP_ALIVE.set(false);
                try {
                    s.setSoTimeout(0);
                } catch (Throwable ignored) {
                }
                McpSessionManager.writeSseHeaders(out, sseSession.sessionId);

                Thread keepaliveThread = new Thread(() -> {
                    while (sseOpen.get() && running && !s.isClosed()) {
                        try {
                            Thread.sleep(15_000L);
                        } catch (InterruptedException ignored) {
                            break;
                        }
                        if (!sseOpen.get()) break;
                        synchronized (sseWriteLock) {
                            if (!sseOpen.get()) break;
                            try {
                                McpSessionManager.writeSseComment(out, "keepalive");
                            } catch (IOException ignored) {
                                sseOpen.set(false);
                                break;
                            }
                        }
                    }
                }, "a11y-mcp-sse-ka");
                keepaliveThread.setDaemon(true);
                keepaliveThread.start();

                LocalLlmAgent.AgentListener progressListener = (step, maxSteps, msg) -> {
                    try {
                        JSONObject notif = new JSONObject();
                        notif.put("jsonrpc", "2.0");
                        notif.put("method", "notifications/progress");
                        JSONObject pObj = new JSONObject();
                        pObj.put("progressToken", progressToken);
                        pObj.put("progress", step);
                        if (maxSteps > 0) {
                            pObj.put("total", maxSteps);
                        }
                        pObj.put("message", msg);
                        notif.put("params", pObj);
                        McpSessionManager.SseEvent ev = sseSession.recordAndDispatch(notif.toString(), false);
                        synchronized (sseWriteLock) {
                            if (sseOpen.get()) {
                                McpSessionManager.writeSseEvent(out, ev);
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                };
                ACTIVE_AGENT_LISTENER.set(progressListener);
                boolean isScriptTool = "a11y_script_run".equals(toolName) || "a11y_automation_run".equals(toolName);
                if (isScriptTool) {
                    activeScriptProgressStep.set(0);
                    activeScriptProgressListener = progressListener;
                }

                try {
                    result = executeToolWithLease(toolName, args, authCtx);
                } finally {
                    if (isScriptTool) {
                        activeScriptProgressListener = null;
                    }
                    ACTIVE_AGENT_LISTENER.remove();
                    sseOpen.set(false);
                    keepaliveThread.interrupt();
                }

                long elapsedMs = System.currentTimeMillis() - t0;
                boolean isErr = result != null && result.optBoolean("isError", false);
                log("MCP " + toolName + " [SSE]" + (summary.isEmpty() ? "" : " " + summary)
                        + (isErr ? " [ERR]" : " [OK]") + " (" + elapsedMs + "ms)" + clientTag(authCtx) + " | " + reqMeta);

                JSONObject okResp = new JSONObject();
                okResp.put("jsonrpc", "2.0");
                okResp.put("id", id != null ? id : JSONObject.NULL);
                okResp.put("result", result);
                McpSessionManager.SseEvent finalEv = sseSession.recordAndDispatch(okResp.toString(), false);
                synchronized (sseWriteLock) {
                    try {
                        McpSessionManager.writeSseEvent(out, finalEv);
                    } catch (IOException ignored) {
                    }
                }
                return false;
            }

            if (serverPaused) {
                result = buildToolError("{\"error_code\":\"paused\",\"message\":\"Server is paused by user.\"}");
            } else if (!McpToolConfig.isToolEnabled(ctx, toolName)) {
                result = buildToolError("Tool '" + toolName + "' is disabled in app settings.");
            } else if (!McpScopeConfig.hasScope(authCtx.scopes, toolName)) {
                result = buildToolError("{\"error_code\":\"insufficient_scope\",\"required_scope\":\""
                        + McpScopeConfig.getRequiredScope(toolName).value + "\",\"tool\":\"" + toolName + "\"}");
            } else {
                if ("a11y_catalog".equals(toolName)) {
                    result = executeGatewayCatalog(args, authCtx);
                } else if ("a11y_read".equals(toolName) || "a11y_action".equals(toolName)) {
                    result = executeGatewayProxy(toolName, args, authCtx);
                } else {
                    result = executeToolWithLease(toolName, args, authCtx);
                }
            }
            long elapsedMs = System.currentTimeMillis() - t0;
            boolean isErr = result != null && result.optBoolean("isError", false);
            log("MCP " + toolName + (summary.isEmpty() ? "" : " " + summary)
                    + (isErr ? " [ERR]" : " [OK]") + " (" + elapsedMs + "ms)" + clientTag(authCtx) + " | " + reqMeta);
        } else {
            log("MCP " + (rpcMethod.isEmpty() ? "(unknown)" : rpcMethod) + " [ERR]" + clientTag(authCtx) + " | " + reqMeta);
            JSONObject errResp = new JSONObject();
            errResp.put("jsonrpc", "2.0");
            errResp.put("id", id != null ? id : JSONObject.NULL);
            JSONObject err = new JSONObject();
            err.put("code", -32601);
            err.put("message", "Method not found: " + rpcMethod);
            errResp.put("error", err);
            sendJson(out, 200, errResp.toString());
            return true;
        }

        JSONObject okResp = new JSONObject();
        okResp.put("jsonrpc", "2.0");
        okResp.put("id", id != null ? id : JSONObject.NULL);
        okResp.put("result", result);
        sendJson(out, 200, okResp.toString());
        return true;
    }

    private JSONObject executeToolWithLease(String toolName, JSONObject args, AuthContext authCtx) throws Exception {
        ScreenLeaseManager.ScreenUse screenUse = ScreenLeaseManager.classifyTool(toolName);
        ScreenLeaseManager.LeaseResult lease = leaseManager.acquire(
                authCtx.clientId, authCtx.clientName, toolName, screenUse);
        if (!lease.granted) {
            JSONObject busy = new JSONObject();
            busy.put("error_code", "busy");
            busy.put("reason", lease.reason);
            busy.put("retry_after_ms", lease.retryAfterMs);
            busy.put("holder", lease.holderClientName);
            busy.put("holder_tool", lease.holderTool);
            return buildToolError(busy.toString());
        }
        try {
            if (screenUse != ScreenLeaseManager.ScreenUse.NONE) {
                resetScreenOffTimeout();
            }
            return executeTool(toolName, args, authCtx);
        } finally {
            if (screenUse != ScreenLeaseManager.ScreenUse.NONE) {
                leaseManager.finishExecution(authCtx.clientId);
            }
        }
    }

    private JSONArray buildGatewayToolsSchema(AuthContext authCtx) throws Exception {
        JSONArray tools = new JSONArray();
        JSONObject catProps = new JSONObject();
        catProps.put("query", propDef("string", "Optional keyword to filter available tools by name or description"));
        catProps.put("tool", propDef("string", "Optional exact tool name to inspect its full JSON inputSchema"));
        tools.put(toolDef("a11y_catalog", "Discover available A11yMCP tools and inspect full parameter schemas (gateway mode).", catProps));

        JSONObject readProps = new JSONObject();
        readProps.put("tool", propDef("string", "Exact name of a read-only A11yMCP tool (e.g. a11y_dump, a11y_screenshot, a11y_list_apps)"));
        readProps.put("arguments", propDef("object", "Arguments object for the target read tool"));
        tools.put(toolDef("a11y_read", "Invoke any read-only A11yMCP tool by name through the gateway.", readProps));

        if (authCtx == null || McpScopeConfig.hasScope(authCtx.scopes, "a11y_action")) {
            JSONObject actProps = new JSONObject();
            actProps.put("tool", propDef("string", "Exact name of any A11yMCP tool (e.g. a11y_launch_app, a11y_click_node, a11y_batch)"));
            actProps.put("arguments", propDef("object", "Arguments object for the target tool"));
            tools.put(toolDef("a11y_action", "Invoke any A11yMCP control or read tool by name through the gateway.", actProps));
        }
        return tools;
    }

    private JSONObject executeGatewayCatalog(JSONObject args, AuthContext authCtx) throws Exception {
        String exactTool = args != null ? args.optString("tool", "").trim() : "";
        String query = args != null ? args.optString("query", "").trim().toLowerCase(java.util.Locale.ROOT) : "";
        JSONArray all = buildMcpToolsSchema(authCtx);
        JSONObject out = new JSONObject();
        if (!exactTool.isEmpty()) {
            for (int i = 0; i < all.length(); i++) {
                JSONObject t = all.getJSONObject(i);
                if (exactTool.equals(t.optString("name", ""))) {
                    out.put("ok", true);
                    out.put("scope", McpScopeConfig.getRequiredScope(exactTool).value);
                    out.put("tool", t);
                    JSONObject res = new JSONObject();
                    JSONArray c = new JSONArray();
                    c.put(textContent(out.toString()));
                    res.put("content", c);
                    res.put("isError", false);
                    return res;
                }
            }
            return buildToolError(new JSONObject().put("error_code", "tool_not_found").put("tool", exactTool).toString());
        }
        JSONArray items = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            JSONObject t = all.getJSONObject(i);
            String name = t.optString("name", "");
            String desc = t.optString("description", "");
            if (!query.isEmpty()
                    && !name.toLowerCase(java.util.Locale.ROOT).contains(query)
                    && !desc.toLowerCase(java.util.Locale.ROOT).contains(query)) {
                continue;
            }
            JSONObject row = new JSONObject();
            row.put("name", name);
            row.put("scope", McpScopeConfig.getRequiredScope(name).value);
            row.put("description", desc);
            items.put(row);
        }
        out.put("ok", true);
        out.put("count", items.length());
        out.put("tools", items);
        JSONObject res = new JSONObject();
        JSONArray c = new JSONArray();
        c.put(textContent(out.toString()));
        res.put("content", c);
        res.put("isError", false);
        return res;
    }

    private JSONObject executeGatewayProxy(String gatewayTool, JSONObject args, AuthContext authCtx) throws Exception {
        String target = args != null ? args.optString("tool", "").trim() : "";
        if (target.isEmpty()) {
            return buildToolError(new JSONObject().put("error_code", "missing_tool").put("error", "Specify target tool name in arguments.tool").toString());
        }
        if ("a11y_catalog".equals(target) || "a11y_read".equals(target) || "a11y_action".equals(target)) {
            return buildToolError(new JSONObject().put("error_code", "recursive_gateway_call").put("error", "Cannot nest gateway tools.").toString());
        }
        if ("a11y_read".equals(gatewayTool) && McpScopeConfig.getRequiredScope(target) != McpScopeConfig.Scope.READ) {
            return buildToolError(new JSONObject().put("error_code", "read_only_gateway").put("error", "Tool '" + target + "' requires control scope; use a11y_action instead.").toString());
        }
        if (!McpToolConfig.isToolEnabled(ctx, target)) {
            return buildToolError("Tool '" + target + "' is disabled in app settings.");
        }
        if (!McpScopeConfig.hasScope(authCtx.scopes, target)) {
            return buildToolError(new JSONObject()
                    .put("error_code", "insufficient_scope")
                    .put("required_scope", McpScopeConfig.getRequiredScope(target).value)
                    .put("tool", target).toString());
        }
        JSONObject innerArgs = args.optJSONObject("arguments");
        if (innerArgs == null) innerArgs = new JSONObject();
        return executeToolWithLease(target, innerArgs, authCtx);
    }

    private JSONArray buildMcpToolsSchema(AuthContext authCtx) throws Exception {
        JSONArray tools = new JSONArray();
        JSONObject dumpProps = new JSONObject();
        dumpProps.put("format", propDef("string", "Output format: json (default) | compact"));
        dumpProps.put("diff", propDef("boolean", "Return line-level screen diff when possible (default false; implies compact)"));
        dumpProps.put("full", propDef("boolean", "Force full tree even if diff=true"));
        dumpProps.put("interactive_only", propDef("boolean", "Compact mode only: return only clickable/editable/scrollable/checkable controls to minimize tokens (default false)"));
        dumpProps.put("package_name", propDef("string", "Optional package filter (exact/substring, or 'foreground'/'app') to serialize only the target app tree and skip systemui/Edge panel overlays for faster parsing"));
        dumpProps.put("exclude_systemui", propDef("boolean", "When true, omit systemui and Samsung Edge panel overlay windows even without package_name (default false)"));
        dumpProps.put("max_nodes", propDef("integer", "Optional max nodes/lines to return (0 = unlimited). Truncates large screens with truncated=true and total_nodes."));
        tools.put(toolDef("a11y_dump", "Dump visible Android accessibility UI hierarchy as JSON or compact diff.", dumpProps));

        JSONObject tapProps = new JSONObject();
        tapProps.put("x", propDef("number", "X pixel coordinate"));
        tapProps.put("y", propDef("number", "Y pixel coordinate"));
        addCoordAndReturnProps(tapProps);
        tools.put(toolDef("a11y_tap", "Tap screen at (x, y). Pass screenshot_id to prevent tapping after screen changes.", tapProps));

        JSONObject dtProps = new JSONObject();
        dtProps.put("x", propDef("number", "X pixel coordinate"));
        dtProps.put("y", propDef("number", "Y pixel coordinate"));
        dtProps.put("interval_ms", propDef("integer", "Gap between taps in ms (default 80)"));
        addCoordAndReturnProps(dtProps);
        tools.put(toolDef("a11y_double_tap", "Rapidly double-tap screen at (x, y).", dtProps));

        JSONObject tsProps = new JSONObject();
        tsProps.put("x", propDef("number", "X pixel coordinate"));
        tsProps.put("y", propDef("number", "Y pixel coordinate"));
        tsProps.put("count", propDef("integer", "Number of taps to perform (1-100, default 3)"));
        tsProps.put("interval_ms", propDef("integer", "Gap between taps in ms (0-2000, default 80)"));
        tools.put(toolDef("a11y_multi_tap", "Rapidly tap the same (x, y) coordinate multiple times in sequence.", tsProps));

        JSONObject seqProps = new JSONObject();
        JSONObject stepItemProps = new JSONObject();
        stepItemProps.put("x", propDef("number", "X pixel coordinate"));
        stepItemProps.put("y", propDef("number", "Y pixel coordinate"));
        stepItemProps.put("wait_ms", propDef("integer", "Wait time in ms after this tap before next step (0-10000, default 150)"));
        JSONObject stepItemSchema = new JSONObject();
        stepItemSchema.put("type", "object");
        stepItemSchema.put("properties", stepItemProps);
        JSONObject stepsArrProp = new JSONObject();
        stepsArrProp.put("type", "array");
        stepsArrProp.put("description", "Ordered list of {x, y, wait_ms?} tap steps (max 100)");
        stepsArrProp.put("items", stepItemSchema);
        seqProps.put("steps", stepsArrProp);
        tools.put(toolDef("a11y_tap_sequence", "Tap multiple (x, y) coordinates sequentially with optional per-step wait_ms.", seqProps));

        JSONObject lpProps = new JSONObject();
        lpProps.put("x", propDef("number", "X pixel coordinate"));
        lpProps.put("y", propDef("number", "Y pixel coordinate"));
        lpProps.put("duration_ms", propDef("integer", "Long press duration in ms (default 700)"));
        addCoordAndReturnProps(lpProps);
        tools.put(toolDef("a11y_long_press", "Long press screen at (x, y).", lpProps));

        JSONObject swipeProps = new JSONObject();
        swipeProps.put("x1", propDef("number", "Start X"));
        swipeProps.put("y1", propDef("number", "Start Y"));
        swipeProps.put("x2", propDef("number", "End X"));
        swipeProps.put("y2", propDef("number", "End Y"));
        swipeProps.put("duration_ms", propDef("integer", "Swipe duration in ms (default 300)"));
        addCoordAndReturnProps(swipeProps);
        tools.put(toolDef("a11y_swipe", "Swipe from (x1,y1) to (x2,y2).", swipeProps));

        JSONObject pinchProps = new JSONObject();
        pinchProps.put("cx", propDef("number", "Center X coordinate"));
        pinchProps.put("cy", propDef("number", "Center Y coordinate"));
        pinchProps.put("scale", propDef("number", "Scale factor (>1.0 zoom in, <1.0 zoom out, default 1.5)"));
        pinchProps.put("distance_px", propDef("number", "Base half-span distance in pixels (default 260)"));
        pinchProps.put("duration_ms", propDef("integer", "Gesture duration in ms (default 350)"));
        addCoordAndReturnProps(pinchProps);
        tools.put(toolDef("a11y_pinch_zoom", "Perform a 2-finger pinch zoom in/out gesture.", pinchProps));

        JSONObject clickProps = new JSONObject();
        clickProps.put("node_id", propDef("integer", "Stable generation node_id from a11y_dump"));
        clickProps.put("stable_key", propDef("string", "Deterministic 8-hex stable node key (@xxxxxxxx from a11y_dump/ui_diff) that survives screen refreshes"));
        clickProps.put("text", propDef("string", "Substring match on node text"));
        clickProps.put("desc", propDef("string", "Substring match on contentDescription"));
        clickProps.put("resource_id", propDef("string", "Exact or suffix match on viewIdResourceName"));
        clickProps.put("wait_ms", propDef("integer", "Optional event-driven wait timeout in ms if node is not yet visible (0-15000, default 0)"));
        clickProps.put("fallback_tap", propDef("boolean", "Fall back to coordinate tap on node center if ACTION_CLICK fails (default true)"));
        clickProps.put("match_index", propDef("integer", "0-based match index when multiple nodes match text/desc/resource_id (default 0)"));
        clickProps.put("return_clipboard", propDef("boolean", "When true, read and return the clipboard text right after clicking (e.g. 'Copy' buttons) to skip a separate a11y_clipboard_get round-trip (default false)"));
        clickProps.put("wait_loading", propDef("boolean", "When true, wait up to 1.5s for any visible android.widget.ProgressBar to clear before returning ui_diff (default false)"));
        addIncludeDiffProp(clickProps);
        tools.put(toolDef("a11y_click_node", "Find and click matching UI node by node_id or text/desc/resource_id.", clickProps));

        JSONObject textProps = new JSONObject();
        textProps.put("node_id", propDef("integer", "Optional target node_id from a11y_dump"));
        textProps.put("stable_key", propDef("string", "Optional deterministic 8-hex stable node key (@xxxxxxxx) that survives screen refreshes"));
        textProps.put("text", propDef("string", "Text to input via ACTION_SET_TEXT"));
        textProps.put("resource_id", propDef("string", "Optional target resourceId"));
        textProps.put("submit", propDef("boolean", "Press IME Enter/Search after setting text (default false)"));
        textProps.put("ime_fallback", propDef("boolean", "Android 13+: fall back to AccessibilityService InputMethod when no EditText node is found"));
        textProps.put("append", propDef("boolean", "Append to existing text instead of replacing (ime_fallback mode, default false)"));
        textProps.put("wait_ms", propDef("integer", "Optional event-driven wait timeout in ms if target EditText is not yet ready (0-15000, default 0)"));
        textProps.put("then_click_text", propDef("string", "Optional. Immediately click a button/node matching this text right after set_text with zero intermediate wait (1-action form input+click)"));
        textProps.put("then_click_desc", propDef("string", "Optional. Immediately click a node matching this contentDescription right after set_text"));
        textProps.put("then_click_resource_id", propDef("string", "Optional. Immediately click a node matching this resourceId right after set_text"));
        textProps.put("then_click_node_id", propDef("integer", "Optional. Immediately click this node_id right after set_text"));
        textProps.put("then_click_stable_key", propDef("string", "Optional. Immediately click the node matching this stable_key (@xxxxxxxx) right after set_text"));
        textProps.put("then_click_index", propDef("integer", "Optional 0-based match index for then_click_text/desc/resource_id (default 0)"));
        textProps.put("then_click_wait_ms", propDef("integer", "Optional event-driven wait timeout in ms if the follow-up click button appears/enables after input (0-10000, default 0)"));
        textProps.put("fallback_tap", propDef("boolean", "Fall back to coordinate tap on node center if then_click ACTION_CLICK fails (default true)"));
        addIncludeDiffProp(textProps);
        tools.put(toolDef("a11y_set_text", "Set text on focused or matching EditText (or custom Compose/WebView via ime_fallback), optionally submitting or immediately clicking a follow-up button in one action.", textProps));

        JSONObject keyProps = new JSONObject();
        keyProps.put("action", propDef("string", "back | home | recents | notifications | quick_settings | lock_screen | enter | search | tab | del"));
        addIncludeDiffProp(keyProps);
        tools.put(toolDef("a11y_global_action", "Perform global Android navigation, lock_screen, or keyboard key (enter/search/tab/del) action.", keyProps));

        JSONObject waitProps = new JSONObject();
        waitProps.put("stable_key", propDef("string", "Optional deterministic 8-hex stable node key (@xxxxxxxx) to wait for"));
        waitProps.put("text", propDef("string", "Substring match on node text"));
        waitProps.put("desc", propDef("string", "Substring match on contentDescription"));
        waitProps.put("resource_id", propDef("string", "Exact or suffix match on viewIdResourceName"));
        waitProps.put("timeout_ms", propDef("integer", "Max wait time in ms (default 5000, max 30000)"));
        waitProps.put("interval_ms", propDef("integer", "Polling interval in ms (default 300)"));
        tools.put(toolDef("a11y_wait_for_node", "Wait until a matching UI node appears on the active display.", waitProps));

        JSONObject scrollProps = new JSONObject();
        scrollProps.put("text", propDef("string", "Substring match on node text"));
        scrollProps.put("desc", propDef("string", "Substring match on contentDescription"));
        scrollProps.put("resource_id", propDef("string", "Exact or suffix match on viewIdResourceName"));
        scrollProps.put("direction", propDef("string", "down | up | left | right (default down)"));
        scrollProps.put("max_scrolls", propDef("integer", "Max scroll attempts (default 6, max 20)"));
        addIncludeDiffProp(scrollProps);
        tools.put(toolDef("a11y_scroll_to", "Scroll until a matching UI node becomes visible.", scrollProps));

        JSONObject scrollOnceProps = new JSONObject();
        scrollOnceProps.put("direction", propDef("string", "Scroll direction: down (default, ACTION_SCROLL_FORWARD) | up (ACTION_SCROLL_BACKWARD) | left | right"));
        scrollOnceProps.put("resource_id", propDef("string", "Optional scrollable container resourceId suffix"));
        scrollOnceProps.put("node_id", propDef("integer", "Optional scrollable container node_id"));
        scrollOnceProps.put("stable_key", propDef("string", "Optional scrollable container stable_key (@xxxxxxxx)"));
        addIncludeDiffProp(scrollOnceProps);
        tools.put(toolDef("a11y_scroll", "Perform 1 fast Accessibility ACTION_SCROLL_FORWARD/BACKWARD on a scrollable container without swipe gestures (safe for bottom-sheet WebViews).", scrollOnceProps));

        tools.put(toolDef("a11y_clipboard_get", "Read current Android clipboard text.", new JSONObject()));

        JSONObject clipSetProps = new JSONObject();
        clipSetProps.put("text", propDef("string", "Text to copy into Android clipboard"));
        tools.put(toolDef("a11y_clipboard_set", "Set Android clipboard text.", clipSetProps));

        JSONObject listAppsProps = new JSONObject();
        listAppsProps.put("query", propDef("string", "Optional case-insensitive filter on app label or package name"));
        listAppsProps.put("include_system", propDef("boolean", "Include system apps (default false)"));
        listAppsProps.put("limit", propDef("integer", "Max results (default 100)"));
        tools.put(toolDef("a11y_list_apps", "List or search installed launchable Android apps (label and package_name).", listAppsProps));

        JSONObject openUrlProps = new JSONObject();
        openUrlProps.put("url", propDef("string", "URL or deep link URI (e.g. https://..., naverpay://..., tel:...)"));
        openUrlProps.put("package_name", propDef("string", "Optional target package name to handle the URI"));
        openUrlProps.put("wait_package", propDef("string", "Optional target package name to wait for after redirect"));
        openUrlProps.put("timeout_ms", propDef("integer", "Wait timeout in ms when wait_package is set (default 3000, max 10000)"));
        openUrlProps.put("async", propDef("boolean", "When true, return immediately after dispatching the URL/deep-link intent without blocking on wait_package or trailing ui_diff; follow up with a11y_wait_for_node (default false)."));
        openUrlProps.put("wait_settled", propDef("boolean", "When true (default) and async=false, wait up to 1.5s for splash/gateway activities to settle before returning."));
        openUrlProps.put("wait_loading", propDef("boolean", "When true and async=false, wait up to 1.5s for any visible ProgressBar to clear (default false)."));
        addIncludeDiffProp(openUrlProps);
        tools.put(toolDef("a11y_open_url", "Open a URL or deep link on the display mode and window visibility (ON/pill/bubble/OFF) configured in the app UI.", openUrlProps));

        JSONObject webviewProps = new JSONObject();
        webviewProps.put("action", propDef("string", "Action: open (load URL & return DOM text/links), text (re-read current page), click (click by selector or text), eval (run JS), show_popup (open interactive popup browser), close (destroy WebView). Default: open."));
        webviewProps.put("url", propDef("string", "Target http(s) URL (for action=open or show_popup)"));
        webviewProps.put("selector", propDef("string", "CSS selector to click (for action=click)"));
        webviewProps.put("text", propDef("string", "Visible button/link text substring to click (for action=click)"));
        webviewProps.put("script", propDef("string", "JavaScript snippet to evaluate (for action=eval)"));
        webviewProps.put("max_chars", propDef("integer", "Max extracted body text chars (default 8000, max 30000)"));
        webviewProps.put("wait_ms", propDef("integer", "Optional settle delay ms after page finish or click (default 500)"));
        webviewProps.put("timeout_ms", propDef("integer", "Max page load timeout ms (default 10000, max 20000)"));
        tools.put(toolDef("a11y_webview", "Fast built-in background WebView DOM browser for non-login web reading, JS evaluation, and DOM clicking without Chrome cold-start overhead.", webviewProps));

        JSONObject inspectDlProps = new JSONObject();
        inspectDlProps.put("package_name", propDef("string", "Optional package name (defaults to current foreground app)"));
        inspectDlProps.put("include_schemes", propDef("boolean", "Include registered manifest deep-link schemes/authorities (default true)"));
        inspectDlProps.put("include_recent_starts", propDef("boolean", "Include recent ActivityTaskManager START u0 intents (default true)"));
        tools.put(toolDef("a11y_inspect_deeplinks", "Extract active activity Intent/deep-link URIs, registered app schemes, and recent START intents.", inspectDlProps));

        JSONObject launchProps = new JSONObject();
        launchProps.put("package_name", propDef("string", "Target Android package name (e.g. com.ehyundai.greenfood)"));
        launchProps.put("activity", propDef("string", "Optional explicit activity class name"));
        launchProps.put("timeout_ms", propDef("integer", "Optional max wait ms for target package to appear (default 3000, max 10000)"));
        launchProps.put("async", propDef("boolean", "When true, return immediately after dispatching the launch intent without blocking on package arrival or trailing ui_diff; follow up with a11y_wait_for_node (default false)."));
        launchProps.put("wait_settled", propDef("boolean", "When true (default) and async=false, wait up to 1.5s for splash/gateway activities to pass before returning."));
        launchProps.put("wait_loading", propDef("boolean", "When true and async=false, wait up to 1.5s for any visible ProgressBar to clear (default false)."));
        addIncludeDiffProp(launchProps);
        launchProps.put("user_id", propDef("integer", "Optional Android user/profile ID for dual/work apps (e.g. 95 for Samsung Dual Messenger, 10 for Work Profile; requires Shizuku/WADB)"));
        launchProps.put("display_id", propDef("integer", "Optional target display ID (0 for main display, or an active virtual display ID from a11y_virtual_display_list / a11y_virtual_display_create)."));
        tools.put(toolDef("a11y_launch_app", "Launch an Android app by package name on the display mode and window visibility (ON/pill/bubble/OFF) configured in the app UI.", launchProps));

        JSONObject vdVisProps = new JSONObject();
        vdVisProps.put("visible", propDef("boolean", "true to show the Virtual Display PiP window, false to minimize to pill/bubble while keeping apps running. Omit to follow the app UI setting."));
        tools.put(toolDef("a11y_virtual_display_visibility", "Show or hide the Virtual Display PiP window only when explicitly requested by the user; do not override the app UI window setting automatically (Full only).", vdVisProps));

        JSONObject vdCreateProps = new JSONObject();
        vdCreateProps.put("label", propDef("string", "Optional short label for this virtual display session (e.g. work, shopping)."));
        vdCreateProps.put("package_name", propDef("string", "Optional app package name to launch onto the newly created virtual display immediately."));
        vdCreateProps.put("width", propDef("integer", "Optional display width in pixels (360-2560, default: device native width, or 1920 in desktop_mode)."));
        vdCreateProps.put("height", propDef("integer", "Optional display height in pixels (640-3840, default: device native height, or 1080 in desktop_mode)."));
        vdCreateProps.put("dpi", propDef("integer", "Optional display density DPI (120-640, default: device native DPI, or 240 in desktop_mode)."));
        vdCreateProps.put("desktop_mode", propDef("boolean", "Optional desktop windowing mode for this virtual display (default false)."));
        tools.put(toolDef("a11y_virtual_display_create", "Create an additional independent headless Virtual Display session (configurable 2-8 extra in app UI, default 3, up to 9 total including primary) so multiple apps can run in parallel (Full only, requires Shizuku). Pass the returned display_id to UI tools (a11y_dump, a11y_click_node, a11y_screenshot, etc.) to target that display.", vdCreateProps));

        tools.put(toolDef("a11y_virtual_display_list", "List all active Virtual Display sessions (primary and extra headless displays) with display_id, label, package, and dimensions (Full only, requires Shizuku).", new JSONObject()));

        JSONObject vdCloseProps = new JSONObject();
        vdCloseProps.put("display_id", propDef("integer", "Optional specific virtual display ID to close. Omit to close the primary virtual display."));
        vdCloseProps.put("close_all", propDef("boolean", "When true, close the primary virtual display and all extra virtual displays (default false)."));
        tools.put(toolDef("a11y_virtual_display_close", "Close and destroy a Virtual Display session (primary by default, a specific display_id, or all with close_all=true) (Full only).", vdCloseProps));

        JSONObject setDispProps = new JSONObject();
        setDispProps.put("mode", propDef("string", "Launch display mode: virtual, desktop, or main (omit to query current mode)"));
        setDispProps.put("close_vd", propDef("boolean", "When switching to main, close any active Virtual Display (default true)"));
        tools.put(toolDef("a11y_set_display_mode", "Get or switch the app launch display mode (virtual, desktop, or main / Display 0) (Full only).", setDispProps));

        JSONObject setToolModeProps = new JSONObject();
        setToolModeProps.put("mode", propDef("string", "Target MCP tool mode: default (or full), fast (phone-use 21 tools on Main Display), or gateway (3-tool gateway). Omit to query current tool mode."));
        setToolModeProps.put("switch_to_main", propDef("boolean", "When mode=fast on Full build with virtual/desktop display active, also switch display mode to main (Display 0) so fast mode takes effect immediately (default false)."));
        tools.put(toolDef("a11y_set_tool_mode", "Get or switch the active MCP tool exposure mode (full/lite default, fast phone-use subset, or 3-tool gateway). Available in Fast Mode and Gateway so clients can exit or switch modes.", setToolModeProps));

        JSONObject returnToProps = new JSONObject();
        returnToProps.put("tab", propDef("string", "Optional target tab: current (default) | home | connect | tailscale | sessions | automation | schedules | logs | settings | version"));
        tools.put(toolDef("a11y_return_to", "Bring A11yMCP to the foreground and optionally navigate to a specific tab.", returnToProps));

        JSONObject notiProps = new JSONObject();
        notiProps.put("package_name", propDef("string", "Optional package name filter"));
        notiProps.put("limit", propDef("integer", "Max notifications to return (default 50)"));
        tools.put(toolDef("a11y_get_notifications", "Read active Android status-bar notifications and their available actions.", notiProps));

        JSONObject waitNotiProps = new JSONObject();
        waitNotiProps.put("package_name", propDef("string", "Optional package name filter"));
        waitNotiProps.put("text", propDef("string", "Optional case-insensitive substring match against title/text/big_text"));
        waitNotiProps.put("title", propDef("string", "Optional case-insensitive substring match against notification title"));
        waitNotiProps.put("timeout_ms", propDef("integer", "Wait timeout in ms (500-300000, default 10000)"));
        waitNotiProps.put("include_existing", propDef("boolean", "Check currently active notifications first (default true)"));
        tools.put(toolDef("a11y_wait_for_notification", "Wait until a status-bar notification matching package/title/text arrives or timeout expires.", waitNotiProps));

        JSONObject notiActProps = new JSONObject();
        notiActProps.put("key", propDef("string", "Notification key from a11y_get_notifications"));
        notiActProps.put("action_index", propDef("integer", "Action index (default 0, or -1 to auto-pick RemoteInput action)"));
        notiActProps.put("action_title", propDef("string", "Optional substring match on action button title"));
        notiActProps.put("reply_text", propDef("string", "Optional inline reply text for RemoteInput actions"));
        tools.put(toolDef("a11y_notification_action", "Invoke a notification action button or send an inline reply without opening the app.", notiActProps));

        JSONObject notiClickProps = new JSONObject();
        notiClickProps.put("key", propDef("string", "Notification key from a11y_wait_for_notification or a11y_get_notifications"));
        notiClickProps.put("dismiss", propDef("boolean", "Also dismiss the notification if clearable (default false)"));
        tools.put(toolDef("a11y_notification_click", "Click/open the notification body (contentIntent) directly in <1ms.", notiClickProps));

        tools.put(toolDef("a11y_notification_trigger_list", "List notification-driven automation triggers.", new JSONObject()));

        JSONObject nTrigSaveProps = new JSONObject();
        nTrigSaveProps.put("id", propDef("string", "Optional trigger ID to update"));
        nTrigSaveProps.put("name", propDef("string", "Optional trigger label"));
        nTrigSaveProps.put("automation_id", propDef("string", "Target automation routine ID to run when notification matches"));
        nTrigSaveProps.put("package_name", propDef("string", "Optional package name filter (e.g. com.kakao.talk)"));
        nTrigSaveProps.put("title", propDef("string", "Optional case-insensitive title substring filter"));
        nTrigSaveProps.put("text", propDef("string", "Optional case-insensitive text/title/big_text substring filter"));
        nTrigSaveProps.put("one_shot", propDef("boolean", "Auto-disable after firing once (default false)"));
        nTrigSaveProps.put("enabled", propDef("boolean", "Enable or disable trigger (default true)"));
        tools.put(toolDef("a11y_notification_trigger_save", "Create or update a notification trigger that runs a routine only when a matching notification arrives (no lock/lease held while waiting).", nTrigSaveProps));

        JSONObject nTrigDelProps = new JSONObject();
        nTrigDelProps.put("id", propDef("string", "Trigger ID to delete"));
        tools.put(toolDef("a11y_notification_trigger_delete", "Delete a notification trigger by ID.", nTrigDelProps));

        JSONObject trigListProps = new JSONObject();
        trigListProps.put("trigger_type", propDef("string", "Optional filter by trigger_type (notification, app_foreground, screen, power, battery, wifi, bluetooth, webhook, broadcast, call, file_watch, quick_tile, location)"));
        tools.put(toolDef("a11y_trigger_list", "List unified event-driven automation triggers across all trigger types.", trigListProps));

        JSONObject trigSaveProps = new JSONObject();
        trigSaveProps.put("id", propDef("string", "Optional trigger ID to update"));
        trigSaveProps.put("name", propDef("string", "Trigger display name"));
        trigSaveProps.put("description", propDef("string", "Optional description"));
        trigSaveProps.put("trigger_type", propDef("string", "Trigger source type: notification, app_foreground, screen, power, battery, wifi, bluetooth, webhook, broadcast, call, file_watch, quick_tile, location"));
        trigSaveProps.put("automation_id", propDef("string", "Target automation routine ID to execute"));
        trigSaveProps.put("package_name", propDef("string", "Notification package filter (when trigger_type=notification)"));
        trigSaveProps.put("title", propDef("string", "Notification title filter (when trigger_type=notification)"));
        trigSaveProps.put("text", propDef("string", "Notification text filter (when trigger_type=notification)"));
        trigSaveProps.put("config", propDef("object", "Type-specific config JSON (e.g. package_name/title/text/use_regex/match_mode[and|or] for notification, package_name/event for app_foreground, screen_event, power_event, battery_op/battery_level, wifi_event/ssid, bt_event/device_name, webhook_secret, broadcast_action, call_event/phone_filter, watch_path/file_pattern, tile_slot, or location_event[enter|exit]/latitude/longitude/radius_m/place_name for location)"));
        trigSaveProps.put("cooldown_sec", propDef("integer", "Minimum seconds between repeated firings (default 0)"));
        trigSaveProps.put("once_per_day", propDef("boolean", "Fire at most once per calendar day (default false)"));
        trigSaveProps.put("active_days", propDef("string", "Comma-separated ISO weekdays 1=Mon..7=Sun (empty = every day)"));
        trigSaveProps.put("time_start", propDef("string", "Active window start HH:mm (empty = always)"));
        trigSaveProps.put("time_end", propDef("string", "Active window end HH:mm (empty = always)"));
        trigSaveProps.put("require_charging", propDef("boolean", "Only fire while device is charging (default false)"));
        trigSaveProps.put("require_wifi_ssid", propDef("string", "Only fire on Wi-Fi (* for any Wi-Fi, or exact SSID)"));
        trigSaveProps.put("one_shot", propDef("boolean", "Auto-disable after firing once (default false)"));
        trigSaveProps.put("enabled", propDef("boolean", "Enable or disable trigger (default true)"));
        trigSaveProps.put("triggers", propDef("array", "Home Assistant-style OR list of triggers [{type, config}]. Any trigger match fires the rule."));
        trigSaveProps.put("condition_mode", propDef("string", "Combinator for conditions[]: and (default, all must pass) | or (any passes)"));
        trigSaveProps.put("conditions", propDef("array", "Home Assistant-style state conditions [{type: time|days|battery|charging|wifi|screen|cooldown|once_per_day, ...}]"));
        tools.put(toolDef("a11y_trigger_save", "Create or update a Home Assistant-style automation trigger rule (multiple OR triggers, AND/OR state conditions, target routine).", trigSaveProps));

        JSONObject trigDelProps = new JSONObject();
        trigDelProps.put("id", propDef("string", "Trigger ID to delete"));
        tools.put(toolDef("a11y_trigger_delete", "Delete an automation trigger by ID.", trigDelProps));

        JSONObject notiCancelProps = new JSONObject();
        notiCancelProps.put("key", propDef("string", "Notification key to dismiss"));
        notiCancelProps.put("all", propDef("boolean", "Set true to dismiss all clearable notifications"));
        tools.put(toolDef("a11y_cancel_notification", "Dismiss a specific notification or all notifications.", notiCancelProps));

        JSONObject toastProps = new JSONObject();
        toastProps.put("text", propDef("string", "Toast message text"));
        toastProps.put("long_duration", propDef("boolean", "Use LENGTH_LONG (default false)"));
        tools.put(toolDef("a11y_toast", "Show a short toast message on the device screen.", toastProps));

        JSONObject rsProps = new JSONObject();
        rsProps.put("title", propDef("string", "Result sheet title"));
        rsProps.put("body", propDef("string", "Scrollable result summary body text"));
        rsProps.put("subtitle", propDef("string", "Optional short subtitle below the title"));
        rsProps.put("copy_text", propDef("string", "Optional text copied when user taps Copy (defaults to body)"));
        rsProps.put("auto_dismiss_ms", propDef("integer", "Optional auto-dismiss duration in ms (0=stay until closed, max 60000)"));
        rsProps.put("dismiss", propDef("boolean", "When true, dismiss any currently visible result sheet"));
        tools.put(toolDef("a11y_result_sheet", "Show a non-blocking bottom result summary sheet over any app with Copy/Close buttons and automatic notification fallback.", rsProps));

        JSONObject hoProps = new JSONObject();
        hoProps.put("reason", propDef("string", "Instruction shown to the user (e.g. 'Please enter the CAPTCHA/security code' or 'Please enter the SMS verification code')"));
        hoProps.put("timeout_sec", propDef("integer", "Max seconds to wait for user completion (default 120, max 300)"));
        addIncludeDiffProp(hoProps);
        tools.put(toolDef("a11y_handover", "Hand over control temporarily to the user for CAPTCHA, OTP, biometric, or login screens via a non-blocking top banner; resumes automatically when the user taps Done.", hoProps));

        JSONObject localNotiProps = new JSONObject();
        localNotiProps.put("title", propDef("string", "Notification title"));
        localNotiProps.put("text", propDef("string", "Notification body text"));
        localNotiProps.put("id", propDef("integer", "Optional fixed notification ID"));
        tools.put(toolDef("a11y_notify", "Post a local status-bar notification on the device.", localNotiProps));

        tools.put(toolDef("a11y_device_status", "Get battery, screen, lock, network, audio, DND, display mode, foreground app status, and compact saved_routines index (id, name, tags) for 1-turn routine reuse.", new JSONObject()));

        JSONObject selfUpdProps = new JSONObject();
        selfUpdProps.put("check_only", propDef("boolean", "If true, only check latest GitHub release and Shizuku readiness without installing (default false)."));
        selfUpdProps.put("force", propDef("boolean", "If true, reinstall even if already on the latest version (default false)."));
        selfUpdProps.put("delay_sec", propDef("integer", "Seconds to wait after returning JSON before running detached pm install -r (1..10, default 2)."));
        tools.put(toolDef("a11y_self_update", "Check or perform a remote-safe unattended self-update of A11yMCP to the latest GitHub Release via Shizuku (verifies APK zip/DEX/signing cert, runs atomic pm install -r, and auto-restores AccessibilityService + McpBridgeService).", selfUpdProps));

        JSONObject volProps = new JSONObject();
        volProps.put("stream", propDef("string", "music | ring | alarm | notification | call (default music)"));
        volProps.put("percent", propDef("integer", "Volume percentage 0..100"));
        volProps.put("level", propDef("integer", "Raw stream volume level (alternative to percent)"));
        volProps.put("ringer_mode", propDef("string", "Optional ringer mode: normal | vibrate | silent"));
        tools.put(toolDef("a11y_set_volume", "Set audio stream volume or ringer mode.", volProps));

        JSONObject brightProps = new JSONObject();
        brightProps.put("percent", propDef("integer", "Manual brightness percentage 0..100"));
        brightProps.put("auto", propDef("boolean", "Enable/disable adaptive brightness"));
        tools.put(toolDef("a11y_set_brightness", "Set screen brightness or adaptive brightness mode.", brightProps));

        JSONObject vibProps = new JSONObject();
        vibProps.put("duration_ms", propDef("integer", "Vibration duration in ms (default 300, max 5000)"));
        tools.put(toolDef("a11y_vibrate", "Vibrate the device.", vibProps));

        JSONObject speakProps = new JSONObject();
        speakProps.put("text", propDef("string", "Text to speak via Android TTS"));
        speakProps.put("lang", propDef("string", "BCP-47 language tag (default ko-KR)"));
        speakProps.put("pitch", propDef("number", "Voice pitch 0.2..2.0 (default 1.0)"));
        speakProps.put("rate", propDef("number", "Speech rate 0.2..3.0 (default 1.0)"));
        speakProps.put("stop", propDef("boolean", "Set true to stop current TTS playback"));
        tools.put(toolDef("a11y_speak", "Speak text aloud using Android Text-to-Speech.", speakProps));

        JSONObject locProps = new JSONObject();
        locProps.put("timeout_ms", propDef("integer", "Max wait for fresh fix in ms (default 5000)"));
        tools.put(toolDef("a11y_get_location", "Get current or last known GPS/network location.", locProps));

        JSONObject calGetProps = new JSONObject();
        calGetProps.put("days_behind", propDef("integer", "Days in the past to include (default 0)"));
        calGetProps.put("days_ahead", propDef("integer", "Days ahead to query (default 7)"));
        calGetProps.put("query", propDef("string", "Optional keyword filter"));
        calGetProps.put("limit", propDef("integer", "Max events (default 50)"));
        tools.put(toolDef("a11y_calendar_events", "Query upcoming or recent Android calendar events.", calGetProps));

        JSONObject calAddProps = new JSONObject();
        calAddProps.put("title", propDef("string", "Event title"));
        calAddProps.put("start_ms", propDef("integer", "Start epoch time in milliseconds"));
        calAddProps.put("end_ms", propDef("integer", "End epoch time in milliseconds (default start + 1h)"));
        calAddProps.put("description", propDef("string", "Optional description"));
        calAddProps.put("location", propDef("string", "Optional location"));
        calAddProps.put("all_day", propDef("boolean", "All-day event flag (default false)"));
        calAddProps.put("timezone", propDef("string", "Optional IANA timezone ID (e.g. Asia/Seoul, UTC; default device timezone)"));
        tools.put(toolDef("a11y_calendar_add", "Create a new event in the device primary calendar.", calAddProps));

        JSONObject calDelProps = new JSONObject();
        calDelProps.put("event_id", propDef("integer", "Calendar event_id from a11y_calendar_events"));
        tools.put(toolDef("a11y_calendar_delete", "Delete a calendar event by event_id.", calDelProps));

        JSONObject calUpdProps = new JSONObject();
        calUpdProps.put("event_id", propDef("integer", "Calendar event_id from a11y_calendar_events"));
        calUpdProps.put("title", propDef("string", "Optional new event title"));
        calUpdProps.put("start_ms", propDef("integer", "Optional new start epoch time in milliseconds"));
        calUpdProps.put("end_ms", propDef("integer", "Optional new end epoch time in milliseconds"));
        calUpdProps.put("description", propDef("string", "Optional new description (empty string to clear)"));
        calUpdProps.put("location", propDef("string", "Optional new location (empty string to clear)"));
        calUpdProps.put("all_day", propDef("boolean", "Optional new all-day flag"));
        calUpdProps.put("timezone", propDef("string", "Optional new IANA timezone ID (e.g. Asia/Seoul, UTC, GMT+09:00)"));
        tools.put(toolDef("a11y_calendar_update", "Update fields of an existing calendar event by event_id.", calUpdProps));

        JSONObject smsProps = new JSONObject();
        smsProps.put("query", propDef("string", "Optional keyword filter on SMS/MMS body, subject, or sender"));
        smsProps.put("address", propDef("string", "Optional sender phone number filter"));
        smsProps.put("limit", propDef("integer", "Max messages (default 20)"));
        smsProps.put("include_mms", propDef("boolean", "Include LMS/MMS messages and attachment metadata (default true)"));
        tools.put(toolDef("a11y_get_sms", "Read recent SMS, LMS, and MMS messages (including attachment part_id metadata).", smsProps));

        JSONObject mmsAttProps = new JSONObject();
        mmsAttProps.put("part_id", propDef("integer", "MMS attachment part_id from a11y_get_sms attachments array"));
        mmsAttProps.put("save_path", propDef("string", "Optional file path to save raw attachment bytes on device"));
        mmsAttProps.put("max_image_dim", propDef("integer", "Max image width/height when returning inline image (default 1280)"));
        tools.put(toolDef("a11y_get_mms_attachment", "Fetch an MMS attachment (image returned as MCP image content, or save any file to disk).", mmsAttProps));

        JSONObject callProps = new JSONObject();
        callProps.put("limit", propDef("integer", "Max call log entries (default 20)"));
        tools.put(toolDef("a11y_get_call_log", "Read recent call log history.", callProps));

        JSONObject forceStopProps = new JSONObject();
        forceStopProps.put("package_name", propDef("string", "Target Android package name to force-stop"));
        tools.put(toolDef("a11y_force_stop_app", "Force-stop a running Android app via Shizuku.", forceStopProps));

        JSONObject wakeProps = new JSONObject();
        wakeProps.put("dismiss_keyguard", propDef("boolean", "Optional: also dismiss a non-secure swipe lock screen after waking (default false)"));
        tools.put(toolDef("a11y_wake_screen", "Wake the device screen if it is turned off, optionally dismissing a non-secure swipe keyguard.", wakeProps));

        JSONObject dlgConfirmProps = new JSONObject();
        dlgConfirmProps.put("title", propDef("string", "Dialog title"));
        dlgConfirmProps.put("message", propDef("string", "Confirmation question to show on device"));
        dlgConfirmProps.put("positive_label", propDef("string", "Confirm button label (default: Confirm)"));
        dlgConfirmProps.put("negative_label", propDef("string", "Cancel button label (default: Cancel)"));
        dlgConfirmProps.put("timeout_ms", propDef("integer", "Max wait in ms (default 60000)"));
        dlgConfirmProps.put("bring_to_front", propDef("boolean", "Bring A11yMCP to front before showing dialog so protected foreground apps cannot hide it (default false)"));
        tools.put(toolDef("a11y_dialog_confirm", "Show an on-screen Yes/No confirmation popup and wait for user approval.", dlgConfirmProps));

        JSONObject dlgInputProps = new JSONObject();
        dlgInputProps.put("title", propDef("string", "Dialog title"));
        dlgInputProps.put("message", propDef("string", "Optional prompt message"));
        dlgInputProps.put("hint", propDef("string", "Input field hint"));
        dlgInputProps.put("default_text", propDef("string", "Initial input text"));
        dlgInputProps.put("input_type", propDef("string", "Input mode: 'text' (single-line, default), 'multiline', 'number', 'decimal', 'phone', 'password', 'pin', 'email', 'url'"));
        dlgInputProps.put("multiline", propDef("boolean", "Shorthand for input_type='multiline' when input_type is omitted"));
        dlgInputProps.put("min_lines", propDef("integer", "Optional min visible lines for multiline mode (auto-grows from 1 line by default)"));
        dlgInputProps.put("max_lines", propDef("integer", "Optional max visible lines for multiline mode (unlimited auto-grow by default)"));
        dlgInputProps.put("timeout_ms", propDef("integer", "Max wait in ms (default 60000)"));
        dlgInputProps.put("bring_to_front", propDef("boolean", "Bring A11yMCP to front before showing dialog (default false)"));
        tools.put(toolDef("a11y_dialog_input", "Show an on-screen text input popup and return the user's input.", dlgInputProps));

        JSONObject dlgChoiceProps = new JSONObject();
        dlgChoiceProps.put("title", propDef("string", "Dialog title"));
        JSONObject itemsSchema = new JSONObject();
        itemsSchema.put("type", "array");
        itemsSchema.put("items", propDef("string", "Choice option"));
        itemsSchema.put("description", "List of options for the user to pick");
        dlgChoiceProps.put("items", itemsSchema);
        dlgChoiceProps.put("timeout_ms", propDef("integer", "Max wait in ms (default 60000)"));
        dlgChoiceProps.put("bring_to_front", propDef("boolean", "Bring A11yMCP to front before showing dialog (default false)"));
        tools.put(toolDef("a11y_dialog_choice", "Show an on-screen option list popup and return the user's selected item.", dlgChoiceProps));

        JSONObject contactProps = new JSONObject();
        contactProps.put("query", propDef("string", "Name or phone number substring filter"));
        contactProps.put("limit", propDef("integer", "Max contacts (default 50)"));
        tools.put(toolDef("a11y_search_contacts", "Search Android contacts by name or phone number.", contactProps));

        JSONObject sendSmsProps = new JSONObject();
        sendSmsProps.put("address", propDef("string", "Recipient phone number (comma-separated for multiple MMS recipients)"));
        sendSmsProps.put("message", propDef("string", "SMS/MMS body text (optional when attachments are provided)"));
        sendSmsProps.put("attachments", propDef("array", "Optional array of file paths or content:// URIs to send as MMS attachments (e.g. [\"/sdcard/Pictures/photo.jpg\"])"));
        sendSmsProps.put("attachment", propDef("string", "Optional single file path alias for attachments"));
        sendSmsProps.put("subject", propDef("string", "Optional MMS subject line (also switches to MMS mode)"));
        sendSmsProps.put("mms", propDef("boolean", "Force MMS mode even without attachments (default false)"));
        sendSmsProps.put("mime_type", propDef("string", "Optional MIME type override for a single attachment"));
        sendSmsProps.put("compress_image", propDef("boolean", "Auto-resize/compress large image attachments to fit carrier MMS limits (default true)"));
        tools.put(toolDef("a11y_send_sms", "Send an SMS or MMS (with file/image attachments) directly.", sendSmsProps));

        JSONObject makeCallProps = new JSONObject();
        makeCallProps.put("number", propDef("string", "Phone number to dial"));
        tools.put(toolDef("a11y_call", "Place a phone call to the given number.", makeCallProps));

        tools.put(toolDef("a11y_end_call", "End the current active phone call (Android 9+).", new JSONObject()));

        JSONObject mediaProps = new JSONObject();
        mediaProps.put("action", propDef("string", "play_pause | play | pause | next | previous | stop"));
        tools.put(toolDef("a11y_media_control", "Control media playback (YouTube, Spotify, Melon, etc.).", mediaProps));

        JSONObject alarmProps = new JSONObject();
        alarmProps.put("hour", propDef("integer", "Hour 0..23"));
        alarmProps.put("minute", propDef("integer", "Minute 0..59"));
        alarmProps.put("message", propDef("string", "Optional alarm label"));
        alarmProps.put("skip_ui", propDef("boolean", "Skip clock UI (default true)"));
        tools.put(toolDef("a11y_set_alarm", "Create a system alarm.", alarmProps));

        JSONObject timerProps = new JSONObject();
        timerProps.put("seconds", propDef("integer", "Timer duration in seconds"));
        timerProps.put("message", propDef("string", "Optional timer label"));
        timerProps.put("skip_ui", propDef("boolean", "Skip clock UI (default true)"));
        tools.put(toolDef("a11y_set_timer", "Start a system countdown timer.", timerProps));

        JSONObject flashProps = new JSONObject();
        flashProps.put("enabled", propDef("boolean", "true to turn flashlight ON, false for OFF"));
        tools.put(toolDef("a11y_flashlight", "Turn the rear camera flashlight (torch) ON or OFF.", flashProps));

        JSONObject connProps = new JSONObject();
        connProps.put("target", propDef("string", "wifi | bluetooth | data | dnd | airplane | nfc"));
        connProps.put("enabled", propDef("boolean", "true to enable, false to disable"));
        tools.put(toolDef("a11y_set_connectivity", "Toggle Wi-Fi, Bluetooth, NFC, mobile data, DND, or airplane mode.", connProps));

        JSONObject btListProps = new JSONObject();
        btListProps.put("connected_only", propDef("boolean", "Return only currently connected devices (default false)"));
        btListProps.put("scan", propDef("boolean", "Also scan nearby unpaired Bluetooth devices (default false)"));
        btListProps.put("scan_ms", propDef("integer", "Discovery scan duration in ms (default 4000, max 10000)"));
        tools.put(toolDef("a11y_bluetooth_devices", "List paired Bluetooth devices, live connection status, and optionally scan nearby devices.", btListProps));

        JSONObject btActProps = new JSONObject();
        btActProps.put("address", propDef("string", "Bluetooth MAC address (e.g. AA:BB:CC:DD:EE:FF)"));
        btActProps.put("action", propDef("string", "pair | unpair | connect | disconnect"));
        tools.put(toolDef("a11y_bluetooth_action", "Pair, unpair, connect, or disconnect a Bluetooth device by MAC address.", btActProps));

        JSONObject rotProps = new JSONObject();
        rotProps.put("mode", propDef("string", "auto | portrait | landscape"));
        tools.put(toolDef("a11y_set_rotation", "Set screen rotation mode (auto, portrait lock, or landscape lock).", rotProps));

        JSONObject fListProps = new JSONObject();
        fListProps.put("path", propDef("string", "Directory path (default /sdcard/Download)"));
        fListProps.put("limit", propDef("integer", "Max entries (default 100)"));
        tools.put(toolDef("a11y_file_list", "List files in a directory on device storage.", fListProps));

        JSONObject fReadProps = new JSONObject();
        fReadProps.put("path", propDef("string", "File path to read"));
        fReadProps.put("max_bytes", propDef("integer", "Max bytes to read (default 32768, max 131072)"));
        tools.put(toolDef("a11y_file_read", "Read UTF-8 text content from a file on device storage.", fReadProps));

        JSONObject fWriteProps = new JSONObject();
        fWriteProps.put("path", propDef("string", "File path to write"));
        fWriteProps.put("content", propDef("string", "UTF-8 text content"));
        fWriteProps.put("append", propDef("boolean", "Append instead of overwrite (default false)"));
        tools.put(toolDef("a11y_file_write", "Write UTF-8 text content to a file on device storage.", fWriteProps));

        JSONObject bcProps = new JSONObject();
        bcProps.put("action", propDef("string", "Broadcast intent action string"));
        bcProps.put("package_name", propDef("string", "Optional target package name"));
        bcProps.put("extras", propDef("object", "Optional key-value extras map"));
        tools.put(toolDef("a11y_send_broadcast", "Send a custom Android broadcast intent (e.g. to trigger Automate/Tasker).", bcProps));

        JSONObject geoProps = new JSONObject();
        geoProps.put("address", propDef("string", "Address string to convert to lat/lon"));
        geoProps.put("latitude", propDef("number", "Latitude for reverse geocoding"));
        geoProps.put("longitude", propDef("number", "Longitude for reverse geocoding"));
        tools.put(toolDef("a11y_geocode", "Convert between human-readable address and GPS coordinates.", geoProps));

        JSONObject wifiProps = new JSONObject();
        wifiProps.put("scan", propDef("boolean", "Also include nearby Wi-Fi scan results (default false)"));
        tools.put(toolDef("a11y_wifi_info", "Get current Wi-Fi SSID, RSSI, IP, link speed, and optional nearby scan.", wifiProps));

        JSONObject wifiConnProps = new JSONObject();
        wifiConnProps.put("action", propDef("string", "connect | list_saved | forget (default list_saved)"));
        wifiConnProps.put("ssid", propDef("string", "Target Wi-Fi SSID (for connect)"));
        wifiConnProps.put("security", propDef("string", "wpa2 | wpa3 | open | owe | wep (default wpa2)"));
        wifiConnProps.put("password", propDef("string", "Wi-Fi passphrase (for secured networks)"));
        wifiConnProps.put("network_id", propDef("integer", "Saved network ID (for forget)"));
        tools.put(toolDef("a11y_wifi_connect", "Connect to a Wi-Fi network, list saved networks, or forget a saved network.", wifiConnProps));

        JSONObject fmProps = new JSONObject();
        fmProps.put("action", propDef("string", "delete | move | copy | mkdir | storage_info"));
        fmProps.put("path", propDef("string", "Target file or directory path"));
        fmProps.put("dest_path", propDef("string", "Destination path for move/copy"));
        tools.put(toolDef("a11y_file_manage", "Delete, move, copy, mkdir, or check device storage space.", fmProps));

        JSONObject sndProps = new JSONObject();
        sndProps.put("type", propDef("string", "notification | ringtone | alarm | file (default notification)"));
        sndProps.put("path", propDef("string", "Audio file path when type=file"));
        sndProps.put("stop", propDef("boolean", "Set true to stop active playback"));
        tools.put(toolDef("a11y_play_sound", "Play system notification/ringtone/alarm sound or an audio file.", sndProps));

        JSONObject timeoutProps = new JSONObject();
        timeoutProps.put("seconds", propDef("integer", "Screen off timeout in seconds (5..3600)"));
        tools.put(toolDef("a11y_set_screen_timeout", "Change Android screen-off timeout duration.", timeoutProps));

        JSONObject psProps = new JSONObject();
        psProps.put("enabled", propDef("boolean", "true to enable power save mode, false to disable"));
        tools.put(toolDef("a11y_power_save", "Enable or disable Android battery saver (power save) mode.", psProps));

        JSONObject addContactProps = new JSONObject();
        addContactProps.put("name", propDef("string", "Contact display name"));
        addContactProps.put("phone", propDef("string", "Mobile phone number"));
        addContactProps.put("email", propDef("string", "Optional email address"));
        addContactProps.put("note", propDef("string", "Optional note"));
        tools.put(toolDef("a11y_add_contact", "Add a new contact to Android contacts.", addContactProps));

        JSONObject updContactProps = new JSONObject();
        updContactProps.put("contact_id", propDef("integer", "contact_id from a11y_search_contacts (optional if raw_contact_id given)"));
        updContactProps.put("raw_contact_id", propDef("integer", "raw_contact_id from a11y_search_contacts or a11y_add_contact"));
        updContactProps.put("name", propDef("string", "Optional new display name"));
        updContactProps.put("phone", propDef("string", "Optional new phone number (empty string to remove)"));
        updContactProps.put("email", propDef("string", "Optional new email address (empty string to remove)"));
        updContactProps.put("note", propDef("string", "Optional new note (empty string to remove)"));
        tools.put(toolDef("a11y_update_contact", "Update an existing Android contact by raw_contact_id or contact_id.", updContactProps));

        JSONObject delContactProps = new JSONObject();
        delContactProps.put("contact_id", propDef("integer", "contact_id from a11y_search_contacts (optional if raw_contact_id given)"));
        delContactProps.put("raw_contact_id", propDef("integer", "raw_contact_id from a11y_search_contacts or a11y_add_contact"));
        tools.put(toolDef("a11y_delete_contact", "Delete an Android contact by raw_contact_id or contact_id.", delContactProps));

        tools.put(toolDef("a11y_sensors", "Read hardware sensors (step counter, light lux, proximity, accelerometer, pressure).", new JSONObject()));

        JSONObject shareProps = new JSONObject();
        shareProps.put("text", propDef("string", "Text or URL to share"));
        shareProps.put("subject", propDef("string", "Optional share subject"));
        shareProps.put("package_name", propDef("string", "Optional target app package name"));
        tools.put(toolDef("a11y_share_text", "Share text or link via Android share sheet or directly to a target app.", shareProps));

        JSONObject usageProps = new JSONObject();
        usageProps.put("hours", propDef("integer", "Lookback window in hours (default 24, max 720)"));
        usageProps.put("limit", propDef("integer", "Max apps to return (default 20)"));
        tools.put(toolDef("a11y_app_usage", "Query recent app foreground usage statistics.", usageProps));

        JSONObject recProps = new JSONObject();
        recProps.put("action", propDef("string", "start | stop | status"));
        recProps.put("path", propDef("string", "Optional output .m4a file path (for start)"));
        recProps.put("max_sec", propDef("integer", "Max recording duration in seconds (default 300)"));
        tools.put(toolDef("a11y_record_audio", "Start, stop, or check status of microphone audio recording.", recProps));

        JSONObject photoProps = new JSONObject();
        photoProps.put("facing", propDef("string", "back | front (default back)"));
        photoProps.put("save_path", propDef("string", "Optional JPEG file path to save the photo"));
        photoProps.put("return_base64", propDef("boolean", "Return JPEG image directly to MCP (default true)"));
        photoProps.put("max_width", propDef("integer", "Max width in pixels for downscaling (default 1280)"));
        tools.put(toolDef("a11y_take_photo", "Capture a photo using the rear or front camera and return JPEG image.", photoProps));

        JSONObject shizukuProps = new JSONObject();
        shizukuProps.put("cmd", propDef("string", "Shell command to run via Shizuku (UID 2000)"));
        tools.put(toolDef("shizuku_exec", "Run a privileged shell command via Shizuku.", shizukuProps));

        JSONObject shizukuCtrlProps = new JSONObject();
        shizukuCtrlProps.put("action", propDef("string", "Control action: start | stop | status (auto-detects installed Shizuku package and exported START/STOP receivers)"));
        shizukuCtrlProps.put("wait_ms", propDef("integer", "Optional max wait in ms for Shizuku state transition (default 5000 for start, 3000 for stop)"));
        shizukuCtrlProps.put("open_app_fallback", propDef("boolean", "Optional: open Shizuku app on Display 0 if installed version lacks START/STOP broadcast receivers (default false)"));
        shizukuCtrlProps.put("auth_token", propDef("string", "Optional Shizuku automation auth token (defaults to token saved in A11yMCP Auth tab)"));
        tools.put(toolDef("a11y_shizuku_control", "Start, stop, or check Shizuku service status with automatic receiver detection (auto-falls back to Lite/Main display while stopped).", shizukuCtrlProps));

        JSONObject ssProps = new JSONObject();
        ssProps.put("grid", propDef("boolean", "Draw coordinate grid and pixel labels on returned image (default false)"));
        ssProps.put("grid_step", propDef("integer", "Grid spacing in pixels (10-200, default 100)"));
        ssProps.put("center_x", propDef("number", "Center X for zoom capture"));
        ssProps.put("center_y", propDef("number", "Center Y for zoom capture"));
        ssProps.put("zoom", propDef("number", "Zoom factor (1.0-16.0) around center_x/center_y"));
        ssProps.put("crop", propDef("object", "Optional {x, y, width, height, coord_space?, screenshot_id?} crop region"));
        ssProps.put("max_width", propDef("integer", "Max output width in pixels (240-1080, default 720 when options used)"));
        ssProps.put("format", propDef("string", "Output format: jpeg | webp | png (default png when no options, jpeg when options used)"));
        ssProps.put("quality", propDef("integer", "Compression quality 30-100 for jpeg/webp (default 75)"));
        ssProps.put("screenshot_id", propDef("string", "Reference screenshot_id when crop/zoom uses coord_space='screenshot'"));
        ssProps.put("coord_space", propDef("string", "Coordinate space for crop/zoom center: screen | screenshot (default screen)"));
        ssProps.put("mask_passwords", propDef("boolean", "Mask visible isPassword() input fields in solid black before returning/saving image (default true)"));
        ssProps.put("save_path", propDef("string", "Optional absolute file path to save full-resolution (cropped) screenshot directly on device with atomic write and MediaStore scan"));
        ssProps.put("return_image", propDef("boolean", "Include base64 image in response (default true; set false with save_path or ocr=true to omit image bytes)"));
        ssProps.put("ocr", propDef("boolean", "Run on-device OCR on the captured (or cropped) image in the same call and include result under ocr (default false)"));
        ssProps.put("ocr_lang", propDef("string", "OCR language when ocr=true (default kor+eng)"));
        tools.put(toolDef("a11y_screenshot", "Take screenshot (Android 11+) with optional grid, crop, zoom, password masking, direct full-res save_path, and screenshot_id tracking.", ssProps));

        JSONObject pxProps = new JSONObject();
        pxProps.put("points", propDef("array", "Batch coordinates [{x, y}, ...] or [[x, y], ...] to sample in a single capture (up to 512 points)"));
        pxProps.put("x", propDef("integer", "Single-point X coordinate in pixels (alternative to points)"));
        pxProps.put("y", propDef("integer", "Single-point Y coordinate in pixels (alternative to points)"));
        pxProps.put("radius", propDef("integer", "Optional neighborhood sampling radius 0..10 (default 0 = 1x1 exact pixel; 1 = 3x3 average + min/max luma)"));
        tools.put(toolDef("a11y_pixel_color", "Fast lightweight pixel color sampler (hex, r/g/b, luma) at one or up to 512 coordinates in a single capture without image encoding.", pxProps));

        JSONObject guideProps = new JSONObject();
        guideProps.put("action", propDef("string", "show (default, wait) | start (non-blocking async show, poll with status) | status (check async guide state) | update (in-place update without blocking) | close (dismiss open guide)"));
        guideProps.put("async", propDef("boolean", "When true (same as action='start'), show overlay and return immediately without blocking; poll completion via action='status' (default false)"));
        guideProps.put("x", propDef("number", "Optional target X pixel coordinate to highlight with click-through pointer (-1 to hide pointer)"));
        guideProps.put("y", propDef("number", "Optional target Y pixel coordinate to highlight with click-through pointer (-1 to hide pointer)"));
        guideProps.put("message", propDef("string", "Instruction message shown to the user (e.g. Complete CAPTCHA and tap Done)"));
        guideProps.put("title", propDef("string", "Optional bold title displayed above the instruction message (joined inline in compact mode)"));
        guideProps.put("pointer_label", propDef("string", "Optional short label pill rendered next to the target pointer at (x, y)"));
        guideProps.put("banner_x", propDef("number", "Optional exact X pixel coordinate for the instruction banner"));
        guideProps.put("banner_y", propDef("number", "Optional exact Y pixel coordinate for the instruction banner"));
        guideProps.put("banner_position", propDef("string", "Banner placement when banner_x/banner_y are omitted: auto | top | bottom | center (default auto)"));
        guideProps.put("compact", propDef("boolean", "Slim single-line mini banner mode to minimize screen coverage (default false)"));
        guideProps.put("watch_gone", propDef("string", "Auto-complete when this text/description disappears from screen (e.g. biometric prompt text)"));
        guideProps.put("watch_text", propDef("string", "Auto-complete when this text/description appears on screen (e.g. completion page text)"));
        guideProps.put("keep_open", propDef("boolean", "Keep overlay attached after completion so the next call updates it in place with zero flicker (default false)"));
        guideProps.put("timeout_sec", propDef("integer", "Max wait seconds for user completion (10-300, default 90)"));
        tools.put(toolDef("a11y_guide_user", "Show/update/close a click-through pointer and draggable (or slim compact) instruction banner with optional screen-change auto-completion (watch_gone/watch_text) and flicker-free in-place updates (keep_open).", guideProps));
        tools.put(toolDef("a11y_release", "Release this client's active screen lease immediately.", new JSONObject()));

        JSONObject batchProps = new JSONObject();
        JSONObject batchStepProps = new JSONObject();
        JSONObject batchToolProp = propDef("string", "Allowed UI/wait/query tool name in batch");
        JSONArray batchToolEnum = new JSONArray();
        List<String> sortedBatchTools = new ArrayList<>(BATCH_ALLOWED_TOOLS);
        java.util.Collections.sort(sortedBatchTools);
        for (String bt : sortedBatchTools) {
            batchToolEnum.put(bt);
        }
        batchToolProp.put("enum", batchToolEnum);
        batchStepProps.put("tool", batchToolProp);
        batchStepProps.put("args", propDef("object", "Arguments for the step tool (e.g. a11y_click_node:{text|desc|resource_id|stable_key|node_id}, a11y_set_text:{text,resource_id?,then_click_text?}, a11y_wait_for_node:{text|desc|resource_id,timeout_ms?}, a11y_scroll:{direction}, a11y_sleep:{ms})"));
        batchStepProps.put("wait_ms", propDef("integer", "Optional delay in ms after this step (0-10000)"));
        batchStepProps.put("optional", propDef("boolean", "If true, ignore failure of this step and continue batch (e.g. dismissing optional popups)"));
        batchStepProps.put("if_text", propDef("string", "Conditional step: run only if a node matching this text exists on screen (otherwise skip cleanly)"));
        batchStepProps.put("if_desc", propDef("string", "Conditional step: run only if a node matching this contentDescription exists"));
        batchStepProps.put("if_resource_id", propDef("string", "Conditional step: run only if a node matching this resourceId exists"));
        batchStepProps.put("if_not_text", propDef("string", "Negated condition: run only if NO node matching this text exists"));
        batchStepProps.put("if_not_desc", propDef("string", "Negated condition: run only if NO node matching this contentDescription exists"));
        batchStepProps.put("if_not_resource_id", propDef("string", "Negated condition: run only if NO node matching this resourceId exists"));
        batchStepProps.put("if_wait_ms", propDef("integer", "Optional short event-driven wait (0-5000ms, default 0) for if_* condition before deciding to skip"));
        JSONObject batchStepSchema = new JSONObject();
        batchStepSchema.put("type", "object");
        batchStepSchema.put("properties", batchStepProps);
        batchStepSchema.put("required", new JSONArray().put("tool"));
        JSONObject batchStepsArr = new JSONObject();
        batchStepsArr.put("type", "array");
        batchStepsArr.put("description", "Ordered list of {tool, args?, wait_ms?, optional?, if_text?, if_not_text?, ...} steps (max 50)");
        batchStepsArr.put("items", batchStepSchema);
        batchProps.put("steps", batchStepsArr);
        batchProps.put("stop_on_error", propDef("boolean", "Stop batch on first step error (default true)"));
        batchProps.put("errors_only", propDef("boolean", "When true (or compact_results=true), results array includes only failed steps plus succeeded_steps/skipped_steps counts (default false)"));
        batchProps.put("return_final_tree", propDef("boolean", "Include compact final UI tree/diff after batch completes (default true)"));
        batchProps.put("diff_wait_ms", propDef("integer", "Optional max wait in ms before capturing final_tree (0-3000, or up to 10000 with diff_wait_until/diff_wait_gone)"));
        batchProps.put("diff_wait_until", propDef("string", "Optional target text/description to wait for before capturing final_tree (returns immediately once present)"));
        batchProps.put("diff_wait_gone", propDef("string", "Optional loading text (e.g. 'Loading…') to wait to disappear before capturing final_tree (returns immediately once gone)"));
        batchProps.put("diff_interactive_only", propDef("boolean", "When true (default), final_tree includes only interactive nodes; set false for all static text nodes"));
        batchProps.put("diff_max_nodes", propDef("integer", "Optional max nodes/changes returned in final_tree (alias max_nodes; 0 = unlimited, e.g. 50-120 for large screens)"));
        tools.put(toolDef("a11y_batch", "Execute up to 50 UI/wait/query steps in a single round-trip with per-step conditional branching (if_text/if_not_text/optional) and conditional final UI tree.", batchProps));

        JSONObject readListProps = new JSONObject();
        readListProps.put("direction", propDef("string", "Scroll direction: down (default) | up"));
        readListProps.put("max_scrolls", propDef("integer", "Maximum scroll steps (0-30, default 10)"));
        readListProps.put("max_items", propDef("integer", "Maximum collected items (1-500, default 100)"));
        readListProps.put("item_res_id", propDef("string", "Optional resourceId suffix filter for list rows"));
        readListProps.put("stop_on_text", propDef("string", "Stop collecting when a row matches this exact text"));
        readListProps.put("stop_regex", propDef("string", "Stop collecting when a row matches this regex"));
        readListProps.put("group_selector", propDef("string", "Optional header resId/text to attach as group field on following rows"));
        tools.put(toolDef("a11y_read_list", "Automatically scroll a list and collect deduplicated merged items in one call.", readListProps));

        tools.put(toolDef("a11y_schedule_list", "List all registered scheduled automation tasks with next/last run times and status.", new JSONObject()));

        JSONObject schedCreateProps = new JSONObject();
        schedCreateProps.put("name", propDef("string", "Task display name"));
        schedCreateProps.put("mode", propDef("string", "batch | webhook | automation | script"));
        schedCreateProps.put("automation_id", propDef("string", "Saved automation routine ID when mode=automation"));
        schedCreateProps.put("script_code", propDef("string", "Inline JS code when mode=script"));
        schedCreateProps.put("schedule_type", propDef("string", "once | daily | weekly | interval_min"));
        schedCreateProps.put("hour", propDef("integer", "Hour 0..23 (for daily/weekly)"));
        schedCreateProps.put("minute", propDef("integer", "Minute 0..59 (for daily/weekly)"));
        JSONObject daysSchema = new JSONObject();
        daysSchema.put("type", "array");
        daysSchema.put("items", propDef("integer", "Day of week (1=Mon..7=Sun)"));
        daysSchema.put("description", "Days of week for weekly schedule (1=Mon..7=Sun)");
        schedCreateProps.put("days_of_week", daysSchema);
        schedCreateProps.put("interval_minutes", propDef("integer", "Repeat interval in minutes (>= 1, for interval_min)"));
        schedCreateProps.put("run_at_ms", propDef("integer", "Epoch millis for once schedule"));
        JSONObject batchStepsSchema = new JSONObject();
        batchStepsSchema.put("type", "array");
        batchStepsSchema.put("description", "Array of 1..20 batch step objects {tool, args} (for mode=batch)");
        schedCreateProps.put("batch_steps", batchStepsSchema);
        schedCreateProps.put("stop_on_error", propDef("boolean", "Stop batch on first error (default true)"));
        schedCreateProps.put("webhook_url", propDef("string", "Optional override Webhook URL (defaults to app Webhook URL)"));
        schedCreateProps.put("webhook_prompt", propDef("string", "Prompt text sent in scheduled_trigger webhook payload"));
        schedCreateProps.put("webhook_payload", propDef("object", "Optional JSON object included in webhook payload"));
        schedCreateProps.put("enabled", propDef("boolean", "Enable task immediately (default true)"));
        tools.put(toolDef("a11y_schedule_create", "Create a new scheduled local batch or AI webhook automation task.", schedCreateProps));

        JSONObject schedUpdateProps = new JSONObject();
        schedUpdateProps.put("id", propDef("string", "Task ID (e.g. sched_a1b2c3d4)"));
        schedUpdateProps.put("name", propDef("string", "Updated task name"));
        schedUpdateProps.put("enabled", propDef("boolean", "Enable or disable task"));
        schedUpdateProps.put("mode", propDef("string", "batch | webhook | automation | script"));
        schedUpdateProps.put("automation_id", propDef("string", "Saved routine ID (for mode=automation)"));
        schedUpdateProps.put("script_code", propDef("string", "Inline goja JS script code (for mode=script)"));
        schedUpdateProps.put("schedule_type", propDef("string", "once | daily | weekly | interval_min"));
        schedUpdateProps.put("hour", propDef("integer", "Hour 0..23"));
        schedUpdateProps.put("minute", propDef("integer", "Minute 0..59"));
        schedUpdateProps.put("days_of_week", daysSchema);
        schedUpdateProps.put("interval_minutes", propDef("integer", "Repeat interval in minutes (>= 1)"));
        schedUpdateProps.put("run_at_ms", propDef("integer", "Epoch millis for once schedule"));
        schedUpdateProps.put("batch_steps", batchStepsSchema);
        schedUpdateProps.put("stop_on_error", propDef("boolean", "Stop batch on first error"));
        schedUpdateProps.put("webhook_url", propDef("string", "Override Webhook URL"));
        schedUpdateProps.put("webhook_prompt", propDef("string", "Webhook prompt"));
        schedUpdateProps.put("webhook_payload", propDef("object", "Webhook payload object"));
        tools.put(toolDef("a11y_schedule_update", "Update an existing scheduled task and reschedule its alarm.", schedUpdateProps));

        JSONObject schedIdProps = new JSONObject();
        schedIdProps.put("id", propDef("string", "Task ID (e.g. sched_a1b2c3d4)"));
        tools.put(toolDef("a11y_schedule_delete", "Delete a scheduled task and cancel its alarm.", schedIdProps));
        tools.put(toolDef("a11y_schedule_run_now", "Run a scheduled task immediately once for testing.", schedIdProps));

        JSONObject wolProps = new JSONObject();
        wolProps.put("mac", propDef("string", "Target MAC address (AA:BB:CC:DD:EE:FF)"));
        wolProps.put("broadcast_ip", propDef("string", "Broadcast IP (default 255.255.255.255)"));
        wolProps.put("port", propDef("integer", "UDP port (default 9)"));
        tools.put(toolDef("a11y_wol", "Send a Wake-on-LAN magic packet over LAN.", wolProps));

        JSONObject pingProps = new JSONObject();
        pingProps.put("host", propDef("string", "Target host or IP"));
        pingProps.put("port", propDef("integer", "Optional TCP port for TCP connect ping"));
        pingProps.put("count", propDef("integer", "Ping count (1-10, default 3)"));
        pingProps.put("timeout_ms", propDef("integer", "Timeout ms (300-10000, default 3000)"));
        tools.put(toolDef("a11y_ping", "Check host reachability and round-trip latency (ICMP or TCP).", pingProps));

        JSONObject httpProps = new JSONObject();
        httpProps.put("url", propDef("string", "http:// or https:// URL"));
        httpProps.put("method", propDef("string", "GET | POST | PUT | PATCH | DELETE | HEAD"));
        JSONObject hdrObj = new JSONObject();
        hdrObj.put("type", "object");
        hdrObj.put("description", "Optional HTTP request headers map");
        httpProps.put("headers", hdrObj);
        httpProps.put("body", propDef("string", "Optional UTF-8 request body"));
        httpProps.put("timeout_ms", propDef("integer", "Timeout ms (500-30000, default 10000)"));
        httpProps.put("max_response_bytes", propDef("integer", "Max response bytes (1024-524288, default 131072)"));
        tools.put(toolDef("a11y_http_request", "Perform HTTP/HTTPS request via the device network (blocks self loopback MCP port).", httpProps));

        JSONObject zipProps = new JSONObject();
        zipProps.put("action", propDef("string", "list | compress | extract"));
        zipProps.put("zip_path", propDef("string", "Target .zip file path"));
        JSONObject srcArr = new JSONObject();
        srcArr.put("type", "array");
        srcArr.put("items", propDef("string", "File or directory path"));
        srcArr.put("description", "Source paths for compress");
        zipProps.put("source_paths", srcArr);
        zipProps.put("dest_dir", propDef("string", "Destination directory for extract"));
        zipProps.put("overwrite", propDef("boolean", "Overwrite existing files (default false)"));
        tools.put(toolDef("a11y_zip", "List, compress, or extract ZIP archives with Zip Slip/Bomb protection.", zipProps));

        JSONObject fileInfoProps = new JSONObject();
        fileInfoProps.put("path", propDef("string", "Target file or directory path"));
        fileInfoProps.put("include_sha256", propDef("boolean", "Compute SHA-256 digest (default false)"));
        fileInfoProps.put("read_base64", propDef("boolean", "Read file as Base64 (max 4MB)"));
        tools.put(toolDef("a11y_file_info", "Get file metadata, SHA-256 hash, or Base64 content (up to 4MB).", fileInfoProps));

        JSONObject appInfoProps = new JSONObject();
        appInfoProps.put("package", propDef("string", "Android package name"));
        appInfoProps.put("include_permissions", propDef("boolean", "Include granted permissions list (default true)"));
        tools.put(toolDef("a11y_app_info", "Inspect installed app version, SDK, timestamps, and granted permissions.", appInfoProps));

        JSONObject logcatProps = new JSONObject();
        logcatProps.put("lines", propDef("integer", "Number of log lines (1-500, default 100)"));
        logcatProps.put("tag", propDef("string", "Optional logcat tag filter"));
        logcatProps.put("level", propDef("string", "V | D | I | W | E | F (default W)"));
        logcatProps.put("query", propDef("string", "Optional case-insensitive substring filter"));
        tools.put(toolDef("a11y_logcat", "Read filtered Android logcat output via Shizuku/WADB.", logcatProps));

        JSONObject qrProps = new JSONObject();
        qrProps.put("text", propDef("string", "Text or URL to encode (max 512 UTF-8 bytes)"));
        qrProps.put("size", propDef("integer", "Output PNG pixel size (128-1024, default 512)"));
        qrProps.put("output_path", propDef("string", "Optional PNG output file path"));
        qrProps.put("return_base64", propDef("boolean", "Return Base64 PNG string (default true)"));
        tools.put(toolDef("a11y_generate_qr", "Generate a QR code PNG image in pure Java (file and/or Base64).", qrProps));

        JSONObject ocrProps = new JSONObject();
        ocrProps.put("path", propDef("string", "Image file path (optional if from_screen=true)"));
        ocrProps.put("from_screen", propDef("boolean", "Capture current screen and run OCR (default false)"));
        ocrProps.put("lang", propDef("string", "OCR language/script: kor (default, Korean+English), eng/latin, jpn, chi, hin/devanagari"));
        ocrProps.put("crop", propDef("object", "Optional {x, y, width, height, coord_space?, screenshot_id?} crop region when from_screen=true"));
        tools.put(toolDef("a11y_ocr", "Run on-device Google ML Kit OCR (5 scripts: Korean/Latin/Japanese/Chinese/Devanagari) and return text with exact screen tap coordinates (lines[].cx, cy) without sending screenshot image tokens.", ocrProps));

        JSONObject llmProps = new JSONObject();
        llmProps.put("action", propDef("string", "generate (default) | agent | status | unload"));
        llmProps.put("prompt", propDef("string", "User prompt or phone-control goal (required for generate/agent)"));
        llmProps.put("system", propDef("string", "Optional system prompt (generate only)"));
        llmProps.put("max_tokens", propDef("integer", "Maximum tokens to generate (16-2048, default 256)"));
        llmProps.put("max_steps", propDef("integer", "Maximum MCP tool-calling steps when action=agent (1-15, default 6)"));
        llmProps.put("temperature", propDef("number", "Sampling temperature (0.0-2.0, default 0.2)"));
        llmProps.put("json", propDef("boolean", "Force compact JSON-only output (default false)"));
        tools.put(toolDef("a11y_local_llm", "Run on-device local GGUF LLM inference or autonomous MCP phone-control agent loop (action=agent) via llama.cpp.", llmProps));

        JSONObject mediaTagsProps = new JSONObject();
        mediaTagsProps.put("path", propDef("string", "Image, audio, or video file path"));
        tools.put(toolDef("a11y_media_tags", "Read EXIF metadata from photos or ID3/codec/duration tags from audio/video files.", mediaTagsProps));

        JSONObject recVidProps = new JSONObject();
        recVidProps.put("action", propDef("string", "start | stop | status"));
        recVidProps.put("camera", propDef("string", "back | front (default back)"));
        recVidProps.put("max_duration_sec", propDef("integer", "Max recording seconds (1-120, default 30)"));
        recVidProps.put("with_audio", propDef("boolean", "Record audio with video (default true)"));
        recVidProps.put("output_path", propDef("string", "Optional .mp4 output path"));
        tools.put(toolDef("a11y_record_video", "Start, stop, or check short video recording via Camera2 + MediaRecorder.", recVidProps));

        JSONObject dlgDtProps = new JSONObject();
        dlgDtProps.put("mode", propDef("string", "date | time | datetime"));
        dlgDtProps.put("title", propDef("string", "Optional dialog title"));
        dlgDtProps.put("initial_date", propDef("string", "Initial date YYYY-MM-DD"));
        dlgDtProps.put("initial_time", propDef("string", "Initial time HH:MM"));
        dlgDtProps.put("timeout_ms", propDef("integer", "Wait timeout ms (default 60000, max 180000)"));
        dlgDtProps.put("bring_to_front", propDef("boolean", "Bring A11yMCP to front before showing dialog (default false)"));
        tools.put(toolDef("a11y_dialog_datetime", "Show a date/time picker popup to the user and return the selected value.", dlgDtProps));

        JSONObject dlgWebProps = new JSONObject();
        dlgWebProps.put("title", propDef("string", "Dialog title (default A11yMCP)"));
        dlgWebProps.put("html", propDef("string", "HTML content to render in WebView"));
        dlgWebProps.put("url", propDef("string", "http:// or https:// URL to load"));
        dlgWebProps.put("wait_close", propDef("boolean", "Wait until user closes the dialog (default false)"));
        dlgWebProps.put("timeout_ms", propDef("integer", "Wait timeout ms when wait_close=true (default 60000)"));
        dlgWebProps.put("bring_to_front", propDef("boolean", "Bring A11yMCP to front before showing dialog so protected foreground apps cannot hide it (default false)"));
        tools.put(toolDef("a11y_dialog_web", "Display an HTML report or web URL in an in-app WebView dialog.", dlgWebProps));

        JSONObject ansCallProps = new JSONObject();
        ansCallProps.put("action", propDef("string", "answer | silence_ringer (default answer)"));
        tools.put(toolDef("a11y_answer_call", "Answer an incoming ringing call or silence the ringer.", ansCallProps));

        tools.put(toolDef("a11y_call_state", "Query current phone call state (IDLE | RINGING | OFFHOOK) and audio mode.", new JSONObject()));

        JSONObject audioRouteProps = new JSONObject();
        audioRouteProps.put("action", propDef("string", "get | set (default get)"));
        audioRouteProps.put("speakerphone", propDef("boolean", "Enable/disable speakerphone when action=set"));
        audioRouteProps.put("mic_mute", propDef("boolean", "Mute/unmute microphone when action=set"));
        tools.put(toolDef("a11y_audio_route", "Inspect connected audio output devices or toggle speakerphone and mic mute.", audioRouteProps));

        JSONObject tetherProps = new JSONObject();
        tetherProps.put("action", propDef("string", "status | on | off (Wi-Fi hotspot only)"));
        tools.put(toolDef("a11y_tethering", "Check or toggle Wi-Fi hotspot state via WifiManager/shell.", tetherProps));

        JSONObject dataUsageProps = new JSONObject();
        dataUsageProps.put("period", propDef("string", "today | month | 7d (default month)"));
        tools.put(toolDef("a11y_data_usage", "Query mobile/Wi-Fi data usage, carrier, network type (5G/LTE), and signal level.", dataUsageProps));

        tools.put(toolDef("a11y_script_api", "Return goja JavaScript runtime API signatures, call() semantics, blocked recursive tools, and examples.", new JSONObject()));

        JSONObject scriptRunProps = new JSONObject();
        scriptRunProps.put("code", propDef("string", "JavaScript code to execute in embedded goja runtime (max 512KB)"));
        scriptRunProps.put("timeout_sec", propDef("integer", "Execution timeout in seconds (0 = unlimited, default 0; or >= 5)"));
        JSONObject scriptVarsObj = new JSONObject();
        scriptVarsObj.put("type", "object");
        scriptVarsObj.put("description", "Optional initial arguments exposed as env.args");
        scriptRunProps.put("vars", scriptVarsObj);
        tools.put(toolDef("a11y_script_run", "Execute JavaScript automation script in embedded goja runtime with call(), sleep(), log(), getVar(), setVar().", scriptRunProps));

        JSONObject autoListProps = new JSONObject();
        autoListProps.put("include_code", propDef("boolean", "Include JS source code in list items (default false)"));
        tools.put(toolDef("a11y_automation_list", "List all saved standalone JS automation routines and their last run status. Check this FIRST before manually automating a recurring task so you can reuse an existing routine in 1 turn via a11y_automation_run.", autoListProps));

        JSONObject aiTracesProps = new JSONObject();
        aiTracesProps.put("trace_id", propDef("string", "Optional specific trace session ID (e.g. trace_a1b2c3d4) to inspect in detail (returns full steps and generated_code by default)."));
        aiTracesProps.put("query", propDef("string", "Optional keyword filter matching package name, client name, title, or step summaries (case-insensitive)."));
        aiTracesProps.put("package_name", propDef("string", "Optional package name filter (substring match, case-insensitive)."));
        aiTracesProps.put("limit", propDef("integer", "Max sessions to return in list mode (1..100, default 20)."));
        aiTracesProps.put("offset", propDef("integer", "Pagination offset in list mode (default 0)."));
        aiTracesProps.put("include_steps", propDef("boolean", "Include full tool steps and sanitized args (default false in list mode, true when trace_id is provided)."));
        aiTracesProps.put("include_code", propDef("boolean", "Include auto-generated goja JS routine code (default false in list mode, true when trace_id is provided)."));
        aiTracesProps.put("suggest_routines", propDef("boolean", "When true, analyze recorded sessions and return repeated action patterns with ready-to-save goja JS code (default false; list mode also includes compact suggested_routines)."));
        aiTracesProps.put("min_repeats", propDef("integer", "Minimum repetitions required to suggest a routine pattern (default 2)."));
        tools.put(toolDef("a11y_ai_traces", "List, search, or inspect recently recorded AI execution traces (up to 100 sessions, with per-step duration_ms/ok and automatic repeated-pattern routine suggestions) and retrieve auto-generated goja JS code for a11y_automation_save.", aiTracesProps));

        JSONObject autoSaveProps = new JSONObject();
        autoSaveProps.put("id", propDef("string", "Optional routine ID to update (omit to create new)"));
        autoSaveProps.put("name", propDef("string", "Routine display name"));
        autoSaveProps.put("description", propDef("string", "Short description of what the routine does"));
        autoSaveProps.put("code", propDef("string", "Validated goja JavaScript code (verify with a11y_script_run first)"));
        autoSaveProps.put("timeout_sec", propDef("integer", "Timeout in seconds (0 = unlimited, default 0; or >= 5)"));
        JSONObject autoTagsArr = new JSONObject();
        autoTagsArr.put("type", "array");
        autoTagsArr.put("items", propDef("string", "Tag name"));
        autoTagsArr.put("description", "Optional tags array");
        autoSaveProps.put("tags", autoTagsArr);
        autoSaveProps.put("display_mode", propDef("string", "Optional per-routine launch display mode: default (app setting), virtual, desktop, main, headless (auto-creates/closes a dedicated headless VD and auto-routes UI/app calls), or headless_desktop (1920x1080 dedicated headless VD)"));
        tools.put(toolDef("a11y_automation_save", "Save or update a reusable JS automation routine so the user can run it standalone without AI.", autoSaveProps));

        JSONObject autoIdProps = new JSONObject();
        autoIdProps.put("id", propDef("string", "Automation routine ID (e.g. auto_9f8e7d6c)"));
        tools.put(toolDef("a11y_automation_delete", "Delete a saved automation routine.", autoIdProps));

        JSONObject autoRunProps = new JSONObject();
        autoRunProps.put("id", propDef("string", "Automation routine ID"));
        JSONObject autoRunArgs = new JSONObject();
        autoRunArgs.put("type", "object");
        autoRunArgs.put("description", "Optional arguments passed as env.args");
        autoRunProps.put("args", autoRunArgs);
        tools.put(toolDef("a11y_automation_run", "Execute a saved automation routine immediately via ScriptRunner.", autoRunProps));

        tools.put(toolDef("a11y_automation_stop", "Immediately interrupt and stop the currently running script or automation routine.", new JSONObject()));

        // Secret vault (AndroidKeyStore AES-256-GCM, zero-plaintext-leak)
        tools.put(toolDef("a11y_vault_list", "List stored secret vault keys and metadata only (label, allowed_packages, require_confirm). Never returns plaintext values.", new JSONObject()));

        JSONObject vaultPromptProps = new JSONObject();
        vaultPromptProps.put("key", propDef("string", "Secret key name matching [A-Za-z0-9._-]{1,64} (e.g. naver_pw, card_pin)"));
        vaultPromptProps.put("label", propDef("string", "Optional human-readable label displayed on the secure input sheet"));
        vaultPromptProps.put("hint", propDef("string", "Optional short helper text shown to the user"));
        vaultPromptProps.put("input_type", propDef("string", "Input mode: 'password' (default), 'pin', or 'text'"));
        vaultPromptProps.put("allowed_packages", propDef("string", "Optional comma-separated Android package names allowed for blind fill (empty = any app)"));
        vaultPromptProps.put("require_confirm", propDef("boolean", "Require interactive user confirmation before blind fill (default false)"));
        vaultPromptProps.put("timeout_sec", propDef("integer", "Seconds to wait for user input on the device (15-300, default 90)"));
        tools.put(toolDef("a11y_vault_prompt", "Show a FLAG_SECURE input sheet on the device so the user can enter or update a secret directly into the local encrypted vault. Never returns the entered value.", vaultPromptProps));

        JSONObject vaultFillProps = new JSONObject();
        vaultFillProps.put("key", propDef("string", "Stored secret key name to decrypt in memory and inject"));
        vaultFillProps.put("node_id", propDef("integer", "Optional target node_id from a11y_dump"));
        vaultFillProps.put("stable_key", propDef("string", "Optional target stable_key (@xxxxxxxx)"));
        vaultFillProps.put("resource_id", propDef("string", "Optional target resourceId"));
        vaultFillProps.put("submit", propDef("boolean", "Press IME Enter/Search after injecting secret (default false)"));
        vaultFillProps.put("ime_fallback", propDef("boolean", "Android 13+: fall back to AccessibilityService InputMethod when no EditText node is found"));
        vaultFillProps.put("append", propDef("boolean", "Append instead of replacing in ime_fallback mode (default false)"));
        vaultFillProps.put("wait_ms", propDef("integer", "Optional event-driven wait timeout in ms if target input is not yet ready (0-15000, default 0)"));
        vaultFillProps.put("then_click_text", propDef("string", "Optional button text to click immediately after filling"));
        vaultFillProps.put("then_click_desc", propDef("string", "Optional contentDescription to click immediately after filling"));
        vaultFillProps.put("then_click_resource_id", propDef("string", "Optional resourceId to click immediately after filling"));
        vaultFillProps.put("then_click_node_id", propDef("integer", "Optional node_id to click immediately after filling"));
        vaultFillProps.put("then_click_stable_key", propDef("string", "Optional stable_key (@xxxxxxxx) to click immediately after filling"));
        vaultFillProps.put("then_click_index", propDef("integer", "Optional 0-based match index for then_click_* (default 0)"));
        vaultFillProps.put("then_click_wait_ms", propDef("integer", "Optional event-driven wait timeout in ms for then_click_* (0-10000, default 0)"));
        vaultFillProps.put("fallback_tap", propDef("boolean", "Fall back to coordinate tap on node center if then_click ACTION_CLICK fails (default true)"));
        vaultFillProps.put("include_diff", propDef("boolean", "Optionally attach ui_diff after fill (default false to avoid exposing non-password fields)"));
        tools.put(toolDef("a11y_vault_fill", "Blind-inject a secret from the local encrypted vault directly into an input field without exposing plaintext to the caller.", vaultFillProps));

        JSONObject vaultDelProps = new JSONObject();
        vaultDelProps.put("key", propDef("string", "Secret key name to delete"));
        tools.put(toolDef("a11y_vault_delete", "Delete a stored secret entry from the local encrypted vault.", vaultDelProps));

        boolean fastSlim = McpToolConfig.isPhoneUseFastModeActive(ctx);
        boolean allowMultiVd = !McpToolConfig.isLiteFlavor(ctx);
        JSONArray enabled = new JSONArray();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.getJSONObject(i);
            String tName = t.optString("name", "");
            if (McpToolConfig.isToolEnabled(ctx, tName)
                    && (authCtx == null || McpScopeConfig.hasScope(authCtx.scopes, tName))) {
                if (allowMultiVd && DISPLAY_ID_AWARE_TOOLS.contains(tName)) {
                    JSONObject schema = t.optJSONObject("inputSchema");
                    if (schema != null) {
                        JSONObject props = schema.optJSONObject("properties");
                        if (props == null) {
                            props = new JSONObject();
                            schema.put("properties", props);
                        }
                        if (!props.has("display_id")) {
                            props.put("display_id", propDef("integer", "Optional target display ID (0=main display, or an active virtual display ID from a11y_virtual_display_list)."));
                        }
                    }
                }
                enabled.put(fastSlim ? slimToolForFastMode(t) : t);
            }
        }
        return enabled;
    }

    private static final java.util.Set<String> DISPLAY_ID_AWARE_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_dump", "a11y_screenshot", "a11y_pixel_color", "a11y_ocr",
            "a11y_click_node", "a11y_click_text", "a11y_tap", "a11y_double_tap",
            "a11y_long_press", "a11y_swipe", "a11y_drag", "a11y_pinch",
            "a11y_scroll", "a11y_scroll_to", "a11y_set_text", "a11y_vault_fill", "a11y_clear_text",
            "a11y_key", "a11y_global_action", "a11y_find_nodes",
            "a11y_wait_for_node", "a11y_wait_for_change", "a11y_get_current_app",
            "a11y_batch", "a11y_screen_info"
    ));

    private static final java.util.Set<String> ROUTINE_EXTRA_DISPLAY_ID_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_launch_app", "a11y_open_url", "a11y_multi_tap",
            "a11y_tap_sequence", "a11y_pinch_zoom", "a11y_read_list", "a11y_return_to"
    ));

    private static final java.util.Map<String, java.util.Set<String>> FAST_SLIM_PROPS = buildFastSlimProps();

    private static java.util.Map<String, java.util.Set<String>> buildFastSlimProps() {
        java.util.Map<String, java.util.Set<String>> m = new java.util.HashMap<>();
        m.put("a11y_dump", new HashSet<>(Arrays.asList("format", "diff", "interactive_only", "max_nodes", "display_id")));
        m.put("a11y_screenshot", new HashSet<>(Arrays.asList("crop", "ocr", "return_image", "display_id")));
        m.put("a11y_click_node", new HashSet<>(Arrays.asList("node_id", "text", "desc", "match_index", "wait_ms", "finish", "close_vd", "display_id")));
        m.put("a11y_tap", new HashSet<>(Arrays.asList("x", "y", "finish", "close_vd", "display_id")));
        m.put("a11y_long_press", new HashSet<>(Arrays.asList("x", "y", "duration_ms", "finish", "close_vd", "display_id")));
        m.put("a11y_swipe", new HashSet<>(Arrays.asList("x1", "y1", "x2", "y2", "duration_ms", "finish", "close_vd", "display_id")));
        m.put("a11y_scroll", new HashSet<>(Arrays.asList("direction", "finish", "close_vd", "display_id")));
        m.put("a11y_scroll_to", new HashSet<>(Arrays.asList("text", "direction", "max_scrolls", "display_id")));
        m.put("a11y_set_text", new HashSet<>(Arrays.asList("node_id", "text", "submit", "then_click_text", "finish", "close_vd", "display_id")));
        m.put("a11y_wait_for_node", new HashSet<>(Arrays.asList("text", "timeout_ms", "display_id")));
        m.put("a11y_global_action", new HashSet<>(Arrays.asList("action", "finish", "close_vd", "display_id")));
        m.put("a11y_batch", new HashSet<>(Arrays.asList("steps", "stop_on_error", "finish", "close_vd", "display_id")));
        m.put("a11y_launch_app", new HashSet<>(Arrays.asList("package_name", "async", "finish", "display_id")));
        m.put("a11y_open_url", new HashSet<>(Arrays.asList("url", "package_name", "async", "finish")));
        m.put("a11y_list_apps", new HashSet<>(Arrays.asList("query", "limit")));
        m.put("a11y_get_notifications", new HashSet<>(Arrays.asList("package_name", "limit")));
        m.put("a11y_clipboard_get", Collections.emptySet());
        m.put("a11y_clipboard_set", new HashSet<>(Arrays.asList("text")));
        m.put("a11y_webview", new HashSet<>(Arrays.asList("action", "url", "text", "selector")));
        m.put("a11y_guide_user", new HashSet<>(Arrays.asList("title", "message", "action", "async", "watch_gone", "watch_text", "compact", "timeout_sec")));
        m.put("a11y_dialog_confirm", new HashSet<>(Arrays.asList("title", "message", "positive_label", "negative_label", "timeout_ms")));
        m.put("a11y_dialog_choice", new HashSet<>(Arrays.asList("title", "items", "timeout_ms")));
        m.put("a11y_dialog_input", new HashSet<>(Arrays.asList("title", "message", "hint", "default_text", "input_type", "multiline", "min_lines", "max_lines", "timeout_ms", "bring_to_front")));
        m.put("a11y_handover", new HashSet<>(Arrays.asList("reason", "timeout_sec")));
        m.put("a11y_return_to", new HashSet<>(Arrays.asList("tab")));
        m.put("a11y_set_tool_mode", new HashSet<>(Arrays.asList("mode")));
        return m;
    }

    private static String shortenDesc(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        int dot = t.indexOf(". ");
        if (dot > 10 && dot < maxLen) {
            t = t.substring(0, dot + 1);
        }
        return t.length() > maxLen ? t.substring(0, maxLen - 1) + "…" : t;
    }

    private static JSONObject slimToolForFastMode(JSONObject orig) throws Exception {
        String name = orig.optString("name", "");
        JSONObject out = new JSONObject();
        out.put("name", name);
        out.put("description", shortenDesc(orig.optString("description", ""), 72));
        JSONObject origSchema = orig.optJSONObject("inputSchema");
        JSONObject newSchema = new JSONObject();
        newSchema.put("type", "object");
        JSONObject newProps = new JSONObject();
        java.util.Set<String> keep = FAST_SLIM_PROPS.get(name);
        if (origSchema != null) {
            JSONObject origProps = origSchema.optJSONObject("properties");
            if (origProps != null) {
                java.util.Iterator<String> it = origProps.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if (keep != null && !keep.contains(k)) continue;
                    JSONObject pObj = origProps.optJSONObject(k);
                    if (pObj != null) {
                        JSONObject sp = new JSONObject();
                        sp.put("type", pObj.optString("type", "string"));
                        if (pObj.has("items")) sp.put("items", pObj.get("items"));
                        if (pObj.has("properties")) sp.put("properties", pObj.get("properties"));
                        String d = shortenDesc(pObj.optString("description", ""), 42);
                        if (!d.isEmpty()) sp.put("description", d);
                        newProps.put(k, sp);
                    }
                }
            }
        }
        newSchema.put("properties", newProps);
        out.put("inputSchema", newSchema);
        return out;
    }

    private static JSONObject waitForPackageArrival(
            McpAccessibilityService a11y, String waitPkg, int timeoutMs) throws Exception {
        JSONObject res = new JSONObject();
        long start = System.currentTimeMillis();
        long deadline = start + timeoutMs;
        boolean launched = false;
        String fgPkg = "";
        if (a11y != null && waitPkg != null && !waitPkg.isEmpty()) {
            while (System.currentTimeMillis() <= deadline) {
                long seqBeforeCheck = McpAccessibilityService.getUiEventSeq();
                java.util.Set<String> pkgs = a11y.getActivePackagesOnTargetDisplay();
                if (pkgs != null && !pkgs.isEmpty()) {
                    fgPkg = pkgs.iterator().next();
                    if (pkgs.contains(waitPkg)) {
                        launched = true;
                        break;
                    }
                }
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0L) {
                    break;
                }
                McpAccessibilityService.awaitUiEvent(seqBeforeCheck, Math.min(200L, rem));
                if (Thread.currentThread().isInterrupted()) {
                    break;
                }
            }
        }
        res.put("launched", launched);
        res.put("foreground_package", fgPkg);
        res.put("elapsed_ms", System.currentTimeMillis() - start);
        return res;
    }

    private static JSONObject buildToolError(String msg) throws Exception {
        JSONObject res = new JSONObject();
        JSONArray content = new JSONArray();
        res.put("isError", true);
        content.put(textContent(msg));
        res.put("content", content);
        return res;
    }

    private String buildNotifUnavailableJson() throws Exception {
        McpNotificationListenerService.ListenerState st = McpNotificationListenerService.getListenerState(ctx);
        JSONObject o = new JSONObject();
        o.put("ok", false);
        if (st == McpNotificationListenerService.ListenerState.GRANTED_UNBOUND) {
            o.put("error_code", "notification_listener_unbound");
            o.put("error", AppLanguage.wrap(ctx).getString(R.string.mcp_notification_listener_unbound_error));
        } else {
            o.put("error_code", "notification_listener_disabled");
            o.put("error", AppLanguage.wrap(ctx).getString(R.string.mcp_notification_listener_disabled_error));
        }
        return o.toString();
    }

    private JSONObject handleInternalScriptCall(String toolName, JSONObject args) throws Exception {
        JSONObject err = new JSONObject();
        if (toolName == null || toolName.trim().isEmpty()) {
            err.put("ok", false);
            err.put("isError", true);
            err.put("error", "tool name is required");
            return err;
        }
        String cleanTool = toolName.trim();
        if ("__subroutine_fetch__".equals(cleanTool)) {
            String idOrName = args != null ? args.optString("id", "").trim() : "";
            AutomationStore.Routine r = AutomationStore.getById(ctx, idOrName);
            if (r == null && !idOrName.isEmpty()) {
                for (AutomationStore.Routine item : AutomationStore.list(ctx)) {
                    if (idOrName.equals(item.name)) {
                        r = item;
                        break;
                    }
                }
            }
            JSONObject out = new JSONObject();
            if (r == null) {
                out.put("ok", false);
                out.put("error", "routine_not_found: " + idOrName);
            } else {
                out.put("ok", true);
                out.put("id", r.id);
                out.put("name", r.name);
                out.put("code", r.code != null ? r.code : "");
            }
            return out;
        }
        if (ScriptToolGuardConfig.isToolBlockedInScript(ctx, cleanTool)) {
            err.put("ok", false);
            err.put("isError", true);
            err.put("error", "recursive_or_unsafe_tool_blocked: " + cleanTool);
            return err;
        }
        if (serverPaused) {
            err.put("ok", false);
            err.put("isError", true);
            err.put("error", "paused");
            return err;
        }
        if (!McpToolConfig.isToolEnabled(ctx, cleanTool)) {
            err.put("ok", false);
            err.put("isError", true);
            err.put("error", "Tool '" + cleanTool + "' is disabled or unsupported in this flavor.");
            return err;
        }
        Set<String> fullScopes = new HashSet<>(Arrays.asList(
                McpScopeConfig.SCOPE_READ, McpScopeConfig.SCOPE_CONTROL));
        AuthContext scriptAuth = new AuthContext("script", "goja-script", fullScopes, false);
        JSONObject toolArgs = args != null ? args : new JSONObject();
        int routineDid = ScriptRunner.getActiveDisplayId();
        if (routineDid > 0
                && (DISPLAY_ID_AWARE_TOOLS.contains(cleanTool) || ROUTINE_EXTRA_DISPLAY_ID_TOOLS.contains(cleanTool))
                && (!toolArgs.has("display_id") || toolArgs.isNull("display_id"))) {
            toolArgs.put("display_id", routineDid);
        }
        resetScreenOffTimeout();
        String activeRunId = ScriptRunner.getActiveRunId();
        if (ScreenLeaseManager.isScreenTool(cleanTool) && !ScriptRunner.hasActiveScreenLease()) {
            ScreenLeaseManager.LeaseResult dynLease = leaseManager.acquireAutomation(
                    activeRunId, ScriptRunner.getActiveLeaseLabel(ctx), ScriptRunner.getActiveCallerClientId(),
                    "user".equals(ScriptRunner.getActiveSource()));
            if (!dynLease.granted) {
                err.put("ok", false);
                err.put("isError", true);
                err.put("error_code", "busy");
                err.put("holder", dynLease.holderClientName);
                err.put("error", AppLanguage.wrap(ctx).getString(R.string.mcp_screen_busy_error_fmt, dynLease.holderClientName));
                return err;
            }
            ScriptRunner.markActiveScreenLeaseHeld();
        }
        leaseManager.touchAutomation(activeRunId, cleanTool);
        boolean bypassGuards = !RiskGuard.isApplyGuardsToRoutines(ctx);
        if (bypassGuards) {
            RiskGuard.setRoutineBypass(true);
            SensitiveActionGuard.setRoutineBypass(true);
        }
        JSONObject toolRes;
        try {
            toolRes = executeTool(cleanTool, toolArgs, scriptAuth);
        } finally {
            if (bypassGuards) {
                RiskGuard.setRoutineBypass(false);
                SensitiveActionGuard.setRoutineBypass(false);
            }
        }
        boolean isErr = toolRes != null && toolRes.optBoolean("isError", false);
        JSONArray cArr = toolRes != null ? toolRes.optJSONArray("content") : null;
        if (cArr != null && cArr.length() > 0) {
            for (int i = 0; i < cArr.length(); i++) {
                JSONObject item = cArr.optJSONObject(i);
                if (item != null && "text".equals(item.optString("type", ""))) {
                    String txt = item.optString("text", "").trim();
                    if (txt.startsWith("{")) {
                        try {
                            JSONObject parsed = new JSONObject(txt);
                            parsed.put("isError", isErr);
                            if (!parsed.has("ok")) {
                                parsed.put("ok", !isErr);
                            }
                            return parsed;
                        } catch (Exception ignored) {
                        }
                    } else if (txt.startsWith("[")) {
                        try {
                            JSONArray parsedArr = new JSONArray(txt);
                            JSONObject wrapped = new JSONObject();
                            wrapped.put("ok", !isErr);
                            wrapped.put("isError", isErr);
                            wrapped.put("items", parsedArr);
                            if ("a11y_dump".equals(cleanTool)) {
                                wrapped.put("nodes", parsedArr);
                            }
                            wrapped.put("text", txt);
                            return wrapped;
                        } catch (Exception ignored) {
                        }
                    }
                    err.put("ok", !isErr);
                    err.put("isError", isErr);
                    err.put("text", txt);
                    if (isErr) err.put("error", txt);
                    return err;
                }
            }
        }
        err.put("ok", !isErr);
        err.put("isError", isErr);
        return err;
    }

    private static String riskBlockedJson(String matched) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", false);
        o.put("error_code", "blocked_risk_action");
        o.put("matched", matched != null ? matched : "");
        o.put("error", "Blocked by RiskGuard (high-risk financial action detected: " + matched + ")");
        return o.toString();
    }

    private static String coordErrJson(ScreenshotHelper.CoordResult cr) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", false);
        o.put("error_code", cr.errorCode);
        o.put("error", cr.errorMessage);
        return o.toString();
    }

    private static JSONObject screenshotMetaJson(ScreenshotHelper.ScreenContext sc) throws Exception {
        JSONObject meta = new JSONObject();
        meta.put("screenshot_id", sc.screenshotId);
        meta.put("display_id", sc.displayId);
        meta.put("screen_width", sc.screenWidth);
        meta.put("screen_height", sc.screenHeight);
        meta.put("image_width", sc.imageWidth);
        meta.put("image_height", sc.imageHeight);
        meta.put("rotation", sc.rotation);
        meta.put("fg_package", sc.fgPackage);
        meta.put("crop_left", sc.cropLeft);
        meta.put("crop_top", sc.cropTop);
        meta.put("crop_width", sc.cropWidth);
        meta.put("crop_height", sc.cropHeight);
        return meta;
    }

    private static boolean shouldIncludeDiff(JSONObject args, AuthContext authCtx) {
        if (args != null && args.has("include_diff")) {
            return args.optBoolean("include_diff", false);
        }
        if (args != null && args.optBoolean("finish", false)) {
            return false;
        }
        String cid = authCtx != null ? authCtx.clientId : "";
        return !"script".equals(cid) && !"scheduler".equals(cid);
    }

    private boolean attachPiggybackUiDiff(
            JSONObject out,
            McpAccessibilityService svc,
            JSONObject args,
            AuthContext authCtx,
            long beforeSeq) {
        return attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq, 250L, false);
    }

    private boolean attachPiggybackUiDiff(
            JSONObject out,
            McpAccessibilityService svc,
            JSONObject args,
            AuthContext authCtx,
            long beforeSeq,
            long defaultMaxWaitMs,
            boolean retryOnUnchanged) {
        if (out == null || svc == null || !shouldIncludeDiff(args, authCtx)) {
            return false;
        }
        try {
            String waitUntil = args != null ? args.optString("diff_wait_until", "").trim() : "";
            String waitGone = args != null ? args.optString("diff_wait_gone", "").trim() : "";
            boolean hasCondWait = !waitUntil.isEmpty() || !waitGone.isEmpty();
            boolean fastActive = McpToolConfig.isPhoneUseFastModeActive(ctx);
            long maxWaitMs;
            long settleMs;
            String diffWaitMatched = null;
            if (hasCondWait) {
                maxWaitMs = (args != null && args.has("diff_wait_ms"))
                        ? Math.max(0L, Math.min(10_000L, args.optLong("diff_wait_ms", 3000L)))
                        : 3000L;
                DiffWaitResult wr = waitForDiffCondition(svc, beforeSeq, waitUntil, waitGone, maxWaitMs);
                settleMs = wr.elapsedMs;
                diffWaitMatched = wr.matched;
            } else {
                long effDefaultWait = fastActive ? Math.min(defaultMaxWaitMs, 120L) : defaultMaxWaitMs;
                maxWaitMs = effDefaultWait;
                if (args != null && args.has("diff_wait_ms")) {
                    maxWaitMs = Math.max(0L, Math.min(3000L, args.optLong("diff_wait_ms", effDefaultWait)));
                }
                long initialWaitMs = fastActive
                        ? Math.min(50L, maxWaitMs)
                        : (maxWaitMs <= 100L ? maxWaitMs : Math.min(180L, Math.max(80L, maxWaitMs / 3L)));
                long quietMs = fastActive
                        ? Math.min(35L, Math.max(20L, maxWaitMs))
                        : (maxWaitMs <= 60L ? Math.max(20L, maxWaitMs) : 55L);
                settleMs = McpAccessibilityService.waitForUiSettle(
                        beforeSeq, initialWaitMs, quietMs, maxWaitMs);
            }
            boolean diffInteractive = true;
            if (args != null) {
                if (args.has("diff_interactive_only")) {
                    diffInteractive = args.optBoolean("diff_interactive_only", true);
                } else if (args.has("interactive_only")) {
                    diffInteractive = args.optBoolean("interactive_only", true);
                }
            }
            int diffMaxNodes = fastActive ? 60 : 0;
            if (args != null) {
                if (args.has("diff_max_nodes")) {
                    diffMaxNodes = Math.max(0, args.optInt("diff_max_nodes", diffMaxNodes));
                } else if (args.has("max_nodes")) {
                    diffMaxNodes = Math.max(0, args.optInt("max_nodes", diffMaxNodes));
                }
            }
            if (args != null && args.optBoolean("wait_loading", false)) {
                String loadSt = svc.waitForProgressBarClear(1500);
                if (!"none".equals(loadSt)) {
                    out.put("loading_status", loadSt);
                }
            }
            ScreenDiffCache.ScreenSnapshot snap = svc.dumpUiCompactSnapshot(
                    diffInteractive, null, fastActive, fastActive);
            String cid = authCtx != null ? authCtx.clientId : "default";
            JSONObject diffObj = ScreenDiffCache.getInstance().computeDiff(cid, snap, true, diffMaxNodes);
            if (!hasCondWait && retryOnUnchanged && maxWaitMs > 0L && diffObj.optBoolean("unchanged", false)) {
                long seqAfterFirst = McpAccessibilityService.getUiEventSeq();
                long extraWait = Math.min(fastActive ? 120L : 250L, maxWaitMs);
                long extraStart = android.os.SystemClock.uptimeMillis();
                if (McpAccessibilityService.awaitUiEvent(seqAfterFirst, extraWait)) {
                    McpAccessibilityService.waitForUiSettle(seqAfterFirst, fastActive ? 40L : 60L, fastActive ? 35L : 55L, fastActive ? 110L : 180L);
                    snap = svc.dumpUiCompactSnapshot(diffInteractive, null, fastActive, fastActive);
                    diffObj = ScreenDiffCache.getInstance().computeDiff(cid, snap, true, diffMaxNodes);
                }
                settleMs += (android.os.SystemClock.uptimeMillis() - extraStart);
            }
            out.put("ui_diff", diffObj);
            out.put("settle_ms", settleMs);
            if (diffWaitMatched != null) {
                out.put("diff_wait_matched", diffWaitMatched);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String readClipboardTextSafe() {
        try {
            JSONObject c = DeviceControlHelper.getClipboard(ctx);
            if (c != null && c.optBoolean("ok", false)) {
                return c.optString("text", "");
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void attachClipboardIfRequested(JSONObject out, JSONObject args, String prevClip, boolean alreadySettled) {
        if (out == null || args == null || !args.optBoolean("return_clipboard", false)) {
            return;
        }
        try {
            long deadline = android.os.SystemClock.uptimeMillis() + (alreadySettled ? 80L : 250L);
            String cur = readClipboardTextSafe();
            while (cur != null && prevClip != null && cur.equals(prevClip)
                    && android.os.SystemClock.uptimeMillis() < deadline) {
                try {
                    Thread.sleep(30L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
                cur = readClipboardTextSafe();
            }
            if (cur != null) {
                out.put("clipboard", cur);
                if (prevClip != null) {
                    out.put("clipboard_changed", !cur.equals(prevClip));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static final class DiffWaitResult {
        final long elapsedMs;
        final String matched;
        DiffWaitResult(long elapsedMs, String matched) {
            this.elapsedMs = elapsedMs;
            this.matched = matched;
        }
    }

    private static DiffWaitResult waitForDiffCondition(
            McpAccessibilityService svc,
            long beforeSeq,
            String waitUntil,
            String waitGone,
            long maxWaitMs) {
        long start = android.os.SystemClock.uptimeMillis();
        long deadline = start + Math.max(0L, maxWaitMs);
        if (maxWaitMs > 0L) {
            McpAccessibilityService.awaitUiEvent(beforeSeq, Math.min(120L, maxWaitMs));
        }
        boolean sawGone = false;
        int goneStreak = 0;
        while (true) {
            if (!waitUntil.isEmpty() && svc.hasTextOnTargetDisplay(waitUntil)) {
                return new DiffWaitResult(android.os.SystemClock.uptimeMillis() - start, "until");
            }
            if (!waitGone.isEmpty()) {
                boolean present = svc.hasTextOnTargetDisplay(waitGone);
                if (present) {
                    sawGone = true;
                    goneStreak = 0;
                } else {
                    goneStreak++;
                    long elapsed = android.os.SystemClock.uptimeMillis() - start;
                    if (sawGone || elapsed >= 350L || goneStreak >= 2) {
                        return new DiffWaitResult(elapsed, "gone");
                    }
                }
            }
            long rem = deadline - android.os.SystemClock.uptimeMillis();
            if (rem <= 0L || Thread.currentThread().isInterrupted()) {
                return new DiffWaitResult(android.os.SystemClock.uptimeMillis() - start, "timeout");
            }
            long curSeq = McpAccessibilityService.getUiEventSeq();
            McpAccessibilityService.awaitUiEvent(curSeq, Math.min(180L, rem));
        }
    }

    private boolean hasThenClickArgs(JSONObject args) {
        if (args == null) return false;
        if (args.has("then_click_node_id")) return true;
        if (!args.optString("then_click_stable_key", "").trim().isEmpty()) return true;
        return !args.optString("then_click_text", "").trim().isEmpty()
                || !args.optString("then_click_desc", "").trim().isEmpty()
                || !args.optString("then_click_resource_id", "").trim().isEmpty();
    }

    private boolean executeThenClick(
            McpAccessibilityService svc,
            JSONObject args,
            JSONObject out,
            long[] beforeSeqRef) throws Exception {
        boolean fallbackTap = args.optBoolean("fallback_tap", true);
        String tcSk = args.optString("then_click_stable_key", "").trim();
        if (!tcSk.isEmpty()) {
            String riskHit = svc.checkRiskForStableKey(tcSk);
            if (riskHit != null) {
                out.put("ok", false);
                out.put("then_click_ok", false);
                out.put("error_code", "risk_blocked");
                out.put("error", "Blocked by RiskGuard: " + riskHit);
                return false;
            }
            beforeSeqRef[0] = McpAccessibilityService.getUiEventSeq();
            McpAccessibilityService.NodeActionResult cnr = svc.clickNodeByStableKey(tcSk, fallbackTap);
            out.put("then_click_ok", cnr.ok);
            out.put("then_click_stable_key", tcSk);
            if (!cnr.ok) {
                out.put("ok", false);
                out.put("then_click_error", cnr.errorMessage);
            } else {
                scheduleVirtualDisplayPinCheck();
            }
            return cnr.ok;
        }
        if (args.has("then_click_node_id")) {
            int cid = args.optInt("then_click_node_id", -1);
            String riskHit = svc.checkRiskForNodeId(cid);
            if (riskHit != null) {
                out.put("ok", false);
                out.put("then_click_ok", false);
                out.put("error_code", "risk_blocked");
                out.put("error", "Blocked by RiskGuard: " + riskHit);
                return false;
            }
            beforeSeqRef[0] = McpAccessibilityService.getUiEventSeq();
            McpAccessibilityService.NodeActionResult cnr = svc.clickNodeById(cid, fallbackTap);
            out.put("then_click_ok", cnr.ok);
            out.put("then_click_node_id", cid);
            if (!cnr.ok) {
                out.put("ok", false);
                out.put("then_click_error", cnr.errorMessage);
            } else {
                scheduleVirtualDisplayPinCheck();
            }
            return cnr.ok;
        }
        String qText = args.optString("then_click_text", "");
        String qDesc = args.optString("then_click_desc", "");
        String qRes = args.optString("then_click_resource_id", "");
        int matchIdx = args.optInt("then_click_index", 0);
        long cWaitMs = Math.max(0L, Math.min(10_000L, args.optLong("then_click_wait_ms", 0L)));
        String riskHit = svc.checkRiskForQuery(qText, qDesc, qRes);
        if (riskHit != null) {
            out.put("ok", false);
            out.put("then_click_ok", false);
            out.put("error_code", "risk_blocked");
            out.put("error", "Blocked by RiskGuard: " + riskHit);
            return false;
        }
        beforeSeqRef[0] = McpAccessibilityService.getUiEventSeq();
        McpAccessibilityService.ClickMatchResult cmr = svc.clickNodeWithIndex(qText, qDesc, qRes, fallbackTap, matchIdx);
        boolean cok = cmr.ok;
        if (!cok && !cmr.outOfRange && cWaitMs > 0L) {
            JSONObject wRes = svc.waitForNode(qText, qDesc, qRes, cWaitMs, 200L);
            if (wRes.optBoolean("found", false)) {
                String riskHit2 = svc.checkRiskForQuery(qText, qDesc, qRes);
                if (riskHit2 != null) {
                    out.put("ok", false);
                    out.put("then_click_ok", false);
                    out.put("error_code", "risk_blocked");
                    out.put("error", "Blocked by RiskGuard: " + riskHit2);
                    return false;
                }
                beforeSeqRef[0] = McpAccessibilityService.getUiEventSeq();
                cmr = svc.clickNodeWithIndex(qText, qDesc, qRes, fallbackTap, matchIdx);
                cok = cmr.ok;
            }
        }
        out.put("then_click_ok", cok);
        if (cok) {
            scheduleVirtualDisplayPinCheck();
        } else {
            out.put("ok", false);
            out.put("then_click_error", cmr.outOfRange
                    ? ("match_index " + cmr.matchIndex + " out of range for " + cmr.matchedCount)
                    : "then_click target node not found or click failed");
        }
        return cok;
    }

    private static void attachErrorScreenSummary(JSONObject errObj, McpAccessibilityService svc) {
        if (errObj == null || svc == null) return;
        try {
            ScreenDiffCache.ScreenSnapshot snap = svc.dumpUiCompactSnapshot(true);
            if (snap.lines.isEmpty()) {
                snap = svc.dumpUiCompactSnapshot(false);
            }
            errObj.put("screen_package", snap.pkg);
            errObj.put("screen_node_count", snap.lines.size());
            if (!snap.lines.isEmpty()) {
                errObj.put("screen_summary", ScreenDiffCache.buildSummary(snap.lines, 20));
            }
        } catch (Throwable ignored) {
        }
    }

    private void appendReturnScreenshot(
            McpAccessibilityService svc,
            String clientId,
            JSONObject args,
            JSONArray content,
            long beforeSeq,
            boolean alreadySettled) {
        try {
            if (!alreadySettled) {
                McpAccessibilityService.waitForUiSettle(beforeSeq, 160L, 100L, 350L);
            }
            JSONObject ssArgs = new JSONObject();
            ssArgs.put("max_width", args.has("max_width") ? args.optInt("max_width", 720) : 720);
            ssArgs.put("format", args.has("format") ? args.optString("format", "jpeg") : "jpeg");
            ssArgs.put("quality", args.has("quality") ? args.optInt("quality", 70) : 70);
            if (args.has("grid")) ssArgs.put("grid", args.optBoolean("grid"));
            ScreenshotHelper.CaptureResult cap = ScreenshotHelper.captureAndProcess(ctx, svc, clientId, ssArgs);
            if (cap.ok) {
                JSONObject img = new JSONObject();
                img.put("type", "image");
                img.put("data", cap.base64);
                img.put("mimeType", cap.mimeType);
                content.put(img);
                content.put(textContent(screenshotMetaJson(cap.context).toString()));
            }
        } catch (Throwable ignored) {
        }
    }

    private static final Set<String> BATCH_ALLOWED_TOOLS = new HashSet<>(Arrays.asList(
            "a11y_tap", "a11y_double_tap", "a11y_multi_tap", "a11y_long_press",
            "a11y_swipe", "a11y_pinch_zoom", "a11y_click_node", "a11y_set_text",
            "a11y_wait_for_node", "a11y_scroll_to", "a11y_scroll", "a11y_global_action",
            "a11y_launch_app", "a11y_open_url", "a11y_dump", "a11y_screenshot",
            "a11y_clipboard_get", "a11y_clipboard_set", "a11y_sleep"
    ));

    public static JSONObject runInternalBatch(Context ctx, JSONObject batchArgs) {
        JSONObject out = new JSONObject();
        try {
            McpHttpServer srv = activeInstance;
            if (srv == null || !srv.isRunning()) {
                srv = new McpHttpServer(ctx, McpBridgeService.getServerPort(ctx));
            }
            Set<String> fullScopes = new HashSet<>(Arrays.asList(
                    McpScopeConfig.SCOPE_READ, McpScopeConfig.SCOPE_CONTROL));
            AuthContext internalAuth = new AuthContext("scheduler", "Scheduler", fullScopes, false);
            JSONObject toolRes = srv.executeBatch(batchArgs, internalAuth);
            JSONArray content = toolRes.optJSONArray("content");
            if (content != null && content.length() > 0) {
                String txt = content.getJSONObject(0).optString("text", "{}");
                return new JSONObject(txt);
            }
            out.put("ok", !toolRes.optBoolean("isError", true));
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    public static JSONArray listInternalToolsSchema(Context ctx) {
        try {
            McpHttpServer srv = activeInstance;
            if (srv == null || !srv.isRunning()) {
                srv = new McpHttpServer(ctx, McpBridgeService.getServerPort(ctx));
            }
            Set<String> fullScopes = new HashSet<>(Arrays.asList(
                    McpScopeConfig.SCOPE_READ, McpScopeConfig.SCOPE_CONTROL));
            AuthContext internalAuth = new AuthContext("local_llm_agent", "Local LLM Agent", fullScopes, false);
            return srv.buildMcpToolsSchema(internalAuth);
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }

    public static JSONObject runInternalTool(Context ctx, String toolName, JSONObject args) {
        JSONObject out = new JSONObject();
        try {
            if (toolName == null || toolName.trim().isEmpty()) {
                out.put("ok", false);
                out.put("error", "toolName is required");
                return out;
            }
            McpHttpServer srv = activeInstance;
            if (srv == null || !srv.isRunning()) {
                srv = new McpHttpServer(ctx, McpBridgeService.getServerPort(ctx));
            }
            Set<String> fullScopes = new HashSet<>(Arrays.asList(
                    McpScopeConfig.SCOPE_READ, McpScopeConfig.SCOPE_CONTROL));
            AuthContext internalAuth = new AuthContext("local_llm_agent", "Local LLM Agent", fullScopes, false);
            JSONObject toolRes = srv.executeTool(toolName.trim(), args != null ? args : new JSONObject(), internalAuth);
            boolean isErr = toolRes != null && toolRes.optBoolean("isError", false);
            JSONArray cArr = toolRes != null ? toolRes.optJSONArray("content") : null;
            if (cArr != null && cArr.length() > 0) {
                for (int i = 0; i < cArr.length(); i++) {
                    JSONObject item = cArr.optJSONObject(i);
                    if (item != null && "text".equals(item.optString("type", ""))) {
                        String txt = item.optString("text", "").trim();
                        if (txt.startsWith("{")) {
                            try {
                                JSONObject parsed = new JSONObject(txt);
                                parsed.put("isError", isErr);
                                if (!parsed.has("ok")) parsed.put("ok", !isErr);
                                return parsed;
                            } catch (Exception ignored) {
                            }
                        } else if (txt.startsWith("[")) {
                            try {
                                JSONArray parsedArr = new JSONArray(txt);
                                JSONObject wrapped = new JSONObject();
                                wrapped.put("ok", !isErr);
                                wrapped.put("isError", isErr);
                                wrapped.put("items", parsedArr);
                                if ("a11y_dump".equals(toolName.trim())) {
                                    wrapped.put("nodes", parsedArr);
                                }
                                wrapped.put("text", txt);
                                return wrapped;
                            } catch (Exception ignored) {
                            }
                        }
                        out.put("ok", !isErr);
                        out.put("isError", isErr);
                        out.put("text", txt);
                        return out;
                    }
                }
            }
            out.put("ok", !isErr);
            out.put("isError", isErr);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("isError", true);
                out.put("error", e.getMessage() != null ? e.getMessage() : e.toString());
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private JSONObject executeBatch(JSONObject args, AuthContext authCtx) throws Exception {
        JSONArray steps = args.optJSONArray("steps");
        if (steps == null || steps.length() == 0) {
            return buildToolError("{\"ok\":false,\"error\":\"steps array is required\"}");
        }
        int total = Math.min(50, steps.length());
        boolean stopOnError = args.optBoolean("stop_on_error", true);
        boolean returnFinalTree = args.optBoolean("return_final_tree", true);
        long deadline = System.currentTimeMillis() + 60_000L;

        JSONArray results = new JSONArray();
        JSONArray clipboards = new JSONArray();
        boolean errorsOnly = args.optBoolean("errors_only", false) || args.optBoolean("compact_results", false);
        int completed = 0;
        int succeededSteps = 0;
        int skippedSteps = 0;
        boolean allOk = true;
        String abortReason = "";

        if (!ShizukuBridge.MODE_MAIN.equals(ShizukuBridge.getLaunchMode(ctx))) {
            ShellBackendRegistry.get().ensureBoundBeforeAction(ctx, 2500L);
            ShellBackendRegistry.get().ensureDisplayAwakeForVd(ctx);
            ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
        }

        for (int i = 0; i < total; i++) {
            if (serverPaused) {
                allOk = false;
                abortReason = "paused";
                break;
            }
            if (System.currentTimeMillis() > deadline) {
                allOk = false;
                abortReason = "batch_timeout";
                break;
            }
            JSONObject step = steps.optJSONObject(i);
            if (step == null) continue;
            String stepTool = step.optString("tool", "").trim();
            JSONObject stepArgs = step.optJSONObject("args");
            if (stepArgs == null) stepArgs = new JSONObject();
            LocalLlmAgent.AgentListener batchProg = ACTIVE_AGENT_LISTENER.get();
            if (batchProg != null && !stepTool.isEmpty()) {
                try {
                    batchProg.onStep(i + 1, total, "batch: " + stepTool);
                } catch (Throwable ignored) {
                }
            }

            JSONObject stepSummary = new JSONObject();
            stepSummary.put("step", i);
            stepSummary.put("tool", stepTool);

            if (!BATCH_ALLOWED_TOOLS.contains(stepTool)) {
                stepSummary.put("ok", false);
                stepSummary.put("error", "Tool not allowed in batch: " + stepTool);
                results.put(stepSummary);
                allOk = false;
                if (stopOnError) break;
                continue;
            }

            if ("a11y_sleep".equals(stepTool)) {
                long ms = Math.max(0L, Math.min(10_000L, stepArgs.optLong("ms", 300L)));
                try {
                    Thread.sleep(ms);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                stepSummary.put("ok", true);
                results.put(stepSummary);
                completed++;
                continue;
            }

            if (!McpToolConfig.isToolEnabled(ctx, stepTool)) {
                stepSummary.put("ok", false);
                stepSummary.put("error", "Tool disabled: " + stepTool);
                results.put(stepSummary);
                allOk = false;
                if (stopOnError) break;
                continue;
            }
            if (authCtx != null && !McpScopeConfig.hasScope(authCtx.scopes, stepTool)) {
                stepSummary.put("ok", false);
                stepSummary.put("error", "Insufficient scope for: " + stepTool);
                results.put(stepSummary);
                allOk = false;
                if (stopOnError) break;
                continue;
            }

            String ifText = step.optString("if_text", "").trim();
            String ifDesc = step.optString("if_desc", "").trim();
            String ifRes = step.optString("if_resource_id", "").trim();
            String ifNotText = step.optString("if_not_text", "").trim();
            String ifNotDesc = step.optString("if_not_desc", "").trim();
            String ifNotRes = step.optString("if_not_resource_id", "").trim();
            boolean hasIfPos = !ifText.isEmpty() || !ifDesc.isEmpty() || !ifRes.isEmpty();
            boolean hasIfNeg = !ifNotText.isEmpty() || !ifNotDesc.isEmpty() || !ifNotRes.isEmpty();
            if (hasIfPos || hasIfNeg) {
                McpAccessibilityService condSvc = McpAccessibilityService.getInstance();
                long ifWait = Math.max(0L, Math.min(5000L, step.optLong("if_wait_ms", 0L)));
                boolean condMet = true;
                if (condSvc != null) {
                    if (hasIfPos) {
                        JSONObject chk = condSvc.waitForNode(ifText, ifDesc, ifRes, ifWait, 120L);
                        condMet = chk.optBoolean("found", false);
                    }
                    if (condMet && hasIfNeg) {
                        JSONObject chk = condSvc.waitForNode(ifNotText, ifNotDesc, ifNotRes, 0L, 100L);
                        condMet = !chk.optBoolean("found", false);
                    }
                }
                if (!condMet) {
                    stepSummary.put("ok", true);
                    stepSummary.put("skipped", true);
                    stepSummary.put("skip_reason", "condition_not_met");
                    if (!errorsOnly) results.put(stepSummary);
                    skippedSteps++;
                    completed++;
                    continue;
                }
            }

            JSONObject execStepArgs = stepArgs;
            if (!stepArgs.has("include_diff")) {
                execStepArgs = new JSONObject(stepArgs.toString());
                execStepArgs.put("include_diff", false);
            }
            long stepBeforeSeq = McpAccessibilityService.getUiEventSeq();
            boolean isOptional = step.optBoolean("optional", false);
            JSONObject stepRes = executeTool(stepTool, execStepArgs, authCtx);
            boolean stepErr = stepRes != null && stepRes.optBoolean("isError", false);
            stepSummary.put("ok", !stepErr);
            if (!stepErr && stepRes != null) {
                try {
                    JSONArray sc = stepRes.optJSONArray("content");
                    if (sc != null && sc.length() > 0) {
                        String stxt = sc.getJSONObject(0).optString("text", "").trim();
                        if (stxt.startsWith("{")) {
                            JSONObject sObj = new JSONObject(stxt);
                            if ("a11y_clipboard_get".equals(stepTool) && sObj.has("text")) {
                                String cv = sObj.optString("text", "");
                                stepSummary.put("clipboard", cv);
                                clipboards.put(cv);
                            } else if (sObj.has("clipboard")) {
                                String cv = sObj.optString("clipboard", "");
                                stepSummary.put("clipboard", cv);
                                clipboards.put(cv);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (stepErr && isOptional) {
                stepSummary.put("skipped", true);
                if (!errorsOnly) results.put(stepSummary);
                skippedSteps++;
                continue;
            }
            if (stepErr || !errorsOnly) {
                results.put(stepSummary);
            }
            if (stepErr) {
                allOk = false;
                if (stopOnError) break;
            } else {
                completed++;
                succeededSteps++;
            }

            long waitMs = Math.max(0L, Math.min(10_000L, step.optLong("wait_ms", 0L)));
            if (waitMs > 0) {
                try {
                    Thread.sleep(waitMs);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        JSONObject out = new JSONObject();
        out.put("ok", allOk);
        out.put("completed_steps", completed);
        out.put("succeeded_steps", succeededSteps);
        out.put("skipped_steps", skippedSteps);
        out.put("total_steps", total);
        if (errorsOnly) out.put("errors_only", true);
        if (!abortReason.isEmpty()) {
            out.put("abort_reason", abortReason);
        }
        out.put("results", results);
        if (clipboards.length() > 0) {
            out.put("clipboards", clipboards);
        }
        if (returnFinalTree) {
            McpAccessibilityService svc = McpAccessibilityService.getInstance();
            if (svc != null) {
                String bWaitUntil = args != null ? args.optString("diff_wait_until", "").trim() : "";
                String bWaitGone = args != null ? args.optString("diff_wait_gone", "").trim() : "";
                if (completed > 0) {
                    if (!bWaitUntil.isEmpty() || !bWaitGone.isEmpty()) {
                        long condMax = (args != null && args.has("diff_wait_ms"))
                                ? Math.max(0L, Math.min(10_000L, args.optLong("diff_wait_ms", 3000L)))
                                : 3000L;
                        DiffWaitResult wr = waitForDiffCondition(
                                svc, McpAccessibilityService.getUiEventSeq(), bWaitUntil, bWaitGone, condMax);
                        out.put("settle_ms", wr.elapsedMs);
                        out.put("diff_wait_matched", wr.matched);
                    } else {
                        long maxW = (args != null && args.has("diff_wait_ms"))
                                ? Math.max(0L, Math.min(3000L, args.optLong("diff_wait_ms", 300L)))
                                : 300L;
                        long sMs = McpAccessibilityService.waitForUiSettle(
                                McpAccessibilityService.getUiEventSeq(), Math.min(120L, maxW), Math.min(90L, maxW), maxW);
                        out.put("settle_ms", sMs);
                    }
                }
                boolean diffInteractive = args == null || (args.has("diff_interactive_only") ? args.optBoolean("diff_interactive_only", true) : args.optBoolean("interactive_only", true));
                int batchMaxNodes = 0;
                if (args != null) {
                    if (args.has("diff_max_nodes")) batchMaxNodes = Math.max(0, args.optInt("diff_max_nodes", 0));
                    else if (args.has("max_nodes")) batchMaxNodes = Math.max(0, args.optInt("max_nodes", 0));
                }
                ScreenDiffCache.ScreenSnapshot snap = svc.dumpUiCompactSnapshot(diffInteractive);
                out.put("final_tree", ScreenDiffCache.getInstance().computeDiff(
                        authCtx != null ? authCtx.clientId : "default", snap, true, batchMaxNodes));
            }
        }
        if (!allOk && !returnFinalTree) {
            attachErrorScreenSummary(out, McpAccessibilityService.getInstance());
        }
        JSONObject res = new JSONObject();
        JSONArray content = new JSONArray();
        content.put(textContent(out.toString()));
        res.put("content", content);
        res.put("isError", !allOk);
        return res;
    }

    private static void addIncludeDiffProp(JSONObject props) throws Exception {
        props.put("include_diff", propDef("boolean", "Return compact UI diff (ui_diff) after event-driven settle wait so you can skip a separate a11y_dump (default true for MCP clients, false for local goja scripts/batch steps)."));
        props.put("diff_wait_ms", propDef("integer", "Optional max wait in ms before capturing ui_diff (0-3000 default 250, or up to 10000 default 3000 when diff_wait_until/diff_wait_gone is set)."));
        props.put("diff_wait_until", propDef("string", "Optional target text/description to wait for before capturing ui_diff. Returns ui_diff immediately as soon as it appears (early exit without waiting full settle time)."));
        props.put("diff_wait_gone", propDef("string", "Optional loading text (e.g. 'Loading…') to wait to disappear before capturing ui_diff. Returns ui_diff immediately once gone."));
        props.put("diff_interactive_only", propDef("boolean", "When true (default), ui_diff includes only clickable/editable/scrollable/checkable nodes for minimal payload/tokens. Set false to include all static text nodes."));
        props.put("diff_max_nodes", propDef("integer", "Optional max nodes/changes returned in ui_diff (alias max_nodes; 0 = unlimited, e.g. 50-120 to cap large screens with truncated=true)."));
    }

    private static void addCoordAndReturnProps(JSONObject props) throws Exception {
        props.put("screenshot_id", propDef("string", "Optional screenshot_id from a11y_screenshot to guard against screen changes"));
        props.put("coord_space", propDef("string", "Coordinate space: screen (default) | screenshot"));
        props.put("return_screenshot", propDef("boolean", "If true, capture and return a new screenshot after action succeeds"));
        addIncludeDiffProp(props);
    }

    private static JSONObject propDef(String type, String desc) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", type);
        o.put("description", desc);
        return o;
    }

    private static JSONObject toolDef(String name, String desc, JSONObject props) throws Exception {
        if (props != null && !props.has("finish") && !"a11y_release".equals(name)) {
            props.put("finish", propDef("boolean", "Optional. Set true on the final step to release screen lock, stop edge glow, flash VD pill, play completion cue, and auto-skip trailing ui_diff unless include_diff=true."));
            if (!props.has("close_vd")) {
                props.put("close_vd", propDef("boolean", "Optional (Full only). When true with finish=true, closes the Virtual Display in the background right after this final action succeeds so you skip a separate a11y_virtual_display_close round-trip."));
            }
        }
        JSONObject schema = new JSONObject();
        schema.put("type", "object");
        schema.put("properties", props);
        JSONObject t = new JSONObject();
        t.put("name", name);
        t.put("description", desc);
        t.put("inputSchema", schema);
        return t;
    }

    private JSONObject executeTool(String name, JSONObject args, AuthContext authCtx) throws Exception {
        if (!McpToolConfig.isLiteFlavor(ctx)
                && !ShizukuBridge.MODE_MAIN.equals(ShizukuBridge.getEffectiveLaunchMode(ctx))
                && VirtualDisplayOverlay.isOpen()) {
            VirtualDisplayOverlay.notifyStep(
                    ctx,
                    formatIslandStepLabel(ctx, name),
                    authCtx != null ? authCtx.clientName : null);
        }
        JSONObject resolvedNodeForTrace = null;
        if (args != null && ("a11y_click_node".equals(name) || "a11y_set_text".equals(name))) {
            McpAccessibilityService traceSvc = McpAccessibilityService.getInstance();
            if (traceSvc != null) {
                if (args.has("node_id")) {
                    resolvedNodeForTrace = traceSvc.describeNodeRef(args.optInt("node_id", -1));
                }
                if ("a11y_set_text".equals(name)) {
                    int nId = args.has("node_id") ? args.optInt("node_id", -1) : -1;
                    String rId = args.optString("resource_id", "");
                    if (traceSvc.isPasswordTarget(nId, rId)) {
                        if (resolvedNodeForTrace == null) resolvedNodeForTrace = new JSONObject();
                        resolvedNodeForTrace.put("is_password", true);
                    }
                }
            }
        }
        Integer prevDisplayOverride = null;
        boolean hasDisplayOverride = args != null
                && args.has("display_id")
                && !args.isNull("display_id")
                && !"a11y_virtual_display_create".equals(name)
                && !"a11y_virtual_display_close".equals(name)
                && !"a11y_virtual_display_list".equals(name)
                && !"a11y_launch_app".equals(name);
        if (hasDisplayOverride) {
            Integer parsedDid = parseStrictNonNegativeInt(args.opt("display_id"));
            if (parsedDid == null || (parsedDid != 0 && !ShizukuBridge.isManagedVirtualDisplay(ctx, parsedDid))) {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error", "invalid_display_id");
                err.put("hint", "Pass display_id=0 for main display or an active ID from a11y_virtual_display_list.");
                JSONObject wrapped = new JSONObject();
                wrapped.put("isError", true);
                JSONArray c = new JSONArray();
                c.put(textContent(err.toString()));
                wrapped.put("content", c);
                return wrapped;
            }
            if (parsedDid > 0) {
                ShizukuBridge.touchExtraVdActivity(parsedDid);
                ShizukuBridge.ensureDisplayAwakeForDisplay(ctx, parsedDid);
            }
            prevDisplayOverride = McpAccessibilityService.setTargetDisplayOverride(parsedDid);
        }
        long traceStartMs = android.os.SystemClock.uptimeMillis();
        JSONObject res;
        try {
            res = executeToolInner(name, args, authCtx);
        } finally {
            if (hasDisplayOverride) {
                McpAccessibilityService.restoreTargetDisplayOverride(prevDisplayOverride);
            }
        }
        long traceDurationMs = Math.max(0L, android.os.SystemClock.uptimeMillis() - traceStartMs);
        boolean okRes = res != null && !res.optBoolean("isError", false);
        boolean isFinish = args != null && args.optBoolean("finish", false);
        if (authCtx != null) {
            boolean sessionJustFinished = false;
            if (okRes && "a11y_release".equals(name)) {
                AiTraceRecorder.markSessionFinished(ctx, authCtx.clientId);
                sessionJustFinished = true;
            } else if (AiTraceRecorder.isRecordable(name)) {
                AiTraceRecorder.recordStep(
                        ctx, authCtx.clientId, authCtx.clientName, name, args,
                        resolvedNodeForTrace, okRes && isFinish, traceDurationMs, okRes);
                sessionJustFinished = okRes && isFinish;
            } else if (okRes && isFinish) {
                AiTraceRecorder.markSessionFinished(ctx, authCtx.clientId);
                sessionJustFinished = true;
            }
            if (sessionJustFinished) {
                JSONObject sug = AiTraceRecorder.checkLatestSessionSuggestion(ctx, authCtx.clientId, 2);
                if (sug != null && res != null) {
                    try {
                        JSONArray cArr = res.optJSONArray("content");
                        if (cArr != null && cArr.length() > 0) {
                            JSONObject c0 = cArr.optJSONObject(0);
                            if (c0 != null && "text".equals(c0.optString("type", ""))) {
                                String t = c0.optString("text", "").trim();
                                if (t.startsWith("{")) {
                                    JSONObject payload = new JSONObject(t);
                                    payload.put("routine_suggestion", sug);
                                    c0.put("text", payload.toString());
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        if (isFinish && okRes) {
            String cid = authCtx != null ? authCtx.clientId : "default";
            leaseManager.release(cid);
            EdgeLightingOverlay.hide();
            boolean closeVdOnFinish = args != null && args.optBoolean("close_vd", false)
                    && !McpToolConfig.isLiteFlavor(ctx)
                    && (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0);
            if (!McpToolConfig.isLiteFlavor(ctx)) {
                VirtualDisplayOverlay.notifyCompleted();
            }
            CompletionCueHelper.play(ctx);
            if (closeVdOnFinish) {
                final Context appCtx = ctx.getApplicationContext();
                new Thread(() -> {
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    VirtualDisplayOverlay.close(appCtx);
                }, "vd-close-on-finish").start();
            }
            appendFinishedFlagToResult(res, closeVdOnFinish);
        }
        return res;
    }

    private static String formatIslandStepLabel(Context ctx, String toolName) {
        if (toolName == null || toolName.isEmpty()) return AppLanguage.wrap(ctx).getString(R.string.mcp_step_running);
        if (toolName.startsWith("a11y_")) {
            return toolName.substring(5);
        }
        return toolName;
    }

    private static void appendFinishedFlagToResult(JSONObject res, boolean vdClosing) {
        try {
            JSONArray arr = res.optJSONArray("content");
            if (arr == null || arr.length() == 0) return;
            JSONObject first = arr.optJSONObject(0);
            if (first == null) return;
            String txt = first.optString("text", "");
            if (txt.startsWith("{")) {
                JSONObject parsed = new JSONObject(txt);
                parsed.put("finished", true);
                if (vdClosing) {
                    parsed.put("vd_closing", true);
                }
                first.put("text", parsed.toString());
            }
        } catch (Exception ignored) {
        }
    }

    private JSONObject executeToolInner(String name, JSONObject args, AuthContext authCtx) throws Exception {
        JSONObject res = new JSONObject();
        JSONArray content = new JSONArray();
        if (!McpToolConfig.isToolEnabled(ctx, name)) {
            res.put("isError", true);
            content.put(textContent("Tool '" + name + "' is disabled in app settings."));
            res.put("content", content);
            return res;
        }
        if ("a11y_batch".equals(name)) {
            return executeBatch(args, authCtx);
        }
        if ("a11y_release".equals(name)) {
            boolean released = leaseManager.release(authCtx != null ? authCtx.clientId : "default");
            EdgeLightingOverlay.hide();
            if (!McpToolConfig.isLiteFlavor(ctx)) {
                VirtualDisplayOverlay.notifyCompleted();
            }
            CompletionCueHelper.play(ctx);
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("released", released);
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        if (needsShizukuBind(name)) {
            ShellBackendRegistry.get().ensureBoundBeforeAction(ctx, 2500L);
        }
        if (needsVirtualDisplayAwake(name)) {
            ShellBackendRegistry.get().ensureDisplayAwakeForVd(ctx);
        }
        JSONObject sysRes = executeSystemAndScheduleTools(name, args, authCtx, res, content);
        if (sysRes != null) {
            return sysRes;
        }
        JSONObject devRes = executeDeviceAndAutomationTools(name, args, authCtx, res, content);
        if (devRes != null) {
            return devRes;
        }
        if ("a11y_launch_app".equals(name)) {
            String pkg = args.optString("package_name", "").trim();
            if (pkg.isEmpty()) {
                pkg = args.optString("package", "").trim();
            }
            if (pkg.isEmpty()) {
                pkg = args.optString("pkg", "").trim();
            }
            if (pkg.isEmpty()) {
                pkg = args.optString("query", args.optString("app", "")).trim();
            }
            if (!pkg.isEmpty() && !pkg.contains(".")) {
                try {
                    JSONObject appList = DeviceControlHelper.listApps(ctx, pkg, true, 5);
                    JSONArray apps = appList.optJSONArray("apps");
                    if (apps != null && apps.length() > 0) {
                        String resolved = apps.optJSONObject(0).optString("package_name", "").trim();
                        if (!resolved.isEmpty()) {
                            pkg = resolved;
                        }
                    }
                } catch (Throwable ignored) {}
            }
            String act = args.optString("activity", "");
            if (pkg.isEmpty()) {
                JSONObject errOut = new JSONObject();
                errOut.put("ok", false);
                errOut.put("error", "missing_package_name");
                errOut.put("hint", AppLanguage.wrap(ctx).getString(R.string.mcp_missing_package_hint));
                content.put(textContent(errOut.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            if (!AppAccessConfig.isAppAllowed(ctx, pkg)) {
                content.put(textContent(AppAccessConfig.buildBlockedMessage(ctx, pkg.trim(), false)));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            String mode = ShizukuBridge.getEffectiveLaunchMode(ctx);
            boolean useVd = !ShizukuBridge.MODE_MAIN.equals(mode);
            int timeoutMs = Math.max(500, Math.min(10_000, args.optInt("timeout_ms", 3000)));
            // Always follow the user's app UI window visibility setting (ON/pill/bubble/OFF)
            Boolean showOverride = null;
            boolean effectiveShowWindow = ShizukuBridge.isVdShowWindow(ctx);
            int userId = (args.has("user_id") && !args.isNull("user_id")) ? args.optInt("user_id", -1) : -1;
            int requestedDisplayId = -1;
            if (args.has("display_id") && !args.isNull("display_id")) {
                Integer parsedDid = parseStrictNonNegativeInt(args.opt("display_id"));
                if (parsedDid == null || (parsedDid > 0 && !ShizukuBridge.isManagedVirtualDisplay(ctx, parsedDid))) {
                    JSONObject errOut = new JSONObject();
                    errOut.put("ok", false);
                    errOut.put("error", "invalid_display_id");
                    content.put(textContent(errOut.toString()));
                    res.put("isError", true);
                    res.put("content", content);
                    return res;
                }
                requestedDisplayId = parsedDid;
            }
            long beforeSeq = McpAccessibilityService.getUiEventSeq();
            boolean ok;
            int targetDid;
            if (requestedDisplayId == 0) {
                ok = ShizukuBridge.launchOnMainDisplay(ctx, pkg, act, userId);
                targetDid = 0;
                useVd = false;
                mode = ShizukuBridge.MODE_MAIN;
            } else if (requestedDisplayId > 0) {
                ok = ShizukuBridge.launchOnSpecificVirtualDisplay(ctx, requestedDisplayId, pkg, act, userId);
                targetDid = requestedDisplayId;
                useVd = true;
                mode = ShizukuBridge.MODE_VIRTUAL;
            } else {
                ok = launchOnConfiguredDisplay(pkg, act, showOverride, userId);
                targetDid = useVd ? ShizukuBridge.getVirtualDisplayId() : 0;
            }
            McpAccessibilityService a11y = McpAccessibilityService.getInstance();
            if (ok) {
                McpBridgeService.pulseControlling(ctx, authCtx != null ? authCtx.clientName : null);
                if (a11y != null && !useVd) {
                    EdgeLightingOverlay.pulse(a11y, true, authCtx != null ? authCtx.clientName : null, "a11y_launch_app");
                } else if (useVd && requestedDisplayId <= 0 && !pkg.trim().isEmpty()) {
                    VirtualDisplayOverlay.notifyTargetApp(ctx, pkg.trim());
                }
            }
            JSONObject out = new JSONObject();
            out.put("ok", ok);
            out.put("display_id", targetDid);
            out.put("mode", mode);
            out.put("show_window", effectiveShowWindow);
            if (useVd && !ok) {
                out.put("error", targetDid > 0 ? "launch_failed_on_vd" : "virtual_display_unavailable");
                String vdDetail = ShizukuBridge.getLastVdFailureReason();
                if (vdDetail != null && !vdDetail.isEmpty()) {
                    out.put("vd_error_detail", vdDetail);
                }
                out.put("hint", targetDid > 0
                        ? AppLanguage.wrap(ctx).getString(R.string.mcp_vd_launch_failed_hint)
                        : AppLanguage.wrap(ctx).getString(R.string.mcp_vd_unavailable_hint));
            }
            Integer prevLaunchOverride = null;
            if (requestedDisplayId >= 0) {
                prevLaunchOverride = McpAccessibilityService.setTargetDisplayOverride(requestedDisplayId);
            }
            try {
                boolean isAsync = args.optBoolean("async", false);
                if (isAsync) {
                    out.put("async", true);
                    out.put("package_name", pkg.trim());
                    out.put("launched", ok);
                    out.put("status", ok ? "launching" : "failed");
                    if (ok && a11y != null && args.optBoolean("include_diff", false)) {
                        attachPiggybackUiDiff(out, a11y, args, authCtx, beforeSeq, 150L, false);
                    }
                } else {
                    if (ok && !pkg.trim().isEmpty()) {
                        JSONObject wRes = waitForPackageArrival(a11y, pkg.trim(), timeoutMs);
                        boolean arrived = wRes.optBoolean("launched", false);
                        if (!arrived && useVd && targetDid > 0) {
                            if (requestedDisplayId > 0) {
                                ShizukuBridge.launchOnSpecificVirtualDisplay(ctx, requestedDisplayId, pkg.trim(), act, userId);
                            } else if (ShizukuBridge.getVirtualDisplayId() > 0) {
                                ShizukuBridge.launchOnVirtualDisplay(ctx, pkg.trim(), act, userId);
                            }
                            wRes = waitForPackageArrival(a11y, pkg.trim(), Math.min(2000, timeoutMs));
                            arrived = wRes.optBoolean("launched", false);
                        }
                        out.put("launched", arrived);
                        out.put("foreground_package", wRes.optString("foreground_package", ""));
                        out.put("elapsed_ms", wRes.optLong("elapsed_ms", 0L));
                        if (!arrived && useVd) {
                            boolean vdAlive = requestedDisplayId > 0
                                    ? ShizukuBridge.isManagedVirtualDisplay(ctx, requestedDisplayId)
                                    : ShizukuBridge.getVirtualDisplayId() > 0;
                            out.put("vd_alive", vdAlive);
                            out.put("hint", vdAlive
                                    ? AppLanguage.wrap(ctx).getString(R.string.mcp_vd_foreground_failed_hint)
                                    : AppLanguage.wrap(ctx).getString(R.string.mcp_vd_terminated_hint));
                        }
                    }
                    if (ok && a11y != null && args.optBoolean("wait_settled", true)) {
                        int splashCap = McpToolConfig.isPhoneUseFastModeActive(ctx) ? 600 : 1500;
                        String splashSt = a11y.waitForSplashPass(pkg.trim(), Math.min(splashCap, timeoutMs));
                        if (!"not_splash".equals(splashSt)) {
                            out.put("splash_status", splashSt);
                        }
                    }
                    if (ok && a11y != null && args.optBoolean("wait_loading", false) && !shouldIncludeDiff(args, authCtx)) {
                        String loadSt = a11y.waitForProgressBarClear(1500);
                        if (!"none".equals(loadSt)) {
                            out.put("loading_status", loadSt);
                        }
                    }
                    if (ok && a11y != null) {
                        attachPiggybackUiDiff(out, a11y, args, authCtx, beforeSeq, 300L, true);
                    }
                }
            } finally {
                if (requestedDisplayId >= 0) {
                    McpAccessibilityService.restoreTargetDisplayOverride(prevLaunchOverride);
                }
            }
            content.put(textContent(out.toString()));
            res.put("isError", !ok);
            res.put("content", content);
            return res;
        }

        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc == null && ShizukuBridge.ensureAccessibilityEnabled(ctx)) {
            svc = McpAccessibilityService.getInstance();
        }
        if (svc == null) {
            res.put("isError", true);
            content.put(textContent(AppLanguage.wrap(ctx).getString(R.string.mcp_accessibility_service_disabled)));
            res.put("content", content);
            return res;
        }
        boolean isLockScreen = "a11y_global_action".equals(name)
                && "lock_screen".equalsIgnoreCase(args.optString("action", "").trim());
        if (!isLockScreen && McpAccessibilityService.getTargetDisplayId() < 0) {
            res.put("isError", true);
            content.put(textContent(AppLanguage.wrap(ctx).getString(R.string.mcp_virtual_display_inactive)));
            res.put("content", content);
            return res;
        }
        boolean isEscapeGlobal = "a11y_global_action".equals(name)
                && isEscapeGlobalAction(args.optString("action", ""));
        if (!isEscapeGlobal) {
            String blockedPkg = AppAccessConfig.findBlockedPackage(ctx, svc.getActivePackagesOnTargetDisplay());
            if (blockedPkg != null) {
                res.put("isError", true);
                content.put(textContent(AppAccessConfig.buildBlockedMessage(ctx, blockedPkg, true)));
                res.put("content", content);
                return res;
            }
        }

        if (isLockScreen) {
            EdgeLightingOverlay.hide();
            McpBridgeService.clearControlling();
        } else {
            McpBridgeService.pulseControlling(ctx, authCtx != null ? authCtx.clientName : null);
            boolean isActionCall = "a11y_tap".equals(name)
                    || "a11y_double_tap".equals(name)
                    || "a11y_multi_tap".equals(name)
                    || "a11y_tap_sequence".equals(name)
                    || "a11y_long_press".equals(name)
                    || "a11y_swipe".equals(name)
                    || "a11y_pinch_zoom".equals(name)
                    || "a11y_click_node".equals(name)
                    || "a11y_set_text".equals(name)
                    || "a11y_global_action".equals(name);
            EdgeLightingOverlay.pulse(svc, isActionCall, authCtx != null ? authCtx.clientName : null, name);
        }

        switch (name) {
            case "a11y_dump": {
                ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
                boolean fastActive = McpToolConfig.isPhoneUseFastModeActive(ctx);
                String format = args.has("format")
                        ? args.optString("format", "json").toLowerCase(Locale.US)
                        : (fastActive ? "compact" : "json");
                boolean useDiff = args.optBoolean("diff", false) && !args.optBoolean("full", false);
                boolean interactiveOnly = args.has("interactive_only")
                        ? args.optBoolean("interactive_only", false)
                        : fastActive;
                String pkgFilter = args.optString("package_name", "").trim();
                boolean excludeSystemUi = args.has("exclude_systemui")
                        ? args.optBoolean("exclude_systemui", false)
                        : fastActive;
                int defaultCap = fastActive ? 60 : 0;
                int maxNodes = Math.max(0, args.optInt("max_nodes", args.optInt("diff_max_nodes", defaultCap)));
                if ("compact".equals(format) || useDiff || interactiveOnly) {
                    ScreenDiffCache.ScreenSnapshot snap = svc.dumpUiCompactSnapshot(
                            interactiveOnly, pkgFilter, excludeSystemUi, fastActive);
                    JSONObject diffRes = ScreenDiffCache.getInstance().computeDiff(
                            authCtx != null ? authCtx.clientId : "default", snap, useDiff, maxNodes);
                    diffRes.put("display_id", McpAccessibilityService.getTargetDisplayId());
                    diffRes.put("display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
                    if (!pkgFilter.isEmpty()) {
                        diffRes.put("package_filter", pkgFilter);
                    }
                    JSONObject diag = svc.captureLastDumpDiagnostics(diffRes.optBoolean("truncated", false));
                    if (diag != null) {
                        diffRes.put("diagnostics", diag);
                    }
                    JSONObject focus = svc.captureMinimalFocus();
                    if (focus != null) {
                        diffRes.put("focus", focus);
                    }
                    content.put(textContent(diffRes.toString()));
                } else {
                    JSONArray nodes = svc.dumpUiTree(pkgFilter, excludeSystemUi);
                    if (maxNodes > 0 && nodes.length() > maxNodes) {
                        JSONArray sliced = new JSONArray();
                        for (int i = 0; i < maxNodes; i++) {
                            sliced.put(nodes.get(i));
                        }
                        JSONObject wrapped = new JSONObject();
                        wrapped.put("nodes", sliced);
                        wrapped.put("truncated", true);
                        wrapped.put("total_nodes", nodes.length());
                        wrapped.put("shown_nodes", maxNodes);
                        if (!pkgFilter.isEmpty()) wrapped.put("package_filter", pkgFilter);
                        JSONObject diag = svc.captureLastDumpDiagnostics(true);
                        if (diag != null) wrapped.put("diagnostics", diag);
                        JSONObject focus = svc.captureMinimalFocus();
                        if (focus != null) wrapped.put("focus", focus);
                        content.put(textContent(wrapped.toString()));
                    } else {
                        content.put(textContent(nodes.toString()));
                    }
                }
                break;
            }
            case "a11y_wait_for_node": {
                ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
                String wSk = args.optString("stable_key", "").trim();
                JSONObject out;
                if (!wSk.isEmpty()) {
                    long t0 = android.os.SystemClock.uptimeMillis();
                    long timeout = Math.max(0L, Math.min(30_000L, args.optLong("timeout_ms", 5000L)));
                    long deadline = t0 + timeout;
                    boolean foundSk = svc.hasNodeWithStableKey(wSk);
                    while (!foundSk && android.os.SystemClock.uptimeMillis() < deadline) {
                        long seq = McpAccessibilityService.getUiEventSeq();
                        long rem = deadline - android.os.SystemClock.uptimeMillis();
                        if (rem <= 0L) break;
                        McpAccessibilityService.awaitUiEvent(seq, Math.min(250L, rem));
                        if (Thread.currentThread().isInterrupted()) break;
                        foundSk = svc.hasNodeWithStableKey(wSk);
                    }
                    out = new JSONObject();
                    out.put("ok", foundSk);
                    out.put("found", foundSk);
                    out.put("stable_key", wSk);
                    out.put("elapsed_ms", android.os.SystemClock.uptimeMillis() - t0);
                } else {
                    out = svc.waitForNode(
                            args.optString("text", ""),
                            args.optString("desc", ""),
                            args.optString("resource_id", ""),
                            args.optLong("timeout_ms", 5000L),
                            args.optLong("interval_ms", 300L));
                }
                boolean found = out.optBoolean("found", false);
                if (!found) {
                    attachErrorScreenSummary(out, svc);
                }
                content.put(textContent(out.toString()));
                res.put("isError", !found);
                break;
            }
            case "a11y_scroll_to": {
                ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                JSONObject out = svc.scrollToNode(
                        args.optString("text", ""),
                        args.optString("desc", ""),
                        args.optString("resource_id", ""),
                        args.optString("direction", "down"),
                        args.optInt("max_scrolls", 6));
                boolean found = out.optBoolean("found", false);
                if (found) {
                    attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                } else {
                    attachErrorScreenSummary(out, svc);
                }
                content.put(textContent(out.toString()));
                res.put("isError", !found);
                break;
            }
            case "a11y_scroll": {
                ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                JSONObject out = svc.scrollOnce(
                        args.optString("direction", "down"),
                        args.optString("resource_id", ""),
                        args.optInt("node_id", -1),
                        args.optString("stable_key", ""));
                boolean ok = out.optBoolean("ok", false);
                if (ok) {
                    attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                } else {
                    attachErrorScreenSummary(out, svc);
                }
                content.put(textContent(out.toString()));
                res.put("isError", !ok);
                break;
            }
            case "a11y_tap": {
                String ssId = args.optString("screenshot_id", "");
                String cSpace = args.optString("coord_space", "screen");
                ScreenshotHelper.CoordResult cr = ScreenshotHelper.resolveAndValidateCoords(
                        svc, authCtx.clientId, args.optDouble("x", 0), args.optDouble("y", 0), ssId, cSpace);
                if (!cr.ok) {
                    content.put(textContent(coordErrJson(cr)));
                    res.put("isError", true);
                    break;
                }
                String riskHit = svc.checkRiskAtPoint(Math.round(cr.x), Math.round(cr.y));
                if (riskHit != null) {
                    content.put(textContent(riskBlockedJson(riskHit)));
                    res.put("isError", true);
                    break;
                }
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                boolean ok = svc.tap(cr.x, cr.y);
                JSONObject out = new JSONObject();
                out.put("ok", ok);
                boolean settled = false;
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                    settled = attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                }
                content.put(textContent(out.toString()));
                if (ok && args.optBoolean("return_screenshot", false)) {
                    appendReturnScreenshot(svc, authCtx.clientId, args, content, beforeSeq, settled);
                }
                res.put("isError", !ok);
                break;
            }
            case "a11y_double_tap": {
                String ssId = args.optString("screenshot_id", "");
                String cSpace = args.optString("coord_space", "screen");
                ScreenshotHelper.CoordResult cr = ScreenshotHelper.resolveAndValidateCoords(
                        svc, authCtx.clientId, args.optDouble("x", 0), args.optDouble("y", 0), ssId, cSpace);
                if (!cr.ok) {
                    content.put(textContent(coordErrJson(cr)));
                    res.put("isError", true);
                    break;
                }
                String riskHit = svc.checkRiskAtPoint(Math.round(cr.x), Math.round(cr.y));
                if (riskHit != null) {
                    content.put(textContent(riskBlockedJson(riskHit)));
                    res.put("isError", true);
                    break;
                }
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                boolean ok = svc.doubleTap(cr.x, cr.y, args.optLong("interval_ms", 80L));
                JSONObject out = new JSONObject();
                out.put("ok", ok);
                boolean settled = false;
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                    settled = attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                }
                content.put(textContent(out.toString()));
                if (ok && args.optBoolean("return_screenshot", false)) {
                    appendReturnScreenshot(svc, authCtx.clientId, args, content, beforeSeq, settled);
                }
                res.put("isError", !ok);
                break;
            }
            case "a11y_multi_tap": {
                int reqCount = Math.max(1, Math.min(100, args.optInt("count", 3)));
                int done = svc.multiTap(
                        (float) args.optDouble("x", 0),
                        (float) args.optDouble("y", 0),
                        reqCount,
                        args.optLong("interval_ms", 80L));
                boolean ok = done > 0;
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                }
                content.put(textContent("{\"ok\":" + ok + ",\"count\":" + done + ",\"requested\":" + reqCount + "}"));
                res.put("isError", !ok);
                break;
            }
            case "a11y_tap_sequence": {
                JSONArray steps = args.optJSONArray("steps");
                int total = steps != null ? Math.min(100, steps.length()) : 0;
                int done = svc.tapSequence(steps);
                boolean ok = total > 0 && done > 0;
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                }
                content.put(textContent("{\"ok\":" + ok + ",\"completed_steps\":" + done + ",\"total_steps\":" + total + "}"));
                res.put("isError", !ok);
                break;
            }
            case "a11y_long_press": {
                String ssId = args.optString("screenshot_id", "");
                String cSpace = args.optString("coord_space", "screen");
                ScreenshotHelper.CoordResult cr = ScreenshotHelper.resolveAndValidateCoords(
                        svc, authCtx.clientId, args.optDouble("x", 0), args.optDouble("y", 0), ssId, cSpace);
                if (!cr.ok) {
                    content.put(textContent(coordErrJson(cr)));
                    res.put("isError", true);
                    break;
                }
                String riskHit = svc.checkRiskAtPoint(Math.round(cr.x), Math.round(cr.y));
                if (riskHit != null) {
                    content.put(textContent(riskBlockedJson(riskHit)));
                    res.put("isError", true);
                    break;
                }
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                boolean ok = svc.longPress(cr.x, cr.y, args.optLong("duration_ms", 700L));
                JSONObject out = new JSONObject();
                out.put("ok", ok);
                boolean settled = false;
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                    settled = attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                }
                content.put(textContent(out.toString()));
                if (ok && args.optBoolean("return_screenshot", false)) {
                    appendReturnScreenshot(svc, authCtx.clientId, args, content, beforeSeq, settled);
                }
                res.put("isError", !ok);
                break;
            }
            case "a11y_swipe": {
                String ssId = args.optString("screenshot_id", "");
                String cSpace = args.optString("coord_space", "screen");
                ScreenshotHelper.CoordResult cr1 = ScreenshotHelper.resolveAndValidateCoords(
                        svc, authCtx.clientId, args.optDouble("x1", 0), args.optDouble("y1", 0), ssId, cSpace);
                if (!cr1.ok) {
                    content.put(textContent(coordErrJson(cr1)));
                    res.put("isError", true);
                    break;
                }
                ScreenshotHelper.CoordResult cr2 = ScreenshotHelper.resolveAndValidateCoords(
                        svc, authCtx.clientId, args.optDouble("x2", 0), args.optDouble("y2", 0), ssId, cSpace);
                if (!cr2.ok) {
                    content.put(textContent(coordErrJson(cr2)));
                    res.put("isError", true);
                    break;
                }
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                boolean ok = svc.swipe(cr1.x, cr1.y, cr2.x, cr2.y, args.optLong("duration_ms", 300L));
                JSONObject out = new JSONObject();
                out.put("ok", ok);
                boolean settled = false;
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                    settled = attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                }
                content.put(textContent(out.toString()));
                if (ok && args.optBoolean("return_screenshot", false)) {
                    appendReturnScreenshot(svc, authCtx.clientId, args, content, beforeSeq, settled);
                }
                res.put("isError", !ok);
                break;
            }
            case "a11y_pinch_zoom": {
                String ssId = args.optString("screenshot_id", "");
                String cSpace = args.optString("coord_space", "screen");
                ScreenshotHelper.CoordResult cr = ScreenshotHelper.resolveAndValidateCoords(
                        svc, authCtx.clientId, args.optDouble("cx", 540), args.optDouble("cy", 1000), ssId, cSpace);
                if (!cr.ok) {
                    content.put(textContent(coordErrJson(cr)));
                    res.put("isError", true);
                    break;
                }
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                boolean ok = svc.pinchZoom(
                        cr.x,
                        cr.y,
                        (float) args.optDouble("scale", 1.5),
                        (float) args.optDouble("distance_px", 260),
                        args.optLong("duration_ms", 350L));
                JSONObject out = new JSONObject();
                out.put("ok", ok);
                boolean settled = false;
                if (ok) {
                    settled = attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                }
                content.put(textContent(out.toString()));
                if (ok && args.optBoolean("return_screenshot", false)) {
                    appendReturnScreenshot(svc, authCtx.clientId, args, content, beforeSeq, settled);
                }
                res.put("isError", !ok);
                break;
            }
            case "a11y_click_node": {
                if (SensitiveActionGuard.isEnabled(ctx)) {
                    String candidateLabel = args.optString("text", "");
                    if (candidateLabel.isEmpty()) candidateLabel = args.optString("desc", "");
                    if (candidateLabel.isEmpty() && args.has("node_id")) {
                        candidateLabel = svc.getNodeLabelForConfirm(args.optInt("node_id", -1));
                    }
                    String sensKw = SensitiveActionGuard.matchSensitiveKeyword(candidateLabel);
                    if (sensKw != null) {
                        String cname = authCtx != null ? authCtx.clientName : "MCP AI";
                        boolean approved = SensitiveActionGuard.requestUserApproval(ctx, candidateLabel, sensKw, cname);
                        if (!approved) {
                            JSONObject dec = new JSONObject();
                            dec.put("ok", false);
                            dec.put("error_code", "user_declined");
                            dec.put("keyword", sensKw);
                            dec.put("error", "User declined sensitive action confirmation.");
                            content.put(textContent(dec.toString()));
                            res.put("isError", true);
                            break;
                        }
                    }
                }
                boolean fallbackTap = args.optBoolean("fallback_tap", true);
                boolean returnClipboard = args.optBoolean("return_clipboard", false);
                String prevClipboard = returnClipboard ? readClipboardTextSafe() : null;
                if (args.has("node_id")) {
                    int nodeId = args.optInt("node_id", -1);
                    String riskHit = svc.checkRiskForNodeId(nodeId);
                    if (riskHit != null) {
                        content.put(textContent(riskBlockedJson(riskHit)));
                        res.put("isError", true);
                        break;
                    }
                    long beforeSeq = McpAccessibilityService.getUiEventSeq();
                    McpAccessibilityService.NodeActionResult nr = svc.clickNodeById(nodeId, fallbackTap);
                    if (nr.ok) {
                        scheduleVirtualDisplayPinCheck();
                        JSONObject out = new JSONObject();
                        out.put("ok", true);
                        out.put("node_id", nodeId);
                        boolean didDiff = attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                        attachClipboardIfRequested(out, args, prevClipboard, didDiff);
                        content.put(textContent(out.toString()));
                    } else if (nr.stale) {
                        JSONObject errObj = new JSONObject();
                        errObj.put("ok", false);
                        errObj.put("error_code", nr.errorCode);
                        errObj.put("error", nr.errorMessage);
                        ScreenDiffCache.ScreenSnapshot snap = svc.dumpUiCompactSnapshot();
                        errObj.put("latest_tree", ScreenDiffCache.getInstance().computeDiff(
                                authCtx != null ? authCtx.clientId : "default", snap, false));
                        content.put(textContent(errObj.toString()));
                        res.put("isError", true);
                    } else {
                        content.put(textContent("{\"ok\":false,\"error\":\"" + nr.errorMessage + "\"}"));
                        res.put("isError", true);
                    }
                    break;
                }
                String qSk = args.optString("stable_key", "").trim();
                if (!qSk.isEmpty()) {
                    long waitMs = Math.max(0L, Math.min(15_000L, args.optLong("wait_ms", 0L)));
                    String riskHit = svc.checkRiskForStableKey(qSk);
                    if (riskHit != null) {
                        content.put(textContent(riskBlockedJson(riskHit)));
                        res.put("isError", true);
                        break;
                    }
                    long beforeSeq = McpAccessibilityService.getUiEventSeq();
                    McpAccessibilityService.NodeActionResult nr = svc.clickNodeByStableKey(qSk, fallbackTap);
                    long waitedMs = 0L;
                    if (!nr.ok && waitMs > 0L) {
                        long w0 = android.os.SystemClock.uptimeMillis();
                        long dl = w0 + waitMs;
                        while (!nr.ok && android.os.SystemClock.uptimeMillis() < dl) {
                            long sq = McpAccessibilityService.getUiEventSeq();
                            long rem = dl - android.os.SystemClock.uptimeMillis();
                            if (rem <= 0L) break;
                            McpAccessibilityService.awaitUiEvent(sq, Math.min(250L, rem));
                            if (Thread.currentThread().isInterrupted()) break;
                            beforeSeq = McpAccessibilityService.getUiEventSeq();
                            nr = svc.clickNodeByStableKey(qSk, fallbackTap);
                        }
                        waitedMs = android.os.SystemClock.uptimeMillis() - w0;
                    }
                    JSONObject out = new JSONObject();
                    out.put("ok", nr.ok);
                    out.put("stable_key", qSk);
                    if (waitedMs > 0L) out.put("waited_ms", waitedMs);
                    if (nr.ok) {
                        scheduleVirtualDisplayPinCheck();
                        boolean didDiff = attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                        attachClipboardIfRequested(out, args, prevClipboard, didDiff);
                    } else {
                        out.put("error_code", nr.errorCode);
                        out.put("error", nr.errorMessage);
                        attachErrorScreenSummary(out, svc);
                    }
                    content.put(textContent(out.toString()));
                    res.put("isError", !nr.ok);
                    break;
                }
                String qText = args.optString("text", "");
                String qDesc = args.optString("desc", "");
                String qRes = args.optString("resource_id", "");
                int matchIndex = args.optInt("match_index", 0);
                long waitMs = Math.max(0L, Math.min(15_000L, args.optLong("wait_ms", 0L)));
                String riskHit = svc.checkRiskForQuery(qText, qDesc, qRes);
                if (riskHit != null) {
                    content.put(textContent(riskBlockedJson(riskHit)));
                    res.put("isError", true);
                    break;
                }
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                McpAccessibilityService.ClickMatchResult cmr = svc.clickNodeWithIndex(qText, qDesc, qRes, fallbackTap, matchIndex);
                boolean ok = cmr.ok;
                long waitedMs = 0L;
                if (!ok && !cmr.outOfRange && waitMs > 0L) {
                    JSONObject wRes = svc.waitForNode(qText, qDesc, qRes, waitMs, 250L);
                    waitedMs = wRes.optLong("elapsed_ms", 0L);
                    if (wRes.optBoolean("found", false)) {
                        String riskHit2 = svc.checkRiskForQuery(qText, qDesc, qRes);
                        if (riskHit2 != null) {
                            content.put(textContent(riskBlockedJson(riskHit2)));
                            res.put("isError", true);
                            break;
                        }
                        beforeSeq = McpAccessibilityService.getUiEventSeq();
                        cmr = svc.clickNodeWithIndex(qText, qDesc, qRes, fallbackTap, matchIndex);
                        ok = cmr.ok;
                    }
                }
                JSONObject out = new JSONObject();
                out.put("ok", ok);
                out.put("matched_count", cmr.matchedCount);
                if (matchIndex != 0 || cmr.matchedCount > 1) {
                    out.put("match_index", cmr.matchIndex);
                }
                if (cmr.outOfRange) {
                    out.put("error_code", "match_index_out_of_range");
                    out.put("error", "match_index " + cmr.matchIndex + " is out of range for " + cmr.matchedCount + " matches.");
                    if (cmr.candidates != null) {
                        out.put("candidates", cmr.candidates);
                    }
                }
                if (waitedMs > 0L) {
                    out.put("waited_ms", waitedMs);
                }
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                    boolean didDiff = attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                    attachClipboardIfRequested(out, args, prevClipboard, didDiff);
                } else {
                    attachErrorScreenSummary(out, svc);
                }
                content.put(textContent(out.toString()));
                res.put("isError", !ok);
                break;
            }
            case "a11y_set_text": {
                boolean submit = args.optBoolean("submit", false);
                String inputText = args.optString("text", "");
                if (RiskGuard.isEnabled(ctx)) {
                    String hit = RiskGuard.classifyText(inputText);
                    if (hit != null) {
                        content.put(textContent(riskBlockedJson(hit)));
                        res.put("isError", true);
                        break;
                    }
                }
                if (args.has("node_id")) {
                    int nodeId = args.optInt("node_id", -1);
                    String riskHit = svc.checkRiskForNodeId(nodeId);
                    if (riskHit != null) {
                        content.put(textContent(riskBlockedJson(riskHit)));
                        res.put("isError", true);
                        break;
                    }
                    long beforeSeq = McpAccessibilityService.getUiEventSeq();
                    McpAccessibilityService.NodeActionResult nr = svc.setTextById(
                            nodeId, args.optString("text", ""), submit);
                    if (nr.ok) {
                        if (submit) scheduleVirtualDisplayPinCheck();
                        JSONObject out = new JSONObject();
                        out.put("ok", true);
                        out.put("node_id", nodeId);
                        long[] seqRef = new long[] { beforeSeq };
                        boolean finalOk = true;
                        if (hasThenClickArgs(args)) {
                            finalOk = executeThenClick(svc, args, out, seqRef);
                        }
                        if (finalOk) {
                            attachPiggybackUiDiff(out, svc, args, authCtx, seqRef[0]);
                        }
                        content.put(textContent(out.toString()));
                        res.put("isError", !finalOk);
                    } else if (nr.stale) {
                        JSONObject errObj = new JSONObject();
                        errObj.put("ok", false);
                        errObj.put("error_code", nr.errorCode);
                        errObj.put("error", nr.errorMessage);
                        ScreenDiffCache.ScreenSnapshot snap = svc.dumpUiCompactSnapshot();
                        errObj.put("latest_tree", ScreenDiffCache.getInstance().computeDiff(
                                authCtx != null ? authCtx.clientId : "default", snap, false));
                        content.put(textContent(errObj.toString()));
                        res.put("isError", true);
                    } else {
                        content.put(textContent("{\"ok\":false,\"error\":\"" + nr.errorMessage + "\"}"));
                        res.put("isError", true);
                    }
                    break;
                }
                String stSk = args.optString("stable_key", "").trim();
                if (!stSk.isEmpty()) {
                    String riskHit = svc.checkRiskForStableKey(stSk);
                    if (riskHit != null) {
                        content.put(textContent(riskBlockedJson(riskHit)));
                        res.put("isError", true);
                        break;
                    }
                    long beforeSeq = McpAccessibilityService.getUiEventSeq();
                    McpAccessibilityService.NodeActionResult nr = svc.setTextByStableKey(stSk, inputText, submit);
                    JSONObject out = new JSONObject();
                    out.put("ok", nr.ok);
                    out.put("stable_key", stSk);
                    boolean finalOk = nr.ok;
                    if (nr.ok) {
                        if (submit) scheduleVirtualDisplayPinCheck();
                        long[] seqRef = new long[] { beforeSeq };
                        if (hasThenClickArgs(args)) {
                            finalOk = executeThenClick(svc, args, out, seqRef);
                        }
                        if (finalOk) {
                            attachPiggybackUiDiff(out, svc, args, authCtx, seqRef[0]);
                        } else {
                            attachErrorScreenSummary(out, svc);
                        }
                    } else {
                        out.put("error_code", nr.errorCode);
                        out.put("error", nr.errorMessage);
                        attachErrorScreenSummary(out, svc);
                    }
                    content.put(textContent(out.toString()));
                    res.put("isError", !finalOk);
                    break;
                }
                boolean imeFallback = args.optBoolean("ime_fallback", false);
                boolean append = args.optBoolean("append", false);
                String targetResId = args.optString("resource_id", "");
                long waitMs = Math.max(0L, Math.min(15_000L, args.optLong("wait_ms", 0L)));
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                JSONObject stOut = svc.setTextWithFallback(
                        inputText, targetResId, submit, imeFallback, append);
                boolean ok = stOut.optBoolean("ok", false);
                if (!ok && waitMs > 0L) {
                    long wStart = android.os.SystemClock.uptimeMillis();
                    long wDeadline = wStart + waitMs;
                    while (!ok && android.os.SystemClock.uptimeMillis() < wDeadline) {
                        long seqBefore = McpAccessibilityService.getUiEventSeq();
                        long rem = wDeadline - android.os.SystemClock.uptimeMillis();
                        if (rem <= 0L) break;
                        McpAccessibilityService.awaitUiEvent(seqBefore, Math.min(300L, rem));
                        if (Thread.currentThread().isInterrupted()) break;
                        beforeSeq = McpAccessibilityService.getUiEventSeq();
                        stOut = svc.setTextWithFallback(inputText, targetResId, submit, imeFallback, append);
                        ok = stOut.optBoolean("ok", false);
                    }
                    stOut.put("waited_ms", android.os.SystemClock.uptimeMillis() - wStart);
                }
                if (ok) {
                    if (submit) scheduleVirtualDisplayPinCheck();
                    long[] seqRef = new long[] { beforeSeq };
                    if (hasThenClickArgs(args)) {
                        ok = executeThenClick(svc, args, stOut, seqRef);
                    }
                    if (ok) {
                        attachPiggybackUiDiff(stOut, svc, args, authCtx, seqRef[0]);
                    }
                }
                if (!ok) {
                    attachErrorScreenSummary(stOut, svc);
                }
                content.put(textContent(stOut.toString()));
                res.put("isError", !ok);
                break;
            }
            case "a11y_read_list": {
                ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
                JSONObject out = svc.readList(args);
                content.put(textContent(out.toString()));
                res.put("isError", !out.optBoolean("ok", false));
                break;
            }
            case "a11y_global_action": {
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                boolean ok = svc.performGlobal(args.optString("action", ""));
                JSONObject out = new JSONObject();
                out.put("ok", ok);
                if (ok) {
                    scheduleVirtualDisplayPinCheck();
                    attachPiggybackUiDiff(out, svc, args, authCtx, beforeSeq);
                }
                content.put(textContent(out.toString()));
                res.put("isError", !ok);
                break;
            }
            case "a11y_pixel_color": {
                JSONObject pxOut = ScreenshotHelper.samplePixelColors(ctx, svc, args);
                res.put("isError", !pxOut.optBoolean("ok", false));
                content.put(textContent(pxOut.toString()));
                break;
            }
            case "a11y_screenshot": {
                ScreenshotHelper.CaptureResult cap = ScreenshotHelper.captureAndProcess(
                        ctx, svc, authCtx.clientId, args);
                if (!cap.ok) {
                    res.put("isError", true);
                    JSONObject err = new JSONObject();
                    err.put("ok", false);
                    err.put("error_code", cap.errorCode);
                    err.put("error", cap.errorMessage);
                    content.put(textContent(err.toString()));
                } else {
                    boolean wantReturnImage = args == null || args.optBoolean("return_image", true);
                    if (wantReturnImage && cap.base64 != null && !cap.base64.isEmpty()) {
                        JSONObject img = new JSONObject();
                        img.put("type", "image");
                        img.put("data", cap.base64);
                        img.put("mimeType", cap.mimeType);
                        content.put(img);
                    }
                    JSONObject meta = screenshotMetaJson(cap.context);
                    meta.put("ok", true);
                    if (cap.savedPath != null && !cap.savedPath.isEmpty()) {
                        meta.put("saved_path", cap.savedPath);
                        meta.put("width", cap.savedWidth);
                        meta.put("height", cap.savedHeight);
                        meta.put("bytes", cap.savedBytes);
                        meta.put("format", cap.savedFormat);
                    } else if (cap.saveError != null && !cap.saveError.isEmpty()) {
                        meta.put("save_error", cap.saveError);
                    }
                    if (args != null && args.optBoolean("ocr", false)) {
                        String ocrLang = args.optString("ocr_lang", "kor+eng");
                        JSONObject ocrRes;
                        if (cap.savedPath != null && !cap.savedPath.isEmpty()) {
                            ocrRes = VisionAndMediaToolsHelper.runOcrIfAvailable(ctx, cap.savedPath, false, ocrLang, null, cap.context);
                        } else if (cap.base64 != null && !cap.base64.isEmpty()) {
                            byte[] rawBytes = android.util.Base64.decode(cap.base64, android.util.Base64.DEFAULT);
                            ocrRes = VisionAndMediaToolsHelper.runOcrOnBytes(ctx, rawBytes, ocrLang, cap.context);
                        } else {
                            ocrRes = new JSONObject();
                            ocrRes.put("ok", false);
                            ocrRes.put("error", "No captured image bytes available for OCR");
                        }
                        meta.put("ocr", ocrRes);
                    }
                    content.put(textContent(meta.toString()));
                }
                break;
            }
            default:
                res.put("isError", true);
                content.put(textContent("Unknown tool: " + name));
                break;
        }
        res.put("content", content);
        return res;
    }

    private JSONObject executeSystemAndScheduleTools(
            String name, JSONObject args, AuthContext authCtx, JSONObject res, JSONArray content) throws Exception {
        if ("a11y_get_notifications".equals(name)) {
            McpNotificationListenerService nSvc = McpNotificationListenerService.getInstance();
            if (nSvc == null) {
                res.put("isError", true);
                content.put(textContent(buildNotifUnavailableJson()));
                res.put("content", content);
                return res;
            }
            JSONArray notis = nSvc.getActiveNotificationsJson(
                    args.optString("package_name", ""),
                    args.optInt("limit", 50));
            content.put(textContent(notis.toString()));
            res.put("content", content);
            return res;
        }
        if ("a11y_wait_for_notification".equals(name)) {
            McpNotificationListenerService nSvc = McpNotificationListenerService.getInstance();
            if (nSvc == null) {
                res.put("isError", true);
                content.put(textContent(buildNotifUnavailableJson()));
                res.put("content", content);
                return res;
            }
            JSONObject out = nSvc.waitForNotification(
                    args.optString("package_name", ""),
                    args.optString("text", ""),
                    args.optString("title", ""),
                    args.optLong("timeout_ms", 10_000L),
                    args.optBoolean("include_existing", true));
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        if ("a11y_notification_trigger_list".equals(name)) {
            JSONObject out = new JSONObject();
            JSONArray arr = new JSONArray();
            for (NotificationTriggerStore.Trigger t : NotificationTriggerStore.list(ctx)) {
                arr.put(t.toJson());
            }
            out.put("ok", true);
            out.put("count", arr.length());
            out.put("triggers", arr);
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        if ("a11y_notification_trigger_save".equals(name)) {
            JSONObject out = NotificationTriggerStore.saveTrigger(
                    ctx,
                    args.optString("id", ""),
                    args.optString("name", ""),
                    args.optString("automation_id", ""),
                    args.optString("package_name", ""),
                    args.optString("title", ""),
                    args.optString("text", ""),
                    args.optBoolean("one_shot", false),
                    args.optBoolean("enabled", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_notification_trigger_delete".equals(name)) {
            boolean removed = NotificationTriggerStore.delete(ctx, args.optString("id", ""));
            JSONObject out = new JSONObject();
            out.put("ok", removed);
            out.put("id", args.optString("id", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !removed);
            res.put("content", content);
            return res;
        }
        if ("a11y_trigger_list".equals(name)) {
            JSONObject out = new JSONObject();
            JSONArray arr = new JSONArray();
            String filterType = args.optString("trigger_type", "").trim();
            for (NotificationTriggerStore.Trigger t : NotificationTriggerStore.listByType(ctx, filterType)) {
                arr.put(t.toJson());
            }
            out.put("ok", true);
            out.put("count", arr.length());
            out.put("triggers", arr);
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        if ("a11y_trigger_save".equals(name)) {
            JSONObject out = NotificationTriggerStore.saveUnifiedTrigger(ctx, args);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_trigger_delete".equals(name)) {
            boolean removed = NotificationTriggerStore.delete(ctx, args.optString("id", ""));
            JSONObject out = new JSONObject();
            out.put("ok", removed);
            out.put("id", args.optString("id", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !removed);
            res.put("content", content);
            return res;
        }
        if ("a11y_notification_click".equals(name)) {
            McpNotificationListenerService nSvc = McpNotificationListenerService.getInstance();
            if (nSvc == null) {
                res.put("isError", true);
                content.put(textContent(buildNotifUnavailableJson()));
                res.put("content", content);
                return res;
            }
            JSONObject out = nSvc.clickNotification(
                    args.optString("key", ""),
                    args.optBoolean("dismiss", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_notification_action".equals(name)) {
            String replyText = args.optString("reply_text", "");
            if (RiskGuard.isEnabled(ctx) && !replyText.isEmpty()) {
                String hit = RiskGuard.classifyText(replyText);
                if (hit != null) {
                    res.put("isError", true);
                    content.put(textContent(riskBlockedJson(hit)));
                    res.put("content", content);
                    return res;
                }
            }
            McpNotificationListenerService nSvc = McpNotificationListenerService.getInstance();
            if (nSvc == null) {
                res.put("isError", true);
                content.put(textContent(buildNotifUnavailableJson()));
                res.put("content", content);
                return res;
            }
            JSONObject out = nSvc.performNotificationAction(
                    args.optString("key", ""),
                    args.has("action_index") ? args.optInt("action_index", 0) : -1,
                    args.optString("action_title", ""),
                    args.optString("reply_text", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_cancel_notification".equals(name)) {
            McpNotificationListenerService nSvc = McpNotificationListenerService.getInstance();
            if (nSvc == null) {
                res.put("isError", true);
                content.put(textContent(buildNotifUnavailableJson()));
                res.put("content", content);
                return res;
            }
            JSONObject out = nSvc.cancelNotificationByKey(
                    args.optString("key", ""),
                    args.optBoolean("all", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_clipboard_get".equals(name)) {
            JSONObject out = DeviceControlHelper.getClipboard(ctx);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_clipboard_set".equals(name)) {
            JSONObject out = DeviceControlHelper.setClipboard(ctx, args.optString("text", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_list_apps".equals(name)) {
            JSONObject out = DeviceControlHelper.listApps(
                    ctx,
                    args.optString("query", ""),
                    args.optBoolean("include_system", false),
                    args.optInt("limit", 100));
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        if ("a11y_webview".equals(name)) {
            JSONObject wvOut = DomWebViewHelper.handle(ctx, args);
            content.put(textContent(wvOut.toString()));
            res.put("isError", !wvOut.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_open_url".equals(name)) {
            String url = args.optString("url", "").trim();
            if (url.isEmpty()) {
                JSONObject errOut = new JSONObject();
                errOut.put("ok", false);
                errOut.put("error", "missing_url");
                errOut.put("hint", AppLanguage.wrap(ctx).getString(R.string.mcp_missing_url_hint));
                content.put(textContent(errOut.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            if (RiskGuard.isEnabled(ctx)) {
                String hit = RiskGuard.classifyUrl(url);
                if (hit != null) {
                    res.put("isError", true);
                    content.put(textContent(riskBlockedJson(hit)));
                    res.put("content", content);
                    return res;
                }
            }
            String pkg = args.optString("package_name", "").trim();
            if (pkg.isEmpty()) {
                pkg = args.optString("package", "").trim();
            }
            String waitPkg = args.optString("wait_package", "").trim();
            int timeoutMs = Math.max(500, Math.min(10_000, args.optInt("timeout_ms", 3000)));
            if (!waitPkg.isEmpty() && !AppAccessConfig.isAppAllowed(ctx, waitPkg)) {
                content.put(textContent(AppAccessConfig.buildBlockedMessage(ctx, waitPkg, false)));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            String resolvedPkg = AppAccessConfig.resolveUrlTargetPackage(ctx, url, pkg);
            if (!resolvedPkg.isEmpty() && !AppAccessConfig.isAppAllowed(ctx, resolvedPkg)) {
                content.put(textContent(AppAccessConfig.buildBlockedMessage(ctx, resolvedPkg, false)));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            String mode = ShizukuBridge.getEffectiveLaunchMode(ctx);
            boolean useVd = !ShizukuBridge.MODE_MAIN.equals(mode);
            // Always follow the user's app UI window visibility setting (ON/pill/bubble/OFF)
            Boolean showOverride = null;
            boolean effectiveShowWindow = ShizukuBridge.isVdShowWindow(ctx);
            long beforeSeq = McpAccessibilityService.getUiEventSeq();
            boolean ok = openUrlOnConfiguredDisplay(url, pkg, showOverride);
            McpAccessibilityService a11y = McpAccessibilityService.getInstance();
            if (ok) {
                McpBridgeService.pulseControlling(ctx, authCtx != null ? authCtx.clientName : null);
                if (a11y != null && !useVd) {
                    EdgeLightingOverlay.pulse(a11y, true, authCtx != null ? authCtx.clientName : null, "a11y_open_url");
                } else if (useVd && !pkg.trim().isEmpty()) {
                    VirtualDisplayOverlay.notifyTargetApp(ctx, pkg.trim());
                }
            }
            int targetDid = useVd ? ShizukuBridge.getVirtualDisplayId() : 0;
            JSONObject out = new JSONObject();
            out.put("ok", ok);
            out.put("display_id", targetDid);
            out.put("mode", mode);
            out.put("show_window", effectiveShowWindow);
            if (useVd && !ok) {
                out.put("error", targetDid > 0 ? "launch_failed_on_vd" : "virtual_display_unavailable");
                String vdDetail = ShizukuBridge.getLastVdFailureReason();
                if (vdDetail != null && !vdDetail.isEmpty()) {
                    out.put("vd_error_detail", vdDetail);
                }
                out.put("hint", targetDid > 0
                        ? AppLanguage.wrap(ctx).getString(R.string.mcp_vd_launch_failed_hint)
                        : AppLanguage.wrap(ctx).getString(R.string.mcp_vd_unavailable_hint));
            }
            boolean isAsync = args.optBoolean("async", false);
            if (isAsync) {
                out.put("async", true);
                out.put("url", url);
                out.put("launched", ok);
                out.put("status", ok ? "opening" : "failed");
                if (ok && a11y != null && args.optBoolean("include_diff", false)) {
                    attachPiggybackUiDiff(out, a11y, args, authCtx, beforeSeq, 150L, false);
                }
            } else {
                if (ok && !waitPkg.isEmpty()) {
                    JSONObject wRes = waitForPackageArrival(a11y, waitPkg, timeoutMs);
                    out.put("launched", wRes.optBoolean("launched", false));
                    out.put("foreground_package", wRes.optString("foreground_package", ""));
                    out.put("elapsed_ms", wRes.optLong("elapsed_ms", 0L));
                }
                if (ok && a11y != null && args.optBoolean("wait_settled", true)) {
                    String splashTarget = !waitPkg.isEmpty() ? waitPkg : resolvedPkg;
                    int splashCap = McpToolConfig.isPhoneUseFastModeActive(ctx) ? 600 : 1500;
                    String splashSt = a11y.waitForSplashPass(splashTarget, Math.min(splashCap, timeoutMs));
                    if (!"not_splash".equals(splashSt)) {
                        out.put("splash_status", splashSt);
                    }
                }
                if (ok && a11y != null && args.optBoolean("wait_loading", false) && !shouldIncludeDiff(args, authCtx)) {
                    String loadSt = a11y.waitForProgressBarClear(1500);
                    if (!"none".equals(loadSt)) {
                        out.put("loading_status", loadSt);
                    }
                }
                if (ok && a11y != null) {
                    attachPiggybackUiDiff(out, a11y, args, authCtx, beforeSeq, 300L, true);
                }
            }
            content.put(textContent(out.toString()));
            res.put("isError", !ok);
            res.put("content", content);
            return res;
        }
        if ("a11y_virtual_display_visibility".equals(name)) {
            JSONObject out = new JSONObject();
            if (McpToolConfig.isLiteFlavor(ctx)) {
                out.put("ok", false);
                out.put("error", "Virtual display is only supported in Full build");
            } else {
                boolean visible = args.has("visible") && !args.isNull("visible")
                        ? args.optBoolean("visible")
                        : ShizukuBridge.isVdShowWindow(ctx);
                VirtualDisplayOverlay.setWindowVisible(ctx, visible, false);
                out.put("ok", true);
                out.put("visible", visible);
                out.put("virtual_display_id", ShizukuBridge.getVirtualDisplayId());
                out.put("overlay_open", VirtualDisplayOverlay.isOpen());
            }
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_virtual_display_create".equals(name)) {
            JSONObject out = new JSONObject();
            if (McpToolConfig.isLiteFlavor(ctx)) {
                out.put("ok", false);
                out.put("error", "Virtual display is only supported in Full build");
            } else {
                String label = args.optString("label", "").trim();
                boolean desktopMode = args.optBoolean("desktop_mode", false);
                int reqW = args.optInt("width", 0);
                int reqH = args.optInt("height", 0);
                int reqDpi = args.optInt("dpi", 0);
                String raw = ShizukuBridge.createExtraVirtualDisplay(ctx, reqW, reqH, reqDpi, label, desktopMode);
                try {
                    out = new JSONObject(raw);
                } catch (Exception e) {
                    out.put("ok", false);
                    out.put("error", raw);
                }
                if (!out.optBoolean("ok", false) && "Shizuku unavailable".equals(out.optString("error", ""))) {
                    out.put("hint", "Extra headless virtual displays require Shizuku (not supported on WADB-only backend).");
                }
                String launchPkg = args.optString("package_name", "").trim();
                if (out.optBoolean("ok", false) && !launchPkg.isEmpty()) {
                    int newDid = out.optInt("display_id", -1);
                    if (newDid > 0) {
                        if (!McpToolConfig.isToolEnabled(ctx, "a11y_launch_app")) {
                            out.put("launched", false);
                            out.put("launch_error", "launch_tool_disabled");
                        } else if (!AppAccessConfig.isAppAllowed(ctx, launchPkg)) {
                            out.put("launched", false);
                            out.put("launch_error", "app_blocked");
                        } else {
                            boolean launched = ShizukuBridge.launchOnSpecificVirtualDisplay(ctx, newDid, launchPkg, "", -1);
                            out.put("launched", launched);
                            out.put("package_name", launchPkg);
                        }
                    }
                }
            }
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_virtual_display_list".equals(name)) {
            JSONObject out = new JSONObject();
            if (McpToolConfig.isLiteFlavor(ctx)) {
                out.put("ok", false);
                out.put("error", "Virtual display is only supported in Full build");
            } else {
                JSONArray list = ShizukuBridge.listVirtualDisplaysOrNull(ctx);
                if (list == null) {
                    out.put("ok", false);
                    out.put("error", "shizuku_unavailable");
                    out.put("hint", "Listing extra headless virtual displays requires Shizuku (not supported on WADB-only backend).");
                } else {
                    int maxExtra = ShizukuBridge.getMaxExtraVirtualDisplays(ctx);
                    out.put("ok", true);
                    out.put("count", list.length());
                    out.put("max_extra", maxExtra);
                    out.put("max_total", maxExtra + 1);
                    out.put("displays", list);
                }
            }
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_virtual_display_close".equals(name)) {
            JSONObject out = new JSONObject();
            if (McpToolConfig.isLiteFlavor(ctx)) {
                out.put("ok", false);
                out.put("error", "Virtual display is only supported in Full build");
            } else {
                boolean closeAll = args.optBoolean("close_all", false);
                boolean hasExplicitDid = args.has("display_id") && !args.isNull("display_id");
                Integer parsedDid = hasExplicitDid ? parseStrictNonNegativeInt(args.opt("display_id")) : null;
                int primaryDid = ShizukuBridge.getVirtualDisplayId();
                if (closeAll) {
                    boolean wasPrimaryOpen = VirtualDisplayOverlay.isOpen() || primaryDid > 0;
                    int extraClosed = ShizukuBridge.destroyAllVirtualDisplays(ctx);
                    VirtualDisplayOverlay.close(ctx);
                    if (extraClosed < 0 && !wasPrimaryOpen) {
                        out.put("ok", false);
                        out.put("error", "shizuku_unavailable");
                    } else {
                        out.put("ok", true);
                        out.put("closed_all", true);
                        out.put("closed_count", Math.max(0, extraClosed));
                        if (extraClosed < 0) {
                            out.put("warning", "shizuku_unavailable_for_extra_vds");
                        }
                        out.put("overlay_open", VirtualDisplayOverlay.isOpen());
                    }
                } else if (hasExplicitDid && (parsedDid == null || parsedDid <= 0)) {
                    out.put("ok", false);
                    out.put("error", "invalid_display_id");
                } else if (parsedDid != null && parsedDid != primaryDid) {
                    boolean closed = ShizukuBridge.destroyExtraVirtualDisplay(ctx, parsedDid);
                    out.put("ok", closed);
                    out.put("display_id", parsedDid);
                    out.put("closed", closed);
                    if (!closed) {
                        out.put("error", "virtual_display_not_found");
                    }
                    JSONArray rem = ShizukuBridge.listVirtualDisplaysOrNull(ctx);
                    if (rem != null) {
                        out.put("remaining_count", rem.length());
                    }
                } else {
                    boolean wasOpen = VirtualDisplayOverlay.isOpen() || primaryDid > 0;
                    VirtualDisplayOverlay.close(ctx);
                    out.put("ok", true);
                    out.put("was_open", wasOpen);
                    out.put("previous_display_id", primaryDid);
                    out.put("closing", wasOpen);
                    out.put("overlay_open", VirtualDisplayOverlay.isOpen());
                }
            }
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_display_mode".equals(name)) {
            JSONObject out = new JSONObject();
            if (McpToolConfig.isLiteFlavor(ctx)) {
                out.put("ok", false);
                out.put("error", "Display mode switching is only supported in Full build");
            } else {
                String prevMode = ShizukuBridge.getLaunchMode(ctx);
                String reqMode = args.has("mode") && !args.isNull("mode")
                        ? args.optString("mode", "").trim().toLowerCase(Locale.US)
                        : "";
                if (reqMode.isEmpty()) {
                    out.put("ok", true);
                    out.put("mode", prevMode);
                    out.put("vd_isolate_focus", ShizukuBridge.isVdIsolateFocus(ctx));
                    out.put("virtual_display_id", ShizukuBridge.getVirtualDisplayId());
                    out.put("overlay_open", VirtualDisplayOverlay.isOpen());
                } else if (!ShizukuBridge.MODE_VIRTUAL.equals(reqMode)
                        && !ShizukuBridge.MODE_DESKTOP.equals(reqMode)
                        && !ShizukuBridge.MODE_MAIN.equals(reqMode)) {
                    out.put("ok", false);
                    out.put("error", "Invalid mode: " + reqMode + " (expected virtual, desktop, or main)");
                } else {
                    ShizukuBridge.setLaunchMode(ctx, reqMode);
                    boolean closeVd = !args.has("close_vd") || args.optBoolean("close_vd", true);
                    if (ShizukuBridge.MODE_MAIN.equals(reqMode) && closeVd) {
                        if (VirtualDisplayOverlay.isOpen()) {
                            VirtualDisplayOverlay.close(ctx);
                            try {
                                Thread.sleep(200);
                            } catch (InterruptedException ignored) {
                                Thread.currentThread().interrupt();
                            }
                        } else if (ShizukuBridge.getVirtualDisplayId() > 0) {
                            ShizukuBridge.destroyVirtualDisplay(ctx);
                        }
                    }
                    out.put("ok", true);
                    out.put("previous_mode", prevMode);
                    out.put("mode", reqMode);
                    out.put("vd_isolate_focus", ShizukuBridge.isVdIsolateFocus(ctx));
                    out.put("virtual_display_id", ShizukuBridge.getVirtualDisplayId());
                    out.put("overlay_open", VirtualDisplayOverlay.isOpen());
                }
            }
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_tool_mode".equals(name)) {
            JSONObject out = new JSONObject();
            String prevToolMode = McpToolConfig.getEffectiveToolMode(ctx);
            String reqMode = args.has("mode") && !args.isNull("mode")
                    ? args.optString("mode", "").trim().toLowerCase(Locale.US)
                    : "";
            if (reqMode.isEmpty()) {
                out.put("ok", true);
                out.put("effective_display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
                putToolModeFields(out);
            } else if ("default".equals(reqMode) || "full".equals(reqMode) || "normal".equals(reqMode) || "lite".equals(reqMode)) {
                McpToolConfig.setGatewayModeEnabled(ctx, false);
                McpToolConfig.setPhoneUseFastModeEnabled(ctx, false);
                out.put("ok", true);
                out.put("previous_tool_mode", prevToolMode);
                out.put("effective_display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
                putToolModeFields(out);
                out.put("hint", "Re-fetch tools/list to refresh available tools.");
            } else if ("fast".equals(reqMode) || "phone_use".equals(reqMode)) {
                McpToolConfig.setGatewayModeEnabled(ctx, false);
                McpToolConfig.setPhoneUseFastModeEnabled(ctx, true);
                boolean switchToMain = args.optBoolean("switch_to_main", false);
                if (!McpToolConfig.isLiteFlavor(ctx) && switchToMain
                        && !ShizukuBridge.MODE_MAIN.equals(ShizukuBridge.getEffectiveLaunchMode(ctx))) {
                    ShizukuBridge.setLaunchMode(ctx, ShizukuBridge.MODE_MAIN);
                    if (VirtualDisplayOverlay.isOpen()) {
                        VirtualDisplayOverlay.close(ctx);
                    }
                }
                out.put("ok", true);
                out.put("previous_tool_mode", prevToolMode);
                out.put("effective_display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
                putToolModeFields(out);
                out.put("note", "Fast mode (ultra-slim schema & compact UI) is active on all display modes (main, virtual, desktop).");
                out.put("hint", "Re-fetch tools/list to refresh available tools.");
            } else if ("gateway".equals(reqMode)) {
                McpToolConfig.setGatewayModeEnabled(ctx, true);
                out.put("ok", true);
                out.put("previous_tool_mode", prevToolMode);
                out.put("effective_display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
                putToolModeFields(out);
                out.put("hint", "Re-fetch tools/list to refresh available tools (3-tool gateway). You can exit gateway anytime via a11y_action(tool='a11y_set_tool_mode', args={'mode':'default'}).");
            } else {
                out.put("ok", false);
                out.put("error", "Invalid mode: " + reqMode + " (expected default, full, fast, or gateway)");
            }
            if (out.optBoolean("ok", false) && !reqMode.isEmpty()
                    && !prevToolMode.equals(McpToolConfig.getEffectiveToolMode(ctx))) {
                sessionManager.broadcastToolsListChanged();
            }
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_return_to".equals(name)) {
            JSONObject out = AutomateToolsHelper.bringAppToFront(ctx, args.optString("tab", "current"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_inspect_deeplinks".equals(name)) {
            String inspectPkg = args.optString("package_name", "").trim();
            if (!inspectPkg.isEmpty() && !AppAccessConfig.isAppAllowed(ctx, inspectPkg)) {
                content.put(textContent(AppAccessConfig.buildBlockedMessage(ctx, inspectPkg, false)));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            if (inspectPkg.isEmpty()) {
                McpAccessibilityService a11ySvc = McpAccessibilityService.getInstance();
                if (a11ySvc != null) {
                    String blocked = AppAccessConfig.findBlockedPackage(ctx, a11ySvc.getActivePackagesOnTargetDisplay());
                    if (blocked != null) {
                        content.put(textContent(AppAccessConfig.buildBlockedMessage(ctx, blocked, true)));
                        res.put("isError", true);
                        res.put("content", content);
                        return res;
                    }
                }
            }
            JSONObject out = ExtraAutomateHelper.inspectDeeplinks(
                    ctx,
                    args.optString("package_name", ""),
                    args.optBoolean("include_schemes", true),
                    args.optBoolean("include_recent_starts", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_schedule_list".equals(name)) {
            JSONObject out = new JSONObject();
            JSONArray arr = new JSONArray();
            for (ScheduledTaskStore.Task t : ScheduledTaskStore.list(ctx)) {
                arr.put(t.toJson());
            }
            out.put("ok", true);
            out.put("count", arr.length());
            out.put("tasks", arr);
            content.put(textContent(out.toString()));
            res.put("isError", false);
            res.put("content", content);
            return res;
        }
        if ("a11y_schedule_create".equals(name)) {
            JSONObject out = new JSONObject();
            ScheduledTaskStore.Task t = new ScheduledTaskStore.Task();
            t.id = ScheduledTaskStore.newTaskId();
            t.name = args.optString("name", AppLanguage.wrap(ctx).getString(R.string.mcp_scheduled_task_default_name)).trim();
            if (t.name.isEmpty()) t.name = AppLanguage.wrap(ctx).getString(R.string.mcp_scheduled_task_default_name);
            t.enabled = args.optBoolean("enabled", true);
            String reqMode = args.optString("mode", "batch");
            t.mode = ("webhook".equals(reqMode) || "automation".equals(reqMode) || "script".equals(reqMode))
                    ? reqMode : "batch";
            t.automationId = args.optString("automation_id", "").trim();
            t.scriptCode = args.optString("script_code", "");
            String st = args.optString("schedule_type", "daily");
            t.scheduleType = ("once".equals(st) || "weekly".equals(st) || "interval_min".equals(st)) ? st : "daily";
            t.hour = Math.max(0, Math.min(23, args.optInt("hour", 9)));
            t.minute = Math.max(0, Math.min(59, args.optInt("minute", 0)));
            JSONArray dArr = args.optJSONArray("days_of_week");
            if (dArr != null) {
                for (int i = 0; i < dArr.length(); i++) {
                    int d = dArr.optInt(i, 0);
                    if (d >= 1 && d <= 7 && !t.daysOfWeek.contains(d)) t.daysOfWeek.add(d);
                }
            }
            t.intervalMinutes = "interval_min".equals(t.scheduleType)
                    ? Math.max(1, args.optInt("interval_minutes", 15)) : 0;
            t.runAtMs = Math.max(0L, args.optLong("run_at_ms", 0L));
            JSONArray steps = args.optJSONArray("batch_steps");
            if ("automation".equals(t.mode) && t.automationId.isEmpty()) {
                out.put("ok", false);
                out.put("error", "automation_id is required for mode=automation");
                content.put(textContent(out.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            if ("script".equals(t.mode) && t.scriptCode.trim().isEmpty()) {
                out.put("ok", false);
                out.put("error", "script_code is required for mode=script");
                content.put(textContent(out.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            if ("batch".equals(t.mode) && (steps == null || steps.length() == 0)) {
                out.put("ok", false);
                out.put("error", "batch_steps (1..20) is required for mode=batch");
                content.put(textContent(out.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            t.batchSteps = steps != null ? steps : new JSONArray();
            t.stopOnError = args.optBoolean("stop_on_error", true);
            t.webhookUrl = args.optString("webhook_url", "");
            t.webhookPrompt = args.optString("webhook_prompt", "");
            JSONObject wp = args.optJSONObject("webhook_payload");
            t.webhookPayload = wp != null ? wp : new JSONObject();
            t.nextRunMs = ScheduledTaskStore.computeNextRunMs(t, System.currentTimeMillis());
            if (!ScheduledTaskStore.add(ctx, t)) {
                out.put("ok", false);
                out.put("error", "Maximum scheduled tasks (" + ScheduledTaskStore.MAX_TASKS + ") reached");
                content.put(textContent(out.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            ScheduledTaskScheduler.schedule(ctx, t);
            out.put("ok", true);
            out.put("task", t.toJson());
            content.put(textContent(out.toString()));
            res.put("isError", false);
            res.put("content", content);
            return res;
        }
        if ("a11y_schedule_update".equals(name)) {
            JSONObject out = new JSONObject();
            String id = args.optString("id", "").trim();
            ScheduledTaskStore.Task t = ScheduledTaskStore.getById(ctx, id);
            if (t == null) {
                out.put("ok", false);
                out.put("error", "Task not found: " + id);
                content.put(textContent(out.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            if (args.has("name")) t.name = args.optString("name", t.name).trim();
            if (args.has("enabled")) t.enabled = args.optBoolean("enabled", t.enabled);
            if (args.has("mode")) {
                String m = args.optString("mode", t.mode).trim();
                if ("batch".equals(m) || "webhook".equals(m) || "automation".equals(m) || "script".equals(m)) {
                    t.mode = m;
                }
            }
            if (args.has("automation_id")) {
                t.automationId = args.optString("automation_id", t.automationId).trim();
            }
            if (args.has("script_code")) {
                t.scriptCode = args.optString("script_code", t.scriptCode);
            } else if (args.has("code")) {
                t.scriptCode = args.optString("code", t.scriptCode);
            }
            if (args.has("schedule_type")) {
                String st = args.optString("schedule_type", t.scheduleType);
                if ("once".equals(st) || "daily".equals(st) || "weekly".equals(st) || "interval_min".equals(st)) {
                    t.scheduleType = st;
                }
            }
            if (args.has("hour")) t.hour = Math.max(0, Math.min(23, args.optInt("hour", t.hour)));
            if (args.has("minute")) t.minute = Math.max(0, Math.min(59, args.optInt("minute", t.minute)));
            if (args.has("days_of_week")) {
                t.daysOfWeek.clear();
                JSONArray dArr = args.optJSONArray("days_of_week");
                if (dArr != null) {
                    for (int i = 0; i < dArr.length(); i++) {
                        int d = dArr.optInt(i, 0);
                        if (d >= 1 && d <= 7 && !t.daysOfWeek.contains(d)) t.daysOfWeek.add(d);
                    }
                }
            }
            if (args.has("interval_minutes")) {
                t.intervalMinutes = Math.max(1, args.optInt("interval_minutes", 15));
            }
            if (args.has("run_at_ms")) t.runAtMs = Math.max(0L, args.optLong("run_at_ms", t.runAtMs));
            if (args.has("batch_steps")) {
                JSONArray steps = args.optJSONArray("batch_steps");
                if (steps != null) t.batchSteps = steps;
            }
            if (args.has("stop_on_error")) t.stopOnError = args.optBoolean("stop_on_error", t.stopOnError);
            if (args.has("webhook_url")) t.webhookUrl = args.optString("webhook_url", t.webhookUrl);
            if (args.has("webhook_prompt")) t.webhookPrompt = args.optString("webhook_prompt", t.webhookPrompt);
            if (args.has("webhook_payload")) {
                JSONObject wp = args.optJSONObject("webhook_payload");
                if (wp != null) t.webhookPayload = wp;
            }
            long nowMs = System.currentTimeMillis();
            if (args.has("enabled") && t.enabled && "once".equals(t.scheduleType)
                    && !args.has("run_at_ms") && t.runAtMs <= nowMs) {
                ScheduledTaskStore.rearmOnceRunAtMs(t, nowMs);
            }
            t.nextRunMs = ScheduledTaskStore.computeNextRunMs(t, nowMs);
            ScheduledTaskStore.update(ctx, t);
            ScheduledTaskScheduler.schedule(ctx, t);
            out.put("ok", true);
            out.put("task", t.toJson());
            content.put(textContent(out.toString()));
            res.put("isError", false);
            res.put("content", content);
            return res;
        }
        if ("a11y_schedule_delete".equals(name)) {
            JSONObject out = new JSONObject();
            String id = args.optString("id", "").trim();
            ScheduledTaskScheduler.cancel(ctx, id);
            boolean deleted = ScheduledTaskStore.delete(ctx, id);
            out.put("ok", deleted);
            out.put("id", id);
            if (!deleted) out.put("error", "Task not found: " + id);
            content.put(textContent(out.toString()));
            res.put("isError", !deleted);
            res.put("content", content);
            return res;
        }
        if ("a11y_schedule_run_now".equals(name)) {
            String id = args.optString("id", "").trim();
            JSONObject out = ScheduledTaskExecutor.runTaskById(ctx, id, true);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_toast".equals(name)) {
            String toastText = args.optString("text", "");
            if (toastText.trim().isEmpty()) toastText = args.optString("message", "");
            if (toastText.trim().isEmpty()) toastText = args.optString("msg", "");
            JSONObject out = DeviceControlHelper.showToast(ctx, toastText, args.optBoolean("long_duration", false));
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        if ("a11y_handover".equals(name)) {
            long beforeSeq = McpAccessibilityService.getUiEventSeq();
            JSONObject out = HumanHandoverHelper.requestHandover(
                    ctx,
                    args.optString("reason", ""),
                    args.optInt("timeout_sec", 120));
            McpAccessibilityService a11y = McpAccessibilityService.getInstance();
            if (out.optBoolean("ok", false) && a11y != null) {
                attachPiggybackUiDiff(out, a11y, args, authCtx, beforeSeq, 200L, false);
            }
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_result_sheet".equals(name)) {
            if (args.optBoolean("dismiss", false)) {
                TaskResultSheetHelper.dismiss();
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("dismissed", true);
                content.put(textContent(out.toString()));
                res.put("content", content);
                return res;
            }
            JSONObject out = TaskResultSheetHelper.show(
                    ctx,
                    args.optString("title", ""),
                    args.optString("body", ""),
                    args.optString("subtitle", ""),
                    args.optString("copy_text", ""),
                    args.optLong("auto_dismiss_ms", 0L));
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        if ("a11y_notify".equals(name)) {
            JSONObject out = DeviceControlHelper.showNotification(
                    ctx, args.optString("title", ""), args.optString("text", ""), args.optInt("id", 0));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_self_update".equals(name)) {
            boolean checkOnly = args.optBoolean("check_only", false);
            boolean force = args.optBoolean("force", false);
            int delaySec = args.optInt("delay_sec", 2);
            JSONObject out = AppUpdateHelper.runRemoteSafeSelfUpdate(ctx, checkOnly, force, delaySec);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_device_status".equals(name)) {
            JSONObject out = DeviceControlHelper.getDeviceStatus(ctx);
            McpNotificationListenerService.ListenerState nState = McpNotificationListenerService.getListenerState(ctx);
            out.put("paused", serverPaused);
            putToolModeFields(out);
            out.put("screen_lease", leaseManager.getSnapshot());
            out.put("notification_listener_state", nState.value);
            out.put("notification_listener_granted", McpNotificationListenerService.isGranted(ctx));
            out.put("notification_listener_connected", McpNotificationListenerService.isRunning());
            try {
                List<AutomationStore.Routine> routines = AutomationStore.list(ctx);
                JSONArray rArr = new JSONArray();
                int rLimit = Math.min(30, routines.size());
                for (int i = 0; i < rLimit; i++) {
                    AutomationStore.Routine r = routines.get(i);
                    JSONObject ro = new JSONObject();
                    ro.put("id", r.id);
                    ro.put("name", r.name);
                    if (r.tags != null && !r.tags.isEmpty()) {
                        ro.put("tags", new JSONArray(r.tags));
                    }
                    rArr.put(ro);
                }
                out.put("saved_routines_count", routines.size());
                out.put("saved_routines", rArr);
            } catch (Throwable ignored) {
            }
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        return null;
    }

    private JSONObject executeDeviceAndAutomationTools(
            String name, JSONObject args, AuthContext authCtx, JSONObject res, JSONArray content) throws Exception {
        if ("a11y_vault_list".equals(name)) {
            JSONArray items = new JSONArray();
            for (SecretVaultStore.SecretMeta m : SecretVaultStore.listMetadata(ctx)) {
                items.put(m.toJson());
            }
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("count", items.length());
            out.put("items", items);
            content.put(textContent(out.toString()));
            res.put("content", content);
            return res;
        }
        if ("a11y_vault_prompt".equals(name)) {
            String key = args.optString("key", "").trim();
            if (!SecretVaultStore.isValidKey(key)) {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error_code", "invalid_key");
                err.put("error", "Key must match [A-Za-z0-9._-]{1,64}.");
                content.put(textContent(err.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            String allowedRaw = "";
            if (args.has("allowed_packages") && !args.isNull("allowed_packages")) {
                JSONArray pkgArr = args.optJSONArray("allowed_packages");
                if (pkgArr != null) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < pkgArr.length(); i++) {
                        if (i > 0) sb.append(',');
                        sb.append(pkgArr.optString(i, ""));
                    }
                    allowedRaw = sb.toString();
                } else {
                    allowedRaw = args.optString("allowed_packages", "");
                }
            }
            Boolean requireConfirmOverride = (args.has("require_confirm") && !args.isNull("require_confirm"))
                    ? Boolean.valueOf(args.optBoolean("require_confirm", false))
                    : null;
            SecretVaultStore.PromptResult pr = SecretVaultStore.requestUserSecretInput(
                    ctx,
                    key,
                    args.optString("label", ""),
                    args.optString("hint", ""),
                    args.optString("input_type", "password"),
                    SecretVaultStore.parsePackagesList(allowedRaw),
                    requireConfirmOverride,
                    authCtx != null ? authCtx.clientName : "MCP Client",
                    args.optInt("timeout_sec", 90));
            JSONObject out = new JSONObject();
            out.put("ok", pr.ok);
            out.put("key", key);
            out.put("saved", pr.saved);
            out.put("cancelled", pr.cancelled);
            if (pr.timedOut) out.put("timed_out", true);
            if (pr.errorCode != null && !pr.errorCode.isEmpty()) out.put("error_code", pr.errorCode);
            if (pr.errorMessage != null && !pr.errorMessage.isEmpty()) out.put("error", pr.errorMessage);
            content.put(textContent(out.toString()));
            res.put("isError", !pr.ok);
            res.put("content", content);
            return res;
        }
        if ("a11y_vault_delete".equals(name)) {
            String key = args.optString("key", "").trim();
            if (!SecretVaultStore.isValidKey(key)) {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error_code", "invalid_key");
                err.put("error", "Key must match [A-Za-z0-9._-]{1,64}.");
                content.put(textContent(err.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            boolean deleted = SecretVaultStore.delete(ctx, key);
            JSONObject out = new JSONObject();
            out.put("ok", deleted);
            out.put("key", key);
            out.put("deleted", deleted);
            if (!deleted) {
                out.put("error_code", "secret_not_found");
                out.put("error", "No secret found for key: " + key);
            }
            content.put(textContent(out.toString()));
            res.put("isError", !deleted);
            res.put("content", content);
            return res;
        }
        if ("a11y_vault_fill".equals(name)) {
            JSONObject out = executeVaultFill(args, authCtx);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_volume".equals(name)) {
            JSONObject out = DeviceControlHelper.setVolume(
                    ctx,
                    args.optString("stream", "music"),
                    args.has("level") ? args.optInt("level", -1) : -1,
                    args.has("percent") ? args.optInt("percent", -1) : -1,
                    args.optString("ringer_mode", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_brightness".equals(name)) {
            JSONObject out = DeviceControlHelper.setBrightness(
                    ctx,
                    args.has("percent") ? args.optInt("percent", -1) : -1,
                    args.has("auto") ? Boolean.valueOf(args.optBoolean("auto", false)) : null);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_vibrate".equals(name)) {
            JSONObject out = DeviceControlHelper.vibrate(ctx, args.optLong("duration_ms", 300L));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_speak".equals(name)) {
            JSONObject out = DeviceControlHelper.speak(
                    ctx,
                    args.optString("text", ""),
                    args.optString("lang", "ko-KR"),
                    (float) args.optDouble("pitch", 1.0),
                    (float) args.optDouble("rate", 1.0),
                    args.optBoolean("stop", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_get_location".equals(name)) {
            JSONObject out = DeviceControlHelper.getLocation(ctx, args.optLong("timeout_ms", 5000L));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_calendar_events".equals(name)) {
            JSONObject out = DeviceControlHelper.getCalendarEvents(
                    ctx,
                    args.optInt("days_behind", 0),
                    args.optInt("days_ahead", 7),
                    args.optString("query", ""),
                    args.optInt("limit", 50));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_calendar_add".equals(name)) {
            JSONObject out = DeviceControlHelper.addCalendarEvent(
                    ctx,
                    args.optString("title", ""),
                    args.optLong("start_ms", 0L),
                    args.optLong("end_ms", 0L),
                    args.optString("description", ""),
                    args.optString("location", ""),
                    args.optBoolean("all_day", false),
                    args.has("timezone") && !args.isNull("timezone") ? args.optString("timezone", "") : null);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_calendar_delete".equals(name)) {
            JSONObject out = DeviceControlHelper.deleteCalendarEvent(ctx, args.optLong("event_id", 0L));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_calendar_update".equals(name)) {
            JSONObject out = DeviceControlHelper.updateCalendarEvent(
                    ctx,
                    args.optLong("event_id", 0L),
                    args.has("title") && !args.isNull("title") ? args.optString("title", "") : null,
                    args.has("start_ms") && !args.isNull("start_ms") ? args.optLong("start_ms", 0L) : null,
                    args.has("end_ms") && !args.isNull("end_ms") ? args.optLong("end_ms", 0L) : null,
                    args.has("description") && !args.isNull("description") ? args.optString("description", "") : null,
                    args.has("location") && !args.isNull("location") ? args.optString("location", "") : null,
                    args.has("all_day") && !args.isNull("all_day") ? args.optBoolean("all_day", false) : null,
                    args.has("timezone") && !args.isNull("timezone") ? args.optString("timezone", "") : null);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_bluetooth_devices".equals(name)) {
            JSONObject out = AutomateToolsHelper.getBluetoothDevices(
                    ctx,
                    args.optBoolean("connected_only", false),
                    args.optBoolean("scan", false),
                    args.optLong("scan_ms", 4000L));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_bluetooth_action".equals(name)) {
            JSONObject out = AutomateToolsHelper.bluetoothAction(
                    ctx, args.optString("address", ""), args.optString("action", "connect"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_get_sms".equals(name)) {
            JSONObject out = DeviceControlHelper.getSms(
                    ctx,
                    args.optString("query", ""),
                    args.optString("address", ""),
                    args.optInt("limit", 20),
                    args.optBoolean("include_mms", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_get_mms_attachment".equals(name)) {
            JSONObject out = DeviceControlHelper.getMmsAttachment(
                    ctx,
                    args.optLong("part_id", 0L),
                    args.optString("save_path", ""),
                    args.optInt("max_image_dim", 1280));
            boolean ok = out.optBoolean("ok", false);
            if (ok && out.optBoolean("is_image", false) && out.has("base64")) {
                String b64 = out.optString("base64", "");
                String mime = out.optString("mime_type", "image/jpeg");
                out.remove("base64");
                JSONObject img = new JSONObject();
                img.put("type", "image");
                img.put("data", b64);
                img.put("mimeType", mime);
                content.put(img);
            }
            content.put(textContent(out.toString()));
            res.put("isError", !ok);
            res.put("content", content);
            return res;
        }
        if ("a11y_get_call_log".equals(name)) {
            JSONObject out = DeviceControlHelper.getCallLog(ctx, args.optInt("limit", 20));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_force_stop_app".equals(name)) {
            String stopPkg = args.optString("package_name", "").trim();
            if (!stopPkg.isEmpty() && !AppAccessConfig.isAppAllowed(ctx, stopPkg)) {
                content.put(textContent(AppAccessConfig.buildBlockedMessage(ctx, stopPkg, false)));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            JSONObject out = AutomateToolsHelper.forceStopApp(ctx, stopPkg);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_wake_screen".equals(name)) {
            JSONObject out = AutomateToolsHelper.wakeScreen(ctx, args.optBoolean("dismiss_keyguard", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_dialog_confirm".equals(name)) {
            JSONObject out = AutomateToolsHelper.dialogConfirm(
                    AppLanguage.wrap(ctx),
                    args.optString("title", AppLanguage.wrap(ctx).getString(R.string.mcp_dialog_default_confirm_title)),
                    args.optString("message", ""),
                    args.optString("positive_label", AppLanguage.wrap(ctx).getString(R.string.mcp_dialog_default_positive)),
                    args.optString("negative_label", AppLanguage.wrap(ctx).getString(R.string.mcp_dialog_default_negative)),
                    args.optLong("timeout_ms", 60_000L),
                    args.optBoolean("bring_to_front", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_dialog_input".equals(name)) {
            String inputType = args.optString("input_type", "").trim();
            if (inputType.isEmpty() && args.optBoolean("multiline", false)) {
                inputType = "multiline";
            }
            JSONObject out = AutomateToolsHelper.dialogInput(
                    AppLanguage.wrap(ctx),
                    args.optString("title", AppLanguage.wrap(ctx).getString(R.string.mcp_dialog_default_input_title)),
                    args.optString("message", ""),
                    args.optString("hint", ""),
                    args.optString("default_text", ""),
                    args.optLong("timeout_ms", 60_000L),
                    args.optBoolean("bring_to_front", false),
                    inputType,
                    args.optInt("min_lines", 0),
                    args.optInt("max_lines", 0));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_dialog_choice".equals(name)) {
            JSONObject out = AutomateToolsHelper.dialogChoice(
                    AppLanguage.wrap(ctx),
                    args.optString("title", AppLanguage.wrap(ctx).getString(R.string.mcp_dialog_default_choice_title)),
                    args.optJSONArray("items"),
                    args.optLong("timeout_ms", 60_000L),
                    args.optBoolean("bring_to_front", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_search_contacts".equals(name)) {
            JSONObject out = AutomateToolsHelper.searchContacts(ctx, args.optString("query", ""), args.optInt("limit", 50));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_send_sms".equals(name)) {
            List<String> attPaths = new ArrayList<>();
            JSONArray attArr = args.optJSONArray("attachments");
            if (attArr != null) {
                for (int i = 0; i < attArr.length(); i++) {
                    String s = attArr.optString(i, "").trim();
                    if (!s.isEmpty()) attPaths.add(s);
                }
            }
            String singleAtt = args.optString("attachment", args.optString("file_path", "")).trim();
            if (!singleAtt.isEmpty()) attPaths.add(singleAtt);
            JSONObject out = AutomateToolsHelper.sendSms(
                    ctx,
                    args.optString("address", ""),
                    args.optString("message", ""),
                    attPaths,
                    args.optString("subject", ""),
                    args.optBoolean("mms", false),
                    args.optString("mime_type", ""),
                    args.optBoolean("compress_image", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_call".equals(name)) {
            JSONObject out = AutomateToolsHelper.makeCall(ctx, args.optString("number", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_end_call".equals(name)) {
            JSONObject out = AutomateToolsHelper.endCall(ctx);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_media_control".equals(name)) {
            JSONObject out = AutomateToolsHelper.mediaControl(ctx, args.optString("action", "play_pause"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_alarm".equals(name)) {
            JSONObject out = AutomateToolsHelper.setAlarm(
                    ctx,
                    args.optInt("hour", -1),
                    args.optInt("minute", -1),
                    args.optString("message", ""),
                    args.optBoolean("skip_ui", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_timer".equals(name)) {
            JSONObject out = AutomateToolsHelper.setTimer(
                    ctx,
                    args.optInt("seconds", 0),
                    args.optString("message", ""),
                    args.optBoolean("skip_ui", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_flashlight".equals(name)) {
            JSONObject out = AutomateToolsHelper.setFlashlight(ctx, args.optBoolean("enabled", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_connectivity".equals(name)) {
            JSONObject out = AutomateToolsHelper.setConnectivity(
                    ctx, args.optString("target", ""), args.optBoolean("enabled", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_rotation".equals(name)) {
            JSONObject out = AutomateToolsHelper.setRotation(ctx, args.optString("mode", "portrait"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_file_list".equals(name)) {
            JSONObject out = AutomateToolsHelper.fileList(ctx, args.optString("path", "/sdcard/Download"), args.optInt("limit", 100));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_wol".equals(name)) {
            JSONObject out = NetworkAndFileToolsHelper.wol(
                    args.optString("mac", ""),
                    args.optString("broadcast_ip", "255.255.255.255"),
                    args.optInt("port", 9));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_ping".equals(name)) {
            JSONObject out = NetworkAndFileToolsHelper.ping(
                    args.optString("host", ""),
                    args.optInt("port", 0),
                    args.optInt("count", 3),
                    args.optInt("timeout_ms", 3000));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_http_request".equals(name)) {
            JSONObject out = NetworkAndFileToolsHelper.httpRequest(
                    port,
                    args.optString("url", ""),
                    args.optString("method", "GET"),
                    args.optJSONObject("headers"),
                    args.has("body") && !args.isNull("body") ? args.optString("body", "") : null,
                    args.optInt("timeout_ms", 10_000),
                    args.optInt("max_response_bytes", 131_072));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_zip".equals(name)) {
            JSONObject out = NetworkAndFileToolsHelper.zipAction(
                    args.optString("action", ""),
                    args.optString("zip_path", ""),
                    args.optJSONArray("source_paths"),
                    args.optString("dest_dir", ""),
                    args.optBoolean("overwrite", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_file_info".equals(name)) {
            JSONObject out = NetworkAndFileToolsHelper.fileInfo(
                    args.optString("path", ""),
                    args.optBoolean("include_sha256", false),
                    args.optBoolean("read_base64", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_app_info".equals(name)) {
            JSONObject out = NetworkAndFileToolsHelper.appInfo(
                    ctx,
                    args.optString("package", ""),
                    args.optBoolean("include_permissions", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_logcat".equals(name)) {
            JSONObject out = NetworkAndFileToolsHelper.logcat(
                    ctx,
                    args.optInt("lines", 100),
                    args.optString("tag", ""),
                    args.optString("level", "W"),
                    args.optString("query", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_generate_qr".equals(name)) {
            JSONObject out = VisionAndMediaToolsHelper.generateQr(
                    args.optString("text", ""),
                    args.optInt("size", 512),
                    args.optString("output_path", ""),
                    args.optBoolean("return_base64", true));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_ocr".equals(name)) {
            JSONObject out = VisionAndMediaToolsHelper.runOcrIfAvailable(
                    ctx,
                    args.optString("path", ""),
                    args.optBoolean("from_screen", false),
                    args.optString("lang", "kor+eng"),
                    args.optJSONObject("crop"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_local_llm".equals(name)) {
            String action = args.optString("action", "generate").trim().toLowerCase(Locale.US);
            JSONObject out;
            if ("status".equals(action)) {
                out = LocalLlmManager.getStatusJson(ctx);
            } else if ("unload".equals(action)) {
                LocalLlmManager.unloadNow();
                out = LocalLlmManager.getStatusJson(ctx);
            } else if ("agent".equals(action)) {
                out = LocalLlmAgent.run(
                        AppLanguage.wrap(ctx),
                        args.optString("prompt", ""),
                        args.optInt("max_steps", 6),
                        (float) args.optDouble("temperature", 0.1),
                        ACTIVE_AGENT_LISTENER.get());
            } else {
                out = LocalLlmManager.generate(
                        AppLanguage.wrap(ctx),
                        args.optString("system", ""),
                        args.optString("prompt", ""),
                        args.optInt("max_tokens", 256),
                        (float) args.optDouble("temperature", 0.2),
                        args.optBoolean("json", false));
            }
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_media_tags".equals(name)) {
            JSONObject out = VisionAndMediaToolsHelper.readMediaTags(args.optString("path", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_record_video".equals(name)) {
            JSONObject out = VisionAndMediaToolsHelper.recordVideo(
                    ctx,
                    args.optString("action", "status"),
                    args.optString("camera", "back"),
                    args.optInt("max_duration_sec", 30),
                    args.optBoolean("with_audio", true),
                    args.optString("output_path", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_dialog_datetime".equals(name)) {
            JSONObject out = AutomateToolsHelper.dialogDatetime(
                    ctx,
                    args.optString("mode", "date"),
                    args.optString("title", ""),
                    args.optString("initial_date", ""),
                    args.optString("initial_time", ""),
                    args.optLong("timeout_ms", 60_000L),
                    args.optBoolean("bring_to_front", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_dialog_web".equals(name)) {
            JSONObject out = AutomateToolsHelper.dialogWeb(
                    ctx,
                    args.optString("title", "A11yMCP"),
                    args.optString("html", ""),
                    args.optString("url", ""),
                    args.optBoolean("wait_close", false),
                    args.optLong("timeout_ms", 60_000L),
                    args.optBoolean("bring_to_front", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_answer_call".equals(name)) {
            JSONObject out = CallAndConnectivityHelper.answerCall(ctx, args.optString("action", "answer"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_call_state".equals(name)) {
            JSONObject out = CallAndConnectivityHelper.getCallState(ctx);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_audio_route".equals(name)) {
            Boolean spk = args.has("speakerphone") && !args.isNull("speakerphone")
                    ? args.optBoolean("speakerphone") : null;
            Boolean mute = args.has("mic_mute") && !args.isNull("mic_mute")
                    ? args.optBoolean("mic_mute") : null;
            JSONObject out = CallAndConnectivityHelper.controlAudioRoute(
                    ctx, args.optString("action", "get"), spk, mute);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_tethering".equals(name)) {
            JSONObject out = CallAndConnectivityHelper.controlHotspot(ctx, args.optString("action", "status"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_data_usage".equals(name)) {
            JSONObject out = CallAndConnectivityHelper.getDataUsage(ctx, args.optString("period", "month"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_script_api".equals(name)) {
            JSONObject out = ScriptRunner.getScriptApiSpec(ctx);
            content.put(textContent(out.toString()));
            res.put("isError", false);
            res.put("content", content);
            return res;
        }
        if ("a11y_script_run".equals(name)) {
            JSONObject out = ScriptRunner.run(
                    ctx,
                    port,
                    args.optString("code", ""),
                    args.optInt("timeout_sec", 0),
                    args.optJSONObject("vars"),
                    "ai",
                    "",
                    authCtx != null ? authCtx.clientId : null);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_automation_list".equals(name)) {
            boolean incCode = args.optBoolean("include_code", false);
            JSONObject out = new JSONObject();
            JSONArray arr = new JSONArray();
            for (AutomationStore.Routine r : AutomationStore.list(ctx)) {
                arr.put(r.toJson(incCode));
            }
            out.put("ok", true);
            out.put("count", arr.length());
            out.put("running_run_id", ScriptRunner.getActiveRunId() != null ? ScriptRunner.getActiveRunId() : "");
            out.put("routines", arr);
            content.put(textContent(out.toString()));
            res.put("isError", false);
            res.put("content", content);
            return res;
        }
        if ("a11y_ai_traces".equals(name)) {
            List<AiTraceRecorder.TraceSession> allSessions = AiTraceRecorder.listSessions(ctx);
            String traceId = args.optString("trace_id", "").trim();
            boolean suggestOnly = args.optBoolean("suggest_routines", false)
                    || "suggest".equalsIgnoreCase(args.optString("action", "").trim());
            int minRepeats = Math.max(2, args.optInt("min_repeats", 2));
            JSONObject out = new JSONObject();
            if (suggestOnly) {
                int sLimit = Math.max(1, Math.min(20, args.optInt("limit", 10)));
                boolean incCode = !args.has("include_code") || args.optBoolean("include_code", true);
                JSONArray sugArr = AiTraceRecorder.detectRoutineSuggestions(allSessions, minRepeats, sLimit, incCode);
                out.put("ok", true);
                out.put("total_sessions", allSessions.size());
                out.put("min_repeats", minRepeats);
                out.put("count", sugArr.length());
                out.put("suggested_routines", sugArr);
                content.put(textContent(out.toString()));
                res.put("isError", false);
                res.put("content", content);
                return res;
            }
            if (!traceId.isEmpty()) {
                boolean incSteps = !args.has("include_steps") || args.optBoolean("include_steps", true);
                boolean incCode = !args.has("include_code") || args.optBoolean("include_code", true);
                AiTraceRecorder.TraceSession found = null;
                for (AiTraceRecorder.TraceSession s : allSessions) {
                    if (traceId.equals(s.id)) {
                        found = s;
                        break;
                    }
                }
                if (found == null) {
                    out.put("ok", false);
                    out.put("error", "trace_not_found");
                    out.put("trace_id", traceId);
                    content.put(textContent(out.toString()));
                    res.put("isError", true);
                    res.put("content", content);
                    return res;
                }
                out.put("ok", true);
                out.put("trace", AiTraceRecorder.toJson(found, incSteps, incCode));
                content.put(textContent(out.toString()));
                res.put("isError", false);
                res.put("content", content);
                return res;
            }
            String q = args.optString("query", "").trim().toLowerCase(Locale.US);
            String pkgFilter = args.optString("package_name", "").trim().toLowerCase(Locale.US);
            int limit = Math.max(1, Math.min(100, args.optInt("limit", 20)));
            int offset = Math.max(0, args.optInt("offset", 0));
            boolean incSteps = args.optBoolean("include_steps", false);
            boolean incCode = args.optBoolean("include_code", false);
            List<AiTraceRecorder.TraceSession> matched = new ArrayList<>();
            for (AiTraceRecorder.TraceSession s : allSessions) {
                if (!pkgFilter.isEmpty()) {
                    String spkg = s.primaryPackage != null ? s.primaryPackage.toLowerCase(Locale.US) : "";
                    if (!spkg.contains(pkgFilter)) continue;
                }
                if (!q.isEmpty()) {
                    String hay = (AiTraceRecorder.suggestRoutineTitle(s) + " "
                            + (s.primaryPackage != null ? s.primaryPackage : "") + " "
                            + (s.clientName != null ? s.clientName : "") + " "
                            + AiTraceRecorder.buildPreview(s)).toLowerCase(Locale.US);
                    boolean hit = hay.contains(q);
                    if (!hit) {
                        for (AiTraceRecorder.TraceStep st : s.steps) {
                            if ((st.summary != null && st.summary.toLowerCase(Locale.US).contains(q))
                                    || (st.tool != null && st.tool.toLowerCase(Locale.US).contains(q))) {
                                hit = true;
                                break;
                            }
                        }
                    }
                    if (!hit) continue;
                }
                matched.add(s);
            }
            JSONArray arr = new JSONArray();
            int end = Math.min(matched.size(), offset + limit);
            for (int i = offset; i < end; i++) {
                arr.put(AiTraceRecorder.toJson(matched.get(i), incSteps, incCode));
            }
            out.put("ok", true);
            out.put("total", allSessions.size());
            out.put("matched", matched.size());
            out.put("offset", offset);
            out.put("limit", limit);
            out.put("count", arr.length());
            out.put("traces", arr);
            JSONArray autoSug = AiTraceRecorder.detectRoutineSuggestions(allSessions, minRepeats, 5, false);
            if (autoSug.length() > 0) {
                out.put("suggested_routines", autoSug);
            }
            content.put(textContent(out.toString()));
            res.put("isError", false);
            res.put("content", content);
            return res;
        }
        if ("a11y_automation_save".equals(name)) {
            String dispMode = args.has("display_mode") && !args.isNull("display_mode")
                    ? args.optString("display_mode", "default")
                    : null;
            JSONObject out = AutomationStore.saveRoutine(
                    ctx,
                    args.optString("id", ""),
                    args.optString("name", ""),
                    args.optString("description", ""),
                    args.optString("code", ""),
                    args.optInt("timeout_sec", 0),
                    args.optJSONArray("tags"),
                    dispMode);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_automation_delete".equals(name)) {
            boolean deleted = AutomationStore.delete(ctx, args.optString("id", "").trim());
            JSONObject out = new JSONObject();
            out.put("ok", deleted);
            if (!deleted) out.put("error", "Automation routine not found");
            content.put(textContent(out.toString()));
            res.put("isError", !deleted);
            res.put("content", content);
            return res;
        }
        if ("a11y_automation_run".equals(name)) {
            JSONObject out = AutomationStore.runById(
                    ctx,
                    args.optString("id", "").trim(),
                    args.optJSONObject("args"),
                    "ai",
                    authCtx != null ? authCtx.clientId : null);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_automation_stop".equals(name)) {
            boolean stopped = ScriptRunner.stopCurrent("stopped_by_user");
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("stopped", stopped);
            content.put(textContent(out.toString()));
            res.put("isError", false);
            res.put("content", content);
            return res;
        }
        if ("a11y_file_read".equals(name)) {
            JSONObject out = AutomateToolsHelper.fileRead(ctx, args.optString("path", ""), args.optInt("max_bytes", 32_768));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_file_write".equals(name)) {
            JSONObject out = AutomateToolsHelper.fileWrite(
                    ctx, args.optString("path", ""), args.optString("content", ""), args.optBoolean("append", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_send_broadcast".equals(name)) {
            JSONObject out = AutomateToolsHelper.sendBroadcast(
                    ctx, args.optString("action", ""), args.optString("package_name", ""), args.optJSONObject("extras"));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_geocode".equals(name)) {
            boolean hasLatLon = args.has("latitude") && args.has("longitude");
            JSONObject out = ExtraAutomateHelper.geocode(
                    ctx, args.optString("address", ""), args.optDouble("latitude", 0), args.optDouble("longitude", 0), hasLatLon);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_wifi_info".equals(name)) {
            JSONObject out = ExtraAutomateHelper.getWifiInfo(ctx, args.optBoolean("scan", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_wifi_connect".equals(name)) {
            JSONObject out = ExtraAutomateHelper.wifiNetworkAction(
                    ctx,
                    args.optString("action", "list_saved"),
                    args.optString("ssid", ""),
                    args.optString("security", "wpa2"),
                    args.optString("password", ""),
                    args.optInt("network_id", -1));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_file_manage".equals(name)) {
            JSONObject out = ExtraAutomateHelper.fileManage(
                    ctx, args.optString("action", ""), args.optString("path", ""), args.optString("dest_path", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_play_sound".equals(name)) {
            JSONObject out = ExtraAutomateHelper.playSound(
                    ctx, args.optString("type", "notification"), args.optString("path", ""), args.optBoolean("stop", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_set_screen_timeout".equals(name)) {
            JSONObject out = ExtraAutomateHelper.setScreenTimeout(ctx, args.optInt("seconds", 30));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_power_save".equals(name)) {
            JSONObject out = ExtraAutomateHelper.setPowerSave(ctx, args.optBoolean("enabled", false));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_add_contact".equals(name)) {
            JSONObject out = ExtraAutomateHelper.addContact(
                    ctx,
                    args.optString("name", ""),
                    args.optString("phone", ""),
                    args.optString("email", ""),
                    args.optString("note", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_update_contact".equals(name)) {
            JSONObject out = ExtraAutomateHelper.updateContact(
                    ctx,
                    args.optLong("contact_id", 0L),
                    args.optLong("raw_contact_id", 0L),
                    args.has("name") && !args.isNull("name") ? args.optString("name", "") : null,
                    args.has("phone") && !args.isNull("phone") ? args.optString("phone", "") : null,
                    args.has("email") && !args.isNull("email") ? args.optString("email", "") : null,
                    args.has("note") && !args.isNull("note") ? args.optString("note", "") : null);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_delete_contact".equals(name)) {
            JSONObject out = ExtraAutomateHelper.deleteContact(
                    ctx,
                    args.optLong("contact_id", 0L),
                    args.optLong("raw_contact_id", 0L));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_sensors".equals(name)) {
            JSONObject out = ExtraAutomateHelper.getSensors(ctx);
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_share_text".equals(name)) {
            JSONObject out = MediaAndAppHelper.shareText(
                    ctx, args.optString("text", ""), args.optString("subject", ""), args.optString("package_name", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_app_usage".equals(name)) {
            JSONObject out = MediaAndAppHelper.getAppUsage(ctx, args.optInt("hours", 24), args.optInt("limit", 20));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_record_audio".equals(name)) {
            JSONObject out = MediaAndAppHelper.recordAudio(
                    ctx, args.optString("action", "status"), args.optString("path", ""), args.optInt("max_sec", 300));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_take_photo".equals(name)) {
            MediaAndAppHelper.PhotoResult pr = MediaAndAppHelper.takePhoto(
                    ctx,
                    args.optString("facing", "back"),
                    args.optString("save_path", ""),
                    args.optInt("max_width", 1280));
            if (!pr.ok) {
                res.put("isError", true);
                content.put(textContent("{\"ok\":false,\"error\":\"" + (pr.error != null ? pr.error.replace("\"", "'") : "failed") + "\"}"));
            } else {
                JSONObject meta = new JSONObject();
                meta.put("ok", true);
                meta.put("width", pr.width);
                meta.put("height", pr.height);
                if (pr.savedPath != null && !pr.savedPath.isEmpty()) meta.put("saved_path", pr.savedPath);
                content.put(textContent(meta.toString()));
                if (args.optBoolean("return_base64", true) && pr.base64Jpeg != null) {
                    JSONObject img = new JSONObject();
                    img.put("type", "image");
                    img.put("data", pr.base64Jpeg);
                    img.put("mimeType", "image/jpeg");
                    content.put(img);
                }
            }
            res.put("content", content);
            return res;
        }

        if ("shizuku_exec".equals(name)) {
            String cmd = args.optString("cmd", "").trim();
            if (cmd.isEmpty()) {
                cmd = args.optString("command", "").trim();
            }
            if (cmd.isEmpty()) {
                JSONObject errOut = new JSONObject();
                errOut.put("exit", -1);
                errOut.put("stderr", "missing_cmd: provide 'cmd' parameter (e.g. {\"cmd\":\"id\"})");
                content.put(textContent(errOut.toString()));
                res.put("isError", true);
                res.put("content", content);
                return res;
            }
            String out = ShizukuBridge.execShell(ctx, cmd);
            content.put(textContent(out));
            res.put("content", content);
            return res;
        }
        if ("a11y_shizuku_control".equals(name)) {
            JSONObject out = ShizukuBridge.controlShizuku(
                    ctx,
                    args.optString("action", "status"),
                    args.optInt("wait_ms", 0),
                    args.optBoolean("open_app_fallback", false),
                    args.optString("auth_token", ""));
            content.put(textContent(out.toString()));
            res.put("isError", !out.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        if ("a11y_guide_user".equals(name)) {
            UserGuideOverlay.Options gOpts = new UserGuideOverlay.Options();
            gOpts.action = args.optString("action", "show");
            gOpts.x = args.has("x") && !args.isNull("x") ? (float) args.optDouble("x", -1.0) : -1f;
            gOpts.y = args.has("y") && !args.isNull("y") ? (float) args.optDouble("y", -1.0) : -1f;
            gOpts.message = args.optString("message", "");
            gOpts.title = args.optString("title", "");
            gOpts.pointerLabel = args.optString("pointer_label", "");
            gOpts.bannerX = args.has("banner_x") && !args.isNull("banner_x") ? (float) args.optDouble("banner_x", -1.0) : -1f;
            gOpts.bannerY = args.has("banner_y") && !args.isNull("banner_y") ? (float) args.optDouble("banner_y", -1.0) : -1f;
            gOpts.bannerPosition = args.optString("banner_position", "auto");
            gOpts.compact = args.optBoolean("compact", false);
            gOpts.watchGone = args.optString("watch_gone", "");
            gOpts.watchText = args.optString("watch_text", "");
            gOpts.keepOpen = args.optBoolean("keep_open", false);
                gOpts.async = args.optBoolean("async", false);
            gOpts.timeoutSec = args.optInt("timeout_sec", 90);
            JSONObject gOut = UserGuideOverlay.handle(ctx, gOpts);
            content.put(textContent(gOut.toString()));
            res.put("isError", !gOut.optBoolean("ok", false));
            res.put("content", content);
            return res;
        }
        return null;
    }

    private static JSONObject textContent(String text) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("type", "text");
        obj.put("text", text);
        return obj;
    }

    private void handleRest(OutputStream out, String method, String path, String bodyStr, AuthContext authCtx) throws Exception {
        if (serverPaused) {
            sendJson(out, 503, "{\"error_code\":\"server_paused\",\"error\":\"Server is paused by user\"}");
            return;
        }
        resetScreenOffTimeout();
        String restTool = mapRestPathToTool(path);
        if (restTool != null && !McpToolConfig.isToolEnabled(ctx, restTool)) {
            sendError(out, 403, "Tool '" + restTool + "' is disabled in app settings");
            return;
        }
        if (restTool != null && !McpScopeConfig.hasScope(authCtx.scopes, restTool)) {
            sendError(out, 403, "Insufficient scope: requires " + McpScopeConfig.getRequiredScope(restTool).value);
            return;
        }
        ScreenLeaseManager.ScreenUse screenUse = restTool != null
                ? ScreenLeaseManager.classifyTool(restTool)
                : ScreenLeaseManager.ScreenUse.NONE;
        if (screenUse != ScreenLeaseManager.ScreenUse.NONE) {
            ScreenLeaseManager.LeaseResult lease = leaseManager.acquire(
                    authCtx.clientId, authCtx.clientName, restTool, screenUse);
            if (!lease.granted) {
                JSONObject busy = new JSONObject();
                busy.put("error", "Screen is busy");
                busy.put("error_code", "busy");
                busy.put("retry_after_ms", lease.retryAfterMs);
                busy.put("holder", lease.holderClientName);
                sendJson(out, 429, busy.toString());
                return;
            }
        }
        try {
            handleRestInner(out, method, path, bodyStr, restTool, authCtx);
        } finally {
            if (screenUse != ScreenLeaseManager.ScreenUse.NONE) {
                leaseManager.finishExecution(authCtx.clientId);
            }
        }
    }

    private void handleRestInner(OutputStream out, String method, String path, String bodyStr, String restTool, AuthContext authCtx) throws Exception {
        if (restTool != null && needsShizukuBind(restTool)) {
            ShellBackendRegistry.get().ensureBoundBeforeAction(ctx, 2500L);
        }
        if (restTool != null && needsVirtualDisplayAwake(restTool)) {
            ShellBackendRegistry.get().ensureDisplayAwakeForVd(ctx);
        }
        JSONObject req = bodyStr.isEmpty() ? new JSONObject() : new JSONObject(bodyStr);
        JSONObject res = new JSONObject();
        if ("GET".equals(method) && "/api/notifications".equals(path)) {
            McpNotificationListenerService nSvc = McpNotificationListenerService.getInstance();
            if (nSvc == null) {
                sendError(out, 503, "NotificationListenerService is not enabled");
                return;
            }
            res.put("notifications", nSvc.getActiveNotificationsJson(
                    req.optString("package_name", ""),
                    req.optInt("limit", 50)));
            sendJson(out, 200, res.toString());
            return;
        }

        if ("POST".equals(method) && "/api/launch".equals(path)) {
            String launchPkg = req.optString("package_name", "");
            if (!launchPkg.trim().isEmpty() && !AppAccessConfig.isAppAllowed(ctx, launchPkg)) {
                sendError(out, 403, AppAccessConfig.buildBlockedMessage(ctx, launchPkg.trim(), false));
                return;
            }
            String mode = ShizukuBridge.getEffectiveLaunchMode(ctx);
            boolean useVd = !ShizukuBridge.MODE_MAIN.equals(mode);
            boolean ok = launchOnConfiguredDisplay(launchPkg, req.optString("activity", ""));
            if (ok) {
                McpBridgeService.pulseControlling(ctx, authCtx != null ? authCtx.clientName : null);
                McpAccessibilityService a11y = McpAccessibilityService.getInstance();
                if (a11y != null && !useVd) {
                    EdgeLightingOverlay.pulse(a11y, true, authCtx != null ? authCtx.clientName : null, "launch_app");
                }
            }
            res.put("ok", ok);
            res.put("display_id", useVd ? ShizukuBridge.getVirtualDisplayId() : 0);
            res.put("mode", mode);
            sendJson(out, 200, res.toString());
            return;
        }

        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc == null && ShizukuBridge.ensureAccessibilityEnabled(ctx)) {
            svc = McpAccessibilityService.getInstance();
        }
        if (svc == null) {
            sendError(out, 503, AppLanguage.wrap(ctx).getString(R.string.mcp_accessibility_service_disabled));
            return;
        }
        if (McpAccessibilityService.getTargetDisplayId() < 0) {
            sendError(out, 503, AppLanguage.wrap(ctx).getString(R.string.mcp_api_virtual_display_inactive));
            return;
        }
        boolean isApiEscapeKey = "POST".equals(method) && "/api/key".equals(path)
                && isEscapeGlobalAction(req.optString("action", ""));
        if (!isApiEscapeKey) {
            String blockedPkg = AppAccessConfig.findBlockedPackage(ctx, svc.getActivePackagesOnTargetDisplay());
            if (blockedPkg != null) {
                sendError(out, 403, AppAccessConfig.buildBlockedMessage(ctx, blockedPkg, true));
                return;
            }
        }
        boolean isApiLock = "POST".equals(method) && "/api/key".equals(path)
                && "lock_screen".equalsIgnoreCase(req.optString("action", "").trim());
        if (isApiLock) {
            EdgeLightingOverlay.hide();
            McpBridgeService.clearControlling();
        } else {
            McpBridgeService.pulseControlling(ctx, authCtx != null ? authCtx.clientName : null);
            EdgeLightingOverlay.pulse(svc, "POST".equals(method), authCtx != null ? authCtx.clientName : null, path != null && path.startsWith("/api/") ? path.substring(5) : path);
        }
        if ("GET".equals(method) && "/api/dump".equals(path)) {
            ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
            res.put("nodes", svc.dumpUiTree());
        } else if ("POST".equals(method) && "/api/tap".equals(path)) {
            boolean ok = svc.tap((float) req.optDouble("x", 0), (float) req.optDouble("y", 0));
            if (ok) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("POST".equals(method) && "/api/swipe".equals(path)) {
            boolean ok = svc.swipe(
                    (float) req.optDouble("x1", 0),
                    (float) req.optDouble("y1", 0),
                    (float) req.optDouble("x2", 0),
                    (float) req.optDouble("y2", 0),
                    req.optLong("duration_ms", 300L));
            if (ok) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("POST".equals(method) && "/api/click".equals(path)) {
            boolean ok = svc.clickNode(req.optString("text", ""), req.optString("desc", ""), req.optString("resource_id", ""));
            if (ok) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("POST".equals(method) && "/api/text".equals(path)) {
            boolean submit = req.optBoolean("submit", false);
            boolean ok = svc.setText(req.optString("text", ""), req.optString("resource_id", ""), submit);
            if (ok && submit) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("POST".equals(method) && "/api/key".equals(path)) {
            boolean ok = svc.performGlobal(req.optString("action", ""));
            if (ok) scheduleVirtualDisplayPinCheck();
            res.put("ok", ok);
        } else if ("GET".equals(method) && "/api/screenshot".equals(path)) {
            String b64 = svc.takeScreenshotBase64();
            if (b64 == null) {
                sendError(out, 501, "Screenshot requires Android 11+");
                return;
            }
            res.put("mime_type", "image/png");
            res.put("base64", b64);
        } else {
            sendError(out, 404, "Not found: " + path);
            return;
        }
        sendJson(out, 200, res.toString());
    }

    @SuppressWarnings("deprecation")
    private void resetScreenOffTimeout() {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm == null || !pm.isInteractive()) {
                return;
            }
            PowerManager.WakeLock wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE,
                    "a11ymcp:user_activity");
            wl.setReferenceCounted(false);
            wl.acquire(100L);
            wl.release();
        } catch (Throwable ignored) {
        }
    }

    private void scheduleVirtualDisplayPinCheck() {
        if (!ShizukuBridge.isPreferVirtualDisplay(ctx) || ShizukuBridge.getVirtualDisplayId() <= 0) {
            return;
        }
        final long myGen = vdPinCheckGen.incrementAndGet();
        pool.execute(() -> {
            try {
                Thread.sleep(800L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
            if (vdPinCheckGen.get() != myGen) return;
            ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
            try {
                Thread.sleep(1000L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
            if (vdPinCheckGen.get() != myGen) return;
            ShizukuBridge.ensureActivePkgOnVirtualDisplay(ctx);
        });
    }

    private JSONObject executeVaultFill(JSONObject args, AuthContext authCtx) throws Exception {
        String key = args != null ? args.optString("key", "").trim() : "";
        if (!SecretVaultStore.isValidKey(key)) {
            JSONObject err = new JSONObject();
            err.put("ok", false);
            err.put("error_code", "invalid_key");
            err.put("error", "Key must match [A-Za-z0-9._-]{1,64}.");
            return err;
        }
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc == null) {
            JSONObject err = new JSONObject();
            err.put("ok", false);
            err.put("error_code", "a11y_unavailable");
            err.put("error", "Accessibility service is not connected.");
            return err;
        }
        SecretVaultStore.SecretMeta meta = SecretVaultStore.getMeta(ctx, key);
        if (meta == null) {
            JSONObject err = new JSONObject();
            err.put("ok", false);
            err.put("error_code", "secret_not_found");
            err.put("error", "No secret found for key: " + key);
            return err;
        }
        String fgPkg = svc.getForegroundPackage();
        if (!meta.isPackageAllowed(fgPkg)) {
            JSONObject err = new JSONObject();
            err.put("ok", false);
            err.put("error_code", "package_not_allowed");
            err.put("error", "Current foreground app is not allowed for this secret key.");
            err.put("foreground_package", fgPkg != null ? fgPkg : "");
            err.put("allowed_packages", new JSONArray(meta.allowedPackages));
            return err;
        }
        if (meta.requireConfirm) {
            String clientLabel = (authCtx != null && authCtx.clientName != null)
                    ? authCtx.clientName : "MCP Client";
            boolean approved = SensitiveActionGuard.requestUserApproval(
                    ctx, "vault:" + key, "secret_fill", clientLabel);
            if (!approved) {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error_code", "user_declined");
                err.put("error", "User declined secret fill request.");
                err.put("key", key);
                return err;
            }
        }
        final boolean submit = args.optBoolean("submit", false);
        final boolean imeFallback = args.optBoolean("ime_fallback", false);
        final boolean append = args.optBoolean("append", false);
        final boolean wantDiff = args.optBoolean("include_diff", false);
        final long waitMs = Math.max(0L, Math.min(15_000L, args.optLong("wait_ms", 0L)));

        return SecretVaultStore.useSecret(ctx, key, (plaintext, m) -> {
            JSONObject out = new JSONObject();
            out.put("key", m.key);
            out.put("masked", true);
            out.put("submit", submit);

            if (args.has("node_id")) {
                int nodeId = args.optInt("node_id", -1);
                String riskHit = svc.checkRiskForNodeId(nodeId);
                if (riskHit != null) {
                    return new JSONObject(riskBlockedJson(riskHit));
                }
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                McpAccessibilityService.NodeActionResult nr = svc.setTextById(nodeId, plaintext, submit);
                out.put("ok", nr.ok);
                out.put("node_id", nodeId);
                if (nr.ok) {
                    if (submit) scheduleVirtualDisplayPinCheck();
                    long[] seqRef = new long[]{beforeSeq};
                    boolean finalOk = true;
                    if (hasThenClickArgs(args)) {
                        finalOk = executeThenClick(svc, args, out, seqRef);
                        out.put("ok", finalOk);
                    }
                    if (finalOk && wantDiff) {
                        attachPiggybackUiDiff(out, svc, args, authCtx, seqRef[0]);
                    }
                } else {
                    out.put("error_code", nr.errorCode);
                    out.put("error", nr.errorMessage);
                }
                return out;
            }

            String stSk = args.optString("stable_key", "").trim();
            if (!stSk.isEmpty()) {
                String riskHit = svc.checkRiskForStableKey(stSk);
                if (riskHit != null) {
                    return new JSONObject(riskBlockedJson(riskHit));
                }
                long beforeSeq = McpAccessibilityService.getUiEventSeq();
                McpAccessibilityService.NodeActionResult nr = svc.setTextByStableKey(stSk, plaintext, submit);
                out.put("ok", nr.ok);
                out.put("stable_key", stSk);
                if (nr.ok) {
                    if (submit) scheduleVirtualDisplayPinCheck();
                    long[] seqRef = new long[]{beforeSeq};
                    boolean finalOk = true;
                    if (hasThenClickArgs(args)) {
                        finalOk = executeThenClick(svc, args, out, seqRef);
                        out.put("ok", finalOk);
                    }
                    if (finalOk && wantDiff) {
                        attachPiggybackUiDiff(out, svc, args, authCtx, seqRef[0]);
                    }
                } else {
                    out.put("error_code", nr.errorCode);
                    out.put("error", nr.errorMessage);
                }
                return out;
            }

            String targetResId = args.optString("resource_id", "");
            long beforeSeq = McpAccessibilityService.getUiEventSeq();
            JSONObject stOut = svc.setTextWithFallback(plaintext, targetResId, submit, imeFallback, append);
            boolean ok = stOut.optBoolean("ok", false);
            if (!ok && waitMs > 0L) {
                long wStart = android.os.SystemClock.uptimeMillis();
                long wDeadline = wStart + waitMs;
                while (!ok && android.os.SystemClock.uptimeMillis() < wDeadline) {
                    long seqBefore = McpAccessibilityService.getUiEventSeq();
                    long rem = wDeadline - android.os.SystemClock.uptimeMillis();
                    if (rem <= 0L) break;
                    McpAccessibilityService.awaitUiEvent(seqBefore, Math.min(300L, rem));
                    if (Thread.currentThread().isInterrupted()) break;
                    beforeSeq = McpAccessibilityService.getUiEventSeq();
                    stOut = svc.setTextWithFallback(plaintext, targetResId, submit, imeFallback, append);
                    ok = stOut.optBoolean("ok", false);
                }
                out.put("waited_ms", android.os.SystemClock.uptimeMillis() - wStart);
            }
            out.put("ok", ok);
            if (ok) {
                if (submit) scheduleVirtualDisplayPinCheck();
                long[] seqRef = new long[]{beforeSeq};
                if (hasThenClickArgs(args)) {
                    ok = executeThenClick(svc, args, out, seqRef);
                    out.put("ok", ok);
                }
                if (ok && wantDiff) {
                    attachPiggybackUiDiff(out, svc, args, authCtx, seqRef[0]);
                }
            } else {
                if (stOut.has("error_code")) out.put("error_code", stOut.optString("error_code", ""));
                if (stOut.has("error")) out.put("error", stOut.optString("error", ""));
            }
            return out;
        });
    }

    private static String summarizeToolArgs(JSONObject args) {
        if (args == null || args.length() == 0) return "";
        try {
            JSONObject copy = new JSONObject();
            java.util.Iterator<String> keys = args.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if ("auth_token".equalsIgnoreCase(k)
                        || "token".equalsIgnoreCase(k)
                        || "password".equalsIgnoreCase(k)
                        || "pin".equalsIgnoreCase(k)
                        || "secret".equalsIgnoreCase(k)
                        || "passphrase".equalsIgnoreCase(k)
                        || "value".equalsIgnoreCase(k)) {
                    copy.put(k, "***");
                } else {
                    copy.put(k, args.opt(k));
                }
            }
            String s = copy.toString();
            return s.length() > 240 ? s.substring(0, 237) + "..." : s;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String buildRequestMeta(Socket sock, Map<String, String> headers, String path) {
        StringBuilder sb = new StringBuilder();
        try {
            String fwdHost = headers.get("x-forwarded-host");
            String host = (fwdHost != null && !fwdHost.isEmpty()) ? fwdHost : headers.get("host");
            if (host == null || host.isEmpty()) host = "127.0.0.1:" + sock.getLocalPort();
            String fwdProto = headers.get("x-forwarded-proto");
            String scheme = (fwdProto != null && !fwdProto.isEmpty())
                    ? fwdProto
                    : (host.contains(".ts.net") ? "https" : "http");
            sb.append("url=").append(scheme).append("://").append(host).append(path);

            String xff = headers.get("x-forwarded-for");
            String remote = (xff != null && !xff.isEmpty())
                    ? xff
                    : (sock != null && sock.getInetAddress() != null ? sock.getInetAddress().getHostAddress() : "");
            if (!remote.isEmpty()) {
                sb.append(" from=").append(remote);
            }
            String tsUser = headers.get("tailscale-user-login");
            if (tsUser != null && !tsUser.isEmpty()) {
                sb.append(" ts=").append(tsUser);
            }
            String ua = headers.get("user-agent");
            if (ua != null && !ua.isEmpty()) {
                String cleanUa = ua.length() > 48 ? ua.substring(0, 45) + "..." : ua;
                sb.append(" ua=").append(cleanUa);
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    private boolean needsShizukuBind(String toolName) {
        if (toolName == null || McpToolConfig.isLiteFlavor(ctx)) return false;
        if ("shizuku_exec".equals(toolName)
                || "a11y_force_stop_app".equals(toolName)
                || "a11y_virtual_display_visibility".equals(toolName)
                || "a11y_virtual_display_close".equals(toolName)
                || "a11y_inspect_deeplinks".equals(toolName)) {
            return true;
        }
        return !ShizukuBridge.MODE_MAIN.equals(ShizukuBridge.getLaunchMode(ctx))
                && needsVirtualDisplayAwake(toolName);
    }

    private static boolean needsVirtualDisplayAwake(String toolName) {
        if (toolName == null) return false;
        if (toolName.startsWith("vd_")) return true;
        switch (toolName) {
            case "a11y_dump":
            case "a11y_tap":
            case "a11y_double_tap":
            case "a11y_multi_tap":
            case "a11y_tap_sequence":
            case "a11y_long_press":
            case "a11y_swipe":
            case "a11y_pinch":
            case "a11y_scroll":
            case "a11y_click_node":
            case "a11y_set_text":
            case "a11y_vault_fill":
            case "a11y_global_action":
            case "a11y_screenshot":
            case "a11y_pixel_color":
            case "a11y_launch_app":
            case "a11y_open_url":
            case "a11y_wait_for_node":
            case "a11y_scroll_to":
            case "a11y_read_list":
            case "a11y_find_nodes":
            case "a11y_batch":
                return true;
            default:
                return false;
        }
    }

    private static Integer parseStrictNonNegativeInt(Object raw) {
        if (raw == null || raw == JSONObject.NULL) return null;
        if (raw instanceof Integer) {
            int v = (Integer) raw;
            return v >= 0 ? v : null;
        }
        if (raw instanceof Long) {
            long v = (Long) raw;
            return (v >= 0 && v <= Integer.MAX_VALUE) ? (int) v : null;
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (s.isEmpty()) return null;
            try {
                int v = Integer.parseInt(s);
                return v >= 0 ? v : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private boolean launchOnConfiguredDisplay(String pkg, String activity) {
        return launchOnConfiguredDisplay(pkg, activity, null);
    }

    private boolean launchOnConfiguredDisplay(String pkg, String activity, Boolean showWindowOverride) {
        return launchOnConfiguredDisplay(pkg, activity, showWindowOverride, -1);
    }

    private boolean launchOnConfiguredDisplay(String pkg, String activity, Boolean showWindowOverride, int userId) {
        if (pkg == null || pkg.trim().isEmpty()) {
            return false;
        }
        String resolvedMode = ShizukuBridge.getEffectiveLaunchMode(ctx);
        if (ShizukuBridge.MODE_MAIN.equals(resolvedMode)) {
            return ShizukuBridge.launchOnMainDisplay(ctx, pkg, activity, userId);
        }
        ShizukuBridge.setLastVdFailureReason("");
        ShellBackend sb = ShellBackendRegistry.get();
        if (!sb.hasPermission()) {
            ShizukuBridge.setLastVdFailureReason("backend_no_permission: backend=" + sb.getName()
                    + ", shizuku_avail=" + ShizukuBridge.isAvailable()
                    + ", shizuku_perm=" + ShizukuBridge.hasPermission()
                    + ", binder=" + ShizukuBridge.isUserServiceBound());
            return false;
        }
        boolean desktopMode = ShizukuBridge.MODE_DESKTOP.equals(resolvedMode);
        String wantMode = showWindowOverride != null
                ? (showWindowOverride ? ShizukuBridge.VD_WIN_ON : ShizukuBridge.VD_WIN_PILL)
                : ShizukuBridge.getVdWindowMode(ctx);
        int vd = ShizukuBridge.getVirtualDisplayId();
        if (vd > 0 && VirtualDisplayOverlay.isOpenForMode(desktopMode)) {
            VirtualDisplayOverlay.setWindowMode(ctx, wantMode, false);
            return ShizukuBridge.launchOnVirtualDisplay(ctx, pkg, activity, userId);
        }
        sb.ensureBoundBeforeAction(ctx, 4000L);
        VirtualDisplayOverlay.open(ctx, "", desktopMode, showWindowOverride);
        vd = ShizukuBridge.awaitVirtualDisplayReady(5000L);
        if (vd <= 0) {
            if (ShizukuBridge.getLastVdFailureReason().isEmpty()) {
                ShizukuBridge.setLastVdFailureReason("await_vd_ready_timeout(5000ms): canOverlay="
                        + android.provider.Settings.canDrawOverlays(ctx)
                        + ", backend=" + sb.getName()
                        + ", binder=" + ShizukuBridge.isUserServiceBound()
                        + ", vdState=(" + VirtualDisplayOverlay.getDebugState() + ")");
            }
            return false;
        }
        try {
            Thread.sleep(150L);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        return ShizukuBridge.launchOnVirtualDisplay(ctx, pkg, activity, userId);
    }

    private boolean openUrlOnConfiguredDisplay(String url, String pkg, Boolean showWindowOverride) {
        if (url == null || url.trim().isEmpty()) {
            return false;
        }
        String resolvedMode = ShizukuBridge.getEffectiveLaunchMode(ctx);
        if (ShizukuBridge.MODE_MAIN.equals(resolvedMode)) {
            return ShizukuBridge.openUrlOnDisplay(ctx, url, pkg, 0);
        }
        ShizukuBridge.setLastVdFailureReason("");
        ShellBackend sb = ShellBackendRegistry.get();
        if (!sb.hasPermission()) {
            ShizukuBridge.setLastVdFailureReason("backend_no_permission: backend=" + sb.getName()
                    + ", shizuku_avail=" + ShizukuBridge.isAvailable()
                    + ", shizuku_perm=" + ShizukuBridge.hasPermission()
                    + ", binder=" + ShizukuBridge.isUserServiceBound());
            return false;
        }
        boolean desktopMode = ShizukuBridge.MODE_DESKTOP.equals(resolvedMode);
        String wantMode = showWindowOverride != null
                ? (showWindowOverride ? ShizukuBridge.VD_WIN_ON : ShizukuBridge.VD_WIN_PILL)
                : ShizukuBridge.getVdWindowMode(ctx);
        int vd = ShizukuBridge.getVirtualDisplayId();
        if (vd <= 0 || !VirtualDisplayOverlay.isOpenForMode(desktopMode)) {
            sb.ensureBoundBeforeAction(ctx, 4000L);
            VirtualDisplayOverlay.open(ctx, "", desktopMode, showWindowOverride);
            vd = ShizukuBridge.awaitVirtualDisplayReady(5000L);
        } else {
            VirtualDisplayOverlay.setWindowMode(ctx, wantMode, false);
        }
        if (vd <= 0) {
            if (ShizukuBridge.getLastVdFailureReason().isEmpty()) {
                ShizukuBridge.setLastVdFailureReason("await_vd_ready_timeout(5000ms): canOverlay="
                        + android.provider.Settings.canDrawOverlays(ctx)
                        + ", backend=" + sb.getName()
                        + ", binder=" + ShizukuBridge.isUserServiceBound()
                        + ", vdState=(" + VirtualDisplayOverlay.getDebugState() + ")");
            }
            return false;
        }
        return ShizukuBridge.openUrlOnDisplay(ctx, url, pkg, vd);
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
        }
        if (b == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) break;
            off += n;
        }
        return buf;
    }

    private static void sendError(OutputStream out, int code, String message) throws Exception {
        JSONObject err = new JSONObject();
        err.put("error", message);
        sendJson(out, code, err.toString());
    }

    private static boolean isEscapeGlobalAction(String action) {
        if (action == null) return false;
        String a = action.trim().toLowerCase();
        return "home".equals(a) || "back".equals(a) || "recents".equals(a) || "lock_screen".equals(a);
    }

    private static String mapRestPathToTool(String path) {
        if ("/api/notifications".equals(path)) return "a11y_get_notifications";
        if ("/api/launch".equals(path)) return "a11y_launch_app";
        if ("/api/dump".equals(path)) return "a11y_dump";
        if ("/api/tap".equals(path)) return "a11y_tap";
        if ("/api/swipe".equals(path)) return "a11y_swipe";
        if ("/api/click".equals(path)) return "a11y_click_node";
        if ("/api/text".equals(path)) return "a11y_set_text";
        if ("/api/key".equals(path)) return "a11y_global_action";
        if ("/api/screenshot".equals(path)) return "a11y_screenshot";
        return null;
    }

    private static void sendJson(OutputStream out, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        boolean gzipped = false;
        if (Boolean.TRUE.equals(CLIENT_ACCEPTS_GZIP.get()) && bytes.length >= 1024) {
            try {
                java.io.ByteArrayOutputStream gzOut = new java.io.ByteArrayOutputStream(bytes.length / 2);
                try (java.util.zip.GZIPOutputStream gzos = new java.util.zip.GZIPOutputStream(gzOut)) {
                    gzos.write(bytes);
                }
                byte[] comp = gzOut.toByteArray();
                if (comp.length < bytes.length) {
                    bytes = comp;
                    gzipped = true;
                }
            } catch (Throwable ignored) {
            }
        }
        String status = code == 200 ? "200 OK"
                : code == 202 ? "202 Accepted"
                : code == 204 ? "204 No Content"
                : code == 401 ? "401 Unauthorized"
                : code == 403 ? "403 Forbidden"
                : code == 404 ? "404 Not Found"
                : code == 405 ? "405 Method Not Allowed"
                : code == 413 ? "413 Payload Too Large"
                : code == 423 ? "423 Locked"
                : code == 429 ? "429 Too Many Requests"
                : code == 501 ? "501 Not Implemented"
                : "503 Service Unavailable";
        String mcpSid = RESPONSE_MCP_SESSION_ID.get();
        String hdr = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + (gzipped ? "Content-Encoding: gzip\r\nVary: Accept-Encoding\r\n" : "")
                + (mcpSid != null && !mcpSid.isEmpty() ? "Mcp-Session-Id: " + mcpSid + "\r\n" : "")
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Headers: Authorization, Content-Type, Accept, Mcp-Session-Id, Last-Event-ID, MCP-Protocol-Version, X-OTP, X-Webhook-Secret\r\n"
                + "Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n"
                + "Access-Control-Expose-Headers: Mcp-Session-Id, MCP-Protocol-Version\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + (Boolean.TRUE.equals(CLIENT_KEEP_ALIVE.get()) ? "Connection: keep-alive\r\nKeep-Alive: timeout=25, max=64\r\n\r\n" : "Connection: close\r\n\r\n");
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private void putToolModeFields(JSONObject target) {
        if (target == null) return;
        try {
            target.put("build_flavor", McpToolConfig.isLiteFlavor(ctx) ? "lite" : "full");
            target.put("tool_mode", McpToolConfig.getEffectiveToolMode(ctx));
            target.put("gateway_mode_enabled", McpToolConfig.isGatewayModeEnabled(ctx));
            target.put("phone_use_fast_mode_enabled", McpToolConfig.isPhoneUseFastModeEnabled(ctx));
            target.put("phone_use_fast_mode_active", McpToolConfig.isPhoneUseFastModeActive(ctx));
            target.put("exposed_tool_count", McpToolConfig.getExposedToolCount(ctx));
        } catch (Throwable ignored) {
        }
    }
}
