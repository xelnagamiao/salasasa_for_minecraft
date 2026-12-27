package cn.satori.mahjong.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SalasasaTableLayoutTest {
    private static final float EPSILON = .0001f;

    @Test void eachViewPlacesTheActualClaimedTileOnTheSuppliersSide() {
        var sequences = List.of(List.of(13, 14), List.of(14, 16), List.of(16, 17));
        for (int actor = 0; actor < 4; actor++) {
            for (int relative = 1; relative <= 3; relative++) {
                int source = (actor + relative) % 4;
                for (var hand : sequences) {
                    for (int originalSlot = 0; originalSlot < 3; originalSlot++) {
                        var wireMask = new ArrayList<>(List.of(0, hand.get(0), 0, hand.get(1)));
                        wireMask.addAll(originalSlot * 2, List.of(1, 105));
                        var before = List.copyOf(wireMask);
                        var oriented = SalasasaTableLayout.orientChiMask(wireMask, actor, source);
                        var tiles = new ArrayList<>(layout(actor, oriented));
                        tiles.sort(java.util.Comparator.comparingDouble(SalasasaTableLayoutTest::along));
                        int expectedSlot = 3 - relative;
                        assertEquals(1, tiles.stream().filter(TableScene.Tile::sideways).count());
                        assertTrue(tiles.get(expectedSlot).sideways());
                        assertEquals(105, tiles.get(expectedSlot).face());
                        assertEquals(hand, tiles.stream().filter(t -> !t.sideways()).map(TableScene.Tile::face).toList());
                        assertEquals(before, wireMask);
                        assertEquals(oriented, SalasasaTableLayout.orientChiMask(oriented, actor, source));
                    }
                }
            }
        }
    }

    @Test void chowKeepsTheWireOrderWhenThereIsNoUsableSourceOrClaimFlag() {
        var mask = List.of(0, 13, 1, 14, 0, 15);
        assertEquals(mask, SalasasaTableLayout.orientChiMask(mask, 0, -1));
        assertEquals(mask, SalasasaTableLayout.orientChiMask(mask, 0, 0));
        var missingFlag = List.of(0, 13, 0, 14, 0, 15);
        assertEquals(missingFlag, SalasasaTableLayout.orientChiMask(missingFlag, 0, 3));
    }

    @Test void allOneToFourGroupLayoutsKeepTheFirstGroupFlushAndTheOthersClear() {
        for (int seat = 0; seat < 4; seat++) {
            var masks = new ArrayList<List<Integer>>();
            visitLayouts(seat, masks);
        }
    }

    private static void visitLayouts(int seat, ArrayList<List<Integer>> masks) {
        int group = masks.size();
        if (group == 4) return;
        // A three-tile called group, a daiminkan, and a kakan each have three possible suppliers.
        // An ankan is the tenth physical shape. Distinct groups use distinct tile kinds.
        for (int shape = 0; shape < 10; shape++) {
            int tile = 11 + group;
            int slots = shape >= 3 && shape < 6 || shape == 9 ? 4 : 3;
            int supplier = shape % 3;
            if (slots == 4 && supplier == 2) supplier = 3;
            var mask = new ArrayList<Integer>();
            for (int i = 0; i < slots; i++) {
                mask.add(shape == 9 ? 2 : i == supplier ? 1 : 0);
                mask.add(tile);
                if (shape >= 6 && shape < 9 && i == supplier) {
                    mask.add(3);
                    mask.add(tile);
                }
            }
            masks.add(mask);
            var tiles = new ArrayList<TableScene.Tile>();
            SalasasaTableLayout.melds(tiles, seat, masks, value -> value);
            float previousLeft = 1.342f;
            for (var piece : tiles) {
                float halfWidth = TileGeometry.flatWidth(piece.sideways()) / 2;
                float halfDepth = TileGeometry.flatWidth(!piece.sideways()) / 2;
                float left = along(piece) - halfWidth, right = along(piece) + halfWidth;
                assertTrue(left >= -1.342f - EPSILON && right <= 1.342f + EPSILON);
                if (piece.key().endsWith("-added")) {
                    assertEquals(1.342f - TileGeometry.WIDTH, away(piece) + halfDepth, EPSILON);
                } else {
                    assertTrue(right <= previousLeft + EPSILON);
                    assertEquals(1.342f, away(piece) + halfDepth, EPSILON);
                    previousLeft = left;
                }
            }
            var first = tiles.getFirst();
            assertEquals(1.342f, along(first) + TileGeometry.flatWidth(first.sideways()) / 2, EPSILON);
            visitLayouts(seat, masks);
            masks.removeLast();
        }
    }

    @Test void concealedKongsFollowEveryDirectionFlagAndReservedSlotsDoNotAdvanceTheRow() {
        for (int seat=0;seat<4;seat++) {
            var kong=layout(seat,List.of(2,15,2,15,2,15,2,15));
            assertEquals(List.of(37,37,37,37),kong.stream().map(TableScene.Tile::face).toList());
            assertTrue(kong.stream().allMatch(t -> t.pitch()==90 && !t.canPeek()));
            var ends=layout(seat,List.of(2,31,0,31,0,31,2,31));
            assertEquals(List.of(37,31,31,37),ends.stream().map(TableScene.Tile::face).toList());
            assertEquals(List.of(90f,-90f,-90f,90f),ends.stream().map(TableScene.Tile::pitch).toList());
            assertTrue(kong.stream().noneMatch(TableScene.Tile::sideways));
            var pung=layout(seat,List.of(1,15,0,15,0,15));
            assertEquals(pung,layout(seat,List.of(1,15,0,15,4,15,0,15)));
            assertEquals(3,layout(seat,List.of(0,15,0,15,0,15,3,15)).size());
        }
    }

    @Test void onlyAnAuthorizedKnownMaskCanPeekAndOnlyAtTheSelectedPhysicalTile() {
        for(int seat=0;seat<4;seat++) {
            var mask=List.of(2,15,2,15,2,15,2,15);
            var tiles=new ArrayList<TableScene.Tile>();
            SalasasaTableLayout.melds(tiles,seat,List.of(mask),v->v,true);
            for(var selected:tiles) {
                for(var t:tiles) {
                    var sample=t.peek(selected.key());
                    assertEquals(t==selected?15:37,sample.face());
                    assertEquals(t==selected?-90f:90f,sample.pitch());
                    assertEquals(t.x(),sample.x());
                    assertEquals(t.yaw(),sample.yaw());
                    assertSame(t,t.peek(null));
                }
            }
            var hidden=new ArrayList<TableScene.Tile>();
            SalasasaTableLayout.melds(hidden,seat,List.of(List.of(2,0,2,0,2,0,2,0)),v->v,true);
            hidden.addAll(layout(seat,mask));
            for(var t:hidden) {
                assertFalse(t.canPeek());
                assertEquals(37,t.peek(t.key()).face());
                // The printed/front normal points down from the actual physical back-up model.
                assertEquals(-1f,TileGeometry.localTransform(t).transformDirection(new org.joml.Vector3f(0,0,1)).normalize().y(),EPSILON);
            }
        }
    }

    @Test void japaneseAndSichuanClosedKongsKeepTheActualWhiteDragonFaceUpInTheMiddle() {
        // Salasasa tile ID 46 maps to the model texture 31 (white dragon) in PlayBoard.face.
        for(int seat=0;seat<4;seat++)for(boolean privateView:List.of(false,true)) {
            var tiles=new ArrayList<TableScene.Tile>();
            SalasasaTableLayout.melds(tiles,seat,List.of(List.of(2,46,0,46,0,46,2,46)),
                    raw -> raw==46?31:37,privateView);
            assertEquals(List.of(37,31,31,37),tiles.stream().map(TableScene.Tile::face).toList());
            for(int i=0;i<4;i++) {
                var t=tiles.get(i);
                boolean end=i==0||i==3;
                assertEquals(end?90f:-90f,t.pitch());
                assertEquals(end && privateView,t.canPeek());
                assertEquals(end && !privateView?37:31,t.peek(t.key()).face());
            }
        }
    }

    @Test void everyFrameOfAConcealedKongKeepsThePrintedFaceOutOfTheAnimation() {
        var action=new com.google.gson.JsonArray();
        var event=new com.google.gson.JsonObject();
        event.addProperty("type","ankan");event.addProperty("actor",0);action.add(event);
        for(boolean authorized:List.of(true,false)) {
            var hand=new ArrayList<TableScene.Tile>();
            for(int i=0;i<4;i++)
                hand.add(TableLayout.handTile("hand-0-"+i,0,authorized?15:37,i,1,false,false));
            var meld=new ArrayList<TableScene.Tile>();
            SalasasaTableLayout.melds(meld,0,List.of(List.of(2,15,2,15,2,15,2,15)),v->v,authorized);
            var motion=new TableTransition(hand,meld,action,0,TableWall.counted(64));
            for(long ms=0;ms<=800;ms+=8) {
                var frame=motion.sample(ms*1_000_000);
                assertEquals(4,frame.size());
                for(var t:frame)assertEquals(37,t.face());
            }
        }
    }

    @Test
    void allSeatsPackAgainstTheRimAndAnAddedKongLeavesTheOriginalTilesInPlace() {
        for (int seat=0; seat<4; seat++) {
            for (int source=0; source<3; source++) {
                var pung = new ArrayList<Integer>();
                for (int i=0; i<3; i++) {
                    pung.add(i==source ? 1 : 0);
                    pung.add(45);
                }
                var upgraded = new ArrayList<>(pung);
                upgraded.add(2*source, 3);
                upgraded.add(2*source+1, 45);
                var base = layout(seat,pung);
                var added = layout(seat,upgraded);
                assertEquals(base, added.subList(0,3));
                assertEquals(1.342f, along(base.getFirst())+TileGeometry.flatWidth(base.getFirst().sideways())/2, EPSILON);
                var called = base.stream().filter(TableScene.Tile::sideways).findFirst().orElseThrow();
                for (var tile:base) {
                    float halfDepth=(tile.sideways() ? TileGeometry.WIDTH : TileGeometry.HEIGHT)/2;
                    assertEquals(1.342f,away(tile)+halfDepth,EPSILON);
                }
                var fourth=added.getLast();
                assertEquals(along(called),along(fourth),EPSILON);
                assertEquals(away(called)-TileGeometry.WIDTH,away(fourth),EPSILON);
                assertEquals(called.y(),fourth.y(),EPSILON);
                assertEquals(called.yaw(),fourth.yaw(),EPSILON);
                assertEquals(called.roll(),fourth.roll(),EPSILON);
            }
        }
    }

    @Test
    void flowerRowsFaceTheirSeatAndStayBetweenTheRiverAndTheWall() {
        for (int seat=0;seat<4;seat++) {
            var first=SalasasaTableLayout.flower(seat,0,38);
            var fifth=SalasasaTableLayout.flower(seat,4,42);
            for(int i=1;i<4;i++) {
                var next=SalasasaTableLayout.flower(seat,i,38+i);
                assertEquals(along(first)+TileGeometry.PITCH*TileGeometry.RIVER_SCALE*i,along(next),EPSILON);
                assertEquals(away(first),away(next),EPSILON);
                assertEquals(first.yaw(),next.yaw(),EPSILON);
            }
            assertEquals(along(first),along(fifth),EPSILON);
            assertTrue(away(fifth)>away(first));
            assertTrue(away(fifth)+TileGeometry.HEIGHT/2 < TileGeometry.WALL_AWAY - TileGeometry.HEIGHT*TileGeometry.WALL_SCALE/2);
            assertEquals(first.yaw(),fifth.yaw(),EPSILON);
            var glyphUp=TileGeometry.localTransform(first).transformDirection(new org.joml.Vector3f(0,1,0));
            var inward=switch(seat) {
                case 0 -> new org.joml.Vector3f(0,0,-1);
                case 1 -> new org.joml.Vector3f(-1,0,0);
                case 2 -> new org.joml.Vector3f(0,0,1);
                default -> new org.joml.Vector3f(1,0,0);
            };
            assertEquals(1f, glyphUp.normalize().dot(inward),EPSILON);
        }
    }

    @Test void riverAlongReservesFullWidthForSidewaysRiichiTiles() {
        float s = TileGeometry.RIVER_SCALE;
        float uprightPitch = (TileGeometry.WIDTH + TileGeometry.GAP) * s;
        var normal = List.of(false, false, false, false, false, false, false);
        for (int i = 0; i < 6; i++) {
            assertEquals((i - 2.5f) * uprightPitch, SalasasaTableLayout.riverAlong(normal, i), EPSILON);
        }

        var withRiichi = List.of(false, true, false, false, false, false, false);
        float c0 = SalasasaTableLayout.riverAlong(withRiichi, 0);
        float c1 = SalasasaTableLayout.riverAlong(withRiichi, 1);
        float c2 = SalasasaTableLayout.riverAlong(withRiichi, 2);
        float c6 = SalasasaTableLayout.riverAlong(withRiichi, 6);

        float right0 = c0 + TileGeometry.WIDTH * s / 2f;
        float left1 = c1 - TileGeometry.HEIGHT * s / 2f;
        float right1 = c1 + TileGeometry.HEIGHT * s / 2f;
        float left2 = c2 - TileGeometry.WIDTH * s / 2f;

        assertEquals(TileGeometry.GAP * s, left1 - right0, EPSILON);
        assertEquals(TileGeometry.GAP * s, left2 - right1, EPSILON);
        assertEquals(-2.5f * uprightPitch, c6, EPSILON);
    }

    private static List<TableScene.Tile> layout(int seat,List<Integer> mask) {
        var tiles=new ArrayList<TableScene.Tile>();
        SalasasaTableLayout.melds(tiles,seat,List.of(mask),v->v);
        return tiles;
    }

    private static float along(TableScene.Tile t) {
        return switch (t.seat()) { case 0 -> t.x(); case 1 -> -t.z(); case 2 -> -t.x(); default -> t.z(); };
    }
    private static float away(TableScene.Tile t) {
        return switch (t.seat()) { case 0 -> t.z(); case 1 -> t.x(); case 2 -> -t.z(); default -> -t.x(); };
    }
}
