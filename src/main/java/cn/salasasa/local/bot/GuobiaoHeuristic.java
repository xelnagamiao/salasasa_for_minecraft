package cn.salasasa.local.bot;

import static cn.salasasa.local.bot.BotView.*;

import cn.salasasa.local.gb.Guobiao;
import cn.salasasa.local.shape.HandShape;
import cn.salasasa.local.shape.PlatformShanten;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.*;

/**
 * MCR high-performance policy. Search legally scoring waits before choosing a structural
 * improvement.
 */
final class GuobiaoHeuristic {
    private final JsonObject view;
    private final List<Integer> hand;
    private final List<Meld> melds;
    private final JsonArray masks;
    private final List<Opponent> opponents;
    private final int[] visible;
    private final int wall, minimum, flowers, seatWind, roundWind;
    private final Map<Key, Integer> distances = new HashMap<>();
    private final Map<Key, Long> draws = new HashMap<>();
    private final Map<Key, Set<Integer>> waitMemo = new HashMap<>();
    private final Map<WaitKey, Waits> values = new HashMap<>();
    private final Map<Integer, Double> dangers = new HashMap<>();
    private final Map<Key, Double> oneDraw = new HashMap<>();
    private static final int[][] KNITTED = {
        {0, 3, 6, 10, 13, 16, 20, 23, 26}, {0, 3, 6, 19, 22, 25, 11, 14, 17},
        {9, 12, 15, 1, 4, 7, 20, 23, 26}, {9, 12, 15, 19, 22, 25, 2, 5, 8},
        {18, 21, 24, 1, 4, 7, 11, 14, 17}, {18, 21, 24, 10, 13, 16, 2, 5, 8}
    };

    private record Key(long first, long second) {
        static Key of(int[] c) {
            long a = 0, b = 0;
            for (int i = 0; i < 21; i++) a = a << 3 | c[i];
            for (int i = 21; i < 34; i++) b = b << 3 | c[i];
            return new Key(a, b);
        }
    }

    private record WaitKey(Key hand, int additionalDraw) {}

    private record Opponent(Set<Integer> river, int flush, double threat, int honors) {}

    private record Waits(
            double ukeire,
            double expected,
            int max,
            double ron,
            int selfOnly,
            int ronKinds,
            double weight) {}

    private record Discard(
            int tile,
            int[] remaining,
            int shanten,
            double ukeire,
            Waits waits,
            double shed,
            double danger) {
        int winning() {
            return shanten == 0 && waits.max == 0 ? 1 : shanten;
        }
    }

    private record Plan(Discard discard, double legal) {}

    private record Claim(
            String action, int shanten, double ukeire, int fan, boolean fanDirection) {}

    private static final Waits EMPTY = new Waits(0, 0, 0, 0, 0, 0, 0);

    private GuobiaoHeuristic(JsonObject view) {
        this.view = view;
        hand = ints(view, "hand").stream().filter(t -> HandShape.index(t) >= 0).toList();
        melds = melds(view);
        masks = masks(melds);
        wall = num(view, "wall_left", 56);
        minimum = num(view, "minimum", 8);
        flowers = num(view, "flowers", 0);
        seatWind = num(view, "seatWind", num(view, "seat", 0));
        roundWind = num(view, "roundWind", 0);
        visible = HandShape.counts(hand);
        for (int t : ints(view, "visible")) {
            int i = HandShape.index(t);
            if (i >= 0) visible[i]++;
        }
        opponents = new ArrayList<>();
        for (var e : array(view, "opponents")) {
            var o = e.getAsJsonObject();
            if (num(o, "seat", -2) == num(view, "seat", -1)) continue;
            var open = melds(o).stream().filter(m -> !m.concealed()).toList();
            var river = ints(o, "discards");
            var suits = new HashSet<Integer>();
            for (var m : open) if (m.base() < 40) suits.add(m.base() / 10);
            int flush = 0;
            if (open.size() >= 2 && suits.size() == 1) {
                int s = suits.iterator().next();
                if (river.stream().filter(t -> t / 10 == s).count() <= 2) flush = s;
            }
            int n = open.size(),
                    honors =
                            (int)
                                    open.stream()
                                            .filter(m -> m.base() >= 41 && !m.sequence())
                                            .count();
            double base =
                    wall > 68 && n == 0
                            ? 0
                            : .35 * Math.pow(Math.clamp((84 - wall) / 72., 0., 1.), 1.4)
                                    + .22 * Math.min(3, n);
            double threat =
                    Math.min(
                            1.,
                            base
                                    * (flush == 0 ? 1 : 1.35)
                                    * (n >= 2 && open.stream().noneMatch(Meld::sequence) ? 1.25 : 1)
                                    * (honors >= 2 ? 1.4 : 1));
            opponents.add(new Opponent(new HashSet<>(river), flush, threat, honors));
        }
    }

    private GuobiaoHeuristic(GuobiaoHeuristic before, List<Integer> hand, List<Meld> melds) {
        view = before.view;
        this.hand = hand;
        this.melds = melds;
        masks = masks(melds);
        visible = before.visible;
        wall = before.wall;
        minimum = before.minimum;
        seatWind = before.seatWind;
        roundWind = before.roundWind;
        flowers = before.flowers;
        opponents = before.opponents;
    }

    static JsonObject efficiency(JsonObject seat) {
        var actions = actions(seat);
        if (!seat.has("legal_win") || flag(seat, "legal_win"))
            for (String a : actions) if (a.startsWith("hu")) return action(a);
        if (actions.contains("buhua") || actions.contains("ready"))
            return BotStrategy.efficiencyFallback(seat);
        if (!actions.contains("cut") && actions.stream().noneMatch(GuobiaoHeuristic::claimAction))
            return BotStrategy.efficiencyFallback(seat);
        return new GuobiaoHeuristic(seat).efficientAction(actions);
    }

    private record Light(int negativeDistance, int outs) implements Comparable<Light> {
        public int compareTo(Light other) {
            int grade = Integer.compare(negativeDistance, other.negativeDistance);
            return grade != 0 ? grade : Integer.compare(outs, other.outs);
        }
    }

    private record LightCut(int index, Light score) {}

    private Light lightScore(List<Integer> concealed, int[] table) {
        int[] c = HandShape.counts(concealed);
        int d = distance(c);
        if (d <= 0) {
            Set<Integer> possible = Guobiao.waits(concealed, masks);
            var q = new JsonObject();
            q.add("hand", json(concealed));
            q.add("melds", masks);
            q.addProperty("roundWind", roundWind);
            q.addProperty("seatWind", seatWind);
            q.addProperty("minimum", minimum);
            q.addProperty("singleWait", possible.size() == 1);
            int outs = 0;
            for (int t : possible) {
                int i = HandShape.index(t), live = 4 - c[i] - table[i];
                if (live <= 0) continue;
                if (minimum > 1) {
                    q.addProperty("winning", t);
                    q.addProperty("self", false);
                    if (!Guobiao.score(q).get("legal").getAsBoolean()) {
                        q.addProperty("self", true);
                        if (!Guobiao.score(q).get("legal").getAsBoolean()) continue;
                    }
                }
                outs += live;
            }
            if (outs > 0) return new Light(0, outs);
        }
        int outs = 0;
        long draws = effective(c, d);
        while (draws != 0) {
            int i = Long.numberOfTrailingZeros(draws);
            draws &= draws - 1;
            outs += Math.max(0, 4 - c[i] - table[i]);
        }
        return new Light(d <= 0 ? -1 : -d, outs);
    }

    private LightCut efficientDiscard(List<Integer> h, int[] table, Set<Integer> legal) {
        var kinds = new HashSet<Integer>();
        Light best = null;
        int pick = -1;
        for (int i = 0; i < h.size(); i++) {
            int tile = h.get(i);
            if (!kinds.add(tile) || !legal.isEmpty() && !legal.contains(tile)) continue;
            var next = lightScore(drop(h, tile, 1), table);
            if (best == null
                    || next.compareTo(best) > 0
                    || next.equals(best)
                            && (h.get(pick) != cn.satori.mahjong.Java17Compat.last(h).intValue() && tile == cn.satori.mahjong.Java17Compat.last(h)
                                    || (h.get(pick) == cn.satori.mahjong.Java17Compat.last(h).intValue())
                                                    == (tile == cn.satori.mahjong.Java17Compat.last(h))
                                            && tile < h.get(pick))) {
                best = next;
                pick = i;
            }
        }
        if (pick < 0) throw new IllegalArgumentException("No legal discard");
        return new LightCut(pick, best);
    }

    private JsonObject efficientAction(List<String> allowed) {
        int[] table = new int[34];
        for (int t : ints(view, "visible")) {
            int i = HandShape.index(t);
            if (i >= 0) table[i]++;
        }
        if (allowed.contains("cut")) {
            if (allowed.contains("angang") || allowed.contains("jiagang")) {
                var baseline = lightScore(hand, table);
                for (String type : List.of("angang", "jiagang"))
                    if (allowed.contains(type)) {
                        boolean closed = type.equals("angang");
                        var offered = ints(view.getAsJsonObject("kong_candidates"), type);
                        for (int tile : offered) {
                            if (Collections.frequency(hand, tile) < (closed ? 4 : 1)) continue;
                            var next = new ArrayList<>(melds);
                            if (!closed
                                    && !next.removeIf(
                                            m ->
                                                    m.count() == 3
                                                            && !m.sequence()
                                                            && m.base() == tile)) continue;
                            next.add(new Meld(tile, 4, false, closed));
                            var rest = drop(hand, tile, closed ? 4 : 1);
                            if (new GuobiaoHeuristic(this, rest, next)
                                            .lightScore(rest, table)
                                            .compareTo(baseline)
                                    >= 0) return target(type, tile);
                        }
                    }
            }
            return cut(
                    view,
                    "cut",
                    efficientDiscard(hand, table, new HashSet<>(ints(view, "legal_discards")))
                            .index);
        }
        int claimed = num(view, "offered_tile", 0);
        var best = lightScore(hand, table);
        String action = "pass";
        for (String a : List.of("peng", "gang", "chi_left", "chi_mid", "chi_right"))
            if (allowed.contains(a)) {
                boolean kong = a.equals("gang"), pung = a.equals("peng");
                int start =
                        a.equals("chi_left")
                                ? claimed - 2
                                : a.equals("chi_mid") ? claimed - 1 : claimed;
                var rest = new ArrayList<>(hand);
                boolean valid = true;
                if (kong || pung) {
                    for (int n = 0; n < (kong ? 3 : 2); n++)
                        valid &= rest.remove(Integer.valueOf(claimed));
                } else
                    for (int t = start; t < start + 3; t++)
                        if (t != claimed) valid &= rest.remove(Integer.valueOf(t));
                if (!valid) continue;
                var next = new ArrayList<>(melds);
                next.add(new Meld(start, kong ? 4 : 3, !kong && !pung, false));
                var after = new GuobiaoHeuristic(this, rest, next);
                var quality =
                        kong || rest.isEmpty()
                                ? after.lightScore(rest, table)
                                : after.efficientDiscard(rest, table, Set.of()).score;
                if (quality.compareTo(best) > 0) {
                    best = quality;
                    action = a;
                }
            }
        return action.equals("pass") ? action("pass") : target(action, claimed);
    }

    static JsonObject choose(JsonObject view) {
        var allowed = actions(view);
        if (!view.has("legal_win") || flag(view, "legal_win"))
            for (String a : allowed) if (a.startsWith("hu")) return action(a);
        if (allowed.contains("buhua") || allowed.contains("ready"))
            return BotStrategy.efficiencyFallback(view);
        if (!allowed.contains("cut") && allowed.stream().noneMatch(GuobiaoHeuristic::claimAction))
            return BotStrategy.efficiencyFallback(view);
        var ctx = new GuobiaoHeuristic(view);
        if (allowed.contains("cut")) {
            var plan = ctx.plan(new HashSet<>(ints(view, "legal_discards")), Integer.MAX_VALUE);
            if (plan == null) return BotStrategy.efficiencyFallback(view);
            if (allowed.contains("angang") || allowed.contains("jiagang")) {
                var kong = ctx.kong(plan.discard);
                if (kong != null) return kong;
            }
            int tile = plan.discard.tile, index = ints(view, "hand").indexOf(tile);
            return cut(view, "cut", index);
        }
        int claimed = num(view, "offered_tile", 0);
        String pick = ctx.claim(claimed, allowed);
        return pick.equals("pass") ? action("pass") : target(pick, claimed);
    }

    private static boolean claimAction(String a) {
        return a.equals("gang")
                || a.equals("peng")
                || a.equals("chi_left")
                || a.equals("chi_mid")
                || a.equals("chi_right");
    }

    private static int pairs(int[] c) {
        int pairs = 0;
        for (int n : c) pairs += n / 2;
        return 6 - pairs;
    }

    private int distance(int[] c) {
        Key k = Key.of(c);
        var cached = distances.get(k);
        if (cached != null) return cached;
        int open = melds.size(), best = PlatformShanten.general(c, open);
        if (open == 0 && best >= 0) {
            int terminals = 0, honors = 0;
            boolean head = false;
            for (int i = 0; i < 34; i++)
                if (i >= 27 || i % 9 == 0 || i % 9 == 8) {
                    if (c[i] > 0) {
                        terminals++;
                        if (i >= 27) honors++;
                    }
                    if (c[i] > 1) head = true;
                }
            best = Math.min(best, Math.min(pairs(c), 13 - terminals - (head ? 1 : 0)));
            for (int[] pattern : KNITTED) {
                int covered = 0;
                for (int i : pattern) if (c[i] > 0) covered++;
                best = Math.min(best, 13 - covered - honors);
            }
        }
        if (open <= 1 && best >= 0)
            for (int[] pattern : KNITTED) {
                int missing = 0;
                for (int i : pattern) if (c[i] == 0) missing++;
                if (missing - 1 >= best) continue;
                int[] rest = c.clone();
                for (int i : pattern) if (rest[i] > 0) rest[i]--;
                best = Math.min(best, missing + PlatformShanten.general(rest, 3 + open));
            }
        distances.put(k, best);
        return best;
    }

    private long effective(int[] c, int base) {
        Key key = Key.of(c);
        var old = draws.get(key);
        if (old != null) return old;
        long result = 0;
        for (int i = 0; i < 34; i++) {
            if (c[i] >= 4) continue;
            c[i]++;
            if (distance(c) < base) result |= 1L << i;
            c[i]--;
        }
        draws.put(key, result);
        return result;
    }

    private double live(long mask, int extra) {
        int total = 0;
        while (mask != 0) {
            int i = Long.numberOfTrailingZeros(mask);
            mask &= mask - 1;
            total += Math.max(0, 4 - visible[i] - (i == extra ? 1 : 0));
        }
        return total;
    }

    private double danger(int tile) {
        return dangers.computeIfAbsent(
                tile,
                t -> {
                    int rank = t % 10, s = t / 10, i = HandShape.index(t);
                    double value = 0;
                    for (var other : opponents) {
                        double d;
                        if (other.river.contains(t)) d = .15;
                        else if (s == 4)
                            d =
                                    visible[i] >= 3
                                            ? .25
                                            : visible[i] == 2
                                                    ? .55
                                                    : visible[i] == 1
                                                            ? .95
                                                            : other.honors > 0 ? 2.2 : 1.5;
                        else {
                            d =
                                    rank >= 4 && rank <= 6
                                            ? 1.8
                                            : rank == 3 || rank == 7
                                                    ? 1.45
                                                    : rank == 2 || rank == 8 ? 1.1 : .75;
                            if (rank <= 2 && visible[HandShape.index(10 * s + 3)] >= 4
                                    || rank >= 8 && visible[HandShape.index(10 * s + 7)] >= 4)
                                d *= .45;
                            if (rank >= 4 && other.river.contains(t - 3)
                                    || rank <= 6 && other.river.contains(t + 3)) d *= .72;
                            if (other.flush > 0) d *= other.flush == s ? 2.4 : .35;
                        }
                        value += d * other.threat;
                    }
                    return value;
                });
    }

    private double threat() {
        return opponents.stream().mapToDouble(Opponent::threat).max().orElse(0);
    }

    private static double shed(int t, int[] c) {
        int rank = t % 10, i = HandShape.index(t);
        if (t >= 41) return c[i] >= 2 ? .4 : t >= 45 ? 3 : 3.6;
        double base = rank == 1 || rank == 9 ? 3 : rank == 2 || rank == 8 ? 2 : 0;
        int[] totals = new int[3];
        for (int j = 0; j < 27; j++) totals[j / 9] += c[j];
        for (int s = 0; s < 3; s++)
            if (s != i / 9
                    && totals[s] >= 8
                    && totals[s] > totals[(s + 1) % 3]
                    && totals[s] > totals[(s + 2) % 3]) return base + (c[i] == 1 ? 1.5 : .75);
        return base;
    }

    private static List<Integer> faces(int[] c) {
        var list = new ArrayList<Integer>(14);
        for (int i = 0; i < 34; i++) for (int n = 0; n < c[i]; n++) list.add(HandShape.tile(i));
        return list;
    }

    private Waits waits(int[] c, int draw) {
        var key = Key.of(c);
        var wk = new WaitKey(key, draw);
        var old = values.get(wk);
        if (old != null) return old;
        var tiles = faces(c);
        var possible = waitMemo.computeIfAbsent(key, k -> Guobiao.waits(tiles, masks));
        var req = new JsonObject();
        req.add("hand", json(tiles));
        req.add("melds", masks);
        req.addProperty("seatWind", seatWind);
        req.addProperty("roundWind", roundWind);
        req.addProperty("flowers", flowers);
        req.addProperty("minimum", minimum);
        req.addProperty("singleWait", possible.size() == 1);
        int max = 0, weightedMax = 0, rKinds = 0, selfKinds = 0, ronLive = 0, selfLive = 0;
        double weightFan = 0;
        for (int t : possible) {
            int i = HandShape.index(t),
                    seen = visible[i] + (draw == i ? 1 : 0),
                    live = Math.max(0, 4 - seen);
            if (live == 0) continue;
            req.addProperty("winning", t);
            req.addProperty("lastCopy", seen - c[i] == 3);
            int forwardWall = Math.max(0, wall - (draw >= 0 ? 1 : 0));
            int ron = fan(req, false, forwardWall <= 1), self = fan(req, true, forwardWall == 0);
            max = Math.max(max, Math.max(ron, self));
            if (ron > 0) {
                rKinds++;
                ronLive += live;
                weightFan += live * ron;
                weightedMax = Math.max(weightedMax, ron);
            } else if (self > 0) {
                selfKinds++;
                selfLive += live;
                weightFan += .35 * live * self;
                weightedMax = Math.max(weightedMax, self);
            }
        }
        double u = ronLive + .35 * selfLive,
                w =
                        ronLive > 0
                                ? .65 + .12 * Math.min(8., u) + .012 * Math.min(24, weightedMax)
                                : selfLive > 0
                                        ? .35
                                                * (.7
                                                        + .10 * Math.min(6, selfLive)
                                                        + .01 * Math.min(24, weightedMax))
                                        : 0;
        var result = new Waits(u, u > 0 ? weightFan / u : 0, max, ronLive, selfKinds, rKinds, w);
        values.put(wk, result);
        return result;
    }

    private int fan(JsonObject req, boolean self, boolean last) {
        req.addProperty("self", self);
        req.addProperty("lastTile", last);
        var result = Guobiao.score(req);
        int score = result.get("fan").getAsInt() - flowers;
        return result.get("win").getAsBoolean() && score >= minimum ? score : 0;
    }

    private Discard evaluate(int tile, int[] full, int[] rest, int distance) {
        var waits = distance == 0 ? waits(rest, -1) : EMPTY;
        double u = distance == 0 ? waits.ukeire : live(effective(rest, distance), -1);
        return new Discard(tile, rest, distance, u, waits, shed(tile, full), danger(tile));
    }

    private boolean better(Discard a, Discard b) {
        if (a.winning() != b.winning()) return a.winning() < b.winning();
        if (a.shanten != b.shanten) return a.shanten > b.shanten;
        boolean both = a.winning() == 0;
        int slack = both && (wall < 16 || Math.min(a.ukeire, b.ukeire) <= 2) ? 0 : 1;
        if (Math.abs(a.ukeire - b.ukeire) > slack) return a.ukeire > b.ukeire;
        if (both && Math.abs(a.waits.expected - b.waits.expected) >= 1)
            return a.waits.expected > b.waits.expected;
        if (a.waits.max != b.waits.max) return a.waits.max > b.waits.max;
        if (a.ukeire != b.ukeire) return a.ukeire > b.ukeire;
        if (a.waits.ron != b.waits.ron) return a.waits.ron > b.waits.ron;
        if (both && a.waits.selfOnly != b.waits.selfOnly)
            return a.waits.selfOnly < b.waits.selfOnly;
        if (both && a.waits.ronKinds != b.waits.ronKinds)
            return a.waits.ronKinds > b.waits.ronKinds;
        if (Math.abs(a.danger - b.danger) >= .35) return a.danger < b.danger;
        return a.shed > b.shed;
    }

    private double lookahead(int[] remaining, boolean reshape) {
        Key key = Key.of(remaining);
        if (!reshape) {
            var cached = oneDraw.get(key);
            if (cached != null) return cached;
        }
        int d = distance(remaining);
        if (!reshape && d > 1) return 0;
        long mask = d == 0 && !reshape ? (1L << 34) - 1 : effective(remaining, d);
        double total = 0;
        // Preserve the original hand's insertion order for the early qualifying-weight threshold.
        var cutKinds = new LinkedHashSet<Integer>();
        for (int t : hand) cutKinds.add(HandShape.index(t));
        for (int i = 0; i < 34; i++)
            if ((mask & (1L << i)) != 0) {
                int available = 4 - visible[i];
                if (available <= 0 || remaining[i] >= 4) continue;
                remaining[i]++;
                double best = 0;
                for (int cut : cutKinds) {
                    if (cut == i || remaining[cut] == 0) continue;
                    remaining[cut]--;
                    int after = distance(remaining);
                    if (reshape && after == 0) {
                        best = 24;
                        remaining[cut]++;
                        break;
                    }
                    if (reshape && after == 1)
                        best = Math.max(best, live(effective(remaining, 1), i));
                    if (!reshape && after == 0) best = Math.max(best, waits(remaining, i).weight);
                    remaining[cut]++;
                    if (!reshape && best >= 1.75) break;
                }
                remaining[i]--;
                total += available * best;
            }
        if (!reshape) oneDraw.put(key, total);
        return total;
    }

    private Plan plan(Set<Integer> legal, int limit) {
        var full = HandShape.counts(hand);
        var candidates = new LinkedHashMap<Integer, int[]>();
        var raw = new LinkedHashMap<Integer, Integer>();
        int min = 99;
        for (int t : hand)
            if (!candidates.containsKey(t) && (legal.isEmpty() || legal.contains(t))) {
                int[] rest = full.clone();
                rest[HandShape.index(t)]--;
                int s = distance(rest);
                candidates.put(t, rest);
                raw.put(t, s);
                min = Math.min(min, s);
            }
        if (min > limit || candidates.isEmpty()) return null;
        var scores = new ArrayList<Discard>();
        Discard best = null;
        for (var e : candidates.entrySet()) {
            int t = e.getKey(), s = raw.get(t);
            if (s > Math.max(1, min)) continue;
            var cand = evaluate(t, full, e.getValue(), s);
            scores.add(cand);
            if (best == null || better(cand, best)) best = cand;
        }
        double legalUkeire = -1;
        if (best.winning() == 1) {
            for (var cand : scores)
                if (cand.winning() == 1) {
                    double u = lookahead(cand.remaining, false);
                    if (u > legalUkeire || u == legalUkeire && better(cand, best)) {
                        best = cand;
                        legalUkeire = u;
                    }
                }
            if (legalUkeire <= 0) {
                if (limit < 2) return null;
                double maxThickness = -1;
                Discard reshape = null;
                for (var e : candidates.entrySet())
                    if (raw.get(e.getKey()) == 2) {
                        var cand = evaluate(e.getKey(), full, e.getValue(), 2);
                        double thickness = lookahead(cand.remaining, true);
                        if (thickness > maxThickness
                                || thickness == maxThickness && better(cand, reshape)) {
                            reshape = cand;
                            maxThickness = thickness;
                        }
                    }
                if (reshape != null) best = reshape;
            }
        }
        if (limit == Integer.MAX_VALUE
                && wall < 16
                && threat() >= .78
                && (best.winning() >= 2 || best.winning() == 1 && legalUkeire <= 0)) {
            Discard safe = null;
            for (var e : candidates.entrySet()) {
                int t = e.getKey();
                var cand = evaluate(t, full, e.getValue(), raw.get(t));
                if (safe == null
                        || cand.danger < safe.danger
                        || cand.danger == safe.danger
                                && (cand.shanten < safe.shanten
                                        || cand.shanten == safe.shanten && cand.shed > safe.shed))
                    safe = cand;
            }
            best = safe;
        }
        return best.shanten <= limit
                ? new Plan(best, best.winning() == 1 ? legalUkeire : -1)
                : null;
    }

    private JsonObject kong(Discard baseline) {
        var c = HandShape.counts(hand);
        var candidates = view.getAsJsonObject("kong_candidates");
        for (String kind : List.of("angang", "jiagang")) {
            if (!actions(view).contains(kind)) continue;
            for (int tile : ints(candidates, kind)) {
                boolean closed = kind.equals("angang");
                int idx = HandShape.index(tile), use = closed ? 4 : 1;
                if (idx < 0 || c[idx] < use) continue;
                var next = new ArrayList<>(melds);
                if (!closed
                        && !next.removeIf(m -> m.count() == 3 && !m.sequence() && m.base() == tile))
                    continue;
                next.add(new Meld(tile, 4, false, closed));
                var sub = new GuobiaoHeuristic(this, drop(hand, tile, use), next);
                var remaining = HandShape.counts(sub.hand);
                int d = sub.distance(remaining);
                var w = d == 0 ? sub.waits(remaining, -1) : EMPTY;
                int winning = d == 0 && w.max == 0 ? 1 : d;
                if (winning <= baseline.winning()
                        && (baseline.winning() != 0 || winning != 0 || w.ukeire >= baseline.ukeire)
                        && (baseline.winning() == 0 || d <= baseline.shanten))
                    return target(kind, tile);
            }
        }
        return null;
    }

    private String claim(int tile, List<String> actions) {
        var full = HandShape.counts(hand);
        if (melds.isEmpty() && pairs(full) < PlatformShanten.general(full, 0)) return "pass";
        int d = distance(full);
        boolean fold = wall < 16 && d >= 2 && threat() >= .78;
        Claim best = null;
        for (String a : actions)
            if (claimAction(a)) {
                Claim cand = claimPlan(a, tile, d);
                if (cand == null || fold && cand.shanten > 0) continue;
                if (best == null || better(cand, best)) best = cand;
            }
        return best == null ? "pass" : best.action;
    }

    private Claim claimPlan(String a, int tile, int d) {
        boolean kong = a.equals("gang"), pung = a.equals("peng");
        int start = a.equals("chi_left") ? tile - 2 : a.equals("chi_mid") ? tile - 1 : tile;
        var nextHand = new ArrayList<>(hand);
        if (kong || pung) {
            for (int n = 0; n < (kong ? 3 : 2); n++)
                if (!nextHand.remove(Integer.valueOf(tile))) return null;
        } else
            for (int t = start; t < start + 3; t++)
                if (t != tile && !nextHand.remove(Integer.valueOf(t))) return null;
        var next = new ArrayList<>(melds);
        next.add(new Meld(start, kong ? 4 : 3, !pung && !kong, false));
        var sub = new GuobiaoHeuristic(this, nextHand, next);
        boolean value =
                pung
                        && Collections.frequency(hand, tile) == 2
                        && d > 0
                        && (tile >= 45 || tile == 41 + seatWind || tile == 41 + roundWind);
        boolean closed = melds.stream().allMatch(Meld::concealed);
        int limit = kong || value || closed && d == 1 ? d : d - 1;
        var after = HandShape.counts(nextHand);
        double u, legal = -1;
        int fan = 0, nd;
        if (kong) {
            nd = sub.distance(after);
            if (nd > limit) return null;
            if (nd == 0) {
                var w = sub.waits(after, -1);
                u = w.ukeire;
                fan = w.max;
            } else u = sub.live(sub.effective(after, nd), -1);
        } else {
            var p = sub.plan(Set.of(), limit);
            if (p == null || p.discard.tile == tile) return null;
            after = p.discard.remaining;
            nd = p.discard.shanten;
            u = p.discard.ukeire;
            fan = p.discard.waits.max;
            legal = p.legal;
        }
        boolean advances = kong || value ? nd <= d : nd < d;
        if (!advances && closed && d > 0 && nd == d && !kong) {
            if (legal < 0) legal = sub.lookahead(after, false);
            if (legal > lookahead(HandShape.counts(hand), false)) {
                advances = true;
                u = legal;
            }
        }
        if (!advances) return null;
        if (nd == 0 && fan < minimum) {
            if (legal < 0) legal = sub.lookahead(after, false);
            if (legal <= lookahead(HandShape.counts(hand), false)) return null;
            u = legal;
        }
        if (nd == 1) {
            if (legal < 0) legal = sub.lookahead(after, false);
            if (legal <= 0) return null;
            u = legal;
        }
        var combined = after.clone();
        int blocks = 0;
        for (var m : next) {
            for (int n = 0; n < m.count(); n++)
                combined[HandShape.index(m.base() + (m.sequence() ? n : 0))]++;
            if (!m.sequence()) blocks++;
        }
        for (int n : after) if (n >= 2) blocks++;
        boolean direction = (pung || kong) && (tile >= 45 || blocks >= 5);
        for (int s = 0; s < 3; s++)
            if (tile >= 41 || s == tile / 10 - 1) {
                int outside = 0;
                for (int i = 0; i < 27; i++) if (i / 9 != s) outside += combined[i];
                if (outside <= 2) direction = true;
            }
        return new Claim(a, nd, u, fan, direction);
    }

    private static boolean better(Claim a, Claim b) {
        if (a.shanten != b.shanten) return a.shanten < b.shanten;
        if (Math.abs(a.ukeire - b.ukeire) > 1) return a.ukeire > b.ukeire;
        if (a.fan != b.fan) return a.fan > b.fan;
        if (a.ukeire != b.ukeire) return a.ukeire > b.ukeire;
        return a.fanDirection && !b.fanDirection;
    }
}
