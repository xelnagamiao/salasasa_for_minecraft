package cn.salasasa.local.shape;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.List;

class HandShapeTest {
    @Test
    void numberedTilesHonorsAndRedFivesRoundtrip() {
        for (int i = 0; i < 34; i++) assertEquals(i, HandShape.index(HandShape.tile(i)));
        assertEquals(HandShape.index(15), HandShape.index(105));
        assertEquals(HandShape.index(25), HandShape.index(205));
        assertEquals(HandShape.index(35), HandShape.index(305));
        assertEquals(-1, HandShape.index(51));
        assertEquals(-1, HandShape.index(40));
    }

    @Test
    void returnsEveryDivisionAndLeavesCallerCountsUnmodified() {
        int[] c = HandShape.counts(List.of(11, 11, 11, 12, 12, 12, 13, 13, 13, 14, 15, 16, 19, 19));
        int[] before = c.clone();
        var all = HandShape.divisions(c, 0, true);
        assertTrue(
                all.stream()
                        .anyMatch(d -> d.groups().stream().filter(g -> g.sequence()).count() == 4));
        assertTrue(
                all.stream()
                        .anyMatch(d -> d.groups().stream().filter(g -> g.sequence()).count() == 1));
        assertEquals(-1, HandShape.shanten(c, 0, true, true));
        assertArrayEquals(before, c);
    }

    @Test
    void handlesOpenSetsOrphansAndRuleSpecificSevenPairs() {
        int[] open = HandShape.counts(List.of(25));
        assertEquals(List.of(25), HandShape.waits(open, 4, true, false));
        int[] orphans =
                HandShape.counts(List.of(11, 19, 21, 29, 31, 39, 41, 42, 43, 44, 45, 46, 47));
        assertEquals(13, HandShape.waits(orphans, 0, false, true).size());
        assertEquals(0, HandShape.shanten(orphans, 0, true, true));
        int[] pairs =
                HandShape.counts(List.of(11, 11, 11, 11, 13, 13, 16, 16, 21, 21, 23, 23, 25, 25));
        assertTrue(HandShape.sevenPairs(pairs, true));
        assertFalse(HandShape.sevenPairs(pairs, false));
    }
}
