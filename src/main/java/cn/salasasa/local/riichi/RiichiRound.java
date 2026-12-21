package cn.salasasa.local.riichi;

import static cn.salasasa.local.riichi.RiichiHand.*;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

public final class RiichiRound {
    private RiichiRound() {}

    private static final Set<String> ABORTS =
            Set.of(
                    "jiuzhongjiupai",
                    "four_wind_abort",
                    "four_kan_abort",
                    "four_riichi_abort",
                    "three_ron_abort");

    public static boolean nineTerminals(List<Integer> hand, boolean firstTurn, JsonObject config) {
        return firstTurn
                && hand.size() == 14
                && flag(detail(config, "kyuushu_abort"), "kyuushu_abort", true)
                && hand.stream()
                                .map(HandShape::normal)
                                .filter(RiichiHand::terminalOrHonor)
                                .distinct()
                                .count()
                        >= 9;
    }

    public static boolean fourWinds(
            List<List<Integer>> originalRivers, boolean hasCalls, JsonObject config) {
        if (hasCalls
                || !flag(detail(config, "four_winds_abort"), "four_winds_abort", true)
                || originalRivers.size() != 4
                || originalRivers.stream().anyMatch(r -> r.size() != 1)) return false;
        int t = cn.satori.mahjong.Java17Compat.first(cn.satori.mahjong.Java17Compat.first(originalRivers));
        return t >= 41 && t <= 44 && originalRivers.stream().allMatch(r -> cn.satori.mahjong.Java17Compat.first(r) == t);
    }

    public static boolean fourKans(int[] kongCounts, JsonObject config) {
        return flag(detail(config, "four_kan_abort"), "four_kan_abort", true)
                && (kongCounts.length == 3 || kongCounts.length == 4)
                && Arrays.stream(kongCounts).sum() >= 4
                && Arrays.stream(kongCounts).filter(i -> i > 0).count() > 1;
    }

    public static boolean mayDeclareKan(int[] kongCounts, int liveTiles) {
        return liveTiles > 0 && (kongCounts.length == 3 || kongCounts.length == 4) && Arrays.stream(kongCounts).sum() < 4;
    }

    public static boolean fourRiichi(boolean[] declared, JsonObject config) {
        return flag(detail(config, "four_riichi_abort"), "four_riichi_abort", true)
                && declared.length == 4
                && declared[0]
                && declared[1]
                && declared[2]
                && declared[3];
    }

    public static JsonObject ronClaims(List<Integer> claims, int discarder, JsonObject config) {
        var ordered =
                claims.stream()
                        .distinct()
                        .filter(i -> i >= 0 && i < 4 && i != discarder)
                        .sorted(Comparator.comparingInt(i -> Math.floorMod(i - discarder, 4)))
                        .toList();
        String mode = string(config, "hepai_way", "multi_ron");
        boolean abort = ordered.size() == 3 && mode.equals("three_ron_abort");
        var j = new JsonObject();
        j.addProperty("abort", abort);
        j.add(
                "winners",
                json(
                        abort
                                ? List.of()
                                : mode.equals("head_bump") && !ordered.isEmpty()
                                        ? List.of(cn.satori.mahjong.Java17Compat.first(ordered))
                                        : ordered));
        return j;
    }

    /** Update passed-ron furiten. An intervening call cannot independently clear it. */
    public record FuritenState(boolean temporary, boolean drawn, boolean riichiPass) {
        public FuritenState pass(boolean declared) {
            return declared
                    ? new FuritenState(temporary, drawn, true)
                    : new FuritenState(true, false, riichiPass);
        }

        public FuritenState draw(JsonObject config) {
            boolean clear =
                    string(detail(config, "furiten_clear"), "furiten_clear", "discard")
                            .equals("draw");
            return new FuritenState(temporary && !clear, temporary && !clear, riichiPass);
        }

        public FuritenState discard(JsonObject config) {
            boolean clear =
                    drawn
                            && string(detail(config, "furiten_clear"), "furiten_clear", "discard")
                                    .equals("discard");
            return new FuritenState(temporary && !clear, false, riichiPass);
        }
    }

    /**
     * Pass the caller's masks including the newly made pon or open kan. The returned dictionary is
     * owned by the winner.
     */
    public static JsonObject recordPao(
            JsonObject current,
            JsonArray masks,
            int tile,
            int discarder,
            boolean openKong,
            JsonObject config) {
        JsonObject result = current.deepCopy();
        if (!flag(detail(config, "pao"), "pao", true)) return result;
        JsonObject sample = new JsonObject();
        sample.add("melds", masks);
        var hand = new RiichiHand(sample);
        if (!hand.valid) return result;
        var sets = hand.melds.stream().filter(g -> !g.sequence()).map(Group::tile).toList();
        if (tile >= 45 && tile <= 47 && sets.containsAll(List.of(45, 46, 47)) && !result.has("大三元"))
            result.addProperty("大三元", discarder);
        if (tile >= 41
                && tile <= 44
                && sets.containsAll(List.of(41, 42, 43, 44))
                && !result.has("大四喜")) result.addProperty("大四喜", discarder);
        if (openKong
                && flag(detail(config, "pao_suukantsu"), "pao_suukantsu", false)
                && hand.melds.stream().filter(g -> g.kind() == Kind.KONG).count() == 4
                && !result.has("四杠子")) result.addProperty("四杠子", discarder);
        return result;
    }

    /**
     * Both round and dealer describe the hand that just ended; four scores remain in original seat
     * order.
     */
    public static JsonObject advance(
            String outcome,
            int dealer,
            List<Integer> winners,
            List<Integer> tenpai,
            int round,
            int honba,
            int[] scores,
            JsonObject config) {
        int players = scores.length;
        if (dealer < 0 || dealer >= players || (players != 3 && players != 4) || round < 1)
            throw new IllegalArgumentException("Invalid round state");
        boolean abort = ABORTS.contains(outcome),
                draw = outcome.equals("ryuukyoku"),
                chombo = outcome.equals("cuohe");
        boolean repeat =
                abort
                        || chombo
                        || (!draw && winners.contains(dealer))
                        || (draw
                                && tenpai.contains(dealer)
                                && flag(detail(config, "tenpai_renchan"), "tenpai_renchan", true));
        int after = repeat ? round : round + 1;
        int nextHonba =
                flag(detail(config, "honba_enabled"), "honba_enabled", true) && (repeat || draw)
                        ? honba + 1
                        : 0;
        // Chombo restarts this hand and restores its counters.
        if (chombo) nextHonba = honba;
        boolean end = flag(config, "open_tobi", true) && Arrays.stream(scores).anyMatch(v -> v < 0);
        int length = number(config, "gameround", number(config, "game_round", 2));
        int scheduled = length * players;
        if (!end && !abort && !chombo && (after > scheduled || (after == scheduled && repeat))) {
            int target = number(detail(config, "target_score"), "target_score", 0);
            if (target == 0) target = number(config, "starting_score", 25000) * 6 / 5;
            int leader = 0;
            for (int i = 1; i < players; i++) if (scores[i] > scores[leader]) leader = i;
            if (repeat) {
                String yame = draw ? "tenpai_yame" : "agari_yame";
                end =
                        flag(detail(config, yame), yame, true)
                                && leader == dealer
                                && scores[dealer] >= target;
            } else if (length >= 4 || !flag(config, "open_xiru", true)) end = after > scheduled;
            else {
                int max = number(detail(config, "extension_rounds"), "extension_rounds", players);
                end = scores[leader] >= target || (max > 0 && after > scheduled + max);
            }
        }
        JsonObject result = new JsonObject();
        result.addProperty("end", end);
        result.addProperty("renchan", repeat);
        result.addProperty("round", after);
        result.addProperty("honba", nextHonba);
        result.addProperty("dealer", repeat ? dealer : (dealer + 1) % players);
        return result;
    }

    /**
     * Current-round riichi sticks are refunded even when the match-point-only penalty is selected.
     */
    public static JsonObject chombo(int offender, int dealer, boolean[] paid, JsonObject config) {
        int[] changes = new int[paid.length];
        int refunded = 0;
        String mode = string(detail(config, "chombo_penalty"), "chombo_penalty", "fixed_9000");
        for (int i = 0; i < paid.length; i++) {
            if (i != offender) {
                int payment =
                        switch (mode) {
                            case "reverse_mangan" ->
                                    i == dealer || offender == dealer ? 4000 : 2000;
                            case "penalty_20000" -> 0;
                            default -> 3000;
                        };
                changes[i] += payment;
                changes[offender] -= payment;
            }
            if (paid[i]) {
                changes[i] += 1000;
                refunded++;
            }
        }
        JsonObject j = new JsonObject();
        j.add("changes", RiichiPoints.json(changes));
        j.addProperty("refunded", refunded);
        j.addProperty("resultPenalty", mode.equals("penalty_20000") ? 20 : 0);
        return j;
    }
}
