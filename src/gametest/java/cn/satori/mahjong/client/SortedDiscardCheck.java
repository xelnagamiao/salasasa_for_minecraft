package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Freeze a sorted hand, click a non-draw slot, and verify the committed tile and physical order. */
final class SortedDiscardCheck {
    int face = -1, rawIndex = -1, displayedIndex = -1, copies, previousRiver;
    boolean verified;
    private static final Field SEATS = field(PlayBoard.class, "seats");

    private static Field field(Class<?> type, String name) {
        try {
            Field f = type.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private record Seat(List<Integer> hand, List<Integer> river, boolean drawn) {
        static Seat read(PlayBoard board) {
            try {
                Object receiver = ((Object[]) SEATS.get(board))[board.viewer];
                Class<?> cls = receiver.getClass();
                return new Seat(
                        List.copyOf((List<Integer>) field(cls, "hand").get(receiver)),
                        List.copyOf((List<Integer>) field(cls, "river").get(receiver)),
                        field(cls, "draw").getBoolean(receiver));
            } catch (ReflectiveOperationException ex) {
                throw new AssertionError(ex);
            }
        }
    }

    boolean drive(Minecraft mc, SalasasaClient client) {
        if (verified) return false;
        var own = Seat.read(client.board);
        if (face >= 0) {
            if (client.message.contains("无效的弃牌"))
                throw new AssertionError("Server rejected actual displayed tile " + this);
            if (own.river.size() > previousRiver) {
                if (own.river.get(previousRiver) != face
                        || Collections.frequency(own.hand, face) != copies - 1)
                    throw new AssertionError(
                            "The server discarded a different tile " + this + " actual=" + own);
                verified = true;
            }
            return true;
        }
        var tiles =
                buttons(mc).stream()
                        .filter(b -> b.getY() == mc.screen.height - 24)
                        .sorted(Comparator.comparingInt(AbstractWidget::getX))
                        .toList();
        int size = own.hand.size();
        if (size < 5 || tiles.size() != size) return false;
        int handEnd = own.drawn ? size - 1 : size;
        for (boolean requirePair : new boolean[] {true, false})
            for (int i = 0; i < handEnd; i++) {
                var button = tiles.get(i);
                if (!button.active) continue;
                String name = button.getMessage().getString();
                int actual =
                        own.hand.stream()
                                .filter(t -> PlayBoard.label(t).equals(name))
                                .findFirst()
                                .orElse(-1);
                if (actual < 0 || actual == own.hand.getLast() || actual == own.hand.get(i))
                    continue;
                int count = Collections.frequency(own.hand, actual);
                if (requirePair && count < 2) continue;
                face = actual;
                displayedIndex = i;
                rawIndex = own.hand.indexOf(face);
                copies = count;
                previousRiver = own.river.size();
                String sort = net.minecraft.client.resources.language.I18n.get("salasasa.auto.sort");
                press(mc, buttons(mc).stream()
                        .filter(b -> b.getMessage().getString().equals("✓ " + sort))
                        .findFirst().orElseThrow());
                if (!Seat.read(client.board).hand.equals(own.hand))
                    throw new AssertionError("Turning off sorting changed the physical hand");
                var frozen = buttons(mc).stream()
                        .filter(b -> b.getY() == mc.screen.height - 24)
                        .sorted(Comparator.comparingInt(AbstractWidget::getX)).toList();
                if (!frozen.stream().map(b -> b.getMessage().getString()).toList()
                        .equals(tiles.stream().map(b -> b.getMessage().getString()).toList()))
                    throw new AssertionError("Turning off sorting moved the displayed tiles");
                press(mc, frozen.get(i));
                return true;
            }
        return false;
    }

    public String toString() {
        return "tile="
                + face
                + " displayed="
                + displayedIndex
                + " raw="
                + rawIndex
                + " copies="
                + copies
                + " riverBefore="
                + previousRiver
                + " verified="
                + verified;
    }
}
