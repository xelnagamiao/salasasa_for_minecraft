package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene.Tile;
import cn.satori.mahjong.protocol.TileGeometry;
import java.util.ArrayList;
import java.util.List;

/** Display-only motion on an unchanged hand row. */
final class HandDragPreview {
    private static final long GAP_NS = 120_000_000L;
    private static final long REMOTE_NS = 55_000_000L;
    int index = -1;
    int slot;
    int revision;
    private long updated;
    private long gapStarted;
    private int previousSlot;
    private float fromOffset, fromDepth;
    float offset, depth;
    private boolean remote;

    void update(int index, int slot, int revision, float offset, float depth, boolean remote, long now) {
        boolean same = this.index == index && this.revision == revision;
        fromOffset = same && remote ? interpolate(fromOffset, this.offset, now - updated, REMOTE_NS) : offset;
        fromDepth = same && remote ? interpolate(fromDepth, this.depth, now - updated, REMOTE_NS) : depth;
        if (!same || this.slot != slot) {
            previousSlot = same ? this.slot : slot;
            gapStarted = now;
        }
        this.index = index;
        this.slot = slot;
        this.revision = revision;
        this.offset = offset;
        this.depth = depth;
        this.remote = remote;
        updated = now;
    }

    void clear() { index = -1; }

    boolean active(long now) {
        return index >= 0 && (!remote || now - updated <= 1_000_000_000L);
    }

    static Tile heldPose(Tile tile, float offset, float depth) {
        double yaw = Math.toRadians(tile.yaw());
        float rightX = (float) Math.cos(yaw), rightZ = -(float) Math.sin(yaw);
        float along = offset * TileGeometry.HAND_PITCH;
        float away = depth * TileGeometry.HAND_PITCH;
        return tile.pose(tile.x() + rightX * along - rightZ * away, tile.y() + .09f,
                tile.z() + rightZ * along + rightX * away, tile.yaw(), tile.pitch(), tile.face());
    }

    List<Tile> apply(List<Tile> tiles, int seat, String heldKey, boolean world, long now) {
        if (!active(now)) return tiles;
        var hand = new ArrayList<Integer>();
        int heldSlot = -1;
        String prefix = (world ? "world-hand-" : "hand-") + seat + "-";
        for (int i = 0; i < tiles.size(); i++) {
            var t = tiles.get(i);
            if (!t.key().startsWith(prefix)) continue;
            if (t.key().equals(heldKey)) heldSlot = hand.size();
            hand.add(i);
        }
        if (heldSlot < 0 || slot >= hand.size()) return tiles;
        var result = new ArrayList<>(tiles);
        var held = tiles.get(hand.get(heldSlot));
        double yaw = Math.toRadians(held.yaw());
        float rightX = (float) Math.cos(yaw), rightZ = -(float) Math.sin(yaw);
        for (int i = 0; i < hand.size(); i++) {
            int tileIndex = hand.get(i);
            var tile = tiles.get(tileIndex);
            if (i == heldSlot) {
                result.set(tileIndex, heldPose(tile, interpolate(fromOffset, offset, now - updated, REMOTE_NS),
                        interpolate(fromDepth, depth, now - updated, REMOTE_NS)));
            } else {
                int from = displace(i, heldSlot, previousSlot);
                int to = displace(i, heldSlot, slot);
                float distance = TileGeometry.HAND_PITCH * interpolate(from, to, now - gapStarted, GAP_NS);
                if (distance != 0) result.set(tileIndex, tile.pose(tile.x() + rightX * distance,
                        tile.y(), tile.z() + rightZ * distance, tile.yaw(), tile.pitch(), tile.face()));
            }
        }
        return result;
    }

    private static int displace(int index, int held, int gap) {
        if (held < index && index <= gap) return -1;
        if (gap <= index && index < held) return 1;
        return 0;
    }

    private static float interpolate(float from, float to, long time, long duration) {
        float t = Math.clamp(time / (float) duration, 0f, 1f);
        return from + (to - from) * t * t * (3 - 2 * t);
    }
}
