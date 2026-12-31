package cn.satori.mahjong.protocol;

import cn.satori.mahjong.protocol.TableScene.Tile;
import java.util.*;

/** Match visible physical copies across two world snapshots. Input/hover still use current indices. */
public final class ObserverHand {
    private ObserverHand() {}

    public static boolean isHand(Tile tile) {
        return tile.key().startsWith("world-hand-");
    }

    public static List<Integer> displayOrder(List<Integer> hand, List<Integer> layoutOrder,
            boolean separateDraw, boolean autoSort) {
        if (layoutOrder.size() == hand.size() && new HashSet<>(layoutOrder).size() == layoutOrder.size()
                && layoutOrder.stream().allMatch(index -> index >= 0 && index < hand.size())) {
            return layoutOrder;
        }
        var order = new ArrayList<Integer>(hand.size());
        for (int i = 0; i < hand.size(); i++) order.add(i);
        if (autoSort) {
            int limit = Math.max(0, hand.size() - (separateDraw ? 1 : 0));
            order.subList(0, limit).sort(Comparator.comparingInt(i -> normal(hand.get(i))));
        }
        return order;
    }

    private static int normal(int tile) {
        return switch (tile) {
            case 105 -> 15;
            case 205 -> 25;
            case 305 -> 35;
            default -> tile;
        };
    }

    private record Copy(int seat, int id, int face) {}
    private record Face(int seat, int face) {}

    public static Map<String, Tile> sources(List<Tile> before, Map<String, Integer> oldIds,
            List<Tile> after, Map<String, Integer> ids) {
        Map<Copy, Tile> indexed = new HashMap<>();
        Map<Face, Deque<Tile>> legacy = new HashMap<>();
        for (var tile : before) {
            if (!isHand(tile)) continue;
            Integer id = oldIds.get(tile.key());
            if (id != null) indexed.put(new Copy(tile.seat(), id, tile.face()), tile);
            else legacy.computeIfAbsent(new Face(tile.seat(), tile.face()), k -> new ArrayDeque<>()).add(tile);
        }
        Map<String, Tile> sources = new HashMap<>();
        for (var tile : after) {
            if (!isHand(tile)) continue;
            Integer id = ids.get(tile.key());
            Tile origin;
            if (id != null) origin = indexed.get(new Copy(tile.seat(), id, tile.face()));
            else {
                // Older hosts have no copy IDs. Consume duplicate faces in their previous visual order.
                var queue = legacy.get(new Face(tile.seat(), tile.face()));
                origin = queue == null ? null : queue.poll();
            }
            if (origin != null) sources.put(tile.key(), origin);
        }
        return sources;
    }
}
