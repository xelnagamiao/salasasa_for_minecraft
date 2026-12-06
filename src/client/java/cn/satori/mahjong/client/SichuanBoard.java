package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.satori.mahjong.protocol.CloudView;
import cn.satori.mahjong.protocol.TableDice;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** A single authorized seat's exchange and void-suit projection. */
final class SichuanBoard {
    static final String EXCHANGE = "xueliu_exchange_three";
    private static final List<String> SUITS = List.of("characters", "dots", "bamboo");

    static String suit(int index) {
        return tr("salasasa.tile.suit." + SUITS.get(index));
    }
    final Set<Integer> selected = new LinkedHashSet<>();
    String subRule = "", phase = "", message = "";
    private List<Integer> dice = List.of();
    private long diceAt;
    private int exchangeTick = -1;

    void reset(String rule) {
        subRule = rule;
        phase = message = "";
        selected.clear();
        dice = List.of();
        exchangeTick = -1;
    }

    boolean selectable(List<Integer> hand, int index) {
        if (index < 0 || index >= hand.size()) return false;
        if (selected.contains(index)) return true;
        return selected.size() < 3 && hand.get(index) > 0
                && (selected.isEmpty() || hand.get(selected.iterator().next()) / 10 == hand.get(index) / 10);
    }

    void toggle(List<Integer> hand, int index) {
        if (!selectable(hand, index)) return;
        if (!selected.remove(index)) selected.add(index);
    }

    List<Integer> submission(List<Integer> hand) {
        return selected.size() == 3 ? selected.stream().map(hand::get).toList() : List.of();
    }

    void roll(List<Integer> values, long now) {
        if (values.size() == 2 && values.stream().allMatch(d -> d >= 1 && d <= 6)) {
            dice = List.copyOf(values);
            diceAt = now;
            message = tr("salasasa.ui.exchange_dice") + values.get(0) + " · " + values.get(1);
        }
    }

    List<TableDice.Die> dice(int dealer, long now) {
        return dice.isEmpty() ? List.of() : TableDice.sample(dealer, dice, 1.45f + (now - diceAt) / 1.0e9f);
    }

    private static List<Integer> sourcePositions(List<Integer> outgoing, List<Integer> hand,
                                                 List<Integer> displayOrder) {
        var positions = new ArrayList<Integer>();
        for (int tile : outgoing) {
            int position = -1;
            for (int i = 0; i < displayOrder.size(); i++)
                if (!positions.contains(i) && hand.get(displayOrder.get(i)) == tile) {
                    position = i;
                    break;
                }
            if (position < 0) return List.of();
            positions.add(position);
        }
        return positions;
    }

    JsonObject animate(int tick, int direction, int viewer, List<List<Integer>> outgoing,
                       List<List<Integer>> hands, List<List<Integer>> displayOrders) {
        if (tick == exchangeTick || direction < 1 || direction > 3 || outgoing.get(viewer).size() != 3)
            return null;
        var positions = new ArrayList<List<Integer>>();
        for (int seat = 0; seat < 4; seat++) {
            var batch = outgoing.get(seat);
            var order = displayOrders.get(seat);
            if (batch.isEmpty()) {
                // A ranked opponent's selection is private. Only use anonymous source slots.
                var hand = hands.get(seat);
                positions.add(java.util.stream.IntStream.range(0, order.size())
                        .filter(i -> hand.get(order.get(i)) <= 0).limit(3).boxed().toList());
            } else positions.add(sourcePositions(batch, hands.get(seat), order));
            if (positions.get(seat).size() != 3) return null;
        }
        exchangeTick = tick;
        dice = List.of();
        selected.clear();
        message = switch (direction) {
            case 1 -> tr("salasasa.ui.exchange_three_pass_right");
            case 2 -> tr("salasasa.ui.exchange_three_pass_across");
            default -> tr("salasasa.ui.exchange_three_pass_left");
        };
        var event = new JsonObject();
        event.addProperty("type", "exchange_three_completed");
        event.addProperty("direction", direction);
        event.addProperty("pending_snapshot", true);
        var sources = new JsonArray();
        var batches = new JsonArray();
        for (int seat = 0; seat < 4; seat++) {
            var source = new JsonArray();
            var batch = new JsonArray();
            var tiles = outgoing.get(seat);
            for (int i = 0; i < 3; i++) {
                source.add(positions.get(seat).get(i));
                batch.add(tiles.isEmpty() ? "?" : CloudView.tileName(PlayBoard.face(tiles.get(i))));
            }
            sources.add(source);
            batches.add(batch);
        }
        // Recipients learn the new faces only when the server sends their replacement hand.
        for (int seat = 0; seat < 4; seat++)
            for (int position : positions.get(seat))
                hands.get(seat).set(displayOrders.get(seat).get(position), 0);
        event.add("source_indices", sources);
        event.add("exchanges", batches);
        return event;
    }
}
