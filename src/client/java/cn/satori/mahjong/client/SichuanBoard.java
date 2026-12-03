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

    JsonObject animate(int tick, int direction, int viewer, List<Integer> outgoing,
                       List<Integer> hand, List<Integer> displayOrder) {
        if (tick == exchangeTick || direction < 1 || direction > 3 || outgoing.size() != 3) return null;
        var positions = new ArrayList<Integer>();
        for (int tile : outgoing) {
            int position = -1;
            for (int i = 0; i < displayOrder.size(); i++)
                if (!positions.contains(i) && hand.get(displayOrder.get(i)) == tile) {
                    position = i;
                    break;
                }
            if (position < 0) return null;
            positions.add(position);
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
        var sources = new JsonArray();
        var batches = new JsonArray();
        for (int seat = 0; seat < 4; seat++) {
            var source = new JsonArray();
            var batch = new JsonArray();
            for (int i = 0; i < 3; i++) {
                source.add(seat == viewer ? positions.get(i) : i);
                batch.add(seat == viewer ? CloudView.tileName(PlayBoard.face(outgoing.get(i))) : "?");
            }
            sources.add(source);
            batches.add(batch);
        }
        // Recipients learn the new faces only when the server sends their replacement hand.
        for (int position : positions) hand.set(displayOrder.get(position), 0);
        event.add("source_indices", sources);
        event.add("exchanges", batches);
        return event;
    }
}
