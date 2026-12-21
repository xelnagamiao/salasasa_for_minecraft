package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.ScoringMeld.Kind;
import cn.salasasa.local.shape.HandShape;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Classical fu and shuhewei, following the platform's classical_hepai_check and _settle_shuhewei. */
final class ClassicalScoring {
    record Fu(int value, List<String> names) {}

    private record Win(Fu fu, int total, List<String> fans) {
        JsonObject json() {
            return obj("win", total > 0, "legal", total > 0, "fan", total,
                    "base", total, "fu", fu.value(), "fu_names", fu.names(), "names", fans);
        }
    }

    private static final Win NONE = new Win(new Fu(0, List.of()), 0, List.of());

    private ClassicalScoring() {}

    static JsonObject score(JsonObject context, List<ScoringMeld> declared) {
        if (declared == null) return NONE.json();
        int winning = num(context, "winning", 0);
        List<Integer> hand = ints(context.getAsJsonArray("hand"));
        int wind = 41 + num(context, "seatWind", 0);
        if (HandShape.index(winning) < 0 || hand.size() + 3 * declared.size() != 13)
            return NONE.json();
        int[] counts = HandShape.counts(hand);
        int incoming = HandShape.index(winning);
        if (counts[incoming] >= 4) return NONE.json();
        counts[incoming]++;
        var divisions = HandShape.divisions(counts, declared.size(), true);
        if (divisions.isEmpty()) return NONE.json();
        counts[incoming]--;
        var waits = standardWaits(counts, declared.size());
        boolean self = flag(context, "self", false);
        boolean heavenly = self && flag(context, "heaven", false);
        boolean replacement = self && flag(context, "kongDraw", false);
        boolean plainSelf = self && !heavenly && !replacement;
        boolean edgeWait = waits.size() == 1;
        Win best = NONE;
        for (var division : divisions) {
            var groups = new ArrayList<>(declared);
            boolean sequenceContainsWin = division.groups().stream().anyMatch(group ->
                    group.sequence() && winning >= group.tile() && winning <= group.tile() + 2);
            for (var group : division.groups()) {
                groups.add(new ScoringMeld(group.sequence() ? group.tile() + 1 : group.tile(),
                        group.sequence() ? Kind.SEQUENCE : Kind.TRIPLET,
                        !group.sequence() && (plainSelf || replacement || group.tile() != winning
                                || sequenceContainsWin)));
            }
            var candidate = evaluate(wind, division.pair(), groups, plainSelf, edgeWait, replacement,
                    self && !heavenly && flag(context, "lastTile", false),
                    flag(context, "robKong", false), heavenly, !self && flag(context, "earth", false),
                    isNineGates(waits));
            if (candidate.total() > best.total()) best = candidate;
        }
        return best.json();
    }

    private static List<Integer> standardWaits(int[] counts, int melds) {
        var result = new ArrayList<Integer>();
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == 4) continue;
            counts[i]++;
            if (!HandShape.divisions(counts, melds, true).isEmpty()) result.add(HandShape.tile(i));
            counts[i]--;
        }
        return result;
    }

    private static boolean isNineGates(List<Integer> waits) {
        return waits.size() == 9 && cn.satori.mahjong.Java17Compat.first(waits) < 40 && cn.satori.mahjong.Java17Compat.first(waits) % 10 == 1
                && cn.satori.mahjong.Java17Compat.last(waits) == cn.satori.mahjong.Java17Compat.first(waits) + 8;
    }

    private static Win evaluate(int wind, int pair, List<ScoringMeld> groups, boolean self, boolean edgeWait,
            boolean replacement, boolean lastDraw, boolean rob, boolean heaven, boolean earth,
            boolean nineGates) {
        var fu = new LinkedHashMap<String, Integer>();
        fu.put("和牌", 1);
        int base = 10;
        var fans = new ArrayList<String>();
        if (self) {
            fu.put("自摸", 1);
            base += 2;
            fans.add("自摸");
        }
        if (edgeWait) {
            fu.put("边嵌吊", 1);
            base += 2;
        }
        int pungs = 0, dragons = 0, winds = 0, doubles = 0;
        var suits = new HashSet<Integer>();
        suits.add(pair / 10);
        for (var group : groups) {
            suits.add(group.tile() / 10);
            if (group.kind() != Kind.SEQUENCE) {
                pungs++;
                if (group.tile() >= 45) dragons++;
                else if (group.tile() >= 41) winds++;
                base += setFu(fu, group, wind);
            }
        }
        if (valueTile(pair, wind)) {
            fu.merge("番牌对", 1, Integer::sum);
            base += 2;
        }
        boolean honours = suits.remove(4);
        if (honours && suits.size() == 1) {
            fans.add("混一色");
            doubles++;
        } else if (suits.size() <= 1) {
            fans.add(honours ? "字一色" : "清一色");
            doubles += 3;
        }
        if (pungs == 4) {
            fans.add("鸾凤和鸣");
            doubles++;
        }
        if (dragons == 2 && pair >= 45) {
            fans.add("小三元");
            doubles += 2;
        }
        if (replacement) { fans.add("岭上开花"); doubles++; }
        if (lastDraw) { fans.add("海底捞月"); doubles++; }
        if (rob) { fans.add("金鸡夺食"); doubles++; }
        var limits = new ArrayList<String>();
        if (dragons == 3) limits.add("大三元");
        if (winds == 4) limits.add("大四喜");
        else if (winds == 3 && pair >= 41 && pair <= 44) limits.add("小四喜");
        if (heaven) limits.add("天和");
        if (earth) limits.add("地和");
        if (nineGates) limits.add("九莲宝灯");
        base = Math.min(300, base);
        return new Win(new Fu(base, labels(fu)), limits.isEmpty() ? Math.min(300, base << doubles) : 300,
                limits.isEmpty() ? List.copyOf(fans) : List.copyOf(limits));
    }

    static Fu losingFu(List<Integer> hand, List<ScoringMeld> melds, int wind) {
        var names = new LinkedHashMap<String, Integer>();
        int base = 0;
        for (var meld : melds)
            if (meld.kind() != Kind.SEQUENCE) base += setFu(names, meld, wind);
        int[] counts = HandShape.counts(hand);
        for (int i = 0; i < counts.length; i++) {
            int tile = HandShape.tile(i);
            if (counts[i] >= 3) base += setFu(names, new ScoringMeld(tile, Kind.TRIPLET, true), wind);
            else if (counts[i] == 2 && valueTile(tile, wind)) {
                base += 2;
                names.merge("番牌对", 1, Integer::sum);
            }
        }
        return new Fu(base, labels(names));
    }

    static int[] settle(int winner, int dealer, int[] fu) {
        var deltas = new int[fu.length];
        for (int first = 0; first < fu.length; first++) {
            for (int second = first + 1; second < fu.length; second++) {
                int amount = first == winner ? fu[first] : second == winner ? -fu[second] : fu[first] - fu[second];
                if (first == dealer || second == dealer) amount *= 2;
                deltas[first] += amount;
                deltas[second] -= amount;
            }
        }
        return deltas;
    }

    private static int setFu(Map<String, Integer> names, ScoringMeld group, int wind) {
        int tile = group.tile();
        boolean value = valueTile(tile, wind);
        boolean outside = tile >= 41 || tile % 10 == 1 || tile % 10 == 9;
        String category = value ? "番牌" : outside ? "幺九" : "";
        boolean kong = group.kind() == Kind.KONG;
        String label = kong ? (group.concealed() ? "暗杠" : "明杠")
                : group.concealed() ? "暗刻" : outside ? "刻" : "刻子";
        names.merge(category + label, 1, Integer::sum);
        return (kong ? 8 : 2) * (group.concealed() ? 2 : 1) * (value ? 4 : outside ? 2 : 1);
    }

    private static boolean valueTile(int tile, int wind) {
        return tile >= 45 || tile == wind;
    }

    private static List<String> labels(Map<String, Integer> names) {
        return names.entrySet().stream()
                .map(entry -> entry.getValue() == 1 ? entry.getKey() : entry.getKey() + "*" + entry.getValue())
                .toList();
    }
}
