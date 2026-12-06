package cn.salasasa.local.sichuan;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Per-seat payments. The caller applies each delta once and owns the refundable kong ledger. */
public final class SichuanSettlement {
    private SichuanSettlement() {}

    public record Kong(int gainer, int[] deltas) {
        public Kong {
            deltas = deltas.clone();
        }

        @Override
        public int[] deltas() {
            return deltas.clone();
        }
    }

    public record Check(
            int seat,
            String status,
            int maxFan,
            List<Integer> waits,
            int[] deltas,
            boolean refunded) {
        public Check {
            waits = List.copyOf(waits);
            deltas = deltas.clone();
        }

        @Override
        public int[] deltas() {
            return deltas.clone();
        }
    }

    private record Finding(String status, int fan, List<Integer> waits) {}

    public static int[] payWin(
            int winner,
            int discarder,
            int base,
            boolean self,
            boolean exchange,
            boolean[] previouslyWon) {
        int[] delta = new int[4];
        if (!self) transfer(delta, discarder, winner, base);
        else
            for (int i = 0; i < 4; i++)
                if (i != winner && !previouslyWon[i])
                    transfer(delta, i, winner, base + (exchange ? 0 : 1));
        return delta;
    }

    public static Kong kong(String action, int gainer, int discarder, boolean[] alreadyWon) {
        int[] result = new int[4];
        if (alreadyWon[gainer]) return new Kong(gainer, result);
        switch (action) {
            case "gang", "minggang", "zhigang", "guafeng" -> transfer(result, discarder, gainer, 2);
            case "angang", "xiayu2", "jiagang", "xiayu1" -> {
                int fee = action.equals("angang") || action.equals("xiayu2") ? 2 : 1;
                for (int i = 0; i < 4; i++)
                    if (i != gainer && !alreadyWon[i]) transfer(result, i, gainer, fee);
            }
            default -> throw new IllegalArgumentException("Unknown Sichuan kong: " + action);
        }
        return new Kong(gainer, result);
    }

    public static int[] refund(Kong record) {
        int[] delta = record.deltas();
        for (int i = 0; i < 4; i++) delta[i] = -delta[i];
        return delta;
    }

    /**
     * Three winners end play immediately. Otherwise display each surviving seat in clockwise play
     * order.
     */
    public static List<Check> finish(
            List<JsonObject> seats,
            List<Kong> refundable,
            JsonObject config,
            String subRule,
            int lastWinner) {
        if (seats.size() != 4) throw new IllegalArgumentException("Expected four Sichuan seats");
        Finding[] findings = new Finding[4];
        int winners = 0;
        for (int i = 0; i < 4; i++) {
            if (Sichuan.flag(seats.get(i), "won")) winners++;
            else findings[i] = finding(seats.get(i), config, subRule);
        }
        if (winners >= 3) return List.of();
        boolean exchange = Sichuan.EXCHANGE_RULE.equals(subRule);
        var checks = new ArrayList<Check>();
        int first = winners == 0 || lastWinner < 0 ? 0 : (lastWinner + 1) % 4;
        for (int n = 0; n < 4; n++) {
            int seat = (first + n) % 4;
            var f = findings[seat];
            if (f == null) continue;
            int[] delta = new int[4];
            // Active flower pigs are a direct deduction, not a transfer to the other three seats.
            if (f.status.equals("hua_zhu_active")) delta[seat] -= exchange ? 96 : 24;
            boolean refunds = false;
            if (f.status.equals("ting")) {
                for (int i = 0; i < 4; i++)
                    if (findings[i] != null && !findings[i].status.equals("ting"))
                        transfer(delta, i, seat, Sichuan.base(f.fan, exchange));
            } else if (!"sichuan/doubles".equals(subRule))
                for (var k : refundable)
                    if (k.gainer == seat) {
                        var back = refund(k);
                        for (int i = 0; i < 4; i++) delta[i] += back[i];
                        refunds = true;
                    }
            checks.add(new Check(seat, f.status, f.fan, f.waits, delta, refunds));
        }
        return List.copyOf(checks);
    }

    private static Finding finding(JsonObject seat, JsonObject config, String subRule) {
        var hand = Sichuan.ints(seat.getAsJsonArray("hand"));
        var melds = Sichuan.tilesOf(seat.getAsJsonArray("melds"));
        if (melds == null) throw new IllegalArgumentException("Invalid Sichuan melds");
        int missing = Sichuan.integer(seat, "dingque", 0);
        var discarded = Sichuan.ints(seat.getAsJsonArray("discards"));
        if (subRule.equals("sichuan/doubles") && java.util.stream.Stream.concat(
                hand.stream(), melds.stream().flatMap(List::stream)).map(tile -> tile / 10).distinct().count() == 3) {
            boolean active = discarded.stream().map(tile -> tile / 10).distinct().count() > 1;
            return new Finding(active ? "hua_zhu_active" : "hua_zhu_passive", 0, List.of());
        }
        boolean missingMeld =
                missing > 0
                        && melds.stream().flatMap(List::stream).anyMatch(t -> t / 10 == missing);
        boolean hasMissing =
                missingMeld || missing > 0 && hand.stream().anyMatch(t -> t / 10 == missing);
        if (hasMissing) {
            boolean exchange = Sichuan.EXCHANGE_RULE.equals(subRule);
            boolean active =
                    (exchange && missingMeld)
                            || discarded.stream().anyMatch(t -> t / 10 != missing);
            String status =
                    active
                            ? "hua_zhu_active"
                            : exchange || !discarded.isEmpty() ? "hua_zhu_passive" : "no_ting";
            return new Finding(status, 0, List.of());
        }
        int fan = 0;
        var winning = new LinkedHashSet<Integer>();
        var restHands = new ArrayList<List<Integer>>();
        if (hand.size() % 3 == 2)
            for (int cut : new LinkedHashSet<>(hand)) {
                var rest = new ArrayList<>(hand);
                rest.remove(Integer.valueOf(cut));
                restHands.add(rest);
            }
        else restHands.add(hand);
        JsonObject req = new JsonObject();
        if (config != null) req.add("config", config);
        req.add("melds", seat.has("melds") ? seat.getAsJsonArray("melds") : new JsonArray());
        req.addProperty("dingque", missing);
        req.addProperty("sub_rule", subRule);
        for (var rest : restHands) {
            var a = new JsonArray();
            rest.forEach(a::add);
            req.add("hand", a);
            for (int tile : HandShape.waits(HandShape.counts(rest), melds.size(), true, false)) {
                if (!Sichuan.suited(tile) || tile / 10 == missing) continue;
                req.addProperty("winning", tile);
                var result = Sichuan.score(req);
                if (result.get("legal").getAsBoolean()) {
                    int value = result.get("fan").getAsInt();
                    if (Sichuan.XUELIU_EXCHANGE_RULE.equals(subRule) && value > fan) winning.clear();
                    if (!Sichuan.XUELIU_EXCHANGE_RULE.equals(subRule) || value >= fan) winning.add(tile);
                    fan = Math.max(fan, value);
                }
            }
        }
        return new Finding(
                winning.isEmpty() ? "no_ting" : "ting", fan, winning.stream().sorted().toList());
    }

    public static int[] excludePartner(int[] delta, int gainer) {
        int partner = (gainer + 2) % delta.length;
        delta[gainer] += delta[partner];
        delta[partner] = 0;
        return delta;
    }

    public static List<Check> finishXueliu(List<JsonObject> seats, JsonObject config) {
        var findings = seats.stream().map(seat -> finding(seat, config, Sichuan.XUELIU_EXCHANGE_RULE)).toList();
        var ready = new ArrayList<Integer>();
        var notReady = new ArrayList<Integer>();
        for (int i = 0; i < findings.size(); i++)
            (findings.get(i).status().equals("ting") ? ready : notReady).add(i);
        var checks = new ArrayList<Check>();
        for (int seat : notReady.isEmpty() ? ready : notReady) {
            var current = findings.get(seat);
            int[] delta = new int[seats.size()];
            boolean pig = current.status().startsWith("hua_zhu");
            if (!notReady.isEmpty()) for (int target : ready)
                transfer(delta, seat, target, findings.get(target).fan() * (pig ? 2 : 1));
            String status = pig ? "hua_zhu" : current.status();
            if (ready.isEmpty()) status += "_no_payee";
            checks.add(new Check(seat, status, current.fan(), current.waits(), delta, false));
        }
        return checks;
    }

    private static void transfer(int[] delta, int from, int to, int fee) {
        if (from < 0 || from > 3 || to < 0 || to > 3 || from == to)
            throw new IllegalArgumentException("Invalid payment seats");
        delta[from] -= fee;
        delta[to] += fee;
    }
}
