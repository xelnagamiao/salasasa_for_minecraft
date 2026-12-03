package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

import cn.salasasa.platform.SalasasaEnvironment;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableAssembly;
import cn.satori.mahjong.TableSeating;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import org.lwjgl.glfw.GLFW;

/** Exercise keyboard login and the full sit/stand/auto-login lifecycle on an isolated live platform. */
final class SeatAccountCapture {
    private static final BlockPos CENTER = new BlockPos(0, -60, 0);

    static void run(ClientGameTestContext ctx) {
        URI endpoint = URI.create(System.getProperty("salasasa.endpoint"));
        if (!"127.0.0.1".equals(endpoint.getHost()) || !"ws".equals(endpoint.getScheme()) || endpoint.getPort() == 8081)
            throw new IllegalArgumentException("Seat account QA needs its own loopback service");
        var c = SalasasaClient.INSTANCE;
        prepareWindow(ctx);
        try (var world = ctx.worldBuilder().create()) {
            var data = Path.of(System.getProperty("salasasa.captureSeatAccount"));
            var accounts = JsonParser.parseString(Files.readString(data)).getAsJsonArray();
            var account = accounts.get(0).getAsJsonObject();
            try (var observer = new PlatformMatchTest.Peer(endpoint, accounts.get(1).getAsJsonObject(), false)) {
                ctx.waitFor(mc -> observer.received("login"));
                int uid = account.get("id").getAsInt();
                world.getClientWorld().waitForChunksRender();
                world.getServer().runOnServer(server -> {
                    var level = server.overworld();
                    level.getChunkAt(CENTER);
                    level.setBlockAndUpdate(CENTER, SatoriMahjong.table().defaultBlockState());
                    TableAssembly.assemble(level, CENTER);
                });
                Runnable sit = () -> world.getServer().runOnServer(server -> {
                    var player = server.getPlayerList().getPlayers().getFirst();
                    var chair = TableSeating.chair(CENTER, 0);
                    player.teleportTo(chair.getX() + .5, chair.getY(), chair.getZ() + .5);
                    if (!TableSeating.sit(player, CENTER, 0)) throw new AssertionError("Native chair refused the QA player");
                });
                boolean restore=Boolean.getBoolean("salasasa.capturePersisted");
                if(restore) frames(ctx,"55-relaunch-seat-identity",0,8);
                sit.run();
                waitPage(ctx, SalasasaClient.Page.SEAT);
                ctx.getInput().setCursorPos(2, 2);
                if(restore) {
                    ctx.waitFor(mc->c.userId==uid && c.socket!=null && SalasasaClient.flag(c.seat,"bound"));
                    expectPresence(ctx,observer,uid,"online");
                    frames(ctx,"55-relaunch-seat-identity",8,32);
                    Files.writeString(Path.of("restored-account-verified.txt"),"New JVM restored a saved account and bound the same synthetic UID after first sitting without input.\n");
                    return;
                }
                String login = "49-seat-account-keyboard", reenter = "50-stand-auto-login";
                frames(ctx, login, 0, 4);
                ctx.runOnClient(mc -> click(mc, "登录在线服务器"));
                waitPage(ctx, SalasasaClient.Page.LOGIN);
                frames(ctx, login, 4, 8);
                ctx.runOnClient(mc -> {
                    if (c.environment() != SalasasaEnvironment.LOCAL) click(mc, "本地服务");
                    var fields = mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
                    if (fields.size() != 2 || !(fields.get(1) instanceof SecretEditBox)) throw new AssertionError("Missing masked login field");
                    var env = buttons(mc).stream().filter(b -> b.getMessage().getString().contains("本地服务")).findFirst().orElseThrow();
                    if (env.getBottom() > fields.getFirst().getY()) throw new AssertionError("Environment selector is below the login fields");
                    mc.screen.setFocused(fields.getFirst());
                });
                frames(ctx, login, 8, 12);
                ctx.getInput().typeChars(account.get("name").getAsString());
                frames(ctx, login, 12, 16);
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
                ctx.runOnClient(mc -> {
                    if (!(mc.screen.getFocused() instanceof SecretEditBox)) throw new AssertionError("Enter did not focus the password field");
                });
                ctx.getInput().typeChars(account.get("password").getAsString());
                frames(ctx, login, 16, 23);
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
                ctx.waitFor(mc -> c.page == SalasasaClient.Page.SEAT && c.userId == uid && SalasasaClient.flag(c.seat, "bound"));
                expectPresence(ctx,observer,uid,"online");
                frames(ctx, login, 23, 32);
                var first = ctx.computeOnClient(mc -> c.socket);
                if (first == null) throw new AssertionError("The authentic platform session was closed while seated");
                frames(ctx, reenter, 0, 8);
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
                ctx.waitFor(mc -> !mc.player.isPassenger() && c.pos == null && c.userId == 0 && c.socket == null);
                expectPresence(ctx,observer,uid,"offline");
                frames(ctx, reenter, 8, 16);
                sit.run();
                waitPage(ctx, SalasasaClient.Page.SEAT);
                ctx.waitFor(mc -> c.userId == uid && c.socket != null && c.socket != first && SalasasaClient.flag(c.seat, "bound"));
                expectPresence(ctx,observer,uid,"online");
                ctx.getInput().setCursorPos(2, 2);
                frames(ctx, reenter, 16, 32);
                ctx.runOnClient(mc -> click(mc,"设定游戏规则"));
                waitPage(ctx,SalasasaClient.Page.RULES);
                ctx.runOnClient(SeatAccountCapture::selectTenhou);
                var localGrid=ctx.computeOnClient(SeatAccountCapture::visibleGrid);
                frames(ctx,"56-local-platform-rule-forms",0,16);
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
                waitPage(ctx,SalasasaClient.Page.SEAT);
                if(ctx.computeOnClient(mc->SalasasaClient.flag(c.seat,"created")))throw new AssertionError("Cancel created a room");
                ctx.runOnClient(mc -> click(mc, "连接服务器"));
                waitPage(ctx, SalasasaClient.Page.ROOMS);
                ctx.runOnClient(mc -> {
                    if (c.userId != uid || c.environment() != SalasasaEnvironment.LOCAL) throw new AssertionError("Session lost entering lobby");
                });
                verifyPlatformRoom(ctx,localGrid);
                Files.writeString(Path.of("seat-account-verified.txt"), "Loopback UI login by Enter, authenticated seat bound; Esc closed the session. Second sit established a fresh authenticated session for the same synthetic UID and opened the lobby. An independently authenticated QA friend observed online, offline, online. Online and local riichi rule forms matched. Platform room added then removed all three robot kinds and acknowledged all four speed options before the host left.\n");
            }
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private static void verifyPlatformRoom(ClientGameTestContext ctx, java.util.List<String> localGrid) {
        var c=SalasasaClient.INSTANCE;
        String slug="54-platform-rooms-and-bots";
        ctx.runOnClient(mc->click(mc,"创建房间"));
        waitPage(ctx,SalasasaClient.Page.RULES);
        ctx.runOnClient(SeatAccountCapture::selectTenhou);
        if(!localGrid.equals(ctx.computeOnClient(SeatAccountCapture::visibleGrid)))
            throw new AssertionError("Local and online forms disagreed on the visible tenhou rule grid");
        frames(ctx,"56-local-platform-rule-forms",16,32);
        ctx.runOnClient(mc->click(mc,"创建房间"));
        waitPage(ctx,SalasasaClient.Page.ROOM);
        frames(ctx,slug,0,7);
        ctx.runOnClient(mc->{
            var widget=mc.screen.children().stream().filter(RoomRulesList.class::isInstance).map(RoomRulesList.class::cast).findFirst().orElseThrow();
            if(!mc.screen.mouseScrolled(widget.getX()+8,widget.getY()+8,0,-5) || widget.scrollAmount()<=0)
                throw new AssertionError("Online riichi room did not scroll");
            var add=buttons(mc).stream().filter(b->b.getMessage().getString().equals("添加机器人")).toList();
            if(add.size()!=3 || add.stream().anyMatch(b->!b.active || b.getRight()>widget.getX()))
                throw new AssertionError("The host could not select each of the three empty online seats");
        });
        frames(ctx,slug,7,14);
        ctx.runOnClient(mc->click(mc,"添加机器人"));
        ctx.waitFor(mc->visible(mc,"牌效罗伯特"));
        frames(ctx,slug,14,19);
        ctx.runOnClient(mc->click(mc,"牌效罗伯特"));
        ctx.waitFor(mc->c.page==SalasasaClient.Page.ROOM && c.tools.seatList().asList().stream().anyMatch(v->v.getAsInt()==2));
        frames(ctx,slug,19,26);
        ctx.runOnClient(mc->click(mc,"移除"));
        ctx.waitFor(mc->c.tools.seatList().asList().stream().noneMatch(v->v.getAsInt()==2));
        frames(ctx,slug,26,32);
        for (int kind : java.util.List.of(0, 2, 3)) {
            ctx.runOnClient(mc -> {click(mc,"添加机器人"); click(mc,RoomBotPicker.name(kind));});
            ctx.waitFor(mc -> c.tools.seatList().asList().stream().anyMatch(v -> v.getAsInt() == kind));
        }
        for (String speed : java.util.List.of("slow", "medium", "instant", "fast")) {
            ctx.runOnClient(mc -> click(mc, cn.salasasa.platform.PlatformText.tr("salasasa.speed." + speed)));
            ctx.waitFor(mc -> speed.equals(SalasasaClient.str(c.room, "bot_speed", "")));
        }
        ctx.takeScreenshot("clip-online-three-bots-speed");
        for (int count = 3; count > 0; count--) {
            int remaining = count - 1;
            ctx.runOnClient(mc -> click(mc, "移除"));
            ctx.waitFor(mc -> c.tools.seatList().asList().stream().mapToInt(com.google.gson.JsonElement::getAsInt)
                    .filter(uid -> uid >= 0 && uid <= 10).count() == remaining);
        }
        ctx.runOnClient(mc -> click(mc, "离开房间"));
        waitPage(ctx, SalasasaClient.Page.ROOMS);
    }

    private static void selectTenhou(net.minecraft.client.Minecraft mc) {
        selectRoomPreset(mc, "tenhou");
    }

    private static java.util.List<String> visibleGrid(net.minecraft.client.Minecraft mc) {
        var rows=new java.util.TreeMap<Integer,java.util.List<net.minecraft.client.gui.components.AbstractWidget>>();
        mc.screen.children().stream().filter(net.minecraft.client.gui.components.AbstractWidget.class::isInstance)
                .map(net.minecraft.client.gui.components.AbstractWidget.class::cast).filter(w->w.visible)
                .forEach(w->rows.computeIfAbsent(w.getY(),key->new java.util.ArrayList<>()).add(w));
        var signature=new java.util.ArrayList<String>();
        for(var row:rows.values())if(row.size()==4) {
            row.sort(java.util.Comparator.comparingInt(net.minecraft.client.gui.components.AbstractWidget::getX));
            for(var w:row)signature.add(w instanceof EditBox e?e.getMessage().getString()+"="+e.getValue():w.getMessage().getString());
        }
        if(signature.size()<8)throw new AssertionError("Expected multiple visible four-column rule rows");
        return signature;
    }

    private static void expectPresence(ClientGameTestContext ctx, PlatformMatchTest.Peer observer, int uid, String state) {
        int from = observer.history.size();
        for (int i=0; i<40; i++) {
            observer.send(cn.salasasa.platform.SalasasaProtocol.friends());
            ctx.waitTicks(3);
            if (observer.history.stream().skip(from).filter(p -> p.has("friend_list"))
                    .flatMap(p -> p.getAsJsonArray("friend_list").asList().stream()).map(e -> e.getAsJsonObject())
                    .anyMatch(friend -> friend.get("user_id").getAsInt()==uid && friend.get("state").getAsString().equals(state))) return;
        }
        throw new AssertionError("Authenticated external observer did not see " + state);
    }
}
