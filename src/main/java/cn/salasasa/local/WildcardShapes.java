package cn.salasasa.local;

import cn.salasasa.local.shape.HandShape;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.IntPredicate;

/** Structural primitives shared by the indicator-based rules. */
final class WildcardShapes {
    private static final int[][][] SUITED = sequences(false);
    private static final int[][][] WITH_HONORS = sequences(true);
    private static final int[][] ORDINARY_GROUPS = ordinaryGroups();

    record Count(int[] tiles, int wild) {}

    private WildcardShapes() {}

    static Count count(List<Integer> hand, Set<Integer> wildTiles, int fixed) {
        int[] natural = new int[34];
        boolean fixedSeen = false;
        int wild = 0;
        for (int tile : hand) {
            boolean forced = !fixedSeen && tile == fixed;
            if (forced) fixedSeen = true;
            if (!forced && wildTiles.contains(tile)) wild++;
            else natural[HandShape.index(tile)]++;
        }
        return new Count(natural, wild);
    }

    static int successor(int tile) {
        if (tile < 40) return tile / 10 * 10 + tile % 10 % 9 + 1;
        return switch (tile) {
            case 44 -> 41;
            case 45 -> 47;
            case 47 -> 46;
            case 46 -> 45;
            default -> tile + 1;
        };
    }

    static boolean groups(Count hand, int groups, boolean pair, boolean pungs, boolean honors) {
        return fits(hand.tiles().clone(), hand.wild(), groups, pair, pungs, honors ? WITH_HONORS : SUITED);
    }

    private static boolean fits(int[] counts, int wild, int groups, boolean pair, boolean pungs, int[][][] sequences) {
        if (wild < 0 || groups < 0) return false;
        int anchor = 0;
        while (anchor < counts.length && counts[anchor] == 0) anchor++;
        if (anchor == counts.length) return wild == 3 * groups + (pair ? 2 : 0);
        int at = counts[anchor];
        if (pair) {
            int take = Math.min(2, at);
            counts[anchor] -= take;
            boolean ok = fits(counts, wild - (2 - take), groups, false, pungs, sequences);
            counts[anchor] += take;
            if (ok) return true;
        }
        if (groups == 0) return false;
        int take = Math.min(3, at);
        counts[anchor] -= take;
        boolean ok = fits(counts, wild - (3 - take), groups - 1, pair, pungs, sequences);
        counts[anchor] += take;
        if (ok) return true;
        if (pungs) return false;
        for (int[] sequence : sequences[anchor]) {
            int used = 0;
            for (int i = 0; i < sequence.length; i++) {
                if (counts[sequence[i]] > 0) {
                    counts[sequence[i]]--;
                    used |= 1 << i;
                }
            }
            ok = fits(counts, wild - (3 - Integer.bitCount(used)), groups - 1, pair, false, sequences);
            for (int i = 0; i < sequence.length; i++)
                if ((used & 1 << i) != 0) counts[sequence[i]]++;
            if (ok) return true;
        }
        return false;
    }

    static boolean pairs(Count hand, int pairs) {
        return Arrays.stream(hand.tiles()).sum() + hand.wild() == 2 * pairs
                && Arrays.stream(hand.tiles()).filter(n -> n % 2 != 0).count() <= hand.wild();
    }

    /** Enumerate the logical pair and groups for a completed hand. The visitor consumes the groups synchronously. */
    static void visit(Count hand, int meldsNeeded, IntPredicate allowed, BiConsumer<Integer, List<ScoringMeld>> visitor) {
        var rest = hand.tiles().clone();
        for (int pair = 0; pair < rest.length; pair++) {
            if (!allowed.test(HandShape.tile(pair))) continue;
            int used = Math.min(2, rest[pair]);
            if (2 - used > hand.wild()) continue;
            rest[pair] -= used;
            visitGroups(rest, hand.wild() - (2 - used), meldsNeeded, HandShape.tile(pair),
                    allowed, new ArrayList<>(), visitor);
            rest[pair] += used;
        }
    }

    private static void visitGroups(int[] rest, int wild, int missing, int pair, IntPredicate allowed,
            ArrayList<ScoringMeld> groups, BiConsumer<Integer, List<ScoringMeld>> visitor) {
        if (missing == 0) {
            if (wild == 0 && Arrays.stream(rest).allMatch(n -> n == 0)) visitor.accept(pair, groups);
            return;
        }
        int anchor = 0;
        while (anchor < rest.length && rest[anchor] == 0) anchor++;
        if (anchor == rest.length) {
            if (wild != 3 * missing) return;
            for (int[] group : ORDINARY_GROUPS)
                visitGroup(group, rest, wild, missing, pair, allowed, groups, visitor);
            return;
        }
        visitGroup(new int[] {anchor, anchor, anchor}, rest, wild, missing, pair, allowed, groups, visitor);
        for (int[] group : SUITED[anchor]) visitGroup(group, rest, wild, missing, pair, allowed, groups, visitor);
    }

    private static void visitGroup(int[] indices, int[] rest, int wild, int missing, int pair,
            IntPredicate allowed, ArrayList<ScoringMeld> groups, BiConsumer<Integer, List<ScoringMeld>> visitor) {
        if (!allowed.test(HandShape.tile(indices[0])) || !allowed.test(HandShape.tile(indices[1]))
                || !allowed.test(HandShape.tile(indices[2]))) return;
        int used = 0;
        for (int i = 0; i < 3; i++) {
            if (rest[indices[i]] > 0) {
                rest[indices[i]]--;
                used |= 1 << i;
            }
        }
        int cost = 3 - Integer.bitCount(used);
        if (cost <= wild) {
            boolean pung = indices[0] == indices[1];
            groups.add(new ScoringMeld(HandShape.tile(indices[1]),
                    pung ? ScoringMeld.Kind.TRIPLET : ScoringMeld.Kind.SEQUENCE, true));
            visitGroups(rest, wild - cost, missing - 1, pair, allowed, groups, visitor);
            cn.satori.mahjong.Java17Compat.removeLast(groups);
        }
        for (int i = 0; i < 3; i++) if ((used & 1 << i) != 0) rest[indices[i]]++;
    }

    private static int[][] ordinaryGroups() {
        var result = new ArrayList<int[]>();
        for (int i = 0; i < 34; i++) {
            result.add(new int[] {i,i,i});
            if (i < 27 && i % 9 <= 6) result.add(new int[] {i,i+1,i+2});
        }
        return result.toArray(int[][]::new);
    }

    static boolean isHonorChow(List<Integer> tiles) {
        if (tiles.size() != 3 || tiles.stream().anyMatch(t -> t < 41 || t > 47)
                || tiles.stream().distinct().count() != 3) return false;
        return tiles.stream().allMatch(t -> t <= 44) || tiles.stream().allMatch(t -> t >= 45);
    }

    private static int[][][] sequences(boolean honors) {
        var groups = new ArrayList<int[]>();
        for (int i = 0; i < 27; i++) if (i % 9 <= 6) groups.add(new int[] {i, i + 1, i + 2});
        if (honors) {
            for (int a = 27; a <= 28; a++)
                for (int b = a + 1; b <= 29; b++)
                    for (int c = b + 1; c <= 30; c++) groups.add(new int[] {a,b,c});
            groups.add(new int[] {31,32,33});
        }
        var lookup = new int[34][][];
        for (int index = 0; index < lookup.length; index++) {
            int i = index;
            lookup[i] = groups.stream().filter(group -> group[0] == i || group[1] == i || group[2] == i)
                    .toArray(int[][]::new);
        }
        return lookup;
    }
}
