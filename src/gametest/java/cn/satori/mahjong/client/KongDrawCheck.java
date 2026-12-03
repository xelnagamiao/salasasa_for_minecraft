package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene.Tile;
import cn.satori.mahjong.protocol.TableLayout;
import com.google.gson.JsonObject;
import java.util.List;

/** Check the exact scene sampled by the table renderer when replaying a known wall. */
final class KongDrawCheck {
    private static Tile drawn(List<Tile> tiles, JsonObject sample) {
        int actor = sample.getAsJsonObject("action").getAsJsonObject("do_action_info").get("action_player").getAsInt();
        return tiles.stream().filter(t -> t.key().equals("hand-" + actor + "-drawn")).findFirst().orElseThrow();
    }

    static void origin(PlayBoard board, JsonObject sample) {
        Tile source = TableLayout.wall(sample.get("wallDrawSlot").getAsInt(), 0);
        Tile start = drawn(board.scene().sample(0), sample);
        if (start.x() != source.x() || start.y() != source.y() || start.z() != source.z())
            throw new AssertionError("Replacement did not start at " + source.key());
    }

    static void settled(PlayBoard board, JsonObject sample) {
        List<Tile> tiles = board.scene().sample(Long.MAX_VALUE);
        var expected = sample.getAsJsonArray("wallRemaining").asList().stream()
                .map(e -> "wall-" + e.getAsInt()).sorted().toList();
        var actual = tiles.stream().map(Tile::key).filter(k -> k.startsWith("wall-")).sorted().toList();
        var action = sample.getAsJsonObject("action").getAsJsonObject("do_action_info");
        int face = PlayBoard.face(action.has("deal_tile") ? action.get("deal_tile").getAsInt() : 0);
        if (!expected.equals(actual) || drawn(tiles, sample).face() != face)
            throw new AssertionError("Expected " + expected + " and drawn face " + face + ", got " + actual);
        System.out.println("KONG_DRAW " + sample.get("scene") + " slot=" + sample.get("wallDrawSlot")
                + " remaining=" + actual + " deal_tile=" + action.get("deal_tile"));
    }
}
