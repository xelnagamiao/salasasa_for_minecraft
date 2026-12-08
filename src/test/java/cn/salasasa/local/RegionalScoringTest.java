package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RegionalScoringTest {
    @Test
    void zhongyongReplacesFanSeriesAndChargesTheResponsibleDiscard() {
        var hand = obj("hand", List.of(11,12,13,21,22,23,31,32,33,45,45,45,47),
                "winning", 47, "melds", List.of(), "self", false);
        assertEquals(90, num(LocalScoring.score("zhongyong", hand), "fan", -1));
        assertArrayEquals(new int[] {-100,150,-25,-25}, ZhongyongScoring.payments(1, 50, 0));
        assertArrayEquals(new int[] {-50,150,-50,-50}, ZhongyongScoring.payments(1, 50, -1));
    }

    @Test
    void hongzhongJokerCanCompleteAStraightButCannotRon() {
        var hand = obj("hand", List.of(11,12,13,14,15,16,17,18,45,23,24,25,31),
                "winning", 31, "melds", List.of(), "self", true);
        var score = LocalScoring.score("hongzhong", hand);
        assertTrue(flag(score, "legal", false));
        assertEquals(1, num(score, "fan", -1));
        assertEquals(List.of("一条龙"), score.getAsJsonArray("names").asList().stream().map(v -> v.getAsString()).toList());
        hand.addProperty("self", false);
        assertFalse(flag(LocalScoring.score("hongzhong", hand), "legal", true));
        assertArrayEquals(new int[] {-3,-3,9,-3}, HongzhongScoring.winPayments(2, 2, List.of(45, 12)));
        assertArrayEquals(new int[] {0,0,0,0}, HongzhongScoring.kongPayments(2, "jiagang", 2, false));
    }

    // Salasasa 09fec452, game_calculation/wuhan/test_rules.py.
    @Test
    void wuhanSeaCanUnlockTwoJokersAndMinimumAppliesToEachPayer() {
        var indicator = WuhanScoring.indicator(38);
        assertEquals(39, indicator.joker());
        assertEquals(Set.of(37, 38, 45), indicator.skins());
        assertEquals(WuhanScoring.indicator(44), WuhanScoring.indicator(45));
        var chi = new ScoringMeld(26, ScoringMeld.Kind.SEQUENCE, false);
        var hand = List.of(11, 12, 39, 21, 22, 39, 31, 32, 33, 25, 25);
        assertNull(WuhanScoring.evaluate(hand, List.of(chi), indicator, false, false, false));
        assertEquals(List.of("海底"), WuhanScoring.evaluate(hand, List.of(chi), indicator, false, true, false).names());
        var fan = new WuhanScoring.Fan(List.of("清一色"), false, true, 3);
        var open = new WuhanScoring.Seat(List.of(chi), List.of(), Set.of());
        var withRed = new WuhanScoring.Seat(List.of(chi), List.of(45), Set.of());
        var table = new ArrayList<>(List.of(open, open, open, open));
        assertArrayEquals(new int[] {30, -10, -10, -10}, WuhanScoring.settle(fan, 0, -1, table, indicator, -1, Set.of()).changes());
        assertNull(WuhanScoring.settle(fan, 0, 1, table, indicator, -1, Set.of()));
        table.set(2, withRed);
        table.set(3, withRed);
        assertArrayEquals(new int[] {30, -30, 0, 0}, WuhanScoring.settle(fan, 0, 1, table, indicator, -1, Set.of(1)).changes());
    }

    // Salasasa 09fec452, game_calculation/shanghai/test_qiaoma.py.
    @Test
    void shanghaiNeedsDeclarationAndChargesContractedOpponents() {
        var hand = obj("hand", List.of(11,12,13,21,22,23,31,32,33,17,18,19,44),
                "winning", 44, "melds", List.of(), "self", false);
        assertFalse(flag(LocalScoring.score("shanghai", hand), "legal", false));
        hand.addProperty("riichi", true);
        var result = LocalScoring.score("shanghai", hand);
        assertTrue(flag(result, "legal", false));
        assertEquals(22, num(result, "base", -1));
        assertArrayEquals(new int[] {100, -50, 0, -50}, ShanghaiScoring.payments(0, 10, -1, Set.of(1, 3), false));
    }
}
