package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

class LocalTacticalClaimsTest {
    private final LocalTestClock loop = new LocalTestClock();
    private final List<JsonObject> packets = new ArrayList<>();
    private LocalMatch table;

    @AfterEach
    void close() {
        loop.shutdownNow();
    }

    private void until(BooleanSupplier condition) throws Exception {
        loop.until(condition, TimeUnit.SECONDS.toNanos(4));
    }

    private void setup(String preset, int botSeat, boolean enabled) throws Exception {
        String seed = "5c".repeat(32);
        int rotation = new TableRandom(new BigInteger(seed, 16)).below(4);
        Map<UUID, String> names = new LinkedHashMap<>();
        Map<UUID, Integer> bots = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            UUID id = new UUID(0, i + 1);
            names.put(id, "player" + i);
            if (botSeat >= 0 && i == (rotation + botSeat) % 4) bots.put(id, 0);
        }
        table =
                new LocalMatch(
                        loop,
                        packets::add,
                        preset,
                        names,
                        bots,
                        obj(
                                "random_seed",
                                seed,
                                "tactical_call",
                                enabled,
                                "claim_protection",
                                true,
                                "use_flowers",
                                false,
                                "bot_speed",
                                "instant",
                                "tactical_grace_seconds",
                                1),
                        () -> loop.now);
        table.start();
        table.clearWindow();
        for (var p : table.seats) {
            p.hand.clear();
            p.missing = 3;
            p.drawn = false;
        }
        packets.clear();
    }

    private void hand(int seat, Integer... tiles) {
        table.seats.get(seat).hand.addAll(List.of(tiles));
    }

    @Test
    void nanchangPublishesDeclarationButWithholdsTheNextDrawThroughItsResponseWindow() throws Exception {
        setup("nanchang", -1, true);
        int jing = table.indicatorFlow.special();
        var declared = table.seats.get(1);
        for (int face : List.of(11, 21, 31, 41, 42, 43).stream()
                .filter(t -> !table.indicatorFlow.isJing(t)).limit(4).toList())
            hand(1, face, face, face);
        hand(1, jing);
        assertTrue(table.indicatorFlow.canDeclare(declared));
        table.window(LocalMatch.Phase.CLAIM);
        table.source = 0;
        table.lastTile = 19;
        table.ask(declared, List.of("nc_jingdiao", "pass"), obj("cut_tile", 19));
        table.tacticalClaims.open();
        int before = table.wall.remaining();
        table.tacticalClaims.receive(declared, obj("action", "nc_jingdiao"));
        assertTrue(table.indicatorFlow.locked(declared));
        assertFalse(table.indicatorFlow.info(table.seats.get(0)).has("self_reserved_jing"));
        assertEquals(jing, num(table.indicatorFlow.info(declared), "self_reserved_jing", -1));
        loop.advance(loop.now + TimeUnit.MILLISECONDS.toNanos(2999));
        assertEquals(before, table.wall.remaining(), "No replacement or draw can be sent during the declaration hold");
        loop.advance(loop.now + TimeUnit.MILLISECONDS.toNanos(1));
        assertEquals(before - 1, table.wall.remaining());
        assertTrue(declared.drawn);
        assertTrue(LocalMatch.choices(table.asks.get(declared)).contains("hu_self"));
    }

    // Salasasa 09fec452, game_wuhan/test_claim_clock.py.
    @Test
    void wuhanPungClosesTheLowerChowWindowBeforeTheOtherPlayerAnswers() throws Exception {
        setup("wuhan", -1, false);
        var chow = table.seats.get(1);
        var pung = table.seats.get(2);
        prepareWuhanClaim(chow, pung, "chi_right");
        table.wuhanFlow.receiveClaim(pung, obj("action", "peng"));
        assertEquals(2, table.turn);
        assertEquals(1, pung.melds.size());
        assertTrue(chow.melds.isEmpty());
        assertFalse(table.asks.containsKey(chow));
    }

    @Test
    void wuhanAllowsAClaimToBeWithdrawnWhileAWinningResponseCanStillChangeTheResult() throws Exception {
        setup("wuhan", -1, false);
        var potentialWinner = table.seats.get(1);
        var pung = table.seats.get(2);
        prepareWuhanClaim(potentialWinner, pung, "hu_first");
        table.wuhanFlow.receiveClaim(pung, obj("action", "peng"));
        assertTrue(table.asks.containsKey(pung));
        table.wuhanFlow.receiveClaim(pung, obj("action", "pass"));
        table.wuhanFlow.receiveClaim(potentialWinner, obj("action", "pass"));
        assertEquals(1, table.turn);
        assertTrue(potentialWinner.drawn);
        assertTrue(pung.melds.isEmpty());
    }

    private void prepareWuhanClaim(TablePlayer first, TablePlayer second, String firstAction) {
        table.source = table.turn = 0;
        table.lastTile = 11;
        table.seats.getFirst().river.add(11);
        table.seats.getFirst().sideways.add(false);
        hand(1, 12, 13, 16);
        hand(2, 11, 11, 24);
        table.window(LocalMatch.Phase.CLAIM);
        table.wuhanFlow.openClaims();
        table.ask(first, List.of(firstAction, "pass"), obj("cut_tile", 11));
        table.ask(second, List.of("peng", "pass"), obj("cut_tile", 11));
    }

    private void waiting(int seat) {
        hand(seat, 11, 11, 12, 12, 13, 13, 14, 14, 16, 16, 17, 17, 15);
    }

    private void discard() {
        hand(0, 15);
        table.turn = 0;
        table.discard(table.seats.getFirst(), 0, 0, false);
    }

    private void reply(int seat, String action, int tick) {
        table.action(
                table.seats.get(seat).id,
                obj(
                        "type",
                        "gamestate/GB/send_action",
                        "gamestate_id",
                        table.id,
                        "action",
                        action,
                        "action_tick",
                        tick));
    }

    private void reply(int seat, String action) {
        reply(seat, action, table.tick);
    }

    private List<String> announcements() {
        var names = new ArrayList<String>();
        for (var envelope : packets) {
            if (!str(envelope, "player", "").equals(table.seats.get(0).id.toString())
                    || !envelope.has("packet")) continue;
            var doAction = envelope.getAsJsonObject("packet").getAsJsonObject("do_action_info");
            if (doAction != null && flag(doAction, "is_claim", false))
                names.add(doAction.getAsJsonArray("action_list").get(0).getAsString());
        }
        return names;
    }

    private boolean recheck(int seat) {
        var ask = table.asks.get(table.seats.get(seat));
        return ask != null && flag(ask, "is_tactical_recheck", false);
    }

    @Test
    void kickingABotDuringAClaimPassesItsOfferAndRestoresTheExactSeat() throws Exception {
        setup("advanced", 1, true);
        hand(1, 14, 16, 29);
        hand(2, 15, 15, 28);
        discard();
        var removed = table.seats.get(1);
        var old = removed.id;
        assertTrue(table.asks.containsKey(removed));
        table.kickBot(old);
        assertFalse(table.asks.containsKey(removed));
        assertEquals("", removed.name);
        var replacement = UUID.randomUUID();
        table.addBotAtSeat(old, replacement, "牌效罗伯特", 2);
        assertSame(removed, table.identities.get(replacement));
        assertFalse(table.identities.containsKey(old));
        assertEquals(1, table.seats.indexOf(removed));
        assertEquals(2, removed.bot);
        assertEquals(List.of(14, 16, 29), removed.hand);
        reply(2, "pass");
        until(() -> table.phase == LocalMatch.Phase.HAND);
    }

    @Test
    void committedChiUsesTheDiscarderInTheEventAndInTheRejoinSnapshot() throws Exception {
        setup("advanced", -1, false);
        hand(1, 14, 16, 29);
        discard();
        reply(1, "chi_mid");
        var caller = table.seats.get(1);
        until(() -> !caller.melds.isEmpty());

        var expected = List.of(1, 15, 0, 14, 0, 16);
        assertEquals(expected, caller.melds.getFirst());
        assertEquals(List.of(29), caller.hand);
        assertTrue(table.seats.getFirst().river.isEmpty());
        var claim = packets.stream().filter(e -> e.has("packet"))
                .map(e -> e.getAsJsonObject("packet").getAsJsonObject("do_action_info"))
                .filter(Objects::nonNull)
                .filter(e -> e.has("combination_mask") && e.has("cut_from_player"))
                .findFirst().orElseThrow();
        assertEquals(0, claim.get("cut_from_player").getAsInt());
        assertEquals(1, claim.get("action_player").getAsInt());
        assertEquals(expected, ints(claim.getAsJsonArray("combination_mask")));

        var players = table.snapshot(caller).getAsJsonObject("game_info").getAsJsonArray("players_info");
        var masks = players.get(1).getAsJsonObject().getAsJsonArray("combination_mask");
        assertEquals(expected, ints(masks.get(0).getAsJsonArray()));
    }

    @Test
    void ordinaryPassMayInterruptAChiAndAStillHigherWinnerMayLetItGo() throws Exception {
        setup("advanced", -1, true);
        hand(1, 13, 14, 29);
        hand(2, 15, 15, 28);
        waiting(3);
        discard();
        reply(2, "pass");
        reply(1, "chi_left");
        until(() -> recheck(2) && recheck(3));
        assertEquals(List.of("chi_left"), announcements());
        assertTrue(table.seats.get(1).melds.isEmpty());
        reply(3, "pass");
        reply(2, "peng");
        until(() -> recheck(3) && announcements().contains("peng"));
        assertFalse(recheck(1));
        reply(3, "force_pass");
        until(() -> table.phase == LocalMatch.Phase.HAND);
        assertEquals(2, table.turn);
        assertEquals(1, table.seats.get(2).melds.size());
        assertTrue(table.seats.get(1).melds.isEmpty());
        assertTrue(
                packets.stream()
                        .filter(e -> e.has("packet"))
                        .map(
                                e ->
                                        e.getAsJsonObject("packet")
                                                .getAsJsonObject("do_action_info"))
                        .filter(Objects::nonNull)
                        .anyMatch(
                                a ->
                                        flag(a, "silent", false)
                                                && a.has("combination_mask")));
    }

    @Test
    void lateForceFromOpeningCancelsAllLaterOpportunitiesButUnrelatedTickIsRejected()
            throws Exception {
        setup("intermediate", -1, true);
        int[] initial = {0};
        hand(1, 13, 14, 29);
        hand(2, 15, 15, 28);
        discard();
        initial[0] = table.tick;
        reply(2, "pass");
        reply(1, "chi_left");
        until(() -> recheck(2));
        assertThrows(
                IllegalArgumentException.class, () -> reply(2, "peng", initial[0]));
        assertThrows(
                IllegalArgumentException.class,
                () -> reply(2, "force_pass", initial[0] - 1));
        reply(2, "force_pass", initial[0]);
        until(() -> table.phase == LocalMatch.Phase.HAND);
        assertEquals(1, table.turn);
        assertThrows(
                IllegalArgumentException.class,
                () -> reply(2, "force_pass", initial[0]));
    }

    @Test
    void queuedHigherClaimDuringAnnouncementIsNotLostAndSameBatchShowsTheLowerFirst()
            throws Exception {
        setup("advanced", -1, true);
        hand(1, 13, 14, 29);
        hand(2, 15, 15, 28);
        waiting(3);
        discard();
        reply(2, "peng");
        reply(1, "chi_left");
        until(() -> announcements().equals(List.of("chi_left")));
        reply(3, "hu_third");
        until(() -> table.phase == LocalMatch.Phase.READY);
        assertEquals(List.of("chi_left", "hu_third"), announcements());
        assertTrue(table.seats.get(1).melds.isEmpty());
        assertTrue(table.seats.get(2).melds.isEmpty());
        var result = table.settlements.getFirst().getAsJsonObject("show_result_info");
        assertEquals(3, num(result, "hepai_player_index", -1));
        assertTrue(flag(result, "silent", false));
    }

    @Test
    void mixedBotAnswersBothOrdinaryAndRecheckWindowsWithoutWaitingForHumanGrace()
            throws Exception {
        setup("advanced", 2, true);
        hand(1, 13, 14, 29);
        hand(2, 15, 15, 28);
        discard();
        until(() -> table.answers.containsKey(table.seats.get(2)));
        long start = loop.now;
        reply(1, "chi_left");
        until(() -> table.phase == LocalMatch.Phase.HAND);
        assertTrue(TimeUnit.NANOSECONDS.toMillis(loop.now - start) < 3500);
        assertEquals(1, table.turn);
        assertEquals(List.of("chi_left"), announcements());
    }

    @Test
    void sichuanPreservesEveryConfirmedWinnerAfterNearerPlayerReconsiders() throws Exception {
        setup("sichuan", -1, true);
        waiting(1);
        waiting(3);
        discard();
        reply(1, "pass");
        reply(3, "hu_third");
        until(() -> recheck(1));
        reply(1, "hu_first");
        until(() -> table.seats.get(1).won && table.seats.get(3).won);
        assertEquals(List.of("hu_third", "hu_first"), announcements());
        assertEquals(-1, table.seats.get(1).passedRonFan);
    }

    @Test
    void graceTimeoutPassesWithoutConsumingNormalClock() throws Exception {
        setup("sichuan", -1, true);
        waiting(1);
        waiting(3);
        discard();
        reply(1, "pass");
        reply(3, "hu_third");
        until(() -> recheck(1));
        int bank = table.seats.get(1).bank;
        var seat = table.seats.get(1);
        long deadline = table.deadlines.get(seat);
        table.connection(seat.id, true);
        assertTrue(
                table.deadlines.get(seat)
                        <= deadline + TimeUnit.MILLISECONDS.toNanos(1));
        until(() -> table.seats.get(3).won);
        assertFalse(table.seats.get(1).won);
        assertTrue(table.seats.get(1).passedRonFan >= 0);
        assertEquals(bank, table.seats.get(1).bank);
        assertEquals(List.of("hu_third"), announcements());
    }

    @Test
    void disabledRuleKeepsOrdinarySingleResponseWindow() throws Exception {
        setup("advanced", -1, false);
        hand(1, 13, 14, 29);
        hand(2, 15, 15, 28);
        discard();
        reply(2, "pass");
        reply(1, "chi_left");
        assertEquals(1, table.turn);
        assertTrue(announcements().isEmpty());
    }
}
