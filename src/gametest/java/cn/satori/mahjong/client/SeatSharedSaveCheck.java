package cn.satori.mahjong.client;

import cn.salasasa.platform.LobbyRules;
import cn.satori.mahjong.*;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.nio.file.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** A second real client stands at the normal exit and then joins the table for a live autosave. */
final class SeatSharedSaveCheck {
    private static final BlockPos TABLE=new BlockPos(1,-60,1);
    private final Path report=Path.of(System.getProperty("salasasa.qa.report"));
    private volatile int step;
    private boolean listening;
    private final JsonObject evidence=new JsonObject();
    private final cn.salasasa.local.HostedEndingProbe ending=new cn.salasasa.local.HostedEndingProbe();
    private int leftAt;
    private boolean invited;
    private int retryAt,watchRound;
    private java.util.UUID disconnectedViewer;

    void start(boolean host) {
        if(host) ServerTickEvents.END_SERVER_TICK.register(server->{
            try { tick(server); }
            catch(IOException ex) { throw new UncheckedIOException(ex); }
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            mc.options.pauseOnLostFocus=false;
            if(Files.exists(report.resolve("stop"))) { mc.stop(); return; }
            if(host && step>=3 && mc.screen instanceof SalasasaScreen screen) drive(screen);
        });
    }

    private void tick(MinecraftServer server) throws IOException {
        var players=server.getPlayerList();
        var owner=players.getPlayerByName("SeatReloadQA");
        if(owner==null || owner.tickCount<12) return;
        var chair=TableSeating.chair(TABLE,0);
        if(!listening) {
            for(var p:BlockPos.betweenClosed(TABLE.offset(-4,-1,-4),TABLE.offset(4,-1,4)))
                owner.level().setBlockAndUpdate(p,Blocks.SMOOTH_STONE.defaultBlockState());
            owner.level().setBlockAndUpdate(TABLE,SatoriMahjong.table().defaultBlockState());
            TableAssembly.assemble(owner.level(),TABLE);
            owner.teleportTo(chair.getX()+1.5,chair.getY(),chair.getZ()+.5);
            if(!TableSeating.sit(owner,TABLE,0)) throw new AssertionError("Host could not sit");
            server.setUsesAuthentication(false);
            server.getConnection().startTcpServerListener(InetAddress.getByName("127.0.0.1"),Integer.getInteger("salasasa.qa.port"));
            listening=true;
            Files.createFile(report.resolve("listening"));
        }
        var guest=players.getPlayerByName("SeatWitnessQA");
        if(guest==null || guest.tickCount<16) return;
        if(step==0) {
            guest.teleportTo(chair.getX()+.5,chair.getY(),chair.getZ()+1.5);
            step=1;return;
        }
        if(step==1) {
            var occupied=guest.position();
            var original=owner.getVehicle();
            players.saveAll();
            var file=server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(owner.getStringUUID()+".dat");
            var saved=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
            var exit=saved.read("Pos",Vec3.CODEC).orElseThrow();
            if(original==null || owner.getVehicle()!=original || !guest.position().equals(occupied)
                    || Math.abs(exit.x-chair.getX()-.5)<.9 || exit.distanceTo(occupied)<1)
                throw new AssertionError("Autosave displaced a player or picked their occupied square");
            evidence.addProperty("stableNeighbor",true);
            evidence.addProperty("savedSideX",exit.x);
            if(!TableSeating.sit(guest,TABLE,1)) throw new AssertionError("Guest could not sit");
            step=3;return;
        }
        if(cn.salasasa.local.HostedEndingProbe.ENABLED && step>=7) {
            var table=(TableBlockEntity)owner.level().getBlockEntity(TABLE);
            if(step==7) {
                if(cn.salasasa.local.HostedEndingProbe.WATCHING) {
                    var spectator=players.getPlayerByName("SeatObserverQA");
                    if(spectator==null || spectator.tickCount<18)return;
                    if(Boolean.getBoolean("salasasa.qa.watchLifecycle")){
                        if(watchRound==0 && Files.exists(report.resolve("observer-left"))){
                            if(retryAt==0){retryAt=server.getTickCount()+8;return;}
                            if(server.getTickCount()<retryAt)return;
                            invited=false;watchRound=1;
                        }
                        if(watchRound==1 && Files.exists(report.resolve("observer-rejoined"))){
                            disconnectedViewer=spectator.getUUID();
                            spectator.connection.disconnect(net.minecraft.network.chat.Component.literal("QA connection interruption"));
                            watchRound=2;return;
                        }
                        if(watchRound==2){
                            if(!Files.exists(report.resolve("observer-disconnected")) || spectator.hasDisconnected())return;
                            if(!disconnectedViewer.equals(spectator.getUUID()))throw new AssertionError("Reconnected as another player");
                            invited=false;watchRound=3;
                        }
                    }
                    if(!invited){
                        spectator.teleportTo(TABLE.getX()+.5,TABLE.getY(),TABLE.getZ()+3.5);
                        TableSeating.sit(spectator,TABLE,0);invited=true;
                    }
                    if(!Files.exists(report.resolve("observer-ready")))return;
                }
                ending.start(table.session);step=11;return;
            }
            if(step==11 && ending.awarded && Files.exists(report.resolve("neighbor-host-received-award"))
                    && Files.exists(report.resolve("neighbor-guest-received-award"))
                    && (!cn.salasasa.local.HostedEndingProbe.WATCHING || Files.exists(report.resolve("neighbor-observer-received-award")))) {
                if(!owner.isPassenger() || !guest.isPassenger())throw new AssertionError("Real players must still be seated");
                owner.stopRiding();guest.stopRiding();leftAt=server.getTickCount();table.session.refresh();step=12;return;
            }
            if(step==12 && server.getTickCount()-leftAt>=8 && !Files.exists(report.resolve("post-exit-observation.json"))){
                var status=new JsonObject();status.addProperty("ended",ending.ended);
                status.addProperty("engineReleased",cn.salasasa.local.HostedEndingProbe.closed(table.session));
                status.addProperty("clearedId",table.gameId().isEmpty());
                status.addProperty("ownerSeated",owner.isPassenger());status.addProperty("guestSeated",guest.isPassenger());
                Files.writeString(report.resolve("post-exit-observation.json"),status.toString());
            }
            if(step==12 && ending.ended && cn.salasasa.local.HostedEndingProbe.closed(table.session)
                    && server.getTickCount()-leftAt>=8) {
                if(!table.gameId().isEmpty() || owner.isPassenger() || guest.isPassenger()
                        || Files.exists(report.resolve("neighbor-host-received-final"))
                        || Files.exists(report.resolve("neighbor-guest-received-final")))
                    throw new AssertionError("Match closed incorrectly or absent players received a terminal game packet");
                var audit=ending.audit.deepCopy();
                audit.addProperty("bothClientsReceivedFirstAward",true);
                audit.addProperty("bothDismountedSameServerTick",leftAt);
                audit.addProperty("activeEngineReleased",true);audit.addProperty("gameMarkerCleared",true);
                var keys=new com.google.gson.JsonArray();
                table.saveWithoutMetadata(server.registryAccess()).keySet().forEach(keys::add);
                audit.add("persistedTableKeys",keys);
                Files.writeString(report.resolve("neighbor.json"),audit.toString());
                step=13;
            }
            return;
        }
        if(step==7 && activeGame!=null) {
            Entity a=owner.getVehicle(),b=guest.getVehicle();
            if(!(a instanceof TableSeatEntity) || !(b instanceof TableSeatEntity) || a==b)
                throw new AssertionError("Both humans must occupy distinct chairs during the game");
            players.saveAll();
            if(owner.getVehicle()!=a || guest.getVehicle()!=b) throw new AssertionError("Live autosave lost a rider");
            step=8;
        }
    }

    private volatile String activeGame;
    private boolean creationSent,readySent,startSent;
    private int botsRequested;

    private void drive(SalasasaScreen screen) {
        var c=screen.c;
        if(step==8 && c.board.active && c.board.id.equals(activeGame)) {
            evidence.addProperty("liveGame",activeGame);
            evidence.addProperty("sameTwoMountedPlayersAfterSave",true);
            try { Files.writeString(report.resolve("neighbor.json"),evidence.toString()); }
            catch(IOException ex) { throw new UncheckedIOException(ex); }
            step=9;return;
        }
        if(step==6 && c.board.active) { activeGame=c.board.id;step=7;return; }
        if(step!=3 || !c.seat.has("seats")) return;
        var seats=c.seat.getAsJsonArray("seats");
        if(!seats.get(1).getAsJsonObject().has("uuid")) return;
        if(!SalasasaClient.flag(c.seat,"created")) {
            if(!creationSent) {
                var config=new JsonObject();
                config.addProperty("preset","beginner");
                config.add("options",LobbyRules.createGuobiao("Seat save QA","beginner","dongfeng"));
                if(cn.salasasa.local.HostedEndingProbe.ENABLED) {
                    config.addProperty("preset","majsoul");
                    config.add("options",LobbyRules.createRiichi("Exit QA","majsoul"));
                }
                c.local("createLocalRoom",config);creationSent=true;
            }
            return;
        }
        long revision=c.seat.get("roster_revision").getAsLong();
        for(int i=2;i<4;i++) {
            if(!seats.get(i).getAsJsonObject().has("bot")) {
                if(botsRequested==i-2) {
                    var bot=new JsonObject();bot.addProperty("roster_revision",revision);
                    bot.addProperty("chair",i);bot.addProperty("botKind",cn.salasasa.local.HostedEndingProbe.ENABLED?i:0);
                    c.local("addLocalBot",bot);botsRequested++;
                }
                return;
            }
        }
        var req=new JsonObject();req.addProperty("roster_revision",revision);
        if(!readySent) {
            var server=Minecraft.getInstance().getSingleplayerServer();
            server.execute(()->{
                var guest=server.getPlayerList().getPlayerByName("SeatWitnessQA");
                var ready=req.deepCopy();ready.addProperty("kind","ready");
                TableSession.request(guest,new HostedPackets.Request(guest.level().dimension(),TABLE,false,ready.toString()));
            });
            readySent=true;
        } else if(!startSent && SalasasaClient.flag(c.seat,"canStart")) {
            c.local("startLocalRoom",req);startSent=true;step=6;
        }
    }
}
