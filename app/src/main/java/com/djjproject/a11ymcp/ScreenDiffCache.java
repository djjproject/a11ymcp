package com.djjproject.a11ymcp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

/**
 * Per-client UI tree cache that computes compact line-level diffs when the
 * foreground package and window signature remain unchanged.
 */
public final class ScreenDiffCache {
    private static final int MAX_CLIENTS = 32;

    public static final class ScreenSnapshot {
        public final String pkg;
        public final String winSig;
        public final int generation;
        public final List<String> lines;

        public ScreenSnapshot(String pkg, String winSig, int generation, List<String> lines) {
            this.pkg = pkg != null ? pkg : "";
            this.winSig = winSig != null ? winSig : "";
            this.generation = generation;
            this.lines = lines != null ? lines : new ArrayList<>();
        }
    }

    private final Map<String, ScreenSnapshot> byClient =
            new LinkedHashMap<String, ScreenSnapshot>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ScreenSnapshot> eldest) {
                    return size() > MAX_CLIENTS;
                }
            };

    private static final ScreenDiffCache INSTANCE = new ScreenDiffCache();

    private ScreenDiffCache() {
    }

    public static ScreenDiffCache getInstance() {
        return INSTANCE;
    }

    public synchronized void invalidateClient(String clientId) {
        if (clientId != null) {
            byClient.remove(clientId);
        }
    }

    public synchronized void clearAll() {
        byClient.clear();
    }

    public synchronized JSONObject computeDiff(String clientId, ScreenSnapshot next, boolean allowDiff) {
        return computeDiff(clientId, next, allowDiff, 0);
    }

    public synchronized JSONObject computeDiff(
            String clientId, ScreenSnapshot next, boolean allowDiff, int maxNodes) {
        JSONObject out = new JSONObject();
        String key = (clientId != null && !clientId.isEmpty()) ? clientId : "default";
        ScreenSnapshot prev = byClient.get(key);
        byClient.put(key, next);
        int cap = maxNodes > 0 ? maxNodes : 0;

        try {
            out.put("generation", next.generation);
            out.put("package", next.pkg);

            if (!allowDiff || prev == null
                    || !prev.pkg.equals(next.pkg)
                    || !prev.winSig.equals(next.winSig)) {
                out.put("diff", false);
                out.put("unchanged", false);
                putTreeWithCap(out, next.lines, cap);
                return out;
            }

            Map<String, Integer> prevCounts = new HashMap<>();
            for (String l : prev.lines) {
                prevCounts.put(l, prevCounts.getOrDefault(l, 0) + 1);
            }
            Map<String, Integer> nextCounts = new HashMap<>();
            for (String l : next.lines) {
                nextCounts.put(l, nextCounts.getOrDefault(l, 0) + 1);
            }

            List<String> added = new ArrayList<>();
            for (String l : next.lines) {
                int pc = prevCounts.getOrDefault(l, 0);
                if (pc > 0) {
                    prevCounts.put(l, pc - 1);
                } else {
                    added.add("+ " + l);
                }
            }
            List<String> removed = new ArrayList<>();
            for (String l : prev.lines) {
                int nc = nextCounts.getOrDefault(l, 0);
                if (nc > 0) {
                    nextCounts.put(l, nc - 1);
                } else {
                    removed.add("- " + l);
                }
            }

            if (added.isEmpty() && removed.isEmpty()) {
                out.put("diff", true);
                out.put("unchanged", true);
                out.put("node_count", next.lines.size());
                if (!next.lines.isEmpty()) {
                    int sumLimit = cap > 0 ? Math.min(20, cap) : 20;
                    out.put("summary", buildSummary(next.lines, sumLimit));
                    if (next.lines.size() > sumLimit) {
                        out.put("truncated", true);
                    }
                }
                return out;
            }

            int totalChanges = added.size() + removed.size();
            if (next.lines.isEmpty() || totalChanges > Math.max(4, (int) (next.lines.size() * 0.6))) {
                out.put("diff", false);
                out.put("unchanged", false);
                putTreeWithCap(out, next.lines, cap);
                return out;
            }

            out.put("diff", true);
            out.put("unchanged", false);
            if (cap > 0 && totalChanges > cap) {
                // Prioritize newly added lines (clickable targets on the new screen), then removed lines
                StringBuilder sb = new StringBuilder();
                int shown = 0;
                for (String a : added) {
                    if (shown >= cap) break;
                    if (shown > 0) sb.append('\n');
                    sb.append(a);
                    shown++;
                }
                for (String r : removed) {
                    if (shown >= cap) break;
                    if (shown > 0) sb.append('\n');
                    sb.append(r);
                    shown++;
                }
                sb.append("\n... (+").append(totalChanges - shown).append(" more changes)");
                out.put("changes", sb.toString());
                out.put("truncated", true);
                out.put("total_changes", totalChanges);
                out.put("shown_changes", shown);
            } else {
                StringBuilder sb = new StringBuilder();
                for (String r : removed) {
                    sb.append(r).append('\n');
                }
                for (String a : added) {
                    sb.append(a).append('\n');
                }
                out.put("changes", sb.toString().trim());
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void putTreeWithCap(JSONObject out, List<String> lines, int cap) throws Exception {
        if (cap > 0 && lines.size() > cap) {
            out.put("tree", buildSummary(lines, cap));
            out.put("truncated", true);
            out.put("total_nodes", lines.size());
            out.put("shown_nodes", cap);
        } else {
            out.put("tree", joinLines(lines));
        }
    }

    public static String buildSummary(List<String> lines, int maxLines) {
        int limit = Math.min(lines.size(), maxLines);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        if (lines.size() > limit) {
            sb.append("\n... (+").append(lines.size() - limit).append(" more)");
        }
        return sb.toString();
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        return sb.toString();
    }
}
