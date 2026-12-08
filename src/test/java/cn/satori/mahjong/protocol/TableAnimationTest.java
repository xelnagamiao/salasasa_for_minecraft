package cn.satori.mahjong.protocol;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class TableAnimationTest {
    @Test
    void sichuanSelfDrawMovesOnlyTheDrawnTileToTheFlowerArea() {
        var kept = TableLayout.handTile("hand-0-0", 0, 5, 0, 1, false, false);
        var drawn = TableLayout.handTile("hand-0-drawn", 0, 37, 1, 1, true, false);
        var win = SalasasaTableLayout.sichuanWinTile(0, 0, 37, true);
        var motion = new TableTransition(List.of(kept, drawn), List.of(kept, win),
                events("[{\"type\":\"sichuan_hu\",\"actor\":0,\"target\":0,\"hand_key\":\"hand-0-drawn\"}]"),
                0, TableWall.counted(20));
        assertEquals(drawn.x(), motion.sample(0).getLast().x());
        assertEquals(drawn.z(), motion.sample(0).getLast().z());
        assertEquals(kept, motion.sample(100_000_000L).getFirst());
        assertEquals(List.of(kept, win), motion.sample(400_000_000L));
        assertEquals(90f, win.pitch());
        assertEquals(37, win.face());
    }

    @Test
    void riichiStickSitsBelowItsScoreInsideTheCenterConsole() {
        for (int seat = 0; seat < 4; seat++) {
            var tile = TableLayout.riichiStick("stick-" + seat, seat);
            float radius = Math.max(Math.abs(tile.x()), Math.abs(tile.z()));
            // The 46px score glyph's atlas cell extends 33.46 reference pixels from its anchor.
            float scoreLowerEdge = TableCenter.SCORE_RADIUS + 34 * TableCenter.UNIT;
            assertTrue(radius - .14f / 16 > scoreLowerEdge, "stick overlaps the score for seat " + seat);
            assertTrue(radius + .14f / 16 < 211 * TableCenter.UNIT,
                    "stick leaves the center panel for seat " + seat);
            float halfThickness = TableCenter.RIICHI_STICK_HALF_MODEL_HEIGHT / 16;
            assertEquals(TableCenter.RIICHI_STICK_BASE_Y, tile.y() - halfThickness, .00001f);
            assertTrue(tile.y() + halfThickness - TableCenter.SCORE_SURFACE_Y < .005f);
            assertEquals(seat * 90f, tile.yaw());
        }
    }

    @Test
    void drawSettlementTipsOnlyTheRevealedHand() {
        var hidden = TableLayout.handTile("hand-0-0", 0, 37, 0, 1, false, false);
        var unopened = TableLayout.handTile("hand-1-0", 1, 37, 0, 1, false, false);
        var revealed = TableLayout.handTile("hand-0-0", 0, 4, 0, 1, false, true);
        var motion = new TableTransition(List.of(hidden, unopened), List.of(revealed, unopened),
                events("[{\"type\":\"settlement_reveal\"}]"), 0, null);
        assertEquals(0, motion.sample(0).getFirst().pitch());
        var half = motion.sample(350_000_000L);
        assertTrue(half.getFirst().pitch() < 0 && half.getFirst().pitch() > -90);
        assertEquals(unopened, half.getLast());
        assertEquals(List.of(revealed, unopened), motion.sample(700_000_000L));
    }

    @Test
    void closingTheRightGapIsFlatButAnInteriorInsertionLiftsAndSettles() {
        var hand0 = TableLayout.handTile("hand-0-0", 0, 3, 0, 1, false, false);
        var hand1 = TableLayout.handTile("hand-0-1", 0, 7, 1, 1, false, false);
        var draw = TableLayout.handTile("hand-0-drawn", 0, 8, 2, 1, true, false);
        var right = TableLayout.handTile("hand-0-1", 0, 8, 1, 1, false, false);
        var river = TableLayout.tile("river-0-0", 0, 7, 0, .4f, false, false);
        var wall = TableWall.counted(5);
        var close = new TableTransition(List.of(hand0, hand1, draw), List.of(hand0, right, river),
                events("[{\"type\":\"dahai\",\"actor\":0,\"hand_key\":\"hand-0-1\",\"merged_draw_key\":\"hand-0-1\"}]"), 0, wall);
        for (long millis = 150; millis <= 380; millis += 20) {
            var tile = close.sample(millis * 1_000_000L).get(1);
            assertEquals(right.y(), tile.y(), 0.0001);
        }
        var left = TableLayout.handTile("hand-0-1", 0, 8, 0, 1, false, false);
        var cut = TableLayout.tile("river-0-0", 0, 3, 0, .4f, false, false);
        var insert = new TableTransition(List.of(hand0, hand1, draw), List.of(left, cut),
                events("[{\"type\":\"dahai\",\"actor\":0,\"hand_key\":\"hand-0-0\",\"merged_draw_key\":\"hand-0-1\"}]"), 0, wall);
        assertTrue(insert.sample(345_000_000L).getFirst().y() > draw.y());
        assertTrue(insert.sample(550_000_000L).getFirst().y() > left.y());
        assertEquals(left, insert.sample(640_000_000L).getFirst());
    }
    @Test
    void guobiaoRonReusesThePhysicalRiverTileAndTipsOverTheWinningHand() {
        var claimed = TableLayout.tile("river-1-4", 1, 4, .20f, .52f, false, false);
        var retained = TableLayout.tile("river-1-3", 1, 4, .08f, .52f, false, false);
        var standing = TableLayout.handTile("hand-0-0", 0, 4, 0, 1, false, false);
        var lying = TableLayout.handTile("hand-0-0", 0, 4, 0, 1, false, true);
        var win = TableLayout.handTile("hand-0-drawn", 0, 4, 1, 1, true, true);
        var motion = new TableTransition(List.of(claimed, retained, standing), List.of(retained, lying, win),
                events("[{\"type\":\"hu\",\"actor\":0,\"target\":1,\"hand_key\":\"hand-0-drawn\"}]"), 0, null);
        var initial = motion.sample(0);
        assertEquals(claimed.x(), initial.getLast().x());
        assertEquals(claimed.z(), initial.getLast().z());
        assertEquals(0f, initial.get(1).pitch());
        assertTrue(initial.stream().noneMatch(t -> t.key().equals(claimed.key())));
        var middle = motion.sample(110_000_000L);
        assertNotEquals(claimed.x(), middle.getLast().x());
        assertTrue(middle.get(1).pitch() < 0 && middle.get(1).pitch() > -90);
        assertEquals(List.of(retained, lying, win), motion.sample(900_000_000L));
        assertEquals(List.of("call.hu"), motion.sounds().stream().map(TableScene.Sound::name).toList());
    }

    @Test
    void instantClaimPresentsTheOpeningDiscardToARealFrameBeforeCatchingUp() {
        var scene = new TableScene();
        UUID game = UUID.randomUUID();
        var river = List.of(TableLayout.tile("river-0-0", 0, 2, 0, .14f, false, false));
        var riverWithWall = List.of(river.getFirst(), TableLayout.wall(0, 0));
        var meld = List.of(TableLayout.tile("meld-1-0-0", 1, 2, 0, .20f, false, true));
        var empty = new JsonArray();
        scene.catchUpLive(0);
        scene.updateProjected(game, 1, List.of(), null, null, null,
                empty, 0, true); // Resync after flowers has no opening animation.
        scene.updateProjected(game, 2, riverWithWall, null, null, null,
                events("[{\"type\":\"dahai\",\"actor\":0}]"), 1, false);
        scene.updateProjected(game, 3, meld, null, null, null,
                events("[{\"type\":\"chi\",\"actor\":1,\"target\":0}]"), 2, false);
        scene.catchUpLive(3);
        long paint = 9_000_000_000L;
        // The client may have been busy for seconds without sampling the table.
        assertEquals(river, scene.sample(paint));
        assertEquals(river, scene.sampleForRender(paint + 300_000_000L));
        assertEquals(river, scene.sample(paint + 400_000_000L, java.util.function.UnaryOperator.identity()));
        assertEquals(meld, scene.sample(paint + 550_000_000L));
        scene.updateProjected(game, 4, List.of(), null, null, null, empty, paint + 600_000_000L, true);
        assertTrue(scene.sample(paint + 610_000_000L).isEmpty());
    }

    @Test
    void aReconnectAfterAClaimAndAReplaySeekNeverHoldAnUnseenOpening() {
        UUID game = UUID.randomUUID();
        var empty = new JsonArray();
        var river = List.of(TableLayout.tile("river-1-0", 1, 2, 0, .14f, false, false));
        var meld = List.of(TableLayout.tile("meld-1-0-0", 1, 2, 0, .20f, false, true));
        for (boolean reconnect : List.of(false, true)) {
            var scene = new TableScene();
            if (reconnect) scene.catchUpLive(0);
            scene.updateProjected(game, 1, reconnect ? meld : List.of(), null, null, null, empty, 0, true);
            scene.updateProjected(game, 2, river, null, "river-1-0", null,
                    events("[{\"type\":\"dahai\",\"actor\":1}]"), 1, false);
            scene.updateProjected(game, 3, meld, null, null, null,
                    events("[{\"type\":\"pon\",\"actor\":2,\"target\":1}]"), 2, false);
            assertEquals(meld, scene.sampleForRender(10_000_000_000L));
            assertNull(scene.reactionDiscard(10_000_000_000L));
        }
    }

    @Test
    void anAuthoritativeNewHandReplacesAnOpeningDiscardEvenWhileItIsPresented() {
        var scene = new TableScene();
        UUID game = UUID.randomUUID();
        var empty = new JsonArray();
        var center = TableCenter.from(view(1));
        var river = List.of(TableLayout.tile("river-0-0", 0, 2, 0, .14f, false, false));
        scene.catchUpLive(0);
        scene.updateProjected(game, 1, List.of(), center, null, null, empty, 0, true);
        scene.updateProjected(game, 2, river, center.withActiveSeat(0), "river-0-0", null,
                events("[{\"type\":\"dahai\",\"actor\":0}]"), 1, false);
        scene.updateProjected(game, 3, List.of(), center.withActiveSeat(1), null, null,
                events("[{\"type\":\"pon\",\"actor\":1,\"target\":0}]"), 2, false);
        long paint = 10_000_000_000L;
        assertEquals(river, scene.sampleForRender(paint));
        assertEquals(0, scene.center(paint).activeSeat());
        assertEquals("river-0-0", scene.reactionDiscard(paint));
        assertNull(scene.call(paint));
        assertEquals("", scene.cue(paint));
        scene.updateProjected(game, 4, List.of(), center.withActiveSeat(2), null, null, empty, paint + 1, true);
        assertTrue(scene.sampleForRender(paint + 1).isEmpty());
        assertEquals(2, scene.center(paint + 1).activeSeat());
    }

    @Test
    void aFastLiveTableRetainsSingleAnimationsAndDropsAStaleBacklog() {
        var scene = new TableScene();
        scene.update(view(1), events("[{\"type\":\"start_kyoku\"}]"), 0);
        scene.catchUpLive(10);
        assertTrue(scene.animating(10));
        var ordinaryDraw = events("[{\"type\":\"tsumo\",\"actor\":0}]");
        scene.append(view(2), ordinaryDraw, 20);
        scene.catchUpLive(20);
        assertTrue(scene.animating(20));

        var call = events("[{\"type\":\"pon\",\"actor\":2,\"target\":0}]");
        for (int i=3; i<=10; i++) scene.append(view(i), call, 30);
        scene.catchUpLive(30);
        assertFalse(scene.animating(30));
        assertEquals(TableScene.layout(view(10)), scene.sample(30));
        assertTrue(scene.sounds(0,10_000_000_000L).stream().noneMatch(sound -> sound.at() > 30));
        scene.append(view(11),ordinaryDraw,40);
        assertTrue(scene.animating(40));
    }

    @Test
    void aRegionalResultKeepsRecentMotionAndStartsFromTheNewestStateWhenTheBacklogIsStale() {
        var scene = new TableScene();
        scene.update(view(1), new JsonArray(), 0);
        var draw = events("[{\"type\":\"tsumo\",\"actor\":0}]");
        scene.append(view(2), draw, 1);
        assertTrue(scene.prepareSettlement(2) > 0);
        assertTrue(scene.animating(2));
        for (int i = 3; i <= 24; i++) scene.append(view(i), draw, 2);
        assertEquals(0, scene.prepareSettlement(3));
        assertFalse(scene.animating(3));
        assertEquals(TableScene.layout(view(24)), scene.sample(3));
        assertTrue(scene.sounds(0, 12_000_000_000L).stream().noneMatch(sound -> sound.at() > 3));
    }

    @Test
    void settledSamplesReuseImmutableGeometryAndUpdatesStillAdvance() {
        var scene = new TableScene();
        scene.update(view(1), new JsonArray(), 0);
        var settled = scene.sample(0);
        assertSame(settled, scene.sample(1));
        assertThrows(UnsupportedOperationException.class, settled::clear);
        scene.append(view(2), events("[{\"type\":\"dahai\",\"actor\":0}]"), 10);
        assertTrue(scene.animating(10));
        var after = scene.sample(2_000_000_000L);
        assertEquals(TableScene.layout(view(2)), after);
        assertSame(after, scene.sample(3_000_000_000L));
    }

    private static CloudView view(long version) {
        JsonObject raw = ProtocolTest.projection(0);
        raw.addProperty("view_version", version);
        return new CloudView(raw, UUID.fromString(raw.get("game_id").getAsString()), 0);
    }

    private static JsonArray events(String json) {
        return JsonParser.parseString(json).getAsJsonArray();
    }

    @Test
    void liftOpensBeforeWallsRiseAndClosesBeforeActionsUnlock() {
        TableScene scene = new TableScene();
        CloudView view = view(1);
        long now = 10_000_000_000L;
        scene.update(view, events("[{\"type\":\"start_kyoku\"}]"), now);
        assertEquals(0, scene.shutter(now));
        assertTrue(scene.shutter(now + 600_000_000L) > .98);
        var hidden =
                scene.sample(now).stream()
                        .filter(t -> t.key().equals("wall-0"))
                        .findFirst()
                        .orElseThrow();
        var lifted =
                scene.sample(now + 1_400_000_000L).stream()
                        .filter(t -> t.key().equals("wall-0"))
                        .findFirst()
                        .orElseThrow();
        assertTrue(lifted.y() - hidden.y() > .36);
        assertTrue(scene.animating(now + 2_000_000_000L));
        assertFalse(scene.animating(now + 4_300_000_000L));
        assertEquals(0, scene.shutter(now + 4_300_000_000L));
        assertEquals(TableScene.layout(view), scene.sample(now + 4_300_000_000L));
    }

    @Test
    void consecutiveUpdatesAndBatchedCuesRetainEventOrder() {
        TableScene scene = new TableScene();
        long now = 10_000_000_000L;
        scene.update(view(1), new JsonArray(), now);
        scene.update(
                view(2),
                events(
                        "[{\"type\":\"dahai\",\"actor\":0},{\"type\":\"chi\",\"actor\":1,\"target\":0}]"),
                now);
        scene.update(view(3), events("[{\"type\":\"kakan\",\"actor\":2}]"), now + 20_000_000);
        assertEquals("dahai", scene.cue(now + 100_000_000L));
        assertEquals("chi", scene.cue(now + 700_000_000L));
        assertEquals("kakan", scene.cue(now + 1_300_000_000L));
        assertEquals(TableScene.layout(view(3)), scene.sample(now + 2_100_000_000L));
    }

    @Test
    void duplicateVersionsDoNotRestartAndReconnectDoesNotReplay() {
        TableScene scene = new TableScene();
        long now = 10_000_000_000L;
        scene.update(view(1), events("[{\"type\":\"start_kyoku\"}]"), now);
        scene.update(view(1), events("[{\"type\":\"start_kyoku\"}]"), now + 3_000_000_000L);
        assertFalse(scene.animating(now + 4_300_000_000L));
        scene.update(
                view(2),
                events("[{\"type\":\"tsumo\",\"actor\":1,\"pai\":\"?\"}]"),
                now + 4_000_000_000L);
        scene.update(view(3), new JsonArray(), now + 4_100_000_000L);
        assertFalse(scene.animating(now + 4_100_000_000L));
        assertEquals(TableScene.layout(view(3)), scene.sample(now + 4_100_000_000L));
    }

    @Test
    void noAnimationFrameContainsAnotherPlayersConcealedFace() {
        TableScene scene = new TableScene();
        long now = 10_000_000_000L;
        scene.update(view(1), events("[{\"type\":\"start_kyoku\"}]"), now);
        for (int i = 0; i <= 40; i++)
            for (var tile : scene.sample(now + i * 100_000_000L))
                if (tile.key().startsWith("hand") && tile.seat() != 0)
                    assertTrue(tile.face() == 37 || tile.face() == -1);
    }

    @Test
    void everyRequiredActionHasAnOrderedPresentationCue() {
        for (String type :
                List.of(
                        "tsumo",
                        "dahai",
                        "chi",
                        "pon",
                        "daiminkan",
                        "ankan",
                        "kakan",
                        "reach",
                        "reach_accepted",
                        "hora",
                        "ryukyoku",
                        "dora")) {
            TableScene scene = new TableScene();
            scene.update(view(1), new JsonArray(), 0);
            scene.update(
                    view(2),
                    events("[{\"type\":\"" + type + "\",\"actor\":0,\"target\":1}]"),
                    1_000_000_000L);
            assertEquals(type, scene.cue(1_100_000_000L));
            assertEquals(TableScene.layout(view(2)), scene.sample(2_000_000_000L));
        }
    }

    private static TableScene.Tile tile(
            String key, int seat, int face, float x, float z, boolean sideways) {
        return new TableScene.Tile(
                key, seat, face, x, 1.08f, z, -seat * 90, key.startsWith("hand"), sideways);
    }

    @Test
    void drawAndDiscardTravelFromWallThroughHandIntoRiver() {
        var wall = tile("wall-54", 1, -1, -1.1f, 0, false);
        var hand = tile("hand-0-5-1", 0, 5, .5f, 1.3f, false);
        var draw =
                new TableTransition(
                        List.of(wall),
                        List.of(hand),
                        events("[{\"type\":\"tsumo\",\"actor\":0}]"),
                        0,
                        ProtocolTest.wall());
        assertEquals(wall.x(), draw.sample(0).getFirst().x());
        assertEquals(-1, draw.sample(0).getFirst().face());
        assertEquals(hand.y(), draw.sample(72_000_000).getFirst().y(), .00001f);
        assertEquals(List.of(hand), draw.sample(500_000_000));
        var river = tile("river-0-0", 0, 5, -.35f, .36f, false);
        var discard =
                new TableTransition(
                        List.of(hand),
                        List.of(river),
                        events("[{\"type\":\"dahai\",\"actor\":0}]"),
                        0,
                        ProtocolTest.wall());
        assertEquals(hand.z(), discard.sample(0).getFirst().z());
        assertEquals(river.y(), discard.sample(72_000_000).getFirst().y(), .00001f);
        assertEquals(List.of(river), discard.sample(240_000_000));
        assertEquals(150_000_000L, discard.endsAt(), 20);
    }

    @Test
    void calledTileTravelsFromDiscardWhileConsumedTilesTravelFromHand() {
        var first = tile("hand-0-5-1", 0, 5, -.3f, 1.3f, false);
        var second = tile("hand-0-5-2", 0, 5, -.1f, 1.3f, false);
        var called = tile("river-1-6", 1, 5, -.6f, .3f, false);
        var meld =
                List.of(
                        tile("meld-0-0-0", 0, 5, 1.1f, 1.3f, false),
                        tile("meld-0-0-1", 0, 5, 1, 1.3f, false),
                        tile("meld-0-0-2", 0, 5, .8f, 1.3f, true));
        var transition =
                new TableTransition(
                        List.of(first, second, called),
                        meld,
                        events("[{\"type\":\"pon\",\"actor\":0,\"target\":1}]"),
                        0,
                        ProtocolTest.wall());
        var start = transition.sample(0);
        assertEquals(first.x(), start.get(0).x());
        assertEquals(second.x(), start.get(1).x());
        assertEquals(called.x(), start.get(2).x());
        assertEquals(called.z(), start.get(2).z());
        assertEquals(meld, transition.sample(800_000_000));
    }

    @Test
    void meldTilesLiftAboveTheHandBeforeMovingWhileRetainedHandSlidesFlat() {
        var consumed = tile("hand-0-5-1", 0, 5, -.7f, 1.25f, false);
        var retained = tile("hand-0-7-1", 0, 7, .2f, 1.25f, false);
        var compacted =
                retained.pose(
                        -.2f,
                        retained.y(),
                        retained.z(),
                        retained.yaw(),
                        retained.pitch(),
                        retained.face());
        var meld = tile("meld-0-0-0", 0, 5, 1.1f, 1.25f, false);
        var transition =
                new TableTransition(
                        List.of(consumed, retained),
                        List.of(compacted, meld),
                        events("[{\"type\":\"ankan\",\"actor\":0}]"),
                        0,
                        ProtocolTest.wall());
        assertEquals(consumed.x(), transition.sample(100_000_000L).get(1).x(), .00001);
        for (long time = 160_000_000L; time < 570_000_000L; time += 20_000_000L) {
            var frame = transition.sample(time);
            assertEquals(retained.y(), frame.getFirst().y(), .00001);
            assertTrue(
                    frame.get(1).y() - TileGeometry.HEIGHT / 2 > 1.081f + TileGeometry.HEIGHT / 2,
                    "Meld passed through the top of a standing hand");
        }
        assertEquals(List.of(compacted, meld), transition.sample(800_000_000L));
    }

    @Test
    void openKanFourthTileUsesTheRemovedDiscardWithoutAGhost() {
        var before = new ArrayList<TableScene.Tile>();
        var after = new ArrayList<TableScene.Tile>();
        for (int i = 0; i < 3; i++) {
            before.add(tile("hand-0-5-" + i, 0, 5, -.4f + i * .12f, 1.3f, false));
            after.add(tile("meld-0-0-" + i, 0, 5, 1.1f - i * .12f, 1.3f, false));
        }
        var called = tile("river-1-6", 1, 5, -.6f, .3f, false);
        // An older same-face discard remains public and must never become the source.
        var retained = tile("river-1-0", 1, 5, -.6f, -.3f, false);
        before.add(called);
        before.add(retained);
        after.add(tile("meld-0-0-3", 0, 5, .6f, 1.3f, true));
        after.add(retained);
        var transition =
                new TableTransition(
                        before,
                        after,
                        events("[{\"type\":\"daiminkan\",\"actor\":0,\"target\":1}]"),
                        0,
                        ProtocolTest.wall());
        var frame = transition.sample(0);
        assertEquals(after.size(), frame.size());
        assertEquals(called.x(), frame.get(3).x());
        assertEquals(called.z(), frame.get(3).z());
        assertEquals(retained, frame.get(4));
        assertEquals(after, transition.sample(800_000_000));
    }

    @Test
    void riverCompactionWaitsForCallAndSlidesFlatAcrossTheRowBoundary() {
        var original = tile("river-1-6", 1, 8, -.8f, -.3f, false);
        var packed = tile("river-1-6", 1, 8, -.6f, .3f, false);
        var transition =
                new TableTransition(
                        List.of(original),
                        List.of(packed),
                        events(
                                "[{\"type\":\"dahai\",\"actor\":1},{\"type\":\"pon\",\"actor\":0,\"target\":1}]"),
                        0,
                        ProtocolTest.wall());
        assertEquals(original, transition.sample(140_000_000).getFirst());
        var sliding = transition.sample(264_000_000).getFirst();
        assertEquals((original.x() + packed.x()) / 2, sliding.x(), .000001f);
        assertEquals((original.z() + packed.z()) / 2, sliding.z(), .000001f);
        assertEquals(original.y(), sliding.y(), .000001f);
        assertEquals(packed, transition.sample(510_000_000).getFirst());
    }

    @Test
    void addedKanFourthTileStillComesFromHand() {
        var hand = tile("hand-0-5-1", 0, 5, -.4f, 1.3f, false);
        var fourth = tile("meld-0-0-3", 0, 5, 1.1f, 1.3f, true);
        var transition =
                new TableTransition(
                        List.of(hand),
                        List.of(fourth),
                        events("[{\"type\":\"kakan\",\"actor\":0}]"),
                        0,
                        ProtocolTest.wall());
        assertEquals(hand.x(), transition.sample(0).getFirst().x());
        assertEquals(List.of(fourth), transition.sample(800_000_000));
    }

    @Test
    void concealedKanOuterTilesStillTravelFromConsumedHand() {
        var before = new ArrayList<TableScene.Tile>();
        var after = new ArrayList<TableScene.Tile>();
        for (int i = 0; i < 4; i++) {
            before.add(tile("hand-0-5-" + (i + 1), 0, 5, -.4f + i * .12f, 1.3f, false));
            after.add(
                    tile(
                            "meld-0-0-" + i,
                            0,
                            i == 0 || i == 3 ? 37 : 5,
                            1.1f - i * .12f,
                            1.3f,
                            false));
        }
        var transition =
                new TableTransition(
                        before,
                        after,
                        events("[{\"type\":\"ankan\",\"actor\":0}]"),
                        0,
                        ProtocolTest.wall());
        assertEquals(
                new HashSet<>(before.stream().map(TableScene.Tile::x).toList()),
                new HashSet<>(transition.sample(0).stream().map(TableScene.Tile::x).toList()));
        assertEquals(after, transition.sample(800_000_000));
    }

    @Test
    void closedKanReservesRedOriginAndNeverMovesUnconsumedHandTiles() {
        var unrelated = tile("hand-0-0-1", 0, 0, -.9f, 1.3f, false);
        var red = tile("hand-0-34-1", 0, 34, -.7f, 1.3f, false);
        var before = new ArrayList<>(List.of(unrelated, red));
        var after = new ArrayList<TableScene.Tile>();
        for (int i = 0; i < 3; i++)
            before.add(tile("hand-0-4-" + i, 0, 4, -.5f + i * .12f, 1.3f, false));
        for (int i = 0; i < 4; i++) {
            int face = i == 0 || i == 3 ? 37 : i == 1 ? 34 : 4;
            var target = tile("meld-0-0-" + i, 0, face, .6f + i * .12f, 1.3f, false);
            after.add(
                    target.pose(
                            target.x(),
                            target.y(),
                            target.z(),
                            target.yaw(),
                            face == 37 ? 90 : -90,
                            face));
        }
        after.add(unrelated);
        var transition =
                new TableTransition(
                        before,
                        after,
                        events("[{\"type\":\"ankan\",\"actor\":0}]"),
                        0,
                        ProtocolTest.wall());
        var start = transition.sample(0);
        assertEquals(red.x(), start.get(1).x());
        assertEquals(34, start.get(1).face());
        assertEquals(unrelated.x(), start.get(4).x());
        assertEquals(5, new HashSet<>(start.stream().map(TableScene.Tile::x).toList()).size());
        assertEquals(after, transition.sample(800_000_000));
    }

    @Test
    void sameVersionSnapshotCompletesInterruptedAnimationWithoutReplay() {
        var scene = new TableScene();
        scene.update(view(1), events("[{\"type\":\"start_kyoku\"}]"), 0);
        scene.update(view(1), new JsonArray(), 100_000_000L);
        assertFalse(scene.animating(100_000_000L));
        assertEquals(TableScene.layout(view(1)), scene.sample(100_000_000L));
    }

    @Test
    void differentSeatsDiscardAndDrawConcurrentlyWithoutDroppingFirstAnimation() {
        var scene = new TableScene();
        UUID game = UUID.randomUUID();
        var empty = new JsonArray();
        var wall = ProtocolTest.wall();
        var hand0 = tile("hand-0-5-1", 0, 5, .5f, 1.3f, false);
        var river0 = tile("river-0-0", 0, 5, -.35f, .36f, false);
        var wall54 = tile("wall-54", 1, -1, -1.1f, 0f, false);
        var drawn1 = tile("hand-1-2-1", 1, 2, .8f, 0f, false);

        scene.updateProjected(game, 1, List.of(hand0, wall54), null, null, wall, empty, 0L, true);
        // Seat 0 discards at t = 10ms
        scene.updateProjected(game, 2, List.of(river0, wall54), null, "river-0-0", wall,
                events("[{\"type\":\"dahai\",\"actor\":0}]"), 10_000_000L, false);
        // 50ms later, Seat 1 draws from wall while Seat 0's discard is still animating!
        scene.updateProjected(game, 3, List.of(river0, drawn1), null, "river-0-0", wall,
                events("[{\"type\":\"tsumo\",\"actor\":1}]"), 60_000_000L, false);

        // At t = 110ms, BOTH Seat 0's discard (river-0-0) AND Seat 1's draw (hand-1-2-1) must be mid-flight
        var mid = scene.sample(110_000_000L);
        var r0 = mid.stream().filter(t -> t.key().equals("river-0-0")).findFirst().orElseThrow();
        var h1 = mid.stream().filter(t -> t.key().equals("hand-1-2-1")).findFirst().orElseThrow();
        double d0FromStart = Math.hypot(r0.x() - hand0.x(), r0.z() - hand0.z());
        double d0FromEnd = Math.hypot(r0.x() - river0.x(), r0.z() - river0.z());
        double d1FromStart = Math.hypot(h1.x() - wall54.x(), h1.z() - wall54.z());
        double d1FromEnd = Math.hypot(h1.x() - drawn1.x(), h1.z() - drawn1.z());
        assertTrue(d0FromStart > 0.01 && d0FromEnd > 0.01,
                "Seat 0 discard should still be mid-flight concurrently, dStart=" + d0FromStart + " dEnd=" + d0FromEnd);
        assertTrue(d1FromStart > 0.01 && d1FromEnd > 0.01,
                "Seat 1 draw should simultaneously be mid-flight, dStart=" + d1FromStart + " dEnd=" + d1FromEnd);
    }
}
