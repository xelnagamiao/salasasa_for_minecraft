package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import static org.junit.jupiter.api.Assertions.*;

import cn.salasasa.platform.HongqueWire;
import com.google.gson.JsonObject;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class HongqueTacticalClaimsTest {
    @Test void robotsAnnounceInPriorityOrderAndInterruptTheWaitingHuman() throws Exception {
        var events = new ArrayList<JsonObject>();
        try (var clock = new LocalTestClock()) {
            var names = new LinkedHashMap<UUID, String>();
            for (int i = 0; i < 4; i++) names.put(new UUID(0, i + 1), "Seat " + i);
            var game = new LocalMatch(clock, events::add, "hongque", names,
                    Map.of(new UUID(0, 2), 3, new UUID(0, 4), 2),
                    obj("bot_speed", "fast", "random_seed", "a".repeat(64)), () -> clock.now);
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
            game.phase = LocalMatch.Phase.HAND;
            game.ask(game.seats.get(0), List.of("discard"), new JsonObject());
            game.action(game.seats.get(0).id, HongqueWire.action(game.id, game.tick, "discard", "AX3", null, null));
            assertTrue(game.asks.containsKey(game.seats.get(2)));
            int outdated = game.tick;
            clock.until(() -> !game.seats.get(1).melds.isEmpty(), TimeUnit.SECONDS.toNanos(3));
            assertFalse(game.asks.containsKey(game.seats.get(2)));
            var latePass = HongqueWire.action(game.id, outdated, "pass", null, null, null);
            assertDoesNotThrow(() -> game.action(game.seats.get(2).id, latePass));
            latePass.addProperty("action_tick", outdated - 1);
            assertThrows(IllegalArgumentException.class, () -> game.action(game.seats.get(2).id, latePass));
            var motions = events.stream().filter(e -> str(e, "player", "").equals(game.seats.get(0).id.toString()))
                    .map(e -> e.getAsJsonObject("packet")).filter(Objects::nonNull)
                    .map(e -> e.getAsJsonObject("hongque_state")).filter(Objects::nonNull)
                    .flatMap(e -> e.getAsJsonArray("events").asList().stream())
                    .map(e -> e.getAsJsonObject()).toList();
            assertEquals(List.of(3, 1), motions.stream()
                    .filter(e -> str(e, "type", "").equals("claim_apply"))
                    .map(e -> num(e, "player", -1)).toList());
            assertTrue(motions.stream().anyMatch(e -> str(e, "type", "").equals("sequence")
                    && num(e, "player", -1) == 1 && flag(e, "silent", false)));
            assertTrue(game.seats.get(2).melds.isEmpty());
            assertTrue(game.seats.get(3).melds.isEmpty());
        }
    }
}
