package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaEnvironment;
import cn.salasasa.platform.SalasasaProtocol;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableAssembly;
import cn.satori.mahjong.TableSeating;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

/** Normal local 8081 service, actual login screen, one synthetic account. No endpoint override. */
final class LocalLobbyTest {
    static void run(ClientGameTestContext context) {
        if (System.getProperty("salasasa.endpoint") != null)
            throw new AssertionError("Environment test requires the production endpoint selection");
        prepareWindow(context);
        var client = SalasasaClient.INSTANCE;
        var center = new BlockPos(0, -60, 0);
        try (var world = context.worldBuilder().create()) {
            world.getClientWorld().waitForChunksRender();
            world.getServer().runOnServer(server -> {
                var level = server.overworld();
                var player = server.getPlayerList().getPlayers().getFirst();
                level.getChunkAt(center);
                level.setBlockAndUpdate(center, SatoriMahjong.table().defaultBlockState());
                TableAssembly.assemble(level, center);
                var chair = TableSeating.chair(center, 0);
                player.teleportTo(chair.getX() + .5, chair.getY(), chair.getZ() + .5);
                if (!TableSeating.sit(player, center, 0)) throw new AssertionError("Seat refused");
            });
            waitPage(context, SalasasaClient.Page.SEAT);
            context.runOnClient(mc -> click(mc, "连接服务器"));
            waitPage(context, SalasasaClient.Page.LOGIN);
            context.runOnClient(mc -> verifySelection(SalasasaEnvironment.OFFICIAL));
            frames(context, "local-01-environments", 0, 8);
            context.runOnClient(mc -> { click(mc, "本地服务"); verifySelection(SalasasaEnvironment.LOCAL); });
            frames(context, "local-01-environments", 8, 18);
            context.runOnClient(mc -> { click(mc, "远程服务"); verifySelection(SalasasaEnvironment.OFFICIAL); });
            frames(context, "local-01-environments", 18, 28);
            context.runOnClient(mc -> { click(mc, "本地服务"); verifySelection(SalasasaEnvironment.LOCAL); });
            frames(context, "local-01-environments", 28, 38);

            var path = Path.of(System.getProperty("salasasa.localLobbyIdentity"));
            var identity = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            context.runOnClient(mc -> {
                verifySelection(SalasasaEnvironment.LOCAL);
                var fields = mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
                if (fields.size() != 2 || !(fields.get(1) instanceof SecretEditBox))
                    throw new AssertionError("Expected two login fields including a masked password");
                fields.get(0).setValue(identity.get("name").getAsString());
                fields.get(1).setValue(identity.get("password").getAsString());
            });
            frames(context, "local-02-login-lobby", 0, 10);
            context.runOnClient(mc -> click(mc, "登录"));
            waitPage(context, SalasasaClient.Page.ROOMS);
            var before = context.computeOnClient(mc -> {
                if (client.userId != identity.get("user_id").getAsInt() || client.environment() != SalasasaEnvironment.LOCAL)
                    throw new AssertionError("Local login returned an unexpected QA identity or environment");
                var old = client.rooms;
                client.send(SalasasaProtocol.rooms());
                return old;
            });
            context.waitFor(mc -> client.rooms != before && client.supported);
            frames(context, "local-02-login-lobby", 10, 40);
            int rooms = context.computeOnClient(mc -> client.rooms.size());
            Files.writeString(Path.of("local-lobby-verified.txt"),
                    "Official -> local -> official -> local (no login on official), local login verified, live room_list received: "
                            + rooms + " rooms, supported rules selected.\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void verifySelection(SalasasaEnvironment expected) {
        var client = SalasasaClient.INSTANCE;
        if (client.environment() != expected || client.socket != null || client.userId != 0)
            throw new AssertionError("Selection opened an account connection or chose the wrong endpoint");
    }
}
