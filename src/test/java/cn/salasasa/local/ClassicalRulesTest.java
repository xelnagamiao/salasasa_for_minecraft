package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ClassicalRulesTest {
    @Test
    void fuVectorsMatchSalasasaClassicalCalculator() {
        // Python classical_hepai_check at 09fec452, East seat, one-sided wait on red dragon.
        var context = obj("hand", List.of(11,12,13,21,22,23,31,32,33,41,41,41,45),
                "winning", 45, "melds", List.of(), "seatWind", 0, "self", true);
        var self = LocalScoring.score("classical", context);
        assertEquals(32, num(self, "fu", -1));
        assertEquals(32, num(self, "base", -1));
        assertEquals(List.of("和牌", "自摸", "边嵌吊", "番牌暗刻", "番牌对"),
                self.getAsJsonArray("fu_names").asList().stream().map(v -> v.getAsString()).toList());
        context.addProperty("self", false);
        assertEquals(30, num(LocalScoring.score("classical", context), "base", -1));
        context.addProperty("winning", 42);
        assertFalse(flag(LocalScoring.score("classical", context), "legal", true));
    }

    @Test
    void openingHandsAndPairwiseSettlement() {
        var terminals = List.of(11,19,21,29,31,39,41,42,43,44,45,46,47);
        assertEquals(List.of("hu_self", "jiuzhongjiupai", "pass"), ClassicalTableFlow.openingChoices(terminals));
        assertEquals(List.of("jiuzhongjiupai", "pass"),
                ClassicalTableFlow.openingChoices(List.of(11,12,21,29,31,39,41,42,43,44,45,46,47)));
        assertArrayEquals(new int[] {-72,128,-12,-44},
                ClassicalScoring.settle(1, 0, new int[] {4,32,10,2}));
        assertArrayEquals(new int[] {192,-70,-76,-46},
                ClassicalScoring.settle(0, 0, new int[] {32,4,2,12}));
    }
}
