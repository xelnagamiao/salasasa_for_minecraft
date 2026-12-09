package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.SalasasaProtocol;
import cn.salasasa.platform.RuleCatalog;
import com.google.gson.JsonParser;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;

/** Uses the integrated server and actual GUI controls to verify local rule presentations. */
final class LocalVariantCapture {
    private final SalasasaClient client = SalasasaClient.INSTANCE;
    private final String preset;
    private final BiConsumer<Minecraft, String> snap;
    private int stage, ticks, hold, picks, gameplayActions;
    private boolean opened, exchanged, checkShown, sawWin;

    LocalVariantCapture(String preset, BiConsumer<Minecraft, String> snap) {
        this.preset = preset;
        this.snap = snap;
    }

    boolean tick(Minecraft mc) {
        if (++ticks > 3600) throw new IllegalStateException(preset + " did not reach a result: " + client.message);
        if (hold > 0) { hold--; return false; }
        if (!(mc.screen instanceof SalasasaScreen screen)) return false;
        if (Boolean.getBoolean("salasasa.verifyNanchangOnline")) return onlineNanchang(mc, screen);
        switch (stage) {
            case 0 -> {
                client.preset = "beginner";
                client.settings = LobbyRules.tableConfig(client.preset, new JsonObject());
                client.choosingLocalMode = false;
                client.show(SalasasaClient.Page.RULES);
                stage++;
                hold = 6;
            }
            case 1 -> {
                screen.applyRulePreset(preset, false);
                stage++;
                hold = 6;
            }
            case 2 -> {
                snap.accept(mc, "01-rules");
                var config = LobbyRules.tableConfig(preset, new JsonObject());
                config.addProperty("local_mode", "casual");
                config.addProperty("bot_speed", "instant");
                config.addProperty("gameround", 1);
                config.addProperty("random_seed", "%064x".formatted(20261206));
                var request = new JsonObject();
                request.addProperty("preset", preset);
                request.add("options", config);
                client.local("createLocalRoom", request);
                stage++;
                hold = 14;
            }
            case 3 -> {
                if (!PlayBoard.bool(client.seat, "created")) break;
                var seats = client.seat.getAsJsonArray("seats");
                int vacant = -1;
                for (int i = 0; i < seats.size(); i++)
                    if (!seats.get(i).getAsJsonObject().has("name")) vacant = i;
                if (vacant >= 0) {
                    RoomBotPicker.add(client, false, vacant, "", client.seat.get("roster_revision").getAsLong(),
                            new int[] {0, 2, 3}[vacant % 3]);
                    hold = 12;
                } else {
                    snap.accept(mc, "02-waiting");
                    var request = new JsonObject();
                    request.add("roster_revision", client.seat.get("roster_revision"));
                    client.local("startLocalRoom", request);
                    stage++;
                    hold = 82;
                }
            }
            case 4 -> {
                var board = client.board;
                if (!board.active) break;
                if (!opened) {
                    if (board.playerCount() != 4) throw new IllegalStateException("Missing a seat on " + preset);
                    snap.accept(mc, "03-gameplay");
                    opened = true;
                }
                if (board.hasBlockingResultOverlay()) {
                    if (!checkShown) {
                        checkShown = true;
                        hold = 10;
                        break;
                    }
                    if (gameplayActions < 1) throw new IllegalStateException("No human move on " + preset);
                    snap.accept(mc, "05-settlement");
                    return true;
                }
                if (preset.equals("sichuan_xueliu_exchange") && !exchanged) {
                    if (picks < 3) {
                        var buttons = handButtons(screen);
                        var matching = tilesOfOneSuit(buttons);
                        if (matching.size() == 3) {
                            matching.get(picks++).onPress();
                            hold = 4;
                            break;
                        }
                    }
                    if (press(screen, tr("salasasa.ui.confirm_exchange"))) {
                        exchanged = true;
                        hold = 20;
                        break;
                    }
                }
                if (press(screen, tr("salasasa.seat.void_suit", SichuanBoard.suit(0)))) {
                    gameplayActions++;
                    hold = 10;
                    break;
                }
                if (!sawWin && board.tiles().stream().anyMatch(t -> t.key().startsWith("flower-"))) {
                    sawWin = true;
                    snap.accept(mc, "04-winning-tile-area");
                }
                if (press(screen, tr("salasasa.ui.pass"))) break;
                var hand = handButtons(screen);
                if (!hand.isEmpty()) {
                    hand.getLast().onPress();
                    gameplayActions++;
                    hold = 2;
                }
            }
            default -> throw new IllegalStateException();
        }
        return false;
    }

    private boolean onlineNanchang(Minecraft mc, SalasasaScreen screen) {
        switch (stage) {
            case 0 -> client.authenticate(SalasasaProtocol.login("NanchangQA", "fixture"));
            case 1 -> {
                if (client.userId <= 0) return false;
                // The isolated QA endpoint is a loopback address, with the usual lobby notice dismissed.
                client.acknowledgeRemoteLobbyNotice();
                client.command("online");
            }
            case 2 -> {
                if (client.page != SalasasaClient.Page.ROOMS) return false;
                if (!press(screen, tr("salasasa.rooms.create"))) return false;
            }
            case 3 -> {
                screen.applyRulePreset("nanchang_standard", false);
                hold = 5;
            }
            case 4 -> {
                snap.accept(mc, "06-online-rules");
                if (!press(screen, tr("salasasa.ui.create_room"))) throw new AssertionError("Could not create the room");
            }
            case 5 -> {
                if (client.page != SalasasaClient.Page.ROOM) return false;
                if (!RuleCatalog.NANCHANG_STANDARD.equals(SalasasaClient.str(client.room, "sub_rule", "")))
                    throw new AssertionError("Server returned the wrong room rule");
                snap.accept(mc, "07-online-room");
                client.send(JsonParser.parseString("{\"type\":\"qa/start\"}").getAsJsonObject());
            }
            case 6 -> {
                if (!client.board.active) return false;
                client.send(JsonParser.parseString("{\"type\":\"qa/draw\"}").getAsJsonObject());
                hold = 25;
            }
            case 7 -> {
                String label = tr("salasasa.fan.self_drawn");
                if (screen.children().stream().noneMatch(widget -> widget instanceof Button b
                        && b.active && b.getMessage().getString().equals(label))) return false;
                snap.accept(mc, "08-online-turn");
                press(screen, label);
                hold = 22;
            }
            case 8 -> {
                if (!client.board.hasBlockingResultOverlay()) return false;
                hold = 32;
            }
            case 9 -> {
                snap.accept(mc, "09-online-settlement");
                client.send(JsonParser.parseString("{\"type\":\"qa/done\"}").getAsJsonObject());
                return true;
            }
            default -> throw new IllegalStateException();
        }
        stage++;
        return false;
    }

    private static List<Button> handButtons(SalasasaScreen screen) {
        return screen.children().stream().filter(widget -> widget instanceof Button b
                && b.active && b.getY() == screen.height - 24)
                .map(widget -> (Button) widget).toList();
    }

    private static List<Button> tilesOfOneSuit(List<Button> buttons) {
        for (String suit : List.of("万", "筒", "索")) {
            var matching = new ArrayList<Button>();
            for (Button tile : buttons)
                if (tile.getMessage().getString().endsWith(suit)) matching.add(tile);
            if (matching.size() >= 3) return matching.subList(0, 3);
        }
        return List.of();
    }

    private static boolean press(SalasasaScreen screen, String label) {
        for (var widget : screen.children()) {
            if (!(widget instanceof Button button) || !button.active || !button.getMessage().getString().equals(label))
                continue;
            button.onPress();
            return true;
        }
        return false;
    }
}
