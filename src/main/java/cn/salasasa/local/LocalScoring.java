package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.gb.Guobiao;
import cn.salasasa.local.riichi.Riichi;
import cn.salasasa.local.sichuan.Sichuan;

import com.google.gson.*;

import java.util.*;

final class LocalScoring {
    static JsonObject score(String rule, JsonObject context) {
        return switch (rule) {
            case "GB", "guobiao" -> Guobiao.score(context);
            case "riichi" -> Riichi.score(context);
            case "sichuan" -> Sichuan.score(context);
            default -> throw new IllegalArgumentException("Unknown rule " + rule);
        };
    }

    static JsonObject hints(JsonObject request) {
        List<Integer> hand = ints(request.getAsJsonArray("hand"));
        var result = new JsonObject();
        if (hand.stream().anyMatch(t -> t < 11 || t >= 51 && t <= 58)) return result;
        String rule = str(request, "rule", "GB");
        boolean riichi = rule.equals("riichi"), sichuan = rule.equals("sichuan");
        var config = request.getAsJsonObject("config");
        for (int discard : hand.size() % 3 == 2 ? new TreeSet<>(hand) : Set.of(0)) {
            var rest = new ArrayList<>(hand);
            if (discard != 0) rest.remove(Integer.valueOf(discard));
            var rows = new JsonArray();
            var context = request.deepCopy();
            context.add("hand", obj("v", rest).get("v"));
            for (int suit = 1; suit <= (sichuan ? 3 : 4); suit++)
                for (int n = 1; n <= (suit == 4 ? 7 : 9); n++) {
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
                    if (!flag(ron, "win", false)) continue;
                    var row = obj("tile", tile);
                    if (flag(request, "fan", false)) {
                        context.addProperty("self", true);
                        var tsumo = score(rule, context);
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
}
