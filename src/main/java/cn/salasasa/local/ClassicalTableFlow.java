package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Opening declarations and pairwise fu settlement unique to Classical Mahjong. */
final class ClassicalTableFlow {
    private final LocalMatch table;
    private int openingSeat;
    private boolean opening;

    ClassicalTableFlow(LocalMatch table) {
        this.table = table;
    }

    void begin() {
        openingSeat = -1;
        opening = true;
        advanceOpening();
    }

    boolean accept(String action) {
        if (!opening) return false;
        switch (action) {
            case "pass" -> advanceOpening();
            case "jiuzhongjiupai" -> {
                opening = false;
                table.drawEnd("jiuzhongjiupai");
            }
            case "hu_self" -> {
                opening = false;
                var winner = table.seats.get(openingSeat);
                settle(winner, 0, -1, obj("base", 300, "fu", 0, "names", List.of("国士无双"), "fu_names", List.of()));
            }
            default -> throw new IllegalArgumentException("无效的开局选项");
        }
        return true;
    }

    private void advanceOpening() {
        while (++openingSeat < table.playerCount) {
            var player = table.seats.get(openingSeat);
            var choices = openingChoices(player.hand);
            if (choices.isEmpty()) continue;
            table.turn = openingSeat;
            table.window(LocalMatch.Phase.HAND);
            table.ask(player, choices, obj("classical_opening", true));
            return;
        }
        opening = false;
        table.draw(0, "deal_tile");
    }

    static List<String> openingChoices(List<Integer> hand) {
        if (hand.size() != 13) return List.of();
        var unique = new HashSet<>(hand);
        var sorted = unique.stream().filter(tile -> tile < 40).sorted().toList();
        boolean disconnected = unique.size() == 13;
        for (int i = 1; i < sorted.size() && disconnected; i++) {
            int left = sorted.get(i - 1), right = sorted.get(i);
            if (left / 10 == right / 10 && right - left <= 2) disconnected = false;
        }
        boolean nine = unique.stream().filter(tile -> tile >= 41 || tile % 10 == 1 || tile % 10 == 9).count() >= 9;
        if (disconnected && nine) return List.of("hu_self", "jiuzhongjiupai", "pass");
        if (disconnected) return List.of("hu_self", "pass");
        return nine ? List.of("jiuzhongjiupai", "pass") : List.of();
    }

    void settle(TablePlayer winner, int tile, int discarder, JsonObject evaluation) {
        int index = table.seats.indexOf(winner);
        table.lastWinner = index;
        int total = num(evaluation, "base", 0);
        var fu = new int[table.playerCount];
        var fuNames = new JsonObject();
        var fans = new JsonObject();
        for (int i = 0; i < table.playerCount; i++) {
            String key = Integer.toString(i);
            if (i == index) {
                fu[i] = total;
                fuNames.add(key, evaluation.get("fu_names"));
                fans.add(key, evaluation.get("names"));
                continue;
            }
            var seat = table.seats.get(i);
            var melds = LocalScoring.scoringMelds(obj("masks", seat.melds).getAsJsonArray("masks"), new ArrayList<>());
            var detail = ClassicalScoring.losingFu(seat.hand, melds, i + 41);
            fu[i] = detail.value();
            fuNames.add(key, obj("list", detail.names()).get("list"));
            fans.add(key, obj("list", List.of()).get("list"));
        }
        var deltas = ClassicalScoring.settle(index, table.dealer, fu);
        table.adjust(deltas);
        var hand = new ArrayList<>(winner.hand);
        if (discarder >= 0) hand.add(tile);
        String outcome = discarder < 0 ? "hu_self" : switch (Math.floorMod(index - discarder, table.playerCount)) {
            case 1 -> "hu_first";
            case 2 -> "hu_second";
            default -> "hu_third";
        };
        table.result(obj("hu_class", outcome, "hepai_player_index", index,
                "hepai_tile", tile, "ron_discarder_index", discarder, "is_qianggang", table.rob,
                "hepai_player_hand", hand, "hepai_player_combination_mask", winner.melds,
                "hu_score", total, "hu_fan", evaluation.get("names"),
                "classical_base_fu", evaluation.get("fu"), "classical_fu", table.deltaMap(fu),
                "classical_fu_types", fuNames, "classical_fans", fans,
                "score_changes", table.deltaMap(deltas)), null);
        table.finishRound("win");
    }
}
