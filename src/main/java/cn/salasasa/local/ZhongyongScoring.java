package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.ScoringMeld.Kind;
import cn.salasasa.local.shape.HandShape;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Zung Jung v3.3 standard rule. Series and tie-breaks match the Salasasa scorer. */
final class ZhongyongScoring {
    private enum Fan {
        PINFU("平和",5,11), CLOSED_HAND("门前清",5,12), ALL_SIMPLES("断幺九",5,13),
        HALF_FLUSH("混一色",40,21), FULL_FLUSH("清一色",80,21), NINE_GATES("九莲宝灯",480,22),
        VALUE_HONOR("番牌",10,31), SMALL_THREE_DRAGONS("小三元",40,32), BIG_THREE_DRAGONS("大三元",130,32),
        SMALL_THREE_WINDS("小三风",30,33), BIG_THREE_WINDS("大三风",120,33),
        SMALL_FOUR_WINDS("小四喜",320,33), BIG_FOUR_WINDS("大四喜",400,33), ALL_HONORS("字一色",320,34),
        ALL_TRIPLETS("对对和",30,41), TWO_CONCEALED_TRIPLETS("二暗刻",5,42),
        THREE_CONCEALED_TRIPLETS("三暗刻",30,42), FOUR_CONCEALED_TRIPLETS("四暗刻",125,42),
        ONE_KONG("一杠",5,43), TWO_KONGS("二杠",20,43), THREE_KONGS("三杠",120,43), FOUR_KONGS("四杠",480,43),
        PURE_DOUBLE_CHOW("一般高",10,51), TWICE_PURE_DOUBLE_CHOW("两般高",60,51),
        PURE_TRIPLE_CHOW("一色三同顺",120,51), PURE_QUADRUPLE_CHOW("一色四同顺",480,51),
        MIXED_TRIPLE_CHOW("三色同顺",35,61), SMALL_THREE_SUIT_TRIPLETS("三色小同刻",30,62),
        THREE_SUIT_TRIPLETS("三色同刻",120,62), FULL_STRAIGHT("一气通贯",40,71),
        THREE_CONSECUTIVE_TRIPLETS("三连刻",100,72), FOUR_CONSECUTIVE_TRIPLETS("四连刻",200,72),
        MIXED_OUTSIDE_HAND("混全带幺",40,81), PURE_OUTSIDE_HAND("纯全带幺",50,81),
        MIXED_TERMINALS("混幺九",100,81), PURE_TERMINALS("清幺九",400,81),
        HAITEI("海底捞月",10,91), HOUTEI("河底捞鱼",10,91), RINSHAN("岭上开花",10,92),
        CHANKAN("抢杠",10,93), HEAVENLY_WIN("天和",155,94), EARTHLY_WIN("地和",155,94),
        THIRTEEN_ORPHANS("十三幺九",160,101), SEVEN_PAIRS("七对子",30,102);

        final String title;
        final int points, series;
        Fan(String title, int points, int series) {
            this.title = title;
            this.points = points;
            this.series = series;
        }
    }

    private record Result(int points, int raw, List<String> names) {
        Result best(Result candidate) {
            return candidate.points > points || candidate.points == points && candidate.raw > raw ? candidate : this;
        }
        JsonObject json() {
            return obj("win", points > 0, "legal", points > 0, "fan", points,
                    "base", points, "raw_points", raw, "names", names);
        }
    }

    private static final Result NONE = new Result(0, 0, List.of());
    private static final List<Integer> GATES = List.of(1,1,1,2,3,4,5,6,7,8,9,9,9);
    private static final List<Fan> CONCEALED = List.of(Fan.TWO_CONCEALED_TRIPLETS,
            Fan.THREE_CONCEALED_TRIPLETS, Fan.FOUR_CONCEALED_TRIPLETS);
    private static final List<Fan> KONGS = List.of(Fan.ONE_KONG, Fan.TWO_KONGS, Fan.THREE_KONGS, Fan.FOUR_KONGS);

    private ZhongyongScoring() {}

    static JsonObject score(JsonObject context, List<ScoringMeld> declared, List<Integer> exposed) {
        if (declared == null) return NONE.json();
        var rest = ints(context.getAsJsonArray("hand"));
        int winning = num(context, "winning", 0);
        if (HandShape.index(winning) < 0 || rest.size() + 3 * declared.size() != 13)
            return NONE.json();
        var closed = new ArrayList<>(rest);
        closed.add(winning);
        var physical = new ArrayList<>(closed);
        physical.addAll(exposed);
        int[] counts;
        try {
            HandShape.counts(physical);
            counts = HandShape.counts(closed);
        } catch (IllegalArgumentException invalidTileCount) {
            return NONE.json();
        }
        Result best = NONE;
        boolean self = flag(context, "self", false);
        var basic = composition(context, physical, self);
        if (declared.isEmpty() && HandShape.sevenPairs(counts, true)) {
            var special = basic.clone();
            special.add(Fan.SEVEN_PAIRS);
            best = best.best(finish(special, 0));
        }
        if (declared.isEmpty() && HandShape.thirteenOrphans(counts)) {
            var special = basic.clone();
            special.remove(Fan.MIXED_TERMINALS);
            special.add(Fan.THIRTEEN_ORPHANS);
            best = best.best(finish(special, 0));
        }
        if (declared.isEmpty() && winning < 40
                && rest.stream().sorted().toList().equals(GATES.stream().map(n -> winning / 10 * 10 + n).toList()))
            basic.add(Fan.NINE_GATES);
        for (var division : HandShape.divisions(counts, declared.size(), true)) {
            var groups = new ArrayList<>(declared);
            for (var g : division.groups()) groups.add(new ScoringMeld(g.sequence() ? g.tile() + 1 : g.tile(),
                    g.sequence() ? Kind.SEQUENCE : Kind.TRIPLET, !g.sequence()));
            var found = basic.clone();
            if (declared.stream().allMatch(m -> m.kind() == Kind.KONG && m.concealed())) found.add(Fan.CLOSED_HAND);
            var sequences = groups.stream().filter(m -> m.kind() == Kind.SEQUENCE).toList();
            var pungs = groups.stream().filter(m -> m.kind() != Kind.SEQUENCE).toList();
            if (sequences.size() == 4) found.add(Fan.PINFU);
            if (pungs.size() == 4) found.add(Fan.ALL_TRIPLETS);
            int values = honorFans(found, pungs, division.pair(), 41 + num(context, "seatWind", 0));
            int concealed = (int) pungs.stream().filter(ScoringMeld::concealed).count();
            boolean wonInChow = division.groups().stream()
                    .anyMatch(g -> g.sequence() && winning >= g.tile() && winning <= g.tile() + 2);
            if (!self && winning != division.pair() && !wonInChow && division.groups().stream()
                    .anyMatch(g -> !g.sequence() && g.tile() == winning)) concealed--;
            if (concealed >= 2) found.add(CONCEALED.get(concealed - 2));
            int kongs = (int) pungs.stream().filter(m -> m.kind() == Kind.KONG).count();
            if (kongs > 0) found.add(KONGS.get(kongs - 1));
            sequenceFans(found, sequences, pungs, division.pair());
            if (groups.stream().allMatch(m -> outside(m, true)) && (terminal(division.pair()) || division.pair() >= 41))
                found.add(Fan.MIXED_OUTSIDE_HAND);
            if (groups.stream().allMatch(m -> outside(m, false)) && terminal(division.pair()))
                found.add(Fan.PURE_OUTSIDE_HAND);
            best = best.best(finish(found, values));
        }
        return best.json();
    }

    private static EnumSet<Fan> composition(JsonObject context, List<Integer> tiles, boolean self) {
        var fans = EnumSet.noneOf(Fan.class);
        var suits = new HashSet<Integer>();
        tiles.forEach(t -> suits.add(t / 10));
        boolean honors = suits.remove(4);
        if (suits.size() == 1) fans.add(honors ? Fan.HALF_FLUSH : Fan.FULL_FLUSH);
        else if (suits.isEmpty()) fans.add(Fan.ALL_HONORS);
        if (tiles.stream().allMatch(t -> t < 40 && !terminal(t))) fans.add(Fan.ALL_SIMPLES);
        if (tiles.stream().allMatch(ZhongyongScoring::terminal)) fans.add(Fan.PURE_TERMINALS);
        else if (tiles.stream().allMatch(t -> terminal(t) || t >= 41)) fans.add(Fan.MIXED_TERMINALS);
        if (self && flag(context, "heaven", false)) fans.add(Fan.HEAVENLY_WIN);
        if (!self && flag(context, "earth", false)) fans.add(Fan.EARTHLY_WIN);
        if (!flag(context, "robKong", false) && flag(context, "lastTile", false))
            fans.add(self ? Fan.HAITEI : Fan.HOUTEI);
        if (flag(context, "kongDraw", false)) fans.add(Fan.RINSHAN);
        if (flag(context, "robKong", false)) fans.add(Fan.CHANKAN);
        return fans;
    }

    private static int honorFans(EnumSet<Fan> found, List<ScoringMeld> pungs, int pair, int seatWind) {
        int winds = 0, dragons = 0, values = 0;
        for (var p : pungs) {
            int tile = p.tile();
            if (tile >= 45) dragons++;
            else if (tile >= 41) winds++;
            if (tile >= 45 || tile == seatWind) values++;
        }
        if (dragons == 3) found.add(Fan.BIG_THREE_DRAGONS);
        else if (dragons == 2 && pair >= 45) found.add(Fan.SMALL_THREE_DRAGONS);
        boolean windPair = pair >= 41 && pair <= 44;
        if (winds == 4) found.add(Fan.BIG_FOUR_WINDS);
        else if (winds == 3) found.add(windPair ? Fan.SMALL_FOUR_WINDS : Fan.BIG_THREE_WINDS);
        else if (winds == 2 && windPair) found.add(Fan.SMALL_THREE_WINDS);
        return values;
    }

    private static void sequenceFans(EnumSet<Fan> found, List<ScoringMeld> sequences, List<ScoringMeld> pungs, int pair) {
        var repeats = new HashMap<Integer, Integer>();
        for (var sequence : sequences) repeats.merge(sequence.tile() - 1, 1, Integer::sum);
        int largest = repeats.values().stream().mapToInt(n -> n).max().orElse(0);
        switch (largest) {
            case 4 -> found.add(Fan.PURE_QUADRUPLE_CHOW);
            case 3 -> found.add(Fan.PURE_TRIPLE_CHOW);
            case 2 -> found.add(repeats.values().stream().filter(n -> n == 2).count() == 2
                    ? Fan.TWICE_PURE_DOUBLE_CHOW : Fan.PURE_DOUBLE_CHOW);
            default -> {}
        }
        Set<Integer> triples = new HashSet<>();
        pungs.forEach(p -> triples.add(p.tile()));
        for (int rank = 1; rank <= 9; rank++) {
            if (repeats.keySet().containsAll(List.of(10 + rank, 20 + rank, 30 + rank)))
                found.add(Fan.MIXED_TRIPLE_CHOW);
            var heads = List.of(10 + rank, 20 + rank, 30 + rank);
            if (triples.containsAll(heads)) found.add(Fan.THREE_SUIT_TRIPLETS);
            else if (heads.contains(pair) && !triples.contains(pair)
                    && heads.stream().filter(triples::contains).count() == 2) found.add(Fan.SMALL_THREE_SUIT_TRIPLETS);
        }
        for (int suit : new int[] {10,20,30}) {
            if (repeats.keySet().containsAll(List.of(suit + 1, suit + 4, suit + 7)))
                found.add(Fan.FULL_STRAIGHT);
            for (int start = suit + 1; start <= suit + 7; start++) {
                if (!triples.containsAll(List.of(start, start + 1, start + 2))) continue;
                found.add(triples.contains(start + 3) ? Fan.FOUR_CONSECUTIVE_TRIPLETS : Fan.THREE_CONSECUTIVE_TRIPLETS);
            }
        }
    }

    private static boolean outside(ScoringMeld meld, boolean honors) {
        int tile = meld.tile();
        return meld.kind() == Kind.SEQUENCE ? tile % 10 == 2 || tile % 10 == 8
                : terminal(tile) || honors && tile >= 41;
    }

    private static boolean terminal(int tile) {
        return tile < 40 && (tile % 10 == 1 || tile % 10 == 9);
    }

    private static Result finish(EnumSet<Fan> found, int values) {
        var series = new HashMap<Integer, Fan>();
        for (var fan : found) series.merge(fan.series, fan, (a, b) -> a.points >= b.points ? a : b);
        var selected = new ArrayList<>(series.values());
        if (selected.stream().anyMatch(f -> f.points >= 320)) {
            var limit = selected.stream().filter(f -> f.points >= 320)
                    .max(Comparator.comparingInt(f -> f.points)).orElseThrow();
            return new Result(limit.points, limit.points, List.of(limit.title));
        }
        for (int i = 0; i < values; i++) selected.add(Fan.VALUE_HONOR);
        selected.sort(Comparator.comparingInt((Fan f) -> -f.points).thenComparing(Fan::name));
        int raw = selected.stream().mapToInt(f -> f.points).sum();
        return new Result(Math.clamp(raw, 1, 320), raw,
                selected.isEmpty() ? List.of("鸡和") : selected.stream().map(f -> f.title).toList());
    }

    static int[] payments(int winner, int points, int responsible) {
        int[] score = new int[4];
        Arrays.fill(score, points > 25 && responsible >= 0 ? -25 : -points);
        score[winner] = points * 3;
        if (points > 25 && responsible >= 0) score[responsible] = -(points * 3 - 50);
        return score;
    }
}
