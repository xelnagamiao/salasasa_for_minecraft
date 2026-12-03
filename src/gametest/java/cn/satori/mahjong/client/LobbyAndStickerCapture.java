package cn.satori.mahjong.client;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.SalasasaProtocol;
import cn.salasasa.platform.TurtleSticker;
import com.google.gson.*;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.language.I18n;
import org.lwjgl.glfw.GLFW;
import static cn.satori.mahjong.client.SalasasaClientCapture.*;

/** Room password + navigation and four live recipients plus a signed-in spectating friend on the native platform. */
final class LobbyAndStickerCapture {
    static void browse(ClientGameTestContext ctx, PlatformMatchTest.Peer host) {
        var c = SalasasaClient.INSTANCE;
        for (String branch : List.of("match", "watch", "friends", "records")) {
            ctx.runOnClient(mc -> click(mc, I18n.get("salasasa.rooms." + branch)));
            ctx.waitFor(mc -> !(mc.screen instanceof SalasasaScreen));
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
            waitPage(ctx, SalasasaClient.Page.ROOMS);
        }
        for (boolean locked : List.of(false, true)) {
            String name = locked ? "密码验证桌" : "公开验证桌";
            var create = LobbyRules.createGuobiao(name,"beginner","dongfeng");
            create.addProperty("password", locked ? "test-local-only" : "");
            host.send(create);
            ctx.waitFor(mc -> host.history.stream().anyMatch(p -> p.has("room_info") &&
                    name.equals(SalasasaClient.str(p.getAsJsonObject("room_info"),"room_name",""))));
            String id = host.history.stream().filter(p -> p.has("room_info")).map(p -> p.getAsJsonObject("room_info"))
                    .filter(room -> name.equals(SalasasaClient.str(room,"room_name",""))).findFirst().orElseThrow().get("room_id").getAsString();
            ctx.runOnClient(mc -> c.send(SalasasaProtocol.rooms()));
            ctx.waitFor(mc -> visible(mc,name));
            ctx.runOnClient(mc -> {
                if (mc.screen.children().stream().anyMatch(EditBox.class::isInstance))
                    throw new AssertionError("Password field occupied the public list");
                var nav = List.of("match","watch","friends","records").stream()
                        .map(k -> buttons(mc).stream().filter(b -> b.getMessage().getString()
                                .equals(I18n.get("salasasa.rooms."+k))).findFirst().orElseThrow()).toList();
                if (nav.stream().map(b -> b.getY()).distinct().count() != 1) throw new AssertionError("Top navigation split");
                int bottom = buttons(mc).stream().mapToInt(b -> b.getY()).max().orElseThrow();
                if (buttons(mc).stream().filter(b -> b.getY() == bottom).count() != 2) throw new AssertionError("Footer count");
            });
            ctx.takeScreenshot(locked ? "clip-room-list-locked" : "clip-room-list-open");
            ctx.runOnClient(mc -> click(mc,name));
            if (locked) {
                ctx.waitFor(mc -> mc.screen instanceof RoomPasswordScreen);
                ctx.runOnClient(mc -> {
                    if (!(mc.screen.getFocused() instanceof SecretEditBox) || buttons(mc).stream()
                            .anyMatch(b -> b.active && b.getMessage().getString().equals(I18n.get("salasasa.rooms.join"))))
                        throw new AssertionError("Empty password or initial keyboard focus");
                });
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
                waitPage(ctx, SalasasaClient.Page.ROOMS);
                ctx.runOnClient(mc -> click(mc,name));
                ctx.getInput().typeChars("wrong");
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
                ctx.waitFor(mc -> mc.screen instanceof RoomPasswordScreen && !c.message.isBlank());
                ctx.takeScreenshot("clip-room-password-rejected");
                ctx.runOnClient(mc -> ((EditBox)mc.screen.getFocused()).setValue("test-local-only"));
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
            }
            waitPage(ctx, SalasasaClient.Page.ROOM);
            if (!id.equals(ctx.computeOnClient(mc -> c.room.get("room_id").getAsString())))
                throw new AssertionError("Wrong room joined");
            ctx.takeScreenshot(locked ? "clip-room-password-joined" : "clip-room-joined");
            ctx.runOnClient(mc -> click(mc,I18n.get("salasasa.ui.leave_room")));
            waitPage(ctx, SalasasaClient.Page.ROOMS);
            int from = host.history.size();
            host.send(SalasasaProtocol.leave(id));
            ctx.waitFor(mc -> host.history.stream().skip(from).anyMatch(p ->
                    SalasasaClient.str(p,"type","").contains("leave_room") && SalasasaClient.flag(p,"success")));
        }
    }

    static void stickers(ClientGameTestContext ctx, List<PlatformMatchTest.Peer> peers, String game) {
        ctx.runOnClient(mc -> click(mc,I18n.get("salasasa.sticker.open")));
        ctx.waitFor(mc -> visible(mc,I18n.get("salasasa.sticker.choose",9)));
        ctx.takeScreenshot("clip-sticker-picker-nine");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_3);
        for (var peer : peers) ctx.waitFor(mc -> peer.history.stream().anyMatch(p ->
                p.has("sticker_info") && "turtle/3".equals(SalasasaClient.str(p.getAsJsonObject("sticker_info"),"sticker",""))));
        ctx.takeScreenshot("clip-sticker-own-seat");
        ctx.runOnClient(mc -> click(mc,I18n.get("salasasa.sticker.open")));
        ctx.getInput().pressKey(GLFW.GLFW_KEY_1);
        ctx.waitFor(mc -> visible(mc,I18n.get("salasasa.sticker.choose",9)));
        ctx.takeScreenshot("clip-sticker-cooldown");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitFor(mc -> !visible(mc,I18n.get("salasasa.sticker.choose",9)) && mc.screen instanceof SalasasaScreen);
        for (int i=0;i<3;i++) peers.get(i).send(TurtleSticker.request(game,5+i));
        ctx.waitFor(mc -> peers.getLast().history.stream().filter(p -> p.has("sticker_info"))
                .map(p -> p.getAsJsonObject("sticker_info").get("player_index").getAsInt()).distinct().count()==4);
        ctx.takeScreenshot("clip-stickers-other-seats");
        if (peers.getLast().history.stream().filter(p -> p.has("sticker_info")).anyMatch(p ->
                "turtle/1".equals(SalasasaClient.str(p.getAsJsonObject("sticker_info"),"sticker",""))))
            throw new AssertionError("Attempt during cooldown reached watcher");
    }
}
