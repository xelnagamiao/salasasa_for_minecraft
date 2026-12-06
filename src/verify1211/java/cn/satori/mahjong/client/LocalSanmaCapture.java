package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.LobbyRules;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;

/** Runs a seeded East-only local game through the normal Minecraft room and action packets. */
final class LocalSanmaCapture {
    private final SalasasaClient client = SalasasaClient.INSTANCE;
    private final BiConsumer<Minecraft, String> snap;
    private final String preset;
    private int stage, ticks, hold;
    private boolean activeSeen, nukiSeen, nukiTileSeen, resultOpeningSeen, resultSeen, standingsSeen;
    private final Set<Integer> ownWinds = new HashSet<>();

    LocalSanmaCapture(String preset, BiConsumer<Minecraft, String> snap) {
        this.preset = preset;
        this.snap = snap;
    }

    boolean tick(Minecraft mc) {
        if (++ticks > 5200) throw new IllegalStateException("Timed out in sanma stage " + stage + ": " + client.message);
        if (hold > 0) { hold--; return false; }
        if (!(mc.screen instanceof SalasasaScreen screen)) return false;
        switch (stage) {
            case 0 -> {
                client.settings = LobbyRules.tableConfig("beginner", new JsonObject());
                client.preset = "beginner";
                client.choosingLocalMode = false;
                client.show(SalasasaClient.Page.RULES);
                stage++;
                hold = 5;
            }
            case 1 -> {
                screen.applyRulePreset(preset, true);
                stage++;
                hold = 5;
            }
            case 2 -> {
                snap.accept(mc, "01-sanma-rules");
                var opts = LobbyRules.tableConfig(preset, new JsonObject());
                opts.addProperty("gameround", 1);
                opts.addProperty("random_seed", "%064x".formatted(20261206));
                opts.addProperty("local_mode", "casual");
                opts.addProperty("bot_speed", "instant");
                opts.addProperty("open_xiru", false);
                var request = new JsonObject();
                request.addProperty("preset", preset);
                request.add("options", opts);
                client.local("createLocalRoom", request);
                stage++;
                hold = 12;
            }
            case 3 -> {
                if (!PlayBoard.bool(client.seat, "created")) break;
                if (PlayBoard.number(client.seat, "seatCount", -1) != 3)
                    throw new IllegalStateException("Room did not advertise three seats");
                var seats = client.seat.getAsJsonArray("seats");
                int occupied = 0, vacant = -1;
                for (int i = 0; i < seats.size(); i++) {
                    if (seats.get(i).getAsJsonObject().has("name")) occupied++;
                    else vacant = i;
                }
                if (occupied < 3) {
                    RoomBotPicker.add(client, false, vacant, "", client.seat.get("roster_revision").getAsLong(),
                            occupied == 1 ? 0 : 2);
                    hold = 12;
                } else {
                    snap.accept(mc, "02-three-seats");
                    var request = new JsonObject();
                    request.add("roster_revision", client.seat.get("roster_revision"));
                    client.local("startLocalRoom", request);
                    stage++;
                    hold = 95;
                }
            }
            case 4 -> {
                var board = client.board;
                if (!board.active) break;
                if (board.playerCount() != 3 || board.seatHand(board.viewer).isEmpty())
                    throw new IllegalStateException("Wrong player geometry or missing local hand");
                ownWinds.add(board.viewer);
                if (!activeSeen) {
                    var scene = board.scene();
                    var center = scene.center(scene.now());
                    if (center == null || center.seats().size() != 3
                            || new HashSet<>(center.displaySeats()).size() != 3)
                        throw new IllegalStateException("Center did not use the occupied world chairs");
                    snap.accept(mc, "03-board-and-dora");
                    activeSeen = true;
                }
                if (board.finalRanks().size() == 3) {
                    if (!resultSeen || !nukiTileSeen || ownWinds.size() != 3)
                        throw new IllegalStateException("Missing sanma checks: nuki=" + nukiTileSeen
                                + ", result=" + resultSeen + ", winds=" + ownWinds);
                    if (!standingsSeen) {
                        standingsSeen = true;
                        hold = 65;
                        break;
                    }
                    snap.accept(mc, "07-standings");
                    return true;
                }
                if (!nukiTileSeen && board.tiles().stream().anyMatch(tile -> tile.key().startsWith("flower-")
                        && tile.face() == PlayBoard.face(44))) {
                    snap.accept(mc, "05-north-on-table");
                    nukiTileSeen = true;
                }
                if (board.hasBlockingResultOverlay()) {
                    if (!resultOpeningSeen) {
                        snap.accept(mc, "06a-round-result-opening");
                        resultOpeningSeen = true;
                        break;
                    }
                    if (!resultSeen && (button(screen, tr("salasasa.ui.ready_label")) != null
                            || button(screen, tr("salasasa.ui.confirm")) != null)) {
                        snap.accept(mc, "06b-round-result-complete");
                        resultSeen = true;
                        hold = 6;
                        break;
                    }
                    press(screen, tr("salasasa.ui.ready_label"), tr("salasasa.ui.confirm"));
                } else if (button(screen, tr("salasasa.sanma.nuki")) != null) {
                    if (!nukiSeen) {
                        snap.accept(mc, "04-extract-north");
                        nukiSeen = true;
                    }
                    press(screen, tr("salasasa.sanma.nuki"));
                    hold = 12;
                } else if (!press(screen, tr("salasasa.ui.pass"))) {
                    var handButton = screen.children().stream().filter(widget -> widget instanceof Button b
                            && b.active && b.getY() == screen.height - 24).map(widget -> (Button) widget)
                            .reduce((left, right) -> right).orElse(null);
                    if (handButton != null) handButton.onPress();
                }
            }
            default -> throw new IllegalStateException();
        }
        return false;
    }

    private static Button button(SalasasaScreen screen, String label) {
        return screen.children().stream().filter(widget -> widget instanceof Button b && b.active
                && b.getMessage().getString().equals(label)).map(widget -> (Button) widget).findFirst().orElse(null);
    }

    private static boolean press(SalasasaScreen screen, String... labels) {
        for (String label : labels) {
            Button button = button(screen, label);
            if (button == null) continue;
            button.onPress();
            return true;
        }
        return false;
    }
}
