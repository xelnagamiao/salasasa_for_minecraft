package cn.satori.mahjong.client;

import com.google.gson.*;
import java.util.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import static cn.satori.mahjong.client.SalasasaClientCapture.*;

/** Replay both the platform's combined event and the local table's two messages in all four real cameras. */
final class OpeningFlowerCapture {
    private static final Gson JSON = new Gson();
    private static final int[] ORIGINAL = {11,12,13,14,15,16,21,22,23,24,25,31,51};

    static void run(ClientGameTestContext ctx) {
        var c=SalasasaClient.INSTANCE;
        for (boolean combined : List.of(false,true)) for (int view=0;view<4;view++) {
            int viewer=view;
            String stem=(combined?"platform":"local")+"-"+viewer;
            ctx.runOnClient(mc -> {
                var packet = CurrentWaitCapture.packet("guobiao", ORIGINAL,0,false,false);
                var info = packet.getAsJsonObject("game_info");
                info.addProperty("view_player_index",viewer);
                info.addProperty("tile_count",91);
                var seats=info.getAsJsonArray("players_info");
                for (int i=0;i<4;i++) {
                    var p=seats.get(i).getAsJsonObject();
                    p.addProperty("hand_tiles_count",i==0?14:13);
                    var tiles=new JsonArray();
                    if (viewer==i) {
                        for (int tile : ORIGINAL) tiles.add(tile);
                        if(i==0) tiles.add(33);
                    }
                    p.add("hand_tiles",tiles);
                }
                c.onGame(packet);
                for (int actor=0;actor<2;actor++) {
                    var flower=new JsonObject();
                    flower.addProperty("buhua_tile",51);
                    var draw=new JsonObject();
                    if(actor==viewer) draw.addProperty("deal_tile",23);
                    draw.addProperty("tile_count",90-actor);
                    if(combined) {
                        for (var e : draw.entrySet()) flower.add(e.getKey(),e.getValue());
                        action(c,actor,List.of("buhua","deal_buhua_tile"),flower);
                    } else {
                        draw.addProperty("opening_buhua",true);
                        action(c,actor,List.of("buhua"),flower);
                        action(c,actor,List.of("deal_buhua_tile"),draw);
                    }
                }
                var ask=new JsonObject();
                ask.addProperty("player_index",0);
                ask.addProperty("opening_buhua_complete",true);
                ask.addProperty("remain_tiles",89);
                ask.addProperty("action_tick",7);
                ask.add("action_list",JSON.toJsonTree(viewer==0?List.of("cut"):List.of()));
                var frame=new JsonObject(); frame.add("ask_hand_action_info",ask);
                c.onGame(frame);
            });
            ctx.waitTicks(24);
            ctx.runOnClient(mc -> {
                var tiles=c.board.tiles();
                for (int seat=0;seat<4;seat++){
                    String prefix="hand-"+seat+"-";
                    var hand=tiles.stream().filter(t->t.key().startsWith(prefix)).toList();
                    if(hand.size()!=(seat==0?14:13) || hand.stream().anyMatch(t->t.key().endsWith("-drawn"))!=(seat==0))
                        throw new AssertionError(stem+" seat "+seat+" hand "+hand.stream().map(t->t.key()).toList());
                    if(seat!=viewer && hand.stream().anyMatch(t->t.face()!=37))throw new AssertionError("Private hand leaked");
                }
                if(tiles.stream().anyMatch(t->t.key().startsWith("river-")) || tiles.stream().filter(t->t.key().startsWith("flower-")).count()!=2)
                    throw new AssertionError("Unplayed first discard or incorrect flowers");
                long enabled = buttons(mc).stream().filter(b->b.getY()==mc.screen.height-24 && b.active).count();
                if(enabled!=(viewer==0?14:0))throw new AssertionError("Premature discard from seat "+viewer);
            });
            ctx.takeScreenshot("clip-opening-flower-"+stem);
        }
    }

    private static void action(SalasasaClient c,int actor,List<String> words,JsonObject data){
        data.addProperty("action_player",actor);
        data.add("action_list",JSON.toJsonTree(words));
        var msg=new JsonObject(); msg.add("do_action_info",data); c.onGame(msg);
    }
}
