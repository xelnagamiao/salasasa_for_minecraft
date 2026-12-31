package cn.satori.mahjong.protocol;

import cn.salasasa.platform.ProjectedWall;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static cn.salasasa.platform.ProjectedWall.Replacement.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectedKongWallTest {
    @Test void anEmptyOrCorrectedWallNeverReusesAPreviousDrawSlot() {
        var wall = new ProjectedWall();
        wall.restore(PAIRED_TAIL, 1, 0);
        wall.draw(true);
        assertTrue(wall.frame(0).remaining.isEmpty());
        wall.draw(false);
        assertEquals(-1,wall.frame(0).drawnSlot(0));
        assertEquals(9,wall.frame(9).remaining.size());
        assertEquals(-1,wall.frame(9).drawnSlot(0));
    }

    @Test
    void pairedTailUsesOnePhysicalSourceForRemovalAndFlight() {
        var wall = new ProjectedWall();
        wall.restore(PAIRED_TAIL, 3, 0);
        // Platform faces [1m, 2p, 3s] in head-to-tail order.
        assertEquals(List.of(3, 0, 1), wall.frame(3).remaining);
        int[] slots = {0, 1, 3}, faces = {10, 20, 0};
        for (int i = 0; i < slots.length; i++) {
            var before = tiles(wall.frame(3 - i));
            wall.draw(true);
            var frame = wall.frame(2 - i);
            assertEquals(slots[i], frame.drawnSlot(0));
            assertFalse(frame.remaining.contains(slots[i]));
            var after = tiles(frame);
            var drawn = TableLayout.handTile("hand-0-drawn", 0, faces[i], 10, 1, true, false);
            after.add(drawn);
            var event = new JsonObject();
            event.addProperty("type", "tsumo");
            event.addProperty("actor", 0);
            var events = new JsonArray();
            events.add(event);
            var motion = new TableTransition(before, after, events, 0, frame);
            var start = motion.sample(0).stream().filter(t -> t.key().equals(drawn.key())).findFirst().orElseThrow();
            var source = TableLayout.wall(slots[i], 0);
            assertEquals(source.x(), start.x());
            assertEquals(source.y(), start.y());
            assertEquals(source.z(), start.z());
            assertEquals(-1, start.face());
            assertEquals(after, motion.sample(1_000_000_000L));
        }
        assertTrue(wall.frame(0).remaining.isEmpty());
    }

    private static ArrayList<TableScene.Tile> tiles(TableWall wall) {
        var tiles = new ArrayList<TableScene.Tile>();
        for (int slot : wall.remaining) tiles.add(TableLayout.wall(slot, 0));
        return tiles;
    }

    @Test
    void openingFlowerReplacementUsesTheWallSlotEvenWithoutADrawnHandKey() {
        var wall = new ProjectedWall();
        wall.restore(PAIRED_TAIL, 5, 0);
        var before = tiles(wall.frame(5));
        var survivor = TableLayout.handTile("hand-1-0", 1, 20, 0, 1, false, false);
        before.add(survivor);
        wall.draw(true);
        var current = wall.frame(4);
        var after = tiles(current);
        var replacement = TableLayout.handTile("hand-1-1", 1, 20, 1, 1, false, false);
        after.add(survivor);
        after.add(replacement);
        var cues = new JsonArray();
        var cue = new JsonObject();
        cue.addProperty("type", "tsumo");
        cue.addProperty("actor", 1);
        cue.addProperty("hand_key", replacement.key());
        cues.add(cue);
        var motion = new TableTransition(before, after, cues, 0, current);
        var source = TableLayout.wall(current.drawnSlot(1), 0);
        for (long ms : List.of(0L, 12L, 40L, 85L, 140L)) {
            var frame = motion.sample(ms * 1_000_000L);
            assertEquals(0, frame.stream().filter(t -> t.key().equals(source.key())).count());
            assertEquals(1, frame.stream().filter(t -> t.key().equals(replacement.key())).count());
            var flight = frame.stream().filter(t -> t.key().equals(replacement.key())).findFirst().orElseThrow();
            if (ms == 0) {
                assertEquals(source.x(), flight.x());
                assertEquals(source.y(), flight.y());
                assertEquals(source.z(), flight.z());
            } else if (ms > 12) assertNotEquals(source.x(), flight.x());
        }
        assertEquals(after, motion.sample(170_000_000L));
    }

    @Test
    void flowersAdvanceTheSameTailAndAnOrdinaryDrawLeavesItsParityAlone() {
        var live = new ProjectedWall();
        live.restore(PAIRED_TAIL, 7, 0);
        live.draw(true); // flower replacement
        assertEquals(0, live.frame(6).drawnSlot(1));
        live.draw(false);
        assertEquals(7, live.frame(5).drawnSlot(2));
        var rejoined = new ProjectedWall();
        rejoined.restore(PAIRED_TAIL, 5, 1);
        assertEquals(live.frame(5).remaining, rejoined.frame(5).remaining);
        for (int slot : List.of(1, 2, 3, 4, 5)) {
            live.draw(true);
            rejoined.draw(true);
            assertEquals(slot, rejoined.frame(5 - slot).drawnSlot(0));
            assertEquals(live.frame(5 - slot).remaining, rejoined.frame(5 - slot).remaining);
        }
    }

    @Test
    void riichiConsumesRinshanAndSichuanConsumesTheFront() {
        var wall = new ProjectedWall();
        wall.restore(RINSHAN, 18, 0);
        for (int i = 0; i < 4; i++) {
            wall.draw(true);
            var frame = wall.frame(17 - i);
            assertEquals(i, frame.drawnSlot(0));
            assertTrue(frame.remaining.contains(4)); // first visible dora indicator
        }
        assertEquals(14, wall.frame(14).remaining.size());
        wall.restore(FRONT, 4, 0);
        wall.draw(true);
        assertEquals(2, wall.frame(3).drawnSlot(0));
        wall.draw(false);
        assertEquals(3, wall.frame(2).drawnSlot(0));
        assertEquals(List.of(0, 1), wall.frame(2).remaining);
    }

    @Test
    void sanmaTakesEightReplacementsWithoutTouchingTheFiveIndicatorPairs() {
        var wall = new ProjectedWall();
        wall.restore(SANMA_RINSHAN, 26, 0);
        var indicators = List.of(4, 5, 6, 7, 8, 9, 10, 11, 12, 13);
        for (int i = 0; i < 8; i++) {
            wall.draw(true);
            var frame = wall.frame(25 - i);
            assertEquals(i < 4 ? i : 14 + (i - 4), frame.drawnSlot(0));
            assertTrue(frame.remaining.containsAll(indicators));
            for (int slot : frame.remaining) {
                if (slot >= 4 && slot % 2 == 0) {
                    assertTrue(frame.remaining.contains(slot + 1), "Upper slot " + slot + " must not float over missing " + (slot + 1));
                }
            }
            var restored = new ProjectedWall();
            restored.restore(SANMA_RINSHAN, 25 - i, i + 1);
            assertEquals(frame.remaining, restored.frame(25 - i).remaining);
        }
    }
}
