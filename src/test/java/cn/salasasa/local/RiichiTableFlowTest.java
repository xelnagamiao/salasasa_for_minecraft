package cn.salasasa.local;

import cn.salasasa.platform.RuleCatalog;
import static cn.salasasa.local.Wire.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;

class RiichiTableFlowTest {
    private final ScheduledThreadPoolExecutor loop = new ScheduledThreadPoolExecutor(1);
    private final List<JsonObject> packets = new ArrayList<>();

    @AfterEach
    void close() {
        loop.shutdownNow();
    }

    private LocalMatch table(String preset, JsonObject options) {
        Map<UUID, String> people = new LinkedHashMap<>();
        for (int i = 0; i < RuleCatalog.seatCountForPreset(preset); i++)
            people.put(new UUID(0, i + 1), "player" + i);
        options.addProperty("random_seed", "5c".repeat(32));
        LocalMatch g = new LocalMatch(loop, packets::add, preset, people, Map.of(), options);
        g.start();
        g.clearWindow();
        for (TablePlayer p : g.seats) {
            p.hand.clear();
            p.drawn = false;
        }
        packets.clear();
        return g;
    }

    private static void hand(TablePlayer p, int... tiles) {
        p.hand.clear();
        for (int x : tiles) p.hand.add(x);
    }

    private static void waiting(TablePlayer p) {
        hand(p, 12, 13, 14, 22, 23, 24, 33, 34, 35, 36, 37, 28, 28);
    }

    private static void action(LocalMatch g, TablePlayer p, String a) {
        g.action(
                p.id,
                obj(
                        "type",
                        "gamestate/riichi/send_action",
                        "action",
                        a,
                        "action_tick",
                        g.tick,
                        "gamestate_id",
                        g.id));
    }

    private static void ready(LocalMatch g) {
        for (TablePlayer p : List.copyOf(g.seats)) action(g, p, "ready");
    }

    private List<JsonObject> results(LocalMatch g) {
        return g.settlements.stream().map(j -> j.getAsJsonObject("show_result_info")).toList();
    }

    @Test
    void actualRonWindowsStageMultipleWinsAndOnlyFirstCollectsDepositsAndHonba() {
        LocalMatch g = table("majsoul", new JsonObject());
        var first = g.seats.get(1);
        var second = g.seats.get(2);
        waiting(first);
        waiting(second);
        g.wall.dora.set(0, 44);
        g.sticks = 2;
        g.honba = 1;
        g.source = g.turn = 0;
        g.lastTile = 38;
        g.claimWindow(false);
        assertEquals(2, g.asks.size());
        action(g, second, "hu_second");
        action(g, first, "hu_first");
        assertEquals(LocalMatch.Phase.READY, g.phase);
        assertEquals(1, results(g).size());
        var r = results(g).getFirst();
        assertEquals(2, num(r, "riichi_sticks_collected", -1));
        assertEquals(2, r.getAsJsonObject("simultaneous_hu_hands").size());
        assertEquals(29300, first.score);
        assertEquals(25000, second.score);
        int firstTick = g.tick;
        ready(g);
        assertEquals(2, results(g).size());
        assertEquals(LocalMatch.Phase.READY, g.phase);
        assertEquals(0, num(results(g).getLast(), "riichi_sticks_collected", -1));
        assertEquals(27000, second.score);
        assertEquals(20700, g.seats.get(0).score);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        g.action(
                                first.id,
                                obj(
                                        "type",
                                        "gamestate/riichi/send_action",
                                        "action",
                                        "ready",
                                        "gamestate_id",
                                        g.id,
                                        "action_tick",
                                        firstTick)));
        ready(g);
        assertEquals(2, g.round);
    }

    @Test
    void closingTheMatchAppliesEveryConfirmedRonAndDoesNotReplayAnyPayment() {
        for (boolean disconnect : List.of(false,true)) {
            var g=table("majsoul",new JsonObject());
            var first=g.seats.get(1);var second=g.seats.get(2);
            waiting(first);waiting(second);
            g.wall.dora.set(0,44);g.sticks=2;g.honba=1;
            g.source=g.turn=0;g.lastTile=38;g.claimWindow(false);
            action(g,second,"hu_second");action(g,first,"hu_first");
            int oldTick=g.tick;
            assertEquals(List.of(1),g.roundWinners);
            if(disconnect)for(var seat:g.seats)g.connection(seat.id,false);
            else g.end();
            assertEquals(LocalMatch.Phase.FINISHED,g.phase);
            assertEquals(List.of(1,2),g.roundWinners);
            assertEquals(List.of(20700,29300,27000,25000),g.seats.stream().map(p->p.score).toList());
            assertTrue(g.asks.isEmpty());
            assertThrows(IllegalArgumentException.class,()->g.action(second.id,
                    obj("type","gamestate/riichi/send_action","action","ready","action_tick",oldTick,"gamestate_id",g.id)));
            g.end();g.connection(first.id,true);
            assertEquals(2,results(g).size());
            assertEquals(27000,second.score);
        }
    }

    @Test
    void allThreeRonAbortUsesTenhouAndKeepsDeposits() {
        LocalMatch g = table("tenhou", new JsonObject());
        for (int i = 1; i < 4; i++) waiting(g.seats.get(i));
        g.sticks = 3;
        g.source = g.turn = 0;
        g.lastTile = 38;
        g.claimWindow(false);
        action(g, g.seats.get(1), "hu_first");
        action(g, g.seats.get(3), "hu_third");
        action(g, g.seats.get(2), "hu_second");
        assertEquals("three_ron_abort", str(results(g).getFirst(), "hu_class", ""));
        assertEquals(3, g.sticks);
        assertEquals(25000, g.seats.get(0).score);
    }

    @Test
    void tenpaiReportIsPrivateUntilDrawAndRiichiCannotHideWinnerHand() {
        LocalMatch g = table("majsoul", new JsonObject());
        waiting(g.seats.get(0));
        waiting(g.seats.get(1));
        for (int i = 0; i < 2; i++)
            g.action(
                    g.seats.get(i).id,
                    obj(
                            "type",
                            "gamestate/riichi/set_ryuukyoku_tenpai",
                            "gamestate_id",
                            g.id,
                            "tenpai",
                            false));
        g.seats.get(0).riichi = true;
        g.drawEnd("liuju");
        var result = results(g).getFirst();
        assertTrue(result.getAsJsonObject("tenpai_hands").has("0"));
        assertFalse(result.getAsJsonObject("tenpai_hands").has("1"));
        assertTrue(result.getAsJsonObject("tenpai_tiles").has("0"));
        assertEquals(28000, g.seats.get(0).score);
        assertEquals(24000, g.seats.get(1).score);
    }

    @Test
    void furitenPrivateAndCallerDiscardWithoutDrawDoesNotClearIt() {
        LocalMatch g = table("tenhou", new JsonObject());
        var caller = g.seats.get(1);
        waiting(caller);
        caller.temporaryFuriten = true;
        g.riichiFlow.publicTags(-1);
        for (var event : packets) {
            if (!event.has("packet")) continue;
            var packet = event.getAsJsonObject("packet");
            if (!packet.has("refresh_player_tag_list_info")) continue;
            String tags =
                    packet.getAsJsonObject("refresh_player_tag_list_info")
                            .getAsJsonObject("player_to_tag_list")
                            .get("1")
                            .toString();
            assertEquals(
                    event.get("player").getAsString().equals(caller.id.toString()),
                    tags.contains("furiten"));
        }
        g.turn = 1;
        g.discard(caller, 0, 0, false);
        assertTrue(caller.temporaryFuriten);
        caller.drawn = true;
        g.turn = 1;
        g.discard(caller, 0, 0, false);
        assertFalse(caller.temporaryFuriten);
    }

    @Test
    void sanmaRobbedNorthNeverConsumesATileOrReplacementAndGrantsNoChankan() {
        var g = table("riichi_sanma", obj("detailed_config", obj("nuki_ron", "kokushi")));
        var declarer = g.seats.getFirst();
        var winner = g.seats.get(1);
        hand(declarer, 11, 11, 19, 21, 22, 23, 24, 25, 26, 27, 28, 29, 31, 44);
        hand(winner, 11, 19, 21, 29, 31, 39, 41, 42, 43, 45, 46, 47, 47);
        declarer.drawn = true;
        g.turn = 0;
        g.handWindow();
        int remaining = g.wall.remaining();
        action(g, declarer, "nuki");
        assertEquals(LocalMatch.Phase.CLAIM, g.phase);
        assertTrue(LocalMatch.choices(g.asks.get(winner)).contains("hu_first"));
        assertEquals(List.of(), declarer.flowers);
        assertEquals(14, declarer.hand.size());
        action(g, winner, "hu_first");
        assertEquals(remaining, g.wall.remaining());
        assertEquals(0, g.wall.replacements());
        var result = results(g).getFirst();
        assertEquals(3, result.getAsJsonObject("score_changes").size());
        assertTrue(result.getAsJsonArray("hu_fan").toString().contains("国士"));
        assertFalse(result.getAsJsonArray("hu_fan").toString().contains("枪杠"));
    }

    @Test
    void sanmaNorthCannotBeRobbedWhenDisabledAndKeepsTheBaseIndicator() {
        var g = table("sanma_tenhou", obj("detailed_config", obj("nuki_ron", "none", "nuki_rinshan", false)));
        var declarer = g.seats.getFirst();
        hand(declarer, 11, 11, 19, 21, 22, 23, 24, 25, 26, 27, 28, 29, 31, 44);
        hand(g.seats.get(1), 11, 19, 21, 29, 31, 39, 41, 42, 43, 45, 46, 47, 47);
        declarer.drawn = true;
        g.turn = 0;
        g.handWindow();
        int remaining = g.wall.remaining();
        var indicators = List.copyOf(g.wall.indicators(false));
        action(g, declarer, "nuki");
        assertEquals(LocalMatch.Phase.HAND, g.phase);
        assertEquals(List.of(44), declarer.flowers);
        assertEquals(14, declarer.hand.size());
        assertEquals(remaining - 1, g.wall.remaining());
        assertEquals(1, g.wall.replacements());
        assertEquals(indicators, g.wall.indicators(false));
        assertTrue(g.called);
        assertFalse(g.replacement);
    }

    @Test
    void robbingConcealedKanOnlyOffersKokushiAndKeepsDeclaredKanUnconsumed() {
        LocalMatch g = table("majsoul", new JsonObject());
        var declarer = g.seats.get(0);
        hand(declarer, 11, 11, 11, 41, 42, 43, 44, 45, 46, 47, 21, 22, 23, 11);
        declarer.drawn = true;
        hand(g.seats.get(1), 19, 21, 29, 31, 39, 41, 42, 43, 44, 45, 46, 47, 47);
        g.turn = 0;
        g.handWindow();
        g.action(
                declarer.id,
                obj(
                        "type",
                        "gamestate/riichi/send_action",
                        "action",
                        "angang",
                        "targetTile",
                        11,
                        "action_tick",
                        g.tick,
                        "gamestate_id",
                        g.id));
        assertEquals(LocalMatch.Phase.CLAIM, g.phase);
        assertEquals(4, declarer.count(11));
        assertTrue(declarer.melds.isEmpty());
        action(g, g.seats.get(1), "hu_first");
        assertTrue(results(g).getFirst().getAsJsonArray("hu_fan").toString().contains("国士"));
        assertFalse(results(g).getFirst().getAsJsonArray("hu_fan").toString().contains("枪杠"));
        assertEquals(0, g.kongs);
    }

    @Test
    void chomboRequiresOptInRefundsAcceptedDeclarationsAndRepeatsTheHand() {
        LocalMatch g =
                table(
                        "tenhou",
                        obj("open_cuohe", true, "detailed_config", obj("open_tanyao", false)));
        var offender = g.seats.get(1);
        hand(offender, 22, 23, 24, 33, 34, 35, 36, 37, 28, 28);
        offender.melds.add(new ArrayList<>(List.of(1, 14, 0, 12, 0, 13)));
        g.seats.get(2).riichi = true;
        g.seats.get(2).score -= 1000;
        g.sticks = 1;
        g.turn = g.source = 0;
        g.lastTile = 38;
        g.claimWindow(false);
        action(g, offender, "hu_first");
        assertEquals("cuohe", str(results(g).getFirst(), "hu_class", ""));
        assertEquals(16000, offender.score);
        assertEquals(28000, g.seats.get(2).score);
        assertEquals(0, g.sticks);
        ready(g);
        assertEquals(1, g.round);
        assertEquals(0, g.honba);
    }

    @Test
    void regularTableHonorsDisabledTobiAndRejectsKuikaeDeadEnds() {
        LocalMatch g = table("tenhou", obj("open_tobi", false));
        var dealer = g.seats.get(0);
        waiting(dealer);
        dealer.hand.add(38);
        dealer.drawn = true;
        dealer.score = 800;
        g.turn = 0;
        g.handWindow();
        assertTrue(LocalMatch.choices(g.asks.get(dealer)).contains("riichi_cut"));
        assertFalse(
                RiichiTableFlow.canDiscardAfterCall(
                        List.of(13, 14, 105, 12), List.of(13, 14), "chi_left", 15));
        assertTrue(
                RiichiTableFlow.canDiscardAfterCall(
                        List.of(13, 14, 105, 11), List.of(13, 14), "chi_left", 15));
    }
}
