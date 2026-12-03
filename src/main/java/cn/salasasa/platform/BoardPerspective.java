package cn.salasasa.platform;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Resolve the recipient's seat without confusing a full row of hidden tiles with a private hand. */
public final class BoardPerspective {
    private BoardPerspective() {}

    private static int integer(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return -1;
        return value.getAsInt();
    }

    public static int resolve(JsonObject message, int playingUserId, int previousOriginal, int fallback) {
        var info = message.getAsJsonObject("game_info");
        int explicit = integer(info, "view_player_index");
        if (explicit < 0 || explicit > 3) explicit = integer(message, "view_player_index");
        if (explicit >= 0 && explicit < 4) return explicit;
        int previous = -1, privateSeat = -1, visibleRows = 0;
        for (JsonElement element : info.getAsJsonArray("players_info")) {
            if (!element.isJsonObject()) continue;
            var row = element.getAsJsonObject();
            int seat = integer(row, "player_index");
            if (seat < 0 || seat >= 4) continue;
            if (playingUserId > 0 && integer(row, "user_id") == playingUserId) return seat;
            if (previousOriginal >= 0 && previousOriginal == integer(row, "original_player_index")) previous = seat;
            var tiles = row.get("hand_tiles");
            if (tiles != null && tiles.isJsonArray() && tiles.getAsJsonArray().asList().stream()
                    .anyMatch(t -> t.isJsonPrimitive() && t.getAsJsonPrimitive().isNumber() && t.getAsInt() > 0)) {
                privateSeat = seat;
                visibleRows++;
            }
        }
        if (visibleRows == 1) return privateSeat;
        return previous >= 0 ? previous : Math.clamp(fallback, 0, 3);
    }
}
