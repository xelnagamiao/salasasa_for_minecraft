package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/** The live kong ledger and two head-wall birds used by the MIL Hongzhong settlement. */
final class HongzhongTableFlow {
    private final LocalMatch table;
    private final List<JsonObject> kongs = new ArrayList<>();
    private final int[] paid = new int[4];

    HongzhongTableFlow(LocalMatch table) {
        this.table = table;
    }

    void opening() {
        kongs.clear();
        java.util.Arrays.fill(paid, 0);
        for (int batch = 0; batch < 3; batch++)
            for (var seat : table.seats)
                for (int tile = 0; tile < 4; tile++) seat.hand.add(table.wall.draw(false));
        var last = new ArrayList<Integer>();
        for (int tile = 0; tile < 5; tile++) last.add(table.wall.draw(false));
        cn.satori.mahjong.Java17Compat.first(table.seats).hand.add(cn.satori.mahjong.Java17Compat.first(last));
        cn.satori.mahjong.Java17Compat.first(table.seats).hand.add(cn.satori.mahjong.Java17Compat.last(last));
        cn.satori.mahjong.Java17Compat.first(table.seats).drawn = true;
        for (int i = 1; i < 4; i++) table.seats.get(i).hand.add(last.get(i));
    }

    void kong(TablePlayer player, String kind, int payer, JsonObject action) {
        int seat = table.seats.indexOf(player);
        boolean drawn = flag(action, "is_mo_gang", false);
        int[] deltas = HongzhongScoring.kongPayments(seat, kind, payer, drawn);
        for (int i = 0; i < paid.length; i++) paid[i] += deltas[i];
        var changes = table.deltaMap(deltas);
        kongs.add(obj("player", seat, "kind", kind, "tile", table.lastTile, "payer", payer,
                "drawn", drawn, "changes", changes));
        table.adjust(deltas);
        action.add("gang_score_changes", changes);
    }

    void win(TablePlayer winner, int tile, JsonObject score) {
        int seat = table.seats.indexOf(winner);
        table.lastWinner = seat;
        var birds = new ArrayList<Integer>();
        while (birds.size() < 2 && table.wall.remaining() > 0) birds.add(table.wall.draw(false));
        var deltas = HongzhongScoring.winPayments(seat, num(score, "base", 1), birds);
        table.adjust(deltas);
        var detail = settlement(birds, score);
        table.result(obj("hu_class", "hu_self", "hepai_player_index", seat, "hepai_tile", tile,
                "hepai_player_hand", winner.hand, "hepai_player_combination_mask", winner.melds,
                "hu_score", num(score, "fan", 0), "hu_fan", score.get("names"),
                "score_changes", table.deltaMap(deltas), "revealed_hands", revealedHands(), "hongzhong_info", detail), null);
        table.finishRound("win");
    }

    void draw(String reason) {
        int[] refund = new int[paid.length];
        for (int i = 0; i < paid.length; i++) refund[i] = -paid[i];
        table.adjust(refund);
        table.result(obj("hu_class", reason, "hepai_player_index", -1, "score_changes", table.deltaMap(refund),
                "revealed_hands", revealedHands(), "hongzhong_info", settlement(List.of(), null)), null);
        table.finishRound(reason);
    }

    private JsonObject revealedHands() {
        var hands = new JsonObject();
        for (int i = 0; i < table.playerCount; i++)
            hands.add(Integer.toString(i), obj("hand", table.seats.get(i).hand).get("hand"));
        return hands;
    }

    private JsonObject settlement(List<Integer> birds, JsonObject score) {
        var starts = new ArrayList<Integer>();
        var totals = new JsonObject();
        for (int i = 0; i < table.playerCount; i++) {
            var player = table.seats.get(i);
            starts.add(player.baseScore);
            totals.addProperty(Integer.toString(player.original), player.score - player.baseScore);
        }
        return obj("bird_tiles", birds, "bird_hits", HongzhongScoring.birdHits(birds),
                "detail", score, "kong_ledger", kongs, "start_scores", starts,
                "round_score_changes", totals);
    }
}
