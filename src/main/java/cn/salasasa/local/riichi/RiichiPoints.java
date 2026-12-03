package cn.salasasa.local.riichi;

import static cn.salasasa.local.riichi.RiichiHand.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class RiichiPoints {
    private RiichiPoints() {}

    private static int rounded(int points) {
        return (points + 99) / 100 * 100;
    }

    private static int base(int han, int fu, int units, JsonObject config) {
        if (han <= 0) return 0;
        if (units > 0) return 8000 * units;
        if (han >= 13) {
            String limit = string(detail(config, "kazoe_limit"), "kazoe_limit", "yakuman");
            return switch (limit) {
                case "sanbaiman" -> 6000;
                case "unlimited" -> 8000 * Math.min(6, han / 13);
                default -> 8000;
            };
        }
        if (han >= 11) return 6000;
        if (han >= 8) return 4000;
        if (han >= 6) return 3000;
        if (han >= 5) return 2000;
        int unrounded = fu * (1 << (2 + han));
        if (flag(detail(config, "kiriage_mangan"), "kiriage_mangan", false)
                && ((han == 4 && fu == 30) || (han == 3 && fu == 60))) return 2000;
        return Math.min(2000, unrounded);
    }

    static int ron(int fan, int fu, int units, boolean dealer, JsonObject config) {
        return rounded((dealer ? 6 : 4) * base(fan, fu, units, config));
    }

    static JsonObject cost(
            int fan,
            int fu,
            int units,
            boolean dealer,
            boolean self,
            int honba,
            int sticks,
            JsonObject config) {
        int base = base(fan, fu, units, config);
        int main = rounded(base * (self ? 2 : dealer ? 6 : 4));
        int additional = self ? rounded(base * (dealer ? 2 : 1)) : 0;
        int bonus = flag(detail(config, "honba_enabled"), "honba_enabled", true) ? honba * 100 : 0;
        JsonObject result = new JsonObject();
        result.addProperty("main", main);
        result.addProperty("additional", additional);
        result.addProperty("main_bonus", self ? bonus : bonus * 3);
        result.addProperty("additional_bonus", self ? bonus : 0);
        result.addProperty("kyoutaku_bonus", sticks * 1000);
        result.addProperty("total", main + 2 * additional + 3 * bonus + 1000 * sticks);
        return result;
    }

    /** Absolute Minecraft seat indices. A negative discarder denotes tsumo. */
    static JsonArray payments(
            JsonObject score,
            int winner,
            int discarder,
            int dealer,
            int honba,
            int sticks,
            JsonObject config) {
        int[] deltas = new int[4];
        if (!flag(score, "legal", false)) return json(deltas);
        if (winner < 0
                || winner >= 4
                || dealer < 0
                || dealer >= 4
                || discarder >= 4
                || discarder == winner)
            throw new IllegalArgumentException("Invalid riichi settlement seat");
        boolean self = discarder < 0;
        int units = number(score, "yakuman_multiplier", 0);
        var c =
                cost(
                        number(score, "fan", 0),
                        number(score, "fu", 0),
                        units,
                        dealer == winner,
                        self,
                        honba,
                        sticks,
                        config);
        for (int payer = 0; payer < 4; payer++) {
            if (payer == winner || (!self && payer != discarder)) continue;
            int payment =
                    (!self || payer == dealer)
                            ? c.get("main").getAsInt()
                            : c.get("additional").getAsInt();
            payment += c.get("main_bonus").getAsInt();
            deltas[payer] -= payment;
            deltas[winner] += payment;
        }
        deltas[winner] += 1000 * sticks;
        if (flag(detail(config, "pao"), "pao", true) && units > 0) {
            JsonObject liability = object(score, "pao_liability");
            JsonObject components = object(score, "yakuman_components");
            int remaining = units, first = -1;
            boolean all = string(detail(config, "pao_scope"), "pao_scope", "liable").equals("all");
            for (String name : liability.keySet()) {
                int liable = number(liability, name, -1);
                if (liable < 0
                        || liable >= 4
                        || liable == winner
                        || !components.has(name)
                        || remaining == 0) continue;
                int part = all ? remaining : Math.min(remaining, number(components, name, 0));
                if (first < 0) first = liable;
                remaining -= part;
                if (self) {
                    for (int payer = 0; payer < 4; payer++)
                        if (payer != winner)
                            deltas[payer] +=
                                    part * ((winner == dealer || payer == dealer) ? 16000 : 8000);
                    deltas[liable] -= part * (winner == dealer ? 48000 : 32000);
                } else {
                    int half = part * (winner == dealer ? 24000 : 16000);
                    deltas[discarder] += half;
                    deltas[liable] -= half;
                }
            }
            int bonus = c.get("main_bonus").getAsInt();
            if (first >= 0 && bonus > 0) {
                if (self) {
                    for (int i = 0; i < 4; i++) if (i != winner) deltas[i] += bonus;
                    deltas[first] -= 3 * bonus;
                } else if (string(detail(config, "pao_honba"), "pao_honba", "liable")
                        .equals("liable")) {
                    deltas[discarder] += bonus;
                    deltas[first] -= bonus;
                }
            }
        }
        int kanLiable = number(score, "daiminkan_pao_liable", -1);
        if (self
                && kanLiable >= 0
                && kanLiable < 4
                && kanLiable != winner
                && flag(detail(config, "pao_daiminkan_rinshan"), "pao_daiminkan_rinshan", false)) {
            for (int i = 0; i < 4; i++)
                if (i != kanLiable && i != winner && deltas[i] < 0) {
                    deltas[kanLiable] += deltas[i];
                    deltas[i] = 0;
                }
        }
        return json(deltas);
    }

    /**
     * Nagashi winners are the absolute seats whose unclaimed rivers contain only terminals/honors.
     */
    public static JsonArray drawPayments(
            List<Integer> tenpai, List<Integer> nagashi, int dealer, JsonObject config) {
        int[] delta = new int[4];
        if (!nagashi.isEmpty() && flag(detail(config, "nagashi_mangan"), "nagashi_mangan", true)) {
            for (int winner : nagashi)
                for (int i = 0; i < 4; i++)
                    if (i != winner) {
                        int p = winner == dealer || i == dealer ? 4000 : 2000;
                        delta[i] -= p;
                        delta[winner] += p;
                    }
        } else if (!tenpai.isEmpty() && tenpai.size() < 4) {
            String pool = string(detail(config, "noten_penalty"), "noten_penalty", "3000");
            int n = tenpai.size();
            if (pool.equals("fixed_gap_2000")) {
                for (int i = 0; i < 4; i++)
                    delta[i] = tenpai.contains(i) ? 500 * (4 - n) : -500 * n;
            } else {
                int value = Integer.parseInt(pool);
                for (int i = 0; i < 4; i++)
                    delta[i] = tenpai.contains(i) ? value / n : -value / (4 - n);
            }
        }
        return json(delta);
    }

    public static boolean nagashi(
            List<Integer> river, int unclaimedCount, boolean called, JsonObject config) {
        return flag(detail(config, "nagashi_mangan"), "nagashi_mangan", true)
                && !river.isEmpty()
                && (flag(detail(config, "nagashi_allow_calls"), "nagashi_allow_calls", true)
                        || !called)
                && river.size() == unclaimedCount
                && river.stream()
                        .allMatch(
                                t -> terminalOrHonor(cn.salasasa.local.shape.HandShape.normal(t)));
    }

    /**
     * Returns final points in original seat order. Applies oka, uma, split ties and end deposits.
     */
    public static JsonObject finalScores(
            int[] scores, int startingScore, int sticks, JsonObject config) {
        if (scores.length != 4) throw new IllegalArgumentException("Four seat scores required");
        int[] latest = scores.clone();
        Integer[] rank = {0, 1, 2, 3};
        Arrays.sort(
                rank,
                Comparator.<Integer>comparingInt(i -> scores[i])
                        .reversed()
                        .thenComparingInt(i -> i));
        String mode = string(detail(config, "end_deposits"), "end_deposits", "winner");
        if (sticks > 0 && !mode.equals("discard")) {
            int top = 1;
            if (mode.equals("shared"))
                while (top < 4 && scores[rank[0]] == scores[rank[top]]) top++;
            for (int i = 0; i < top; i++)
                latest[rank[i]] += 100 * sticks * (10 / top + (i < 10 % top ? 1 : 0));
            sticks = 0;
        }
        String uma = string(detail(config, "rank_points"), "rank_points", "none");
        int[] award =
                switch (uma) {
                    case "5_15" -> new int[] {15000, 5000, -5000, -15000};
                    case "10_20" -> new int[] {20000, 10000, -10000, -20000};
                    case "10_30" -> new int[] {30000, 10000, -10000, -30000};
                    case "jpml" ->
                            switch ((int) Arrays.stream(latest).filter(i -> i >= 30000).count()) {
                                case 1 -> new int[] {12000, -1000, -3000, -8000};
                                case 2 -> new int[] {8000, 4000, -4000, -8000};
                                case 3 -> new int[] {8000, 3000, 1000, -12000};
                                default -> new int[4];
                            };
                    default -> new int[4];
                };
        int returned = number(detail(config, "return_score"), "return_score", 0);
        if (returned == 0) returned = startingScore;
        award[0] += 4 * (returned - startingScore);
        if (string(detail(config, "tie_break"), "tie_break", "initial").equals("shared")) {
            for (int i = 0; i < 4; ) {
                int j = i + 1;
                while (j < 4 && scores[rank[j]] == scores[rank[i]]) j++;
                int total = 0;
                for (int k = i; k < j; k++) total += award[k] / 100;
                for (int k = i; k < j; k++)
                    award[k] =
                            100
                                    * (Math.floorDiv(total, j - i)
                                            + (k - i < Math.floorMod(total, j - i) ? 1 : 0));
                i = j;
            }
        }
        double[] points = new double[4];
        for (int i = 0; i < 4; i++)
            points[rank[i]] = (latest[rank[i]] - returned + award[i]) / 1000.0;
        var result = new JsonObject();
        var pointArray = new JsonArray();
        for (double p : points) pointArray.add(p);
        result.add("scores", json(latest));
        result.add("points", pointArray);
        result.addProperty("sticks", sticks);
        return result;
    }

    static JsonArray json(int[] values) {
        JsonArray j = new JsonArray();
        for (int value : values) j.add(value);
        return j;
    }
}
