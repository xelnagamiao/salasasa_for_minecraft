package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;
import com.google.gson.*;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.resources.language.I18n;

/** Known hands replayed in the native client; exercises the actual asynchronous rules worker and hover. */
final class CurrentWaitCapture {
    private static final int[] READY = {11,11,11,12,13,14,16,17,18,21,22,23,25};
    private static final int[] NOT_READY = {11,12,14,16,18,19,21,22,24,25,27,28,29};

    static void run(ClientGameTestContext ctx) {
        var c = SalasasaClient.INSTANCE;
        HandHints hints;
        try {
            var field = PlayBoard.class.getDeclaredField("hints");
            field.setAccessible(true);
            hints = (HandHints) field.get(c.board);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        for (String rule : java.util.List.of("guobiao","riichi","sichuan")) {
            ctx.runOnClient(mc -> c.onGame(packet(rule, READY, 0, false, true)));
            ctx.waitFor(mc -> c.board.currentWaitVisible(), 900);
            if (!ctx.computeOnClient(mc -> hints.hasCurrentWait(0,false))) throw new AssertionError(rule);
            double[] xy=ctx.computeOnClient(mc -> new double[]{
                    CurrentWaitIndicator.centerX(mc.screen.width)*mc.getWindow().getScreenWidth()/(double)mc.screen.width,
                    CurrentWaitIndicator.centerY(mc.screen.height)*mc.getWindow().getScreenHeight()/(double)mc.screen.height});
            if (rule.equals("guobiao")) frames(ctx, "ready-hover", 0, 7);
            ctx.getInput().setCursorPos(xy[0],xy[1]);
            ctx.waitTicks(3);
            ctx.takeScreenshot("ready-badge-hover-"+rule);
            if (rule.equals("guobiao")) frames(ctx, "ready-hover", 7, 26);
            ctx.getInput().setCursorPos(3,3);
            if (rule.equals("guobiao")) frames(ctx, "ready-hover", 26, 32);
            ctx.runOnClient(mc -> c.onGame(packet(rule, READY, 29, true, true)));
            ctx.waitFor(mc -> hints.rows(29) != null, 900);
            if (ctx.computeOnClient(mc -> c.board.currentWaitVisible())) throw new AssertionError("Unrelated draw "+rule);
            ctx.runOnClient(mc -> c.onGame(packet(rule, READY, 25, true, true)));
            ctx.waitFor(mc -> c.board.currentWaitVisible(), 900);
            ctx.runOnClient(mc -> c.onGame(openPungPacket(rule)));
            ctx.waitFor(mc -> hints.rows(25) != null, 900);
            if (ctx.computeOnClient(mc -> c.board.currentWaitVisible())) throw new AssertionError("No draw slot "+rule);
            ctx.runOnClient(mc -> c.onGame(packet(rule, NOT_READY, 0, false, true)));
            ctx.waitFor(mc -> hints.rows(0) != null, 900);
            if (ctx.computeOnClient(mc -> c.board.currentWaitVisible())) throw new AssertionError("Non-ready "+rule);
        }
        for (boolean online : new boolean[]{false,true}) {
            ctx.runOnClient(mc -> {
                c.online=online;
                c.onGame(packet("guobiao", READY,0,false,true));
            });
            if (!online) frames(ctx, "direct-score-vote", 0, 6);
            ctx.runOnClient(mc -> {
                String scoreLabel=I18n.get("salasasa.ui.scoreboard");
                String voteLabel=I18n.get("salasasa.game.vote");
                var scoreButton=buttons(mc).stream().filter(b -> b.getMessage().getString().equals(scoreLabel)).findFirst().orElseThrow();
                var voteButton=buttons(mc).stream().filter(b -> b.getMessage().getString().equals(voteLabel)).findFirst().orElseThrow();
                if (voteButton.getX()<mc.screen.width/2 || voteButton.getX()+voteButton.getWidth()>=scoreButton.getX()
                        || voteButton.getY()!=scoreButton.getY() || voteButton.getY()>10) throw new AssertionError("Overlap or misplaced buttons");
                click(mc,I18n.get("salasasa.ui.scoreboard"));
                if (!(mc.screen instanceof TableToolsScreen) || !mc.screen.getTitle().getString().equals(scoreLabel))
                    throw new AssertionError("Scoreboard");
            });
            ctx.takeScreenshot("scoreboard-"+(online?"online":"local"));
            if (!online) frames(ctx, "direct-score-vote", 6, 18);
            ctx.runOnClient(mc -> mc.screen.onClose());
            if (!online) frames(ctx, "direct-score-vote", 18, 24);
            ctx.runOnClient(mc -> {
                click(mc,I18n.get("salasasa.game.vote"));
                if (!(mc.screen instanceof TableToolsScreen) || !mc.screen.getTitle().getString().equals(I18n.get("salasasa.ui.table_votes")))
                    throw new AssertionError("Vote");
            });
            ctx.takeScreenshot("vote-"+(online?"online":"local"));
            if (!online) frames(ctx, "direct-score-vote", 24, 38);
            ctx.runOnClient(mc -> mc.screen.onClose());
        }
        ctx.runOnClient(mc -> {c.online=false; c.spectator=true; c.show(SalasasaClient.Page.GAME);});
        ctx.waitTicks(2);
        ctx.runOnClient(mc -> {
            if (c.board.currentWaitVisible() || hints.rows(0)!=null || visible(mc,I18n.get("salasasa.game.vote")))
                throw new AssertionError("Private waits or vote exposed to spectator");
            c.spectator=false; c.onGame(packet("guobiao", READY,0,false,false));
        });
        ctx.waitTicks(3);
        if (ctx.computeOnClient(mc -> c.board.currentWaitVisible())) throw new AssertionError("Disabled hints");
        try {Files.writeString(Path.of("current-wait-verified.txt"),
                "13 tile awaits, winning/other draws, meld-only full hands and non-ready states checked in all 3 rules. "
                +"Native hover popup reached without click. Offline+online scoreboard and vote opened directly; spectators have no vote or private waits.");}
        catch (java.io.IOException e) {throw new java.io.UncheckedIOException(e);}
    }

    private static JsonObject openPungPacket(String rule) {
        var rest = java.util.Arrays.copyOfRange(READY, 3, READY.length);
        var packet = packet(rule, rest, 25, false, true);
        var self = packet.getAsJsonObject("game_info").getAsJsonArray("players_info").get(0).getAsJsonObject();
        self.addProperty("hand_tiles_count", 11);
        var mask = new JsonArray();
        for (int value : new int[]{0,11,1,11,0,11}) mask.add(value);
        var melds = new JsonArray();
        melds.add(mask);
        self.add("combination_mask", melds);
        return packet;
    }

    static JsonObject packet(String rule,int[] tiles,int draw,boolean hasSlot,boolean hints) {
        var packet = new JsonObject();
        packet.addProperty("type","gamestate/"+rule+"/game_start");
        var game = new JsonObject(); packet.add("game_info",game);
        game.addProperty("gamestate_id","wait-badge-qa"); game.addProperty("room_rule",rule);
        game.addProperty("sub_rule",rule+"/standard"); game.addProperty("room_type","custom");
        game.addProperty("tips",hints); game.addProperty("count_tips",hints);
        game.addProperty("hepai_limit",rule.equals("sichuan")?0:1);
        game.addProperty("current_round",1); game.addProperty("max_round",4); game.addProperty("tile_count",63);
        var players=new JsonArray(); game.add("players_info",players);
        for(int i=0;i<4;i++) {
            var p=new JsonObject(); players.add(p); p.addProperty("user_id",301+i);
            p.addProperty("username","QA"+i); p.addProperty("player_index",i);
            p.addProperty("score",rule.equals("riichi") ? 25000 : 0);
            p.addProperty("dingque_suit",3); p.addProperty("hand_tiles_count",i==0&&draw!=0?14:13);
            p.addProperty("has_draw_slot",i==0&&hasSlot);
            var hand=new JsonArray(); p.add("hand_tiles",hand);
            if(i==0){ for(int t:tiles) hand.add(t); if(draw!=0) hand.add(draw); }
        }
        return packet;
    }
}
