package cn.salasasa.local.gb;

import static cn.salasasa.local.gb.Guobiao.*;

import java.util.*;

/** Qualification filter applied separately to each MCR decomposition. */
final class Jinluo {
    private static final Set<String> EXEMPT =
            Set.of("tianhe", "dihe", "renhe", "sanseshuanglonghui", "santongke", "quandaiwu");
    private static final Set<String> REDUCED =
            Set.of(
                    "haidilaoyue",
                    "miaoshouhuichun",
                    "gangshangkaihua",
                    "shuangangang",
                    "mingangang");

    private Jinluo() {}

    static boolean allows(Result score, List<Integer> hand, List<Group> melds, Context ctx) {
        int core = score.fan() - ctx.flowers();
        if (core < 8) return false;
        List<String> fans = score.keys();
        if (ctx.flowers() >= 6 || fans.stream().anyMatch(EXEMPT::contains)) return true;
        if (fans.contains("pengpenghe")) {
            var faces = new ArrayList<>(hand);
            for (Group g : melds) faces.add(g.tile());
            if (faces.stream().allMatch(t -> t < 40)
                    && faces.stream().map(t -> t % 10).distinct().count() == 2) return true;
        }
        if (fans.contains("qiduizi") || fans.contains("lianqidui")) {
            var pairs = new ArrayList<Integer>();
            for (int i = 0; i < hand.size(); i += 2) pairs.add(hand.get(i));
            return core >= 28 || special(pairs) || weather(pairs, ctx);
        }
        if (core >= 24 || core >= 16 && fans.stream().anyMatch(REDUCED::contains)) return true;
        return fans.stream().allMatch(f -> FanCatalog.FANS.get(f).value() <= 2)
                && !(fans.contains("menqianqing") && fans.contains("pinghe"));
    }

    private static boolean special(List<Integer> pairs) {
        boolean numbered = pairs.stream().allMatch(t -> t < 40);
        Set<Integer> ranks = new HashSet<>();
        for (int t : pairs) ranks.add(t % 10);
        if (numbered
                && (ranks.size() == 2
                        || ranks.size() == 3
                        || Set.of(2, 4, 6, 8).containsAll(ranks))) return true;
        if (numbered && ranks.size() == 7 && Collections.max(ranks) - Collections.min(ranks) == 6)
            return true;
        if (pairs.containsAll(List.of(45, 46, 47)) || pairs.containsAll(List.of(41, 42, 43, 44)))
            return true;
        for (int t : new HashSet<>(pairs)) {
            if (t >= 40 || t % 10 > 7) continue;
            var remaining = new ArrayList<>(pairs);
            if (!remaining.remove(Integer.valueOf(t))
                    || !remaining.remove(Integer.valueOf(t + 1))
                    || !remaining.remove(Integer.valueOf(t + 2))) continue;
            for (int second : remaining)
                if (second < 40
                        && second % 10 <= 7
                        && remaining.contains(second + 1)
                        && remaining.contains(second + 2)) return true;
        }
        return false;
    }

    private static boolean weather(List<Integer> pairs, Context ctx) {
        var numbers = pairs.stream().filter(t -> t < 40).toList();
        return switch (ctx.weather()) {
            case "dragon_pairs" -> pairs.stream().filter(t -> t >= 45).count() >= 2;
            case "seat_round_winds" ->
                    pairs.contains(ctx.seat() + 41) && pairs.contains(ctx.round() + 41);
            case "terminal_pairs" ->
                    numbers.stream().filter(t -> t % 10 == 1 || t % 10 == 9).count() >= 3;
            case "all_simples" ->
                    numbers.size() == 7 && numbers.stream().allMatch(t -> t % 10 > 1 && t % 10 < 9);
            case "missing_suit" ->
                    numbers.size() == 7
                            && numbers.stream().map(t -> t / 10).distinct().count() <= 2;
            case "consecutive_pairs" ->
                    numbers.stream().anyMatch(t -> t % 10 < 9 && numbers.contains(t + 1));
            case "same_rank_pairs" ->
                    numbers.stream()
                            .anyMatch(
                                    a ->
                                            numbers.stream()
                                                    .anyMatch(
                                                            b -> !a.equals(b) && a % 10 == b % 10));
            case "four_of_a_kind" -> new HashSet<>(pairs).size() < 7;
            default -> false;
        };
    }
}
