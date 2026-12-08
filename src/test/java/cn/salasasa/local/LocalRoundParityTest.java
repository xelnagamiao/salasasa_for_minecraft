package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.*;

import java.util.*;
import java.util.concurrent.*;

class LocalRoundParityTest {
    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
    private final List<JsonObject> events = new ArrayList<>();

    @AfterEach
    void release() {
        executor.shutdownNow();
    }

    LocalMatch table(String preset, JsonObject options) {
        Map<UUID, String> names = new LinkedHashMap<>();
        for (int i = 0; i < 4; i++) names.put(new UUID(0, i + 1), "P" + i);
        options.addProperty("random_seed", "%064x".formatted(20261202));
        options.addProperty("round_timer", 100);
        var match = new LocalMatch(executor, events::add, preset, names, Map.of(), options);
        match.start();
        match.clearWindow();
        events.clear();
        return match;
    }

    @Test
    void shanghaiSettlesTwoWinningSeatsInSeparateReadyWindows() {
        var game = table("shanghai", obj("gameround", 1));
        var winnerOne = game.seats.get(1);
        var winnerTwo = game.seats.get(2);
        for (var winner : List.of(winnerOne, winnerTwo)) {
            winner.hand.clear();
            winner.hand.addAll(List.of(11,12,13,21,22,23,31,32,33,17,18,19,44));
            winner.flowers.clear();
            winner.riichi = true;
        }
        game.turn = game.source = 3;
        game.called = true;
        game.win(List.of(winnerOne, winnerTwo), 44, 3);
        assertEquals(LocalMatch.Phase.READY, game.phase);
        assertEquals(1, game.settlements.size());
        var first = game.settlements.getFirst().getAsJsonObject("show_result_info");
        assertTrue(flag(first, "multi_ron", false));
        assertFalse(flag(first, "recycle_discard", true));
        assertEquals(1, num(first, "hepai_player_index", -1));
        assertEquals(0, winnerTwo.score);
        String firstResultId = game.resultId;

        for (var player : List.copyOf(game.asks.keySet())) {
            game.action(player.id, obj("type", "gamestate/GB/send_action", "action", "ready", "gamestate_id", game.id,
                    "action_tick", game.tick, "settlement_id", firstResultId));
        }

        assertEquals(LocalMatch.Phase.READY, game.phase);
        assertNotEquals(firstResultId, game.resultId);
        assertEquals(2, game.settlements.size());
        var second = game.settlements.getLast().getAsJsonObject("show_result_info");
        assertTrue(flag(second, "multi_ron", false));
        assertTrue(flag(second, "recycle_discard", false));
        assertEquals(2, num(second, "hepai_player_index", -1));
        assertTrue(winnerTwo.score > 0);
        assertEquals(3, game.firstNextDealer);
        assertEquals(1, winnerOne.history.size());
    }

    @Test
    void guobiaoRevealsOnlyConcealedKongsAtSettlement() {
        var game = table("beginner", obj("use_flowers", false));
        var observer = game.seats.getFirst();
        var owner = game.seats.get(1);
        var concealed = List.of(2, 26, 2, 26, 2, 26, 2, 26);
        owner.melds.add(concealed);
        owner.melds.add(List.of(0, 23, 0, 23, 0, 23, 1, 23));
        var liveOwner = game.snapshot(observer).getAsJsonObject("game_info")
                .getAsJsonArray("players_info").get(1).getAsJsonObject();
        assertEquals(List.of(2, 0, 2, 0, 2, 0, 2, 0),
                ints(liveOwner.getAsJsonArray("combination_mask").get(0).getAsJsonArray()));

        var penalty = obj("hu_class", "cuohe", "hepai_player_index", 0);
        game.result(penalty, null);
        assertFalse(penalty.has("revealed_angang_masks"));
        var draw = obj("hu_class", "liuju");
        game.result(draw, null);
        var drawMasks = draw.getAsJsonObject("revealed_angang_masks");
        assertEquals(Set.of("1"), drawMasks.keySet());
        assertEquals(1, drawMasks.getAsJsonArray("1").size());
        assertEquals(concealed, ints(drawMasks.getAsJsonArray("1").get(0).getAsJsonArray()));
        var win = obj("hu_class", "hu_self", "hepai_player_index", 0);
        game.result(win, null);
        assertEquals(drawMasks, win.get("revealed_angang_masks"));
    }

    @Test
    void sortedHandCutTracksChosenPhysicalCopyAndKeepsTheDrawSlotSeparate() {
        var game = table("beginner", obj("use_flowers", false));
        var p = game.seats.getFirst();
        p.hand.clear();
        p.hand.addAll(List.of(31, 13, 18, 13, 105, 15, 13));
        p.drawn = true;
        var sorted = obj("cutIndex", 0, "TileId", 13, "cutClass", false, "local_hand_index", 3);
        assertEquals(3, LocalMatch.discardIndex(p, 13, sorted, 0));
        sorted.remove("local_hand_index");
        assertEquals(3, LocalMatch.discardIndex(p, 13, sorted, 0));
        sorted.addProperty("cutClass", true);
        assertEquals(6, LocalMatch.discardIndex(p, 13, sorted, 0));
        assertEquals(4, LocalMatch.discardIndex(p, 105, obj("cutClass", false), 2));
        assertEquals(-1, LocalMatch.discardIndex(p, 16, obj("cutClass", false), 2));
        sorted.addProperty("local_hand_index", 3);
        assertEquals(-1, LocalMatch.discardIndex(p, 13, sorted, 0));
    }

    @Test
    void rejectedCutRestoresOnlyTheOwnersHandAndKeepsTheOriginalTurnClock() {
        var game = table("beginner", obj("use_flowers", false));
        var owner = game.seats.getFirst();
        owner.hand.clear();
        owner.hand.addAll(List.of(31, 13, 18, 13, 13));
        owner.drawn = true;
        game.turn = 0;
        game.handWindow();
        var originals = List.copyOf(owner.hand);
        for (var event : events) {
            var prompt = event.getAsJsonObject("packet").getAsJsonObject("ask_hand_action_info");
            if (prompt == null) continue;
            boolean privateSeat = str(event, "player", "").equals(owner.id.toString());
            assertEquals(privateSeat, prompt.has("local_hand_tiles"));
            assertEquals(privateSeat, prompt.has("local_draw_slot"));
        }
        events.clear();
        int revision = game.tick;
        var deadline = game.deadlines.get(owner);
        var cut = cn.salasasa.platform.SalasasaProtocol.cut("GB", game.id, 13, 0, false, revision);
        cut.addProperty("local_hand_index", 0); // Position zero is 31 in the actual hand.
        assertEquals("无效的弃牌", assertThrows(IllegalArgumentException.class,
                () -> game.action(owner.id, cut)).getMessage());
        assertEquals(1, events.size());
        var retry = events.getFirst();
        assertEquals(owner.id.toString(), str(retry, "player", ""));
        var prompt = retry.getAsJsonObject("packet").getAsJsonObject("ask_hand_action_info");
        assertEquals(originals, ints(prompt.getAsJsonArray("local_hand_tiles")));
        assertTrue(flag(prompt, "local_draw_slot", false));
        assertTrue(LocalMatch.choices(prompt).contains("cut"));
        assertEquals(revision, num(prompt, "action_tick", -1));
        assertEquals(deadline, game.deadlines.get(owner));

        cut.addProperty("local_hand_index", 3);
        game.action(owner.id, cut);
        assertEquals(List.of(31, 13, 18, 13), owner.hand);
        assertEquals(List.of(13), owner.oldRiver);
    }

    @Test
    void resyncRecoversOnlyTheRequestersSnapshotAndPendingWindowWithoutExtendingIt() {
        var game = table("beginner", obj("use_flowers", false));
        var owner = game.seats.getFirst();
        var neighbour = game.seats.get(1);
        var observer = new UUID(0, 50);
        game.turn = 0;
        game.handWindow();
        var alarm = game.alarms.get(owner);
        long deadline = game.deadlines.get(owner);
        var request = obj("type", "salasasa/resync_hand", "gamestate_id", game.id);
        assertThrows(IllegalArgumentException.class, () -> game.action(observer, request));
        events.clear();
        game.action(owner.id, request);
        assertEquals(2, events.size());
        for (var e : events) {
            assertEquals("packet", str(e, "event", ""));
            assertEquals(owner.id.toString(), str(e, "player", ""));
        }
        var snapshot = events.getFirst().getAsJsonObject("packet").getAsJsonObject("game_info");
        int seat = num(snapshot, "view_player_index", -1);
        var rows = snapshot.getAsJsonArray("players_info");
        for (int i = 0; i < 4; i++)
            assertEquals(i == seat, rows.get(i).getAsJsonObject().has("hand_tiles"));
        var ask = events.getLast().getAsJsonObject("packet").getAsJsonObject("ask_hand_action_info");
        assertEquals(owner.hand, ints(ask.getAsJsonArray("local_hand_tiles")));
        assertEquals(game.tick, num(ask, "action_tick", -1));
        assertTrue(LocalMatch.choices(ask).contains("cut"));
        assertTrue(ask.has("remaining_time_ms"));
        assertEquals(deadline, game.deadlines.get(owner));
        assertSame(alarm, game.alarms.get(owner));
        events.clear();
        game.action(owner.id, request);
        assertTrue(events.isEmpty());
        game.action(neighbour.id, request);
        assertEquals(1, events.size());
        assertEquals(neighbour.id.toString(), str(events.getFirst(), "player", ""));
        assertFalse(events.getFirst().getAsJsonObject("packet").has("ask_hand_action_info"));
    }

    @Test
    void resumeResendsOnlyUnansweredClaimsWithTheirPausedTimeAndOriginalTick() {
        var g = table("beginner", obj("use_flowers",false));
        var owner=g.seats.get(0);
        var answered=g.seats.get(1);
        g.window(LocalMatch.Phase.CLAIM);
        g.ask(owner,List.of("peng","pass"),obj("cut_tile",13));
        g.ask(answered,List.of("peng","pass"),obj("cut_tile",13));
        g.answered(answered,obj("action","pass"));
        long left=7_000L;
        g.deadlines.put(owner,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(left));
        g.action(owner.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"pause"));
        for(var p:g.seats)if(p!=owner)g.action(p.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"agree"));
        assertTrue(g.frozen());
        int revision=g.tick;
        events.clear();
        g.resumePlay();
        var restored=events.stream().filter(e->e.getAsJsonObject("packet").has("ask_other_action_info")).toList();
        assertEquals(1,restored.size());
        var event=restored.getFirst();
        assertEquals("packet",str(event,"event",""));
        assertEquals(owner.id.toString(),str(event,"player",""));
        var prompt=event.getAsJsonObject("packet").getAsJsonObject("ask_other_action_info");
        assertEquals(revision,num(prompt,"action_tick",-1));
        assertEquals(List.of("peng","pass"), LocalMatch.choices(prompt));
        int remaining=num(prompt,"remaining_time_ms",-1)+num(prompt,"step_remaining_ms",-1);
        assertTrue(remaining>left-1_000 && remaining<=left);
        assertFalse(g.asks.containsKey(answered));
        assertEquals(revision,g.tick);
    }

    @Test
    void pendingVoterDisconnectsShowTheSameQuorumThatResolvesEachVote() {
        var g=table("beginner",obj("use_flowers",false));
        var a=g.seats.get(0);var b=g.seats.get(1);var c=g.seats.get(2);var d=g.seats.get(3);
        g.action(a.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"pause"));
        g.action(b.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"agree"));
        g.connection(b.id,false); // A real agreement remains valid while away and on return.
        g.connection(b.id,true);
        g.connection(c.id,false);
        assertEquals("voting",g.votePhase);
        assertEquals(3,num(g.votePacket().getAsJsonObject("vote_info"),"agree",-1));
        events.clear();
        g.connection(c.id,true); // Rejoining while the fourth seat is pending revokes the default vote.
        assertEquals("voting",g.votePhase);
        var updates=events.stream().filter(e->e.getAsJsonObject("packet").has("vote_info")).toList();
        assertEquals(4,updates.size());
        var state=updates.getFirst().getAsJsonObject("packet").getAsJsonObject("vote_info");
        assertEquals(2,num(state,"agree",-1));
        for(var event:updates)assertEquals(state,event.getAsJsonObject("packet").getAsJsonObject("vote_info"));
        g.action(d.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"agree"));
        g.connection(c.id,false);
        assertEquals("paused",g.votePhase);
        g.connection(c.id,true);
        g.action(a.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"resume"));
        for(var p:List.of(b,c))g.action(p.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"agree"));
        g.connection(d.id,false);
        assertEquals("resume_countdown",g.votePhase);
        g.resumePlay();
        g.connection(d.id,true);
        g.action(a.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"end"));
        for(var p:List.of(b,c))g.action(p.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"agree"));
        g.connection(d.id,false);
        assertEquals("end_countdown",g.votePhase);
    }

    @Test
    void aRefusalSurvivesLeavingAndTheFinalDisconnectEndsTheMatchOnlyOnce() {
        var g=table("beginner",obj("use_flowers",false));
        var a=g.seats.get(0);var b=g.seats.get(1);
        g.action(a.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"pause"));
        g.action(b.id,cn.salasasa.platform.SalasasaProtocol.vote(g.id,"refuse"));
        g.connection(b.id,false);
        assertEquals("rejected",g.votePhase);
        var votes=g.votePacket().getAsJsonObject("vote_info").getAsJsonObject("votes");
        assertEquals("refuse",str(votes,"1",""));
        for(var p:g.seats)if(!p.disconnected)g.connection(p.id,false);
        assertEquals(LocalMatch.Phase.FINISHED,g.phase);
        assertEquals(1,events.stream().filter(e->str(e,"event","").equals("ended")).count());
        events.clear();
        g.connection(b.id,true);
        assertTrue(events.isEmpty());
    }

    @Test
    void guobiaoConcealedKongFacesArePrivateInUpdatesSnapshotsAndRobotInputs() {
        var game = table("advanced", obj("use_flowers", false));
        var owner = game.seats.getFirst();
        var neighbour = game.seats.get(1);
        var mask = List.of(2, 45, 2, 45, 2, 45, 2, 45);
        owner.melds.add(mask);
        var hidden = List.of(2, 0, 2, 0, 2, 0, 2, 0);
        game.activity(0, "angang", obj("combination_mask", mask));
        for (var event : events) {
            if (!"packet".equals(str(event, "event", ""))) continue;
            var data = event.getAsJsonObject("packet").getAsJsonObject("do_action_info");
            assertEquals(
                    str(event, "player", "").equals(owner.id.toString()) ? mask : hidden,
                    ints(data.getAsJsonArray("combination_mask")));
        }
        for (var viewer : game.seats) {
            var projection =
                    game.snapshot(viewer)
                            .getAsJsonObject("game_info")
                            .getAsJsonArray("players_info")
                            .get(0)
                            .getAsJsonObject();
            assertEquals(
                    viewer == owner ? mask : hidden,
                    ints(projection.getAsJsonArray("combination_mask").get(0).getAsJsonArray()));
        }
        var ask = obj("action_list", List.of("cut"));
        var otherView = game.botView(neighbour, ask);
        assertFalse(ints(otherView.getAsJsonArray("visible")).contains(45));
        assertTrue(
                otherView
                        .getAsJsonArray("opponents")
                        .get(0)
                        .getAsJsonObject()
                        .getAsJsonArray("melds")
                        .isEmpty());
        assertEquals(
                4,
                Collections.frequency(
                        ints(game.botView(owner, ask).getAsJsonArray("visible")), 45));
    }

    @Test
    void guobiaoOpeningRonOnlyAppliesToTheVeryFirstDealerDiscard() {
        var match = table("advanced", obj("tian_di_ren_he", true, "use_flowers", false));
        var east = match.seats.getFirst();
        var north = match.seats.get(3);
        assertEquals("天和", str(match.context(east, east.hand.getLast(), true), "openingWin", ""));
        east.oldRiver.add(11);
        match.turn = 0;
        assertEquals("地和", str(match.context(north, 11, false), "openingWin", ""));
        match.turn = 1;
        match.seats.get(1).oldRiver.add(22);
        assertEquals("", str(match.context(north, 22, false), "openingWin", ""));
        north.hand.add(15);
        match.turn = 3;
        var self = match.context(north, 15, true);
        assertEquals("人和", str(self, "openingWin", ""));
        assertFalse(flag(self, "firstTurn", true));
    }

    @Test
    void guobiaoDrawPublishesOnlyWaitingHandsWithoutScoreTransfers() {
        var game = table("beginner", obj("use_flowers", false));
        var closed = List.of(11, 12, 13, 21, 22, 23, 31, 32, 33, 41, 41, 41, 45);
        for (var player : game.seats) {
            player.hand.clear();
            player.hand.addAll(closed);
        }
        game.seats.get(1).wrongWin = true;
        game.seats.get(2).hand.removeLast();
        game.drawEnd("liuju");
        var draw = game.settlements.getLast().getAsJsonObject("show_result_info");
        assertEquals(java.util.Set.of("0", "3"), draw.getAsJsonObject("tenpai_hands").keySet());
        assertEquals(List.of(45), ints(draw.getAsJsonObject("tenpai_tiles").getAsJsonArray("0")));
        assertTrue(draw.getAsJsonObject("score_changes").asMap().values().stream().allMatch(v -> v.getAsInt() == 0));
    }

    @Test
    void sichuanDrawPreservesFocusAndRealFinalCheckWithNoEmptyTail() {
        var game = table("sichuan", obj("blood_battle", false));
        assertTrue(flag(game.config, "blood_battle", false));
        var closed = List.of(11, 12, 13, 14, 15, 16, 21, 22, 23, 24, 25, 26, 27);
        for (var player : game.seats) {
            player.hand.clear();
            player.hand.addAll(closed);
            player.missing = 3;
        }
        game.drawEnd("liuju");
        var stages = game.settlements.stream().map(packet -> packet.getAsJsonObject("show_result_info")).toList();
        assertEquals(5, stages.size());
        assertEquals("reveal_hu", str(stages.getFirst(), "liuju_step", ""));
        assertEquals(4, stages.getFirst().getAsJsonObject("liuju_hu_hands").size());
        var checks = stages.subList(1, stages.size());
        assertEquals(4, checks.size());
        for (int seat = 0; seat < 4; seat++) {
            var check = checks.get(seat);
            assertEquals("chajiao", str(check, "liuju_step", ""));
            assertEquals(seat, num(check, "hepai_player_index", -1));
            assertEquals(closed, ints(check.getAsJsonObject("liuju_hands").getAsJsonArray(Integer.toString(seat))));
            assertEquals(seat == 3, flag(check, "liuju_status_final", false));
        }
    }

    @Test
    void bloodBattleDefersPaymentsAndConcealsAnotherSeatsWinningDraw() {
        var game = table("sichuan", obj("blood_battle", true));
        var winner = game.seats.getFirst();
        winner.hand.clear();
        winner.hand.addAll(List.of(11, 11, 11, 12, 12, 12, 13, 13, 13, 14, 14, 14, 19, 19));
        winner.missing = 3;
        winner.drawn = true;
        game.turn = 0;
        game.win(List.of(winner), 19, -1);
        assertEquals(0, winner.score);
        var all =
                events.stream()
                        .filter(
                                e ->
                                        e.has("packet")
                                                && e.getAsJsonObject("packet")
                                                        .has("show_result_info"))
                        .toList();
        assertEquals(4, all.size());
        for (var e : all) {
            var r = e.getAsJsonObject("packet").getAsJsonObject("show_result_info");
            assertTrue(flag(r, "defer_score_settlement", false));
            assertFalse(r.has("hepai_player_hand"));
            assertEquals(
                    str(e, "player", "").equals(winner.id.toString()) ? 19 : 0,
                    num(r, "hepai_tile", 0));
        }
        var privateWinner = game.snapshot(winner).getAsJsonObject("game_info")
                .getAsJsonArray("players_info").get(0).getAsJsonObject();
        var publicWinner = game.publicSnapshot().getAsJsonArray("players_info").get(0).getAsJsonObject();
        assertEquals(19, num(privateWinner, "blood_hu_tile", -1));
        assertEquals(0, num(publicWinner, "blood_hu_tile", -1));
        assertEquals(13, privateWinner.getAsJsonArray("hand_tiles").size());
        game.settleDeferred(true);
        var reveal = game.settlements.stream().map(result -> result.getAsJsonObject("show_result_info"))
                .filter(result -> str(result, "liuju_step", "").equals("reveal_hu")).findFirst().orElseThrow();
        assertEquals(4, reveal.getAsJsonObject("liuju_hu_hands").size());
        assertFalse(game.publicSnapshot().getAsJsonArray("players_info").get(0).getAsJsonObject().has("blood_hu_tile"));
        int paid = winner.score;
        assertTrue(paid > 0);
        assertEquals(0, game.seats.stream().mapToInt(s -> s.score).sum());
        game.settleDeferred(true);
        assertEquals(paid, winner.score);
    }

    @Test
    void endingBloodBattlePaysAlreadyConfirmedWinExactlyOnceEvenWhenTheLastSeatLeaves() {
        for(boolean disconnect:List.of(false,true)){
            var game=table("sichuan",obj("blood_battle",true));
            var winner=game.seats.getFirst();
            winner.hand.clear();
            winner.hand.addAll(List.of(11,11,11,12,12,12,13,13,13,14,14,14,19,19));
            winner.missing=3;winner.drawn=true;game.turn=0;
            game.win(List.of(winner),19,-1);
            assertEquals(0,winner.score);
            if(disconnect)for(var p:game.seats)game.connection(p.id,false);
            else game.end();
            int paid=winner.score;
            assertTrue(paid>0);
            assertEquals(0,game.seats.stream().mapToInt(p->p.score).sum());
            assertEquals(1,game.settlements.stream().map(j->j.getAsJsonObject("show_result_info"))
                    .filter(r->str(r,"liuju_step","").equals("settle_hu")).count());
            game.connection(winner.id,true);game.end();game.settleDeferred(true);
            assertEquals(paid,winner.score);
            assertEquals(LocalMatch.Phase.FINISHED,game.phase);
        }
    }

    @Test
    void signedSeedUsesSeparateDiceForExchangeAndIncludesOnlyMyIncomingTiles() {
        var game = table("sichuan_exchange", obj());
        game.exchanged.clear();
        for (var p : game.seats) {
            var group = p.hand.stream().filter(t -> t / 10 == 1).limit(3).toList();
            if (group.size() < 3)
                group = p.hand.stream().filter(t -> t / 10 == 2).limit(3).toList();
            if (group.size() < 3)
                group = p.hand.stream().filter(t -> t / 10 == 3).limit(3).toList();
            game.exchanged.put(p, group);
        }
        game.exchangeHands();
        assertEquals(List.of(3, 4), game.dice);
        game.direction = 2;
        game.completeExchange();
        for (int i = 0; i < 4; i++) {
            var view = game.seats.get(i);
            var rows =
                    game.snapshot(view).getAsJsonObject("game_info").getAsJsonArray("players_info");
            for (int j = 0; j < 4; j++)
                assertEquals(j == i, rows.get(j).getAsJsonObject().has("sbr_received_tiles"));
            assertEquals(
                    game.exchanged.get(game.seats.get((i + 2) % 4)),
                    ints(rows.get(i).getAsJsonObject().getAsJsonArray("sbr_received_tiles")));
        }
    }
}
