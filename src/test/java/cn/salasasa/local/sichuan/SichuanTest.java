package cn.salasasa.local.sichuan;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class SichuanTest {
    static final List<Integer> PLAIN = List.of(11, 12, 13, 14, 15, 16, 17, 18, 19, 21, 22, 23, 25);
    static final Gson GSON = new Gson();

    static JsonObject obj(Object... kv) {
        var j = new JsonObject();
        for (int i = 0; i < kv.length; i += 2) j.add((String) kv[i], GSON.toJsonTree(kv[i + 1]));
        return j;
    }

    @Test
    void standardAndExchangeApplyDifferentSelfDrawFanAndCash() {
        var c =
                obj(
                        "hand",
                        PLAIN,
                        "winning",
                        25,
                        "melds",
                        List.of(),
                        "dingque",
                        3,
                        "self",
                        true,
                        "config",
                        Map.of("hepai_limit", 1));
        var standard = Sichuan.score(c);
        assertTrue(standard.get("win").getAsBoolean());
        assertFalse(standard.get("legal").getAsBoolean());
        assertEquals("[\"平和\"]", standard.get("names").toString());
        c.addProperty("sub_rule", Sichuan.EXCHANGE_RULE);
        assertEquals(1, Sichuan.score(c).get("fan").getAsInt());
        c.addProperty("earth", true);
        assertEquals(5, Sichuan.score(c).get("fan").getAsInt());
        assertEquals(32, Sichuan.score(c).get("base").getAsInt());
        c.remove("earth");
        c.addProperty("heaven", true);
        assertEquals("[\"天和\"]", Sichuan.score(c).get("names").toString());
        assertEquals(5, Sichuan.score(c).get("fan").getAsInt());
        c.addProperty("dingque", 2);
        assertFalse(Sichuan.score(c).get("legal").getAsBoolean());
    }

    @Test
    void rootsSevenPairsGoldenHookAndPhysicalCopyLimits() {
        var c =
                obj(
                        "hand",
                        List.of(11, 11, 11, 11, 13, 13, 16, 16, 21, 21, 23, 23, 25),
                        "winning",
                        25,
                        "dingque",
                        3);
        assertEquals(3, Sichuan.score(c).get("fan").getAsInt());
        c =
                obj(
                        "hand",
                        List.of(25),
                        "winning",
                        25,
                        "melds",
                        List.of(
                                List.of(1, 11, 1, 11, 1, 11),
                                List.of(2, 13, 2, 13, 2, 13, 2, 13),
                                List.of(1, 15, 1, 15, 1, 15),
                                List.of(1, 21, 1, 21, 1, 21)));
        assertEquals("[\"杠\",\"大对子\",\"金钩钓\"]", Sichuan.score(c).get("names").toString());
        c.addProperty("winning", 13);
        assertFalse(Sichuan.score(c).get("win").getAsBoolean());
        for (int i = 1; i <= 6; i++) assertEquals((i + 1) / 2, Sichuan.exchangeDirection(i));
        assertTrue(Sichuan.validExchange(PLAIN, List.of(11, 12, 13)));
        assertFalse(Sichuan.validExchange(PLAIN, List.of(11, 11, 12)));
    }

    @Test
    void scoresCompletedKongsAndRefundsOnlyOriginalPayers() {
        boolean[] won = {false, false, true, false};
        var concealed = SichuanSettlement.kong("angang", 0, -1, won);
        assertArrayEquals(new int[] {4, -2, 0, -2}, concealed.deltas());
        assertArrayEquals(new int[] {-4, 2, 0, 2}, SichuanSettlement.refund(concealed));
        assertArrayEquals(
                new int[] {2, -2, 0, 0}, SichuanSettlement.kong("gang", 0, 1, won).deltas());
        assertArrayEquals(
                new int[] {2, -1, 0, -1}, SichuanSettlement.kong("jiagang", 0, -1, won).deltas());
        assertArrayEquals(
                new int[] {6, -3, 0, -3}, SichuanSettlement.payWin(0, -1, 2, true, false, won));
        assertArrayEquals(
                new int[] {4, -2, 0, -2}, SichuanSettlement.payWin(0, -1, 2, true, true, won));
    }

    @Test
    void drawPaysReadyPlayersAndChargesActivePigsWithoutPayingTheirPenaltyToOthers() {
        var seats =
                List.of(
                        obj("hand", PLAIN, "dingque", 3),
                        obj(
                                "hand",
                                List.of(31, 32, 33, 34, 35, 36, 37, 38, 39, 11, 12, 13, 15),
                                "dingque",
                                3,
                                "discards",
                                List.of(11)),
                        obj("won", true),
                        obj("won", true));
        var kong =
                SichuanSettlement.kong("angang", 1, -1, new boolean[] {false, false, true, true});
        var checks =
                SichuanSettlement.finish(
                        seats, List.of(kong), new JsonObject(), Sichuan.EXCHANGE_RULE, 2);
        assertEquals(2, checks.size());
        var ready = checks.get(0);
        assertEquals(0, ready.seat());
        assertEquals("ting", ready.status());
        assertTrue(ready.waits().contains(25));
        assertArrayEquals(new int[] {1, -1, 0, 0}, ready.deltas());
        var pig = checks.get(1);
        assertEquals("hua_zhu_active", pig.status());
        assertTrue(pig.refunded());
        assertArrayEquals(new int[] {2, -98, 0, 0}, pig.deltas());
        seats.get(0).addProperty("won", true);
        assertTrue(
                SichuanSettlement.finish(
                                seats, List.of(kong), new JsonObject(), Sichuan.EXCHANGE_RULE, 0)
                        .isEmpty());
    }
}
