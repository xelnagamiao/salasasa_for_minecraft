package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import java.util.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.gui.components.Button;
import static cn.satori.mahjong.client.SalasasaClientCapture.*;

final class QuickControlsCapture {
    private static final int[] TILES = {13,19,13,18,17,16,21,22,23,24,25,26,51};

    static void run(ClientGameTestContext ctx, CaptureRoomService platform) {
        var c = SalasasaClient.INSTANCE;
        ctx.runOnClient(mc -> {
            c.online = true;
            c.authenticate(SalasasaProtocol.register("qa@example.invalid","table_guest","qatest12","qatest12"));
        });
        ctx.waitFor(mc -> c.userId > 10);
        ctx.runOnClient(mc -> {
            var snapshot = CurrentWaitCapture.packet("guobiao",TILES,28,true,false);
            var game = snapshot.getAsJsonObject("game_info");
            game.addProperty("pointer_tips",true);
            game.addProperty("max_round",1);
            var discards = new JsonArray(); discards.add(13);
            game.getAsJsonArray("players_info").get(1).getAsJsonObject().add("discard_tiles",discards);
            c.onGame(snapshot);
            ask(c, 1, "cut");
        });
        ctx.waitTicks(90);
        List<Button> copies=ctx.computeOnClient(mc -> copies(mc));
        if(copies.size()!=2)throw new AssertionError("Expected two 3m tiles");
        int index=0;
        for(Button b:copies) {
            int x=b.getX()+b.getWidth()/2, y=b.getY()+b.getHeight()/2;
            String selected=index++ == 0 ? "hand-0-0" : "hand-0-2";
            ctx.getInput().setCursorPos(ctx.computeOnClient(mc -> x*(double)mc.getWindow().getScreenWidth()/mc.screen.width),
                    ctx.computeOnClient(mc -> y*(double)mc.getWindow().getScreenHeight()/mc.screen.height));
            ctx.waitTicks(2);
            ctx.runOnClient(mc -> {
                c.board.hover(x,y,mc.screen.width,mc.screen.height);
                int primary=0, matched=0;
                for(var tile:c.board.tiles()){
                    int style=c.board.presentation.style(tile);
                    if((style&PlayHints.POINTER)!=0){primary++; if(!tile.key().equals(selected)) throw new AssertionError(tile.key());}
                    if((style&PlayHints.MATCH)!=0) {matched++; if(tile.face()!=PlayBoard.face(13)) throw new AssertionError("Wrong matching face");}
                }
                if(primary!=1 || matched!=2) throw new AssertionError("Duplicate hover "+primary+" / "+matched);
            });
            ctx.takeScreenshot("hover-"+selected);
        }
        int[] previous = null;
        for (int slot=0; slot<2; slot++) {
            String key = slot == 0 ? "hand-0-0" : "hand-0-2";
            int[] xy = ctx.computeOnClient(mc -> {
                float rotation = cn.satori.mahjong.protocol.TableOrientation.sceneDegrees(c.board.viewer,SeatedCamera.direction());
                var tile = HandTilePicker.project(c.pos,rotation,c.board.tiles(),0,mc.screen.width,mc.screen.height)
                        .stream().filter(r -> r.tile().key().equals(key)).findFirst().orElseThrow();
                return new int[]{(tile.left()+tile.right())/2,(tile.top()+tile.bottom())/2};
            });
            for(int frame=0;frame<12;frame++) {
                int x= previous==null ? xy[0] : previous[0] + (xy[0]-previous[0])*Math.min(frame,5)/5;
                int y= previous==null ? xy[1] : previous[1] + (xy[1]-previous[1])*Math.min(frame,5)/5;
                ctx.getInput().setCursorPos(ctx.computeOnClient(mc -> x*(double)mc.getWindow().getScreenWidth()/mc.screen.width),
                        ctx.computeOnClient(mc -> y*(double)mc.getWindow().getScreenHeight()/mc.screen.height));
                frames(ctx,"duplicate-pointer",slot*12+frame,slot*12+frame+1);
            }
            ctx.runOnClient(mc -> {
                c.board.hover(xy[0],xy[1],mc.screen.width,mc.screen.height);
                var picked=c.board.tiles().stream().filter(t -> (c.board.presentation.style(t)&PlayHints.POINTER)!=0).toList();
                if(picked.size()!=1 || !picked.getFirst().key().equals(key))throw new AssertionError("World hover missed "+key);
            });
            previous=xy;
        }
        int[] hit=previous;
        ctx.runOnClient(mc -> {
            var board = c.board;
            var scene = board.scene();
            long now = scene.now();
            var current = List.copyOf(board.tiles());
            var center = scene.center(now);
            var stale = current.stream().map(tile -> tile.key().equals("hand-0-2")
                    ? tile.pose(tile.x(), tile.y(), tile.z(), tile.yaw(), tile.pitch(), PlayBoard.face(19))
                    : tile).toList();
            // Project the preceding animation frame while the private hand and its prompt are current.
            var frameId = UUID.randomUUID();
            scene.updateProjected(frameId, 1, stale, center, null, null, new JsonArray(), now, true);
            if (!board.clickHand(hit[0], hit[1], mc.screen.width, mc.screen.height)
                    || !board.canChooseHand(2) || !platform.actions.isEmpty())
                throw new AssertionError("A stale 9m in the current 3m slot consumed the discard prompt");
            scene.updateProjected(frameId, 2, current, center, null, null, new JsonArray(), now, true);
            if(!c.board.clickHand(hit[0],hit[1],mc.screen.width,mc.screen.height)) throw new AssertionError("World click missed");
        });
        requireAction(ctx,platform,"TileId",13,"cutIndex",1);
        ctx.runOnClient(mc -> {
            ask(c,2,"buhua","cut");
        });
        requireAction(ctx,platform,"action","buhua","targetTile",51);
        ctx.runOnClient(mc -> {
            ask(c,3,"hu_self","cut");
            press(mc,toggle(mc,"win"));
        });
        requireAction(ctx,platform,"action","hu_self",null,null);
        ctx.runOnClient(mc -> {
            ask(c,4,"cut");
            press(mc,toggle(mc,"cut"));
        });
        requireAction(ctx,platform,"TileId",28,"cutClass",true);
        ctx.runOnClient(mc -> press(mc,toggle(mc,"sort")));
        ctx.takeScreenshot("game-quick-controls");
        ctx.runOnClient(mc -> {
            int[] riichiHand = TILES.clone();
            riichiHand[0] = 105;
            riichiHand[1] = 15;
            c.onGame(CurrentWaitCapture.packet("riichi",riichiHand,28,true,false));
            var prompt = new JsonObject();
            var handAsk = new JsonObject();
            handAsk.addProperty("player_index", 0);
            handAsk.addProperty("action_tick", 5);
            handAsk.add("action_list", new Gson().toJsonTree(List.of("cut")));
            handAsk.add("forbidden_cut_tiles", new Gson().toJsonTree(List.of(15)));
            prompt.add("ask_hand_action_info", handAsk);
            c.onGame(prompt);
            if (c.board.canChooseHand(0) || c.board.canChooseHand(1) || !c.board.canChooseHand(2))
                throw new AssertionError("Kuikae must disable both red and normal fives");
            if(buttons(mc).stream().anyMatch(b->b.getMessage().getString().contains(I18n.get("salasasa.auto.flower"))))
                throw new AssertionError("Flower action offered in riichi");
            c.spectator=true; c.show(SalasasaClient.Page.GAME);
            if(buttons(mc).stream().anyMatch(b->b.getMessage().getString().contains(I18n.get("salasasa.auto.sort"))))
                throw new AssertionError("Spectator can make auto decisions");
        });
    }

    private static List<Button> copies(Minecraft mc) {
        return buttons(mc).stream().filter(b->b.getMessage().getString().equals(PlayBoard.label(13))).toList();
    }
    private static Button toggle(Minecraft mc,String key) {
        return buttons(mc).stream().filter(b->b.getMessage().getString().endsWith(I18n.get("salasasa.auto."+key)))
                .findFirst().orElseThrow();
    }
    private static void ask(SalasasaClient c,int tick,String... actions) {
        JsonObject p=new JsonObject(), a=new JsonObject();
        p.addProperty("type","gamestate/GB/ask_hand_action"); p.add("ask_hand_action_info",a);
        a.addProperty("player_index",0); a.addProperty("action_tick",tick);
        a.addProperty("deal_tile_type","deal_tile"); a.add("action_list",new Gson().toJsonTree(actions));
        c.onGame(p);
    }
    private static void requireAction(ClientGameTestContext ctx,CaptureRoomService platform,
                                      String k,Object v,String k2,Object v2) {
        ctx.waitFor(mc -> !platform.actions.isEmpty(),100);
        var action=platform.actions.remove();
        if(!String.valueOf(v).equals(action.get(k).getAsString()) ||
                k2!=null && !String.valueOf(v2).equals(action.get(k2).getAsString()))
            throw new AssertionError("Wrong wire action: "+action);
    }
}
