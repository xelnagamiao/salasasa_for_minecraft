package cn.salasasa.local.riichi;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

class RiichiScoringTest {
    static JsonArray tiles(int... t) {
        var result = new JsonArray();
        Arrays.stream(t).forEach(result::add);
        return result;
    }

    static JsonObject sample(String hand, int win, boolean self) {
        var j = new JsonObject();
        j.add("hand", JsonParser.parseString(hand));
        j.addProperty("winning", win);
        j.addProperty("self", self);
        j.addProperty("seatWind", 1);
        j.add("config", new JsonObject());
        return j;
    }

    static int value(JsonObject j, String key) {
        return j.get(key).getAsInt();
    }

    static final String PINFU = "[12,13,14,22,23,24,33,34,35,36,37,28,28]";
    static final String ORPHANS = "[11,19,21,29,31,39,41,42,43,44,45,46,47]";

    @Test
    void sanmaPaymentsUseTwoPayersAndMatchBothTsumoModes() {
        var config = cn.salasasa.platform.LobbyRules.createRiichiSanma("test");
        var hand = JsonParser.parseString("{\"legal\":true,\"fan\":1,\"fu\":30}").getAsJsonObject();
        assertEquals("[-600,1000,-400]", RiichiPoints.payments(hand, 1, -1, 0, 1, 0, config).toString());
        config.getAsJsonObject("detailed_config").addProperty("sanma_tsumo", "split");
        assertEquals("[-800,1400,-600]", RiichiPoints.payments(hand, 1, -1, 0, 1, 0, config).toString());
        assertEquals("[0,1200,-1200]", RiichiPoints.payments(hand, 1, 2, 0, 1, 0, config).toString());
        assertEquals("[-1000,2000,-1000]", RiichiPoints.drawPayments(List.of(1), List.of(), 0, config).toString());
        assertEquals("[1000,-2000,1000]", RiichiPoints.drawPayments(List.of(0, 2), List.of(), 0, config).toString());
        assertEquals("[0,0,0]", RiichiPoints.drawPayments(List.of(0, 1, 2), List.of(), 0, config).toString());
        assertEquals("[25.0,-2.0,-23.0]",
                RiichiPoints.finalScores(new int[] {45000, 33000, 27000}, 35000, 0, config).get("points").toString());
    }

    @Test
    void sanmaDoraCyclesManzuEndsAndCountsExtractedNorthTwiceWhenIndicated() {
        var j = sample("[19,19,22,23,24,33,34,35,36,37,21,22,23]", 38, true);
        j.addProperty("sub_rule", "riichi/sanma");
        int baseline = value(Riichi.score(j), "fan");
        assertTrue(baseline > 0);
        j.add("dora", tiles(11, 43));
        j.addProperty("flowers", 2);
        var result = Riichi.score(j);
        assertEquals(baseline + 6, value(result, "fan"));
        assertEquals(11, Riichi.doraFromIndicator(19, true));
        assertEquals(12, Riichi.doraFromIndicator(11, false));
        assertTrue(result.getAsJsonArray("names").contains(new com.google.gson.JsonPrimitive("拔北宝牌*2")));
    }

    @Test
    void openAndClosedHandsHaveDifferentFuAndBonusOnlyNeverQualifies() {
        var j = sample(PINFU, 38, true);
        var result = Riichi.score(j);
        assertEquals(3, value(result, "fan"));
        assertEquals(20, value(result, "fu"));
        assertEquals(2700, value(result, "score"));
        assertTrue(result.get("legal").getAsBoolean());
        j.addProperty("self", false);
        j.add("dora", tiles(37));
        j.addProperty("riichi", true);
        result = Riichi.score(j);
        assertEquals(7700, value(result, "score"));
        assertEquals(30, value(result, "fu"));
        j.getAsJsonObject("config").addProperty("kiriage_mangan", true);
        assertEquals(8000, value(Riichi.score(j), "score"));
        var open = sample("[22,23,24,33,34,35,36,37,28,28]", 38, false);
        open.add("melds", JsonParser.parseString("[[1,14,0,13,0,12]]"));
        open.add("dora", tiles(37));
        open.getAsJsonObject("config").addProperty("open_tanyao", false);
        result = Riichi.score(open);
        assertTrue(result.get("win").getAsBoolean());
        assertFalse(result.get("legal").getAsBoolean());
        assertEquals(0, value(result, "fan"));
        assertEquals("宝牌*1", result.getAsJsonArray("names").get(0).getAsString());
    }

    @Test
    void yakuOnlyAndUraExcludedThresholdDoNotCountHiddenBonuses() {
        var j = sample(PINFU, 38, false);
        j.addProperty("riichi", true);
        j.add("ura", tiles(27, 27, 27));
        j.add("dora", tiles(37));
        j.addProperty("minimum", 4);
        var score = Riichi.score(j);
        assertEquals(3, value(score, "yaku_han"));
        assertEquals(10, value(score, "fan"));
        assertEquals(7700, value(score, "standard_ron_score"));
        assertFalse(score.get("legal").getAsBoolean());
        j.addProperty("minimum", 1);
        j.getAsJsonObject("config").addProperty("minimum_win_score", 8000);
        assertFalse(Riichi.score(j).get("legal").getAsBoolean());
        j.getAsJsonObject("config").addProperty("kiriage_mangan", true);
        assertTrue(Riichi.score(j).get("legal").getAsBoolean());
    }

    @Test
    void combinedYakumanRespectPresetCapsAndBonusSuppression() {
        var j = sample(ORPHANS, 47, false);
        j.add("dora", tiles(46, 46));
        j.getAsJsonObject("config").addProperty("double_yakuman", true);
        assertEquals(64000, value(Riichi.score(j), "score"));
        j.getAsJsonObject("config").addProperty("double_yakuman", false);
        assertEquals(32000, value(Riichi.score(j), "score"));
        j = sample("[41,41,41,42,42,42,43,43,43,45,45,45,47]", 47, false);
        j.getAsJsonObject("config").addProperty("double_yakuman", true);
        assertEquals(3, value(Riichi.score(j), "yakuman_multiplier"));
        j.getAsJsonObject("config").addProperty("multiple_yakuman", false);
        assertEquals(2, value(Riichi.score(j), "yakuman_multiplier"));
        j.getAsJsonObject("config").addProperty("yakuman_limit", 1);
        assertEquals(25, value(Riichi.score(j), "fu"));
        assertEquals(32000, value(Riichi.score(j), "score"));
        assertTrue(
                Riichi.score(j).getAsJsonArray("names").asList().stream()
                        .noneMatch(n -> n.getAsString().contains("宝牌")));
    }

    @Test
    void sevenPairsNineGatesKanMasksAndValuedPairFu() {
        var j = sample("[11,11,19,19,21,21,29,29,31,31,39,39,45]", 45, false);
        assertEquals(4, value(Riichi.score(j), "fan"));
        assertEquals(25, value(Riichi.score(j), "fu"));
        j = sample("[11,11,11,12,13,14,15,16,17,18,19,19,19]", 15, false);
        j.getAsJsonObject("config").addProperty("double_yakuman", true);
        assertEquals(64000, value(Riichi.score(j), "score"));
        j = sample("[22,23,24,34,35,36,36,37,41,41]", 38, false);
        j.addProperty("riichi", true);
        j.addProperty("seatWind", 0);
        j.add("melds", JsonParser.parseString("[[2,11,0,11,0,11,2,11]]"));
        assertTrue(Riichi.score(j).get("legal").getAsBoolean());
        assertEquals(70, value(Riichi.score(j), "fu"));
        j.add("melds", JsonParser.parseString("[[3,11,1,11,0,11,0,11]]"));
        assertFalse(
                Riichi.score(j).get("win").getAsBoolean()); // Open riichi is an invalid hand state.
    }

    @Test
    void furitenBlocksAllRonWaitsIncludingRedButNeverTsumo() {
        var j = sample(PINFU, 38, false);
        j.add("discards", tiles(305));
        assertTrue(Riichi.waits(j).contains(new com.google.gson.JsonPrimitive(35)));
        assertTrue(Riichi.score(j).get("win").getAsBoolean());
        assertFalse(Riichi.score(j).get("legal").getAsBoolean());
        j.addProperty("self", true);
        assertTrue(Riichi.score(j).get("legal").getAsBoolean());
        assertTrue(Riichi.furiten(List.of(15), List.of(105), false, false));
    }

    @Test
    void riichiCandidatesPreserveRedFiveAndUseLiveWallAndTobiThreshold() {
        var j = sample("[12,13,14,22,23,24,33,34,35,36,37,38,15,105]", 38, false);
        var opts = Riichi.candidateWaits(j);
        assertEquals(opts.get("15"), opts.get("105"));
        assertTrue(opts.has("105"));
        j.addProperty("liveTiles", 3);
        assertTrue(Riichi.riichiCandidates(j).isEmpty());
        j.addProperty("liveTiles", 4);
        j.addProperty("points", 999);
        assertTrue(Riichi.riichiCandidates(j).isEmpty());
        j.getAsJsonObject("config").addProperty("open_tobi", false);
        assertFalse(Riichi.riichiCandidates(j).isEmpty());
    }

    @Test
    void postRiichiAnkanLocksWaitsAndDrawnSlot() {
        var j = sample("[11,11,11,21,22,23,34,35,36,46,46,46,45,11]", 11, true);
        j.addProperty("riichi", true);
        for (String mode : List.of("wait", "shape", "shape_yaku")) {
            j.getAsJsonObject("config").addProperty("riichi_kan_rule", mode);
            assertTrue(Riichi.canAnkan(j, 11), mode);
        }
        j.add("hand", tiles(11, 11, 11, 11, 21, 22, 23, 34, 35, 36, 46, 46, 46, 45));
        assertFalse(Riichi.canAnkan(j, 11));
    }

    @Test
    void illegalTileCountsAreRejectedAndRobbingAnkanIsAnOrphansException() {
        var invalid = sample("[11,11,11,11,12,13,21,22,23,31,32,33,45]", 11, false);
        assertFalse(Riichi.score(invalid).get("win").getAsBoolean());
        var j = sample(ORPHANS, 47, false);
        j.addProperty("robConcealedKong", true);
        assertFalse(Riichi.score(j).get("legal").getAsBoolean());
        j.getAsJsonObject("config").addProperty("kokushi_ankan_ron", true);
        assertTrue(Riichi.score(j).get("legal").getAsBoolean());
    }
}
