package cn.satori.mahjong.protocol;

import com.google.gson.*;

import java.util.*;

/** Physical slots supplied by Rust; this class contains no wall-opening rules. */
public final class TableWall {
    public record Deal(int seat, int index, int slot, int packet) {}

    public record Indicator(int slot, int face) {}

    final boolean counted;
    public final int roller;
    public final boolean dealing;
    public final List<Integer> dice, remaining, deadWall;
    public final List<Deal> deal;
    public final List<Indicator> indicators;
    public final int firstDraw;
    private final JsonArray drawn;

    public final int rinshanSlot;

    TableWall(JsonObject raw) {
        this(raw, false);
    }

    TableWall(JsonObject raw, boolean riichi) {
        counted=false;
        roller = raw.get("roller").getAsInt();
        dealing = raw.get("dealing").getAsBoolean();
        dice = ints(raw.getAsJsonArray("dice"));
        remaining = ints(raw.getAsJsonArray("remaining"));
        deadWall = ints(raw.getAsJsonArray("dead_wall"));
        firstDraw = raw.get("first_draw").getAsInt();
        drawn = raw.getAsJsonArray("drawn_slots").deepCopy();
        var deals = new ArrayList<Deal>();
        for (var e : raw.getAsJsonArray("deal")) {
            var d = e.getAsJsonObject();
            deals.add(
                    new Deal(
                            d.get("seat").getAsInt(),
                            d.get("index").getAsInt(),
                            d.get("slot").getAsInt(),
                            d.get("packet").getAsInt()));
        }
        deal = List.copyOf(deals);
        var markers = new ArrayList<Indicator>();
        for (var e : raw.getAsJsonArray("indicators")) {
            var d = e.getAsJsonObject();
            markers.add(new Indicator(d.get("slot").getAsInt(), d.get("face").getAsInt()));
        }
        indicators = List.copyOf(markers);
        // Satori's break can be on any side. The initial indicator is two stacks in
        // from the end, even after the dead wall has been replenished by a kan.
        int end = riichi && !indicators.isEmpty() ? Math.floorMod(cn.satori.mahjong.Java17Compat.first(indicators).slot() - 4, 136) : -1;
        rinshanSlot = deadWall.contains(end) && remaining.contains(end) ? end : -1;
        if (roller < 0
                || roller > 3
                || dice.size() != 2
                || dice.stream().anyMatch(v -> v < 1 || v > 6)
                || deal.size() != 52
                || new HashSet<>(remaining).size() != remaining.size()
                || remaining.stream().anyMatch(v -> v < 0 || v > 135)
                || drawn.size() != 4) throw new IllegalArgumentException("invalid_wall_display");
    }

    /** Cosmetic slot allocation for protocols that expose only a wall count. No tile identities are inferred. */
    public static TableWall counted(int count) {
        int size = Math.clamp(count, 0, 136);
        return new TableWall(java.util.stream.IntStream.range(0, size).boxed().toList(), Math.min(135, size), false, 4, 136, 13, false);
    }

    public static TableWall projected(List<Integer> slots, int drawnSlot) {
        return projected(slots, drawnSlot, 4);
    }

    public static TableWall projected(List<Integer> slots, int drawnSlot, int players) {
        return projected(slots, drawnSlot, players, false);
    }

    public static TableWall projected(List<Integer> slots, int drawnSlot, int players, boolean riichi) {
        return new TableWall(List.copyOf(slots), drawnSlot, true, players, players == 3 ? 108 : 136, 13, riichi);
    }

    public static TableWall projectedHongque(List<Integer> slots, int drawnSlot) {
        return new TableWall(List.copyOf(slots), drawnSlot, true, 4, 126, 11, false);
    }

    private TableWall(List<Integer> slots, int drawnSlot, boolean upperFirst, int players, int initialCount, int handSize, boolean riichi) {
        rinshanSlot = riichi && slots.contains(0) ? 0 : -1;
        counted=true;
        roller=0;
        dealing=false;
        dice=List.of(1,1);
        deadWall=List.of();
        indicators=List.of();
        remaining=slots;
        var opening=new ArrayList<Deal>();
        int slot = initialCount - 1;
        for (int packet=0;packet < players * ((handSize + 3) / 4);packet++) {
            int seat=packet % players;
            int start=packet / players * 4;
            for(int index=start;index<Math.min(handSize,start+4);index++) {
                opening.add(new Deal(seat, index, upperFirst ? slot ^ 1 : slot, packet));
                slot--;
            }
        }
        deal=List.copyOf(opening);
        firstDraw=upperFirst ? slot ^ 1 : slot;
        drawn=new JsonArray();
        for(int seat=0;seat < players; seat++) drawn.add(drawnSlot);
    }

    private static List<Integer> ints(JsonArray values) {
        var result = new ArrayList<Integer>();
        values.forEach(v -> result.add(v.getAsInt()));
        return List.copyOf(result);
    }

    public TableScene.Tile tile(int slot) {
        return slot == rinshanSlot && slot >= 0 ? Rinshan.tile(slot, 1f) : TableLayout.wall(slot, 0);
    }

    public int drawnSlot(int seat) {
        if (drawn.get(seat).isJsonNull()) throw new IllegalArgumentException("missing_draw_slot");
        return drawn.get(seat).getAsInt();
    }
}
