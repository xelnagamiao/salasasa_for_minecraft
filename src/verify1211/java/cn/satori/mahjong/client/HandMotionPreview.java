package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableCenter;
import cn.satori.mahjong.protocol.TableScene;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;

/** Fixed-time rendering of normal play packets in the actual 1.21.1 table renderer. */
final class HandMotionPreview {
    private static final long FRAME_NS = 1_000_000_000L / 30;
    private static final long BASE = 10_000_000_000L;
    private static final int CUT_FRAME = 21;
    private static final int FRAMES = 77;
    private static final int[] REPLACEMENT_SLOTS = {0, 1, 2};
    private long time;
    private int sceneIndex;
    private int frame;
    private String replacementKey;
    private java.util.Set<String> openingWall;

    boolean next(Minecraft mc, BiConsumer<Minecraft, String> snap) throws ReflectiveOperationException {
        var client = SalasasaClient.INSTANCE;
        if (sceneIndex == 3) {
            verifyColdFlowerReplacement(client);
            return true;
        }
        if (frame == 0) {
            initialize(client);
            frame++;
            return false;
        }
        snap.accept(mc, "hand-motion-%d-%03d".formatted(sceneIndex, frame - 1));
        if (frame == FRAMES) {
            frame = 0;
            sceneIndex++;
            return false;
        }
        time = BASE + frame * FRAME_NS;
        if (sceneIndex < 2 && frame == CUT_FRAME) {
            cut(client, sceneIndex == 0 ? 24 : 45, sceneIndex == 0 ? 5 : 12);
        } else if (sceneIndex == 2) {
            switch (frame) {
                case 12, 31, 50 -> {
                    replacementKey = "wall-" + REPLACEMENT_SLOTS[(frame - 12) / 19];
                    client.onGame(action("GB", "buhua", "buhua_tile", 51 + (frame - 12) / 19));
                    var wall = client.board.tiles().stream().filter(t -> t.key().startsWith("wall-"))
                            .map(TableScene.Tile::key).collect(java.util.stream.Collectors.toSet());
                    if (!wall.equals(openingWall)) throw new AssertionError("Flower declaration changed the wall");
                }
                case 27, 46, 65 -> {
                    int index = (frame - 27) / 19;
                    client.onGame(action("GB", "deal_buhua_tile", "deal_tile", index == 2 ? 25 : 52 + index));
                    var source = client.board.tiles().stream().filter(tile -> tile.key().equals(replacementKey)).findAny();
                    if (source.isPresent()) throw new AssertionError("Replacement left a second copy in the wall");
                    openingWall.remove(replacementKey);
                }
            }
        }
        frame++;
        return false;
    }

    private void initialize(SalasasaClient client) throws ReflectiveOperationException {
        time = BASE;
        var packet = Verify1211Capture.makeRiichiSnapshot();
        var game = packet.getAsJsonObject("game_info");
        game.addProperty("gamestate_id", "verify-hand-motion-" + sceneIndex);
        var own = game.getAsJsonArray("players_info").get(0).getAsJsonObject();
        own.addProperty("has_draw_slot", sceneIndex < 2);
        own.add("hand_tiles", JsonParser.parseString(switch (sceneIndex) {
            case 0 -> "[11,12,13,22,23,24,31,34,36,37,38,39,45,32]";
            case 1 -> "[11,12,13,22,23,24,31,34,36,37,38,39,45,46]";
            default -> "[11,12,13,22,23,24,31,34,36,37,38,39,51]";
        }));
        if (sceneIndex >= 2) {
            game.addProperty("room_rule", "GB");
            game.remove("dora_indicators");
        }
        if (sceneIndex == 3) {
            own.add("hand_tiles", JsonParser.parseString("[11,12,13,22,23,24,31,34,36,37,38,39]"));
            own.add("huapai_list", JsonParser.parseString("[51]"));
        }
        client.board.clear();
        client.onGame(packet);
        var scene = PlayBoard.class.getDeclaredField("scene");
        scene.setAccessible(true);
        scene.set(client.board, new TableScene(() -> time));
        var update = PlayBoard.class.getDeclaredMethod("updateScene", TableCenter.class, JsonArray.class,
                long.class, boolean.class);
        update.setAccessible(true);
        var center = PlayBoard.class.getDeclaredMethod("projectedCenter");
        center.setAccessible(true);
        update.invoke(client.board, center.invoke(client.board), new JsonArray(), time, true);
        openingWall = client.board.tiles().stream().filter(tile -> tile.key().startsWith("wall-"))
                .map(TableScene.Tile::key).collect(java.util.stream.Collectors.toSet());
    }

    private void verifyColdFlowerReplacement(SalasasaClient client) throws ReflectiveOperationException {
        initialize(client);
        client.onGame(action("GB", "deal_buhua_tile", "deal_tile", 25));
        time += 1_000_000_000L;
        var afterReplacement = client.board.tiles();
        long wallCount = afterReplacement.stream().filter(t -> t.key().startsWith("wall-")).count();
        if (wallCount != 41 || afterReplacement.stream().anyMatch(t -> t.key().equals("wall-0"))
                || afterReplacement.stream().noneMatch(t -> t.key().equals("wall-1")))
            throw new AssertionError("Rejoining during a pending flower skipped the upper tile of the tail stack");
    }

    private void cut(SalasasaClient client, int tile, int slot) {
        var packet = action("riichi", "cut", "cut_tile", tile);
        var move = packet.getAsJsonObject("do_action_info");
        move.addProperty("cut_tile_index", slot);
        move.addProperty("cut_class", false);
        client.onGame(packet);
    }

    private JsonObject action(String channel, String action, String tileKey, int tile) {
        var packet = new JsonObject();
        packet.addProperty("type", "gamestate/" + channel + "/do_action");
        packet.addProperty("gamestate_id", "verify-hand-motion-" + sceneIndex);
        var move = new JsonObject();
        move.addProperty("action_player", 0);
        move.addProperty(tileKey, tile);
        move.add("action_list", new com.google.gson.Gson().toJsonTree(List.of(action)));
        if (action.equals("buhua") || action.equals("deal_buhua_tile"))
            move.addProperty("tile_count", 41 - Math.max(0, (frame - 12) / 19));
        packet.add("do_action_info", move);
        return packet;
    }
}
