package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.concurrent.*;

class LocalMatchIntegrationTest {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "beginner",
                "intermediate",
                "advanced",
                "majsoul",
                "tenhou",
                "sichuan",
                "sichuan_exchange"
            })
    void mixedSeatsFinishWithoutExternalServices(String preset) throws Exception {
        var inbox = new LinkedBlockingQueue<JsonObject>();
        var players = new LinkedHashMap<UUID, String>();
        for (int i = 0; i < 4; i++) players.put(UUID.randomUUID(), "MC" + i);
        var ids = new ArrayList<>(players.keySet());
        var human = ids.getFirst();
        var observer = UUID.randomUUID();
        var config =
                obj(
                        "game_round",
                        1,
                        "random_seed",
                        "%064x".formatted(20261206),
                        "bot_speed",
                        "instant",
                        "round_timer",
                        10,
                        "step_timer",
                        5,
                        "open_xiru",
                        false);
        var hands = new ArrayList<Integer>();
        int view = -1, missing = 0;
        boolean ended = false, watched = false, sawObserver = false;
        Set<Integer> cuts = new HashSet<>();
        Set<Integer> rounds = new HashSet<>();
        try (var host = LocalRulesHost.open(inbox::add)) {
            host.start(
                    preset, players, Map.of(ids.get(1), 0, ids.get(2), 2, ids.get(3), 3), config);
            for (int n = 0; n < 40000 && !ended; n++) {
                var event = inbox.poll(16, TimeUnit.SECONDS);
                assertNotNull(event, "No response from table: " + preset + " rounds=" + rounds);
                String kind = str(event, "event", "");
                assertFalse(kind.equals("failed") || kind.equals("rejected"), event::toString);
                if (kind.equals("ended")) {
                    ended = true;
                    break;
                }
                if (!kind.equals("packet")) continue;
                var msg = event.getAsJsonObject("packet");
                var who = str(event, "player", "");
                if (msg.has("game_info")) {
                    var snap = msg.getAsJsonObject("game_info");
                    int idx = num(snap, "view_player_index", -1);
                    var rows = snap.getAsJsonArray("players_info");
                    int privateRows = 0;
                    for (int i = 0; i < 4; i++)
                        if (rows.get(i).getAsJsonObject().has("hand_tiles")) {
                            assertEquals(idx, i);
                            privateRows++;
                        }
                    assertEquals(1, privateRows);
                    if (who.equals(observer.toString())) {
                        sawObserver = true;
                        assertEquals(view, idx);
                        continue;
                    }
                    view = idx;
                    hands.clear();
                    hands.addAll(
                            ints(rows.get(view).getAsJsonObject().getAsJsonArray("hand_tiles")));
                    missing = num(rows.get(view).getAsJsonObject(), "dingque_suit", 0);
                    rounds.add(num(snap, "current_round", 0));
                    if (!watched) {
                        host.watch(observer, human);
                        watched = true;
                    }
                }
                var action = msg.getAsJsonObject("do_action_info");
                if (action != null && action.has("deal_tile"))
                    assertEquals(view, num(action, "action_player", -1));
                if (!who.equals(human.toString())) continue;
                if (action != null) {
                    int actor = num(action, "action_player", -1);
                    if (action.has("cut_tile") && action.has("cut_tile_index")) cuts.add(actor);
                    if (actor == view) {
                        if (action.has("deal_tile")) hands.add(action.get("deal_tile").getAsInt());
                        if (action.has("cut_tile_index"))
                            hands.remove(action.get("cut_tile_index").getAsInt());
                        if (action.has("buhua_tile"))
                            hands.remove(Integer.valueOf(action.get("buhua_tile").getAsInt()));
                    }
                }
                var ask =
                        msg.has("ask_hand_action_info")
                                ? msg.getAsJsonObject("ask_hand_action_info")
                                : msg.getAsJsonObject("ask_other_action_info");
                if (ask == null
                        || num(ask, "player_index", -1) != view
                        || LocalMatch.choices(ask).isEmpty()) continue;
                var options = LocalMatch.choices(ask);
                String prefix =
                        "gamestate/"
                                + (preset.equals("tenhou") || preset.equals("majsoul")
                                        ? "riichi"
                                        : "GB")
                                + "/";
                var reply =
                        obj(
                                "gamestate_id",
                                msg.get("gamestate_id"),
                                "action_tick",
                                ask.get("action_tick"),
                                "type",
                                prefix + "send_action");
                if (options.contains("xueliu_exchange_three")) {
                    for (int s = 1; s <= 3; s++) {
                        int suit = s;
                        var tiles = hands.stream().filter(t -> t / 10 == suit).limit(3).toList();
                        if (tiles.size() == 3) {
                            reply.add("selectedTiles", obj("v", tiles).get("v"));
                            break;
                        }
                    }
                    reply.addProperty("action", "xueliu_exchange_three");
                } else if (options.contains("dingque")) {
                    missing = 1;
                    reply.addProperty("action", "dingque");
                    reply.addProperty("targetTile", missing);
                } else if (options.contains("buhua")) {
                    reply.addProperty("action", "buhua");
                    reply.addProperty(
                            "targetTile",
                            hands.stream()
                                    .filter(t -> t >= 51 && t <= 58)
                                    .findFirst()
                                    .orElseThrow());
                } else if (options.contains("cut")) {
                    int index = hands.size() - 1;
                    if (missing > 0) {
                        for (int i = 0; i < hands.size(); i++)
                            if (hands.get(i) / 10 == missing) {
                                index = i;
                                break;
                            }
                    }
                    reply.addProperty("type", prefix + "cut_tile");
                    reply.addProperty("TileId", hands.get(index));
                    reply.addProperty("cutIndex", index);
                } else reply.addProperty("action", options.contains("pass") ? "pass" : "ready");
                host.action(human, reply);
            }
        }
        assertTrue(ended);
        assertTrue(sawObserver);
        assertEquals(4, cuts.size());
        assertTrue(rounds.contains(4));
    }

    @Test
    void seededOpeningUsesThePlatformWallAndPairedTail() {
        var seed = java.math.BigInteger.valueOf(20261202);
        var wall =
                new LocalWall(
                        "guobiao", true, false, new TableRandom(TableRandom.derive(seed, "1")));
        var start = new ArrayList<Integer>();
        for (int i = 0; i < 13; i++) start.add(wall.draw(false));
        assertEquals(List.of(12, 25, 32, 24, 56, 46, 21, 31, 38, 14, 13, 15, 11), start);
        var tail = new ArrayList<>(wall.tiles);
        int n = tail.size();
        assertEquals(tail.get(n - 2), wall.draw(true));
        assertEquals(tail.getLast(), wall.draw(true));
    }
}
