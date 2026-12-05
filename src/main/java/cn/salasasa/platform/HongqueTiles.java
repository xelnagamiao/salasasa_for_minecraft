package cn.salasasa.platform;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import java.util.List;
import java.util.Locale;

/** Unity's stable tile IDs for the 14 colours and the optional colourless suit. */
public final class HongqueTiles {
    private static final List<String> COLOURS = List.of(
            "AX", "AY", "BX", "BY", "CX", "CY", "DX", "DY", "EX", "EY", "FX", "FY", "GX", "GY", "HX");

    private HongqueTiles() {}

    public static int id(String code) {
        if (code == null || code.length() != 3) return 0;
        int suit = COLOURS.indexOf(code.substring(0, 2).toUpperCase(Locale.ROOT));
        int value = code.charAt(2) - '0';
        return suit >= 0 && value >= 1 && value <= 9 ? 1000 + suit * 10 + value : 0;
    }

    public static String code(int id) {
        int value = id - 1000;
        int suit = value / 10;
        int rank = value % 10;
        return suit >= 0 && suit < COLOURS.size() && rank >= 1 && rank <= 9 ? COLOURS.get(suit) + rank : null;
    }

    public static int id(JsonElement value) {
        return value != null && value.isJsonPrimitive() ? id(value.getAsString()) : 0;
    }

    public static JsonArray ids(JsonArray values) {
        var result = new JsonArray();
        if (values != null) for (var value : values) result.add(id(value));
        return result;
    }

    public static String texture(int id) {
        String code = code(id);
        return code == null ? null : "textures/tiles/hongque/" + code.toLowerCase(Locale.ROOT) + ".png";
    }
}
