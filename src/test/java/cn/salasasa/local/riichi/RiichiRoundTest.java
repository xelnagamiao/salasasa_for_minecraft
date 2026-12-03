package cn.salasasa.local.riichi;

import static cn.salasasa.local.riichi.RiichiScoringTest.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;

import java.util.List;

class RiichiRoundTest {
    @Test
    void drawSettlementCoversSplitPoolsMultipleNagashiAndFixedGap() {
        var config = new JsonObject();
        assertEquals(
                tiles(-1000, 3000, -1000, -1000),
                RiichiPoints.drawPayments(List.of(1), List.of(), 0, config));
        assertEquals(
                tiles(-1500, 1500, -1500, 1500),
                RiichiPoints.drawPayments(List.of(1, 3), List.of(), 0, config));
        config.addProperty("noten_penalty", "fixed_gap_2000");
        assertEquals(
                tiles(-500, 1500, -500, -500),
                RiichiPoints.drawPayments(List.of(1), List.of(), 0, config));
        assertEquals(
                tiles(-8000, 6000, 6000, -4000),
                RiichiPoints.drawPayments(List.of(), List.of(1, 2), 0, config));
        assertFalse(RiichiPoints.nagashi(List.of(11, 42), 1, false, config));
        config.addProperty("nagashi_allow_calls", false);
        assertFalse(RiichiPoints.nagashi(List.of(11, 42), 2, true, config));
    }

    @Test
    void roundEndPreservesValidAbortAndYameAndRotatesDealerInExtension() {
        var config = new JsonObject();
        config.addProperty("target_score", 30000);
        int[] scores = {26000, 31000, 22000, 21000};
        var j = RiichiRound.advance("hu_self", 1, List.of(1), List.of(), 8, 1, scores, config);
        assertTrue(j.get("end").getAsBoolean());
        assertTrue(j.get("renchan").getAsBoolean());
        j = RiichiRound.advance("four_wind_abort", 1, List.of(), List.of(), 8, 1, scores, config);
        assertFalse(j.get("end").getAsBoolean());
        assertEquals(2, value(j, "honba"));
        scores = new int[] {25000, 26000, 25000, 24000};
        j = RiichiRound.advance("ryuukyoku", 1, List.of(), List.of(0, 2), 8, 1, scores, config);
        assertEquals(9, value(j, "round"));
        assertEquals(2, value(j, "dealer"));
        assertEquals(2, value(j, "honba"));
        assertFalse(j.get("end").getAsBoolean());
        config.addProperty("extension_rounds", 3);
        assertTrue(
                RiichiRound.advance("hu_first", 1, List.of(0), List.of(), 11, 0, scores, config)
                        .get("end")
                        .getAsBoolean());
        config.addProperty("open_tobi", true);
        scores[3] = -100;
        assertTrue(
                RiichiRound.advance(
                                "four_riichi_abort", 1, List.of(), List.of(), 8, 1, scores, config)
                        .get("end")
                        .getAsBoolean());
    }

    @Test
    void abortiveDrawChecksRespectOrderAndMultipleRonPolicy() {
        var config = new JsonObject();
        assertTrue(
                RiichiRound.nineTerminals(
                        List.of(11, 19, 21, 29, 31, 39, 41, 42, 43, 11, 15, 15, 16, 18),
                        true,
                        config));
        assertFalse(
                RiichiRound.nineTerminals(
                        List.of(11, 19, 21, 29, 31, 39, 41, 42, 43, 11, 15, 15, 16, 18),
                        false,
                        config));
        var rivers = List.of(List.of(44), List.of(44), List.of(44), List.of(44));
        assertTrue(RiichiRound.fourWinds(rivers, false, config));
        assertFalse(RiichiRound.fourWinds(rivers, true, config));
        assertFalse(RiichiRound.fourKans(new int[] {4, 0, 0, 0}, config));
        assertTrue(RiichiRound.fourKans(new int[] {3, 0, 0, 1}, config));
        assertFalse(RiichiRound.mayDeclareKan(new int[] {3, 0, 1, 0}, 5));
        assertFalse(RiichiRound.mayDeclareKan(new int[4], 0));
        assertTrue(RiichiRound.fourRiichi(new boolean[] {true, true, true, true}, config));
        assertEquals(
                tiles(3, 0, 1), RiichiRound.ronClaims(List.of(1, 0, 3), 2, config).get("winners"));
        config.addProperty("hepai_way", "three_ron_abort");
        assertTrue(RiichiRound.ronClaims(List.of(0, 3, 1), 2, config).get("abort").getAsBoolean());
        config.addProperty("hepai_way", "head_bump");
        assertEquals(tiles(3), RiichiRound.ronClaims(List.of(1, 3), 2, config).get("winners"));
    }

    @Test
    void perHandEventsRoutePaoAndDelayOpenKanIndicatorsUntilDiscard() {
        var config = new JsonObject();
        config.addProperty("pao", true);
        config.addProperty("pao_daiminkan_rinshan", true);
        var policy = new RiichiMatchPolicy(config);
        var masks =
                JsonParser.parseString("[[1,45,0,45,0,45],[1,46,0,46,0,46],[1,47,0,47,0,47,0,47]]")
                        .getAsJsonArray();
        assertEquals(0, policy.called(1, 2, "gang", 47, masks));
        var ctx = sample("[21,22,23,41]", 41, true);
        ctx.add("melds", masks);
        ctx.addProperty("lastTile", true);
        policy.decorate(ctx, 1, 1);
        assertFalse(ctx.get("lastTile").getAsBoolean());
        assertTrue(ctx.get("afterKong").getAsBoolean());
        var score = Riichi.score(ctx);
        assertEquals(1, value(score, "yakuman_multiplier"));
        assertEquals(tiles(0, 33300, -32300, 0), Riichi.payments(score, 1, -1, 0, 1, 1, config));
        assertEquals(1, policy.discarded(1, false, false));
        ctx = sample("[12,13,14,22,23,24,33,34,35,36,37,28,28]", 38, false);
        policy.decorate(ctx, 3, 1);
        assertTrue(ctx.get("postKanDiscardRon").getAsBoolean());
        assertFalse(ctx.has("daiminkan_pao_liable"));
        policy.reset();
        policy.discarded(0, true, true);
        policy.decorate(ctx, 3, 0);
        assertTrue(ctx.get("riichiDeclarationRon").getAsBoolean());
        ctx.addProperty("self", true);
        policy.decorate(ctx, 0, 0);
        assertTrue(ctx.get("doubleRiichi").getAsBoolean());
        assertEquals(1, policy.called(0, 0, "angang", 11, new JsonArray()));
        assertEquals(0, policy.beforeKan());
    }

    @Test
    void passingRemainsFuritenThroughCallsUntilThePresetEvent() {
        var config = new JsonObject();
        var state = new RiichiRound.FuritenState(false, false, false).pass(false);
        assertTrue(state.discard(config).temporary());
        assertTrue(state.draw(config).temporary());
        assertFalse(state.draw(config).discard(config).temporary());
        config.addProperty("furiten_clear", "draw");
        assertFalse(state.draw(config).temporary());
        assertTrue(state.pass(true).draw(config).discard(config).riichiPass());
    }

    @Test
    void terminalAwardsHandleOkaSharedTiesDepositsAndChombo() {
        var config = new JsonObject();
        config.addProperty("rank_points", "10_20");
        config.addProperty("return_score", 30000);
        var result =
                RiichiPoints.finalScores(new int[] {42000, 26000, 19000, 13000}, 25000, 0, config);
        assertEquals("[52.0,6.0,-21.0,-37.0]", result.get("points").toString());
        config.addProperty("end_deposits", "shared");
        config.addProperty("tie_break", "shared");
        result = RiichiPoints.finalScores(new int[] {30000, 30000, 30000, 9000}, 25000, 1, config);
        assertEquals(tiles(30400, 30300, 30300, 9000), result.get("scores"));
        var chombo = RiichiRound.chombo(2, 0, new boolean[] {true, false, true, false}, config);
        assertEquals(tiles(4000, 3000, -8000, 3000), chombo.get("changes"));
        assertEquals(2, value(chombo, "refunded"));
    }
}
