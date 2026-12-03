package cn.satori.mahjong.client;

import cn.satori.mahjong.TableBlockEntity;
import cn.satori.mahjong.TableSeating;
import cn.salasasa.platform.SalasasaProtocol;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.UUID;

/** Fifth ordinary LAN client: register on the isolated platform, obtain and redeem a seat-view ticket. */
public final class LocalWatchHarness implements ClientModInitializer {
    private boolean requested, authenticated, seen;
    private int ticks, frames, authTick;
    private int river = -1;
    private Path out;

    @Override public void onInitializeClient() {
        if (!Boolean.getBoolean("salasasa.qa.localWatch")) return;
        out = Path.of(System.getProperty("salasasa.qa.report"));
        int peer = Integer.getInteger("salasasa.qa.peer", -1);
        if (peer == 0) {
            ServerTickEvents.END_SERVER_TICK.register(server -> {
                if (requested || server.getTickCount() % 20 != 0) return;
                var level = server.overworld();
                var pos = new BlockPos(0,-60,0);
                if (!(level.getBlockEntity(pos) instanceof TableBlockEntity table) || table.gameId().isEmpty()) return;
                var viewer = server.getPlayerList().getPlayerByName("SFMTest4");
                if (viewer == null) return;
                viewer.teleportTo(0.5,-60,3.5);
                TableSeating.sit(viewer,pos,0);
                if (viewer.isPassenger()) throw new AssertionError("spectator occupied a playing seat");
                requested = true;
            });
        }
        if (!Boolean.getBoolean("salasasa.qa.observer")) return;
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            ticks++;
            if (ticks % 20 == 0 && Files.exists(out.resolve("stop"))) {
                mc.stop();
                return;
            }
            var c = SalasasaClient.INSTANCE;
            if (!authenticated && c.spectator && !c.challenge.isEmpty()) {
                if (c.board.active) throw new AssertionError("View was visible before authentication");
                String account = "W" + UUID.randomUUID().toString().replace("-","").substring(0,9);
                String pass = "Mc_" + UUID.randomUUID().toString().substring(0,17);
                authenticated = true;
                authTick = ticks;
                log("challenge; requesting private QA account registration");
                c.authenticate(SalasasaProtocol.register(account+"@example.invalid", account, pass, pass));
            }
            if (authenticated && ticks - authTick > 600 && c.userId == 0)
                throw new AssertionError("Spectator registration failed: " + c.message);
            if (!c.spectator || c.page != SalasasaClient.Page.GAME || !c.board.active || c.userId == 0) return;
            if (!seen) {
                if (!c.watchName.equals("SFMTest0") || mc.player.isPassenger())
                    throw new AssertionError("wrong watch target / passenger");
                seen = true;
                log("authenticated fifth client game=" + c.board.id + " viewer=" + c.board.viewer + " target=" + c.watchName);
            }
            var scene = c.board.scene();
            int count = (int)scene.sample(scene.now()).stream().filter(t -> t.key().startsWith("r")).count();
            if (count != river) {
                river = count; log("river=" + river);
            }
            if (ticks%2 == 0 && frames < 240) {
                Path file = out.resolve(String.format(Locale.ROOT, "watch-%04d.png",frames++));
                Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
                    try (image) { image.writeToFile(file); } catch (Exception e) { throw new IllegalStateException(e); }
                });
            }
        });
    }
    private void log(String line) {
        try { Files.writeString(out.resolve("spectator.log"),line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
