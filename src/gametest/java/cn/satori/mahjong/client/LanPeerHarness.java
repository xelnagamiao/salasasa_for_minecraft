package cn.satori.mahjong.client;

import cn.satori.mahjong.*;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

import java.net.InetAddress;
import java.nio.file.*;
import java.util.Locale;

/** Drives four ordinary client processes on a loopback-only integrated server. Test JAR only. */
public final class LanPeerHarness implements ClientModInitializer {
    private static final BlockPos CENTER = new BlockPos(0, -60, 0);
    private int peer, port, ticks, frames, moves;
    private boolean listening, ready, seenBoard, created;
    private Path report;
    private MixedPeerHarness mixed;
    private FourSeatReplay windReplay;
    private SeatLayoutCapture seatLayouts;

    private ThreeHumanTable threeHumans;

    @Override
    public void onInitializeClient() {
        String raw = System.getProperty("salasasa.qa.peer");
        if (raw == null) return;
        peer = Integer.parseInt(raw);
        port = Integer.getInteger("salasasa.qa.port");
        report = Path.of(System.getProperty("salasasa.qa.report"));
        if (Boolean.getBoolean("salasasa.qa.threeHumans")) threeHumans=new ThreeHumanTable(peer, report, this::note);
        if (System.getProperty("salasasa.qa.mixedAccounts") != null) mixed = new MixedPeerHarness(peer, report, this::note);
        if (System.getProperty("salasasa.qa.windReplay") != null) windReplay = new FourSeatReplay(peer, report, this::note);
        if (System.getProperty("salasasa.qa.layoutAccounts") != null) seatLayouts = new SeatLayoutCapture(peer,report,this::note);
        if (peer == 0)
            ServerTickEvents.END_SERVER_TICK.register(
                    server -> {
                        var level = server.overworld();
                        if (!listening && !server.getPlayerList().getPlayers().isEmpty()) {
                            try {
                                ActivePublicReturn.checkLegacyEntry(server.getPlayerList().getPlayers().getFirst(), report);
                                level.getChunkAt(CENTER);
                                for (var pos : TableAssembly.footprint(CENTER)) {
                                    level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                                    level.setBlockAndUpdate(
                                            pos.above(), Blocks.AIR.defaultBlockState());
                                    level.setBlockAndUpdate(
                                            pos.below(), Blocks.SMOOTH_STONE.defaultBlockState());
                                }
                                level.setBlockAndUpdate(
                                        CENTER, SatoriMahjong.table().defaultBlockState());
                                TableAssembly.assemble(level, CENTER);
                                server.setUsesAuthentication(false);
                                server.getConnection()
                                        .startTcpServerListener(
                                                InetAddress.getByName("127.0.0.1"), port);
                                listening = true;
                                note("listening");
                            } catch (Exception e) {
                                throw new IllegalStateException(e);
                            }
                        }
                        if (!listening || server.getTickCount() % 20 != 0) return;
                        ActivePublicReturn.observePlatformPoll(level, CENTER, report);
                        for (var p : server.getPlayerList().getPlayers()) {
                            var n = p.getGameProfile().name();
                            int i=SeatLayoutCapture.physicalNames().indexOf(n);
                            if (Boolean.getBoolean("salasasa.qa.voteMembership") && i>=0
                                    && cn.salasasa.local.NativeVoteTrace.keepOffChair(i,report)) {
                                if(p.isPassenger())p.stopRiding();
                                continue;
                            }
                            if (i<0 || p.isPassenger()) continue;
                            if (ActivePublicReturn.holdAutoMount(report, i)) continue;
                            if (!SoloMixedLobby.canMount(i, report) || !MixedSeatReentry.canMount(report,i)) continue;
                            var pos = TableSeating.chair(CENTER, i);
                            p.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
                            TableSeating.sit(p, CENTER, i);
                        }
                    });
        ClientTickEvents.END_CLIENT_TICK.register(this::drive);
    }

    private void note(String value) {
        try {
            Files.writeString(
                    report.resolve("peer-" + peer + ".log"),
                    value + "\n",
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void drive(Minecraft mc) {
        ticks++;
        if (ticks % 20 == 0 && Files.exists(report.resolve("stop"))) {
            mc.stop();
            return;
        }
        mc.options.pauseOnLostFocus = false;
        if (threeHumans != null) { threeHumans.drive(mc); return; }
        if (seatLayouts != null) { seatLayouts.drive(mc); return; }
        if (mixed != null && mixed.auxiliary(mc)) return;
        if (windReplay != null && windReplay.drive(mc)) return;
        if (!(mc.screen instanceof SalasasaScreen page)) return;
        if (mixed != null) { mixed.drive(mc, page); return; }
        var c = SalasasaClient.INSTANCE;
        if (created && c.page == SalasasaClient.Page.RULES && !SalasasaClient.flag(c.seat,"created")) {
            SalasasaClientCapture.click(mc,"创建房间");return;
        }
        if (!ready
                && c.page == SalasasaClient.Page.SEAT
                && c.seat.getAsJsonArray("seats").asList().stream()
                        .allMatch(s -> s.getAsJsonObject().has("name"))) {
            if (!SalasasaClient.flag(c.seat,"created")) {
                if (peer==0 && !created) {
                    SalasasaClientCapture.click(mc,"设定游戏规则");
                    created=true;
                }
                return;
            }
            if (ticks % 10 == 0) {
                for (var e : page.children())
                    if (e instanceof Button b
                            && b.active
                            && b.getMessage().getString().equals(SalasasaClient.flag(c.seat,"host") ? "开始对局" : "准备")) {
                        press(b);
                        ready = true;
                        note("four occupied seats; pressed ready");
                        break;
                    }
            }
        }
        if (c.page != SalasasaClient.Page.GAME || !c.board.active) return;
        if (!seenBoard) {
            note("game=" + c.board.id + " viewer=" + c.board.viewer);
            seenBoard = true;
        }
        if (peer == 0 && ticks % 2 == 0 && frames < 180) {
            var file = report.resolve(String.format(Locale.ROOT, "frame-%04d.png", frames++));
            Screenshot.takeScreenshot(
                    mc.getMainRenderTarget(),
                    image -> {
                        try (image) {
                            image.writeToFile(file);
                        } catch (Exception err) {
                            throw new IllegalStateException(err);
                        }
                    });
        }
        if (ticks % 12 != 0 || moves >= 12) return;
        var buttons =
                page.children().stream()
                        .filter(Button.class::isInstance)
                        .map(Button.class::cast)
                        .filter(b -> b.active)
                        .filter(b -> !b.getMessage().getString().contains("听张"))
                        .toList();
        var pick =
                buttons.stream()
                        .filter(b -> b.getMessage().getString().equals("跳过"))
                        .findFirst()
                        .or(
                                () ->
                                        buttons.stream()
                                                .filter(
                                                        b ->
                                                                !b.getMessage()
                                                                                .getString()
                                                                                .contains("立直")
                                                                        && !b.getMessage()
                                                                                .getString()
                                                                                .contains("取消"))
                                                .findFirst());
        if (pick.isPresent()) {
            var button = pick.get();
            note("action=" + button.getMessage().getString());
            press(button);
            moves++;
        }
    }

    static void press(Button b) {
        var event =
                new net.minecraft.client.input.MouseButtonEvent(
                        b.getX() + b.getWidth() / 2.,
                        b.getY() + b.getHeight() / 2.,
                        new net.minecraft.client.input.MouseButtonInfo(0, 0));
        if (!b.mouseClicked(event, false)) throw new AssertionError("button did not receive click");
    }
}
