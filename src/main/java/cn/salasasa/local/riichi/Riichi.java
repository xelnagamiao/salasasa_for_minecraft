package cn.salasasa.local.riichi;

import static cn.salasasa.local.riichi.RiichiHand.*;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** Four-player scoring on OMU tile IDs. The closed hand excludes the winning tile. */
public final class Riichi {
    private Riichi() {}

    public static int doraFromIndicator(int indicator, boolean sanma) {
        return sanma && indicator == 11 ? 19 : nextDora(indicator);
    }

    public static JsonObject score(JsonObject context) {
        JsonObject out = empty();
        try {
            RiichiHand hand = new RiichiHand(context);
            int win = number(context, "winning", 0);
            if (!hand.valid || !isTile(win) || hand.hand.size() != 13 - 3 * hand.melds.size())
                return out;
            if (flag(context, "ippatsu", false) && !hand.declared && hand.option("ippatsu", true))
                return out;
            boolean after = flag(context, "afterKong", false),
                    robbed = flag(context, "robKong", false);
            if (after && !hand.self
                    || robbed && hand.self
                    || (after || robbed) && flag(context, "lastTile", false)) return out;
            List<Integer> complete = new ArrayList<>(hand.hand);
            complete.add(win);
            List<Integer> all = new ArrayList<>(complete);
            all.addAll(hand.meldTiles);
            if (all.stream().anyMatch(t -> !isTile(t))) return out;
            for (int n : HandShape.counts(all)) if (n > 4) return out;
            RiichiYaku.Result result = null;
            // First-turn dealer tsumo has no distinguished draw slot. The platform
            // considers every possible final tile for double-yakuman waits.
            Set<Integer> winners =
                    flag(context, "firstTurn", false)
                                    && hand.self
                                    && hand.seat == 0
                                    && hand.melds.isEmpty()
                                    && hand.option("double_yakuman", false)
                            ? new HashSet<>(complete)
                            : Set.of(win);
            for (int tile : winners) {
                var candidate = new RiichiYaku(hand, complete, tile).evaluate(complete);
                if (candidate != null && candidate.betterThan(result)) result = candidate;
            }
            if (result == null) return out;
            boolean blocked = false;
            if (!hand.self) {
                blocked =
                        flag(context, "furiten", false)
                                || flag(context, "tempFuriten", false)
                                || flag(context, "riichiFuriten", false);
                if (!blocked && context.has("discards")) {
                    List<Integer> waits = waits(hand, hand.hand);
                    blocked = furiten(waits, tiles(context, "discards"), false, false);
                }
                if (flag(context, "robConcealedKong", false))
                    blocked |=
                            !hand.option("kokushi_ankan_ron", false)
                                    || !HandShape.thirteenOrphans(HandShape.counts(complete));
            }
            out.addProperty("win", true);
            out.addProperty("legal", result.legal() && !blocked);
            out.addProperty("fan", result.fan());
            out.addProperty("fu", result.fu());
            out.addProperty("yaku_han", result.yakuHan());
            out.addProperty("standard_ron_score", result.standardRon());
            out.addProperty("score", result.base());
            out.addProperty("no_yaku", result.yakuHan() == 0);
            out.addProperty("yakuman_multiplier", result.units());
            JsonObject components = new JsonObject();
            result.yakuman().forEach(components::addProperty);
            out.add("yakuman_components", components);
            var names = new JsonArray();
            result.names().forEach(names::add);
            out.add("names", names);
            if (result.yakuHan() > 0)
                out.add(
                        "cost",
                        RiichiPoints.cost(
                                result.fan(),
                                result.fu(),
                                result.units(),
                                hand.seat == 0,
                                hand.self,
                                number(context, "honba", 0),
                                number(context, "sticks", 0),
                                hand.config));
            if (context.has("pao_liability"))
                out.add("pao_liability", object(context, "pao_liability").deepCopy());
            if (context.has("daiminkan_pao_liable"))
                out.add("daiminkan_pao_liable", context.get("daiminkan_pao_liable"));
            return out;
        } catch (IllegalArgumentException
                | IllegalStateException
                | UnsupportedOperationException ex) {
            return empty();
        }
    }

    private static JsonObject empty() {
        var out = new JsonObject();
        out.addProperty("win", false);
        out.addProperty("legal", false);
        for (String name :
                List.of(
                        "fan",
                        "fu",
                        "score",
                        "yaku_han",
                        "standard_ron_score",
                        "yakuman_multiplier")) out.addProperty(name, 0);
        out.add("names", new JsonArray());
        out.add("cost", new JsonObject());
        out.add("yakuman_components", new JsonObject());
        return out;
    }

    public static JsonArray payments(
            JsonObject score,
            int winner,
            int discarder,
            int dealer,
            int honba,
            int sticks,
            JsonObject config) {
        return RiichiPoints.payments(score, winner, discarder, dealer, honba, sticks, config);
    }

    public static boolean furiten(
            List<Integer> waits, List<Integer> discards, boolean temporary, boolean declaredPass) {
        return temporary
                || declaredPass
                || discards.stream().anyMatch(t -> waits.contains(HandShape.normal(t)));
    }

    public static JsonArray waits(JsonObject context) {
        RiichiHand hand = new RiichiHand(context);
        return json(waits(hand, hand.hand));
    }

    private static List<Integer> waits(RiichiHand h, List<Integer> concealed) {
        if (!h.valid
                || concealed.size() != 13 - 3 * h.melds.size()
                || concealed.stream().anyMatch(t -> !isTile(t))) return List.of();
        int[] counts = HandShape.counts(concealed);
        List<Integer> values = HandShape.waits(counts, h.melds.size(), false, true);
        if (string(h.context, "sub_rule", "").equals("riichi/sanma"))
            values = values.stream().filter(tile -> tile < 12 || tile > 18).toList();
        if (!h.option("tenpai_owned_tiles", "concealed").equals("all")) return values;
        for (int t : h.meldTiles) counts[HandShape.index(t)]++;
        return values.stream().filter(t -> counts[HandShape.index(t)] < 4).toList();
    }

    /** 14-tile (post-draw) hand. Keys retain a red five separately from a plain five. */
    public static JsonObject candidateWaits(JsonObject context) {
        RiichiHand h = new RiichiHand(context);
        var output = new JsonObject();
        if (h.declared
                || !h.valid
                || !h.closed
                || h.hand.size() != 14 - 3 * h.melds.size()
                || number(context, "liveTiles", 70) < h.option("riichi_min_live_tiles", 4)
                || (h.option("open_tobi", true) && number(context, "points", 25000) < 1000))
            return output;
        var cache = new LinkedHashMap<Integer, List<Integer>>();
        for (int i = 0; i < h.hand.size(); i++) {
            int tile = h.hand.get(i);
            if (!isTile(tile)) return new JsonObject();
            int normal = HandShape.normal(tile);
            if (!cache.containsKey(normal)) {
                var remaining = new ArrayList<>(h.hand);
                remaining.remove(i);
                cache.put(normal, waits(h, remaining));
            }
            List<Integer> waiting = cache.get(normal);
            if (!waiting.isEmpty()) output.add(Integer.toString(tile), json(waiting));
        }
        return output;
    }

    public static JsonArray riichiCandidates(JsonObject context) {
        JsonArray result = new JsonArray();
        for (String key : candidateWaits(context).keySet()) result.add(Integer.parseInt(key));
        return result;
    }

    /**
     * True after a lawful four-of-a-kind draw. Riichi additionally locks waits and, when
     * configured, shapes/yaku.
     */
    public static boolean canAnkan(JsonObject context, int tile) {
        RiichiHand h = new RiichiHand(context);
        int t = HandShape.normal(tile);
        if (!h.valid
                || !isTile(t)
                || h.hand.size() != 14 - 3 * h.melds.size()
                || h.hand.stream().filter(x -> HandShape.normal(x) == t).count() != 4) return false;
        if (!h.declared) return true;
        if (HandShape.normal(cn.satori.mahjong.Java17Compat.last(h.hand)) != t) return false;
        var before = new ArrayList<>(h.hand);
        cn.satori.mahjong.Java17Compat.removeLast(before);
        List<Integer> after = h.hand.stream().filter(x -> HandShape.normal(x) != t).toList();
        JsonObject post = context.deepCopy();
        post.add("hand", json(after));
        JsonArray masks = array(post, "melds").deepCopy();
        JsonArray mask = new JsonArray();
        int seen = 0;
        for (int id : h.hand)
            if (HandShape.normal(id) == t) {
                mask.add(seen == 0 || seen == 3 ? 2 : 0);
                mask.add(id);
                seen++;
            }
        masks.add(mask);
        post.add("melds", masks);
        List<Integer> original = waits(h, before);
        if (original.isEmpty() || !original.equals(waits(new RiichiHand(post), after)))
            return false;
        String mode = h.option("riichi_kan_rule", "wait");
        if (mode.equals("wait")) return true;
        JsonObject earlier = context.deepCopy();
        earlier.add("hand", json(before));
        for (int w : original) {
            var complete = new ArrayList<>(before);
            complete.add(w);
            int[] counts = HandShape.counts(complete);
            var divisions = HandShape.divisions(counts, h.melds.size(), true);
            if (divisions.isEmpty()
                    || (h.melds.isEmpty() && HandShape.sevenPairs(counts, false))
                    || divisions.stream()
                            .anyMatch(
                                    d ->
                                            d.groups().stream()
                                                    .noneMatch(
                                                            g -> g.tile() == t && !g.sequence())))
                return false;
            if (mode.equals("shape_yaku")) {
                // The old game checks yaku only, with tsumo + riichi and no bonuses.
                var a = kanScore(earlier, w);
                var b = kanScore(post, w);
                if (number(a, "fan", 0) > number(b, "fan", 0)) return false;
            }
        }
        return true;
    }

    private static JsonObject kanScore(JsonObject h, int win) {
        JsonObject x = new JsonObject();
        x.add("hand", h.get("hand"));
        x.add("melds", array(h, "melds"));
        x.addProperty("seatWind", number(h, "seatWind", 0));
        x.addProperty("roundWind", number(h, "roundWind", 0));
        x.addProperty("self", true);
        x.addProperty("riichi", true);
        x.addProperty("winning", win);
        var rules = new JsonObject();
        rules.addProperty("red_dora", false);
        rules.addProperty(
                "open_tanyao",
                flag(detail(object(h, "config"), "open_tanyao"), "open_tanyao", true));
        x.add("config", rules);
        return score(x);
    }
}
