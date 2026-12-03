package cn.salasasa.local;

import com.google.gson.*;

import java.util.*;

final class Wire {
    private static final Gson GSON = new Gson();

    private Wire() {}

    static JsonObject obj(Object... kv) {
        JsonObject out = new JsonObject();
        for (int i = 0; i < kv.length; i += 2) out.add((String) kv[i], GSON.toJsonTree(kv[i + 1]));
        return out;
    }

    static int num(JsonObject o, String key, int def) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : def;
    }

    static String str(JsonObject o, String key, String def) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : def;
    }

    static boolean flag(JsonObject o, String key, boolean def) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsBoolean() : def;
    }

    static List<Integer> ints(JsonArray arr) {
        List<Integer> values = new ArrayList<>();
        if (arr != null) for (JsonElement e : arr) values.add(e.getAsInt());
        return values;
    }

    static int normal(int tile) {
        return switch (tile) {
            case 105 -> 15;
            case 205 -> 25;
            case 305 -> 35;
            default -> tile;
        };
    }
}
