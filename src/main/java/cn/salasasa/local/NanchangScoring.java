package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.ScoringMeld.Kind;
import cn.salasasa.local.shape.HandShape;
import cn.salasasa.platform.RuleCatalog;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** Shared Nanchang hand shapes and profile-specific win scoring. */
final class NanchangScoring {
    enum Shape { ALL_TRIPLETS, SEVEN_PAIRS, STANDARD, THIRTEEN_LAN }
    private static final int[] SPACED = spacedPatterns();

    private NanchangScoring() {}

    static Set<Integer> jing(int indicator) {
        return Set.of(indicator, WildcardShapes.successor(indicator));
    }

    static JsonObject score(JsonObject context, List<ScoringMeld> melds, List<Integer> exposed) {
        var invalid = obj("win", false, "legal", false, "fan", 0, "base", 0, "names", List.of());
        int indicator = num(context, "indicator", 0);
        int tile = num(context, "winning", 0);
        if (melds == null || HandShape.index(tile) < 0 || HandShape.index(indicator) < 0) return invalid;
        int groups = 4 - melds.size();
        var before = ints(context.getAsJsonArray("hand"));
        if (before.size() != groups * 3 + 1) return invalid;
        var hand = new ArrayList<>(before);
        hand.add(tile);
        var all = new ArrayList<>(hand);
        all.addAll(exposed);
        try {
            HandShape.counts(all);
        } catch (IllegalArgumentException invalidTiles) {
            return invalid;
        }
        var jing = jing(indicator);
        boolean self = flag(context, "self", false);
        boolean standard = RuleCatalog.NANCHANG_STANDARD.equals(str(context, "sub_rule", ""));
        var forms = shapes(hand, melds, jing, self ? 0 : tile);
        if (forms.isEmpty()) return invalid;
        boolean heaven = flag(context, "heaven", false);
        boolean earth = flag(context, "earth", false) && !self;
        int player = num(context, "winner", num(context, "seatWind", 0));
        int dealer = num(context, "dealer", 0);
        int payer = self ? -1 : num(context, "payer", (player + 3) % 4);
        if (heaven || earth) {
            boolean pureWait = heaven
                    ? hand.stream().distinct().filter(t -> standard ? jing.contains(t) : !jing.contains(t)).anyMatch(t -> {
                        var ready = new ArrayList<>(hand);
                        ready.remove(t);
                        return !jingdiao(ready, melds, jing).isEmpty();
                    })
                    : !jingdiao(before, melds, jing).isEmpty();
            int amount = pureWait ? 40 : 20;
            String name = (heaven ? "天和" : "地和") + (pureWait ? "精吊" : "");
            var result = quote(0, 1, payments(player, dealer, payer, 0, 0, false, amount), List.of(name), amount);
            result.add("fan_values", obj(name, amount));
            return result;
        }
        var natural = shapes(hand, melds, Set.of(), 0);
        var keys = new LinkedHashMap<String, Integer>();
        var discarded = context.has("own_discards") ? ints(context.getAsJsonArray("own_discards")) : List.<Integer>of();
        if (!standard) {
            for (int spent : discarded) {
                if (spent == indicator) keys.merge("正精", 2, Integer::sum);
                else if (jing.contains(spent)) keys.merge("副精", 1, Integer::sum);
            }
        }
        if (self && flag(context, "kongDraw", false)) keys.put("杠开", 1);
        var declared = self && flag(context, "jingdiao", false)
                ? jingdiao(before, melds, jing) : EnumSet.noneOf(Shape.class);
        if (!declared.isEmpty()) {
            keys.put("精吊", 1);
            forms = declared;
        }
        JsonObject best = null;
        for (Shape shape : forms) {
            var fans = new LinkedHashMap<>(keys);
            boolean hard = natural.contains(shape), rivals = flag(context, "other_has_jing", true);
            int german = 0;
            if (hard) {
                fans.put(rivals ? "德国" : "德中德", rivals ? 1 : 2);
                german = standard || rivals ? 5 : 10;
            }
            switch (shape) {
                case ALL_TRIPLETS -> fans.put("大七对", 2);
                case SEVEN_PAIRS -> fans.put(hard ? "德国七对" : "小七对", hard ? 2 : 1);
                case THIRTEEN_LAN -> {
                    boolean allHonors = hand.containsAll(List.of(41,42,43,44,45,46,47));
                    fans.put(allHonors ? "七星十三烂" : "十三烂", allHonors ? 2 : 1);
                }
                default -> {}
            }
            if (standard && fans.isEmpty()) fans.put("平和", 0);
            int fan = fans.values().stream().mapToInt(Integer::intValue).sum();
            int[] deltas = payments(player, dealer, payer, fan, german, !declared.isEmpty(), 0, standard);
            var result = quote(fan, standard ? 1 : fan, deltas, new ArrayList<>(fans.keySet()), 0);
            result.add("fan_values", obj("values", fans).get("values"));
            if (best == null || deltas[player] > num(best, "points", 0)
                    || deltas[player] == num(best, "points", 0) && fan >= num(best, "fan", 0)) {
                result.addProperty("points", deltas[player]);
                best = result;
            }
        }
        return best;
    }

    private static JsonObject quote(int fan, int qualifying, int[] payments, List<String> names, int fixed) {
        int total = Arrays.stream(payments).filter(score -> score > 0).sum();
        return obj("win", true, "legal", qualifying >= 1, "fan", fan, "base", total,
                "changes", payments, "fixed", fixed, "names", names);
    }

    static EnumSet<Shape> shapes(List<Integer> hand, List<ScoringMeld> melds, Set<Integer> jokers, int fixed) {
        var count = WildcardShapes.count(hand, jokers, fixed);
        var result = EnumSet.noneOf(Shape.class);
        int groups = 4 - melds.size();
        if (WildcardShapes.groups(count, groups, true, false, true)) result.add(Shape.STANDARD);
        if (melds.stream().noneMatch(m -> m.kind() == Kind.SEQUENCE)
                && WildcardShapes.groups(count, groups, true, true, true)) result.add(Shape.ALL_TRIPLETS);
        if (melds.isEmpty()) {
            if (WildcardShapes.pairs(count, 7)) result.add(Shape.SEVEN_PAIRS);
            if (scattered(count)) result.add(Shape.THIRTEEN_LAN);
        }
        return result;
    }

    static EnumSet<Shape> jingdiao(List<Integer> hand, List<ScoringMeld> melds, Set<Integer> jokers) {
        var result = EnumSet.noneOf(Shape.class);
        int groups = 4 - melds.size();
        if (hand.size() != groups * 3 + 1) return result;
        var count = WildcardShapes.count(hand, jokers, 0);
        if (count.wild() == 0) return result;
        var rest = new WildcardShapes.Count(count.tiles(), count.wild() - 1);
        if (WildcardShapes.groups(rest, groups, false, false, true)) result.add(Shape.STANDARD);
        if (melds.stream().noneMatch(m -> m.kind() == Kind.SEQUENCE)
                && WildcardShapes.groups(rest, groups, false, true, true)) result.add(Shape.ALL_TRIPLETS);
        if (melds.isEmpty() && WildcardShapes.pairs(rest, 6)) result.add(Shape.SEVEN_PAIRS);
        return result;
    }

    private static boolean scattered(WildcardShapes.Count hand) {
        if (Arrays.stream(hand.tiles()).anyMatch(n -> n > 1)) return false;
        int capacity = 7;
        for (int suit = 0; suit < 3; suit++) {
            int present = 0;
            for (int i = 0; i < 9; i++) present |= hand.tiles()[suit * 9 + i] << i;
            int best = -1;
            for (int allowed : SPACED)
                if ((present & allowed) == present) best = Math.max(best, Integer.bitCount(allowed));
            if (best < 0) return false;
            capacity += best;
        }
        return capacity >= 14;
    }

    private static int[] spacedPatterns() {
        return java.util.stream.IntStream.range(0, 1 << 9)
                .filter(p -> (p & p << 1) == 0 && (p & p << 2) == 0).toArray();
    }

    static int[] payments(int winner, int dealer, int payer, int fan, int german, boolean jingdiao, int fixed) {
        return payments(winner, dealer, payer, fan, german, jingdiao, fixed, false);
    }

    private static int[] payments(int winner, int dealer, int payer, int fan, int german,
            boolean jingdiao, int fixed, boolean standard) {
        var deltas = new int[4];
        for (int i = 0; i < 4; i++) {
            if (i == winner) continue;
            int effective = fan + (payer < 0 ? 1 : 0) + (winner == dealer || i == dealer ? 1 : 0) + (i == payer ? 1 : 0);
            int extra = standard && (german != 0 || jingdiao) ? 5 : german + (jingdiao ? 5 : 0);
            int bonus = payer < 0 || i == payer ? extra : 0;
            int value = fixed > 0 ? fixed : (1 << cappedFan(effective, standard)) + bonus;
            deltas[i] -= value;
            deltas[winner] += value;
        }
        return deltas;
    }

    static int cappedFan(int fan, boolean standard) { return standard ? fan : Math.min(6, fan); }
}
