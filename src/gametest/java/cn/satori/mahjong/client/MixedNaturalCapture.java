package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene.Tile;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

/** Renders independent private recipients before and after each naturally accepted call in a roster. */
final class MixedNaturalCapture {
    private static final Set<String> ACTIONS=Set.of("chi","peng","gang","angang","jiagang","riichi_cut");

    static void run(ClientGameTestContext ctx, Path directory) {
        var client=SalasasaClient.INSTANCE;
        MixedSeatCapture.prepareCamera(ctx,client);
        ctx.getInput().setCursorPos(2,2);
        try (var files=Files.list(directory);
             var report=Files.newBufferedWriter(Path.of("mixed-calls-proof.jsonl"))) {
            var inputs=files.filter(p->p.getFileName().toString().matches("[0-9]{3}\\.jsonl")).sorted().toList();
            check(!inputs.isEmpty(),"Empty roster input");
            for(var input:inputs) renderRoster(ctx,client,input,report);
        } catch(IOException ex) { throw new UncheckedIOException(ex); }
    }

    private static void renderRoster(ClientGameTestContext ctx,SalasasaClient c,Path input,BufferedWriter output) throws IOException {
        int roster=Integer.parseInt(input.getFileName().toString().substring(0,3));
        var seen=new HashSet<String>();
        try (var rows=Files.newBufferedReader(input)) {
            for(String line; (line=rows.readLine())!=null;) {
                var f=JsonParser.parseString(line).getAsJsonObject();
                int actor=f.get("actor").getAsInt(), viewer=f.get("viewer").getAsInt();
                String action=f.get("action").getAsString(), stage=f.get("stage").getAsString();
                check(f.get("roster").getAsInt()==roster && ACTIONS.contains(action),"Roster/action mismatch");
                check(actor>=0 && actor<4 && viewer>=0 && viewer<4 && human(roster,actor) && human(roster,viewer),"Human seats");
                check(stage.equals("before") || stage.equals("after"),"Unexpected action stage");
                String name="roster-%03d-%s-%d-%s-view-%d".formatted(roster,action,actor,stage,viewer);
                check(seen.add(name),"Duplicate "+name);
                var packet=f.getAsJsonObject("packet");
                ctx.runOnClient(mc->{c.board.clear();c.onGame(packet);});
                ctx.waitFor(mc->c.board.active && c.board.viewer==viewer && !c.board.scene().animating(c.board.scene().now()),250);
                ctx.waitTicks(2);
                JsonObject proof;
                try {
                    proof=ctx.computeOnClient(mc->{
                        var r=NaturalCallsCapture.verify(mc,c,f,actor,viewer);
                        verifyVisibleTable(mc,c,packet,r,roster);
                        return r;
                    });
                } catch(AssertionError | RuntimeException ex) {
                    ctx.takeScreenshot("failure-"+name);
                    throw new AssertionError(name,ex);
                }
                ctx.takeScreenshot(name);
                proof.addProperty("screenshot",name);
                output.write(proof.toString());
                output.newLine();
            }
        }
        int humans=0;
        for(int i=0;i<4;i++) if(human(roster,i)) humans++;
        check(humans>0 && seen.size()==humans*humans*2*ACTIONS.size(),"Incomplete roster "+roster);
        output.flush();
    }

    private static boolean human(int roster,int seat) { return (roster >> (2*seat) & 3)==0; }

    private static void verifyVisibleTable(Minecraft mc,SalasasaClient c,JsonObject packet,JsonObject proof,int roster) {
        check(mc.screen instanceof SalasasaScreen && c.page==SalasasaClient.Page.GAME,"Game viewport");
        var center=c.board.scene().center(c.board.scene().now());
        check(center!=null && center.viewer()==c.board.viewer,"Center view");
        var all=c.board.tiles();
        var counts=new JsonArray();
        for(var value:packet.getAsJsonObject("game_info").getAsJsonArray("players_info")) {
            var row=value.getAsJsonObject();
            int seat=row.get("player_index").getAsInt(), uid=row.get("user_id").getAsInt();
            int code=roster >> (seat*2) & 3;
            check(code==0 ? uid>3 : uid==List.of(-1,0,2,3).get(code),"Room roster identity");
            check(center.seats().get(seat).score()==row.get("score").getAsInt(),"Center score");
            var river=all.stream().filter(t->t.seat()==seat && t.key().startsWith("river-")).toList();
            var expected=row.getAsJsonArray("discard_tiles");
            check(river.size()==expected.size(),"River size");
            var flags=row.getAsJsonArray("discard_riichi_flags");
            for(int i=0;i<river.size();i++) {
                String key="river-"+seat+"-"+i;
                var tile=river.stream().filter(t->t.key().equals(key)).findFirst().orElseThrow();
                check(tile.face()==PlayBoard.face(expected.get(i).getAsInt()),"River face "+key);
                check(tile.sideways()==flags.get(i).getAsBoolean(),"River orientation "+key);
            }
            if(seat==c.board.viewer) {
                var geometry=all.stream().filter(t->t.seat()==seat && t.key().startsWith("hand-"))
                        .map(Tile::face).sorted().toList();
                var privateTiles=row.getAsJsonArray("hand_tiles").asList().stream()
                        .map(v->PlayBoard.face(v.getAsInt())).sorted().toList();
                check(geometry.equals(privateTiles),"Private hand faces");
            }
            counts.add(river.size());
        }
        proof.add("riverCounts",counts);
    }

    private static void check(boolean ok,String msg) { if(!ok) throw new AssertionError(msg); }
}

