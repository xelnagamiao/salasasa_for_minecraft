package cn.satori.mahjong.client;

import cn.satori.mahjong.*;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Opens a real integrated world in two JVMs; the first takes Minecraft's Save and Quit path while mounted. */
public final class SeatWorldReloadHarness implements ClientModInitializer {
    private static final BlockPos TABLE = new BlockPos(1,-60,1);
    private String phase;
    private int ticks, walkedTicks;
    private volatile int stage;
    private volatile boolean exit;
    private double joinedX, joinedZ;
    private final JsonObject report = new JsonObject();

    @Override public void onInitializeClient() {
        phase=System.getProperty("salasasa.qa.seatReload");
        if(phase==null) return;
        if(phase.equals("neighbor-observer")){
            new EndWatchCapture().start();return;
        }
        if (phase.equals("neighbor-host") || phase.equals("neighbor-guest")) {
            new SeatSharedSaveCheck().start(phase.equals("neighbor-host"));
            return;
        }
        if(!java.util.Set.of("save","blocked","observe","verify","standing").contains(phase))
            throw new IllegalArgumentException("Unknown seat save fixture");
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if(!server.isSingleplayer() || server.getPlayerList().getPlayers().size()!=1) return;
            var p=server.getPlayerList().getPlayers().getFirst();
            if(!"SeatReloadQA".equals(p.getGameProfile().name()) || p.tickCount<12) return;
            if(preparing()) prepare(p);
            else inspect(p);
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::client);
    }

    private boolean preparing() {
        return phase.equals("save") || phase.equals("blocked") || phase.equals("standing");
    }

    private void prepare(ServerPlayer p) {
        if(stage!=0) return;
        for(var pos:BlockPos.betweenClosed(TABLE.offset(-4,-1,-4),TABLE.offset(4,-1,4)))
            p.level().setBlockAndUpdate(pos,Blocks.SMOOTH_STONE.defaultBlockState());
        p.level().setBlockAndUpdate(TABLE,SatoriMahjong.table().defaultBlockState());
        TableAssembly.assemble(p.level(),TABLE);
        var chair=TableSeating.chair(TABLE,0);
        if(phase.equals("blocked")) {
            p.level().setBlockAndUpdate(chair.south(),Blocks.STONE.defaultBlockState());
            p.level().setBlockAndUpdate(chair.south().above(),Blocks.STONE.defaultBlockState());
        }
        if(phase.equals("standing")) {
            p.teleportTo(chair.getX()+1.5,chair.getY(),chair.getZ()+.5);
        } else {
            p.teleportTo(chair.getX()+1.5,chair.getY(),chair.getZ()+.5);
            if(!TableSeating.sit(p,TABLE,0)) throw new AssertionError("Could not sit on generated chair");
        }
        stage=1;
    }

    private void inspect(ServerPlayer p) {
        if(stage==0) {
            if(!p.level().getBlockState(TABLE).is(SatoriMahjong.table()))
                throw new AssertionError("Did not reload the original saved table");
            var chair=TableSeating.chair(TABLE,0);
            if(p.level().getBlockState(chair.south()).is(Blocks.STONE)) {
                report.addProperty("obstacleIntact",p.level().getBlockState(chair.south().above()).is(Blocks.STONE));
                if(!report.get("obstacleIntact").getAsBoolean() || Math.abs(p.getX()-chair.getX()-.5)<.9)
                    throw new AssertionError("Blocked outward exit did not choose a side");
            }
            describe(p,"joined");
            joinedX=p.getX(); joinedZ=p.getZ();
            save();
            if(phase.equals("observe")) { stage=4; return; }
            if(p.isPassenger() || !p.level().noCollision(p,p.getBoundingBox().deflate(0.00001)))
                throw new AssertionError("Returning player is mounted or inside collision");
            stage=1;
        } else if(stage==2) {
            double walked=Math.hypot(p.getX()-joinedX,p.getZ()-joinedZ);
            if(walked<.8) return;
            report.addProperty("walked",walked);
            if(!TableSeating.sit(p,TABLE,0)) throw new AssertionError("Chair remained occupied");
            describe(p,"reseated");
            if(!(p.getVehicle() instanceof TableSeatEntity) || countSeats(p)!=1)
                throw new AssertionError("Expected exactly one occupied chair");
            save(); stage=3;
        } else if(stage==5 && !p.isPassenger()) {
            if(!p.level().noCollision(p,p.getBoundingBox().deflate(0.00001)))
                throw new AssertionError("Active dismount returned the player into a block");
            describe(p,"left"); save(); stage=4;
        }
    }

    private int countSeats(ServerPlayer p) {
        return p.level().getEntitiesOfClass(TableSeatEntity.class,new AABB(TABLE).inflate(5)).size();
    }

    private void describe(ServerPlayer p,String key) {
        var data=new JsonObject();
        data.addProperty("x",p.getX()); data.addProperty("y",p.getY()); data.addProperty("z",p.getZ());
        data.addProperty("mounted",p.getVehicle() instanceof TableSeatEntity);
        data.addProperty("clear",p.level().noCollision(p,p.getBoundingBox().deflate(.00001)));
        data.addProperty("seats",countSeats(p));
        report.add(key,data);
    }

    private void save() {
        try { Files.writeString(Path.of("chair-"+phase+".json"),report.toString()); }
        catch(IOException ex) { throw new UncheckedIOException(ex); }
    }

    private void client(Minecraft mc) {
        mc.options.pauseOnLostFocus=false;
        if(exit) { if(mc.screen instanceof TitleScreen) mc.stop(); return; }
        if(mc.player==null || stage==0) return;
        if(preparing()) {
            if((phase.equals("standing") || mc.player.getVehicle() instanceof TableSeatEntity) && ++ticks>=20) {
                var s=mc.getSingleplayerServer();
                if(s==null) return;
                if(stage==1) {
                    stage=2;
                    s.execute(()->{
                        var p=s.getPlayerList().getPlayers().getFirst();
                        var before=p.getVehicle();
                        s.getPlayerList().saveAll();
                        if(p.getVehicle()!=before || !phase.equals("standing") && before==null)
                            throw new AssertionError("Saving dismounted a live player");
                        describe(p,"beforeExit"); save();stage=3;
                    });
                } else if(stage==3) finish(mc);
            }
        } else if(stage==1 || stage==2) {
            // Move away from the table using the normal client movement input and server movement packets.
            mc.player.setYRot(0);
            mc.options.keyUp.setDown(true);
            if(++walkedTicks>2) stage=2;
        } else if(stage==3 && mc.player.getVehicle() instanceof TableSeatEntity && mc.screen instanceof SalasasaScreen screen) {
            mc.options.keyUp.setDown(false);
            stage=5; screen.leave();
        } else if(stage==4) finish(mc);
    }

    private void finish(Minecraft mc) {
        exit=true;
        mc.disconnectFromWorld(Component.literal("Seat reload QA"));
    }
}
