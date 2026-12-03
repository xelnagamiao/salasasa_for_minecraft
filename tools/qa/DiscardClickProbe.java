package cn.satori.mahjong.client;

import com.google.gson.JsonObject;
import java.lang.reflect.*;
import java.util.*;

/** Calls the release PlayBoard click path with a recording transport. No game window is created. */
public final class DiscardClickProbe {
    private final SalasasaClient transport = new SalasasaClient();
    private final PlayBoard board = new PlayBoard(transport);
    private final Field seats = field(PlayBoard.class, "seats");
    private final Method choose;

    public DiscardClickProbe() throws ReflectiveOperationException {
        choose = PlayBoard.class.getDeclaredMethod("chooseHand", int.class);
        choose.setAccessible(true);
    }

    private static Field field(Class<?> type, String name) {
        try {
            var f = type.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void set(Object target, String name, Object value) throws IllegalAccessException {
        field(target.getClass(), name).set(target, value);
    }

    public JsonObject click(String channel, String gameId, int actor, boolean drawn, boolean stick,
                            int missing, List<Integer> hand, JsonObject ask, int rawIndex,
                            boolean sort, int prefix, boolean riichi, boolean online) throws Exception {
        transport.online = online;
        transport.sent = null;
        board.id = gameId;
        board.viewer = actor;
        Object seat = ((Object[]) seats.get(board))[actor];
        set(seat, "hand", List.copyOf(hand));
        set(seat, "draw", drawn);
        set(seat, "stick", stick);
        set(seat, "missingSuit", missing);
        set(seat, "sortedPrefix", prefix);
        set(board, "channel", channel);
        set(board, "tick", ask.get("action_tick").getAsInt());
        set(board, "choosingRiichi", riichi);
        set(board, "ask", ask);
        set(board, "options", ask.getAsJsonArray("action_list").asList().stream()
                .map(v -> v.getAsString()).toList());
        set(board, "autoSort", sort);
        choose.invoke(board, rawIndex);
        return transport.sent;
    }
}
