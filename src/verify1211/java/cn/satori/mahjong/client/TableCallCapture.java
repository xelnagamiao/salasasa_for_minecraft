package cn.satori.mahjong.client;

import cn.salasasa.local.CallCaptureFixture;
import cn.salasasa.platform.TableActionCatalog;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import org.slf4j.LoggerFactory;

/** Paints captured local-engine packets on the native Minecraft renderer. */
final class TableCallCapture {
    private static final BlockPos TABLE = new BlockPos(0, -60, 0);
    private final SalasasaClient client = SalasasaClient.INSTANCE;
    private final BiConsumer<Minecraft, String> snapshot;
    private CallCaptureFixture.Scenario tactical, kong, ownKong;
    private int stage, wait, frame;
    private String clip;

    TableCallCapture(BiConsumer<Minecraft, String> snapshot) { this.snapshot = snapshot; }

    boolean tick(Minecraft mc) throws Exception {
        if (clip != null) {
            String name = "claim-film-%s-%04d.png".formatted(clip, frame++);
            Screenshot.grab(mc.gameDirectory, name, mc.getMainRenderTarget(), ignored -> {});
        }
        if (wait > 0 && --wait > 0) return false;
        switch (stage++) {
            case 0 -> {
                tactical = CallCaptureFixture.play(false);
                kong = CallCaptureFixture.play(true);
                ownKong = CallCaptureFixture.ownKong();
                client.online = false;
                client.spectator = false;
                client.onGame(tactical.start());
                wait = 88;
            }
            case 1 -> {
                record("tactical");
                seated(tactical, tactical.discard());
                wait = 8;
            }
            case 2 -> {
                seated(tactical, tactical.chow());
                wait = 10;
            }
            case 3 -> {
                expectVisible(TableActionCatalog.CHI);
                snapshot.accept(mc, "guobiao-provisional-chow");
                seated(tactical, tactical.resolution());
                wait = 7;
            }
            case 4 -> {
                expectVisible(TableActionCatalog.PENG);
                snapshot.accept(mc, "guobiao-pung-interrupts");
                wait = 30;
            }
            case 5 -> {
                var scene = client.board.scene();
                if (!client.board.visibleCalls(scene.now()).isEmpty()) throw new IllegalStateException("Stale announcement");
                var voices = scene.sounds(0, scene.now()).stream()
                        .map(sound -> sound.name()).filter(name -> name.startsWith("call.")).toList();
                if (!voices.equals(List.of("call.chi", "call.pon"))) throw new IllegalStateException("Wrong voice order " + voices);
                client.board.clear();
                client.onGame(tactical.reconnect());
                if (!client.board.visibleCalls(client.board.scene().now()).isEmpty())
                    throw new IllegalStateException("Rejoin replayed a claim");
                snapshot.accept(mc, "guobiao-rejoin");
                clip = null;
                client.board.clear();
                client.onGame(kong.start());
                wait = 88;
            }
            case 6 -> {
                record("kong");
                seated(kong, kong.discard());
                wait = 10;
            }
            case 7 -> {
                seated(kong, kong.resolution());
                wait = 8;
            }
            case 8 -> {
                expectVisible(TableActionCatalog.GANG);
                snapshot.accept(mc, "guobiao-separate-open-kong");
                wait = 25;
            }
            case 9 -> {
                clip = null;
                client.board.clear();
                client.onGame(ownKong.start());
                wait = 88;
            }
            case 10 -> {
                record("own-kong");
                seated(ownKong, ownKong.discard());
                wait = 10;
            }
            case 11 -> {
                seated(ownKong, ownKong.resolution());
                wait = 8;
            }
            case 12 -> {
                var board = client.board;
                if (board.visibleCalls(board.scene().now()).stream().noneMatch(
                        call -> call.actor() == board.viewer && call.action() == TableActionCatalog.GANG)) {
                    throw new IllegalStateException("Missing the seated viewer's kong announcement");
                }
                snapshot.accept(mc, "guobiao-own-open-kong");
                wait = 25;
            }
            case 13 -> {
                clip = null;
                client.board.clear();
                var server = mc.getSingleplayerServer();
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayers().getFirst();
                    player.stopRiding();
                    player.getAbilities().flying = true;
                    player.onUpdateAbilities();
                    player.teleportTo(server.overworld(), 3.1, -57.7, -3.4, 34f, 28f);
                });
                wait = 14;
            }
            case 14 -> {
                mc.setScreen(null);
                WorldLocalBoards.accept(mc.level.dimension(), TABLE, tactical.nearbyStart());
                record("observer");
                nearby(mc, tactical.discard());
                wait = 8;
            }
            case 15 -> {
                nearby(mc, tactical.chow());
                wait = 10;
            }
            case 16 -> {
                nearby(mc, tactical.resolution());
                wait = 8;
            }
            case 17 -> {
                snapshot.accept(mc, "guobiao-nearby-pung");
                wait = 22;
            }
            case 18 -> {
                LoggerFactory.getLogger("SalasasaVerify1211").info("VERIFY_TABLE_CALL_HUD_PASSED");
                mc.stop();
                return true;
            }
            default -> throw new IllegalStateException("Unexpected table call capture stage " + stage);
        }
        return false;
    }

    private void expectVisible(TableActionCatalog action) {
        if (client.board.visibleCalls(client.board.scene().now()).stream().noneMatch(call -> call.action() == action))
            throw new IllegalStateException("Missing on-table announcement " + action);
    }

    private void record(String name) { clip = name; frame = 0; }

    private void seated(CallCaptureFixture.Scenario scenario, List<JsonObject> events) {
        for (var event : events)
            if (scenario.viewer().equals(PlayBoard.text(event, "player")))
                client.onGame(event.getAsJsonObject("packet"));
    }

    private void nearby(Minecraft mc, List<JsonObject> events) {
        for (var event : events) {
            var packet = event.getAsJsonObject("packet");
            switch (PlayBoard.text(event, "event")) {
                case "worldView" -> WorldLocalBoards.accept(mc.level.dimension(), TABLE, packet);
                case "worldCall" -> WorldLocalBoards.announce(mc.level.dimension(), TABLE, packet);
            }
        }
    }
}
