package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.ScoringMeld.Kind;
import cn.salasasa.local.shape.HandShape;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/** MIL 2024 Hongzhong. Search logical wildcard allocations while keeping physical reds intact. */
final class HongzhongScoring {
    static final int JOKER = 45;
    private static final int NO_JOKER = 1, PUNGS = 2, STRAIGHT = 4, REPLACEMENT = 8,
            PAIRS = 16, FLUSH = 32, DRAGON_PAIRS = 64;

    private HongzhongScoring() {}

    static boolean tile(int id) {
        int index = HandShape.index(id);
        return id == JOKER || id < 40 && id >= 11 && index >= 0 && index < 27;
    }

    static JsonObject score(JsonObject context, List<ScoringMeld> melds, List<Integer> exposed) {
        if (melds == null || melds.stream().anyMatch(m -> m.kind() == Kind.SEQUENCE || m.tile() >= 40))
            return result(-1, false);
        var hand = ints(context.getAsJsonArray("hand"));
        int winner = num(context, "winning", 0);
        if (hand.size() + 3 * melds.size() != 13 || !tile(winner)) return result(-1, false);
        hand.add(winner);
        var physical = new ArrayList<>(hand);
        physical.addAll(exposed);
        if (!physical.stream().allMatch(HongzhongScoring::tile)) return result(-1, false);
        try {
            HandShape.counts(physical);
        } catch (IllegalArgumentException invalid) {
            return result(-1, false);
        }
        int reds = (int) hand.stream().filter(t -> t == JOKER).count();
        var natural = hand.stream().filter(t -> t != JOKER).toList();
        int[] counts = HandShape.counts(natural);
        int[] copies = HandShape.counts(exposed);
        int[] allocated = new int[reds];
        int fixed = (reds == 0 ? NO_JOKER : 0) | (flag(context, "kongDraw", false) ? REPLACEMENT : 0);
        int best = allocate(counts, copies, allocated, 0, 0, winner, melds.size(), fixed, -1);
        return result(best, flag(context, "self", false));
    }

    private static int allocate(int[] counts, int[] exposed, int[] jokerFaces, int next, int from,
            int winner, int melds, int fixed, int best) {
        if (next < jokerFaces.length) {
            for (int i = from; i < 27; i++) {
                if (counts[i] >= 4) continue;
                counts[i]++;
                jokerFaces[next] = i;
                best = allocate(counts, exposed, jokerFaces, next + 1, i, winner, melds, fixed, best);
                counts[i]--;
            }
            return best;
        }
        int used = 0;
        for (int i = 0; i < 27; i++) if (counts[i] + exposed[i] > 0) used |= 1 << (i / 9);
        int shared = fixed | (Integer.bitCount(used) == 1 ? FLUSH : 0);
        if (melds == 0 && HandShape.sevenPairs(counts, true)) {
            boolean quad = winner == JOKER
                    ? java.util.Arrays.stream(jokerFaces).anyMatch(i -> counts[i] == 4)
                    : counts[HandShape.index(winner)] == 4;
            best = prefer(best, shared | (quad ? DRAGON_PAIRS : PAIRS));
        }
        for (var division : HandShape.divisions(counts, melds, true)) {
            int fan = shared;
            if (division.groups().stream().noneMatch(HandShape.Group::sequence)) fan |= PUNGS;
            var chows = division.groups().stream().filter(HandShape.Group::sequence).map(HandShape.Group::tile).toList();
            for (int suit = 10; suit <= 30; suit += 10)
                if (chows.containsAll(List.of(suit + 1, suit + 4, suit + 7))) fan |= STRAIGHT;
            best = prefer(best, fan);
        }
        return best;
    }

    private static int prefer(int current, int next) {
        return current < 0 || points(next) > points(current) ? next : current;
    }

    private static int points(int mask) {
        return Integer.bitCount(mask & (NO_JOKER | PUNGS | STRAIGHT | REPLACEMENT))
                + 2 * Integer.bitCount(mask & (PAIRS | FLUSH)) + 3 * Integer.bitCount(mask & DRAGON_PAIRS);
    }

    private static JsonObject result(int mask, boolean self) {
        if (mask < 0) return obj("win", false, "legal", false, "fan", 0, "base", 0, "names", List.of());
        var names = new ArrayList<String>();
        if (mask == 0) names.add("平和");
        if ((mask & NO_JOKER) != 0) names.add("无红中");
        if ((mask & PUNGS) != 0) names.add("大对子");
        if ((mask & STRAIGHT) != 0) names.add("一条龙");
        if ((mask & REPLACEMENT) != 0) names.add("杠上花");
        if ((mask & PAIRS) != 0) names.add("七对子");
        if ((mask & FLUSH) != 0) names.add("清一色");
        if ((mask & DRAGON_PAIRS) != 0) names.add("龙七对");
        int fan = Math.min(4, points(mask));
        return obj("win", true, "legal", self, "fan", fan, "base", 1 << fan,
                "raw_points", points(mask), "names", names);
    }

    static int birdHits(List<Integer> birds) {
        return (int) birds.stream().filter(t -> t == JOKER || t % 10 == 1 || t % 10 == 5 || t % 10 == 9).count();
    }

    static int[] winPayments(int winner, int base, List<Integer> birds) {
        int amount = base + birdHits(birds);
        int[] deltas = {-amount, -amount, -amount, -amount};
        deltas[winner] = amount * 3;
        return deltas;
    }

    static int[] kongPayments(int winner, String kind, int payer, boolean drawn) {
        var deltas = new int[4];
        if (kind.equals("gang")) {
            deltas[winner] = 3;
            deltas[payer] = -3;
        } else if (kind.equals("angang") || drawn) {
            int amount = kind.equals("angang") ? 2 : 1;
            java.util.Arrays.fill(deltas, -amount);
            deltas[winner] = amount * 3;
        }
        return deltas;
    }
}
