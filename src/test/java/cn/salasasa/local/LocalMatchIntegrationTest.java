package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;
import cn.salasasa.platform.RuleCatalog;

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
                "mcrpl",
                "riichi_sanma",
                "sanma_tenhou",
                "majsoul",
                "mleague",
                "tenhou",
                "qingque",
                "sichuan",
                "sichuan_doubles",
                "sichuan_xueliu_exchange",
                "sichuan_exchange",
                "classical",
                "zhongyong",
                "hongzhong",
                "shanghai",
                "beijing",
                "nanchang",
                "nanchang_standard",
                "wuhan"
            })
    void mixedSeatsFinishWithoutExternalServices(String preset) throws Exception {
        var inbox = new LinkedBlockingQueue<JsonObject>();
        var players = new LinkedHashMap<UUID, String>();
        int seatCount = RuleCatalog.seatCountForPreset(preset);
        for (int i = 0; i < seatCount; i++) players.put(UUID.randomUUID(), "MC" + i);
        var ids = new ArrayList<>(players.keySet());
        var human = ids.getFirst();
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
        boolean ended = false, sawWorldView = false, sawNuki = false, sawTeamSettlement = false;
        Set<Integer> cuts = new HashSet<>();
        Set<Integer> rounds = new HashSet<>();
        try (var host = LocalRulesHost.open(inbox::add)) {
            var bots = new LinkedHashMap<UUID, Integer>();
            for (int i = 1; i < seatCount; i++) bots.put(ids.get(i), new int[]{0, 2, 3}[i - 1]);
            host.start(preset, players, bots, config);
            for (int n = 0; n < 40000 && !ended; n++) {
                var event = inbox.poll(16, TimeUnit.SECONDS);
                assertNotNull(event, "No response from table: " + preset + " rounds=" + rounds);
                String kind = str(event, "event", "");
                assertFalse(kind.equals("failed") || kind.equals("rejected"), event::toString);
                if (kind.equals("ended")) {
                    ended = true;
                    break;
                }
                if (kind.equals("worldView")) sawWorldView = true;
                if (!kind.equals("packet")) continue;
                var msg = event.getAsJsonObject("packet");
                var who = str(event, "player", "");
                assertEquals(human.toString(), who, "Only the seated human should receive private packets");
                if (msg.has("game_info")) {
                    var snap = msg.getAsJsonObject("game_info");
                    int idx = num(snap, "view_player_index", -1);
                    var rows = snap.getAsJsonArray("players_info");
                    int privateRows = 0;
                    assertEquals(seatCount, rows.size());
                    if (preset.equals("sichuan_doubles"))
                        assertEquals("[0,1,0,1]", snap.getAsJsonObject("sichuan_teams").get("team_by_player_index").toString());
                    if (seatCount == 3) {
                        assertEquals("riichi/sanma", str(snap, "sub_rule", ""));
                        assertTrue(num(snap, "tile_count", 0) <= 55);
                    }
                    for (int i = 0; i < seatCount; i++)
                        if (rows.get(i).getAsJsonObject().has("hand_tiles")) {
                            assertEquals(idx, i);
                            privateRows++;
                        }
                    assertEquals(1, privateRows);
                    view = idx;
                    hands.clear();
                    hands.addAll(
                            ints(rows.get(view).getAsJsonObject().getAsJsonArray("hand_tiles")));
                    missing = num(rows.get(view).getAsJsonObject(), "dingque_suit", 0);
                    rounds.add(num(snap, "current_round", 0));
                }
                var action = msg.getAsJsonObject("do_action_info");
                var settlement = msg.getAsJsonObject("show_result_info");
                if (settlement != null && settlement.has("sichuan_settlement")) {
                    var board = settlement.getAsJsonObject("sichuan_settlement");
                    var totals = board.getAsJsonObject("changes");
                    for (int i = 0; i < seatCount; i++) {
                        String key = Integer.toString(i);
                        int sum = board.getAsJsonArray("events").asList().stream().mapToInt(row ->
                                num(row.getAsJsonObject().getAsJsonObject("changes"), key, 0)).sum();
                        assertEquals(num(totals, key, 0), sum);
                    }
                    sawTeamSettlement = true;
                }
                if (action != null && action.has("deal_tile"))
                    assertEquals(view, num(action, "action_player", -1));
                if (!who.equals(human.toString())) continue;
                if (action != null) {
                    int actor = num(action, "action_player", -1);
                    if (seatCount == 3 && action.has("action_list")) {
                        for (var move : action.getAsJsonArray("action_list"))
                            if (move.getAsString().equals("nuki") && !flag(action, "is_claim", false)) sawNuki = true;
                    }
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
                String channel = RuleCatalog.requirePreset(preset).channel();
                String prefix = "gamestate/" + RuleCatalog.actionChannel(channel) + "/";
                if (seatCount == 3) assertTrue(options.stream().noneMatch(option -> option.startsWith("chi_")));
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
                                    .filter(t -> preset.equals("shanghai") ? ShanghaiScoring.flower(t) : t >= 51 && t <= 58)
                                    .findFirst()
                                    .orElseThrow());
                } else if (options.contains("nuki")) {
                    reply.addProperty("action", "nuki");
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
                } else if (options.contains("pass")) reply.addProperty("action", "pass");
                else if (options.contains("nc_draw")) reply.addProperty("action", "nc_draw");
                else if (options.stream().anyMatch(a -> a.startsWith("hu_")))
                    reply.addProperty("action", options.stream().filter(a -> a.startsWith("hu_")).findFirst().orElseThrow());
                else reply.addProperty("action", "ready");
                host.action(human, reply);
            }
        }
        assertTrue(ended);
        assertTrue(sawWorldView);
        assertEquals(seatCount, cuts.size());
        assertTrue(rounds.contains(seatCount));
        if (seatCount == 3) assertTrue(sawNuki, "the seeded game must exercise north extraction");
        if (preset.equals("sichuan_doubles")) assertTrue(sawTeamSettlement);
    }

    @Test
    void hongqueMixedSeatsFinishUsingOnlyTheLocalProtocol() throws Exception {
        var inbox = new LinkedBlockingQueue<JsonObject>();
        var players = new LinkedHashMap<UUID, String>();
        for (int i = 0; i < 4; i++) players.put(new UUID(0, i + 1), "MC" + i);
        var ids = new ArrayList<>(players.keySet());
        var human = ids.getFirst();
        int latestRound = 0, totalDraws = 0;
        var hand = new ArrayList<String>();
        boolean ended = false, scored = false;
        try (var host = LocalRulesHost.open(inbox::add)) {
            host.start("hongque", players, Map.of(ids.get(1), 0, ids.get(2), 2, ids.get(3), 3),
                    obj("gameround", 1, "roundTimerValue", 0, "stepTimerValue", 0, "bot_speed", "instant",
                            "random_seed", "%064x".formatted(20261206)));
            while (!ended) {
                var event = inbox.poll(16, TimeUnit.SECONDS);
                assertNotNull(event, "Hongque round " + latestRound);
                String kind = str(event, "event", "");
                assertFalse(kind.equals("failed") || kind.equals("rejected"), event::toString);
                if (kind.equals("ended")) break;
                if (!kind.equals("packet")) continue;
                var msg = event.getAsJsonObject("packet");
                String id = str(msg, "gamestate_id", "");
                if (msg.has("game_end_info")) {
                    assertEquals(4, msg.getAsJsonObject("game_end_info").getAsJsonObject("player_final_data").size());
                    ended = true;
                }
                var state = cn.salasasa.platform.HongqueWire.object(msg, "hongque_state");
                if (state == null) continue;
                if (state.has("players")) {
                    latestRound = num(state, "round", 0);
                    assertEquals(4, state.getAsJsonArray("players").size());
                    hand.clear();
                    state.getAsJsonArray("hand").forEach(tile -> hand.add(tile.getAsString()));
                    assertTrue(hand.size() == 11 || hand.size() == 12);
                }
                for (var raw : state.getAsJsonArray("events")) {
                    var motion = raw.getAsJsonObject();
                    if (str(motion, "type", "").equals("draw")) {
                        totalDraws++;
                        String tile = str(motion, "tile", "");
                        if (num(motion, "player", -1) == 0) hand.add(tile);
                        else assertEquals("AX0", tile);
                    }
                }
                int tick = num(state, "action_tick", 0);
                var ending = cn.salasasa.platform.HongqueWire.object(state, "round_result");
                var actions = new ArrayList<String>();
                state.getAsJsonArray("legal_actions").forEach(action -> actions.add(action.getAsString()));
                if (ending != null) {
                    scored |= !ending.getAsJsonArray("winners").isEmpty();
                    if (actions.contains("ready"))
                        host.action(human, cn.salasasa.platform.HongqueWire.action(id, tick, "ready", null, null, null));
                } else if (actions.contains("pass")) {
                    host.action(human, cn.salasasa.platform.HongqueWire.action(id, tick, "pass", null, null, null));
                } else if (actions.contains("discard")) {
                    host.action(human, cn.salasasa.platform.HongqueWire.action(id, tick,
                            "discard", hand.removeLast(), null, null));
                }
            }
        }
        assertTrue(ended);
        assertTrue(scored);
        assertTrue(totalDraws > 10);
        assertEquals(4, latestRound);
    }

    @Test
    void sanmaWallKeepsOnlyTerminalManzuAndTwoRedFives() {
        var wall = new LocalWall("riichi", 3, false, true, new TableRandom(java.math.BigInteger.ONE));
        assertEquals(108, wall.tiles.size());
        assertEquals(94, wall.remaining());
        assertEquals(4, Collections.frequency(wall.tiles, 11));
        assertEquals(4, Collections.frequency(wall.tiles, 19));
        assertTrue(wall.tiles.stream().noneMatch(tile -> tile >= 12 && tile <= 18 || tile == 105));
        assertEquals(1, Collections.frequency(wall.tiles, 205));
        assertEquals(1, Collections.frequency(wall.tiles, 305));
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
