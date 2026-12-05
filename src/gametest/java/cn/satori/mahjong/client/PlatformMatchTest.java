package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaConnection;
import cn.salasasa.platform.SalasasaProtocol;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableAssembly;
import cn.satori.mahjong.TableSeating;
import com.google.gson.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

/** One native player, three WebSocket opponents, one independent watcher. Runs only against loopback fixtures. */
final class PlatformMatchTest {
    private static final BlockPos CENTER = new BlockPos(0,-60,0);

    static final class Peer implements AutoCloseable {
        final SalasasaConnection connection;
        final List<JsonObject> history = new CopyOnWriteArrayList<>();
        final String name;
        final boolean playing;
        volatile int drawn, seat=-1;
        volatile String game;
        private String channel = "riichi";
        Peer(URI endpoint, JsonObject account, boolean playing) {
            this.playing=playing;
            name=account.get("name").getAsString();
            connection=new SalasasaConnection(endpoint,Runnable::run,this::receive,reason->{});
            connection.connect().join();
            send(SalasasaProtocol.login(name,account.get("password").getAsString()));
        }
        void send(JsonObject request){connection.send(request).join();}
        boolean received(String kind){return history.stream().anyMatch(p->p.get("type").getAsString().equals(kind) && p.get("success").getAsBoolean());}
        void receive(JsonObject p){
            history.add(p);
            if(!playing)return;
            if(p.has("game_info")){
                var snap=p.getAsJsonObject("game_info");game=snap.get("gamestate_id").getAsString();
                channel = "guobiao".equals(snap.get("room_rule").getAsString()) ? "GB" : "riichi";
                for(var raw:snap.getAsJsonArray("players_info")){
                    var row=raw.getAsJsonObject();
                    if(name.equals(row.get("username").getAsString()))seat=row.get("player_index").getAsInt();
                }
            }
            if(p.has("do_action_info")){
                var d=p.getAsJsonObject("do_action_info");
                if(d.has("deal_tile") && d.get("action_player").getAsInt()==seat)drawn=d.get("deal_tile").getAsInt();
            }
            if(game==null)return;
            if(p.has("ask_hand_action_info")){
                var ask=p.getAsJsonObject("ask_hand_action_info");
                if(ask.get("player_index").getAsInt()==seat && drawn!=0 &&
                        ask.getAsJsonArray("action_list").contains(new JsonPrimitive("cut")))
                    connection.send(SalasasaProtocol.cut(channel,game,drawn,13,true,ask.get("action_tick").getAsInt()));
            } else if(p.has("ask_other_action_info")){
                var ask=p.getAsJsonObject("ask_other_action_info");
                if(ask.getAsJsonArray("action_list").contains(new JsonPrimitive("pass")))
                    connection.send(SalasasaProtocol.action(channel,game,"pass",ask.get("cut_tile").getAsInt(),0,null,null,ask.get("action_tick").getAsInt(),null));
            }
        }
        public void close(){connection.close();}
    }

    static void watchWithConsent(ClientGameTestContext ctx, SalasasaClient player, Peer viewer, int playerId, int viewerId) {
        viewer.send(SalasasaProtocol.friends());
        ctx.waitFor(mc -> viewer.received("friend/list_friends"));
        var friends = viewer.history.stream()
                .filter(p -> p.has("friend_list")).reduce((a, b) -> b).orElseThrow()
                .getAsJsonArray("friend_list");
        if (friends.asList().stream().noneMatch(p -> p.getAsJsonObject().get("user_id").getAsInt() == playerId)) {
            var request = TableTools.message("friend/request_friend");
            request.addProperty("target_user_id", playerId);
            viewer.send(request);
            ctx.waitFor(mc -> viewer.received("friend/request_friend"));
            var accept = TableTools.message("friend/respond_friend_request");
            accept.addProperty("from_user_id", viewerId);
            accept.addProperty("accept", true);
            ctx.runOnClient(mc -> player.send(accept));
            ctx.waitTicks(10);
        }
        viewer.send(SalasasaProtocol.spectate(playerId));
        ctx.waitFor(mc -> player.tools.requests.containsValue(viewer.name));
        ctx.runOnClient(mc -> {
            var id = player.tools.requests.entrySet().stream()
                    .filter(e -> viewer.name.equals(e.getValue())).findFirst().orElseThrow().getKey();
            player.send(SalasasaProtocol.respondSpectator(id, true));
        });
        ctx.waitFor(mc -> viewer.received("friend/realtime_started") && viewer.history.stream().anyMatch(j -> j.has("game_info")));
    }

    static void run(ClientGameTestContext c) {
        URI endpoint=URI.create(System.getProperty("salasasa.endpoint"));
        if(!"127.0.0.1".equals(endpoint.getHost())||!"ws".equals(endpoint.getScheme()))throw new IllegalArgumentException("Loopback fixtures only");
        var peers=new ArrayList<Peer>();
        try {
            var accounts=JsonParser.parseString(Files.readString(Path.of(System.getProperty("salasasa.platformTest")))).getAsJsonArray();
            var account=accounts.get(0).getAsJsonObject();
            for(int i=1;i<5;i++)peers.add(new Peer(endpoint,accounts.get(i).getAsJsonObject(),i<4));
            prepareWindow(c);
            try(var world=c.worldBuilder().create()){
                world.getClientWorld().waitForChunksRender();
                world.getServer().runCommand("gamemode creative @a");
                world.getServer().runOnServer(server->{
                    var level=server.overworld();level.getChunkAt(CENTER);level.setBlockAndUpdate(CENTER,SatoriMahjong.table().defaultBlockState());
                    TableAssembly.assemble(level,CENTER);
                });
                world.getServer().runCommand("tp @a 0.5 -60 4.5 180 18");
                c.waitTicks(16);
                world.getServer().runOnServer(server->{
                    if(!TableSeating.sit(server.getPlayerList().getPlayers().getFirst(),CENTER,0))throw new AssertionError("Seat refused");
                });
                waitPage(c,SalasasaClient.Page.SEAT);
                c.runOnClient(mc->click(mc,"连接服务器"));
                waitPage(c,SalasasaClient.Page.LOGIN);
                c.runOnClient(mc->{
                    var boxes=mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
                    boxes.get(0).setValue(account.get("name").getAsString());boxes.get(1).setValue(account.get("password").getAsString());click(mc,"登录");
                });
                waitPage(c,SalasasaClient.Page.ROOMS);
                if (Boolean.getBoolean("salasasa.captureLobbyStickers"))
                    LobbyAndStickerCapture.browse(c, peers.getFirst());
                c.runOnClient(mc->click(mc,"创建房间"));
                waitPage(c,SalasasaClient.Page.RULES);
                c.runOnClient(mc->{SalasasaClientCapture.selectRoomPreset(mc, "majsoul");click(mc,"创建房间");});
                waitPage(c,SalasasaClient.Page.ROOM);
                var state=SalasasaClient.INSTANCE;
                String room=c.computeOnClient(mc->state.room.get("room_id").getAsString());
                for(int i=0;i<3;i++){
                    final int count=i+2;peers.get(i).send(SalasasaProtocol.join(room,""));
                    c.waitFor(mc->state.room.getAsJsonArray("player_list").asList().stream().filter(e->e.getAsInt()>0).count()==count);
                }
                for(int i=0;i<3;i++)peers.get(i).send(SalasasaProtocol.ready(room,true,null));
                c.waitFor(mc->state.room.getAsJsonArray("ready_list").size()==3);
                frames(c,"12-platform-start",0,5);
                c.runOnClient(mc->click(mc,"开始对局"));
                waitPage(c,SalasasaClient.Page.GAME);
                c.waitFor(mc->state.online&&state.board.active);
                int self=c.computeOnClient(mc->state.board.viewer);
                String game=c.computeOnClient(mc->state.board.id);
                var watcher=peers.get(3);
                watchWithConsent(c, state, watcher, account.get("id").getAsInt(), accounts.get(4).getAsJsonObject().get("id").getAsInt());
                var info=watcher.history.stream().filter(j->j.has("game_info")).findFirst().orElseThrow().getAsJsonObject("game_info");
                var open=info.getAsJsonArray("players_info").asList().stream().map(JsonElement::getAsJsonObject).filter(row->row.has("hand_tiles")&&!row.getAsJsonArray("hand_tiles").isEmpty()).toList();
                if(open.size()!=1 || open.getFirst().get("player_index").getAsInt()!=self || !open.getFirst().get("username").getAsString().equals(account.get("name").getAsString()))throw new AssertionError("Incorrect watch perspective");
                if (Boolean.getBoolean("salasasa.captureLobbyStickers"))
                    LobbyAndStickerCapture.stickers(c, peers, game);
                frames(c,"12-platform-start",5,34);
                c.waitFor(mc->mc.screen!=null&&mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).anyMatch(b->b.active&&b.getY()==mc.screen.height-24));
                c.runOnClient(mc->{
                    var b=mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(v->v.active&&v.getY()==mc.screen.height-24).findFirst().orElseThrow();
                    click(mc,b.getMessage().getString());
                });
                c.waitFor(mc->watcher.history.stream().anyMatch(j->j.has("do_action_info") &&
                        j.getAsJsonObject("do_action_info").get("action_player").getAsInt()==self &&
                        j.getAsJsonObject("do_action_info").getAsJsonArray("action_list").contains(new JsonPrimitive("cut"))));
                frames(c,"13-platform-discard",0,32);
                if(peers.subList(0,3).stream().mapToInt(p->p.seat).distinct().count()!=3)throw new AssertionError("Opponents did not receive distinct seats");
                Files.writeString(Path.of("platform-verified.txt"),"Live Minecraft -> seat -> Salasasa login -> room -> three ready peers -> game -> GUI discard -> authenticated one-seat spectator received discard.\n");
            }
        }catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        finally{peers.forEach(Peer::close);}
    }
}
