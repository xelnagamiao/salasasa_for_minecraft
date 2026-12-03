package cn.satori.mahjong.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;

/** Escape, right-click the same chair, and commit South's original pending action. */
final class SouthSeatReturnCapture {
    private final boolean enabled = Boolean.getBoolean("salasasa.qa.reopenSouth");
    private JsonObject latestAsk, receipt;
    private JsonArray originalHand;
    private int closedAt = -1, reopenedAt = -1;
    private int restoreFrame = -1;
    private String clicked;
    private boolean snapshot, sameAsk;
    private boolean committedSaved;

    JsonObject committedOnce() {
        if (committedSaved || receipt == null || !receipt.has("committed_tick")) return null;
        committedSaved = true;
        return receipt.deepCopy();
    }

    void packet(JsonObject packet) {
        if (!enabled) return;
        var ask = packet.getAsJsonObject("ask_hand_action_info");
        if (receipt != null && reopenedAt >= 0 && !sameAsk && ask != null) {
            receipt.add("last_seen_ask_player",ask.get("player_index"));
            receipt.add("last_seen_ask_tick",ask.get("action_tick"));
            receipt.add("last_seen_options",ask.get("action_list").deepCopy());
            receipt.addProperty("last_seen_has_hand",ask.has("local_hand_tiles"));
        }
        if (ask != null && ask.get("player_index").getAsInt() == 1 && ask.has("local_hand_tiles")
                && ask.getAsJsonArray("action_list").contains(new JsonPrimitive("cut"))) {
            latestAsk = ask;
            if (reopenedAt >= 0 && clicked == null && receipt != null) {
                int tick = ask.get("action_tick").getAsInt();
                if (tick != receipt.get("closed_ask_tick").getAsInt()
                        || !originalHand.equals(ask.getAsJsonArray("local_hand_tiles")))
                    throw new AssertionError("South's pending legal hand changed on chair reopen: expected "
                            + receipt.get("closed_ask_tick") + "/" + originalHand + ", got " + tick + "/" + ask.get("local_hand_tiles"));
                sameAsk = true;
                receipt.addProperty("reopened_ask_tick", tick);
                long remaining = ask.get("remaining_time_ms").getAsLong() + ask.get("step_remaining_ms").getAsLong();
                if (remaining >= receipt.get("initial_budget_ms").getAsLong())
                    throw new AssertionError("Reopening South renewed the original action budget");
                receipt.addProperty("reopened_budget_ms", remaining);
            }
        }
        if (reopenedAt < 0 || receipt == null) return;
        var state = packet.getAsJsonObject("game_info");
        if (clicked == null && state != null && state.has("players_info")) {
            receipt.add("reopened_snapshot_tick",state.get("action_tick"));
            for (var p : state.getAsJsonArray("players_info")) {
                var seat = p.getAsJsonObject();
                if (seat.has("hand_tiles") != (seat.get("player_index").getAsInt() == 1))
                    throw new AssertionError("Reopened South snapshot did not keep hand tiles private");
            }
            snapshot = true;
            receipt.addProperty("private_snapshot", true);
        }
        var action = packet.getAsJsonObject("do_action_info");
        if (clicked == null || receipt.has("committed_tick") || action == null
                || action.get("action_player").getAsInt() != 1
                || !action.getAsJsonArray("action_list").contains(new JsonPrimitive("cut"))) return;
        int tick = action.get("action_tick").getAsInt(), tile = action.get("cut_tile").getAsInt();
        if (tick != receipt.get("closed_ask_tick").getAsInt() + 1 || !PlayBoard.label(tile).equals(clicked))
            throw new AssertionError("South's public discard did not match the reopened native button");
        receipt.addProperty("committed_tick", tick);
        receipt.addProperty("committed_tile", tile);
    }

    boolean needsChair(Minecraft mc, int tick) {
        if (!enabled || closedAt < 0 || reopenedAt >= 0 || tick < closedAt + 5) return false;
        if (mc.screen instanceof SalasasaScreen) mc.screen.onClose();
        if (mc.screen != null) return false;
        reopenedAt = tick;
        receipt.addProperty("native_chair_click",true);
        return true;
    }

    boolean inspect(Minecraft mc, int viewer, int round, int firstDiscard, int tick,
                    Button cut, JsonObject evidence, BiConsumer<Minecraft, String> photo) {
        if (!enabled || viewer != 1 || firstDiscard < 0 || latestAsk == null || clicked != null) return false;
        if (closedAt < 0) {
            // Auto-replacement can legitimately advance a flower offer between Escape and the reply.
            // Start on a discard-only hand after that already-submitted replacement completes.
            if (latestAsk.getAsJsonArray("action_list").contains(new JsonPrimitive("buhua"))
                    || latestAsk.getAsJsonArray("local_hand_tiles").asList().stream()
                    .anyMatch(tile -> tile.getAsInt() >= 51 && tile.getAsInt() <= 58)) return true;
            receipt = new JsonObject();
            receipt.addProperty("round", round);
            receipt.addProperty("seat", viewer);
            receipt.addProperty("closed_ask_tick", latestAsk.get("action_tick").getAsInt());
            long bank = latestAsk.has("remaining_time_ms") ? latestAsk.get("remaining_time_ms").getAsLong()
                    : 1000L * latestAsk.get("remaining_time").getAsInt();
            long step = latestAsk.has("step_remaining_ms") ? latestAsk.get("step_remaining_ms").getAsLong()
                    : 1000L * latestAsk.get("step_remaining").getAsInt();
            receipt.addProperty("initial_budget_ms", bank + step);
            originalHand = latestAsk.getAsJsonArray("local_hand_tiles").deepCopy();
            evidence.add("south_return", receipt);
            closedAt = tick;
            photo.accept(mc, "south-before-close");
            mc.screen.onClose();
            return true;
        }
        if (!sameAsk || !snapshot) {
            if (tick > closedAt + 90) throw new AssertionError("Reopening chair did not restore South's private pending action: " + receipt);
            return true;
        }
        if (restoreFrame < 0) restoreFrame = tick;
        if (tick < restoreFrame + 4) return true;
        photo.accept(mc, "south-reopened-legal");
        clicked = cut.getMessage().getString();
        receipt.addProperty("clicked", clicked);
        SalasasaClientCapture.press(mc, cut);
        return true;
    }
}
