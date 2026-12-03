package cn.salasasa.local;

import com.google.gson.JsonObject;

import java.util.*;
import java.util.concurrent.*;

/** Recipient-specific discard and follow-up timing for pure-human rooms with claim protection. */
final class ClaimDelivery {
    record Message(TablePlayer view, JsonObject data, boolean observers) {}

    private final LocalMatch game;
    private final List<Message> staging = new ArrayList<>();
    private final Map<TablePlayer, List<Message>> hidden = new LinkedHashMap<>();
    private final Map<TablePlayer, Long> fifo = new HashMap<>(), unveiled = new HashMap<>();
    private boolean collecting;
    private int generation;

    ClaimDelivery(LocalMatch game) {
        this.game = game;
    }

    void begin() {
        flush();
        unveiled.clear();
        collecting =
                Wire.flag(game.config, "claim_protection", false)
                        && game.seats.stream().allMatch(p -> p.bot < 0);
    }

    void send(TablePlayer view, JsonObject packet, boolean observers) {
        var message = new Message(view, packet, observers);
        if (collecting) {
            staging.add(message);
            return;
        }
        if (hidden.containsKey(view)) {
            hidden.get(view).add(message);
            return;
        }
        queue(message);
    }

    void decide(TablePlayer source, Map<TablePlayer, JsonObject> asks) {
        if (!collecting) return;
        collecting = false;
        boolean protect =
                !asks.isEmpty()
                        && asks.values().stream()
                                .flatMap(a -> LocalMatch.choices(a).stream())
                                .noneMatch(a -> a.startsWith("hu"));
        if (protect)
            for (var seat : game.seats)
                if (seat != source && !asks.containsKey(seat)) hidden.put(seat, new ArrayList<>());
        for (var item : staging) {
            var pending = hidden.get(item.view);
            if (pending == null) queue(item);
            else pending.add(item);
        }
        staging.clear();
        if (!hidden.isEmpty()) {
            int revision = ++generation;
            game.loop.schedule(
                    () -> {
                        if (revision == generation) flush();
                    },
                    1300,
                    TimeUnit.MILLISECONDS);
        }
    }

    void flush() {
        generation++;
        long now = System.nanoTime();
        for (var entry : hidden.entrySet()) {
            for (var item : entry.getValue()) queue(item);
            unveiled.put(entry.getKey(), Math.max(now, fifo.getOrDefault(entry.getKey(), 0L)));
        }
        hidden.clear();
    }

    void finish(boolean called) {
        flush();
        if (!called) unveiled.clear();
    }

    private void queue(Message item) {
        JsonObject action = item.data.getAsJsonObject("do_action_info");
        long now = System.nanoTime(), next = Math.max(now, fifo.getOrDefault(item.view, 0L));
        boolean meld =
                action != null
                        && action.getAsJsonArray("action_list").asList().stream()
                                .anyMatch(
                                        e -> {
                                            String a = e.getAsString();
                                            return a.startsWith("chi_")
                                                    || a.equals("peng")
                                                    || a.equals("gang");
                                        });
        Long shown = unveiled.get(item.view);
        if (shown != null && meld)
            next = Math.max(next, shown + TimeUnit.MILLISECONDS.toNanos(700));
        fifo.put(
                item.view,
                shown != null && meld ? next + TimeUnit.MILLISECONDS.toNanos(500) : next);
        if (meld) unveiled.remove(item.view);
        if (next <= now) game.sendNow(item.view, item.data, item.observers);
        else
            game.loop.schedule(
                    () -> game.sendNow(item.view, item.data, item.observers),
                    next - now,
                    TimeUnit.NANOSECONDS);
    }

    long drainDelay() {
        return Math.max(
                0,
                Collections.max(fifo.isEmpty() ? List.of(0L) : fifo.values()) - System.nanoTime());
    }
}
