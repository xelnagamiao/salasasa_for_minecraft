package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.shape.HandShape;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** Beijing chi-peng-ti using the default upward hun profile. */
final class BeijingScoring {
    private static final JsonObject NONE = obj("win", false, "legal", false, "fan", 0, "base", 0, "names", List.of());

    private BeijingScoring() {}

    static List<Integer> logicalWaits(List<Integer> rest, int melds, int hun, boolean ron) {
        if (rest.size() + melds * 3 != 13) return List.of();
        var hand = new ArrayList<>(rest);
        hand.add(0);
        var result = new ArrayList<Integer>();
        for (int i = 0; i < 34; i++) {
            int tile = HandShape.tile(i);
            hand.set(hand.size() - 1, tile);
            var counts = WildcardShapes.count(hand, Set.of(hun), ron && tile == hun ? hun : 0);
            if (WildcardShapes.groups(counts, 4 - melds, true, false, false)
                    || melds == 0 && WildcardShapes.pairs(counts, 7)) result.add(tile);
        }
        return result;
    }

    static JsonObject score(JsonObject context, List<ScoringMeld> melds, List<Integer> exposed) {
        int indicator = num(context, "indicator", 0);
        int win = num(context, "winning", 0);
        if (melds == null || HandShape.index(indicator) < 0 || HandShape.index(win) < 0
                || flag(context, "discarded_hun", false)) return NONE.deepCopy();
        int hun = WildcardShapes.successor(indicator);
        if (exposed.contains(hun)) return NONE.deepCopy();
        var rest = ints(context.getAsJsonArray("hand"));
        if (rest.size() + 3 * melds.size() != 13) return NONE.deepCopy();
        var hand = new ArrayList<>(rest);
        hand.add(win);
        var physical = new ArrayList<>(hand);
        physical.addAll(exposed);
        if (physical.stream().filter(t -> t == indicator).count() > 3) return NONE.deepCopy();
        try {
            HandShape.counts(physical);
        } catch (IllegalArgumentException invalidTiles) {
            return NONE.deepCopy();
        }
        boolean self = flag(context, "self", false), closed = melds.stream().allMatch(ScoringMeld::concealed);
        if (!self && !closed) return NONE.deepCopy();
        var count = WildcardShapes.count(hand, Set.of(hun), !self && win == hun ? hun : 0);
        var tally = new Tally(count.wild(), HandShape.index(hun), !self && win == hun,
                win == 15 && logicalWaits(rest, melds.size(), hun, true).equals(List.of(15)), context, closed);
        WildcardShapes.visit(count, 4 - melds.size(), tile -> true, (pair, groups) -> {
            var all = new ArrayList<>(groups);
            all.addAll(melds);
            int[] logical = new int[34];
            logical[HandShape.index(pair)] = 2;
            for (var group : all) for (int tile : group.tiles()) logical[HandShape.index(tile)]++;
            var heads = all.stream().filter(m -> m.kind() == ScoringMeld.Kind.SEQUENCE).map(ScoringMeld::tile).toList();
            boolean straight = false;
            for (int base = 10; base <= 30; base += 10)
                if (heads.containsAll(List.of(base + 2, base + 5, base + 8))) straight = true;
            tally.consider(logical, false, straight);
        });
        if (melds.isEmpty() && WildcardShapes.pairs(count, 7)) {
            int[] logical = Arrays.stream(count.tiles()).map(n -> n + n % 2).toArray();
            int pairs = (14 - Arrays.stream(logical).sum()) / 2;
            addPairs(logical, pairs, 0, tally);
        }
        return tally.best == -1 ? NONE.deepCopy()
                : obj("win", true, "legal", true, "fan", tally.best, "base", 1 << tally.best,
                        "substitutions", tally.substitutions, "names", tally.names);
    }

    private static void addPairs(int[] logical, int left, int from, Tally tally) {
        if (left == 0) {
            tally.consider(logical, true, false);
            return;
        }
        for (int i = from; i < logical.length; i++) {
            logical[i] += 2;
            addPairs(logical, left - 1, i, tally);
            logical[i] -= 2;
        }
    }

    private static final class Tally {
        final int wild, hunIndex, fixed, base;
        final boolean strictFive;
        final List<String> common = new ArrayList<>();
        int best = -1, substitutions = 0;
        List<String> names = List.of();

        Tally(int wild, int hunIndex, boolean fixed, boolean strictFive, JsonObject context, boolean closed) {
            this.wild = wild;
            this.hunIndex = hunIndex;
            this.fixed = fixed ? 1 : 0;
            this.strictFive = strictFive;
            int fan = 0;
            if (closed) { common.add(entry("门清", 1)); fan++; }
            if (flag(context, "kongDraw", false)) { common.add(entry("杠上开花", 1)); fan++; }
            if (flag(context, "lastTile", false)) { common.add(entry("海底捞月", 1)); fan++; }
            if (flag(context, "robKong", false)) { common.add(entry("抢杠和", 1)); fan++; }
            if (flag(context, "heaven", false)) { common.add(entry("天和", 2)); fan += 2; }
            if (flag(context, "tianting", false)) { common.add(entry("天听", 1)); fan++; }
            if (flag(context, "beijing_earth", false)) { common.add(entry("地和", 1)); fan++; }
            base = fan;
        }

        void consider(int[] logical, boolean pairs, boolean straight) {
            var entries = new ArrayList<>(common);
            int substitutions = Math.max(0, wild - Math.max(0, logical[hunIndex] - fixed));
            int fan = base;
            if (substitutions == 0) { entries.add(entry("素", 1)); fan++; }
            if (pairs) {
                entries.add(entry("七对", 1)); fan++;
                int luxury = Arrays.stream(logical).map(n -> n / 4).sum();
                if (luxury != 0) { entries.add(entry("豪华七对", luxury)); fan += luxury; }
            } else if (straight) { entries.add(entry("一条龙", 1)); fan++; }
            int suits = 0;
            for (int i = 0; i < logical.length; i++) if (logical[i] != 0) suits |= 1 << (i / 9);
            if (Integer.bitCount(suits) == 1 && (suits & 8) == 0) { entries.add(entry("清一色", 1)); fan++; }
            if (strictFive && logical[4] > 0) { entries.add(entry("捉五魁", 1)); fan++; }
            if (fan > best || fan == best && substitutions < this.substitutions) {
                this.substitutions = substitutions;
                best = fan;
                names = List.copyOf(entries);
            }
        }
    }

    private static String entry(String name, int fan) {
        return "BJ|" + fan + "|翻|" + name;
    }
}
