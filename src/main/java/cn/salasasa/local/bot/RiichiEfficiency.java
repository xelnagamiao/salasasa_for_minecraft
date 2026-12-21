package cn.salasasa.local.bot;

import static cn.salasasa.local.bot.BotView.*;
import static cn.salasasa.local.bot.RiichiHeuristic.remove;
import static cn.salasasa.local.bot.RiichiHeuristic.removeFace;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonObject;

import java.util.*;

/** Four-player Salasasa efficiency bot: maximize shanten improvement and live acceptance. */
public final class RiichiEfficiency {
    private final JsonObject view;
    private final RiichiHeuristic shape;
    private final List<Integer> hand;
    private final List<RiichiHeuristic.Meld> melds;
    private final List<String> offered;
    private final boolean closed;

    private RiichiEfficiency(JsonObject view) {
        this.view = view;
        shape = new RiichiHeuristic(view);
        hand = ints(view, "hand");
        offered = actions(view);
        var masks = array(view, "melds");
        melds = RiichiHeuristic.groups(masks);
        closed =
                masks.asList().stream()
                        .allMatch(
                                element -> {
                                    var mask = element.getAsJsonArray();
                                    return mask.size() == 8
                                            && (mask.get(0).getAsInt() == 2
                                                    || mask.get(6).getAsInt() == 2);
                                });
    }

    public static JsonObject choose(JsonObject view) {
        var ai = new RiichiEfficiency(view);
        for (String action :
                List.of("ready", "buhua", "hu_self", "nuki", "hu_first", "hu_second", "hu_third")) {
            if (!ai.offered.contains(action)) continue;
            if (action.startsWith("hu_")
                    && (view.has("legal_win") && !flag(view, "legal_win")
                            || !action.equals("hu_self") && flag(view, "furiten"))) continue;
            return action(action);
        }
        if (ai.offered.contains("cut")) return ai.handPlan();
        if (ai.offered.contains("pass")) return action(ai.claim());
        return action(cn.satori.mahjong.Java17Compat.first(ai.offered));
    }

    private JsonObject handPlan() {
        if (offered.contains("riichi_cut")) {
            double[] best = null;
            int chosen = -1;
            var waits = view.getAsJsonObject("riichi_waits");
            for (int tile : ints(view, "riichi_candidate_cuts")) {
                int index = hand.indexOf(tile);
                if (index < 0) continue;
                var after = shape.efficiency(remove(hand, index), melds.size());
                double[] key = {
                    after.acceptance(),
                    array(waits, Integer.toString(tile)).size(),
                    red(tile) ? 0 : 1
                };
                if (better(key, best)) {
                    best = key;
                    chosen = index;
                }
            }
            if (chosen >= 0) return cut(view, "riichi_cut", chosen);
        }
        var candidates = view.getAsJsonObject("kong_candidates");
        if (offered.contains("angang") || offered.contains("jiagang")) {
            var before = shape.efficiency(hand, melds.size());
            if (offered.contains("angang")) {
                var allowed = new HashSet<>(ints(candidates, "angang"));
                for (int raw : hand)
                    if (allowed.remove(HandShape.normal(raw))) {
                        var after = new ArrayList<>(hand);
                        after.removeIf(t -> HandShape.normal(t) == HandShape.normal(raw));
                        if (after.size() + 4 == hand.size()
                                && compare(shape.efficiency(after, melds.size() + 1), before) >= 0)
                            return target("angang", raw);
                    }
            }
            if (offered.contains("jiagang")) {
                var allowed = ints(candidates, "jiagang");
                for (var meld : melds)
                    if (!meld.sequence() && meld.length() == 3 && allowed.contains(meld.tile())) {
                        var after = new ArrayList<>(hand);
                        if (removeFace(after, meld.tile())
                                && compare(shape.efficiency(after, melds.size()), before) >= 0)
                            return target("jiagang", meld.tile());
                    }
            }
        }
        int seat = num(view, "seat", -1);
        var declarations = array(view, "opponent_riichi");
        if (seat >= 0 && seat < declarations.size() && declarations.get(seat).getAsBoolean())
            return cut(view, "cut", hand.size() - 1);
        Set<Integer> allowed =
                new HashSet<>(view.has("legal_discards") ? ints(view, "legal_discards") : hand);
        return cut(view, "cut", bestCut(hand, melds, closed, allowed, Set.of()));
    }

    private int bestCut(
            List<Integer> tiles,
            List<RiichiHeuristic.Meld> calls,
            boolean closed,
            Set<Integer> allowed,
            Set<Integer> forbidden) {
        double[] best = null;
        int chosen = -1;
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < tiles.size(); i++) {
            int tile = tiles.get(i);
            if (!seen.add(tile)
                    || !allowed.contains(tile)
                    || forbidden.contains(HandShape.normal(tile))) continue;
            var after = remove(tiles, i);
            var rating = shape.efficiency(after, calls.size());
            int shanten = rating.shanten();
            if (!closed && shanten == 0 && !shape.credible(after, calls, 0)) shanten = 1;
            double[] key = {-shanten, rating.acceptance(), red(tile) ? 0 : 1};
            if (better(key, best)) {
                best = key;
                chosen = i;
            }
        }
        return chosen;
    }

    private String claim() {
        int tile = HandShape.normal(num(view, "offered_tile", 0));
        if (HandShape.index(tile) < 0) return "pass";
        var best = shape.efficiency(hand, melds.size());
        String choice = "pass";
        for (String action : List.of("peng", "chi_left", "chi_mid", "chi_right", "gang")) {
            if (!offered.contains(action)) continue;
            int offset = action.equals("chi_left") ? -1 : action.equals("chi_right") ? 1 : 0;
            boolean chi = action.startsWith("chi_"), kong = action.equals("gang");
            int center = tile + offset;
            var after = new ArrayList<>(hand);
            if (chi) {
                if (center >= 40 || center % 10 < 2 || center % 10 > 8) continue;
                boolean found = true;
                for (int t = center - 1; t <= center + 1; t++)
                    if (t != tile && !removeFace(after, t)) found = false;
                if (!found) continue;
            } else if (!removeFace(after, tile)
                    || !removeFace(after, tile)
                    || kong && !removeFace(after, tile)) continue;
            var calls = new ArrayList<>(melds);
            calls.add(new RiichiHeuristic.Meld(center, kong ? 4 : 3, chi));
            if (!kong) {
                Set<Integer> forbidden = new HashSet<>(List.of(tile));
                int swap = tile + 3 * offset;
                if (offset != 0 && swap / 10 == tile / 10 && swap % 10 != 0) forbidden.add(swap);
                int cut = bestCut(after, calls, false, new HashSet<>(after), forbidden);
                if (cut < 0) continue;
                after.remove(cut);
            }
            var score = shape.efficiency(after, calls.size());
            if (compare(score, best) > 0 && shape.credible(after, calls, score.shanten())) {
                choice = action;
                best = score;
            }
        }
        return choice;
    }

    private static int compare(RiichiHeuristic.Efficiency a, RiichiHeuristic.Efficiency b) {
        int order = Integer.compare(b.shanten(), a.shanten());
        return order != 0 ? order : Integer.compare(a.acceptance(), b.acceptance());
    }

    private static boolean red(int tile) {
        return tile == 105 || tile == 205 || tile == 305;
    }
}
