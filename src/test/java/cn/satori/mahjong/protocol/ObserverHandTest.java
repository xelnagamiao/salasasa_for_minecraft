package cn.satori.mahjong.protocol;

import static org.junit.jupiter.api.Assertions.*;
import cn.satori.mahjong.protocol.TableScene.Tile;
import java.util.*;
import org.junit.jupiter.api.Test;

class ObserverHandTest {
    private static Tile hand(int seat, int index, int face, int position, boolean draw) {
        return TableLayout.handTile("world-hand-" + seat + "-" + index, seat, face, position, 1, draw, false);
    }

    @Test void firstPhysicalDiscardOnlyMovesTheGapAndTheInsertedDraw() {
        int[] faces = {0, 18, 5, 13, 2, 12, 6, 11, 8, 10, 9, 7, 1, 4};
        for (int seat = 0; seat < 4; seat++) {
            List<Tile> before = new ArrayList<>(), after = new ArrayList<>();
            Map<String, Integer> old = new HashMap<>(), next = new HashMap<>();
            for (int i = 0; i < faces.length; i++) {
                int face = faces[i], rank = (int) Arrays.stream(faces).filter(n -> n < face).count();
                var a = hand(seat, i, face, i == 13 ? 13 : rank - (face > 4 ? 1 : 0), i == 13);
                before.add(a);
                old.put(a.key(), 20 + i);
                if (i == 0) continue;
                var b = hand(seat, i - 1, face, rank - 1, false);
                after.add(b);
                next.put(b.key(), 20 + i);
            }
            for (boolean legacy : List.of(true, false)) {
                var sources = ObserverHand.sources(before, legacy ? Map.of() : old, after, legacy ? Map.of() : next);
                assertEquals(13, new HashSet<>(sources.values()).size());
                int moving = 0;
                for (var tile : after) {
                    var start = sources.get(tile.key());
                    assertEquals(tile.face(), start.face());
                    if (Math.hypot(start.x() - tile.x(), start.z() - tile.z()) > .001) moving++;
                }
                assertEquals(3, moving);
            }
        }
    }

    @Test void equalCopiesStayInTheirOwnSeatAndCannotReplaceRemovedCopies() {
        var first = hand(0, 0, 4, 0, false);
        var second = hand(0, 1, 4, 1, false);
        var other = hand(1, 0, 4, 0, false);
        var ids = Map.of(first.key(), 7, second.key(), 9, other.key(), 9);
        var before = List.of(first, second, other);
        var after = List.of(first, second);
        var result = ObserverHand.sources(before, ids, after, Map.of(first.key(), 9, second.key(), 12));
        assertEquals(Map.of(first.key(), second), result);
        assertEquals(2, new HashSet<>(ObserverHand.sources(before, Map.of(), after, Map.of()).values()).size());
    }

    @Test void displayOrderPreservesValidManualLayoutAndAutoSortsWhenEnabled() {
        var hand = List.of(29, 15, 105, 11, 45, 22);
        var manual = List.of(4, 2, 0, 1, 3, 5);
        // Valid synced manual order (e.g. local casual match) must stay untouched.
        assertEquals(manual, ObserverHand.displayOrder(hand, manual, true, true));
        assertEquals(manual, ObserverHand.displayOrder(hand, manual, false, false));

        // Remote public/hand_only boards have no local_hand_layout: auto-sort standing hand, keep draw slot separate.
        assertEquals(List.of(3, 1, 2, 0, 4, 5), ObserverHand.displayOrder(hand, List.of(), true, true));
        assertEquals(List.of(3, 1, 2, 5, 0, 4), ObserverHand.displayOrder(hand, List.of(), false, true));

        // Invalid layout falls back to sorting when autoSort is enabled, or raw order when disabled (local competitive).
        assertEquals(List.of(3, 1, 2, 0, 4, 5), ObserverHand.displayOrder(hand, List.of(0, 0, 1), true, true));
        assertEquals(List.of(0, 1, 2, 3, 4, 5), ObserverHand.displayOrder(hand, List.of(), true, false));
        assertEquals(List.of(), ObserverHand.displayOrder(List.of(), List.of(), true, true));
    }
}
