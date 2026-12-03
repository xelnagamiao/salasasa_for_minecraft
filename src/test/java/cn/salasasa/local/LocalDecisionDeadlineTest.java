package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import static java.util.concurrent.TimeUnit.*;
import static org.junit.jupiter.api.Assertions.*;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonObject;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LocalDecisionDeadlineTest {
    final LocalTestClock clock = new LocalTestClock();
    final List<JsonObject> events = new ArrayList<>();
    LocalMatch game;

    @AfterEach void close() { clock.shutdownNow(); }

    TablePlayer start(String window) {
        var names = new LinkedHashMap<UUID, String>();
        for (int i = 0; i < 4; i++) names.put(new UUID(0, i + 1), "Player" + i);
        game = new LocalMatch(clock, events::add, "beginner", names, Map.of(),
                obj("random_seed", "%064x".formatted(2), "use_flowers", window.equals("flowers")),
                () -> clock.now);
        game.start();
        if (window.equals("claim") || window.equals("grace")) {
            game.window(LocalMatch.Phase.CLAIM);
            game.ask(game.seats.get(1), List.of("pass"), obj("is_tactical_recheck", window.equals("grace")));
            // Keep a second claim pending after the first timeout.
            game.seats.get(2).bank += 100;
            game.ask(game.seats.get(2), List.of("pass"), new JsonObject());
            return game.seats.get(1);
        }
        assertEquals(window.equals("flowers") ? LocalMatch.Phase.FLOWERS : LocalMatch.Phase.HAND, game.phase);
        return game.asks.keySet().iterator().next();
    }

    long reported(TablePlayer receiver) {
        String key = game.phase == LocalMatch.Phase.CLAIM ? "ask_other_action_info" : "ask_hand_action_info";
        var latest = events.stream().filter(e -> e.has("packet") && e.getAsJsonObject("packet").has(key)).toList();
        assertEquals(1, latest.size());
        var event = latest.getFirst();
        assertEquals(receiver.id.toString(), str(event, "player", ""));
        var prompt = event.getAsJsonObject("packet").getAsJsonObject(key);
        assertEquals(game.tick, num(prompt, "action_tick", -1));
        return num(prompt, "remaining_time_ms", -1) + num(prompt, "step_remaining_ms", -1);
    }

    @ParameterizedTest @ValueSource(strings = {"hand", "flowers", "claim", "grace"})
    void reopeningAndReturningKeepTheSameRemainingTimeAndActuallyExpireOnTime(String window) throws Exception {
        var p = start(window);
        var ask = game.asks.get(p);
        long due = game.deadlines.get(p);
        var original = game.alarms.get(p);
        clock.advance(clock.now + MILLISECONDS.toNanos(1100));
        events.clear();
        game.connection(p.id, true);
        assertSame(original, game.alarms.get(p));
        assertEquals(NANOSECONDS.toMillis(due - clock.now), reported(p));
        game.connection(p.id, false);
        assertEquals(50, game.alarms.get(p).getDelay(MILLISECONDS));
        clock.advance(clock.now + MILLISECONDS.toNanos(23));
        events.clear();
        game.connection(p.id, true);
        assertEquals(due, game.deadlines.get(p));
        assertEquals(due - clock.now, game.alarms.get(p).getDelay(NANOSECONDS));
        assertEquals(NANOSECONDS.toMillis(due - clock.now), reported(p));
        clock.advance(due - 1);
        assertSame(ask, game.asks.get(p));
        clock.advance(due);
        assertNotSame(ask, game.asks.get(p));
        assertNotEquals(LocalMatch.Phase.FINISHED, game.phase);
    }

    @ParameterizedTest @ValueSource(ints = {20, 95})
    void unattendedHumanActsAtTheEarlierOfTheDeadlineAndTheTakeoverDelay(int left) throws Exception {
        var p = start("hand");
        var ask = game.asks.get(p);
        long due = game.deadlines.get(p);
        clock.advance(due - MILLISECONDS.toNanos(left));
        game.connection(p.id, false);
        long takeover = clock.now + MILLISECONDS.toNanos(Math.min(left, 50));
        clock.advance(takeover - 1);
        assertSame(ask, game.asks.get(p));
        clock.advance(takeover);
        assertNotSame(ask, game.asks.get(p));
        game.connection(p.id, true);
        assertNotSame(ask, game.asks.get(p));
        assertFalse(p.hosted);
    }

    void ballot(String operation) {
        game.action(game.seats.getFirst().id, SalasasaProtocol.vote(game.id, operation));
        for (int i = 1; i < 4; i++)
            game.action(game.seats.get(i).id, SalasasaProtocol.vote(game.id, "agree"));
    }

    @Test void pauseAndResumePreserveOnlyTheTimeLeftEvenWhenTheSeatReconnects() throws Exception {
        var p = start("hand");
        var ask = game.asks.get(p);
        clock.advance(clock.now + MILLISECONDS.toNanos(3215));
        long left = game.deadlines.get(p) - clock.now;
        ballot("pause");
        clock.advance(clock.now + SECONDS.toNanos(3));
        game.connection(p.id, false);
        events.clear();
        game.connection(p.id, true);
        assertEquals(NANOSECONDS.toMillis(left), reported(p));
        assertFalse(game.alarms.containsKey(p));
        ballot("resume");
        clock.advance(clock.now + MILLISECONDS.toNanos(4999));
        assertSame(ask, game.asks.get(p));
        assertTrue(game.frozen());
        events.clear();
        clock.advance(clock.now + MILLISECONDS.toNanos(1));
        assertFalse(game.frozen());
        assertEquals(NANOSECONDS.toMillis(left), reported(p));
        long due = clock.now + left;
        assertEquals(due, game.deadlines.get(p));
        clock.advance(due - 1);
        assertSame(ask, game.asks.get(p));
        clock.advance(due);
        assertNotSame(ask, game.asks.get(p));
    }

    @Test void cancellingTimeoutAutomationRestoresOnlyTheOriginalTimeAndIsIdempotent() throws Exception {
        var p = start("hand");
        long due = game.deadlines.get(p);
        clock.advance(clock.now + SECONDS.toNanos(2));
        p.hosted = true;
        game.arm(p);
        clock.advance(clock.now + MILLISECONDS.toNanos(17));
        events.clear();
        game.connection(p.id, true);
        assertEquals(33, reported(p));
        var cancel = obj("type", "cancel_timeout_auto_moqie", "gamestate_id", game.id);
        game.action(p.id, cancel);
        var manual = game.alarms.get(p);
        assertEquals(due - clock.now, manual.getDelay(NANOSECONDS));
        game.action(p.id, cancel);
        assertSame(manual, game.alarms.get(p));
    }
}
