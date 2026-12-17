package com.djjproject.a11ymcp;

import java.nio.charset.StandardCharsets;

/**
 * Pure Java QR Code encoder (Byte mode, Versions 1..18, ECC Level L/M) with zero external dependencies.
 */
public final class PureQrEncoder {
    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            EXP[i + 255] = x;
            LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) {
                x ^= 0x11d;
            }
        }
        EXP[510] = EXP[0];
        EXP[511] = EXP[1];
    }

    // Version 1..18 total codewords, ECC codewords per block, and block counts for ECC Level M (index 0) and L (index 1).
    // Format per entry: { totalCodewords, ecPerBlock_M, b1_M, b1Data_M, b2_M, b2Data_M }
    private static final int[][] VERSION_M = {
            null,
            { 26, 10, 1, 16, 0, 0 },
            { 44, 16, 1, 28, 0, 0 },
            { 70, 26, 1, 44, 0, 0 },
            { 100, 18, 2, 32, 0, 0 },
            { 134, 24, 2, 43, 0, 0 },
            { 172, 16, 4, 27, 0, 0 },
            { 196, 18, 4, 31, 0, 0 },
            { 242, 22, 2, 38, 2, 39 },
            { 292, 22, 3, 36, 2, 37 },
            { 346, 26, 4, 43, 1, 44 },
            { 404, 30, 1, 50, 4, 51 },
            { 466, 22, 6, 36, 2, 37 },
            { 532, 22, 8, 37, 1, 38 },
            { 581, 24, 4, 40, 5, 41 },
            { 655, 24, 5, 41, 5, 42 },
            { 733, 28, 7, 45, 3, 46 },
            { 815, 28, 10, 46, 1, 47 },
            { 901, 26, 9, 43, 4, 44 }
    };

    private static final int[][] ALIGN_POS = {
            null,
            {},
            { 6, 18 },
            { 6, 22 },
            { 6, 26 },
            { 6, 30 },
            { 6, 34 },
            { 6, 22, 38 },
            { 6, 24, 42 },
            { 6, 26, 46 },
            { 6, 28, 50 },
            { 6, 30, 54 },
            { 6, 32, 58 },
            { 6, 34, 62 },
            { 6, 26, 46, 66 },
            { 6, 26, 48, 70 },
            { 6, 26, 50, 74 },
            { 6, 30, 54, 78 },
            { 6, 30, 56, 82 }
    };

    private PureQrEncoder() {
    }

    public static boolean[][] encode(String text) {
        if (text == null) {
            throw new IllegalArgumentException("text is null");
        }
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > 512) {
            throw new IllegalArgumentException("Payload exceeds 512 UTF-8 bytes");
        }

        int version = -1;
        for (int v = 1; v < VERSION_M.length; v++) {
            int dataBytes = VERSION_M[v][2] * VERSION_M[v][3] + VERSION_M[v][4] * VERSION_M[v][5];
            int headerBits = 4 + (v <= 9 ? 8 : 16);
            int capacityBytes = (dataBytes * 8 - headerBits) / 8;
            if (utf8.length <= capacityBytes) {
                version = v;
                break;
            }
        }
        if (version < 0) {
            throw new IllegalArgumentException("Payload too large for QR V1..V18");
        }

        int[] spec = VERSION_M[version];
        int totalDataBytes = spec[2] * spec[3] + spec[4] * spec[5];
        int[] bits = new int[totalDataBytes * 8];
        int bitIdx = 0;

        // Byte mode indicator (0100)
        bitIdx = writeBits(bits, bitIdx, 0b0100, 4);
        int countBits = version <= 9 ? 8 : 16;
        bitIdx = writeBits(bits, bitIdx, utf8.length, countBits);
        for (byte b : utf8) {
            bitIdx = writeBits(bits, bitIdx, b & 0xFF, 8);
        }
        int terminator = Math.min(4, totalDataBytes * 8 - bitIdx);
        bitIdx = writeBits(bits, bitIdx, 0, terminator);
        while ((bitIdx & 7) != 0) {
            bits[bitIdx++] = 0;
        }
        byte[] data = new byte[totalDataBytes];
        for (int i = 0; i < totalDataBytes; i++) {
            int val = 0;
            for (int b = 0; b < 8; b++) {
                val = (val << 1) | bits[i * 8 + b];
            }
            data[i] = (byte) val;
        }
        int dataPos = bitIdx / 8;
        int[] pad = { 0xEC, 0x11 };
        int padIdx = 0;
        while (dataPos < totalDataBytes) {
            data[dataPos++] = (byte) pad[padIdx & 1];
            padIdx++;
        }

        // Split into blocks & compute Reed-Solomon ECC
        int ecLen = spec[1];
        int b1 = spec[2], b1Len = spec[3];
        int b2 = spec[4], b2Len = spec[5];
        int totalBlocks = b1 + b2;
        byte[][] dataBlocks = new byte[totalBlocks][];
        byte[][] ecBlocks = new byte[totalBlocks][];
        byte[] gen = rsGenerator(ecLen);

        int offset = 0;
        for (int i = 0; i < totalBlocks; i++) {
            int len = (i < b1) ? b1Len : b2Len;
            byte[] blk = new byte[len];
            System.arraycopy(data, offset, blk, 0, len);
            offset += len;
            dataBlocks[i] = blk;
            ecBlocks[i] = rsRemainder(blk, gen, ecLen);
        }

        // Interleave data and ECC codewords
        byte[] finalBytes = new byte[spec[0]];
        int fPos = 0;
        int maxDataLen = Math.max(b1Len, b2Len);
        for (int col = 0; col < maxDataLen; col++) {
            for (int i = 0; i < totalBlocks; i++) {
                if (col < dataBlocks[i].length) {
                    finalBytes[fPos++] = dataBlocks[i][col];
                }
            }
        }
        for (int col = 0; col < ecLen; col++) {
            for (int i = 0; i < totalBlocks; i++) {
                finalBytes[fPos++] = ecBlocks[i][col];
            }
        }

        int size = version * 4 + 17;
        boolean[][] best = null;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] isFunc = new boolean[size][size];
            boolean[][] mod = new boolean[size][size];
            drawFunctionPatterns(version, size, mod, isFunc);
            placeDataBits(size, mod, isFunc, finalBytes);
            applyMask(size, mod, isFunc, mask);
            drawFormatBits(size, mod, mask);
            if (version >= 7) {
                drawVersionBits(version, size, mod);
            }
            int p = computePenalty(size, mod);
            if (p < bestPenalty) {
                bestPenalty = p;
                best = mod;
            }
        }
        return best;
    }

    private static int writeBits(int[] buf, int pos, int val, int count) {
        for (int i = count - 1; i >= 0; i--) {
            buf[pos++] = (val >>> i) & 1;
        }
        return pos;
    }

    private static byte[] rsGenerator(int degree) {
        byte[] res = new byte[degree];
        res[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                res[j] = (byte) gfMul(res[j] & 0xFF, root);
                if (j + 1 < degree) {
                    res[j] ^= res[j + 1];
                }
            }
            root = gfMul(root, 2);
        }
        return res;
    }

    private static byte[] rsRemainder(byte[] data, byte[] gen, int ecLen) {
        byte[] rem = new byte[ecLen];
        for (byte b : data) {
            int factor = (b ^ rem[0]) & 0xFF;
            System.arraycopy(rem, 1, rem, 0, ecLen - 1);
            rem[ecLen - 1] = 0;
            for (int i = 0; i < ecLen; i++) {
                rem[i] ^= (byte) gfMul(gen[i] & 0xFF, factor);
            }
        }
        return rem;
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) return 0;
        return EXP[LOG[a] + LOG[b]];
    }

    private static void drawFunctionPatterns(int version, int size, boolean[][] mod, boolean[][] isFunc) {
        // Timing patterns
        for (int i = 0; i < size; i++) {
            boolean dark = (i & 1) == 0;
            setFunc(mod, isFunc, 6, i, dark);
            setFunc(mod, isFunc, i, 6, dark);
        }
        // Finder patterns
        drawFinder(mod, isFunc, size, 0, 0);
        drawFinder(mod, isFunc, size, size - 7, 0);
        drawFinder(mod, isFunc, size, 0, size - 7);
        // Alignment patterns
        int[] ap = ALIGN_POS[version];
        for (int r : ap) {
            for (int c : ap) {
                if ((r == 6 && c == 6) || (r == 6 && c == size - 7) || (r == size - 7 && c == 6)) {
                    continue;
                }
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        boolean dark = Math.max(Math.abs(dx), Math.abs(dy)) != 1;
                        setFunc(mod, isFunc, r + dy, c + dx, dark);
                    }
                }
            }
        }
        // Dark module
        setFunc(mod, isFunc, size - 8, 8, true);
        // Reserve format info areas
        for (int i = 0; i < 9; i++) {
            if (i != 6) {
                isFunc[8][i] = true;
                isFunc[i][8] = true;
            }
        }
        for (int i = 0; i < 8; i++) {
            isFunc[8][size - 1 - i] = true;
            isFunc[size - 1 - i][8] = true;
        }
        if (version >= 7) {
            for (int r = 0; r < 6; r++) {
                for (int c = 0; c < 3; c++) {
                    isFunc[r][size - 11 + c] = true;
                    isFunc[size - 11 + c][r] = true;
                }
            }
        }
    }

    private static void drawFinder(boolean[][] mod, boolean[][] isFunc, int size, int r0, int c0) {
        for (int dy = -1; dy <= 7; dy++) {
            for (int dx = -1; dx <= 7; dx++) {
                int r = r0 + dy;
                int c = c0 + dx;
                if (r < 0 || r >= size || c < 0 || c >= size) continue;
                int dist = Math.max(Math.abs(dy - 3), Math.abs(dx - 3));
                boolean dark = (dist == 0 || dist == 1 || dist == 3) && dy >= 0 && dy <= 6 && dx >= 0 && dx <= 6;
                setFunc(mod, isFunc, r, c, dark);
            }
        }
    }

    private static void setFunc(boolean[][] mod, boolean[][] isFunc, int r, int c, boolean dark) {
        mod[r][c] = dark;
        isFunc[r][c] = true;
    }

    private static void placeDataBits(int size, boolean[][] mod, boolean[][] isFunc, byte[] data) {
        int bitIdx = 0;
        int totalBits = data.length * 8;
        boolean up = true;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int step = 0; step < size; step++) {
                int r = up ? (size - 1 - step) : step;
                for (int j = 0; j < 2; j++) {
                    int c = right - j;
                    if (!isFunc[r][c]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            dark = ((data[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0;
                            bitIdx++;
                        }
                        mod[r][c] = dark;
                    }
                }
            }
            up = !up;
        }
    }

    private static void applyMask(int size, boolean[][] mod, boolean[][] isFunc, int mask) {
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (isFunc[r][c]) continue;
                boolean inv = false;
                switch (mask) {
                    case 0: inv = ((r + c) & 1) == 0; break;
                    case 1: inv = (r & 1) == 0; break;
                    case 2: inv = (c % 3) == 0; break;
                    case 3: inv = ((r + c) % 3) == 0; break;
                    case 4: inv = (((r / 2) + (c / 3)) & 1) == 0; break;
                    case 5: inv = ((r * c) % 2 + (r * c) % 3) == 0; break;
                    case 6: inv = (((r * c) % 2 + (r * c) % 3) & 1) == 0; break;
                    case 7: inv = ((((r + c) % 2) + ((r * c) % 3)) & 1) == 0; break;
                }
                if (inv) {
                    mod[r][c] = !mod[r][c];
                }
            }
        }
    }

    private static void drawFormatBits(int size, boolean[][] mod, int mask) {
        // ECC Level M = 00
        int data = (0b00 << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ (((rem >>> 9) & 1) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++) mod[8][i] = ((bits >>> i) & 1) != 0;
        mod[8][7] = ((bits >>> 6) & 1) != 0;
        mod[8][8] = ((bits >>> 7) & 1) != 0;
        mod[7][8] = ((bits >>> 8) & 1) != 0;
        for (int i = 9; i < 15; i++) mod[14 - i][8] = ((bits >>> i) & 1) != 0;

        for (int i = 0; i < 8; i++) mod[8][size - 1 - i] = ((bits >>> i) & 1) != 0;
        for (int i = 8; i < 15; i++) mod[size - 15 + i][8] = ((bits >>> i) & 1) != 0;
        mod[size - 8][8] = true;
    }

    private static void drawVersionBits(int version, int size, boolean[][] mod) {
        int rem = version;
        for (int i = 0; i < 12; i++) {
            rem = (rem << 1) ^ (((rem >>> 11) & 1) * 0x1F25);
        }
        int bits = (version << 12) | rem;
        for (int i = 0; i < 18; i++) {
            boolean dark = ((bits >>> i) & 1) != 0;
            int r = i / 3;
            int c = size - 11 + (i % 3);
            mod[r][c] = dark;
            mod[c][r] = dark;
        }
    }

    private static int computePenalty(int size, boolean[][] mod) {
        int penalty = 0;
        for (int r = 0; r < size; r++) {
            int run = 1;
            for (int c = 1; c < size; c++) {
                if (mod[r][c] == mod[r][c - 1]) {
                    run++;
                    if (run == 5) penalty += 3;
                    else if (run > 5) penalty += 1;
                } else {
                    run = 1;
                }
            }
        }
        for (int c = 0; c < size; c++) {
            int run = 1;
            for (int r = 1; r < size; r++) {
                if (mod[r][c] == mod[r - 1][c]) {
                    run++;
                    if (run == 5) penalty += 3;
                    else if (run > 5) penalty += 1;
                } else {
                    run = 1;
                }
            }
        }
        for (int r = 0; r < size - 1; r++) {
            for (int c = 0; c < size - 1; c++) {
                boolean b = mod[r][c];
                if (b == mod[r][c + 1] && b == mod[r + 1][c] && b == mod[r + 1][c + 1]) {
                    penalty += 3;
                }
            }
        }
        int darkCount = 0;
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (mod[r][c]) darkCount++;
            }
        }
        int pct = (darkCount * 100) / (size * size);
        penalty += (Math.abs(pct - 50) / 5) * 10;
        return penalty;
    }
}
