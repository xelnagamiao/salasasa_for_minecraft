package cn.salasasa.local.shape;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Structural analysis on 34 counts. Public tile values use Salasasa's OMU tile IDs. */
public final class HandShape {
    private static final int[] TERMINALS = {0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33};
    private static final ConcurrentHashMap<Integer, int[]> PROFILES = new ConcurrentHashMap<>();
    private static final int[] POWERS = {1, 5, 25, 125, 625, 3125, 15625, 78125, 390625};

    private HandShape() {}

    public record Group(int tile, boolean sequence) {}

    public record Division(int pair, List<Group> groups) {}

    public static int normal(int tile) {
        return tile == 105 ? 15 : tile == 205 ? 25 : tile == 305 ? 35 : tile;
    }

    public static int index(int raw) {
        int t = normal(raw), suit = t / 10, rank = t % 10;
        if (suit >= 1 && suit <= 3 && rank >= 1 && rank <= 9) return (suit - 1) * 9 + rank - 1;
        return t >= 41 && t <= 47 ? 27 + t - 41 : -1;
    }

    public static int tile(int index) {
        if (index < 0 || index >= 34)
            throw new IllegalArgumentException("Tile index outside 0..33");
        return index >= 27 ? 41 + index - 27 : 11 + 10 * (index / 9) + index % 9;
    }

    public static int[] counts(List<Integer> tiles) {
        int[] counts = new int[34];
        for (int raw : tiles) {
            int i = index(raw);
            if (i < 0 || ++counts[i] > 4)
                throw new IllegalArgumentException("Invalid tile or fifth copy: " + raw);
        }
        return counts;
    }

    public static List<Division> divisions(int[] counts, int openMelds, boolean allowSequences) {
        var result = new ArrayList<Division>();
        if (openMelds < 0 || openMelds > 4 || !valid(counts, (4 - openMelds) * 3 + 2))
            return result;
        int[] work = counts.clone();
        for (int i = 0; i < 34; i++) {
            if (work[i] < 2) continue;
            work[i] -= 2;
            divide(work, i, 0, allowSequences, new ArrayList<>(), result);
            work[i] += 2;
        }
        return result;
    }

    private static void divide(
            int[] c,
            int pair,
            int start,
            boolean sequences,
            ArrayList<Group> groups,
            List<Division> result) {
        int i = start;
        while (i < 34 && c[i] == 0) i++;
        if (i == 34) {
            result.add(new Division(tile(pair), List.copyOf(groups)));
            return;
        }
        if (c[i] >= 3) {
            c[i] -= 3;
            groups.add(new Group(tile(i), false));
            divide(c, pair, i, sequences, groups, result);
            cn.satori.mahjong.Java17Compat.removeLast(groups);
            c[i] += 3;
        }
        if (sequences && i < 27 && i % 9 <= 6 && c[i + 1] > 0 && c[i + 2] > 0) {
            c[i]--;
            c[i + 1]--;
            c[i + 2]--;
            groups.add(new Group(tile(i), true));
            divide(c, pair, i, true, groups, result);
            cn.satori.mahjong.Java17Compat.removeLast(groups);
            c[i]++;
            c[i + 1]++;
            c[i + 2]++;
        }
    }

    private static boolean valid(int[] c, int length) {
        if (c.length != 34) return false;
        int sum = 0;
        for (int n : c) {
            if (n < 0 || n > 4) return false;
            sum += n;
        }
        return sum == length;
    }

    public static boolean sevenPairs(int[] c, boolean allowQuads) {
        if (!valid(c, 14)) return false;
        for (int n : c) if ((n & 1) != 0 || !allowQuads && n > 2) return false;
        return true;
    }

    public static boolean thirteenOrphans(int[] c) {
        if (!valid(c, 14)) return false;
        for (int i : TERMINALS) if (c[i] == 0) return false;
        for (int i : TERMINALS) if (c[i] == 2) return true;
        return false;
    }

    public static boolean complete(
            int[] c, int openMelds, boolean allowQuadsInPairs, boolean allowOrphans) {
        return openMelds == 0
                        && (sevenPairs(c, allowQuadsInPairs) || allowOrphans && thirteenOrphans(c))
                || !divisions(c, openMelds, true).isEmpty();
    }

    public static List<Integer> waits(
            int[] c, int openMelds, boolean allowQuadsInPairs, boolean allowOrphans) {
        List<Integer> result = new ArrayList<>();
        if (!valid(c, 13 - 3 * openMelds)) return result;
        int[] work = c.clone();
        for (int i = 0; i < 34; i++)
            if (work[i] < 4) {
                work[i]++;
                if (complete(work, openMelds, allowQuadsInPairs, allowOrphans)) result.add(tile(i));
                work[i]--;
            }
        return result;
    }

    /** -1 is complete and 0 is tenpai; combine exact suit decompositions with capped taatsu. */
    public static int shanten(int[] c, int open, boolean pairs, boolean orphans) {
        if (c.length != 34 || open < 0 || open > 4)
            throw new IllegalArgumentException("Invalid hand");
        int[] combined = emptyProfile();
        combined[open * 2] = 0;
        for (int sector = 0; sector < 4; sector++) {
            int code = 0;
            for (int j = 0; j < (sector == 3 ? 7 : 9); j++) {
                int n = c[sector * 9 + j];
                if (n < 0 || n > 4) throw new IllegalArgumentException("Invalid count");
                code += n * POWERS[j];
            }
            int[] next = emptyProfile();
            int[] local = profile(code, sector == 3);
            for (int a = 0; a < 10; a++)
                if (combined[a] >= 0)
                    for (int b = 0; b < 10; b++)
                        if (local[b] >= 0 && (a & b & 1) == 0 && a + b < 10)
                            next[a + b] = Math.max(next[a + b], combined[a] + local[b]);
            combined = next;
        }
        int best = 8;
        for (int k = 0; k < 10; k++)
            if (combined[k] >= 0)
                best = Math.min(best, 8 - (k / 2) * 2 - Math.min(4 - k / 2, combined[k]) - (k & 1));
        if (open == 0 && pairs) {
            int found = 0, distinct = 0;
            for (int n : c) {
                if (n > 0) distinct++;
                if (n >= 2) found++;
            }
            best = Math.min(best, 6 - found + Math.max(0, 7 - distinct));
        }
        if (open == 0 && orphans) {
            int found = 0, head = 0;
            for (int i : TERMINALS) {
                if (c[i] > 0) found++;
                if (c[i] > 1) head = 1;
            }
            best = Math.min(best, 13 - found - head);
        }
        return best;
    }

    private static int[] emptyProfile() {
        int[] p = new int[10];
        Arrays.fill(p, -1);
        return p;
    }

    // For each (complete melds, pair chosen), keep the maximum number of leftover partial melds.
    private static int[] profile(int code, boolean honors) {
        int key = code * 2 + (honors ? 1 : 0);
        int[] cached = PROFILES.get(key);
        if (cached != null) return cached;
        int[] out = emptyProfile();
        if (code == 0) out[0] = 0;
        else {
            int i = 0, digits = code;
            while (digits % 5 == 0) {
                i++;
                digits /= 5;
            }
            int p = POWERS[i], n = digits % 5;
            merge(out, profile(code - p, honors), 0, 0, 0);
            if (n >= 2) {
                int[] tail = profile(code - 2 * p, honors);
                merge(out, tail, 0, 1, 0);
                merge(out, tail, 0, 0, 1);
            }
            if (n >= 3) merge(out, profile(code - 3 * p, honors), 1, 0, 0);
            if (!honors) {
                boolean near = i < 8 && digits / 5 % 5 > 0, far = i < 7 && digits / 25 % 5 > 0;
                if (near) merge(out, profile(code - 6 * p, false), 0, 0, 1);
                if (far) merge(out, profile(code - 26 * p, false), 0, 0, 1);
                if (near && far) merge(out, profile(code - 31 * p, false), 1, 0, 0);
            }
        }
        if (PROFILES.size() < 65536) PROFILES.putIfAbsent(key, out);
        return out;
    }

    private static void merge(int[] into, int[] from, int melds, int head, int partial) {
        int offset = 2 * melds + head;
        for (int k = 0; k + offset < 10; k++)
            if (from[k] >= 0 && (head == 0 || (k & 1) == 0))
                into[k + offset] = Math.max(into[k + offset], from[k] + partial);
    }
}
