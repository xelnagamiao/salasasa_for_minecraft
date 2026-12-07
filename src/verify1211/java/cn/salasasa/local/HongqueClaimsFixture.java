package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.platform.HongqueWire;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.function.Consumer;

/** Pinned legal claim choices shared by the before and after Minecraft captures. */
public final class HongqueClaimsFixture implements AutoCloseable {
    private final ScheduledThreadPoolExecutor loop = new ScheduledThreadPoolExecutor(1);
    private final LocalMatch game;
    private final UUID observer = new UUID(0, 3);

    public HongqueClaimsFixture(Consumer<JsonObject> viewer) {
        var names = new LinkedHashMap<UUID, String>();
        names.put(new UUID(0, 1), "FixtureDiscarder");
        names.put(new UUID(0, 2), "FixtureHighBot");
        names.put(observer, "Verify1211");
        names.put(new UUID(0, 4), "FixtureLowBot");
        game = new LocalMatch(loop, envelope -> {
            if (str(envelope, "player", "").equals(observer.toString()) && envelope.has("packet"))
                viewer.accept(envelope.getAsJsonObject("packet"));
        }, "hongque", names, Map.of(new UUID(0, 2), 3, new UUID(0, 4), 2),
                obj("bot_speed", "medium", "local_mode", "casual", "random_seed", "a".repeat(64)), System::nanoTime);
        game.start();
        game.clearWindow();
        for (var player : game.seats) {
            player.hand.clear();
            player.drawn = false;
        }
        game.seats.get(0).hand.add(1003);
        game.seats.get(1).hand.addAll(List.of(1001, 1002, 1039, 1128));
        game.seats.get(2).hand.addAll(List.of(1004, 1005, 1049, 1138));
        game.seats.get(3).hand.addAll(List.of(1006, 1009, 1059, 1118));
        game.turn = 0;
        game.window(LocalMatch.Phase.HAND);
        game.ask(game.seats.getFirst(), List.of("discard", "supplement"), new JsonObject());
        game.connection(observer, true);
    }

    public void supplement() { action("supplement", null); }
    public void discard() { action("discard", "AX3"); }

    private void action(String type, String tile) {
        loop.execute(() -> game.action(game.seats.getFirst().id,
                HongqueWire.action(game.id, game.tick, type, tile, null, null)));
    }

    public void answerHuman() {
        loop.execute(() -> {
            var ask = game.asks.get(game.seats.get(2));
            if (ask != null && game.phase == LocalMatch.Phase.CLAIM &&
                    game.seats.getFirst().river.contains(1003))
                game.action(observer, HongqueWire.action(game.id, game.tick, "pass", null, null, null));
        });
    }

    @Override public void close() { loop.shutdownNow(); }
}
