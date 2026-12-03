package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableSeating;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

/** Keep actual Minecraft connections alive across opt-in QA tables in one isolated world. */
final class OrderedRosterBatch {
    private final Path root;
    private final List<String> plan;
    private final int peers, peer, port;
    private int current, startedTick, launchTick;
    private boolean listening, prepared, retired;
    private BotRosterCapture player;

    OrderedRosterBatch(Path root) {
        this.root = root;
        plan = json(root.resolve("batch.json")).asList().stream().map(v -> v.getAsString()).toList();
        peers = Integer.getInteger("salasasa.qa.batchPeerCount");
        peer = Integer.getInteger("salasasa.qa.rosterPeer", -1);
        port = Integer.getInteger("salasasa.qa.port", 0);
    }

    void start() {
        if (peer < 0) ServerTickEvents.END_SERVER_TICK.register(server -> {
            try { host(server); }
            catch (RuntimeException | AssertionError ex) { mark(root,"failed-host",ex.toString()); throw ex; }
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            mc.options.pauseOnLostFocus = false;
            if (Files.exists(root.resolve("stop"))) { mc.stop(); return; }
            if (peer < 0 || mc.player == null || mc.level == null || current >= plan.size()) return;
            try { play(mc); }
            catch (RuntimeException | AssertionError ex) { mark(root,"failed-" + peer, folder() + " " + ex); throw ex; }
        });
    }

    private void host(MinecraftServer server) {
        var level = server.overworld();
        if (!listening) {
            var host = server.getPlayerList().getPlayerByName("RotorHost");
            if (host == null) return;
            server.setUsesAuthentication(false);
            try { server.getConnection().startTcpServerListener(InetAddress.getByName("127.0.0.1"), port); }
            catch (IOException e) { throw new UncheckedIOException(e); }
            host.setGameMode(GameType.SPECTATOR);
            host.teleportTo(8.5,-56,8.5);
            for (int x : List.of(0, 16)) {
                var center = new BlockPos(x,-60,0);
                level.getChunkAt(center);
                for (int i=-4; i<=4; i++) for (int z=-4; z<=4; z++) {
                    level.setBlockAndUpdate(center.offset(i,-1,z),Blocks.SMOOTH_STONE.defaultBlockState());
                    for (int dy=0; dy<3; dy++) level.setBlockAndUpdate(center.offset(i,dy,z),Blocks.AIR.defaultBlockState());
                }
            }
            mark(root,"listening","tcp");
            listening = true;
        }
        if (current >= plan.size()) return;
        var dir = folder();
        if (!prepared) {
            if (server.getTickCount() < launchTick) return;
            for (int i=0; i<peers; i++)
                if (server.getPlayerList().getPlayerByName("SallasQA" + i) == null) return;
            var chairs = parse(dir.resolve("case.json")).getAsJsonObject().getAsJsonArray("humans");
            var center = position();
            for (int i=0; i<peers; i++) {
                var remote = server.getPlayerList().getPlayerByName("SallasQA" + i);
                var outward = TableSeating.outward(chairs.get(i).getAsInt());
                remote.setGameMode(GameType.CREATIVE);
                remote.teleportTo(center.getX()+.5+3*outward.getStepX(),center.getY(),center.getZ()+.5+3*outward.getStepZ());
                if (i==0) remote.getInventory().setItem(0,SatoriMahjong.table().asItem().getDefaultInstance());
            }
            mark(dir,"setup","ready");
            prepared=true;
            startedTick=server.getTickCount();
            return;
        }
        if (server.getTickCount() - startedTick > 2400)
            throw new AssertionError("No complete native first circuit within 2,400 ticks: " + dir);
        if (!retired) {
            for (int i=0;i<peers;i++) if (!Files.exists(dir.resolve("verified-"+i+".json"))) return;
            mark(dir,"retire","confirmed");
            retired=true;
            return;
        }
        for (int i=0;i<peers;i++) if (!Files.exists(dir.resolve("retired-"+i))) return;
        for (int i=0;i<peers;i++) server.getPlayerList().getPlayerByName("SallasQA"+i).stopRiding();
        level.destroyBlock(position(),false);
        if (level.getBlockEntity(position()) != null) throw new AssertionError("Table entity persisted after removal");
        mark(dir,"closed","removed");
        current++;
        prepared=false;
        retired=false;
        launchTick=server.getTickCount()+8;
        if (current==plan.size()) mark(root,"batch-complete","all tables removed");
    }

    private void play(Minecraft mc) {
        var dir = folder();
        if (!Files.exists(dir.resolve("setup"))) return;
        if (Files.exists(dir.resolve("retire"))) {
            if (player != null) player.stopPeer();
            if (mc.screen != null) mc.screen.onClose();
            mark(dir,"retired-"+peer,"ready");
            player=null;
            current++;
            return;
        }
        if (player==null) {
            player=new BotRosterCapture();
            player.startPeer(dir,position(),peer,true);
        }
        player.step(mc);
    }

    private Path folder() { return root.resolve(plan.get(current)); }
    private BlockPos position() { return new BlockPos(current % 2 * 16,-60,0); }
    private static com.google.gson.JsonElement parse(Path path) {
        try { return JsonParser.parseString(Files.readString(path)); }
        catch(IOException e) { throw new UncheckedIOException(e); }
    }
    private static JsonArray json(Path path) { return parse(path).getAsJsonArray(); }
    private static void mark(Path dir,String name,String text) {
        try { Files.writeString(dir.resolve(name),text); }
        catch(IOException e) { throw new UncheckedIOException(e); }
    }
}

