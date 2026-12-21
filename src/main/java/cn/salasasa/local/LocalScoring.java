package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.gb.Guobiao;
import cn.salasasa.local.riichi.Riichi;
import cn.salasasa.local.shape.HandShape;
import cn.salasasa.local.sichuan.Sichuan;

import com.google.gson.*;

import java.util.*;

final class LocalScoring {
    static JsonObject score(String rule, JsonObject context) {
        return switch (rule) {
            case "GB", "guobiao" -> Guobiao.score(context);
            case "riichi" -> Riichi.score(context);
            case "sichuan" -> Sichuan.score(context);
            case "qingque" -> QingqueScoring.score(context,
                    scoringMelds(context.getAsJsonArray("melds"), new ArrayList<>()));
            case "classical" -> ClassicalScoring.score(context,
                    scoringMelds(context.getAsJsonArray("melds"), new ArrayList<>()));
            case "zhongyong" -> {
                var exposed = new ArrayList<Integer>();
                yield ZhongyongScoring.score(context, scoringMelds(context.getAsJsonArray("melds"), exposed), exposed);
            }
            case "hongzhong" -> {
                var exposed = new ArrayList<Integer>();
                yield HongzhongScoring.score(context, scoringMelds(context.getAsJsonArray("melds"), exposed), exposed);
            }
            case "shanghai" -> {
                var exposed = new ArrayList<Integer>();
                yield ShanghaiScoring.score(context, scoringMelds(context.getAsJsonArray("melds"), exposed), exposed);
            }
            case "nanchang" -> {
                var exposed = new ArrayList<Integer>();
                yield NanchangScoring.score(context, scoringMelds(context.getAsJsonArray("melds"), exposed, true), exposed);
            }
            case "beijing" -> {
                var exposed = new ArrayList<Integer>();
                yield BeijingScoring.score(context, scoringMelds(context.getAsJsonArray("melds"), exposed), exposed);
            }
            case "wuhan" -> WuhanScoring.score(context, scoringMelds(context.getAsJsonArray("melds"), new ArrayList<>()));
            default -> throw new IllegalArgumentException("Unknown rule " + rule);
        };
    }

    static JsonObject hints(JsonObject request) {
        List<Integer> hand = ints(request.getAsJsonArray("hand"));
        var result = new JsonObject();
        if (hand.stream().anyMatch(t -> t < 11 || t >= 51 && t <= 58)) return result;
        String rule = str(request, "rule", "GB");
        if (rule.equals("hongque")) return HongqueHints.waits(request, hand);
        if (rule.equals("qingque"))
            return qingqueWaits(hand, request.getAsJsonArray("melds"), request);
        boolean riichi = rule.equals("riichi"), sichuan = rule.equals("sichuan");
        boolean sanma = riichi && str(request, "sub_rule", "").equals("riichi/sanma");
        var config = request.getAsJsonObject("config");
        for (int discard : hand.size() % 3 == 2 ? new TreeSet<>(hand) : Set.of(0)) {
            var rest = new ArrayList<>(hand);
            if (discard != 0) rest.remove(Integer.valueOf(discard));
            var rows = new JsonArray();
            var context = request.deepCopy();
            context.add("hand", obj("v", rest).get("v"));
            if (rule.equals("shanghai")) context.addProperty("preview", true);
            for (int suit = 1; suit <= (sichuan ? 3 : 4); suit++)
                for (int n = 1; n <= (suit == 4 ? 7 : 9); n++) {
                    if (sanma && suit == 1 && n > 1 && n < 9) continue;
                    int tile = suit * 10 + n;
                    long owned = rest.stream().filter(t -> normal(t) == tile).count();
                    if (riichi
                            && config != null
                            && str(config, "tenpai_owned_tiles", "concealed").equals("all"))
                        for (var mask : request.getAsJsonArray("melds")) {
                            var m = mask.getAsJsonArray();
                            for (int i = 1; i < m.size(); i += 2)
                                if (normal(m.get(i).getAsInt()) == tile) owned++;
                        }
                    if (owned >= 4) continue;
                    context.addProperty("winning", tile);
                    context.addProperty("self", false);
                    var ron = score(rule, context);
                    context.addProperty("self", true);
                    var tsumo = score(rule, context);
                    if (!flag(ron, "win", false) && !flag(tsumo, "win", false)) continue;
                    var row = obj("tile", tile);
                    if (flag(request, "fan", false)) {
                        int a = flag(ron, "legal", false) ? num(ron, "fan", 0) : 0,
                                b = flag(tsumo, "legal", false) ? num(tsumo, "fan", 0) : 0;
                        row.addProperty("ron", a);
                        row.addProperty("tsumo", b);
                        boolean canRon = flag(ron, "legal", false),
                                canTsumo = flag(tsumo, "legal", false);
                        if (!canRon && !canTsumo)
                            row.addProperty(
                                    "reason",
                                    sichuan
                                                    && (suit == num(request, "dingque", 0)
                                                            || rest.stream()
                                                                    .anyMatch(
                                                                            t ->
                                                                                    t / 10
                                                                                            == num(
                                                                                                    request,
                                                                                                    "dingque",
                                                                                                    0)))
                                            ? "clear_suit"
                                            : config != null && flag(config, "jinluo_mode", false)
                                                    ? "jinluo"
                                                    : riichi
                                                                    && num(ron, "yaku_han", 0) == 0
                                                                    && num(tsumo, "yaku_han", 0)
                                                                            == 0
                                                            ? "no_yaku"
                                                            : "below_minimum");
                        else if (canRon != canTsumo)
                            row.addProperty("only", canRon ? "ron" : "tsumo");
                    }
                    rows.add(row);
                }
            result.add(Integer.toString(discard), rows);
        }
        return result;
    }

    static List<ScoringMeld> scoringMelds(JsonArray melds, List<Integer> declaredTiles) {
        return scoringMelds(melds, declaredTiles, false);
    }

    static List<ScoringMeld> scoringMelds(JsonArray melds, List<Integer> declaredTiles, boolean honorChows) {
        var declared = new ArrayList<ScoringMeld>();
        if (melds != null) for (var entry : melds) {
            if (!entry.isJsonArray()) return null;
            var mask = entry.getAsJsonArray();
            if (mask.size() != 6 && mask.size() != 8) return null;
            var tiles = new ArrayList<Integer>();
            boolean concealed = false;
            for (int i = 0; i < mask.size(); i += 2) {
                concealed |= mask.get(i).getAsInt() == 2;
                int tile = mask.get(i + 1).getAsInt();
                if (HandShape.index(tile) < 0) return null;
                tiles.add(tile);
            }
            tiles.sort(null);
            int first = cn.satori.mahjong.Java17Compat.first(tiles), last = cn.satori.mahjong.Java17Compat.last(tiles);
            if (first == last) {
                var kind = tiles.size() == 4 ? ScoringMeld.Kind.KONG : ScoringMeld.Kind.TRIPLET;
                declared.add(new ScoringMeld(first, kind, concealed));
            } else if (tiles.size() == 3 && last < 40 && first / 10 == last / 10
                    && tiles.get(1) == first + 1 && last == first + 2) {
                declared.add(new ScoringMeld(first + 1, ScoringMeld.Kind.SEQUENCE, false));
            } else if (honorChows && WildcardShapes.isHonorChow(tiles)) {
                declared.add(new ScoringMeld(tiles.get(1), ScoringMeld.Kind.SEQUENCE, false, List.copyOf(tiles)));
            } else return null;
            declaredTiles.addAll(tiles);
        }
        return declared;
    }

    /** Qingque allows a four-of-a-kind to count as two of the seven pairs. */
    static JsonObject qingqueWaits(List<Integer> hand, JsonArray melds, JsonObject request) {
        var result = new JsonObject();
        var declaredTiles = new ArrayList<Integer>();
        var declared = scoringMelds(melds, declaredTiles);
        if (declared == null) return result;
        boolean showFan = flag(request, "fan", false);
        int wind = 41 + Math.clamp(num(request, "seatWind", 0), 0, 3);
        int flowers = num(request, "flowers", 0);
        for (int discard : hand.size() % 3 == 2 ? new TreeSet<>(hand) : Set.of(0)) {
            var rest = new ArrayList<>(hand);
            if (discard != 0) rest.remove(Integer.valueOf(discard));
            var owned = new ArrayList<>(rest);
            owned.addAll(declaredTiles);
            var rows = new JsonArray();
            try {
                var counts = HandShape.counts(owned);
                for (int tile : HandShape.waits(HandShape.counts(rest), declared.size(), true, true)) {
                    if (counts[HandShape.index(tile)] >= 4) continue;
                    var row = obj("tile", tile);
                    if (showFan) {
                        double ron = QingqueScoring.fan(rest, declared, tile, wind, false);
                        if (ron - flowers >= 1) row.addProperty("qingqueFan", ron);
                        else {
                            double tsumo = QingqueScoring.fan(rest, declared, tile, wind, true);
                            if (tsumo - flowers >= 1) {
                                row.addProperty("qingqueFan", tsumo);
                                row.addProperty("only", "tsumo");
                            } else row.addProperty("reason", "qingque_no_fan");
                        }
                    }
                    rows.add(row);
                }
            } catch (IllegalArgumentException invalidTiles) {
                continue;
            }
            result.add(Integer.toString(discard), rows);
        }
        return result;
    }
}
