package cn.satori.mahjong.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;

import static cn.salasasa.platform.PlatformText.tr;

/** Uses representative action and result packets from the Salasasa Unity/server protocol. */
final class DiscardAndWinCapture {
    private final SalasasaClient client = SalasasaClient.INSTANCE;
    private final BiConsumer<Minecraft, String> snap;
    private int frame;
    private int stage;

    DiscardAndWinCapture(BiConsumer<Minecraft, String> snap) { this.snap = snap; }

    boolean tick(Minecraft mc) throws Exception {
        if (Boolean.getBoolean("salasasa.verifySettlementColumns")) return captureSettlements(mc);
        if (!Files.exists(mc.gameDirectory.toPath().resolve("capture.start"))) return false;
        if (!(mc.screen instanceof SalasasaScreen screen)) return false;
        if (frame++ == 0) {
            var game = Verify1211Capture.makeRiichiSnapshot();
            game.addProperty("type", "gamestate/GB/game_info");
            var info = game.getAsJsonObject("game_info");
            info.addProperty("gamestate_id", "capture-discard-win-" + stage);
            info.addProperty("room_rule", "guobiao");
            info.remove("dora_indicators");
            info.remove("ura_dora_indicators");
            info.getAsJsonArray("players_info").get(0).getAsJsonObject()
                    .add("hand_tiles", JsonParser.parseString("[11,11,11,12,13,14,25,26,27,31,31,32,33,34]"));
            client.online = false;
            client.board.clear();
            client.onGame(game);
            client.show(SalasasaClient.Page.GAME);
            packet("""
                    {"type":"gamestate/GB/ask_hand_action","ask_hand_action_info":{"player_index":0,
                    "action_list":["cut"],"action_tick":10,"local_draw_slot":true,
                    "local_hand_tiles":[11,11,11,12,13,14,25,26,27,31,31,32,33,34]}}
                    """);
            event(mc, stage == 0 ? "on" : stage == 1 ? "off" : "win");
        }
        if (stage < 2) {
            boolean on = stage == 0;
            if (frame == 10) press(screen, tr("salasasa.ui.settings"));
            if (frame == 20) press(screen, tr("salasasa.settings.tab.gameplay"));
            if (frame == 32 && PlayPreferences.confirmDiscard() != on)
                press(screen, tr("salasasa.settings.confirm_discard",
                        tr(on ? "salasasa.ui.off" : "salasasa.ui.on")));
            if (frame == 52) {
                if (PlayPreferences.confirmDiscard() != on) throw new IllegalStateException("Setting not applied");
                press(screen, tr("salasasa.ui.done"));
            }
            if (frame == 72) {
                clickTile(screen);
                if (client.board.canChooseHand(13) != on || client.board.selectedHandTile(13) != on)
                    throw new IllegalStateException("Invalid first click");
                event(mc, on ? "on-first" : "off-first");
                if (!on) confirmedCut();
            }
            if (on && frame == 107) {
                clickTile(screen);
                if (client.board.canChooseHand(13) || client.board.selectedHandTile(13))
                    throw new IllegalStateException("Invalid second click");
                event(mc, "on-second");
                confirmedCut();
            }
            if (frame == 137) { stage++; frame = 0; }
        } else {
            if (frame == 30) {
                packet("""
                        {"type":"gamestate/GB/do_action","do_action_info":{"is_claim":true,
                        "action_list":["hu_first"],"action_player":0,"cut_from_player":3,"action_tick":11}}
                        """);
            }
            if (frame == 45) {
                event(mc, "win-result");
                packet("""
                        {"type":"gamestate/GB/show_result","show_result_info":{"hepai_player_index":0,
                        "hepai_tile":34,"is_zimo":false,"ron_discarder_index":3,"hu_class":"hu_first",
                        "silent":true,"hu_score":12,"action_tick":12,"hu_fan":["三色三同顺 8番","门前清 2番","平和 2番"],
                        "hepai_player_hand":[11,12,13,21,22,23,31,32,33,34,34,34,15,15],
                        "hepai_player_combination_mask":[],"player_to_score":{"0":25036,"1":24992,"2":24992,"3":24980},
                        "score_changes":{"0":36,"1":-8,"2":-8,"3":-20}}}
                        """);
                var scene = client.board.scene();
                if (scene.sounds(0, scene.now() + 5_000_000_000L).stream()
                        .filter(sound -> sound.name().equals("call.hu")).count() != 1)
                    throw new IllegalStateException("G.B. result did not schedule a win call");
            }
            if (frame == 136) snap.accept(mc, "gb-win-confirmed");
            if (frame == 163) { event(mc, "end"); return true; }
        }
        return false;
    }

    private boolean captureSettlements(Minecraft mc) {
        if (!(mc.screen instanceof SalasasaScreen)) return false;
        int within = frame++ % 155;
        int sample = (frame - 1) / 155;
        boolean riichi = sample < 2;
        if (within == 0) {
            var game = Verify1211Capture.makeRiichiSnapshot();
            var info = game.getAsJsonObject("game_info");
            info.addProperty("gamestate_id", "settlement-columns-" + sample);
            client.online = false;
            client.board.clear();
            if (!riichi) {
                game.addProperty("type", "gamestate/GB/game_info");
                info.addProperty("room_rule", "guobiao");
                info.remove("dora_indicators");
                info.remove("ura_dora_indicators");
            }
            client.onGame(game);
            client.show(SalasasaClient.Page.GAME);
        }
        if (within == 7) {
            // Payload fields match the Unity and server workspace baseline 09fec452.
            if (riichi) {
                var result = JsonParser.parseString("""
                        {"type":"gamestate/riichi/show_result","show_result_info":{
                        "hu_class":"hu_self","hepai_player_index":0,"is_zimo":true,
                        "han":7,"fu":30,"hu_score":12000,"win_tile":45,
                        "hepai_player_hand":[11,12,13,22,23,24,34,105,36,37,38,39,45,45],
                        "hu_fan":["立直 1番","门前清自摸和 1番","一发 1番","赤宝牌 1番","宝牌 2番","里宝牌 1番"],
                        "dora_indicators":[14],"kan_dora_indicators":[26],
                        "ura_dora_indicators":[31],"ura_kan_dora_indicators":[46],
                        "player_to_score":{"0":37000,"1":21000,"2":21000,"3":21000}}}
                        """).getAsJsonObject();
                if (sample == 1) {
                    var info = result.getAsJsonObject("show_result_info");
                    info.remove("ura_dora_indicators");
                    info.remove("ura_kan_dora_indicators");
                    info.getAsJsonArray("hu_fan").remove(5);
                    info.getAsJsonArray("hu_fan").remove(2);
                    info.getAsJsonArray("hu_fan").remove(0);
                    info.addProperty("han", 4);
                    info.addProperty("hu_score", 8000);
                    info.add("player_to_score", JsonParser.parseString("{\"0\":33000,\"1\":22400,\"2\":22400,\"3\":22200}"));
                }
                client.onGame(result);
            } else {
                packet("""
                        {"type":"gamestate/GB/show_result","show_result_info":{"hu_class":"hu_first",
                        "hepai_player_index":0,"hepai_tile":34,"ron_discarder_index":3,"hu_score":14,
                        "hepai_player_hand":[11,12,13,21,22,23,31,32,33,34,34,34,15,15],
                        "hu_fan":["三色三同顺 8番","门前清 2番","平和 2番","一般高 1番","无字 1番"],
                        "revealed_angang_masks":{"1":[[2,37,2,37,2,37,2,37]],"2":[[2,26,2,26,2,26,2,26],[2,22,2,22,2,22,2,22]]},
                        "player_to_score":{"0":25038,"1":24992,"2":24992,"3":24978}}}
                        """);
            }
        }
        if (within == 145) snap.accept(mc, switch (sample) {
            case 0 -> "riichi-ura-revealed";
            case 1 -> "riichi-ura-covered";
            default -> "guobiao-kong-check";
        });
        return sample == 2 && within == 153;
    }

    private void confirmedCut() {
        packet("""
                {"type":"gamestate/GB/do_action","do_action_info":{"action_list":["cut"],
                "cut_tile":34,"cut_class":true,"action_player":0,"action_tick":11}}
                """);
    }

    private void packet(String json) { client.onGame(JsonParser.parseString(json).getAsJsonObject()); }

    private static void clickTile(SalasasaScreen screen) {
        var tile = screen.children().stream().filter(w -> w instanceof Button b && b.active
                && b.getY() == screen.height - 24 && b.getMessage().getString().equals(PlayBoard.label(34)))
                .map(w -> (Button) w).findFirst().orElseThrow();
        screen.mouseClicked(tile.getX() + tile.getWidth() / 2.0, tile.getY() + 8, 0);
        screen.mouseReleased(tile.getX() + tile.getWidth() / 2.0, tile.getY() + 8, 0);
    }

    private static void press(SalasasaScreen screen, String label) {
        screen.children().stream().filter(w -> w instanceof Button b && b.active
                        && b.getMessage().getString().equals(label))
                .map(w -> (Button) w).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing button " + label)).onPress();
    }

    private static void event(Minecraft mc, String label) throws Exception {
        Files.writeString(mc.gameDirectory.toPath().resolve(label + ".mark"), Long.toString(System.currentTimeMillis()));
    }
}
