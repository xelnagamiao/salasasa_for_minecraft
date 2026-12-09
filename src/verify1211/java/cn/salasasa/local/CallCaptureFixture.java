package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import com.google.gson.JsonObject;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Legal Mahjong deals and server emissions for the native client visual check. */
public final class CallCaptureFixture {
    public record Scenario(String viewer, JsonObject start, JsonObject nearbyStart,
                           List<JsonObject> discard, List<JsonObject> chow,
                           List<JsonObject> resolution, JsonObject reconnect) {}

    private CallCaptureFixture() {}

    public static Scenario play(boolean kong) throws Exception {
        return play(kong, 0);
    }

    public static Scenario ownKong() throws Exception {
        return play(true, 2);
    }

    private static Scenario play(boolean kong, int viewSeat) throws Exception {
        try (var clock = new Clock()) {
            List<JsonObject> events = new ArrayList<>();
            Map<UUID, String> names = new LinkedHashMap<>();
            for (int seat = 0; seat < 4; seat++) names.put(new UUID(0, seat + 1), "Seat " + seat);
            var game = new LocalMatch(clock, events::add, "advanced", names, Map.of(),
                    obj("random_seed", "5c".repeat(32), "tactical_call", !kong, "claim_protection", false,
                            "use_flowers", false, "open_cuohe", false, "hepai_limit", 64), () -> clock.now);
            game.start();
            game.clearWindow();
            game.turn = game.dealer = 0;
            setDeal(game, kong);
            var discarder = game.seats.getFirst();
            var viewer = game.seats.get(viewSeat);
            var start = game.snapshot(viewer);
            var nearbyStart = game.publicSnapshot();
            events.clear();
            // The real game engine checks the discarded tile, offers and resulting meld.
            game.discard(discarder, discarder.hand.size() - 1, -1, false);
            var discard = copyAndClear(events);
            List<JsonObject> chow = List.of();
            int caller = kong ? 2 : 3;
            if (!kong) {
                require(LocalMatch.choices(game.asks.get(game.seats.get(1))).contains("chi_left"), "Chow missing");
                require(LocalMatch.choices(game.asks.get(game.seats.get(3))).equals(List.of("peng", "pass", "force_pass")),
                        "Expected a pung rather than a kong or win");
                require(game.asks.get(game.seats.get(2)) == null, "Opposite seat cannot claim this discard");
                reply(game, 1, "chi_left");
                clock.until(() -> game.asks.containsKey(game.seats.get(3))
                        && flag(game.asks.get(game.seats.get(3)), "is_tactical_recheck", false));
                require(game.seats.stream().allMatch(seat -> seat.melds.isEmpty()), "A provisional chow took the tile");
                require(discarder.river.equals(List.of(15)), "Provisional chow changed the river");
                chow = copyAndClear(events);
            }
            reply(game, caller, kong ? "gang" : "peng");
            clock.until(() -> game.phase == LocalMatch.Phase.HAND);
            var resolution = copyAndClear(events);
            require(discarder.river.isEmpty() && game.seats.get(caller).melds.size() == 1,
                    "Expected the winner alone to take the discard");
            require(game.seats.stream().filter(seat -> !seat.melds.isEmpty()).count() == 1,
                    "Another player acquired a meld");
            var commit = resolution.stream().filter(e -> str(e, "player", "").equals(viewer.id.toString()))
                    .map(e -> e.getAsJsonObject("packet").getAsJsonObject("do_action_info"))
                    .filter(e -> e != null && e.has("combination_mask")).findFirst().orElseThrow();
            require(num(commit, "cut_from_player", -1) == 0 && num(commit, "action_player", -1) == caller
                    && flag(commit, "silent", false) == !kong && !flag(commit, "is_claim", false),
                    "The recipient did not receive the authoritative resolution");
            var publicCalls = java.util.stream.Stream.concat(chow.stream(), resolution.stream())
                    .filter(e -> str(e, "event", "").equals("worldCall"))
                    .map(e -> str(e.getAsJsonObject("packet"), "action", "")).toList();
            require(publicCalls.equals(kong ? List.of("GANG") : List.of("CHI", "PENG")),
                    "Unexpected rule emissions: " + publicCalls);
            return new Scenario(viewer.id.toString(), start, nearbyStart, discard, chow, resolution, game.snapshot(viewer));
        }
    }

    private static void setDeal(LocalMatch game, boolean kong) {
        game.wall = new LocalWall("guobiao", false, false, new TableRandom(BigInteger.valueOf(308)));
        List<List<Integer>> reserved = kong
                ? List.of(List.of(15), List.of(), List.of(15, 15, 15), List.of())
                : List.of(List.of(15), List.of(13, 14), List.of(), List.of(15, 15));
        for (var hand : reserved)
            for (int tile : hand) require(game.wall.tiles.remove(Integer.valueOf(tile)), "Invented tile " + tile);
        for (int seat = 0; seat < 4; seat++) {
            var player = game.seats.get(seat);
            player.hand.clear();
            player.name = List.of("出牌者", "下家", "对家", "上家").get(seat);
            player.drawn = seat == 0;
            if (seat != 0) player.hand.addAll(reserved.get(seat));
            // Fill from the remaining wall without giving the other seats an unrelated claim on 15.
            while (player.hand.size() < 13) {
                var next = game.wall.tiles.stream().filter(tile -> tile < 13 || tile > 17).findFirst().orElseThrow();
                game.wall.tiles.remove(next);
                player.hand.add(next);
            }
            player.hand.sort(Integer::compare);
            if (seat == 0) player.hand.add(15);
        }
    }

    private static void reply(LocalMatch game, int seat, String action) {
        game.action(game.seats.get(seat).id, obj("type", "gamestate/GB/send_action", "gamestate_id", game.id,
                "action", action, "action_tick", game.tick));
    }

    private static List<JsonObject> copyAndClear(List<JsonObject> events) {
        var copy = List.copyOf(events);
        events.clear();
        return copy;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    private static final class Clock extends ScheduledThreadPoolExecutor {
        private long now = TimeUnit.HOURS.toNanos(1), serial;
        private final PriorityQueue<Alarm> scheduled = new PriorityQueue<>();

        Clock() { super(1); }

        private final class Alarm extends FutureTask<Void> implements ScheduledFuture<Void> {
            private final long at, sequence = serial++;
            Alarm(Runnable action, long at) { super(action, null); this.at = at; }
            @Override public long getDelay(TimeUnit unit) { return unit.convert(at - now, TimeUnit.NANOSECONDS); }
            @Override public int compareTo(Delayed other) {
                var alarm = (Alarm) other;
                int byTime = Long.compare(at, alarm.at);
                return byTime != 0 ? byTime : Long.compare(sequence, alarm.sequence);
            }
        }

        @Override public ScheduledFuture<?> schedule(Runnable action, long delay, TimeUnit unit) {
            var next = new Alarm(action, now + unit.toNanos(delay));
            scheduled.add(next);
            return next;
        }

        void until(BooleanSupplier done) throws Exception {
            long limit = now + TimeUnit.SECONDS.toNanos(2);
            while (!done.getAsBoolean()) {
                var alarm = scheduled.poll();
                if (alarm == null || alarm.at > limit) throw new IllegalStateException("No claim result");
                if (alarm.isCancelled()) continue;
                now = alarm.at;
                alarm.run();
                if (!alarm.isCancelled()) alarm.get();
            }
        }
    }
}
