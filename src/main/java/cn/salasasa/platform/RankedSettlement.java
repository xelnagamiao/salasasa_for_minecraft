package cn.salasasa.platform;

import com.google.gson.JsonObject;
import java.util.Locale;

/** Formats the platform's saved rating delta using the same fields as Unity. */
public final class RankedSettlement {
    private RankedSettlement() {}

    public static String ratingText(JsonObject player, boolean ranked) {
        String status = value(player, "rating_status");
        String system = value(player, "rating_system");
        boolean elo = system.equals("elo")
                || value(player, "rating_rule").equals("qingque") && !value(player, "rating_completed_hands").isEmpty();
        if (!ranked && system.isEmpty() && status.isEmpty()) return "";
        String unit = elo ? " Elo" : " PT";
        if (status.equals("missing")) return "–" + unit;
        String key = elo ? "elo_delta" : "rating_pt";
        var delta = player.get(key);
        if (!elo && (delta == null || delta.isJsonNull())) delta = player.get("pt");
        if (delta == null || !delta.isJsonPrimitive() || !delta.getAsJsonPrimitive().isNumber()) return "–" + unit;
        double amount = delta.getAsDouble();
        if (!Double.isFinite(amount)) return "–" + unit;
        return (elo && amount == 0 ? "0.00" : String.format(Locale.ROOT, "%+.2f", amount)) + unit;
    }

    private static String value(JsonObject row, String key) {
        var field = row.get(key);
        return field != null && field.isJsonPrimitive() ? field.getAsString() : "";
    }
}
