package cn.salasasa.local.bot;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** Input/output conversion shared by the platform strategy ports. */
final class BotView {
    private BotView() {}

    static int num(JsonObject o, String key, int fallback) {
        return o != null && o.has(key) && !o.get(key).isJsonNull()
                ? o.get(key).getAsInt()
                : fallback;
    }

    static boolean flag(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
    }

    static String text(JsonObject o, String key, String fallback) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : fallback;
    }

    static JsonArray array(JsonObject o, String key) {
        return o != null && o.has(key) && o.get(key).isJsonArray()
                ? o.getAsJsonArray(key)
                : new JsonArray();
    }

    static List<Integer> ints(JsonObject o, String key) {
        return array(o, key).asList().stream().map(JsonElement::getAsInt).toList();
    }

    static List<String> actions(JsonObject o) {
        return array(o, "actions").asList().stream().map(JsonElement::getAsString).toList();
    }

    static JsonArray json(List<Integer> tiles) {
        var a = new JsonArray();
        tiles.forEach(a::add);
        return a;
    }

    static JsonObject action(String name) {
        var r = new JsonObject();
        r.addProperty("action_type", name);
        return r;
    }

    static JsonObject target(String action, int tile) {
        var r = action(action);
        r.addProperty("TileId", tile);
        return r;
    }

    static JsonObject cut(JsonObject state, String action, int i) {
        var hand = ints(state, "hand");
        var r = target(action, hand.get(i));
        r.addProperty("cutIndex", i);
        r.addProperty("cutClass", i == hand.size() - 1 && flag(state, "has_draw_slot"));
        return r;
    }

    record Meld(int base, int count, boolean sequence, boolean concealed) {
        static Meld from(JsonArray mask) {
            int n = mask.size() / 2, tile = HandShape.normal(mask.get(1).getAsInt()), first = tile;
            boolean sequence = false, hidden = true;
            for (int i = 0; i < mask.size(); i += 2) {
                int t = HandShape.normal(mask.get(i + 1).getAsInt());
                first = Math.min(t, first);
                sequence |= t != tile;
                hidden &= mask.get(i).getAsInt() == 2;
            }
            return new Meld(first, n, sequence, hidden);
        }

        JsonArray mask() {
            var a = new JsonArray();
            for (int i = 0; i < count; i++) {
                a.add(concealed ? 2 : 1);
                a.add(sequence ? base + i : base);
            }
            return a;
        }
    }

    static List<Meld> melds(JsonObject o) {
        return array(o, "melds").asList().stream().map(e -> Meld.from(e.getAsJsonArray())).toList();
    }

    static JsonArray masks(List<Meld> melds) {
        var a = new JsonArray();
        for (var m : melds) a.add(m.mask());
        return a;
    }

    static List<Integer> drop(List<Integer> tiles, int target, int n) {
        var after = new ArrayList<>(tiles);
        for (int i = 0; i < n; i++)
            if (!after.remove(Integer.valueOf(target)))
                throw new IllegalArgumentException("Missing call tile " + target);
        return after;
    }

    static double rounded(double value, int digits) {
        double scale = digits == 2 ? 100 : 1000;
        return Math.rint(value * scale) / scale;
    }

    static boolean better(double[] a, double[] b) {
        if (b == null) return true;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return a[i] > b[i];
        return false;
    }
}
