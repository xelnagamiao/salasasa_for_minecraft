package cn.salasasa.local;

import static cn.salasasa.local.Wire.obj;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One serial mailbox per table. Rule evaluation never occupies a Minecraft tick thread. */
public final class LocalRulesHost implements AutoCloseable {
    private final ScheduledThreadPoolExecutor executor;
    private final Consumer<JsonObject> receiver;
    private LocalMatch match;

    private LocalRulesHost(Consumer<JsonObject> receiver) {
        this.receiver = Objects.requireNonNull(receiver);
        executor =
                new ScheduledThreadPoolExecutor(
                        1, r -> { Thread t = new Thread(r, "Salasasa local rules"); t.setDaemon(true); return t; });
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    public static LocalRulesHost open(Consumer<JsonObject> events) throws IOException {
        return new LocalRulesHost(events);
    }

    public static LocalRulesHost openHints(Consumer<JsonObject> events) throws IOException {
        return new LocalRulesHost(events);
    }

    private void run(UUID user, Runnable task) {
        executor.execute(
                () -> {
                    try {
                        task.run();
                    } catch (IllegalArgumentException
                            | ClassCastException
                            | UnsupportedOperationException ex) {
                        receiver.accept(
                                user == null
                                        ? obj("event", "failed", "message", ex.getMessage())
                                        : obj(
                                                "event",
                                                "rejected",
                                                "player",
                                                user,
                                                "message",
                                                ex.getMessage()));
                    } catch (RuntimeException ex) {
                        receiver.accept(obj("event", "failed", "message", ex.toString()));
                    }
                });
    }

    public void start(
            String preset, Map<UUID, String> players, Map<UUID, Integer> bots, JsonObject options) {
        if (players.size() != cn.salasasa.platform.RuleCatalog.seatCountForPreset(preset))
            throw new IllegalArgumentException("玩家人数与规则不匹配");
        var seats = new LinkedHashMap<>(players);
        var kinds = Map.copyOf(bots);
        var config = options == null ? new JsonObject() : options.deepCopy();
        run(
                null,
                () -> {
                    if (match != null) throw new IllegalStateException("One match per host");
                    match = new LocalMatch(executor, receiver, preset, seats, kinds, config);
                    match.start();
                });
    }

    public void hints(JsonObject request) {
        var copy = request.deepCopy();
        run(
                null,
                () -> {
                    JsonObject response = obj("event", "hints", "request", copy.get("request"));
                    try {
                        response.add("waits", LocalScoring.hints(copy));
                    } catch (RuntimeException ex) {
                        response.addProperty("error", ex.toString());
                    }
                    receiver.accept(response);
                });
    }

    public void action(UUID p, JsonObject packet) {
        var copy = packet.deepCopy();
        run(p, () -> match.action(p, copy));
    }

    public void revealHand(UUID owner, int serial) {
        run(owner, () -> {
            if (match != null && match.serial == serial) match.revealHand(owner);
        });
    }

    public void resume(UUID p) {
        run(p, () -> match.connection(p, true));
    }

    public void disconnect(UUID p) {
        run(p, () -> match.connection(p, false));
    }

    public void kickBot(UUID botId) {
        run(null, () -> { if (match != null) match.kickBot(botId); });
    }

    public void addBotAtSeat(UUID oldId, UUID botId, String botName, int botKind) {
        run(null, () -> { if (match != null) match.addBotAtSeat(oldId, botId, botName, botKind); });
    }

    public void vacateSeat(UUID humanId, UUID replacementId) {
        run(null, () -> { if (match != null) match.vacateSeat(humanId, replacementId); });
    }

    public void humanTakeOver(UUID oldId, UUID humanId, String humanName) {
        run(humanId, () -> { if (match != null) match.humanTakeOver(oldId, humanId, humanName); });
    }

    public void close() {
        executor.shutdownNow();
    }
}
