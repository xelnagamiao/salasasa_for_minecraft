package cn.satori.mahjong.client;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.language.I18n;
import org.lwjgl.glfw.GLFW;
import static cn.satori.mahjong.client.SalasasaClientCapture.*;

/** Lose the optional real platform connection mid-turn while the MC rules host remains online. */
final class LocalExtrasCapture {
    static void signIn(ClientGameTestContext ctx) {
        URI destination=URI.create(System.getProperty("salasasa.qaAccountEndpoint"));
        if (!destination.getHost().equals("127.0.0.1") || destination.getPort() == 8081)
            throw new AssertionError("Isolated local service required");
        System.setProperty("salasasa.endpoint",destination.toString());
        var c=SalasasaClient.INSTANCE;
        try {
            var account=JsonParser.parseString(Files.readString(Path.of(System.getProperty("salasasa.probeAccount"))))
                    .getAsJsonArray().get(0).getAsJsonObject();
            ctx.runOnClient(mc->click(mc,c.accountLabel()));
            waitPage(ctx,SalasasaClient.Page.LOGIN);
            ctx.runOnClient(mc->{
                var boxes=mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
                boxes.get(0).setValue(account.get("name").getAsString());
                boxes.get(1).setValue(account.get("password").getAsString());
                click(mc,"登录");
            });
            ctx.waitFor(mc->c.page==SalasasaClient.Page.SEAT && c.userId>0 && SalasasaClient.flag(c.seat,"bound"));
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    static void dropAccountAndSendSticker(ClientGameTestContext ctx) {
        var c=SalasasaClient.INSTANCE;
        String game=ctx.computeOnClient(mc->c.board.id);
        ctx.waitFor(mc->buttons(mc).stream().anyMatch(b->b.active && b.getY()==mc.screen.height-24));
        ctx.runOnClient(mc->{
            if(c.online || c.userId<=0 || c.socket==null)throw new AssertionError("Not a signed-in local game");
            c.socket.close();
        });
        ctx.waitFor(mc->c.userId==0 && c.socket==null);
        ctx.runOnClient(mc->{
            if(c.page!=SalasasaClient.Page.GAME || !c.board.active || !c.board.id.equals(game) ||
                    buttons(mc).stream().noneMatch(b->b.active && b.getY()==mc.screen.height-24))
                throw new AssertionError("An optional platform disconnect erased the local hand or discard prompt");
            click(mc,I18n.get("salasasa.sticker.open"));
        });
        ctx.getInput().pressKey(GLFW.GLFW_KEY_RIGHT);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_DOWN);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitTicks(4);
        ctx.takeScreenshot("clip-local-account-lost-sticker");
        ctx.runOnClient(mc->{
            if(buttons(mc).stream().noneMatch(b->b.active && b.getY()==mc.screen.height-24))
                throw new AssertionError("A cosmetic action consumed the discard prompt");
        });
    }
}
