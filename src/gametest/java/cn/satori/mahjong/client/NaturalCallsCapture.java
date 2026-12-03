package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableOrientation;
import cn.satori.mahjong.protocol.TableScene.Tile;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

/** Inspect self and other-player views of naturally dealt, server-confirmed calls. */
final class NaturalCallsCapture {
    static void run(ClientGameTestContext ctx, Path input) {
        var client=SalasasaClient.INSTANCE;
        MixedSeatCapture.prepareCamera(ctx,client);
        var seen=new HashSet<String>();
        boolean whiteDragons=Boolean.getBoolean("salasasa.captureWhiteDragons");
        try (var lines=Files.newBufferedReader(input);
             var report=Files.newBufferedWriter(Path.of("natural-calls.jsonl"))) {
            for (String line; (line=lines.readLine())!=null;) {
                var frame=JsonParser.parseString(line).getAsJsonObject();
                int viewer=frame.get("viewer").getAsInt(), actor=frame.get("actor").getAsInt();
                String name="call-"+frame.get("case").getAsString()+"-"+frame.get("stage").getAsString()+"-view-"+viewer;
                check(seen.add(name),"Duplicate "+name);
                var packet=frame.getAsJsonObject("packet");
                ctx.getInput().setCursorPos(2,2);
                ctx.runOnClient(mc->{client.board.clear();client.onGame(packet);});
                ctx.waitFor(mc->client.board.active && client.board.viewer==viewer &&
                        !client.board.scene().animating(client.board.scene().now()),250);
                ctx.waitTicks(3);
                var verified=ctx.computeOnClient(mc->verify(mc,client,frame,actor,viewer));
                ctx.takeScreenshot(name);
                verified.addProperty("screenshot",name);
                var probe=verified.getAsJsonArray("concealedPoints");
                if (frame.get("stage").getAsString().equals("after") && frame.get("action").getAsString().equals("angang")) {
                    check(!probe.isEmpty(),"Missing concealed-kong samples");
                    var point=probe.get(probe.size()/2).getAsJsonObject();
                    ctx.getInput().setCursorPos(point.get("x").getAsDouble(),point.get("y").getAsDouble());
                    ctx.waitTicks(5);
                    ctx.takeScreenshot(name+"-pointed");
                    if(whiteDragons) {
                        verified.add("pointerBeforeClick",ctx.computeOnClient(mc->pointerState(mc,client)));
                        ctx.getInput().pressMouse(0);
                        ctx.waitTicks(1);
                        ctx.getInput().releaseMouse(0);
                        ctx.waitTicks(3);
                        verified.add("pointerAfterClick",ctx.computeOnClient(mc->pointerState(mc,client)));
                        String target=point.get("key").getAsString();
                        var clicked=ctx.computeOnClient(mc->{
                            var b=client.board;
                            var tiles=b.presentation.peek(b.scene().sampleForRender(b.scene().now()),
                                    b.canPeekMeld(viewer)?viewer:-1);
                            return tiles.stream().filter(t->t.key().equals(target)).findFirst().orElseThrow();
                        });
                        check(clicked.face()==(viewer==actor?PlayBoard.face(46):37)
                                && clicked.pitch()==(viewer==actor?-90:90),"Wrong concealed-face state after click");
                        verified.addProperty("clickedFace",clicked.face());
                        verified.addProperty("clickedPitch",clicked.pitch());
                        ctx.takeScreenshot(name+"-clicked");
                    }
                    ctx.getInput().setCursorPos(2,2);
                    ctx.waitTicks(4);
                    ctx.takeScreenshot(name+"-away");
                }
                report.write(verified.toString());
                report.newLine();
                report.flush();
            }
        } catch(IOException e){throw new UncheckedIOException(e);}
        check(seen.size()==(whiteDragons?12:96),"Unexpected number of private views");
    }

    private static JsonObject pointerState(Minecraft mc,SalasasaClient c) {
        var data=new JsonObject();
        double x=mc.mouseHandler.xpos()*mc.screen.width/mc.getWindow().getScreenWidth();
        double y=mc.mouseHandler.ypos()*mc.screen.height/mc.getWindow().getScreenHeight();
        data.addProperty("screen",mc.screen.getClass().getSimpleName());
        data.addProperty("page",String.valueOf(c.page));
        data.addProperty("guiX",x);data.addProperty("guiY",y);
        float rotation=TableOrientation.sceneDegrees(c.board.viewer,SeatedCamera.direction());
        var hits=HandTilePicker.project(c.pos,rotation,c.board.tiles(),-1,mc.screen.width,mc.screen.height);
        String top=hits.stream().filter(a->a.contains((int)x,(int)y)).map(a->a.tile().key()).findFirst().orElse("");
        data.addProperty("pickerKey",top);
        try {
            var slot=PlayHints.class.getDeclaredField("hoveredTile");slot.setAccessible(true);
            var face=PlayHints.class.getDeclaredField("hoveredFace");face.setAccessible(true);
            data.addProperty("renderHoverKey",(String)slot.get(c.board.presentation));
            data.addProperty("renderHoverFace",face.getInt(c.board.presentation));
        } catch(ReflectiveOperationException ex) {throw new AssertionError(ex);}
        return data;
    }

    static JsonObject verify(Minecraft mc, SalasasaClient c, JsonObject frame, int actor, int viewer) {
        var source=frame.getAsJsonObject("packet").getAsJsonObject("game_info");
        check(source.get("view_player_index").getAsInt()==viewer && c.board.viewer==viewer,"Wrong player perspective");
        var tiles=c.board.tiles();
        float rotation=TableOrientation.sceneDegrees(viewer,SeatedCamera.direction());
        var samples=new JsonArray();
        var whiteFaces=new JsonArray();
        for(var value : source.getAsJsonArray("players_info")) {
            var row=value.getAsJsonObject();
            int seat=row.get("player_index").getAsInt();
            check(row.has("hand_tiles")==(seat==viewer),"Private packet granted unexpected hand");
            var hand=tiles.stream().filter(t->t.key().startsWith("hand-") && t.seat()==seat).toList();
            check(hand.size()==row.get("hand_tiles_count").getAsInt(),"Hand count");
            if (seat!=viewer) check(hand.stream().allMatch(t->t.face()==PlayBoard.face(0)),"Other hand exposed");
            var groups=row.getAsJsonArray("combination_mask");
            for(int i=0;i<groups.size();i++) {
                String prefix="meld-"+seat+"-"+i+"-";
                var group=tiles.stream().filter(t->t.key().startsWith(prefix)).toList();
                var mask=groups.get(i).getAsJsonArray();
                int physical=0, nextSlot=0;
                for(int j=mask.size()-2;j>=0;j-=2) {
                    int flag=mask.get(j).getAsInt(), id=mask.get(j+1).getAsInt();
                    if(flag==4) continue;
                    physical++;
                    String key=prefix+(flag==3 ? "added" : Integer.toString(nextSlot++));
                    Tile tile=group.stream().filter(t->t.key().equals(key)).findFirst().orElseThrow();
                    check(tile.sideways()==(flag==1 || flag==3),"Incorrect sideways tile "+key);
                    if (flag!=2) check(tile.face()==PlayBoard.face(id),"Wrong public face "+key);
                    if (flag==2 && id==0) check(tile.face()==37 || tile.face()<0,"Masked identity exposed");
                    boolean exposedWhite=Boolean.getBoolean("salasasa.captureWhiteDragons") && flag!=2 && id==46;
                    if (seat!=actor || flag!=2 && !exposedWhite) continue;
                    // The ordinary picker intentionally omits unknown identities. Only the QA copy
                    // gets a projectable face so that framebuffer probes also cover unknown backs.
                    var body=tile.pose(tile.x(),tile.y(),tile.z(),tile.yaw(),tile.pitch(),0);
                    var regions=HandTilePicker.project(c.pos,rotation,List.of(body),-1,mc.screen.width,mc.screen.height);
                    check(regions.size()==1,"Concealed kong outside screen "+key);
                    var area=regions.getFirst();
                    double x=(area.left()+area.right())*.5, y=(area.top()+area.bottom())*.5;
                    var point=new JsonObject();
                    point.addProperty("key",key);
                    point.addProperty("x",x*mc.getWindow().getScreenWidth()/mc.screen.width);
                    point.addProperty("y",y*mc.getWindow().getScreenHeight()/mc.screen.height);
                    point.addProperty("pitch",tile.pitch());
                    point.addProperty("known",id!=0);
                    point.addProperty("flag",flag);
                    if (flag == 2 && Boolean.getBoolean("salasasa.captureBackSurfaces")) {
                        // For pitch +90 the -Z face is uppermost. The box center also includes
                        // the ivory side of the physical tile, especially on the far edge.
                        var corners = new JsonArray();
                        for (int corner : List.of(0, 2, 6, 4)) {
                            var p = area.corners().get(corner);
                            var xy = new JsonArray();
                            xy.add(p.x() * mc.getWindow().getScreenWidth() / mc.screen.width);
                            xy.add(p.y() * mc.getWindow().getScreenHeight() / mc.screen.height);
                            corners.add(xy);
                        }
                        point.add("backSurface", corners);
                    }
                    if (exposedWhite) whiteFaces.add(point);
                    else samples.add(point);
                }
                check(group.size()==physical,"Combination mask cardinality "+prefix);
            }
            if(seat==actor && frame.get("action").getAsString().equals("riichi_cut")
                    && frame.get("stage").getAsString().equals("after")) {
                check(row.get("riichi_accepted").getAsBoolean(),"Declaration missing");
                long flags=row.getAsJsonArray("discard_riichi_flags").asList().stream().filter(v->v.getAsBoolean()).count();
                long shown=tiles.stream().filter(t->t.seat()==actor && t.key().startsWith("river-") && t.sideways()).count();
                check(shown==flags,"Wrong number of visible riichi declarations");
            }
        }
        var output=frame.deepCopy();
        output.remove("packet");
        output.add("concealedPoints",samples);
        if(Boolean.getBoolean("salasasa.captureWhiteDragons"))output.add("whiteFaces",whiteFaces);
        return output;
    }

    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
