package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import static org.junit.jupiter.api.Assertions.*;

import cn.salasasa.platform.RuleCatalog;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import org.junit.jupiter.api.Test;

class NanchangStandardTest {
    @Test
    void zeroFanAndNonStackingBonusesMatchThePlatformRulebook() {
        var flat = quote(List.of(11,12,13,14,15,16,22,23,24,31,32,47,41), 41, 47, 1, -1,
                false, true, false);
        assertTrue(flag(flat, "legal", false));
        assertEquals(0, num(flat, "fan", -1));
        assertEquals(0, flat.getAsJsonObject("fan_values").get("平和").getAsInt());
        assertEquals(List.of(-4, 8, -2, -2), ints(flat.getAsJsonArray("changes")));
        var ron = quote(List.of(11,12,13,14,15,16,22,23,24,31,32,47,41), 41, 47, 0, 1,
                false, true, false);
        assertEquals(List.of(8, -4, -2, -2), ints(ron.getAsJsonArray("changes")));

        var uncapped = quote(List.of(11,11,11,21,21,21,31,31,31,41,41,41,45), 45, 45, 0, -1,
                true, false, true);
        assertEquals(List.of(783, -261, -261, -261), ints(uncapped.getAsJsonArray("changes")));
        assertFalse(uncapped.getAsJsonObject("fan_values").has("正精"));
        assertEquals(1, uncapped.getAsJsonObject("fan_values").get("精吊").getAsInt());
        assertEquals(2, uncapped.getAsJsonObject("fan_values").get("德中德").getAsInt());
    }

    @Test
    void standardHeavenlyJingdiaoRequiresRemovingAJingTile() {
        var qualifies = List.of(11, 12, 13, 21, 22, 23, 31, 32, 33, 41, 42, 43, 45, 47);
        var doesNotQualify = List.of(16, 23, 24, 25, 31, 32, 33, 35, 35, 35, 42, 43, 44, 45);
        var scattered = List.of(11, 14, 17, 21, 24, 27, 31, 34, 37, 41, 42, 43, 45, 47);

        var standard = heavenly(qualifies, 45, RuleCatalog.NANCHANG_STANDARD);
        assertEquals(obj("天和精吊", 40), standard.getAsJsonObject("fan_values"));

        standard = heavenly(doesNotQualify, 45, RuleCatalog.NANCHANG_STANDARD);
        assertEquals(obj("天和", 20), standard.getAsJsonObject("fan_values"));
        assertEquals(obj("天和", 20), heavenly(scattered, 45, RuleCatalog.NANCHANG_STANDARD)
                .getAsJsonObject("fan_values"));

        var mil = heavenly(doesNotQualify, 45, "nanchang/mil2026");
        assertEquals(obj("天和精吊", 40), mil.getAsJsonObject("fan_values"));
    }

    @Test
    void dealerWinAndDrawRepeatTheLastHandBeforeSequentialRotationEndsTheMatch() {
        var players = new LinkedHashMap<UUID, String>();
        for (int i = 0; i < 4; i++) players.put(new UUID(0, i), "MC" + i);
        var packets = new java.util.ArrayList<JsonObject>();
        try (var loop = new ScheduledThreadPoolExecutor(1)) {
            var match = new LocalMatch(loop, packets::add, "nanchang_standard", players, Map.of(),
                    obj("random_seed", "12"), System::nanoTime);
            match.round = 15;
            var dealer = match.seats.getFirst();
            var next = match.seats.get(1);
            for (int winner : new int[] {0, -1}) {
                match.lastWinner = winner;
                match.nextRound();
                assertEquals(15, match.round);
                assertSame(dealer, match.seats.getFirst());
            }
            match.lastWinner = 3;
            match.nextRound();
            assertEquals(16, match.round);
            assertSame(next, match.seats.getFirst());
            match.lastWinner = 0;
            match.nextRound();
            assertSame(next, match.seats.getFirst());
            match.lastWinner = 2;
            match.nextRound();
            assertEquals(LocalMatch.Phase.FINISHED, match.phase);
        }
    }

    private static JsonObject quote(List<Integer> hand, int winning, int indicator, int winner, int payer,
            boolean jingdiao, boolean otherHasJing, boolean kong) {
        return LocalScoring.score("nanchang", obj("sub_rule", RuleCatalog.NANCHANG_STANDARD,
                "hand", hand, "winning", winning, "indicator", indicator, "winner", winner, "payer", payer,
                "dealer", 0, "melds", List.of(), "self", payer < 0, "jingdiao", jingdiao,
                "own_discards", List.of(indicator), "other_has_jing", otherHasJing, "kongDraw", kong));
    }

    private static JsonObject heavenly(List<Integer> fullHand, int indicator, String subRule) {
        var concealed = new java.util.ArrayList<>(fullHand);
        int winning = concealed.removeLast();
        return LocalScoring.score("nanchang", obj("sub_rule", subRule, "hand", concealed,
                "winning", winning, "indicator", indicator, "winner", 0, "payer", -1,
                "dealer", 0, "melds", List.of(), "self", true, "heaven", true));
    }
}
