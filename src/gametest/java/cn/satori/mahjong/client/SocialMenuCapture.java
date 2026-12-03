package cn.satori.mahjong.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import java.io.*;
import java.nio.file.*;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

/** Render actual transfer and non-Minecraft friend-consent messages captured on isolated servers. */
final class SocialMenuCapture {
    static void run(ClientGameTestContext ctx, Path input) {
        JsonObject fixture;
        try (var reader = Files.newBufferedReader(input)) {
            fixture=JsonParser.parseReader(reader).getAsJsonObject();
        } catch(IOException e) { throw new UncheckedIOException(e); }
        var c=SalasasaClient.INSTANCE;
        var transfer=fixture.getAsJsonObject("transfer");
        ctx.runOnClient(mc->{
            c.userId=transfer.get("uid").getAsInt();
            c.receive(transfer.getAsJsonObject("before"));
            if(!c.tools.host())throw new AssertionError("Expected old room owner");
            c.show(SalasasaClient.Page.ROOM);
        });
        String slug="46-transfer-host";
        frames(ctx,slug,0,6);
        ctx.runOnClient(mc->click(mc,"房间管理"));
        ctx.runOnClient(mc->click(mc,"3 号位"));
        frames(ctx,slug,6,17);
        ctx.runOnClient(mc->{
            click(mc,"将房主转让给 ");
            c.receive(transfer.getAsJsonObject("after"));
            if(c.tools.host() || c.room.get("host_user_id").getAsInt()!=transfer.get("target").getAsInt())
                throw new AssertionError("Authentic room refresh did not transfer the host");
            c.show(SalasasaClient.Page.ROOM);
        });
        frames(ctx,slug,17,32);
        var watch=fixture.getAsJsonObject("watch");
        ctx.runOnClient(mc->{
            c.board.clear();c.tools.clearGame();c.room=new JsonObject();c.online=false;c.spectator=false;
            c.userId=watch.get("uid").getAsInt();
            c.onGame(watch.getAsJsonObject("game"));
        });
        slug="47-platform-friend-consent";
        frames(ctx,slug,0,4);
        ctx.runOnClient(mc->c.receive(watch.getAsJsonObject("request")));
        frames(ctx,slug,4,9);
        ctx.runOnClient(mc->click(mc,"观战申请 ("));
        ctx.runOnClient(mc->click(mc,"观战申请与观众"));
        frames(ctx,slug,9,20);
        ctx.runOnClient(mc->{
            click(mc,"同意 ");
            c.receive(watch.getAsJsonObject("accepted"));
            c.receive(watch.getAsJsonObject("viewers"));
            if(!c.tools.requests.isEmpty() || c.tools.viewers.size()!=1)
                throw new AssertionError("Viewer list did not confirm the accepted request");
        });
        frames(ctx,slug,20,32);
    }
}
