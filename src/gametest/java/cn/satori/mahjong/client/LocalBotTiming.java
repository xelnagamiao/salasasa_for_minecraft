package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/** Click the production start button, then observe three bot discards without any gameplay input. */
final class LocalBotTiming {
    static void run(ClientGameTestContext ctx) {
        var c = SalasasaClient.INSTANCE;
        ctx.runOnClient(mc -> click(mc,"设定游戏规则"));
        waitPage(ctx, SalasasaClient.Page.RULES);
        ctx.runOnClient(mc -> {
            c.settings.addProperty("random_seed", "%064x".formatted(20261206));
            click(mc, "创建房间");
        });
        ctx.waitFor(mc -> c.page == SalasasaClient.Page.SEAT && SalasasaClient.flag(c.seat,"created"));
        String[] kinds = {"高性能罗伯特","牌效罗伯特","麻雀罗伯特"};
        for (int i = 0; i < kinds.length; i++) {
            var label = kinds[i];
            int count = i + 1;
            ctx.runOnClient(mc -> click(mc,"添加机器人"));
            ctx.waitFor(mc -> visible(mc,label));
            ctx.runOnClient(mc -> click(mc,label));
            ctx.waitFor(mc -> c.seat.getAsJsonArray("seats").asList().stream()
                    .filter(s -> SalasasaClient.flag(s.getAsJsonObject(),"bot")).count() == count);
        }
        var start = new AtomicLong();
        var tick = new AtomicLong();
        var work = new AtomicLong();
        var total = new AtomicLong();
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (start.get() != 0) tick.set(System.nanoTime());
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (tick.get() != 0) {
                work.accumulateAndGet(System.nanoTime() - tick.getAndSet(0), Math::max);
                total.incrementAndGet();
            }
        });
        ctx.runOnClient(mc -> {
            if (c.seat.getAsJsonArray("seats").get(3).getAsJsonObject().get("botKind").getAsInt() != 3)
                throw new AssertionError("The high-performance bot must be first to act");
            System.out.println("LOCAL_BOT_TIMING click " + System.currentTimeMillis() + " " + c.seat.get("seats"));
            start.set(System.nanoTime());
            click(mc, "开始对局");
        });
        var results = new long[4];
        var firstBoard = new AtomicLong();
        var firstEnabled = new AtomicLong();
        try {
            ctx.waitFor(mc -> {
                if (!c.board.active || c.page != SalasasaClient.Page.GAME) return false;
                long now = Duration.ofNanos(System.nanoTime() - start.get()).toMillis();
                if (firstBoard.compareAndSet(0,now)) System.out.println("LOCAL_BOT_TIMING board " + now + " viewer " + c.board.viewer);
                if (c.board.viewer != 3) throw new AssertionError("Expected MC north for the fixed seed: "+c.board.viewer);
                var scene = c.board.scene();
                scene.sample(scene.now()).stream().filter(t -> t.key().startsWith("river-")).forEach(t -> {
                    if (results[t.seat()] == 0) {
                        results[t.seat()] = now;
                        System.out.println("LOCAL_BOT_TIMING discard seat=" + t.seat() + " elapsed=" + now);
                    }
                });
                if (buttons(mc).stream().anyMatch(b -> b.active && b.getY() == mc.screen.height - 24))
                    firstEnabled.compareAndSet(0, now);
                return results[0] != 0 && results[1] != 0 && results[2] != 0 && firstEnabled.get() != 0;
            }, 3000);
            ctx.takeScreenshot("local-bot-timing-three-unassisted-discards");
        } finally {
            start.set(0);
            String report = "board_ms=" + firstBoard + " discards_ms=" + Arrays.toString(results)
                    + " human_action_ms=" + firstEnabled + " max_server_tick_ms=" + work.get()/1_000_000.0
                    + " server_ticks=" + total + " no gameplay commands sent";
            System.out.println("LOCAL_BOT_TIMING " + report);
            try { Files.writeString(Path.of("local-bot-timing.txt"),report); }
            catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        }
    }
}
