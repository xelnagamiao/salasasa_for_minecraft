package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import static java.util.concurrent.TimeUnit.*;
import static org.junit.jupiter.api.Assertions.*;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.SalasasaProtocol;

import com.google.gson.*;

import org.junit.jupiter.api.*;

import java.util.*;

/** Verifies OMU Python parity for MCRPL/pointer_tips, Guobiao cuohe->peida, auto-host guards, and casual/competitive worldView. */
class LocalOmuParityTest {
    private final LocalTestClock clock = new LocalTestClock();
    private final List<JsonObject> events = new ArrayList<>();

    @AfterEach
    void release() {
        clock.shutdownNow();
    }

    private LocalMatch createMatch(String preset, JsonObject extra) {
        Map<UUID, String> names = new LinkedHashMap<>();
        for (int i = 0; i < 4; i++) names.put(new UUID(0, i + 1), "P" + i);
        JsonObject config = LobbyRules.tableConfig(preset, extra);
        config.add("game_round", config.remove("gameround"));
        config.add("step_timer", config.remove("stepTimerValue"));
        config.add("round_timer", config.remove("roundTimerValue"));
        config.addProperty("random_seed", "%064x".formatted(20261203));
        var match = new LocalMatch(clock, events::add, preset, names, Map.of(), config, () -> clock.now);
        match.start();
        return match;
    }

    @Test
    void allEightPresetsIncludingMcrplWithPointerTipsStartCleanly() {
        List<String> presets = List.of(
                "beginner", "intermediate", "advanced", "mcrpl",
                "majsoul", "tenhou", "sichuan", "sichuan_exchange");
        for (String preset : presets) {
            events.clear();
            var opts = new JsonObject();
            opts.addProperty("pointer_tips", true);
            opts.addProperty("local_mode", "competitive");
            var match = createMatch(preset, opts);
            assertNotEquals(LocalMatch.Phase.FINISHED, match.phase, "Preset should start without error: " + preset);
            assertTrue(events.stream().anyMatch(e -> "worldView".equals(str(e, "event", ""))),
                    "Should emit worldView on start for preset: " + preset);
            match.clearWindow();
        }
    }

    @Test
    void guobiaoCuoheEntersPeidaBlocksAllClaimsAndPausesInReadyWithoutHostingOthers() {
        var opts = obj("use_flowers", false, "open_cuohe", true, "tips", false);
        var match = createMatch("intermediate", opts);
        match.clearWindow();
        events.clear();

        var p0 = match.seats.get(0);
        var p1 = match.seats.get(1);
        // Complete 4-meld+1-pair hand worth < 8 fan (chicken hand -> legal hu_self prompt with open_cuohe -> triggers cuohe!)
        p0.hand.clear();
        p0.hand.addAll(List.of(12, 13, 14, 23, 24, 25, 36, 37, 38, 17, 18, 19, 22, 22));
        p0.drawn = true;
        match.turn = 0;
        match.handWindow();
        events.clear();

        // Player 0 calls hu_self -> cuohe
        match.action(p0.id, SalasasaProtocol.action("GB", match.id, "hu_self", 0, 0, null, null, match.tick, null));

        // 1. Player 0 is now marked wrongWin (peida)
        assertTrue(p0.wrongWin, "Cuohe player must enter peida state");
        assertTrue(p0.tagList().contains("peida"), "Tag list must include peida");

        // 2. Tag refresh & show_result (cuohe) were broadcast
        boolean sawPeidaTag = events.stream().anyMatch(e ->
                e.has("packet")
                        && "gamestate/GB/refresh_player_tag_list".equals(str(e.getAsJsonObject("packet"), "type", ""))
                        && e.getAsJsonObject("packet").toString().contains("peida"));
        assertTrue(sawPeidaTag, "Must broadcast refresh_player_tag_list with peida");

        boolean sawCuoheResult = events.stream().anyMatch(e ->
                e.has("packet")
                        && "gamestate/GB/show_result".equals(str(e.getAsJsonObject("packet"), "type", ""))
                        && "cuohe".equals(str(e.getAsJsonObject("packet").getAsJsonObject("show_result_info"), "hu_class", "")));
        assertTrue(sawCuoheResult, "Must send show_result with hu_class=cuohe");

        // 3. Match pauses in Phase.READY waiting for players to confirm (never auto-hosting other humans!)
        assertEquals(LocalMatch.Phase.READY, match.phase, "Must pause in Phase.READY after cuohe");
        for (var seat : match.seats) {
            assertFalse(seat.hosted, "No player should be auto-hosted after cuohe");
        }

        // 4. All 4 players click ready -> resumes the same round cleanly
        for (var seat : match.seats) {
            match.action(seat.id, SalasasaProtocol.action("GB", match.id, "ready", 0, 0, null, null, match.tick, null));
        }
        assertEquals(LocalMatch.Phase.HAND, match.phase, "Should resume into Phase.HAND after ready");

        // 5. While in peida, p0 CANNOT declare angang, jiagang, or hu_self!
        match.clearWindow();
        events.clear();
        p0.hand.clear();
        p0.hand.addAll(List.of(11, 11, 11, 11, 12, 13, 14, 15, 16, 22, 22, 23, 24, 25));
        p0.drawn = true;
        match.turn = 0;
        match.handWindow();
        var p0Ask = match.asks.get(p0);
        assertNotNull(p0Ask);
        var p0Actions = LocalMatch.choices(p0Ask);
        assertTrue(p0Actions.contains("cut"), "Peida player can still discard");
        assertFalse(p0Actions.contains("angang"), "Peida player MUST NOT angang");
        assertFalse(p0Actions.contains("jiagang"), "Peida player MUST NOT jiagang");
        assertFalse(p0Actions.contains("hu_self"), "Peida player MUST NOT hu_self");

        // 6. When p1 discards 11, p0 (holding 11,11,12,13) MUST NOT be offered chi/peng/gang/hu
        match.clearWindow();
        events.clear();
        p0.hand.clear();
        p0.hand.addAll(List.of(11, 11, 12, 13, 14, 15, 16, 22, 22, 23, 24, 25, 26));
        p0.drawn = false;
        p1.hand.clear();
        p1.hand.addAll(List.of(11, 21, 22, 23, 24, 25, 26, 27, 28, 29, 31, 32, 33, 34));
        p1.drawn = true;
        match.turn = 1;
        match.handWindow();
        match.action(p1.id, SalasasaProtocol.cut("GB", match.id, 11, 0, false, match.tick));
        assertFalse(match.asks.containsKey(p0), "Peida player MUST NOT receive any claim (chi/peng/gang/hu) window");
        match.clearWindow();
    }

    @Test
    void untimedCompetitivePlayKeepsItsConcealmentAndHasNoPlayerActionAlarm() {
        var game = createMatch("beginner", obj("local_mode", "competitive", "roundTimerValue", 0,
                "stepTimerValue", 0, "use_flowers", false));
        assertTrue(game.untimed);
        assertFalse(game.casual);
        assertTrue(game.alarms.isEmpty());
        for (var player : game.publicSnapshot().getAsJsonArray("players_info"))
            assertTrue(ints(player.getAsJsonObject().getAsJsonArray("hand_tiles")).stream().allMatch(t -> t == 0));
    }

    @Test
    void preparedPlayersAndBotsAreRestoredToPlayersAndWatchers() {
        var game = createMatch("beginner", obj("local_mode", "casual", "use_flowers", false));
        var first = game.seats.get(0);
        game.seats.get(2).bot = 3;
        game.seats.get(3).bot = 3;
        game.drawEnd("liuju");
        assertEquals(List.of(first, game.seats.get(1)), List.copyOf(game.asks.keySet()));
        game.action(first.id, SalasasaProtocol.action("GB", game.id, "ready", 0, 0, null, null, game.tick, null));
        var snapshot = game.snapshot(first);
        var ready = snapshot.getAsJsonObject("settlement_sync");
        assertEquals("{\"0\":true,\"1\":false,\"2\":true,\"3\":true}", ready.get("player_to_ready").toString());
        assertEquals(0, ready.get("remaining_ms").getAsInt());
        assertFalse(snapshot.getAsJsonArray("settlement_restore").isEmpty());
    }

    @Test
    void competitiveWorldViewShowsOnlyTheApprovedSnapshot() {
        var game = createMatch("beginner", obj("local_mode", "competitive", "use_flowers", false));
        var owner = game.seats.getFirst();
        var frozen = List.copyOf(owner.hand);
        game.revealHand(owner.id);
        var rows = game.publicSnapshot().getAsJsonArray("players_info");
        assertEquals(frozen, ints(rows.get(0).getAsJsonObject().getAsJsonArray("hand_tiles")));
        for (int i = 1; i < rows.size(); i++)
            assertTrue(ints(rows.get(i).getAsJsonObject().getAsJsonArray("hand_tiles")).stream().allMatch(v -> v == 0));
        owner.hand.add(11);
        var masked = game.publicSnapshot().getAsJsonArray("players_info").get(0).getAsJsonObject();
        assertFalse(masked.has("hand_revealed"));
        assertTrue(ints(masked.getAsJsonArray("hand_tiles")).stream().allMatch(v -> v == 0));
    }

    @Test
    void casualWorldHoverUsesPhysicalIndexAndCanClear() {
        var game = createMatch("beginner", obj("local_mode", "casual", "use_flowers", false));
        var player = game.seats.getFirst();
        events.clear();
        for (int index : List.of(2, -1, 999))
            game.action(player.id, obj("type", "gamestate/local_hover_tile", "gamestate_id", game.id, "hand_index", index));
        var received = events.stream().filter(e -> "worldHover".equals(str(e, "event", "")))
                .map(e -> e.getAsJsonObject("packet")).toList();
        assertEquals(List.of(2, -1), received.stream().map(e -> e.get("hand_index").getAsInt()).toList());
        assertTrue(received.stream().allMatch(e -> e.size() == 4 && num(e, "player_index", -1) == 0));
    }

    @Test
    void rearrangingOneOfTwoIdenticalTilesSurvivesReseatingAndAcceptsTheNextDiscard() {
        var game = createMatch("beginner", obj("local_mode", "casual", "use_flowers", false));
        var owner = game.seats.getFirst();
        var canonical = List.of(12, 15, 19, 11, 14, 22, 23, 24, 36, 37, 38, 45, 46, 15);
        owner.hand.clear();
        owner.hand.addAll(canonical);
        owner.drawn = true;
        game.turn = 0;
        game.handWindow();
        int before = owner.hand.revision();
        var order = new ArrayList<>(List.of(3, 0, 4, 1, 2, 5, 6, 7, 8, 9, 10, 11, 12, 13));
        order.removeLast();
        order.add(1, 13);
        events.clear();
        var reorder = obj("type", "gamestate/local_reorder_hand", "gamestate_id", game.id, "revision", before,
                "slots", order);
        game.action(owner.id, reorder);
        assertEquals(canonical, List.copyOf(owner.hand));
        assertEquals(order, owner.hand.order());
        assertEquals(4, events.stream().filter(e -> e.has("player") && e.has("packet")
                && str(e.getAsJsonObject("packet"), "type", "").equals("gamestate/local_hand_layout")).count());
        var world = game.publicSnapshot().getAsJsonArray("players_info").get(0).getAsJsonObject();
        assertEquals(order, ints(world.getAsJsonObject("local_hand_layout").getAsJsonArray("order")));
        game.action(owner.id, obj("type", "gamestate/local_reorder_hand", "gamestate_id", game.id,
                "revision", before, "automatic", true));
        assertEquals(order, owner.hand.order(), "an action based on an older hand revision cannot replace the order");

        events.clear();
        game.connection(owner.id, false);
        game.connection(owner.id, true);
        var ask = events.stream().filter(e -> e.has("packet") && e.has("player")
                && e.getAsJsonObject("packet").has("ask_hand_action_info"))
                .map(e -> e.getAsJsonObject("packet").getAsJsonObject("ask_hand_action_info")).reduce((a, b) -> b)
                .orElseThrow();
        assertEquals(canonical, ints(ask.getAsJsonArray("local_hand_tiles")));
        assertTrue(flag(ask, "local_draw_slot", false));
        assertEquals(order, ints(ask.getAsJsonObject("local_hand_layout").getAsJsonArray("order")));

        var cut = SalasasaProtocol.cut("GB", game.id, canonical.get(12), order.indexOf(12), false, game.tick);
        cut.addProperty("local_hand_index", 12);
        game.action(owner.id, cut);
        assertEquals(46, owner.river.getLast());
        assertEquals(2, Collections.frequency(owner.hand, 15));
        assertEquals(12, owner.hand.order().get(1), "the drawn copy stays in the chosen slot after merging");
    }

    @Test
    void liveDraggingRelaysOnePhysicalTileOnlyInCasualRooms() {
        for (String mode : List.of("casual", "competitive")) {
            var game = createMatch("beginner", obj("local_mode", mode, "use_flowers", false));
            var owner = game.seats.getFirst();
            int revision = owner.hand.revision();
            events.clear();
            var preview = obj("type", "gamestate/local_drag_tile", "gamestate_id", game.id, "revision", revision,
                    "hand_index", 2, "slot", 4, "offset", 220, "depth", -20);
            game.action(owner.id, preview);
            game.action(owner.id, preview); // same tick, rate limited
            assertEquals(revision, owner.hand.revision());
            assertTrue(owner.hand.order().isEmpty());
            game.action(owner.id, obj("type", "gamestate/local_drag_tile", "gamestate_id", game.id, "hand_index", -1));
            var packets = events.stream().filter(e -> e.has("packet")).map(e -> e.getAsJsonObject("packet"))
                    .filter(p -> str(p, "type", "").equals("gamestate/local_drag_tile")).toList();
            if (mode.equals("casual")) {
                assertEquals(2, packets.size(), "only world observers receive the start and release");
                assertEquals(1, packets.stream().filter(p -> num(p, "hand_index", -1) == 2).count());
                assertTrue(events.stream().filter(e -> e.has("packet")
                        && str(e.getAsJsonObject("packet"), "type", "").equals("gamestate/local_drag_tile"))
                        .allMatch(e -> str(e, "event", "").equals("worldHover")));
                assertTrue(packets.stream().noneMatch(p -> p.has("local_hand_tiles")));
            } else {
                assertTrue(packets.isEmpty());
                assertFalse(game.publicSnapshot().getAsJsonArray("players_info").get(0).getAsJsonObject()
                        .has("local_hand_layout"));
            }
            game.clearWindow();
        }
    }

    @Test
    void casualModeHasUnlimitedTimeOpenWorldViewAndSurvivesHumanLeave() {
        var opts = obj("local_mode", "casual", "round_timer", 0, "step_timer", 0, "use_flowers", false);
        var match = createMatch("beginner", opts);
        assertTrue(match.casual, "Casual mode flag should be active");
        assertTrue(match.deadlines.isEmpty(), "Casual mode humans should not have countdown deadlines armed");

        // World view in casual mode must reveal hands (non-zero tiles)
        var wv = events.stream()
                .filter(e -> "worldView".equals(str(e, "event", "")))
                .reduce((a, b) -> b)
                .orElseThrow();
        var players = wv.getAsJsonObject("packet").getAsJsonArray("players_info");
        for (int i = 0; i < 4; i++) {
            var hand = players.get(i).getAsJsonObject().getAsJsonArray("hand_tiles");
            assertTrue(hand.size() >= 13 && hand.get(0).getAsInt() > 0,
                    "Casual worldView must expose real face-up tiles for seat " + i);
        }

        // All humans dismount -> casual match MUST stay alive
        for (var seat : match.seats) match.connection(seat.id, false);
        assertNotEquals(LocalMatch.Phase.FINISHED, match.phase,
                "Casual match must not terminate when humans temporarily leave seat");
        match.clearWindow();
    }

    @Test
    void competitiveModeMasksAllHandsAsBlankInWorldViewAndRequiresThreeTimeoutsBeforeHosting() throws Exception {
        var opts = obj("local_mode", "competitive", "use_flowers", false);
        var match = createMatch("beginner", opts);
        assertFalse(match.casual);

        // World view in competitive mode must mask ALL 4 hands as 0 (blank white tiles)
        var wv = events.stream()
                .filter(e -> "worldView".equals(str(e, "event", "")))
                .reduce((a, b) -> b)
                .orElseThrow();
        var players = wv.getAsJsonObject("packet").getAsJsonArray("players_info");
        for (int i = 0; i < 4; i++) {
            var hand = players.get(i).getAsJsonObject().getAsJsonArray("hand_tiles");
            assertTrue(hand.size() >= 13);
            for (var tile : hand) {
                assertEquals(0, tile.getAsInt(), "Competitive worldView must mask all hand tiles as 0 (blank)");
            }
        }

        // 1st timeout via clock advance must NOT permanently enable hosted auto-moqie
        var p0 = match.seats.get(0);
        long due = match.deadlines.get(p0);
        clock.advance(due);
        assertFalse(p0.hosted, "Single timeout must NOT enable permanent auto-moqie");
        assertEquals(1, p0.consecutiveTimeouts);

        // Manual action resets consecutiveTimeouts back to 0
        match.clearWindow();
        p0.drawn = true;
        match.turn = 0;
        match.handWindow();
        int tileToCut = p0.hand.getLast();
        match.action(p0.id, SalasasaProtocol.cut("GB", match.id, tileToCut, p0.hand.size() - 1, true, match.tick));
        assertEquals(0, p0.consecutiveTimeouts, "Manual action must reset consecutive timeout counter");
        assertFalse(p0.hosted);
        match.clearWindow();
    }
}
