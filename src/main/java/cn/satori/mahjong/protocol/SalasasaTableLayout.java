package cn.satori.mahjong.protocol;

import java.util.List;
import java.util.function.IntUnaryOperator;

/** World-space placement of Salasasa's recorded and live combination masks, relative to each seat. */
public final class SalasasaTableLayout {
    private static final float FELT_EDGE = 1.342f;
    private static final float GROUP_GAP = .014f;

    private SalasasaTableLayout() {}

    public static void melds(List<TableScene.Tile> output, int seat, List<List<Integer>> melds, IntUnaryOperator face) {
        melds(output, seat, melds, face, false);
    }

    public static void melds(List<TableScene.Tile> output, int seat, List<List<Integer>> melds,
            IntUnaryOperator face, boolean ownPrivateView) {
        float edge = FELT_EDGE;
        for (int group = 0; group < melds.size(); group++) {
            List<Integer> mask = melds.get(group);
            String key = "meld-" + seat + "-" + group + "-";
            float claimedAlong = 0;
            boolean claimed = false;
            int added = -1;
            int slot = 0;
            // Salasasa masks are ordered from the caller's left. Placement starts at the right rim.
            for (int i = mask.size() - 2; i >= 0; i -= 2) {
                int flag = mask.get(i);
                if (flag == 3) {
                    added = face.applyAsInt(mask.get(i + 1));
                    continue;
                }
                if (flag == 4) continue;
                boolean side = flag == 1;
                float width = TileGeometry.flatWidth(side);
                float along = edge - width / 2;
                float depth = side ? TileGeometry.WIDTH : TileGeometry.HEIGHT;
                int raw = mask.get(i + 1);
                var tile = TableLayout.tile(key + slot++, seat, face.applyAsInt(raw), along,
                        FELT_EDGE - depth / 2, false, side);
                // Flag 2 is face-down for every slot. A private face is used only when the
                // owner deliberately points at this tile after it has settled.
                output.add(flag == 2 ? tile.concealedMeld(ownPrivateView && raw > 0 ? tile.face() : 37) : tile);
                edge -= width + TileGeometry.GAP;
                if (side) {
                    claimed = true;
                    claimedAlong = along;
                }
            }
            if (claimed && added >= 0) {
                output.add(TableLayout.tile(key + "added", seat, added, claimedAlong,
                    FELT_EDGE - TileGeometry.WIDTH * 1.5f, false, true));
            }
            edge -= GROUP_GAP;
        }
    }

    public static TableScene.Tile flower(int seat, int index, int face) {
        // Match river tile scale (0.82f) so placed flowers never look oversized next to discards.
        float s = TileGeometry.RIVER_SCALE;
        float along = .445f + (index % 4) * TileGeometry.PITCH * s;
        float outerWallClearance = TileGeometry.WALL_AWAY - TileGeometry.HEIGHT * TileGeometry.WALL_SCALE / 2
                - TileGeometry.WIDTH * s - TileGeometry.GAP * s;
        float away = outerWallClearance - TileGeometry.HEIGHT * s / 2
                + (index / 4 - 1) * (TileGeometry.HEIGHT + TileGeometry.GAP) * s;
        return TableLayout.tile("flower-" + seat + "-" + index, seat, face, along, away, false, false);
    }
}
