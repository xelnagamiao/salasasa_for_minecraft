package cn.satori.mahjong.client;

import com.google.gson.JsonParser;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;

/** Exercises the real renderer, room option, and a newly released kan indicator. */
final class DoraSweepCapture {
    private final SalasasaClient client;
    private int frame;

    DoraSweepCapture(SalasasaClient client) {
        this.client = client;
    }

    boolean next(Minecraft mc, BiConsumer<Minecraft, String> snap) {
        if (frame > 0) snap.accept(mc, "dora-sweep-%03d".formatted(frame - 1));
        if (frame == 155) return true;
        if (frame == 0) {
            snapshot(false);
            check("hand-0-4", false);
            check("hand-0-8", false);
        } else if (frame == 30) {
            snapshot(true);
            check("hand-0-4", true);  // 5m, successor of the current public indicator.
            check("hand-0-8", true);  // Red 5p.
            check("hand-0-6", false); // 7p before the new indicator.
            check("hand-0-12", false); // Ura dora.
            check("hand-1-0", false); // Concealed opponent.
            check("river-3-3", true); // Same public dora in another player's river.
        } else if (frame == 95) {
            client.onGame(JsonParser.parseString("""
                    {"type":"gamestate/riichi/update_dora","dora_info":{"new_indicator":26}}
                    """).getAsJsonObject());
            check("hand-0-6", true);
            check("hand-0-12", false);
        }
        frame++;
        return false;
    }

    private void snapshot(boolean enabled) {
        var packet = Verify1211Capture.makeRiichiSnapshot();
        var info = packet.getAsJsonObject("game_info");
        info.addProperty("dora_tips", enabled);
        info.addProperty("red_dora", true);
        info.add("dora_indicators", JsonParser.parseString("[14]"));
        info.add("ura_dora_indicators", JsonParser.parseString("[37]"));
        var players = info.getAsJsonArray("players_info");
        players.get(0).getAsJsonObject().add("hand_tiles",
                JsonParser.parseString("[11,12,13,14,15,21,27,34,205,36,37,39,38]"));
        players.get(3).getAsJsonObject().add("discard_tiles", JsonParser.parseString("[19,29,39,15]"));
        client.onGame(packet);
    }

    private void check(String key, boolean expected) {
        var board = client.board;
        var tile = board.tiles().stream().filter(t -> t.key().equals(key)).findFirst().orElseThrow();
        if (((board.presentation.style(tile) & PlayHints.DORA) != 0) != expected)
            throw new IllegalStateException("Unexpected dora hint for " + key);
    }
}
