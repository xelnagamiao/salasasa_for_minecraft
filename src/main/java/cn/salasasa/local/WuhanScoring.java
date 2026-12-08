package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.ScoringMeld.Kind;
import cn.salasasa.local.shape.HandShape;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** MIL Wuhan pair qualification and individual payer thresholds. */
final class WuhanScoring {
    private static final List<Integer> WINDS = List.of(41,42,43,44,47,46);
    private static final int[] SCORES = {10,20,40,60,80};
    record Indicator(int joker, Set<Integer> skins) {
        boolean special(int tile) { return joker == tile || skins.contains(tile); }
    }
    record Fan(List<String> names, boolean gold, boolean big, int value) {}
    record Seat(List<ScoringMeld> melds, List<Integer> specials, Set<Integer> added) {
        int open() { return (int) melds.stream().filter(m -> m.kind() != Kind.KONG || !m.concealed()).count(); }
    }
    record Payment(int[] changes, int[] fans, boolean gold) {}

    private WuhanScoring() {}

    static Indicator indicator(int tile) {
        if (tile < 40) {
            int suit = tile / 10 * 10;
            return new Indicator(suit + tile % 10 % 9 + 1,
                    Set.of(suit + Math.floorMod(tile % 10 - 2, 9) + 1, tile, 45));
        }
        int effective = tile == 45 ? 44 : tile;
        int index = WINDS.indexOf(effective);
        return new Indicator(WINDS.get((index + 1) % 6), Set.of(WINDS.get((index + 5) % 6), effective, 45));
    }

    static boolean jiang(int tile) {
        return tile < 40 && (tile % 10 == 2 || tile % 10 == 5 || tile % 10 == 8);
    }

    static Fan evaluate(List<Integer> hand, List<ScoringMeld> melds, Indicator rule, boolean replacement,
            boolean sea, boolean robbing) {
        if (melds == null || hand.size() + 3 * melds.size() != 14
                || hand.stream().anyMatch(rule.skins()::contains)
                || melds.stream().flatMap(m -> m.tiles().stream()).anyMatch(rule::special)) return null;
        var physical = new ArrayList<>(hand);
        for (var meld : melds) physical.addAll(meld.tiles());
        try {
            HandShape.counts(physical);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        int joker = rule.joker(), copies = (int) hand.stream().filter(t -> t == joker).count();
        var candidate = new Candidate(copies, replacement, sea, robbing);
        for (boolean wind : List.of(true,false)) {
            var domain = java.util.stream.IntStream.range(0, 34).map(HandShape::tile)
                    .filter(t -> (wind ? WINDS.contains(t) : jiang(t)) && !rule.skins().contains(t))
                    .boxed().toList();
            if (!domain.isEmpty() && physical.stream().filter(t -> t != joker).allMatch(domain::contains))
                candidate.accept(List.of(wind ? "风一色" : "将一色"), copies == 0 || domain.contains(joker), true);
        }
        var counts = WildcardShapes.count(hand, Set.of(joker), 0);
        WildcardShapes.visit(counts, 4 - melds.size(), t -> !rule.skins().contains(t), (pair, groups) -> {
            int[] logical = new int[34];
            logical[HandShape.index(pair)] = 2;
            for (var group : groups) for (int t : group.tiles()) logical[HandShape.index(t)]++;
            if (Arrays.stream(logical).anyMatch(n -> n > 4)) return;
            boolean hard = logical[HandShape.index(joker)] == copies;
            for (var meld : melds) for (int t : meld.tiles()) logical[HandShape.index(t)]++;
            var names = new ArrayList<String>();
            if (groups.stream().noneMatch(g -> g.kind() == Kind.SEQUENCE)
                    && melds.stream().noneMatch(g -> g.kind() == Kind.SEQUENCE)) names.add("碰碰和");
            int suits = 0;
            boolean allJiang = true, allWinds = true;
            for (int i = 0; i < 34; i++) {
                if (logical[i] == 0) continue;
                int t = HandShape.tile(i);
                suits |= 1 << (i / 9);
                allJiang &= jiang(t);
                allWinds &= WINDS.contains(t);
            }
            if (Integer.bitCount(suits) == 1 && (suits & 8) == 0) names.add("清一色");
            if (allJiang) names.add("将一色");
            if (allWinds) names.add("风一色");
            candidate.accept(names, hard, jiang(pair) && hand.contains(pair));
        });
        return candidate.best;
    }

    private static final class Candidate {
        private final int wild;
        private final List<String> extras = new ArrayList<>();
        private Fan best;

        Candidate(int wild, boolean replacement, boolean sea, boolean robbing) {
            this.wild = wild;
            if (replacement) extras.add("杠上花");
            if (sea) extras.add("海底");
            if (robbing) extras.add("抢杠");
        }

        void accept(List<String> names, boolean hard, boolean pairSeed) {
            if (names.isEmpty() && !pairSeed) return;
            var detail = new ArrayList<>(names);
            detail.addAll(extras);
            if (wild >= 2 && detail.isEmpty()) return;
            boolean gold = detail.contains("风一色");
            boolean big = !detail.isEmpty();
            int value = (big ? detail.size() + 2 : 0) + (hard ? 1 : 0);
            if (hard) detail.add("硬和");
            if (best == null || gold && !best.gold() || gold == best.gold() && value > best.value())
                best = new Fan(List.copyOf(detail), gold, big, value);
        }
    }

    static int tableFan(Seat seat, Indicator rule) {
        int fan = seat.open();
        for (var meld : seat.melds())
            if (meld.kind() == Kind.KONG)
                fan += meld.concealed() || !seat.added().contains(meld.tile()) ? 2 : 1;
        for (int tile : seat.specials()) fan += tile == rule.joker() ? 2 : tile == 45 ? 1 : 0;
        return fan;
    }

    static Payment settle(Fan detail, int winner, int payer, List<Seat> table, Indicator rule,
            int previousGold, Set<Integer> liabilities) {
        var fans = new int[4];
        var changes = new int[4];
        var own = table.get(winner);
        int lowest = Integer.MAX_VALUE, unopened = 0;
        for (int i = 0; i < table.size(); i++) {
            if (i == winner) continue;
            var seat = table.get(i);
            if (seat.melds().isEmpty() && seat.specials().isEmpty()) unopened++;
            fans[i] = tableFan(own, rule) + tableFan(seat, rule) + detail.value()
                    + (!detail.big() && (winner == 0 || i == 0) ? 1 : 0) + (payer < 0 || i == payer ? 1 : 0);
            lowest = Math.min(lowest, fans[i]);
        }
        if (!detail.gold() && lowest < 6) return null;
        boolean gold = detail.gold() || lowest >= 10;
        for (int i = 0; i < table.size(); i++) {
            if (i == winner) continue;
            var seat = table.get(i);
            int mult = (WINDS.contains(rule.joker()) || jiang(rule.joker())
                    || gold && (previousGold == winner || previousGold == i)) ? 2 : 1;
            int penalty = unopened == 3 ? 4 : seat.melds().isEmpty() && seat.specials().isEmpty() ? 2 : 1;
            int charge = (gold ? 100 : SCORES[Math.min(fans[i], 10) - 6]) * mult * penalty;
            changes[i] = -charge;
            changes[winner] += charge;
        }
        if (!liabilities.isEmpty()) {
            var charged = liabilities.stream().filter(i -> i != winner).sorted().toList();
            if (!charged.isEmpty()) {
                int total = changes[winner];
                Arrays.fill(changes, 0);
                changes[winner] = total;
                for (int i = 0; i < charged.size(); i++)
                    changes[charged.get(i)] = -(total / charged.size() + (i < total % charged.size() ? 1 : 0));
            }
        }
        return new Payment(changes, fans, gold);
    }

    static JsonObject score(JsonObject context, List<ScoringMeld> melds) {
        int face = num(context, "indicator", 0), win = num(context, "winning", 0);
        if (HandShape.index(win) < 0 || HandShape.index(face) < 0 || melds == null)
            return obj("win", false, "legal", false);
        var hand = ints(context.getAsJsonArray("hand"));
        hand.add(win);
        boolean self = flag(context, "self", false);
        boolean sea = flag(context, "sea", false);
        var rule = indicator(face);
        Fan fan = evaluate(hand, melds, rule, flag(context, "kongDraw", false), sea,
                flag(context, "robKong", false));
        if (fan == null) return obj("win", false, "legal", false);
        boolean legal = melds.stream().anyMatch(m -> m.kind() != Kind.KONG || !m.concealed())
                && (self || !sea && !rule.special(win));
        int lowest = fan.value();
        if (context.has("public_table_fans")) {
            var tableFans = ints(context.getAsJsonArray("public_table_fans"));
            int seat = num(context, "seatWind", -1);
            if (tableFans.size() == 4 && seat >= 0 && seat < 4) {
                lowest = Integer.MAX_VALUE;
                for (int i = 0; i < 4; i++) if (i != seat) {
                    int value = tableFans.get(seat) + tableFans.get(i) + fan.value()
                            + (!fan.big() && (seat == 0 || i == 0) ? 1 : 0) + (self ? 1 : 0);
                    lowest = Math.min(lowest, value);
                }
                legal &= fan.gold() || lowest >= 6;
            }
        }
        return obj("win", true, "legal", legal, "fan", lowest, "base", lowest,
                "gold", fan.gold(), "big", fan.big(), "names", fan.names());
    }
}
