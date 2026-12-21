package cn.salasasa.local.gb;

import static cn.salasasa.local.gb.Guobiao.*;

import java.util.*;
import java.util.function.IntPredicate;

/** Evaluates each legal decomposition before applying the MCR counting exclusions. */
final class FanScorer {
    private static final Set<Integer> GREEN = Set.of(32, 33, 34, 36, 38, 47);
    private static final Set<Integer> REVERSIBLE =
            Set.of(21, 22, 23, 24, 25, 28, 29, 46, 32, 34, 35, 36, 38, 39);
    private static final List<Integer> NINE_GATES = List.of(1, 1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 9, 9);
    private static final Set<String> TWO_CHOWS =
            Set.of("yibangao", "xixiangfeng", "lianliu", "laoshaofu");

    private final List<String> fans;
    private final List<Group> groups;
    private final Context ctx;
    private final int openCount;
    private final List<Integer> chows = new ArrayList<>(), pungs = new ArrayList<>();
    private int pair;
    private boolean ronOpened;

    static Result score(List<Integer> full, int openCount, Form form, Context ctx, boolean single) {
        var score = new FanScorer(openCount, form, ctx);
        boolean irregular =
                form.specials().contains("shisanyao")
                        || form.specials().contains("quanbukao")
                        || form.specials().contains("qixingbukao");
        if (!irregular) {
            var all = new ArrayList<>(full);
            for (int i = 0; i < openCount; i++) {
                Group g = score.groups.get(i);
                if (g.chow()) all.addAll(List.of(g.tile() - 1, g.tile(), g.tile() + 1));
                else all.addAll(Collections.nCopies(3, g.tile()));
            }
            score.handFans(all);
        }
        score.groupFans(form.knitted() >= 0, full);
        score.relationshipFans(single);
        return score.total();
    }

    private FanScorer(int openCount, Form form, Context ctx) {
        this.ctx = ctx;
        this.openCount = openCount;
        this.fans = new ArrayList<>(form.specials());
        this.groups = new ArrayList<>(form.groups());
        if (!ctx.self() && groups.stream().noneMatch(g -> g.kind() == 'S' && g.has(ctx.tile()))) {
            for (int i = openCount; i < groups.size(); i++) {
                Group g = groups.get(i);
                if (g.kind() == 'K' && g.tile() == ctx.tile()) {
                    groups.set(i, new Group('k', g.tile()));
                    ronOpened = true;
                    break;
                }
            }
        }
        for (Group g : groups) {
            if (g.chow()) chows.add(g.tile());
            if (g.pung()) pungs.add(g.tile());
            if (g.kind() == 'q') pair = g.tile();
        }
        Collections.sort(chows);
        Collections.sort(pungs);
    }

    private void add(String fan) {
        fans.add(fan);
    }

    private void times(String fan, int count) {
        for (int i = 0; i < count; i++) add(fan);
    }

    private static int count(List<Integer> tiles, int t) {
        return Collections.frequency(tiles, t);
    }

    private static boolean all(List<Integer> tiles, IntPredicate f) {
        return tiles.stream().mapToInt(i -> i).allMatch(f);
    }

    private static boolean terminal(int t) {
        return t < 40 && (t % 10 == 1 || t % 10 == 9);
    }

    private static boolean simple(int t) {
        return t < 40 && !terminal(t);
    }

    private void handFans(List<Integer> all) {
        if (all.isEmpty()) return;
        if (all(all, FanScorer::simple)) {
            add("duanyao");
            if (all(all, t -> t % 10 >= 4 && t % 10 <= 6)) add("quanzhong");
        }
        Set<Integer> suits = new HashSet<>();
        boolean honors = false, winds = false, dragons = false;
        for (int tile : all) {
            if (tile < 40) suits.add(tile / 10);
            else {
                honors = true;
                winds |= tile <= 44;
                dragons |= tile >= 45;
            }
        }
        if (suits.size() <= 1) {
            if (!honors) {
                var pre = new ArrayList<>(all);
                pre.remove(Integer.valueOf(ctx.tile()));
                boolean nine =
                        openCount == 0
                                && pre.stream()
                                        .map(t -> t % 10)
                                        .sorted()
                                        .toList()
                                        .equals(NINE_GATES);
                add(nine ? "jiulianbaodeng" : "qingyise");
            }
            if (all(all, GREEN::contains)) add("lvyise");
            else if (suits.isEmpty()) add("ziyise");
            else if (honors) add("hunyise");
        }
        if (!fans.contains("ziyise") && all(all, t -> t >= 41 || terminal(t)))
            add(honors ? "hunyaojiu" : "qingyaojiu");
        if (all(all, t -> t < 40 && t % 10 >= 6))
            add(all(all, t -> t % 10 >= 7) ? "quanda" : "dayuwu");
        else if (all(all, t -> t < 40 && t % 10 <= 4))
            add(all(all, t -> t % 10 <= 3) ? "quanxiao" : "xiaoyuwu");
        if (suits.size() == 2) add("queyimen");
        if (!honors) add("wuzi");
        if (all(all, REVERSIBLE::contains)) add("tuibudao");
        for (int t : new TreeSet<>(all)) if (count(all, t) == 4) add("siguiyi");
        if (suits.size() == 3 && winds && dragons) add("wumenqi");
    }

    private void groupFans(boolean knitted, List<Integer> full) {
        if (groups.isEmpty()) return;
        if (!knitted
                && groups.stream().allMatch(g -> g.has(g.tile() / 10 * 10 + 5) && g.tile() < 40))
            add("quandaiwu");
        if (!knitted
                && groups.stream()
                        .allMatch(
                                g ->
                                        g.chow()
                                                ? g.tile() % 10 == 2 || g.tile() % 10 == 8
                                                : terminal(g.tile()) || g.tile() >= 41))
            add("quandaiyao");
        long dragons = pungs.stream().filter(t -> t >= 45).count();
        if (dragons == 1) add("jianke");
        else if (dragons == 2) add(pair >= 45 ? "xiaosanyuan" : "shuangjianke");
        else if (dragons == 3) add("dasanyuan");
        long winds = pungs.stream().filter(t -> t >= 41 && t <= 44).count();
        if (winds == 3) add(pair >= 41 && pair <= 44 ? "xiaosixi" : "sanfengke");
        else if (winds == 4) add("dasixi");
        for (int tile : pungs) if (tile >= 41 || terminal(tile)) add("yaojiuke");
        if ((chows.size() == 4 || knitted && chows.size() == 1)
                && all(full, t -> t < 40)
                && groups.stream().allMatch(g -> g.tile() < 40)) add("pinghe");
        int openKongs = 0, closedKongs = 0, concealedPungs = 0;
        for (Group g : groups) {
            if (g.kind() == 'g') openKongs++;
            if (g.kind() == 'G') closedKongs++;
            if (g.pung() && g.concealed()) concealedPungs++;
        }
        if (openKongs + closedKongs == 4) add("sigang");
        else if (openKongs + closedKongs == 3) add("sangang");
        else if (closedKongs == 2) add("shuangangang");
        else if (openKongs == 2) add("shuangminggang");
        else if (openKongs == 1 && closedKongs == 1) add("mingangang");
        else if (closedKongs == 1) add("angang");
        else if (openKongs == 1) add("minggang");
        if (concealedPungs == 4) add("sianke");
        else if (concealedPungs == 3) add("sananke");
        else if (concealedPungs == 2) add("shuanganke");
        if (pungs.size() == 4) add("pengpenghe");
        chowPatterns();
        pungPatterns();
        if (pungs.contains(41 + ctx.seat())) add("menfengke");
        if (pungs.contains(41 + ctx.round())) add("quanfengke");
    }

    /** The official calculation walks sorted group centres and retains an established triple. */
    private static int sameSuitSteps(List<Integer> sorted, int step) {
        if (sorted.isEmpty()) return 0;
        int tail = cn.satori.mahjong.Java17Compat.first(sorted), size = 1;
        for (int tile : sorted) {
            if (tile == tail + step && tile < 40) {
                size++;
                tail = tile;
            } else if (tile != tail && size <= 2) {
                size = 1;
                tail = tile;
            }
        }
        return size;
    }

    private static boolean mixedSteps(List<Integer> groups, boolean straight) {
        int[] steps = straight ? new int[] {2, 5, 8} : new int[] {0, 1, 2};
        for (int base = straight ? 0 : 1; base <= (straight ? 0 : 7); base++) {
            for (int a = 0; a < 3; a++)
                for (int b = 0; b < 3; b++)
                    if (a != b) {
                        int c = 3 - a - b;
                        if (groups.contains(10 + base + steps[a])
                                && groups.contains(20 + base + steps[b])
                                && groups.contains(30 + base + steps[c])) return true;
                    }
        }
        return false;
    }

    private void chowPatterns() {
        if (chows.size() < 2) return;
        for (int step : new int[] {1, 2}) {
            int length = sameSuitSteps(chows, step);
            if (length == 3) add("yisesanbugao");
            else if (length == 4) add("yisesibugao");
        }
        for (int tile : new TreeSet<>(chows)) {
            int n = count(chows, tile);
            if (n == 2) add("yibangao");
            else if (n == 3) add("yisesantongshun");
            else if (n == 4) add("yisesitongshun");
        }
        for (int suit = 1; suit <= 3; suit++) {
            int s = suit * 10, others = 0;
            for (int b = 1; b <= 3; b++)
                if (b != suit && chows.contains(b * 10 + 2) && chows.contains(b * 10 + 8)) others++;
            if (others == 2 && pair == s + 5) add("sanseshuanglonghui");
            if (chows.contains(s + 2) && chows.contains(s + 5) && chows.contains(s + 8))
                add("qinglong");
        }
        if (mixedSteps(chows, true)) add("hualong");
        for (int rank = 2; rank <= 8; rank++)
            if (chows.contains(10 + rank)
                    && chows.contains(20 + rank)
                    && chows.contains(30 + rank)) {
                add("sansesantongshun");
                break;
            }
        if (mixedSteps(chows, false)) add("sansesanbugao");
        for (int rank = 2; rank <= 8; rank++) {
            int suits = 0;
            for (int suit = 1; suit <= 3; suit++) if (chows.contains(suit * 10 + rank)) suits++;
            if (suits >= 2) add("xixiangfeng");
        }
        for (int suit = 10; suit <= 30; suit += 10) {
            for (int r = 1; r <= 6; r++)
                times("lianliu", Math.min(count(chows, suit + r), count(chows, suit + r + 3)));
            int terminalPairs = Math.min(count(chows, suit + 2), count(chows, suit + 8));
            if (terminalPairs == 2 && fans.contains("qingyise") && pair % 10 == 5)
                add("yiseshuanglonghui");
            else times("laoshaofu", terminalPairs);
        }
    }

    private void pungPatterns() {
        if (pungs.size() < 2) return;
        int consecutive = sameSuitSteps(pungs, 1);
        if (consecutive == 4) add("yisesijiegao");
        else if (consecutive == 3) add("yisesanjiegao");
        if (pungs.size() == 4
                && pair < 40
                && pair % 2 == 0
                && all(pungs, t -> t < 40 && t % 2 == 0)) add("quanshuangke");
        for (int r = 1; r <= 9; r++) {
            int suits = 0;
            for (int suit = 1; suit <= 3; suit++) if (pungs.contains(suit * 10 + r)) suits++;
            if (suits == 3) add("santongke");
            else if (suits == 2) add("shuangtongke");
        }
        if (mixedSteps(pungs, false)) add("sansesanjiegao");
    }

    private boolean has(char kind, int tile) {
        return groups.contains(new Group(kind, tile));
    }

    private void relationshipFans(boolean single) {
        if (single) {
            int t = ctx.tile();
            if (t % 10 == 3 && has('S', t - 1) || t % 10 == 7 && has('S', t + 1)) add("bianzhang");
            else if (has('S', t)) add("qianzhang");
            else if (pair == t) add("dandiaojiang");
        }
        switch (ctx.opening()) {
            case "天和" -> add("tianhe");
            case "地和" -> add("dihe");
            case "人和" -> add("renhe");
        }
        if (ctx.last() && !ctx.rob()) add(ctx.self() ? "miaoshouhuichun" : "haidilaoyue");
        if (ctx.afterKong() && ctx.self()) add("gangshangkaihua");
        if (ctx.rob()) add("qiangganghe");
        if (ctx.lastCopy()) add("hejuezhang");
        times("huapai", ctx.flowers());
        long open = groups.stream().filter(g -> "skg".indexOf(g.kind()) >= 0).count();
        if (ctx.self()) {
            boolean special =
                    containsAny(
                            fans,
                            "qiduizi",
                            "jiulianbaodeng",
                            "lianqidui",
                            "shisanyao",
                            "sianke",
                            "qixingbukao",
                            "quanbukao");
            add(open == 0 && !special ? "buqiuren" : "zimo");
        } else if (openCount == 4 && open == 4 && pair == ctx.tile()) add("quanqiuren");
        else if (open == 0 || open == 1 && ronOpened) add("menqianqing");
    }

    private static boolean containsAny(List<String> list, String... keys) {
        for (String key : keys) if (list.contains(key)) return true;
        return false;
    }

    private Result total() {
        if (fans.stream().allMatch(f -> f.equals("huapai"))) add("wufanhe");
        var remove = new ArrayList<String>();
        int maxTerminals = 0;
        for (String key : fans) {
            var data = FanCatalog.FANS.get(key);
            var excluded = ctx.self() ? data.excludedOnDraw() : data.excludedOnDiscard();
            maxTerminals = Math.max(maxTerminals, Collections.frequency(excluded, "yaojiuke"));
            for (String f : excluded) if (!f.equals("yaojiuke")) remove.add(f);
        }
        if (fans.contains("sanfengke")) maxTerminals += 3;
        else {
            if (fans.contains("quanfengke")) maxTerminals++;
            if (fans.contains("menfengke") && ctx.seat() != ctx.round()) maxTerminals++;
        }
        for (String key : remove) fans.remove(key);
        while (maxTerminals-- > 0) fans.remove("yaojiuke");
        applyChowLimit();
        if (fans.isEmpty()) add("wufanhe");
        var main = new ArrayList<String>();
        var repeat = new ArrayList<String>();
        for (var e : FanCatalog.FANS.entrySet())
            if (fans.contains(e.getKey())) {
                if (e.getValue().repeat()) repeat.add(e.getKey());
                else main.add(e.getKey());
            }
        Comparator<String> byValue =
                cn.satori.mahjong.Java17Compat.reversed(Comparator.comparingInt((String f) -> FanCatalog.FANS.get(f).value()));
        main.sort(byValue);
        repeat.sort(byValue);
        if (repeat.remove("siguiyi")) {
            int at = 0;
            while (at < main.size() && FanCatalog.FANS.get(main.get(at)).value() >= 2) at++;
            if (repeat.remove("shuangtongke")) main.add(at++, "shuangtongke");
            main.add(at, "siguiyi");
        }
        main.addAll(repeat);
        int total = 0;
        var names = new ArrayList<String>();
        for (String key : main) {
            var f = FanCatalog.FANS.get(key);
            int n = f.repeat() ? Collections.frequency(fans, key) : 1;
            names.add(f.name() + (f.repeat() ? "*" + n : ""));
            total += n * f.value();
        }
        return new Result(total, names, main);
    }

    private void applyChowLimit() {
        var repeated = new ArrayList<>(fans.stream().filter(TWO_CHOWS::contains).toList());
        if (repeated.isEmpty()) return;
        fans.removeIf(TWO_CHOWS::contains);
        if (containsAny(
                fans, "yiseshuanglonghui", "yisesitongshun", "yisesibugao", "sanseshuanglonghui"))
            return;
        int max = Math.max(0, chows.size() - 1);
        if (containsAny(fans, "yisesantongshun", "sansesanbugao")) max = 1;
        else if (fans.contains("sansesantongshun")) {
            max = 1;
            repeated.removeIf(f -> f.equals("xixiangfeng"));
        } else if (fans.contains("yisesanbugao")) max = 1;
        else if (fans.contains("qinglong")) {
            max = 1;
            repeated.removeIf(f -> f.equals("lianliu") || f.equals("laoshaofu"));
        } else if (fans.contains("hualong")) max = 1;
        fans.addAll(repeated.subList(0, Math.min(max, repeated.size())));
    }
}
