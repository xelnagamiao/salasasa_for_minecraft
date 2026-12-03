package cn.satori.mahjong.client;

import cn.satori.mahjong.TableBlockEntity;
import cn.satori.mahjong.TableSeatEntity;
import cn.satori.mahjong.TableSession;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

/** Replay actual adjacent GB round states through the normal server packet and seating dispatcher. */
final class FourSeatReplay {
    private final int peer;
    private final Path out;
    private final JsonArray rounds;
    private final Consumer<String> note;
    private int seatTicks, gameTicks, waitingFrames, windFrames, previousRound;
    private boolean opened, swapped, readyAllowed, privateEntered, privateLeft, privateConfirmed, created;
    private int initialTicks, ownViewFrames;
    private String lastWaitingState;
    private volatile Map<String,Integer> oldChairs = Map.of();

    FourSeatReplay(int peer, Path out, Consumer<String> note) {
        this.peer=peer;
        this.out=out;
        this.note=note;
        try {
            var file=Path.of(System.getProperty("salasasa.qa.windReplay"));
            rounds=JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("rounds");
        } catch(IOException error) {throw new UncheckedIOException(error);}
    }

    boolean drive(Minecraft mc) {
        if (mc.player==null || mc.screen==null) return true;
        var c=SalasasaClient.INSTANCE;
        if (c.page==SalasasaClient.Page.GAME && c.board.active) {
            if(++gameTicks==1) {
                note.accept("game="+c.board.id);
                if(peer==0) {
                    // Use the original table's wide camera setting so all three opponents fit in the host view.
                    SeatedCamera.settings(SeatedCamera.settings().withCoverage(.70).withPitch(49).withYaw(10));
                }
            }
            int actual=c.board.viewer;
            if(mc.player.getVehicle() instanceof TableSeatEntity chair) {
                var scene=c.board.scene();
                var center=scene.center(scene.now());
                int round = center==null ? 0 : center.roundWind()*4 + center.round();
                if (previousRound!=round) {
                    previousRound=round;
                    note.accept("client round="+round+" wind="+actual+" physical="+chair.direction());
                }
            }
            if(peer==0) {
                if(gameTicks==24 || gameTicks==112) {
                    int i=gameTicks==24?0:1;
                    var server=Objects.requireNonNull(mc.getSingleplayerServer());
                    server.execute(()->apply(server, rounds.get(i).getAsJsonObject(), i));
                }
                if(gameTicks>=80 && gameTicks<160 && gameTicks%2==0)
                    shot(mc,"22-gb-wind-change",windFrames++);
            }
            return true;
        }
        if (!c.seat.has("seats")) return true;
        var meta=c.page+" created="+SalasasaClient.flag(c.seat,"created")+" people="+c.seat.getAsJsonArray("seats").asList().stream().filter(v->v.getAsJsonObject().has("uuid")).count();
        if(!meta.equals(lastWaitingState)){note.accept(meta);lastWaitingState=meta;}
        if (!SalasasaClient.flag(c.seat,"created")) return beforeCreation(mc,c);
        if (c.page!=SalasasaClient.Page.SEAT) return true;
        boolean full=c.seat.getAsJsonArray("seats").asList().stream().allMatch(s->s.getAsJsonObject().has("uuid"));
        if(!full)return true;
        if(peer!=0) return !Files.exists(out.resolve("waiting-swap-ok"));
        seatTicks++;
        if(seatTicks%2==0 && waitingFrames<45) shot(mc,"21-waiting-seat-swap",waitingFrames++);
        if(seatTicks==15) {
            var own=mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b->b.active && b.getMessage().getString().contains("SFMTest0")).findFirst().orElseThrow();
            LanPeerHarness.press(own);opened=true;
        }
        if(opened && !swapped && seatTicks>=42) {
            press(mc,"与"+WaitingSeat.label(1)+"交换");swapped=true;
        }
        if(swapped && !readyAllowed && seatTicks>=86 && c.seat.get("myChair").getAsInt()==1
                && mc.player.getVehicle() instanceof TableSeatEntity chair && chair.direction()==1) {
            var seats=c.seat.getAsJsonArray("seats");
            if (!"SFMTest1".equals(seats.get(0).getAsJsonObject().get("name").getAsString()))
                throw new AssertionError("Second waiting player did not move to the south chair");
            readyAllowed=true; note.accept("verified host swapped two waiting MC passengers");
            try { Files.writeString(out.resolve("waiting-swap-ok"),"SFMTest0 west; SFMTest1 south"); }
            catch(IOException e){throw new UncheckedIOException(e);}
        }
        return !readyAllowed;
    }
    private boolean beforeCreation(Minecraft mc,SalasasaClient c) {
        if(!c.seat.getAsJsonArray("seats").asList().stream().allMatch(s->s.getAsJsonObject().has("uuid")))return true;
        initialTicks++;
        if(initialTicks==2) {
            verifyCompass(mc);
            if(peer==0) {
                c.command("ready");
                var settings=new JsonObject();settings.addProperty("preset","advanced");c.local("configure",settings);
            }
        }
        if(initialTicks>=46 && initialTicks%2==0 && ownViewFrames<16 && c.page==SalasasaClient.Page.SEAT)
            shot(mc,"25-fresh-view-"+peer,ownViewFrames++);
        if((peer==0 || peer==1) && initialTicks>=89 && !privateEntered && c.page==SalasasaClient.Page.SEAT) {
            if(SalasasaClient.flag(c.seat,"ready") || !SalasasaClient.str(c.seat,"preset","beginner").equals("beginner"))
                throw new AssertionError("Premature local commands changed the fresh table");
            press(mc,"连接服务器");privateEntered=true;
        }
        if(privateEntered && !privateLeft && c.page==SalasasaClient.Page.LOGIN) {
            marker("personal-lobby-"+peer);
            boolean leave=peer==0 ? Files.exists(out.resolve("personal-lobby-1"))
                    : Files.exists(out.resolve("returned-to-fresh-0"));
            if(leave) {
                press(mc,"返回牌桌");privateLeft=true;note.accept("left only own personal lobby");
            }
        }
        if(privateLeft && !privateConfirmed && c.page==SalasasaClient.Page.SEAT) {
            privateConfirmed=true;marker("returned-to-fresh-"+peer);
            if(peer==1)note.accept("second personal lobby remained open after host returned");
        }
        if(peer==0 && Files.exists(out.resolve("returned-to-fresh-1")) && !created && c.page==SalasasaClient.Page.SEAT) {
            press(mc,"设定游戏规则");created=true;
        }
        if(peer==0 && created && c.page==SalasasaClient.Page.RULES)press(mc,"创建房间");
        return true;
    }
    private void verifyCompass(Minecraft mc) {
        var seats=mc.screen.children().stream().filter(WaitingSeat.class::isInstance)
                .map(WaitingSeat.class::cast).toList();
        if(seats.size()!=4 || seats.stream().anyMatch(b->b.active))throw new AssertionError("Fresh seat interaction");
        Map<String,WaitingSeat> cards=new HashMap<>();
        for(var card:seats)cards.put(card.getMessage().getString().substring(0,1),card);
        var north=cards.get("北");var south=cards.get("南");var west=cards.get("西");var east=cards.get("东");
        if(north.getX()!=south.getX() || west.getY()!=east.getY() || north.getY()>=east.getY() || south.getY()<=east.getY()
                || west.getX()>=north.getX() || east.getX()<=north.getX() || south.getY()-north.getY()!=2*SeatLobbyLayout.UNDER.pitch)
            throw new AssertionError("World compass does not match the four compact cards");
        if(east.getMessage().getStyle().getColor()==null || east.getMessage().getStyle().getColor().getValue()!=(WaitingSeat.EAST_COLOR&0xffffff))
            throw new AssertionError("East wind is not red");
        String[] players={"南 SFMTest0","西 SFMTest1","北 SFMTest2","东 SFMTest3"};
        for(String player:players)if(!cards.get(player.substring(0,1)).getMessage().getString().equals(player+(player.endsWith("0")?" 房主":"")))
            throw new AssertionError("Unexpected physical chair "+player);
        var profiles=mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.getMessage().getString().equals("资料")).toList();
        if(profiles.size()!=4 || profiles.stream().anyMatch(b->b.active))throw new AssertionError("Unbound profile controls");
        for(var card:seats)if(profiles.stream().noneMatch(b->b.getX()==card.getX() && b.getY()==card.getBottom()+1))
            throw new AssertionError("Missing separate profile control below the seat");
        note.accept("verified identical north/east/south/west arrangement from physical chair "+peer);
    }
    private void marker(String name) {
        try{Files.writeString(out.resolve(name),"1");}catch(IOException e){throw new UncheckedIOException(e);}
    }
    private static void press(Minecraft mc,String label) {
        Button button=mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(x->x.active && x.getMessage().getString().equals(label)).findFirst()
                .orElseThrow(()->new AssertionError("Missing seat control "+label));
        LanPeerHarness.press(button);
    }
    private void apply(MinecraftServer server, JsonObject round, int stage) {
        try {
            var center = new BlockPos(0,-60,0);
            var table = (TableBlockEntity)server.overworld().getBlockEntity(center);
            var event = TableSession.class.getDeclaredMethod("event", MinecraftServer.class, JsonObject.class);
            event.setAccessible(true);
            JsonArray order = new JsonArray();
            Map<String,Integer> chairs = new LinkedHashMap<>();
            for (var record:round.getAsJsonArray("order")) {
                var player=Objects.requireNonNull(server.getPlayerList().getPlayerByName("SFMTest"+record.getAsInt()));
                order.add(player.getUUID().toString());
            }
            var seating = new JsonObject(); seating.addProperty("event","seating"); seating.add("players",order);
            event.invoke(table.session,server,seating);
            Set<Integer> anchors=new HashSet<>();
            for (int wind=0;wind<4;wind++) {
                int name=round.getAsJsonArray("order").get(wind).getAsInt();
                var player=server.getPlayerList().getPlayerByName("SFMTest"+name);
                var chair=(TableSeatEntity)Objects.requireNonNull(player.getVehicle());
                chairs.put(player.getGameProfile().name(),chair.direction());
                anchors.add(Math.floorMod(chair.direction()+wind,4));
                var packet=round.getAsJsonObject("snapshots").getAsJsonObject(Integer.toString(name)).deepCopy();
                int visible=0;
                for(var row:packet.getAsJsonObject("game_info").getAsJsonArray("players_info")) {
                    var seat=row.getAsJsonObject();
                    if(seat.has("hand_tiles") && !seat.getAsJsonArray("hand_tiles").isEmpty()) {
                        if(seat.get("player_index").getAsInt()!=wind)throw new AssertionError("wrong private hand");
                        visible++;
                    }
                    seat.addProperty("username","SFMTest"+seat.get("username").getAsString().substring(2));
                }
                if(visible!=1)throw new AssertionError("Expected exactly one private hand");
                var delivery=new JsonObject();delivery.addProperty("event","packet");
                delivery.addProperty("player",player.getUUID().toString());delivery.add("packet",packet);
                event.invoke(table.session,server,delivery);
            }
            if(anchors.size()!=1 || new HashSet<>(chairs.values()).size()!=4) throw new AssertionError("Incorrect physical seating "+chairs);
            note.accept("verified GB round "+round.get("round")+" private views and four chairs "+chairs);
            if(stage==0)oldChairs=chairs;
            else if(oldChairs.isEmpty() || oldChairs.equals(chairs)) throw new AssertionError("No seats moved across the recorded wind change");
            else note.accept("verified GB physical wind change");
        } catch(ReflectiveOperationException err) {throw new IllegalStateException(err);}
    }
    private void shot(Minecraft mc,String slug,int frame) {
        Path file=out.resolve("clip-"+slug+"-"+String.format(Locale.ROOT,"%04d.png",frame));
        Screenshot.takeScreenshot(mc.getMainRenderTarget(), image->{
            try(image){image.writeToFile(file);}catch(IOException e){throw new UncheckedIOException(e);}
        });
    }
}
