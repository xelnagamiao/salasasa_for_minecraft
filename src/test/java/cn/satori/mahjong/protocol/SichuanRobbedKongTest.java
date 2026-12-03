package cn.satori.mahjong.protocol;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class SichuanRobbedKongTest {
    @Test void platformDeclarationRevertsOnlyTheFlaggedAddedTileAndOnlyOnce() {
        var pung=List.of(0,24,1,24,0,24);
        var masks=new ArrayList<List<Integer>>(List.of(List.of(0,24,3,24,1,24,0,24)));
        var hand=List.of(12,14,16,17);
        assertEquals(-1,SichuanRobbedKong.reconcile(masks,hand,24,-1));
        assertEquals(List.of(pung),masks);
        assertEquals(-1,SichuanRobbedKong.reconcile(masks,hand,24,-1));
        assertEquals(List.of(pung),masks);
    }

    @Test void localAuthoritativeCountConsumesOneRealOrHiddenTileAndSurvivesReplayedResults() {
        var masks=new ArrayList<List<Integer>>(List.of(List.of(0,24,1,24,0,24)));
        for(var projected:List.of(List.of(12,24,11,18),List.of(0,0,0,0),List.of(13,0,21,0))) {
            var hand=new ArrayList<>(projected);
            int index=SichuanRobbedKong.reconcile(masks,hand,24,3);
            assertTrue(index>=0);
            int removed=hand.remove(index);
            assertTrue(removed==24 || removed==0);
            assertEquals(3,hand.size());
            assertEquals(-1,SichuanRobbedKong.reconcile(masks,hand,24,3));
            assertEquals(List.of(List.of(0,24,1,24,0,24)),masks);
        }
    }
}
