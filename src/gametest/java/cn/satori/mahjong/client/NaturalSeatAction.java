package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;
import com.google.gson.JsonObject;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;

/** Follow one actual offer from native buttons to its committed local-server action. */
final class NaturalSeatAction {
    private final String kind;
    private final JsonObject proof = new JsonObject();
    private final boolean riichi;
    private int viewer = -1, initialScore, initialSticks, offerAt = -1, pressAt = -1, acceptedAt = -1, clip;
    private String clickedTile;
    private boolean meld, accepted, complete;

    NaturalSeatAction(String kind, JsonObject record) {
        this.kind = kind;
        riichi = kind.equals("riichi");
        proof.addProperty("kind", kind);
        record.add("natural_action", proof);
    }

    void packet(JsonObject packet) {
        if (accepted) return;
        var state = packet.getAsJsonObject("game_info");
        if (state != null && state.has("view_player_index")) {
            viewer = state.get("view_player_index").getAsInt();
            initialSticks = state.has("riichi_sticks") ? state.get("riichi_sticks").getAsInt() : 0;
            for (var r : state.getAsJsonArray("players_info")) {
                var seat = r.getAsJsonObject();
                if (seat.get("player_index").getAsInt() == viewer) initialScore = seat.get("score").getAsInt();
            }
        }
        if (pressAt < 0) return;
        var event = packet.getAsJsonObject("do_action_info");
        if (event != null && !SalasasaClient.flag(event, "is_claim")
                && event.get("action_player").getAsInt() == viewer) {
            for (var raw : event.getAsJsonArray("action_list")) {
                String action = raw.getAsString();
                if (!riichi && (Set.of("pon", "peng").contains(action) || action.startsWith("chi_"))) {
                    if (!event.has("combination_mask")) throw new AssertionError("Committed claim has no public meld");
                    proof.add("public_meld", event.deepCopy());
                    meld = true;
                }
                if (clickedTile != null && !proof.has("public_discard") && Set.of("cut", "riichi_cut").contains(action)) {
                    int tile = event.get("cut_tile").getAsInt();
                    if (!clickedTile.equals(PlayBoard.label(tile))) throw new AssertionError("Native declaration selected a different tile");
                    if (riichi && !SalasasaClient.flag(event, "is_riichi_horizontal")) throw new AssertionError("Riichi discard did not turn sideways");
                    proof.add("public_discard", event.deepCopy());
                    if (!riichi && meld) accepted = true;
                }
            }
        }
        var tags = packet.getAsJsonObject("refresh_player_tag_list_info");
        if (riichi && tags != null && tags.has("riichi_accepted_player_index")
                && tags.get("riichi_accepted_player_index").getAsInt() == viewer) {
            int score = tags.getAsJsonObject("player_to_score").get(Integer.toString(viewer)).getAsInt();
            int sticks = tags.get("riichi_sticks").getAsInt();
            if (score != initialScore - 1000 || sticks != initialSticks + 1 || !proof.has("public_discard"))
                throw new AssertionError("Declared riichi deposit disagrees with authoritative scores");
            proof.addProperty("score_before", initialScore);
            proof.addProperty("score_after", score);
            proof.addProperty("sticks_before", initialSticks);
            proof.addProperty("sticks_after", sticks);
            accepted = true;
        }
    }

    boolean step(Minecraft mc, int view, int tick, BiConsumer<Minecraft,String> photo) {
        if (accepted) {
            if (acceptedAt < 0) acceptedAt = tick;
            if (tick - acceptedAt >= 12) {
                photo.accept(mc, kind + "-accepted");
                proof.addProperty("accepted", true);
                complete = true;
            }
        }
        var buttons = SalasasaClientCapture.buttons(mc).stream().filter(b -> b.active).toList();
        var offer = buttons.stream().filter(b -> {
            String label = b.getMessage().getString();
            return riichi ? label.equals(PlatformText.tr("salasasa.ui.riichi")) :
                    label.startsWith("吃") || label.equals(PlatformText.tr("salasasa.ui.pung"));
        }).findFirst();
        if (pressAt < 0 && offer.isEmpty()) return false;
        if (offerAt < 0) {
            offerAt = tick;
            proof.addProperty("seat", view);
        }
        if (clip < 100) photo.accept(mc, kind + "-frame-" + String.format(java.util.Locale.ROOT,"%03d",clip++));
        if (pressAt < 0) {
            if (tick - offerAt < 5) return true;
            Button chosen = offer.orElseThrow();
            proof.addProperty("button", chosen.getMessage().getString());
            photo.accept(mc, kind + "-offered");
            pressAt = tick;
            SalasasaClientCapture.press(mc, chosen);
            return true;
        }
        if (clickedTile == null && (riichi || meld) && tick - pressAt >= 12) {
            var hand = buttons.stream().filter(b -> b.getY() == mc.screen.height - 24).findFirst();
            if (hand.isPresent()) {
                Button button = hand.get();
                clickedTile = button.getMessage().getString();
                proof.addProperty("clicked_discard", clickedTile);
                photo.accept(mc, kind + "-choose-discard");
                SalasasaClientCapture.press(mc, button);
            }
        }
        if (tick - pressAt > 180 && !accepted) throw new AssertionError("Native " + kind + " lacked a public commitment: " + proof);
        return true;
    }

    boolean finished() { return complete; }
}
