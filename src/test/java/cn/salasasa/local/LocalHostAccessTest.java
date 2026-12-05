package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;

class LocalHostAccessTest {
    static JsonObject until(BlockingQueue<JsonObject> queue, Predicate<JsonObject> test)
            throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (true) {
            var item = queue.poll(Math.max(1, end - System.nanoTime()), TimeUnit.NANOSECONDS);
            assertNotNull(item, "Expected event was not delivered");
            assertNotEquals("failed", str(item, "event", ""), item::toString);
            if (test.test(item)) return item;
        }
    }

    static boolean isVote(JsonObject event, String phase) {
        var msg = event.getAsJsonObject("packet");
        return msg != null
                && msg.has("vote_info")
                && phase.equals(str(msg.getAsJsonObject("vote_info"), "phase", ""));
    }

    @Test
    void fourHumansCanPauseResumeAndResubmitOnlyValidActions() throws Exception {
        var players = new LinkedHashMap<UUID, String>();
        for (int i = 0; i < 4; i++) players.put(UUID.randomUUID(), "MC" + i);
        var q = new LinkedBlockingQueue<JsonObject>();
        try (var host = LocalRulesHost.open(q::add)) {
            host.start(
                    "beginner",
                    players,
                    Map.of(),
                    obj("use_flowers", false, "step_timer", 50, "round_timer", 50));
            var start = until(q, e -> str(e, "event", "").equals("started"));
            String id = str(start, "game", "");
            var msg =
                    until(
                            q,
                            e ->
                                    e.has("packet")
                                            && e.getAsJsonObject("packet")
                                                    .has("ask_hand_action_info")
                                            && !e.getAsJsonObject("packet")
                                                    .getAsJsonObject("ask_hand_action_info")
                                                    .getAsJsonArray("action_list")
                                                    .isEmpty());
            UUID actor = UUID.fromString(str(msg, "player", ""));
            var ask = msg.getAsJsonObject("packet").getAsJsonObject("ask_hand_action_info");
            host.resume(actor);
            var view = until(q, e -> str(e, "event", "").equals("packet")
                    && str(e, "player", "").equals(actor.toString())
                    && e.getAsJsonObject("packet").has("game_info"));
            var info = view.getAsJsonObject("packet").getAsJsonObject("game_info");
            int seat = num(info, "view_player_index", -1);
            var rows = info.getAsJsonArray("players_info");
            for (int i = 0; i < 4; i++)
                assertEquals(i == seat, rows.get(i).getAsJsonObject().has("hand_tiles"));
            int tile =
                    rows.get(seat).getAsJsonObject().getAsJsonArray("hand_tiles").get(0).getAsInt();
            var cut =
                    obj(
                            "type",
                            "gamestate/GB/cut_tile",
                            "gamestate_id",
                            id,
                            "TileId",
                            tile,
                            "cutIndex",
                            0,
                            "action_tick",
                            num(ask, "action_tick", 0));
            UUID other =
                    players.keySet().stream()
                            .filter(x -> !x.equals(actor))
                            .findFirst()
                            .orElseThrow();
            host.action(other, cut);
            until(q, e -> str(e, "event", "").equals("rejected"));
            host.action(
                    actor,
                    obj("type", "gamestate/vote_start", "gamestate_id", id, "vote_type", "pause"));
            for (UUID p : players.keySet())
                host.action(
                        p,
                        obj(
                                "type",
                                "gamestate/vote_response",
                                "gamestate_id",
                                id,
                                "vote",
                                "agree"));
            var pause = until(q, e -> isVote(e, "paused"));
            assertEquals(
                    4,
                    num(pause.getAsJsonObject("packet").getAsJsonObject("vote_info"), "agree", 0));
            host.action(actor, cut);
            until(q, e -> str(e, "event", "").equals("rejected"));
            host.disconnect(other);
            host.resume(other);
            var snap =
                    until(
                            q,
                            e ->
                                    str(e, "player", "").equals(other.toString())
                                            && e.has("packet")
                                            && e.getAsJsonObject("packet").has("game_info"));
            assertNotEquals(
                    seat,
                    num(
                            snap.getAsJsonObject("packet").getAsJsonObject("game_info"),
                            "view_player_index",
                            -1));
            host.action(actor, obj("type", "gamestate/vote_resume", "gamestate_id", id));
            for (UUID p : players.keySet())
                host.action(
                        p,
                        obj(
                                "type",
                                "gamestate/vote_response",
                                "gamestate_id",
                                id,
                                "vote",
                                "agree"));
            until(q, e -> isVote(e, "idle"));
            host.action(actor, cut);
            until(
                    q,
                    e ->
                            e.has("packet")
                                    && e.getAsJsonObject("packet").has("do_action_info")
                                    && e.getAsJsonObject("packet")
                                            .getAsJsonObject("do_action_info")
                                            .has("cut_tile"));
            host.action(actor, cut);
            until(q, e -> str(e, "event", "").equals("rejected"));
            for (UUID p : players.keySet()) host.disconnect(p);
            until(q, e -> str(e, "event", "").equals("ended"));
        }
    }

    @Test
    void waitingPreviewRunsInClientJvmForEveryRule() throws Exception {
        var q = new LinkedBlockingQueue<JsonObject>();
        try (var host = LocalRulesHost.openHints(q::add)) {
            for (String rule : List.of("GB", "riichi", "sichuan")) {
                host.hints(
                        obj(
                                "request",
                                42,
                                "rule",
                                rule,
                                "hand",
                                List.of(11, 11, 11, 12, 12, 12, 13, 13, 13, 14, 14, 14, 19),
                                "melds",
                                List.of(),
                                "minimum",
                                1,
                                "fan",
                                true,
                                "seatWind",
                                1,
                                "roundWind",
                                0,
                                "flowers",
                                0,
                                "dingque",
                                2,
                                "dora",
                                List.of(),
                                "riichi",
                                false,
                                "config",
                                new JsonObject()));
                var e = until(q, v -> str(v, "event", "").equals("hints"));
                assertFalse(e.has("error"), e::toString);
                var waits = e.getAsJsonObject("waits").getAsJsonArray("0");
                var row =
                        waits.asList().stream()
                                .map(JsonElement::getAsJsonObject)
                                .filter(r -> num(r, "tile", 0) == 19)
                                .findFirst()
                                .orElseThrow();
                assertTrue(num(row, "tsumo", 0) > 0, e::toString);
            }
        }
    }
}
