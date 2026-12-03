package cn.salasasa.local.bot;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.*;

/**
 * Four-seat implementation of Salasasa's riichi high-performance bot. All inputs are private to
 * this seat or public.
 */
public final class RiichiHeuristic {
    private final List<Integer> hand, dora;
    private final List<Meld> melds;
    private final List<Opponent> opponents;
    private final Set<String> actions;
    private final Set<Integer> legal;
    private final int[] visible = new int[34], doraCount = new int[34];
    private final int round, seat, capacity;
    private final boolean dealer, declared, furiten, openTanyao, threateningRiichi;
    private final double threat;
    private final JsonObject view;

    record Meld(int tile, int length, boolean sequence) {
        List<Integer> faces() {
            return sequence ? List.of(tile - 1, tile, tile + 1) : Collections.nCopies(length, tile);
        }
    }

    record Opponent(
            Set<Integer> discards,
            List<Meld> melds,
            boolean riichi,
            boolean dealer,
            int flush,
            double threat) {}

    record Efficiency(int shanten, int acceptance) {}

    record Pick(int tile, int index, int shanten, int acceptance, double danger, double attack) {}

    RiichiHeuristic(JsonObject view) {
        this.view = view;
        hand = values(array(view, "hand"));
        melds = groups(array(view, "melds"));
        actions = new LinkedHashSet<>();
        for (var e : array(view, "actions")) actions.add(e.getAsString());
        legal = new LinkedHashSet<>(values(array(view, "legal_discards")));
        if (!view.has("legal_discards")) legal.addAll(hand);
        for (int t :
                values(
                        array(
                                view,
                                view.has("heuristic_visible") ? "heuristic_visible" : "visible"))) {
            int i = HandShape.index(t);
            if (i >= 0) visible[i]++;
        }
        dora =
                values(array(view, "dora_indicators")).stream()
                        .map(RiichiHeuristic::successor)
                        .toList();
        for (int t : dora) doraCount[HandShape.index(t)]++;
        int own = number(view, "seat", 0), dealerSeat = number(view, "dealer_seat", 0);
        round = 41 + number(view, "round_wind", 0);
        seat = 41 + Math.floorMod(own - dealerSeat, 4);
        dealer = own == dealerSeat;
        openTanyao = bool(view, "open_tanyao", true);
        furiten = bool(view, "furiten", false);
        capacity = number(view, "wall_left", 70);
        var declarations = array(view, "opponent_riichi");
        declared = own >= 0 && own < declarations.size() && declarations.get(own).getAsBoolean();
        var rivers = array(view, "opponent_discards");
        var calls = array(view, "opponent_melds");
        opponents = new ArrayList<>();
        for (int i = 0; i < rivers.size(); i++)
            if (i != own) {
                List<Integer> river =
                        values(rivers.get(i).getAsJsonArray()).stream()
                                .map(HandShape::normal)
                                .toList();
                List<Meld> groups =
                        i < calls.size() ? groups(calls.get(i).getAsJsonArray()) : List.of();
                boolean riichi = i < declarations.size() && declarations.get(i).getAsBoolean();
                int flush = flush(groups, river), n = groups.size();
                boolean rivalDealer = i == dealerSeat;
                double pressure;
                if (riichi) pressure = rivalDealer ? 1.15 : 1.0;
                else if (n == 0) pressure = capacity > 24 ? 0 : 0.25;
                else
                    pressure =
                            Math.min(
                                    0.92,
                                    (0.28 * Math.min(3, n) + (capacity < 24 ? 0.15 : 0))
                                            * (flush == 0 ? 1 : 1.35)
                                            * (rivalDealer ? 1.15 : 1));
                opponents.add(
                        new Opponent(
                                Set.copyOf(river), groups, riichi, rivalDealer, flush, pressure));
            }
        threateningRiichi = opponents.stream().anyMatch(Opponent::riichi);
        threat = opponents.stream().mapToDouble(Opponent::threat).max().orElse(0);
    }

    public static JsonObject choose(JsonObject personal) {
        var ai = new RiichiHeuristic(personal);
        if (bool(personal, "legal_win", true))
            for (String a : ai.actions)
                if (a.startsWith("hu_") && (a.equals("hu_self") || !ai.furiten))
                    return command(a, 0);
        if (ai.actions.contains("cut") || ai.actions.contains("riichi_cut"))
            return ai.handDecision();
        if (ai.actions.contains("pass")) return command(ai.claim(), 0);
        return command(ai.actions.iterator().next(), 0);
    }

    static List<Meld> groups(JsonArray masks) {
        List<Meld> result = new ArrayList<>();
        for (var e : masks) {
            var a = e.getAsJsonArray();
            if (a.size() < 6 || a.size() > 8) continue;
            int[] faces = new int[a.size() / 2];
            for (int i = 0; i < faces.length; i++)
                faces[i] = HandShape.normal(a.get(2 * i + 1).getAsInt());
            Arrays.sort(faces);
            boolean seq = faces[0] != faces[1];
            result.add(new Meld(seq ? faces[1] : faces[0], faces.length, seq));
        }
        return result;
    }

    private static List<Integer> values(JsonArray a) {
        return a.asList().stream().map(JsonElement::getAsInt).toList();
    }

    private static JsonArray array(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonArray()
                ? o.getAsJsonArray(k)
                : new JsonArray();
    }

    private static JsonObject object(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonObject()
                ? o.getAsJsonObject(k)
                : new JsonObject();
    }

    private static int number(JsonObject o, String k, int fallback) {
        return o.has(k) ? o.get(k).getAsInt() : fallback;
    }

    private static boolean bool(JsonObject o, String k, boolean fallback) {
        return o.has(k) ? o.get(k).getAsBoolean() : fallback;
    }

    private static JsonObject command(String action, int target) {
        var j = new JsonObject();
        j.addProperty("action_type", action);
        if (target != 0) {
            j.addProperty("targetTile", target);
            j.addProperty("TileId", target);
        }
        return j;
    }

    private JsonObject cut(String action, int index) {
        var j = command(action, hand.get(index));
        j.addProperty("cutIndex", index);
        j.addProperty("cutClass", index == hand.size() - 1 && bool(view, "has_draw_slot", true));
        return j;
    }

    private static int successor(int t) {
        t = HandShape.normal(t);
        return t < 40 ? t % 10 == 9 ? t - 8 : t + 1 : t == 44 ? 41 : t == 47 ? 45 : t + 1;
    }

    private static boolean outside(int t) {
        return t >= 41 || t % 10 == 1 || t % 10 == 9;
    }

    private static boolean red(int t) {
        return t == 105 || t == 205 || t == 305;
    }

    private static int flush(List<Meld> melds, List<Integer> discards) {
        if (melds.size() < 2) return 0;
        Set<Integer> suits = new HashSet<>();
        for (Meld m : melds) if (m.tile < 41) suits.add(m.tile / 10);
        if (suits.size() != 1) return 0;
        int suit = suits.iterator().next();
        return discards.stream().filter(t -> t / 10 == suit).count() <= 2 ? suit : 0;
    }

    private int seen(int t) {
        return visible[HandShape.index(t)];
    }

    private double danger(int raw) {
        int t = HandShape.normal(raw), n = t % 10;
        double total = 0;
        double doraFactor = red(raw) || dora.contains(t) ? 1.38 : 1;
        for (Opponent o : opponents) {
            if (o.threat == 0 || o.discards.contains(t)) continue;
            if (t >= 41) {
                double honor =
                        switch (Math.min(4, seen(t))) {
                            case 4 -> 0.05;
                            case 3 -> 0.22 * doraFactor;
                            case 2 -> 0.55 * doraFactor;
                            case 1 -> 1.05 * doraFactor;
                            default -> 1.65 * doraFactor;
                        };
                total += o.threat * honor;
                continue;
            }
            double risk =
                    switch (n) {
                        case 4, 5, 6 -> 2.2;
                        case 3, 7 -> 1.75;
                        case 2, 8 -> 1.25;
                        default -> 0.85;
                    };
            int suit = t - n;
            if (n <= 2 && seen(suit + 3) >= 4 || n >= 8 && seen(suit + 7) >= 4) risk *= 0.35;
            else if (n == 1 && seen(suit + 2) >= 4 || n == 9 && seen(suit + 8) >= 4) risk *= 0.30;
            boolean low = o.discards.contains(t - 3), high = o.discards.contains(t + 3);
            if (n <= 3 && high || n >= 7 && low) risk *= 0.52;
            else if (n >= 4 && n <= 6) {
                if (low && high) risk *= 0.48;
                else if (low || high) risk *= 0.82;
            }
            if (o.flush != 0) risk *= o.flush == t / 10 ? 2.4 : 0.25;
            total += o.threat * risk * doraFactor;
        }
        return total;
    }

    Efficiency efficiency(List<Integer> rest, int opened) {
        int[] counts = HandShape.counts(rest);
        boolean special = opened == 0 && rest.size() >= 13;
        int shanten = HandShape.shanten(counts, opened, special, special), acceptance = 0;
        if (shanten < 0) return new Efficiency(shanten, 999);
        for (int n = 0; n < 34; n++) {
            int left = 4 - counts[n] - visible[n];
            if (left <= 0 || counts[n] >= 4) continue;
            counts[n]++;
            boolean nextSpecial = opened == 0 && rest.size() + 1 >= 13;
            int next = HandShape.shanten(counts, opened, nextSpecial, nextSpecial);
            counts[n]--;
            if (next < shanten) acceptance += left;
        }
        return new Efficiency(shanten, acceptance);
    }

    static List<Integer> remove(List<Integer> src, int index) {
        List<Integer> remaining = new ArrayList<>(src);
        remaining.remove(index);
        return remaining;
    }

    static boolean removeFace(List<Integer> list, int face) {
        // As with the platform, consume the ordinary five before its red copy.
        for (int i = 0; i < list.size(); i++)
            if (list.get(i) == face) {
                list.remove(i);
                return true;
            }
        for (int i = 0; i < list.size(); i++)
            if (HandShape.normal(list.get(i)) == face) {
                list.remove(i);
                return true;
            }
        return false;
    }

    private int[] counts(List<Integer> tiles, List<Meld> groups) {
        int[] c = new int[50];
        for (int t : tiles) c[HandShape.normal(t)]++;
        for (Meld m : groups) for (int t : m.faces()) c[t]++;
        return c;
    }

    private double han(List<Integer> tiles, List<Meld> groups, boolean assumeRiichi) {
        int[] c = counts(tiles, groups), h = counts(tiles, List.of());
        boolean closed = groups.isEmpty(), anyHonor = false, allSimple = true;
        Set<Integer> suits = new HashSet<>();
        double result = closed && assumeRiichi ? 1.6 : 0;
        for (int t : tiles) if (red(t)) result++;
        for (int t = 11; t <= 47; t++)
            if (c[t] > 0) {
                result += c[t] * doraCount[HandShape.index(t)];
                allSimple &= !outside(t);
                if (t >= 41) anyHonor = true;
                else suits.add(t / 10);
            }
        for (int honor : new int[] {45, 46, 47, round, seat}) if (c[honor] >= 3) result++;
        if ((closed || openTanyao) && allSimple) result++;
        if (suits.size() == 1) result += anyHonor ? (closed ? 3 : 2) : (closed ? 6 : 5);
        int pairs = 0, trips = 0;
        for (int i : h) {
            if (i == 2) pairs++;
            else if (i >= 3) trips++;
        }
        if (groups.stream().noneMatch(Meld::sequence)
                && trips + groups.size() >= 2
                && trips + groups.size() + pairs >= 5) result += 2;
        if (closed && !anyHonor && trips == 0) result += 0.8;
        return result;
    }

    private static double points(double han, boolean dealer) {
        int pts =
                han < 1
                        ? 0
                        : han < 2
                                ? 1300
                                : han < 3
                                        ? 2600
                                        : han < 4 ? 5200 : han < 6 ? 8000 : han < 8 ? 12000 : 16000;
        return pts * (dealer ? 1.5 : 1);
    }

    boolean credible(List<Integer> remaining, List<Meld> calls, int s) {
        int[] h = counts(remaining, List.of());
        Set<Integer> honors = new HashSet<>(List.of(45, 46, 47, round, seat));
        if (calls.stream().anyMatch(m -> !m.sequence && honors.contains(m.tile))) return true;
        if (honors.stream().anyMatch(t -> h[t] >= 3 || (s > 0 && h[t] >= 2))) return true;
        List<Integer> m = calls.stream().flatMap(g -> g.faces().stream()).toList();
        if (openTanyao
                && m.stream().noneMatch(RiichiHeuristic::outside)
                && remaining.stream()
                                .map(HandShape::normal)
                                .filter(RiichiHeuristic::outside)
                                .count()
                        <= (s <= 0 ? 0 : 2)) return true;
        Set<Integer> suits = new HashSet<>();
        for (int t : m) if (t < 40) suits.add(t / 10);
        if (suits.size() <= 1)
            for (int suit : suits.isEmpty() ? List.of(1, 2, 3) : List.copyOf(suits)) {
                long others =
                        remaining.stream()
                                .map(HandShape::normal)
                                .filter(t -> t < 40 && t / 10 != suit)
                                .count();
                if (others <= (s <= 0 ? 0 : 2)) return true;
            }
        return calls.stream().noneMatch(Meld::sequence)
                && calls.size() + Arrays.stream(h).filter(n -> n >= 2).count() >= 4;
    }

    private double offense(List<Integer> remain, int acc, double danger) {
        int[] h = counts(remain, List.of()), suits = new int[5];
        double keep = 0, shape = 0;
        int outside = 0;
        for (int id : remain) {
            int t = HandShape.normal(id);
            keep += (red(id) ? 2.2 : 0) + 2.4 * doraCount[HandShape.index(t)];
            suits[t / 10]++;
            if (outside(t)) outside++;
        }
        for (int t : new int[] {45, 46, 47, round, seat})
            shape += h[t] >= 3 ? 1.6 : h[t] == 2 ? 0.9 : 0;
        if ((melds.isEmpty() || openTanyao) && outside <= 1) shape += 0.8;
        int dominant = Math.max(suits[1], Math.max(suits[2], suits[3]));
        if (dominant >= 9) shape += 2.4;
        else if (dominant + suits[4] >= 10) shape += 1.5;
        return acc
                + 1.35 * keep
                + 0.9 * shape
                - (threateningRiichi ? 8 * danger : threat >= 0.55 ? 2.2 * threat * danger : 0);
    }

    private static double rounded(double n, int decimals) {
        int scale = decimals == 1 ? 10 : decimals == 2 ? 100 : 1000;
        return Math.rint(n * scale) / scale;
    }

    private static boolean beats(double[] next, double[] best) {
        if (best == null) return true;
        int n = Math.min(next.length, best.length);
        for (int i = 0; i < n; i++) if (next[i] != best[i]) return next[i] > best[i];
        return next.length > best.length;
    }

    private JsonObject declare() {
        var waits = object(view, "riichi_waits");
        List<Integer> candidates = values(array(view, "riichi_candidate_cuts"));
        double[] best = null;
        int index = -1, acceptance = 0;
        double riichiHan = 0, silentHan = 0, danger = 0;
        List<Integer> rem = List.of();
        for (int t : candidates) {
            int i = hand.indexOf(t);
            if (i < 0 || !legal.contains(t)) continue;
            var after = remove(hand, i);
            var e = efficiency(after, melds.size());
            double r = han(after, melds, true), d = danger(t);
            double ev =
                    Math.pow(Math.max(1, e.acceptance), 0.75) * points(r, dealer)
                            - (threateningRiichi ? 2600 * d : 0);
            double[] key = {
                rounded(ev, 1), e.acceptance, array(waits, "" + t).size(), red(t) ? 0 : 1
            };
            if (beats(key, best)) {
                best = key;
                index = i;
                rem = after;
                acceptance = e.acceptance;
                riichiHan = r;
                danger = d;
                silentHan = han(after, melds, false);
            }
        }
        if (index < 0
                || threateningRiichi
                        && acceptance <= 3
                        && riichiHan < 3
                        && danger >= 2
                        && actions.contains("cut")) return null;
        boolean yaku =
                credible(rem, melds, 0)
                        || rem.stream().map(HandShape::normal).noneMatch(RiichiHeuristic::outside);
        boolean dama =
                actions.contains("cut")
                        && yaku
                        && !furiten
                        && ((silentHan >= 4.5 && acceptance >= 4)
                                || capacity <= 5 && silentHan >= 2);
        return cut(dama ? "cut" : "riichi_cut", index);
    }

    private JsonObject handDecision() {
        if (hand.isEmpty()) return command("pass", 0);
        JsonObject kongs = object(view, "kong_candidates");
        if (declared) {
            if (actions.contains("angang")
                    && !threateningRiichi
                    && !array(kongs, "angang").isEmpty())
                return command("angang", array(kongs, "angang").get(0).getAsInt());
            return cut("cut", hand.size() - 1);
        }
        if (actions.contains("riichi_cut")) {
            var choice = declare();
            if (choice != null) return choice;
        }
        if (!threateningRiichi
                && threat < 0.75
                && (actions.contains("angang") || actions.contains("jiagang"))) {
            var before = efficiency(hand, melds.size());
            for (String kind : List.of("angang", "jiagang"))
                if (actions.contains(kind))
                    for (int tile : values(array(kongs, kind))) {
                        var remaining = new ArrayList<>(hand);
                        if (kind.equals("angang")) {
                            remaining.removeIf(t -> HandShape.normal(t) == tile);
                            var after = efficiency(remaining, melds.size() + 1);
                            if (after.shanten <= before.shanten
                                    && after.acceptance >= before.acceptance - 2)
                                return command(kind, tile);
                        } else if (before.shanten <= 1
                                && removeFace(remaining, tile)
                                && efficiency(remaining, melds.size()).shanten <= before.shanten)
                            return command(kind, tile);
                    }
        }
        Set<Integer> seenRaw = new HashSet<>();
        List<Pick> picks = new ArrayList<>();
        for (int i = 0; i < hand.size(); i++) {
            int tile = hand.get(i);
            if (!legal.contains(tile) || !seenRaw.add(tile)) continue;
            var after = remove(hand, i);
            var e = efficiency(after, melds.size());
            double risk = danger(tile);
            picks.add(
                    new Pick(
                            tile,
                            i,
                            e.shanten,
                            e.acceptance,
                            risk,
                            offense(after, e.acceptance, risk)));
        }
        if (picks.isEmpty()) return command("pass", 0);
        int shanten = picks.stream().mapToInt(Pick::shanten).min().orElse(99);
        double estimate = han(hand, melds, melds.isEmpty());
        boolean fold =
                threateningRiichi
                        && (shanten >= 2
                                || shanten == 1
                                        && !(estimate >= 4
                                                && picks.stream()
                                                        .anyMatch(
                                                                p ->
                                                                        p.shanten == 1
                                                                                && p.acceptance
                                                                                        >= 14))
                                || shanten == 0
                                        && estimate < 3
                                        && picks.stream()
                                                .filter(p -> p.shanten == 0)
                                                .allMatch(p -> p.danger >= 2));
        fold |= !threateningRiichi && threat >= 0.72 && shanten >= 2 && capacity <= 18;
        double[] best = null;
        int index = -1;
        for (Pick p : picks) {
            if (!fold && p.shanten != shanten) continue;
            double[] key =
                    fold
                            ? new double[] {
                                -rounded(p.danger, 3),
                                -p.shanten,
                                p.acceptance,
                                threateningRiichi && shanten > 0 && red(p.tile) ? -1 : 0
                            }
                            : new double[] {
                                -p.shanten,
                                rounded(p.attack, 2),
                                p.acceptance,
                                -rounded(p.danger, 2),
                                red(p.tile) ? 0 : 1
                            };
            if (beats(key, best)) {
                best = key;
                index = p.index;
            }
        }
        return cut("cut", index);
    }

    private String claim() {
        int t = HandShape.normal(number(view, "offered_tile", 0));
        if (HandShape.index(t) < 0) return "pass";
        var before = efficiency(hand, melds.size());
        if (threateningRiichi && before.shanten >= 2) return "pass";
        double[] best = null;
        String chosen = "pass";
        for (String action : List.of("peng", "chi_left", "chi_mid", "chi_right", "gang")) {
            if (!actions.contains(action)) continue;
            var remaining = new ArrayList<>(hand);
            var calls = new ArrayList<>(melds);
            boolean kong = action.equals("gang"), pung = action.equals("peng");
            int offset = action.equals("chi_left") ? -1 : action.equals("chi_right") ? 1 : 0;
            int middle = t + offset;
            if (kong || pung) {
                if (kong && threateningRiichi) continue;
                if (!removeFace(remaining, t)
                        || !removeFace(remaining, t)
                        || kong && !removeFace(remaining, t)) continue;
                calls.add(new Meld(t, kong ? 4 : 3, false));
            } else {
                if (t >= 41 || middle / 10 != t / 10 || middle % 10 < 2 || middle % 10 > 8)
                    continue;
                boolean valid = true;
                for (int v = middle - 1; v <= middle + 1; v++)
                    if (v != t && !removeFace(remaining, v)) valid = false;
                if (!valid) continue;
                calls.add(new Meld(middle, 3, true));
            }
            double[] rank;
            if (kong) {
                var e = efficiency(remaining, calls.size());
                double value = han(remaining, calls, false);
                if (!credible(remaining, calls, e.shanten)
                        || e.shanten > before.shanten
                        || e.acceptance < before.acceptance
                        || value < 3 && e.shanten != 0) continue;
                rank = new double[] {e.shanten == 0 ? 2 : 1, rounded(10 * value + e.acceptance, 1)};
            } else {
                List<Integer> bestHand = null;
                Efficiency e = new Efficiency(99, -1);
                for (int i = 0; i < remaining.size(); i++) {
                    int cut = HandShape.normal(remaining.get(i));
                    if (cut == t || offset != 0 && cut == t + 3 * offset) continue;
                    var after = remove(remaining, i);
                    var opt = efficiency(after, calls.size());
                    if (opt.shanten < e.shanten
                            || opt.shanten == e.shanten && opt.acceptance > e.acceptance) {
                        e = opt;
                        bestHand = after;
                    }
                }
                if (bestHand == null
                        || !credible(bestHand, calls, e.shanten)
                        || e.shanten >= before.shanten
                        || threateningRiichi && e.shanten > 0) continue;
                double value = han(bestHand, calls, false);
                if (melds.isEmpty()
                        && ((e.shanten == 0 && value < 2 && capacity > 24 && e.acceptance < 5)
                                || (e.shanten == 1 && value < 2.8 && capacity > 24)
                                || (e.shanten >= 2 && value < 3.5))) continue;
                rank =
                        new double[] {
                            -e.shanten, rounded(6 * value + e.acceptance, 1), e.acceptance
                        };
            }
            if (beats(rank, best)) {
                best = rank;
                chosen = action;
            }
        }
        return chosen;
    }
}
