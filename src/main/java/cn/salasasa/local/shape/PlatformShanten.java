package cn.salasasa.local.shape;

import java.util.concurrent.ConcurrentHashMap;

/** Salasasa's general-form distance also counts isolated tiles in incomplete hands. */
public final class PlatformShanten {
    private PlatformShanten() {}

    private static final int[] FIVE = {1, 5, 25, 125, 625, 3125, 15625, 78125, 390625};
    private static final ConcurrentHashMap<Integer, Long> SUITS = new ConcurrentHashMap<>();
    private static final int MELD = 1 << 12, PARTIAL = 1 << 6;

    private static int alternative(long packed, int side) {
        return (int) (packed >> (side * 24)) & 0xffffff;
    }

    private static long pack(int a, int b) {
        return a | ((long) b << 24);
    }

    private static long solve(int[] ranks, int pos) {
        if (pos == 9) {
            int block = 0, tail = 0;
            for (int i = 0; i < 9; i++) {
                block += ranks[i];
                if (i < 7 && ranks[i + 1] == 0 && ranks[i + 2] == 0) {
                    tail += PARTIAL * (block / 2) + block % 2;
                    block = 0;
                }
            }
            tail += PARTIAL * (block / 2) + block % 2;
            return pack(tail, tail);
        }
        long best = solve(ranks, pos + 1);
        if (pos < 7 && ranks[pos] > 0 && ranks[pos + 1] > 0 && ranks[pos + 2] > 0) {
            ranks[pos]--;
            ranks[pos + 1]--;
            ranks[pos + 2]--;
            best = merge(best, solve(ranks, pos));
            ranks[pos]++;
            ranks[pos + 1]++;
            ranks[pos + 2]++;
        }
        if (ranks[pos] >= 3) {
            ranks[pos] -= 3;
            best = merge(best, solve(ranks, pos + 1));
            ranks[pos] += 3;
        }
        return best;
    }

    private static long merge(long current, long tail) {
        int a = alternative(current, 0), b = alternative(current, 1);
        int x = alternative(tail, 0) + MELD, y = alternative(tail, 1) + MELD;
        if ((x % 64) < (a % 64) || (x % 64) == (a % 64) && (x / 64 % 64) < (a / 64 % 64)) a = x;
        if (y / 64 > b / 64) b = y;
        return pack(a, b);
    }

    private static long suit(int[] counts, int offset) {
        int code = 0;
        for (int i = 0; i < 9; i++) code += FIVE[i] * counts[offset + i];
        Long cached = SUITS.get(code);
        if (cached != null) return cached;
        var ranks = new int[9];
        System.arraycopy(counts, offset, ranks, 0, 9);
        long result = solve(ranks, 0);
        if (SUITS.size() < 96_000) SUITS.putIfAbsent(code, result);
        return result;
    }

    private static int honors(int[] counts) {
        int result = 0;
        for (int i = 27; i < 34; i++)
            result += counts[i] >= 3 ? MELD : counts[i] == 2 ? PARTIAL : counts[i];
        return result;
    }

    private static int value(long[] suits, int honors, int open, boolean head) {
        int best = 13;
        for (int mask = 0; mask < 8; mask++) {
            int v = honors + open * MELD;
            for (int i = 0; i < 3; i++) v += alternative(suits[i], mask >> i & 1);
            int m = v / MELD, d = v / PARTIAL % 64, s = v % 64;
            if (m > 4) {
                d += m - 4;
                m = 4;
            }
            if (m + d > 4) {
                s += m + d - 4;
                d = 4 - m;
            }
            s = Math.min(s, (head ? 4 : 5) - m - d);
            best = Math.min(best, 13 - 3 * m - 2 * (d + (head ? 1 : 0)) - s);
        }
        return best;
    }

    public static int general(int[] c, int open) {
        long[] sides = {suit(c, 0), suit(c, 9), suit(c, 18)};
        int z = honors(c), best = value(sides, z, open, false);
        for (int i = 0; i < 34; i++)
            if (c[i] >= 2) {
                c[i] -= 2;
                if (i < 27) {
                    int s = i / 9;
                    long prev = sides[s];
                    sides[s] = suit(c, 9 * s);
                    best = Math.min(best, value(sides, z, open, true));
                    sides[s] = prev;
                } else best = Math.min(best, value(sides, honors(c), open, true));
                c[i] += 2;
            }
        return best;
    }
}
