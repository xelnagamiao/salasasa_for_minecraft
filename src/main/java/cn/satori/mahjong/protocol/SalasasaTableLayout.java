package cn.satori.mahjong.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

/** World-space placement of Salasasa's recorded and live combination masks, relative to each seat. */
public final class SalasasaTableLayout {
    private static final float FELT_EDGE = 1.342f;
    private static final float GROUP_GAP = .014f;

    private SalasasaTableLayout() {}

    // Masks run left to right from the caller's view. A record without a prior
    // discard keeps its historical first-slot fallback.
    public static int claimedTileSlot(int actor, int source, int groupSize) {
        return claimedTileSlot(actor, source, groupSize, 4);
    }

    public static int claimedTileSlot(int actor, int source, int groupSize, int players) {
        if (source < 0) return 0;
        return switch (TableOrientation.relativeSeat(actor, source, players)) {
            case 1 -> groupSize - 1;
            case 2 -> 1;
            default -> 0;
        };
    }

    /** Move the flagged tile as a pair with its exact tile ID, including red fives. */
    public static List<Integer> orientChiMask(List<Integer> mask, int actor, int source) {
        if (mask.size() != 6 || actor < 0 || actor > 3 || source < 0 || source > 3 || source == actor)
            return mask;
        int claimed = -1;
        for (int i = 0; i < mask.size(); i += 2) {
            int flag = mask.get(i);
            if (flag == 1) {
                if (claimed >= 0) return mask;
                claimed = i;
            } else if (flag != 0) {
                return mask;
            }
        }
        int desired = 2 * claimedTileSlot(actor, source, 3);
        if (claimed < 0 || claimed == desired) return mask;
        var result = new ArrayList<>(mask);
        int tile = result.remove(claimed + 1);
        result.remove(claimed);
        result.addAll(desired, List.of(1, tile));
        return result;
    }

    public static void melds(List<TableScene.Tile> output, int seat, List<List<Integer>> melds, IntUnaryOperator face) {
        melds(output, seat, melds, face, false);
    }

    public static void melds(List<TableScene.Tile> output, int seat, List<List<Integer>> melds,
            IntUnaryOperator face, boolean ownPrivateView) {
        melds(output, seat, melds, face, ownPrivateView, false);
    }

    public static void melds(List<TableScene.Tile> output, int seat, List<List<Integer>> melds,
            IntUnaryOperator face, boolean ownPrivateView, boolean uprightMelds) {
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
                boolean side = flag == 1 && !uprightMelds;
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

    /** Same right-to-left base slots as melds(). An added tile never replaces the called slot. */
    public static String claimedMeldKey(int seat, int group, List<Integer> mask) {
        int slot = 0;
        for (int i = mask.size() - 2; i >= 0; i -= 2) {
            int flag = mask.get(i);
            if (flag == 1) return "meld-" + seat + "-" + group + "-" + slot;
            if (flag != 3 && flag != 4) slot++;
        }
        return null;
    }

    /** X offset along the river row, reserving full HEIGHT width for sideways Riichi discards. */
    public static float riverAlong(List<Boolean> sideways, int index) {
        float s = TileGeometry.RIVER_SCALE;
        int cols = TileGeometry.RIVER_COLUMNS;
        float uprightPitch = (TileGeometry.WIDTH + TileGeometry.GAP) * s;
        int rowStart = (index / cols) * cols;
        float cursor = -2.5f * uprightPitch - (TileGeometry.WIDTH * s) / 2f;
        for (int i = rowStart; i < index; i++) {
            boolean side = i < sideways.size() && Boolean.TRUE.equals(sideways.get(i));
            cursor += (TileGeometry.flatWidth(side) + TileGeometry.GAP) * s;
        }
        boolean currentSide = index < sideways.size() && Boolean.TRUE.equals(sideways.get(index));
        return cursor + (TileGeometry.flatWidth(currentSide) * s) / 2f;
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

    public static TableScene.Tile sichuanWinTile(int seat, int index, int face, boolean selfDraw) {
        var slot = flower(seat, index, face);
        return new TableScene.Tile("sichuan-win-" + seat, seat, face, slot.x(), slot.y(), slot.z(),
                slot.yaw(), false, false, selfDraw ? 90 : -90, slot.scale());
    }
}
