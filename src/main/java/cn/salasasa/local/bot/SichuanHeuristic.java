package cn.salasasa.local.bot;

import static cn.salasasa.local.bot.BotView.*;

import cn.salasasa.local.shape.HandShape;
import cn.salasasa.local.sichuan.Sichuan;

import com.google.gson.JsonObject;

import java.util.*;

/**
 * Port of Sichuan's four-player blood-battle decision policy; only published opponent fields are
 * read.
 */
final class SichuanHeuristic {
    private final JsonObject view;
    private final int missing, wall, cap;
    private final boolean income;
    private final List<Meld> melds;
    private final List<Integer> hand;
    private final int[] visible = new int[34];
    private final List<Opponent> opponents = new ArrayList<>();

    private record Opponent(List<Integer> river, List<Meld> melds, int missing, boolean won) {}

    private record EV(int live, double ev, double mean) {}

    private record Candidate(
            int index, int tile, List<Integer> after, int distance, double danger, double pig) {}

    static JsonObject choose(JsonObject view) {
        return new SichuanHeuristic(view).choose();
    }

    private SichuanHeuristic(JsonObject view) {
        this.view = view;
        hand = ints(view, "hand");
        melds = melds(view);
        missing = num(view, "dingque", 0);
        wall = num(view, "wall_left", 54);
        cap = num(view, "fan_cap", 5);
        income = flag(view, "kong_income");
        for (int t : ints(view, "visible")) {
            int i = HandShape.index(t);
            if (i >= 0) visible[i]++;
        }
        for (var e : array(view, "opponents")) {
            var o = e.getAsJsonObject();
            if (num(o, "seat", -2) == num(view, "seat", -1)) continue;
            opponents.add(
                    new Opponent(
                            ints(o, "discards"), melds(o), num(o, "dingque", 0), flag(o, "won")));
        }
    }

    static JsonObject efficiency(JsonObject view) {
        return new SichuanHeuristic(view).efficientAction();
    }

    private record Efficiency(int distance, int acceptance) implements Comparable<Efficiency> {
        public int compareTo(Efficiency other) {
            int first = Integer.compare(other.distance, distance);
            return first != 0 ? first : Integer.compare(acceptance, other.acceptance);
        }
    }

    private Efficiency efficiency(List<Integer> h, List<Meld> ms) {
        int d = distance(h, ms, missing);
        return new Efficiency(d, acceptance(h, ms, d));
    }

    private int efficientCut(List<Integer> h, List<Meld> ms, Set<Integer> legal) {
        var seen = new HashSet<Integer>();
        int best = -1;
        Efficiency score = null;
        boolean force = missing > 0 && h.stream().anyMatch(t -> t / 10 == missing);
        for (int i = 0; i < h.size(); i++) {
            int t = h.get(i);
            if (!seen.add(t)
                    || force && t / 10 != missing
                    || !legal.isEmpty() && !legal.contains(t)) continue;
            Efficiency next = efficiency(drop(h, t, 1), ms);
            if (score == null || next.compareTo(score) > 0) {
                score = next;
                best = i;
            }
        }
        if (best < 0) throw new IllegalArgumentException("No legal Sichuan discard");
        return best;
    }

    private JsonObject efficientAction() {
        var allowed = actions(view);
        if (!view.has("legal_win") || flag(view, "legal_win"))
            for (String a : allowed) if (a.startsWith("hu")) return action(a);
        if (allowed.contains("dingque")) {
            int best = 1;
            int[] counts = new int[4];
            for (int t : hand) counts[t / 10]++;
            for (int s = 2; s <= 3; s++) if (counts[s] < counts[best]) best = s;
            var r = target("dingque", best);
            r.addProperty("dingque_suit", best);
            return r;
        }
        if (allowed.contains("xueliu_exchange_three")) {
            var r = action("xueliu_exchange_three");
            r.add("selected_tiles", json(exchange(false)));
            return r;
        }
        if (allowed.contains("cut")) {
            if (allowed.contains("angang") || allowed.contains("jiagang")) {
                var offered = view.getAsJsonObject("kong_candidates");
                var before = efficiency(hand, melds);
                for (int tile : new TreeSet<>(hand))
                    for (String kind : List.of("angang", "jiagang")) {
                        if (!allowed.contains(kind)
                                || !ints(offered, kind).contains(tile)
                                || tile / 10 == missing) continue;
                        boolean closed = kind.equals("angang");
                        var next = new ArrayList<>(melds);
                        if (!closed && !next.removeIf(m -> m.base() == tile && m.count() == 3))
                            continue;
                        next.add(new Meld(tile, 4, false, closed));
                        if (next.stream().map(m -> m.base() / 10).distinct().count() > 2) continue;
                        if (efficiency(drop(hand, tile, closed ? 4 : 1), next).compareTo(before)
                                >= 0) return target(kind, tile);
                    }
            }
            return cut(
                    view,
                    "cut",
                    efficientCut(hand, melds, new HashSet<>(ints(view, "legal_discards"))));
        }
        if (allowed.contains("pass")) {
            int tile = num(view, "offered_tile", 0);
            if (tile / 10 == missing || !allowed.contains("gang") && !allowed.contains("peng"))
                return action("pass");
            var best = efficiency(hand, melds);
            String selected = "pass";
            for (String a : List.of("peng", "gang")) {
                int count = a.equals("peng") ? 2 : 3;
                if (!allowed.contains(a) || Collections.frequency(hand, tile) < count) continue;
                var next = new ArrayList<>(melds);
                next.add(new Meld(tile, count + 1, false, false));
                if (next.stream().map(m -> m.base() / 10).distinct().count() > 2) continue;
                var after = drop(hand, tile, count);
                if (count == 2) after.remove(efficientCut(after, next, Set.of()));
                var score = efficiency(after, next);
                if (score.compareTo(best) > 0) {
                    best = score;
                    selected = a;
                }
            }
            return selected.equals("pass") ? action(selected) : target(selected, tile);
        }
        return BotStrategy.efficiencyFallback(view);
    }

    private JsonObject choose() {
        var actions = actions(view);
        if (!view.has("legal_win") || flag(view, "legal_win"))
            for (String a : actions) if (a.startsWith("hu")) return action(a);
        if (actions.contains("dingque")) {
            int best = 1;
            double[] prior = null;
            for (int s = 1; s <= 3; s++) {
                var kept = new ArrayList<Integer>();
                for (int t : hand) if (t / 10 != s) kept.add(t);
                double[] score = {
                    -distance(hand, List.of(), s),
                    kept.size(),
                    rounded(potential(kept, List.of(), s), 2),
                    -s
                };
                if (better(score, prior)) {
                    prior = score;
                    best = s;
                }
            }
            var r = target("dingque", best);
            r.addProperty("dingque_suit", best);
            return r;
        }
        if (actions.contains("xueliu_exchange_three")) {
            var r = action("xueliu_exchange_three");
            r.add("selected_tiles", json(exchange(true)));
            return r;
        }
        if (actions.contains("cut")) {
            var kongs = view.getAsJsonObject("kong_candidates");
            int d = distance(hand, melds, missing);
            for (int tile : new TreeSet<>(hand))
                for (String kind : List.of("angang", "jiagang")) {
                    if (!actions.contains(kind)
                            || !ints(kongs, kind).contains(tile)
                            || tile / 10 == missing) continue;
                    boolean add = kind.equals("jiagang");
                    if (add && threat() >= .78 && danger(tile) >= 1.5) continue;
                    var after = drop(hand, tile, add ? 1 : 4);
                    var next = new ArrayList<>(melds);
                    if (add) next.removeIf(m -> m.base() == tile && m.count() == 3);
                    next.add(new Meld(tile, 4, false, !add));
                    if (next.stream().map(m -> m.base() / 10).distinct().count() > 2) continue;
                    int nd = distance(after, next, missing);
                    if (nd <= d && (nd != 0 || ev(after, next).live > 0)) return target(kind, tile);
                }
            return cut(view, "cut", pick(hand, melds, new HashSet<>(ints(view, "legal_discards"))));
        }
        if (actions.contains("pass") && (actions.contains("gang") || actions.contains("peng"))) {
            int tile = num(view, "offered_tile", 0);
            return target(claim(tile, actions), tile);
        }
        return BotStrategy.efficiencyFallback(view);
    }

    private static int distance(List<Integer> tiles, List<Meld> melds, int missing) {
        int[] all = HandShape.counts(tiles);
        int best = 99;
        for (int suit = 1; suit <= 3; suit++) {
            int skip = suit;
            if (missing > 0 && missing != suit
                    || melds.stream().anyMatch(m -> m.base() / 10 == skip)) continue;
            int[] useful = all.clone();
            Arrays.fill(useful, (suit - 1) * 9, suit * 9, 0);
            best =
                    Math.min(
                            best,
                            cn.salasasa.local.shape.PlatformShanten.general(useful, melds.size()));
            if (melds.isEmpty()) best = Math.min(best, pairDistance(useful));
        }
        return best;
    }

    private static int pairDistance(int[] c) {
        int pairs = 0, singles = 0;
        for (int n : c) {
            pairs += n / 2;
            singles += n % 2;
        }
        return 13 - 2 * pairs - Math.min(7 - pairs, singles);
    }

    private static double potential(List<Integer> h, List<Meld> ms, int missing) {
        int[] counts = HandShape.counts(h), all = counts.clone();
        int[] suits = new int[4];
        int pairs = 0, trips = 0, roots = 0;
        for (var m : ms) all[HandShape.index(m.base())] += m.count();
        for (int i = 0; i < 27; i++) {
            suits[i / 9 + 1] += all[i];
            if (counts[i] == 2) pairs++;
            if (counts[i] >= 3) trips++;
            if (all[i] >= 4) roots++;
        }
        int dom = 0;
        for (int s = 1; s <= 3; s++) if (s != missing) dom = Math.max(dom, suits[s]);
        double p = dom >= 11 ? 2.6 + (dom - 11) * 1.1 : dom == 10 ? 1 : 0;
        if (pairs + trips + ms.size() >= 5) p += 1 + (trips + ms.size()) * .45;
        if (ms.isEmpty() && pairs + trips >= 5) p += 1.6 + (pairs + trips - 5) * .8;
        return p + roots * 1.1;
    }

    private List<Integer> exchange(boolean strong) {
        var sorted = new ArrayList<>(hand);
        Collections.sort(sorted);
        double[] best = null;
        List<Integer> selected = List.of();
        for (int i = 0; i < sorted.size(); i++)
            for (int j = i + 1; j < sorted.size(); j++)
                for (int k = j + 1; k < sorted.size(); k++) {
                    int a = sorted.get(i), b = sorted.get(j), c = sorted.get(k);
                    if (a / 10 != c / 10) continue;
                    var rest = new ArrayList<>(hand);
                    List<Integer> triplet = List.of(a, b, c);
                    triplet.forEach(t -> rest.remove(t));
                    int[] cs = HandShape.counts(rest);
                    int conn = 0;
                    for (int n = 0; n < 27; n++) {
                        if (cs[n] >= 2) conn += 2;
                        if (n % 9 != 8) conn += Math.min(cs[n], cs[n + 1]);
                    }
                    double gift = 0;
                    for (int t : triplet) {
                        int rank = t % 10;
                        gift += rank >= 3 && rank <= 7 ? 1 : rank == 2 || rank == 8 ? .5 : .1;
                    }
                    if (a == b || b == c) gift += 1.2;
                    if (b - a <= 2) gift += .7;
                    if (c - b <= 2) gift += .7;
                    double[] score =
                            strong
                                    ? new double[] {
                                        -distance(rest, List.of(), 0),
                                        rounded(
                                                conn
                                                        + 1.2 * potential(rest, List.of(), 0)
                                                        - .4 * gift,
                                                3),
                                        a,
                                        b,
                                        c
                                    }
                                    : new double[] {-distance(rest, List.of(), 0), conn};
                    if (better(score, best)) {
                        best = score;
                        selected = triplet;
                    }
                }
        return selected;
    }

    private Set<Integer> candidates(List<Integer> h, List<Meld> ms) {
        int[] counts = HandShape.counts(h);
        Set<Integer> suits = new HashSet<>();
        for (var m : ms) suits.add(m.base() / 10);
        var cands = new TreeSet<Integer>();
        for (int t : h) {
            int suit = t / 10;
            if (suit == missing || suits.size() >= 2 && !suits.contains(suit)) continue;
            for (int d = -2; d <= 2; d++) {
                int w = t + d;
                if (w / 10 == suit && w % 10 >= 1 && w % 10 <= 9 && counts[HandShape.index(w)] < 4)
                    cands.add(w);
            }
        }
        return cands;
    }

    private int acceptance(List<Integer> h, List<Meld> ms, int dist) {
        int[] counts = HandShape.counts(h);
        var trial = new ArrayList<>(h);
        int live = 0;
        for (int w : candidates(h, ms)) {
            int i = HandShape.index(w), copies = 4 - counts[i] - visible[i];
            if (copies <= 0) continue;
            trial.add(w);
            if (distance(trial, ms, missing) < dist) live += copies;
            cn.satori.mahjong.Java17Compat.removeLast(trial);
        }
        return live;
    }

    private EV ev(List<Integer> h, List<Meld> ms) {
        var ctx = new JsonObject();
        ctx.add("hand", json(h));
        ctx.add("melds", masks(ms));
        ctx.addProperty("dingque", missing);
        int[] counts = HandShape.counts(h);
        int live = 0;
        double points = 0;
        for (int w : candidates(h, ms)) {
            int idx = HandShape.index(w), copies = 4 - counts[idx] - visible[idx];
            if (copies <= 0) continue;
            ctx.addProperty("winning", w);
            var r = Sichuan.score(ctx);
            if (!r.get("legal").getAsBoolean()) continue;
            int fan = r.get("fan").getAsInt();
            live += copies;
            points += copies * (1 << Math.min(fan, Math.max(3, cap)));
        }
        double mean = live > 0 ? points / live : 0;
        return new EV(live, Math.pow(live, .85) * mean, mean);
    }

    private int inferMissing(Opponent o) {
        if (o.missing > 0) return o.missing;
        Set<Integer> suits = new HashSet<>();
        for (var m : o.melds) suits.add(m.base() / 10);
        if (suits.size() == 2) for (int i = 1; i <= 3; i++) if (!suits.contains(i)) return i;
        int[] early = new int[4];
        int best = 0;
        for (int i = 0; i < Math.min(5, o.river.size()); i++) {
            int s = o.river.get(i) / 10;
            if (++early[s] > early[best]) best = s;
        }
        return early[best] >= 3 && !suits.contains(best) ? best : 0;
    }

    private static int flush(Opponent o) {
        if (o.melds.size() < 2) return 0;
        int s = cn.satori.mahjong.Java17Compat.first(o.melds).base() / 10;
        return o.melds.stream().allMatch(m -> m.base() / 10 == s)
                        && o.river.stream().filter(t -> t / 10 == s).count() <= 2
                ? s
                : 0;
    }

    private double threat(Opponent o) {
        int m = o.melds.size();
        if (o.won || wall > 48 && m == 0) return 0;
        double progress = Math.clamp((56 - wall) / 48., 0, 1);
        return Math.min(
                1,
                (.30 * Math.pow(progress, 1.35) + .24 * Math.min(3, m))
                        * (flush(o) != 0 ? 1.45 : 1)
                        * (m >= 2 ? 1.25 : 1));
    }

    private double threat() {
        return opponents.stream().mapToDouble(this::threat).max().orElse(0);
    }

    private double danger(int t) {
        double total = 0;
        int s = t / 10, n = t % 10;
        for (var o : opponents) {
            if (inferMissing(o) == s) continue;
            if (o.river.contains(t)) {
                total += threat(o) * .12;
                continue;
            }
            double d =
                    n >= 4 && n <= 6 ? 1.8 : n == 3 || n == 7 ? 1.45 : n == 2 || n == 8 ? 1.1 : .75;
            if (n <= 2 && visible[HandShape.index(s * 10 + 3)] >= 4
                    || n >= 8 && visible[HandShape.index(s * 10 + 7)] >= 4) d *= .45;
            if (n >= 4 && o.river.contains(t - 3) || n <= 6 && o.river.contains(t + 3)) d *= .72;
            int flush = flush(o);
            if (flush != 0) d *= s == flush ? 2.6 : .25;
            total += d * threat(o);
        }
        return total;
    }

    private double pigRisk(List<Integer> h, List<Meld> ms) {
        if (missing != 0) return 0;
        int[] counts = new int[4];
        Set<Integer> exposed = new HashSet<>();
        for (int t : h) counts[t / 10]++;
        for (var m : ms) exposed.add(m.base() / 10);
        int min = 10;
        for (int s = 1; s <= 3; s++)
            if (!exposed.contains(s)) {
                if (counts[s] == 0) return 0;
                min = Math.min(min, counts[s]);
            }
        return (wall <= 16 ? 216 : wall <= 28 ? 25.2 : wall <= 40 ? 4.5 : .5) * min;
    }

    private int pick(List<Integer> h, List<Meld> ms, Set<Integer> legal) {
        double threat = threat();
        var choices = new ArrayList<Candidate>();
        var seen = new HashSet<Integer>();
        boolean force = missing > 0 && h.stream().anyMatch(t -> t / 10 == missing);
        int min = 99;
        for (int i = 0; i < h.size(); i++) {
            int t = h.get(i);
            if (force && t / 10 != missing
                    || !legal.isEmpty() && !legal.contains(t)
                    || !seen.add(t)) continue;
            var rest = drop(h, t, 1);
            int d = distance(rest, ms, missing);
            min = Math.min(min, d);
            choices.add(new Candidate(i, t, rest, d, danger(t), pigRisk(rest, ms)));
        }
        double[] best = null;
        int index = -1;
        for (var c : choices)
            if (c.distance == 0) {
                var ev = ev(c.after, ms);
                if (ev.live <= 0) continue;
                double score = ev.ev - c.pig;
                if (threat >= .72 && ev.mean <= 2 && !income) score -= .45 * c.danger;
                double[] k = {rounded(score, 3), ev.live, -rounded(c.danger, 2)};
                if (better(k, best)) {
                    best = k;
                    index = c.index;
                }
            }
        if (index >= 0) return index;
        if (wall <= 10 && threat >= .80 && min >= 2 && !income) {
            double least = choices.stream().mapToDouble(Candidate::pig).min().orElse(0);
            for (var c : choices)
                if (c.pig <= least + 1) {
                    double[] k = {-c.danger, -c.distance};
                    if (better(k, best)) {
                        best = k;
                        index = c.index;
                    }
                }
            if (index >= 0) return index;
        }
        double weight = wall <= 14 ? 0 : .09 * Math.clamp((wall - 10) / 42., 0, 1) + .02;
        for (var c : choices)
            if (c.distance == min) {
                int a = acceptance(c.after, ms, c.distance);
                double score =
                        (a + 1) * (1 + weight * potential(c.after, ms, missing))
                                - c.pig
                                - (threat >= .75 ? .35 * c.danger : 0);
                double[] k = {rounded(score, 3), -c.distance, a, -rounded(c.danger, 2)};
                if (better(k, best)) {
                    best = k;
                    index = c.index;
                }
            }
        if (index < 0) throw new IllegalArgumentException("No legal Sichuan discard");
        return index;
    }

    private String claim(int t, List<String> actions) {
        if (t / 10 == missing) return "pass";
        int d = distance(hand, melds, missing), a = acceptance(hand, melds, d);
        double pot = potential(hand, melds, missing);
        if (melds.isEmpty()) {
            int[] useful = HandShape.counts(hand);
            if (missing > 0) Arrays.fill(useful, (missing - 1) * 9, missing * 9, 0);
            int pairs = pairDistance(useful);
            if (pairs < cn.salasasa.local.shape.PlatformShanten.general(useful, 0) && pairs <= 1)
                return "pass";
        }
        double[] best = null;
        String chosen = "pass";
        for (String act : List.of("gang", "peng")) {
            boolean kong = act.equals("gang");
            int copies = kong ? 3 : 2;
            if (!actions.contains(act) || Collections.frequency(hand, t) < copies) continue;
            var next = new ArrayList<>(melds);
            next.add(new Meld(t, copies + 1, false, false));
            if (next.stream().map(m -> m.base() / 10).distinct().count() > 2) continue;
            var after = drop(hand, t, copies);
            if (!kong) after.remove(pick(after, next, Set.of()));
            int nd = distance(after, next, missing);
            if (nd > d) continue;
            double[] k;
            if (nd == 0) {
                var e = ev(after, next);
                if (e.live == 0 || !kong && d == 0 && e.ev <= 1.15 * ev(hand, melds).ev) continue;
                k = new double[] {kong ? 3 : 2, rounded(e.ev * (kong ? 2 : 1), 2), e.live};
            } else {
                int na = acceptance(after, next, nd);
                double np = potential(after, next, missing);
                if (kong) k = new double[] {2, na + 12, na};
                else if (nd < d) {
                    if (wall > 14 && nd >= 2 && np < pot - .8) continue;
                    k = new double[] {1, rounded(na * (1 + .18 * np), 2), na};
                } else if (np >= pot + .9 && na >= a - 4)
                    k = new double[] {0, rounded(np * 10 + na, 2), na};
                else continue;
            }
            if (better(k, best)) {
                best = k;
                chosen = act;
            }
        }
        return chosen;
    }
}
