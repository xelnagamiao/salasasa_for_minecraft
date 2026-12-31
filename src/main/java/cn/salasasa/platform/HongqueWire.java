package cn.salasasa.platform;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/** Translates the platform's authorized Hongque snapshot and outgoing actions. */
public final class HongqueWire {
    private HongqueWire() {}

    public static JsonObject snapshot(String id, JsonObject state) {
        int you = integer(state, "you", -1);
        var game = new JsonObject();
        game.addProperty("gamestate_id", id);
        game.addProperty("room_rule", "hongque");
        copy(state, game, "sub_rule", "sub_rule");
        copy(state, game, "round", "current_round");
        copy(state, game, "current_player", "current_player_index");
        copy(state, game, "dealer", "dealer_index");
        copy(state, game, "max_round", "max_round");
        copy(state, game, "room_type", "room_type");
        copy(state, game, "action_tick", "action_tick");
        copy(state, game, "wall_count", "tile_count");
        copy(state, game, "step_time", "step_time");
        copy(state, game, "pointer_tips", "pointer_tips");
        copy(state, game, "tips", "tips");
        copy(state, game, "count_tips", "count_tips");
        copy(state, game, "match_queue_type", "match_queue_type");
        game.addProperty("view_player_index", you);
        game.addProperty("use_flowers", false);
        var pending = object(state, "pending_draw");
        if (pending == null && state.has("sync_mode") && "round_start".equals(state.get("sync_mode").getAsString())) {
            pending = rows(state, "events").filter(event -> event.has("type") && event.get("type").getAsString().equals("draw"))
                    .reduce((first, last) -> last).orElse(null);
        }
        int drawnBy = pending == null ? -1 : integer(pending, "player", -1);
        int replacements = rows(state, "players").mapToInt(player -> integer(player, "supplements", 0)).sum();
        game.addProperty("replacement_draws", replacements);
        var players = new JsonArray();
        rows(state, "players").forEach(player -> {
            int index = integer(player, "index", -1);
            if (index < 0 || index > 3) return;
            var row = new JsonObject();
            row.addProperty("player_index", index);
            row.addProperty("original_player_index", index);
            row.addProperty("has_draw_slot", index == drawnBy);
            copy(player, row, "username", "username");
            copy(player, row, "user_id", "user_id");
            copy(player, row, "local_bot_kind", "local_bot_kind");
            copy(player, row, "score", "score");
            copy(player, row, "score_history", "score_history");
            copy(player, row, "round_number_history", "round_number_history");
            copy(player, row, "hand_count", "hand_tiles_count");
            var tags = new JsonArray();
            if (player.has("online") && !player.get("online").getAsBoolean()) tags.add("offline");
            row.add("tag_list", tags);
            if (player.has("local_hand_tiles")) copy(player, row, "local_hand_tiles", "hand_tiles");
            else if (you == index) row.add("hand_tiles", HongqueTiles.ids(array(state, "hand")));
            copy(player, row, "local_hand_layout", "local_hand_layout");
            row.add("discard_tiles", HongqueTiles.ids(array(player, "discards")));
            row.add("combination_mask", masks(player));
            players.add(row);
        });
        game.add("players_info", players);
        return game;
    }

    public static JsonArray masks(JsonObject owner) {
        var groups = new JsonArray();
        rows(owner, "melds").forEach(meld -> groups.add(mask(meld, "claimed_tile")));
        return groups;
    }

    public static JsonArray mask(JsonObject group, String claimKey) {
        int claimed = HongqueTiles.id(group.get(claimKey));
        var result = new JsonArray();
        var tiles = HongqueTiles.ids(array(group, "tiles"));
        for (var tile : tiles) {
            boolean source = claimed > 0 && claimed == tile.getAsInt();
            result.add(source ? 1 : 0);
            result.add(tile);
            if (source) claimed = 0;
        }
        return result;
    }

    /** Manual choices carry their own ID. A shortcut must never pick one of several scoring options. */
    public static String uniqueWinId(JsonArray candidates) {
        String id = null;
        for (var value : candidates) {
            if (!value.isJsonObject()) return null;
            var row = value.getAsJsonObject();
            if (!row.has("kind") || !row.get("kind").isJsonPrimitive()) return null;
            if (!"win".equals(row.get("kind").getAsString())) continue;
            if (id != null || !row.has("id") || !row.get("id").isJsonPrimitive()) return null;
            id = row.get("id").getAsString();
            if (id.isEmpty()) return null;
        }
        return id;
    }

    public static JsonObject action(String id, int tick, String action, String tile, String candidate, String settlement) {
        JsonObject j = SalasasaProtocol.message("gamestate/hongque/action");
        j.addProperty("gamestate_id", id);
        j.addProperty("action_tick", tick);
        j.addProperty("action", action);
        if (tile != null) j.addProperty("tile", tile);
        if (candidate != null) j.addProperty("candidate_id", candidate);
        if (settlement != null && !settlement.isEmpty()) j.addProperty("settlement_id", settlement);
        return j;
    }

    public static JsonObject object(JsonObject j, String key) {
        return j.has(key) && j.get(key).isJsonObject() ? j.getAsJsonObject(key) : null;
    }

    public static JsonArray array(JsonObject j, String key) {
        return j.has(key) && j.get(key).isJsonArray() ? j.getAsJsonArray(key) : new JsonArray();
    }

    public static Stream<JsonObject> rows(JsonObject j, String key) {
        return StreamSupport.stream(array(j, key).spliterator(), false)
                .filter(value -> value.isJsonObject()).map(value -> value.getAsJsonObject());
    }

    private static int integer(JsonObject j, String key, int fallback) {
        return j.has(key) && j.get(key).isJsonPrimitive() ? j.get(key).getAsInt() : fallback;
    }

    private static void copy(JsonObject source, JsonObject target, String from, String to) {
        var value = source.get(from);
        if (value != null && !value.isJsonNull()) target.add(to, value.deepCopy());
    }
}
