package cn.satori.mahjong.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Production menus, driven by recorded responses from isolated Salasasa accounts and matches. */
final class TableToolsCapture {
    static void run(ClientGameTestContext ctx, Path fixture) {
        JsonObject data;
        try (var reader = Files.newBufferedReader(fixture)) {
            data = JsonParser.parseReader(reader).getAsJsonObject();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        var c = SalasasaClient.INSTANCE;
        ctx.runOnClient(mc -> {
            c.userId = data.get("uid").getAsInt();
            c.receive(data.getAsJsonObject("room"));
            c.show(SalasasaClient.Page.ROOM);
        });
        String room = "42-room-admin", profile = "43-public-profile", score = "44-match-ledger", vote = "45-pause-vote";
        frames(ctx,room,0,6);
        click(ctx,"房间管理"); frames(ctx,room,6,16);
        click(ctx,"2 号位"); frames(ctx,room,16,32);
        ctx.runOnClient(mc -> mc.screen.onClose());
        click(ctx,"1 号位"); frames(ctx,profile,0,8); click(ctx,"查看公开资料");
        ctx.runOnClient(mc -> {
            JsonObject response = data.getAsJsonObject("profile").deepCopy();
            response.addProperty("data_request_id",c.tools.profileRequest);
            c.receive(response);
            if (c.tools.profile.isEmpty()) throw new AssertionError("Missing authorized profile response");
        });
        frames(ctx,profile,8,32);
        ctx.runOnClient(mc -> {
            c.online = false; c.spectator = false;
            for (var p : data.getAsJsonArray("game")) c.onGame(p.getAsJsonObject());
            if (c.tools.ledger.hands().isEmpty()) throw new AssertionError("No historical settlements");
        });
        frames(ctx,score,0,6); click(ctx,"计分板"); frames(ctx,score,6,32);
        ctx.runOnClient(mc -> mc.screen.onClose()); click(ctx,"投票");
        frames(ctx,vote,0,7);
        // The production action endpoint is not connected during replay.
        // Show the server transition through the production receiver without starting a second vote.
        ctx.runOnClient(mc -> c.onGame(data.getAsJsonObject("voting"))); frames(ctx,vote,7,20);
        ctx.runOnClient(mc -> c.onGame(data.getAsJsonObject("paused"))); frames(ctx,vote,20,32);
    }
    private static void click(ClientGameTestContext c,String label) {
        c.runOnClient(mc -> SalasasaClientCapture.click(mc,label));
    }
    private static void frames(ClientGameTestContext c,String slug,int first,int last) {
        SalasasaClientCapture.frames(c,slug,first,last);
    }
}
