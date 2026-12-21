package cn.salasasa.local.sichuan;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Salasasa's standard Sichuan blood battle and SBR 2025 exchange-three scoring. */
public final class Sichuan {
    public static final String EXCHANGE_RULE = "sichuan/xuezhan_exchange";
    public static final String XUELIU_EXCHANGE_RULE = "sichuan/xueliu_exchange";

    private Sichuan() {}

    public static JsonObject score(JsonObject request) {
        var r = new JsonObject();
        r.addProperty("win", false);
        r.addProperty("legal", false);
        r.addProperty("fan", 0);
        r.addProperty("base", 0);
        r.add("names", new JsonArray());
        List<Integer> hand = ints(request.getAsJsonArray("hand"));
        int winning = integer(request, "winning", 0);
        if (!suited(winning)) return r;
        hand.add(winning);
        var melds = tilesOf(request.getAsJsonArray("melds"));
        if (melds == null || melds.size() > 4 || hand.size() != 14 - 3 * melds.size()) return r;
        var all = new ArrayList<>(hand);
        melds.forEach(all::addAll);
        int missing = integer(request, "dingque", 0);
        if (all.stream().anyMatch(t -> !suited(t))) return r;
        int[] physical, concealed;
        try {
            physical = HandShape.counts(all);
            concealed = HandShape.counts(hand);
        } catch (IllegalArgumentException invalid) {
            return r;
        }
        boolean pairs = melds.isEmpty() && HandShape.sevenPairs(concealed, true);
        var normal = HandShape.divisions(concealed, melds.size(), true);
        if (!pairs && normal.isEmpty()) return r;
        r.addProperty("win", true);
        if (all.stream().anyMatch(t -> t / 10 == missing)
                || all.stream().map(t -> t / 10).distinct().count() > 2) {
            r.addProperty("reason", "clear_suit");
            return r;
        }

        List<String> names = new ArrayList<>();
        int fan = 0;
        var kongs = new LinkedHashSet<Integer>();
        for (var meld : melds)
            if (meld.size() == 4) {
                kongs.add(cn.satori.mahjong.Java17Compat.first(meld));
                names.add("杠");
                fan++;
            }
        for (int i = 0; i < 27; i++)
            if (physical[i] == 4 && !kongs.contains(HandShape.tile(i))) {
                names.add("根");
                fan++;
            }
        if (all.stream().allMatch(t -> t / 10 == winning / 10)) {
            names.add("清一色");
            fan += 2;
        }
        var way = new LinkedHashSet<String>();
        if (request.has("way"))
            for (var e : request.getAsJsonArray("way")) way.add(e.getAsString());
        if (flag(request, "kongDraw") || flag(request, "rinshan")) way.add("杠上花");
        if (flag(request, "kongDiscard")) way.add("杠上炮");
        boolean robbed = flag(request, "robKong") || flag(request, "chankan");
        if (robbed) way.add("抢杠");
        if ((flag(request, "lastTile") || flag(request, "last")) && !robbed) way.add("海底");
        if (XUELIU_EXCHANGE_RULE.equals(text(request, "sub_rule", "")))
            return scoreXueliuExchange(request, r, all, physical, pairs, normal, melds.size(), way);
        for (String term : List.of("杠上花", "杠上炮", "抢杠", "海底"))
            if (way.contains(term)) {
                names.add(term);
                fan++;
            }

        // Standard hands and seven pairs may overlap. Seven pairs is evaluated first and wins ties.
        boolean pungs =
                normal.stream()
                        .anyMatch(d -> d.groups().stream().noneMatch(HandShape.Group::sequence));
        if (pairs) {
            names.add("七对");
            fan += 2;
        } else if (pungs) {
            names.add("大对子");
            fan++;
            if (melds.size() == 4) {
                names.add("金钩钓");
                fan++;
            }
        }
        boolean exchange = EXCHANGE_RULE.equals(text(request, "sub_rule", ""));
        if (exchange) {
            if (flag(request, "heaven") || flag(request, "tenhou")) way.add("天和");
            if (flag(request, "earth") || flag(request, "chiihou")) way.add("地和");
            if (flag(request, "self") && !way.contains("天和")) way.add("自摸");
            if (way.contains("自摸")) {
                fan++;
                names.add("自摸");
            }
            if (way.contains("地和")) {
                fan += 4;
                names.add("地和");
            }
            if (way.contains("天和")) {
                fan += 5;
                names.add("天和");
            }
        }
        if (names.isEmpty()) names.add("平和");
        var config = request.getAsJsonObject("config");
        int minimum = integer(request, "minimum", integer(config, "hepai_limit", 0));
        var out = new JsonArray();
        names.forEach(out::add);
        r.addProperty("win", true);
        r.addProperty("legal", fan >= minimum);
        r.addProperty("fan", fan);
        r.addProperty("base", base(fan, exchange));
        r.add("names", out);
        return r;
    }

    private static JsonObject scoreXueliuExchange(JsonObject request, JsonObject result, List<Integer> all,
            int[] physical, boolean pairs, List<HandShape.Division> divisions, int meldCount, java.util.Set<String> way) {
        boolean pure = all.stream().map(tile -> tile / 10).distinct().count() == 1;
        boolean simples = all.stream().noneMatch(tile -> tile % 10 == 1 || tile % 10 == 9);
        boolean closed = true;
        var masks = request.getAsJsonArray("melds");
        if (masks != null) for (var item : masks) {
            if (item.isJsonArray()) {
                for (int i = 0; i < item.getAsJsonArray().size(); i += 2) {
                    int direction = item.getAsJsonArray().get(i).getAsInt();
                    if (direction == 1 || direction == 3) closed = false;
                }
            } else if (item.getAsString().startsWith("g") || item.getAsString().startsWith("k")) closed = false;
        }
        var roots = new ArrayList<String>();
        for (int count : physical) if (count == 4) roots.add("根");
        for (String name : List.of("杠上花", "杠上炮", "抢杠", "海底")) if (way.contains(name)) roots.add(name);
        var names = new ArrayList<String>();
        int value = 0;
        if (!divisions.isEmpty()) {
            boolean pungs = divisions.stream().anyMatch(d -> d.groups().stream().noneMatch(HandShape.Group::sequence));
            if (meldCount == 4 && pungs) { names.add(pure ? "清金钩钓" : "金钩钓"); value = pure ? 16 : 8; }
            else if (pungs) { names.add(pure ? "清碰" : "碰碰胡"); value = pure ? 10 : 4; }
            else { names.add(pure ? "清一色" : "基本胡"); value = pure ? 6 : 2; }
            if (closed) { names.add("门清"); value++; }
        }
        int pairsValue = pure ? 12 : 6;
        if (pairs && pairsValue > value) {
            names.clear();
            names.add(pure ? "清七对" : "七对");
            value = pairsValue;
        }
        if (simples) { names.add("断幺九"); value++; }
        names.addAll(roots);
        int fan = value * (roots.size() + 1);
        int minimum = integer(request, "minimum", integer(request.getAsJsonObject("config"), "hepai_limit", 0));
        var fanNames = new JsonArray();
        names.forEach(fanNames::add);
        result.addProperty("legal", fan >= minimum);
        result.addProperty("fan", fan);
        result.addProperty("base", fan);
        result.add("names", fanNames);
        return result;
    }

    public static int base(int fan, boolean exchange) {
        return 1 << Math.min(exchange ? 5 : 3, Math.max(0, fan));
    }

    public static int exchangeDirection(int redDie) {
        if (redDie < 1 || redDie > 6) throw new IllegalArgumentException("Invalid exchange die");
        return 1 + (redDie - 1) / 2;
    }

    public static boolean validExchange(List<Integer> hand, List<Integer> selected) {
        if (selected.size() != 3) return false;
        var available = new ArrayList<>(hand);
        int suit = cn.satori.mahjong.Java17Compat.first(selected) / 10;
        for (int tile : selected)
            if (!suited(tile) || tile / 10 != suit || !available.remove(Integer.valueOf(tile)))
                return false;
        return true;
    }

    static boolean suited(int tile) {
        return tile >= 11 && tile <= 39 && tile % 10 >= 1 && tile % 10 <= 9;
    }

    static boolean flag(JsonObject obj, String key) {
        return obj != null && obj.has(key) && obj.get(key).getAsBoolean();
    }

    static String text(JsonObject obj, String key, String fallback) {
        return obj != null && obj.has(key) ? obj.get(key).getAsString() : fallback;
    }

    static int integer(JsonObject obj, String key, int fallback) {
        return obj != null && obj.has(key) ? obj.get(key).getAsInt() : fallback;
    }

    static ArrayList<Integer> ints(JsonArray a) {
        var result = new ArrayList<Integer>();
        if (a != null) for (var e : a) result.add(e.getAsInt());
        return result;
    }

    /**
     * Decode OMU masks [orientation,tile,...], simple pong/kong tile arrays and engine g/G/k
     * strings.
     */
    static List<List<Integer>> tilesOf(JsonArray sets) {
        List<List<Integer>> out = new ArrayList<>();
        if (sets == null) return out;
        for (JsonElement raw : sets) {
            var tiles = new ArrayList<Integer>();
            if (raw.isJsonArray()) {
                JsonArray flat = raw.getAsJsonArray();
                int size = flat.size(), start = size == 6 || size == 8 ? 1 : 0;
                for (int i = start; i < size; i += start + 1) tiles.add(flat.get(i).getAsInt());
            } else if (raw.isJsonPrimitive()) {
                String s = raw.getAsString();
                if (s.length() != 3 || "kKgG".indexOf(s.charAt(0)) < 0) return null;
                int t;
                try {
                    t = Integer.parseInt(s.substring(1));
                } catch (NumberFormatException invalid) {
                    return null;
                }
                int n = Character.toLowerCase(s.charAt(0)) == 'g' ? 4 : 3;
                for (int j = 0; j < n; j++) tiles.add(t);
            } else return null;
            if ((tiles.size() != 3 && tiles.size() != 4)
                    || tiles.stream().anyMatch(t -> !suited(t) || !t.equals(cn.satori.mahjong.Java17Compat.first(tiles))))
                return null;
            out.add(tiles);
        }
        return out;
    }
}
