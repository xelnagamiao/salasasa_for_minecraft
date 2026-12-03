package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene.Tile;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Plays each recipient's actual local arbitration events, then reconnects from its private snapshot. */
final class RobbedKongViewsCapture {
    static void run(ClientGameTestContext ctx, Path dir) {
        var c=SalasasaClient.INSTANCE;
        MixedSeatCapture.prepareCamera(ctx,c);
        ctx.getInput().setCursorPos(2,2);
        try(var out=Files.newBufferedWriter(Path.of("robbed-kong-views.jsonl"))) {
            for(String preset:List.of("sichuan","sichuan_exchange")) {
                for(String result:List.of("robbed","passed")) {
                    String name=preset+"-"+result;
                    var rows=Files.readAllLines(dir.resolve(name+".jsonl")).stream()
                            .map(s->JsonParser.parseString(s).getAsJsonObject()).toList();
                    for(int viewer:List.of(0,1,3)) {
                        var privateRows=rows.stream().filter(r->r.get("viewer").getAsInt()==viewer).toList();
                        var before=privateRows.getFirst().getAsJsonObject("packet");
                        var after=privateRows.getLast().getAsJsonObject("packet");
                        ctx.runOnClient(mc->{c.board.clear();c.onGame(before);});
                        settle(ctx,c,viewer);
                        capture(ctx,name,viewer,"before");
                        int step=0;
                        int frame=0;
                        boolean film=viewer==0 && preset.equals("sichuan") && Boolean.getBoolean("salasasa.filmKongViews");
                        if(film){SalasasaClientCapture.frames(ctx,"kong-"+name,0,8);frame=8;}
                        for(var r:privateRows) {
                            if(!r.get("stage").getAsString().equals("wire"))continue;
                            var p=r.getAsJsonObject("packet");
                            ctx.runOnClient(mc->c.onGame(p));
                            if(film){
                                SalasasaClientCapture.frames(ctx,"kong-"+name,frame,frame+10);
                                frame+=10;
                            }
                            settle(ctx,c,viewer);
                            if(p.has("show_result_info") || p.has("do_action_info") && p.getAsJsonObject("do_action_info").has("combination_mask"))
                                capture(ctx,name,viewer,"event-"+(++step));
                        }
                        var live=ctx.computeOnClient(mc->verify(c,after,viewer,result));
                        capture(ctx,name,viewer,"live");
                        ctx.runOnClient(mc->{c.board.clear();c.onGame(after);});
                        settle(ctx,c,viewer);
                        var cold=ctx.computeOnClient(mc->verify(c,after,viewer,result));
                        check(live.equals(cold),"Reconnected view diverged: "+name+" / "+viewer+" "+live+" "+cold);
                        capture(ctx,name,viewer,"rejoined");
                        live.addProperty("case",name);
                        live.addProperty("viewer",viewer);
                        out.write(live.toString());out.newLine();out.flush();
                    }
                }
            }
        } catch(IOException e) {throw new UncheckedIOException(e);}
    }

    private static void capture(ClientGameTestContext ctx,String name,int viewer,String step) {
        ctx.takeScreenshot("kong-"+name+"-view-"+viewer+"-"+step);
    }

    private static void settle(ClientGameTestContext ctx,SalasasaClient c,int seat) {
        ctx.waitFor(mc->c.board.active && c.board.viewer==seat && !c.board.scene().animating(c.board.scene().now()),400);
        ctx.waitTicks(3);
    }

    private static JsonObject verify(SalasasaClient c,JsonObject packet,int viewer,String result) {
        var info=packet.getAsJsonObject("game_info");
        var all=c.board.tiles();
        var center=c.board.scene().center(c.board.scene().now());
        var handCounts=new JsonArray();
        var scores=new JsonArray();
        for(var element:info.getAsJsonArray("players_info")) {
            var p=element.getAsJsonObject();int seat=p.get("player_index").getAsInt();
            var hands=all.stream().filter(t->t.seat()==seat && t.key().startsWith("hand-")).toList();
            check(hands.size()==p.get("hand_tiles_count").getAsInt(),"Wrong physical tile count, seat "+seat+": "+hands.size()+" / "+p.get("hand_tiles_count"));
            if(seat==viewer) {
                var expected=p.getAsJsonArray("hand_tiles").asList().stream().map(e->PlayBoard.face(e.getAsInt())).sorted().toList();
                check(expected.equals(hands.stream().map(Tile::face).sorted().toList()),"Private hand faces mismatch");
            }else{
                check(hands.stream().allMatch(t->t.face()==PlayBoard.face(0)),"Suppressed winning hand became visible");
            }
            check(center.seats().get(seat).score()==p.get("score").getAsInt(),"Round score mismatch");
            check(center.seats().get(seat).won()==p.get("is_hu").getAsBoolean(),"Win flag mismatch");
            handCounts.add(hands.size());scores.add(center.seats().get(seat).score());
        }
        var meld=all.stream().filter(t->t.seat()==0 && t.key().startsWith("meld-")).toList();
        check(meld.size()==(result.equals("robbed")?3:4),"Wrong original pon/kong geometry");
        check(meld.stream().allMatch(t->t.face()==PlayBoard.face(38)),"Wrong tile in source meld");
        var out=new JsonObject();out.add("hand_counts",handCounts);out.add("scores",scores);
        out.addProperty("public_meld_tiles",meld.size());out.addProperty("remaining",center.remaining());
        return out;
    }
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
}

