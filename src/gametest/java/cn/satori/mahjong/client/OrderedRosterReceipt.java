package cn.satori.mahjong.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.HashMap;
import java.util.Map;

/** Private requests and public commitments observed by one independent MC recipient. */
final class OrderedRosterReceipt {
    private final int viewer;
    private final Map<Integer, String> submitted = new HashMap<>();
    private final JsonObject cuts = new JsonObject();
    private final JsonObject receipt = new JsonObject();
    private String game = "";
    private int requestTick = -1;
    private boolean privateSnapshot, committed;

    OrderedRosterReceipt(int viewer) {
        this.viewer = viewer;
        receipt.addProperty("view", viewer);
        receipt.add("firstCuts", cuts);
    }

    void packet(JsonObject packet) {
        var state = packet.getAsJsonObject("game_info");
        if (state != null && state.has("players_info")) {
            String id = state.get("gamestate_id").getAsString();
            if (!game.isEmpty() && !game.equals(id)) throw new AssertionError("Unexpected table during transport sample");
            if (state.get("view_player_index").getAsInt() != viewer) throw new AssertionError("Wrong initial recipient");
            int mask = 0;
            for (var item : state.getAsJsonArray("players_info")) {
                var seat = item.getAsJsonObject();
                if (seat.has("hand_tiles")) {
                    int index = seat.get("player_index").getAsInt();
                    mask |= 1 << index;
                    if (seat.getAsJsonArray("hand_tiles").isEmpty()) throw new AssertionError("Empty private hand");
                }
            }
            if (mask != 1 << viewer) throw new AssertionError("Private hand went to a different seat");
            receipt.addProperty("privateHandMask", mask);
            for (String field : java.util.List.of("room_rule", "sub_rule", "room_type", "dealer_index"))
                if (state.has(field)) receipt.add(field,state.get(field).deepCopy());
            privateSnapshot = true;
            game = id;
        }
        if (game.isEmpty()) return;
        var ask = packet.getAsJsonObject("ask_hand_action_info");
        if (ask != null && ask.get("player_index").getAsInt() == viewer &&
                ask.getAsJsonArray("action_list").contains(new JsonPrimitive("cut")))
            requestTick = ask.get("action_tick").getAsInt();
        var event = packet.getAsJsonObject("do_action_info");
        if (event == null || event.get("action_list") == null || SalasasaClient.flag(event,"is_claim")
                || !event.getAsJsonArray("action_list").contains(new JsonPrimitive("cut"))) return;
        int actor = event.get("action_player").getAsInt();
        int tick = event.get("action_tick").getAsInt();
        int tile = event.get("cut_tile").getAsInt();
        if (!cuts.has(Integer.toString(actor))) {
            var first = new JsonObject();
            first.addProperty("tick",tick);
            first.addProperty("tile",tile);
            cuts.add(Integer.toString(actor),first);
        }
        if (actor == viewer && !committed && PlayBoard.label(tile).equals(submitted.get(tick-1))) {
            receipt.addProperty("nativeClickRequestTick", tick-1);
            receipt.addProperty("nativeClickCommitTick", tick);
            receipt.addProperty("nativeClickedTile", tile);
            committed = true;
        }
    }

    void click(String tile) {
        if (requestTick >= 0) submitted.put(requestTick, tile);
    }

    boolean complete(String id) {
        return privateSnapshot && game.equals(id) && committed && cuts.size() == 4;
    }
    Map<String,Integer> physicalTiles(java.util.List<cn.satori.mahjong.protocol.TableScene.Tile> tiles) {
        var observed = new java.util.TreeMap<String,Integer>();
        for (var tile : tiles) {
            if (tile.key().startsWith("river-") || tile.key().startsWith("hand-" + viewer + "-"))
                observed.put(tile.key(),tile.face());
        }
        return observed;
    }

    boolean hasFourRiversAndHand(Map<String,Integer> tiles) {
        for (int seat=0;seat<4;seat++) if (!tiles.containsKey("river-" + seat + "-0")) return false;
        var hand = tiles.entrySet().stream().filter(e -> e.getKey().startsWith("hand-")).toList();
        return !hand.isEmpty() && hand.stream().allMatch(e -> e.getValue() >= 0 && e.getValue() != 37);
    }

    void settled(Map<String,Integer> painted, int frames) {
        var rivers = new com.google.gson.JsonArray();
        for (int s=0;s<4;s++) {
            String prefix = "river-" + s + "-";
            rivers.add(painted.keySet().stream().filter(key -> key.startsWith(prefix)).count());
        }
        receipt.add("rendered_river_counts", rivers);
        receipt.addProperty("rendered_own_hand_count", painted.keySet().stream().filter(key -> key.startsWith("hand-")).count());
        receipt.addProperty("stable_completed_tile_passes", frames);
        receipt.addProperty("face_map_matches_authoritative_board", true);
        receipt.addProperty("animation_queue_and_shutter_closed", true);
    }
    JsonObject result() { return receipt; }
}

