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

    TableWall(JsonObject raw) {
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
        return new TableWall(java.util.stream.IntStream.range(0, size).boxed().toList(), Math.min(135, size), false);
    }

    public static TableWall projected(List<Integer> slots, int drawnSlot) {
        return new TableWall(List.copyOf(slots), drawnSlot, true);
    }

    private TableWall(List<Integer> slots, int drawnSlot, boolean upperFirst) {
        counted=true;
        roller=0;
        dealing=false;
        dice=List.of(1,1);
        deadWall=List.of();
        indicators=List.of();
        remaining=slots;
        var opening=new ArrayList<Deal>();
        int slot=135;
        for (int packet=0;packet<16;packet++) {
            int seat=packet%4;
            int start=packet/4*4;
            for(int index=start;index<Math.min(13,start+4);index++) {
                opening.add(new Deal(seat, index, upperFirst ? slot ^ 1 : slot, packet));
                slot--;
            }
        }
        deal=List.copyOf(opening);
        firstDraw=upperFirst ? slot ^ 1 : slot;
        drawn=new JsonArray();
        for(int seat=0;seat<4;seat++)drawn.add(drawnSlot);
    }

    private static List<Integer> ints(JsonArray values) {
        var result = new ArrayList<Integer>();
        values.forEach(v -> result.add(v.getAsInt()));
        return List.copyOf(result);
    }

    public int drawnSlot(int seat) {
        if (drawn.get(seat).isJsonNull()) throw new IllegalArgumentException("missing_draw_slot");
        return drawn.get(seat).getAsInt();
    }
}
