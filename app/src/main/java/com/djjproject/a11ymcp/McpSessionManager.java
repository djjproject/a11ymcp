package com.djjproject.a11ymcp;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONObject;

/**
 * Manages MCP Streamable HTTP (2025-03-26) sessions, resumable SSE event ring buffers
 * (Last-Event-ID replay), and server-to-client SSE notification delivery.
 */
public final class McpSessionManager {

    private static final int MAX_SESSIONS = 32;
    private static final int MAX_EVENTS_PER_SESSION = 200;
    private static final long SESSION_TTL_MS = 30L * 60L * 1000L; // 30 minutes
    private static final int MAX_GLOBAL_SSE_STREAMS = 12;

    public static final class SseEvent {
        public final long seq;
        public final String id;
        public final String eventType;
        public final String data;

        SseEvent(long seq, String id, String eventType, String data) {
            this.seq = seq;
            this.id = id;
            this.eventType = eventType;
            this.data = data;
        }
    }

    public static final class Subscriber {
        private final LinkedBlockingQueue<SseEvent> queue = new LinkedBlockingQueue<>(MAX_EVENTS_PER_SESSION);
        private volatile boolean closed = false;

        public SseEvent poll(long timeoutMs) throws InterruptedException {
            return queue.poll(timeoutMs, TimeUnit.MILLISECONDS);
        }

        public boolean isClosed() {
            return closed;
        }

        public void offer(SseEvent ev) {
            if (closed || ev == null) return;
            while (!queue.offer(ev)) {
                queue.poll();
            }
        }

        public void close() {
            closed = true;
            queue.clear();
        }
    }

    public static final class Session {
        public final String sessionId;
        public final String authOwner;
        public final long createdAtMs;
        public volatile long lastActiveMs;
        private volatile boolean closed = false;
        private final AtomicLong nextSeq = new AtomicLong(1L);
        private final ArrayDeque<SseEvent> ring = new ArrayDeque<>(MAX_EVENTS_PER_SESSION);
        private Subscriber activeGetSubscriber = null;

        Session(String sessionId, String authOwner) {
            this.sessionId = sessionId;
            this.authOwner = authOwner != null ? authOwner : "";
            long now = System.currentTimeMillis();
            this.createdAtMs = now;
            this.lastActiveMs = now;
        }

        public void touch() {
            this.lastActiveMs = System.currentTimeMillis();
        }

        public boolean isClosed() {
            return closed;
        }

        public synchronized SseEvent recordAndDispatch(String jsonData, boolean pushToGetStream) {
            touch();
            long seq = nextSeq.getAndIncrement();
            String id = sessionId + ":" + seq;
            SseEvent ev = new SseEvent(seq, id, "message", jsonData);
            if (ring.size() >= MAX_EVENTS_PER_SESSION) {
                ring.pollFirst();
            }
            ring.addLast(ev);
            if (pushToGetStream && activeGetSubscriber != null && !activeGetSubscriber.isClosed()) {
                activeGetSubscriber.offer(ev);
            }
            return ev;
        }

        public synchronized List<SseEvent> replayAfter(String lastEventId) {
            touch();
            List<SseEvent> out = new ArrayList<>();
            if (lastEventId == null || lastEventId.trim().isEmpty()) {
                return out;
            }
            long lastSeq = parseSeq(lastEventId.trim());
            if (lastSeq < 0) return out;
            for (SseEvent ev : ring) {
                if (ev.seq > lastSeq) {
                    out.add(ev);
                }
            }
            return out;
        }

        private long parseSeq(String rawId) {
            try {
                int colon = rawId.lastIndexOf(':');
                String num = colon >= 0 ? rawId.substring(colon + 1) : rawId;
                return Long.parseLong(num.trim());
            } catch (Exception ignored) {
                return -1L;
            }
        }

        public synchronized Subscriber attachGetSubscriber() {
            touch();
            if (activeGetSubscriber != null) {
                activeGetSubscriber.close();
            }
            Subscriber sub = new Subscriber();
            activeGetSubscriber = sub;
            return sub;
        }

        public synchronized void detachGetSubscriber(Subscriber sub) {
            if (activeGetSubscriber == sub) {
                activeGetSubscriber = null;
            }
            if (sub != null) {
                sub.close();
            }
        }

        public synchronized void close() {
            closed = true;
            if (activeGetSubscriber != null) {
                activeGetSubscriber.close();
                activeGetSubscriber = null;
            }
            ring.clear();
        }
    }

    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final AtomicInteger globalSseCount = new AtomicInteger(0);

    public synchronized Session createSession(String authOwner) {
        pruneExpiredLocked();
        if (sessions.size() >= MAX_SESSIONS) {
            Iterator<Map.Entry<String, Session>> it = sessions.entrySet().iterator();
            if (it.hasNext()) {
                Map.Entry<String, Session> oldest = it.next();
                oldest.getValue().close();
                it.remove();
            }
        }
        String sid = UUID.randomUUID().toString();
        Session s = new Session(sid, authOwner);
        sessions.put(sid, s);
        return s;
    }

    public synchronized Session getSession(String sessionId, String authOwner) {
        if (sessionId == null || sessionId.trim().isEmpty()) return null;
        pruneExpiredLocked();
        Session s = sessions.get(sessionId.trim());
        if (s == null || s.isClosed()) return null;
        if (!s.authOwner.isEmpty() && authOwner != null && !authOwner.isEmpty()
                && !s.authOwner.equals(authOwner)) {
            return null;
        }
        s.touch();
        return s;
    }

    public synchronized boolean deleteSession(String sessionId, String authOwner) {
        if (sessionId == null || sessionId.trim().isEmpty()) return false;
        Session s = sessions.get(sessionId.trim());
        if (s == null) return false;
        if (!s.authOwner.isEmpty() && authOwner != null && !authOwner.isEmpty()
                && !s.authOwner.equals(authOwner)) {
            return false;
        }
        sessions.remove(sessionId.trim());
        s.close();
        return true;
    }

    public boolean tryAcquireGlobalSseSlot() {
        while (true) {
            int cur = globalSseCount.get();
            if (cur >= MAX_GLOBAL_SSE_STREAMS) return false;
            if (globalSseCount.compareAndSet(cur, cur + 1)) return true;
        }
    }

    public void releaseGlobalSseSlot() {
        int v = globalSseCount.decrementAndGet();
        if (v < 0) globalSseCount.set(0);
    }

    public void broadcastToolsListChanged() {
        try {
            JSONObject notif = new JSONObject();
            notif.put("jsonrpc", "2.0");
            notif.put("method", "notifications/tools/list_changed");
            String payload = notif.toString();
            List<Session> snapshot;
            synchronized (this) {
                pruneExpiredLocked();
                snapshot = new ArrayList<>(sessions.values());
            }
            for (Session s : snapshot) {
                if (!s.isClosed()) {
                    s.recordAndDispatch(payload, true);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public synchronized void closeAll() {
        for (Session s : sessions.values()) {
            s.close();
        }
        sessions.clear();
    }

    private void pruneExpiredLocked() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Session>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            Session s = it.next().getValue();
            if (s.isClosed() || (now - s.lastActiveMs) > SESSION_TTL_MS) {
                s.close();
                it.remove();
            }
        }
    }

    public static void writeSseHeaders(OutputStream out, String sessionId) throws IOException {
        StringBuilder hdr = new StringBuilder();
        hdr.append("HTTP/1.1 200 OK\r\n");
        hdr.append("Content-Type: text/event-stream; charset=utf-8\r\n");
        hdr.append("Cache-Control: no-cache, no-transform\r\n");
        hdr.append("X-Accel-Buffering: no\r\n");
        hdr.append("Connection: close\r\n");
        if (sessionId != null && !sessionId.isEmpty()) {
            hdr.append("Mcp-Session-Id: ").append(sessionId).append("\r\n");
        }
        hdr.append("Access-Control-Allow-Origin: *\r\n");
        hdr.append("Access-Control-Allow-Headers: Authorization, Content-Type, Accept, Mcp-Session-Id, Last-Event-ID, MCP-Protocol-Version, X-OTP, X-Webhook-Secret\r\n");
        hdr.append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n");
        hdr.append("Access-Control-Expose-Headers: Mcp-Session-Id, MCP-Protocol-Version\r\n\r\n");
        out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    public static void writeSseEvent(OutputStream out, SseEvent ev) throws IOException {
        StringBuilder sb = new StringBuilder();
        if (ev.id != null && !ev.id.isEmpty()) {
            sb.append("id: ").append(ev.id).append("\n");
        }
        if (ev.eventType != null && !ev.eventType.isEmpty()) {
            sb.append("event: ").append(ev.eventType).append("\n");
        }
        String data = ev.data != null ? ev.data : "";
        String[] lines = data.split("\n", -1);
        for (String line : lines) {
            sb.append("data: ").append(line).append("\n");
        }
        sb.append("\n");
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    public static void writeSseComment(OutputStream out, String comment) throws IOException {
        String payload = ": " + (comment != null ? comment : "keepalive") + "\n\n";
        out.write(payload.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
