package com.djjproject.a11ymcp;

import java.util.List;

/**
 * Position-based overlap merge algorithm for scrolled list pages.
 * Preserves legitimate duplicate rows (e.g. "OK", "0 KRW") while removing
 * overlapping rows across consecutive scroll frames, tolerating clipped edge
 * items and sticky headers.
 */
public final class ListMerge {
    public static final int EDGE_SLACK = 2;
    public static final int MIN_RUN_AFTER_HEADER = 2;

    private ListMerge() {
    }

    /**
     * Returns the index in {@code next} where new (non-overlapping) items start.
     * Returns {@code 0} if no overlap is found (all items in {@code next} are new).
     */
    public static int mergeOffset(List<String> prev, List<String> next) {
        if (prev == null || prev.isEmpty() || next == null || next.isEmpty()) {
            return 0;
        }
        int prevSize = prev.size();
        int nextSize = next.size();

        int bestScore = 0;
        int bestNextStart = 0;

        int maxPrevTrim = Math.min(EDGE_SLACK, prevSize - 1);
        int maxNextSkip = Math.min(EDGE_SLACK, nextSize - 1);

        for (int nextSkip = 0; nextSkip <= maxNextSkip; nextSkip++) {
            int minRun = (nextSkip > 0) ? MIN_RUN_AFTER_HEADER : 1;
            for (int prevTrim = 0; prevTrim <= maxPrevTrim; prevTrim++) {
                int prevEnd = prevSize - prevTrim;
                int maxLen = Math.min(prevEnd, nextSize - nextSkip);
                for (int len = maxLen; len >= minRun; len--) {
                    if (matchesRun(prev, prevEnd - len, next, nextSkip, len)) {
                        int score = len * 10 - nextSkip * 2 - prevTrim;
                        if (score > bestScore) {
                            bestScore = score;
                            bestNextStart = nextSkip + len;
                        }
                        break;
                    }
                }
            }
        }
        return bestNextStart;
    }

    private static boolean matchesRun(List<String> prev, int prevStart,
                                      List<String> next, int nextStart, int len) {
        for (int i = 0; i < len; i++) {
            String a = prev.get(prevStart + i);
            String b = next.get(nextStart + i);
            if (a == null ? b != null : !a.equals(b)) {
                return false;
            }
        }
        return true;
    }
}
