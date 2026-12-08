package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.ScoringMeld.Kind;
import cn.salasasa.local.shape.HandShape;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Default Shanghai Qiaoma scoring and symmetric contract payments. */
final class ShanghaiScoring {
    private static final JsonObject NO_WIN = obj("win", false, "legal", false,
            "fan", 0, "base", 0, "names", List.of());

    private ShanghaiScoring() {}

    static boolean flower(int tile) {
        return tile >= 45 && tile <= 47 || tile >= 51 && tile <= 58;
    }

    static List<Integer> waits(List<Integer> hand, int meldCount, List<Integer> exposed) {
        if (hand.size() + 3 * meldCount != 13 || hand.stream().anyMatch(ShanghaiScoring::flower))
            return List.of();
        int[] rest = HandShape.counts(hand);
        int[] own = HandShape.counts(exposed);
        var result = new ArrayList<Integer>();
        for (int i = 0; i < 31; i++) {
            if (rest[i] + own[i] >= 4) continue;
            rest[i]++;
            if (!HandShape.divisions(rest, meldCount, true).isEmpty()) result.add(HandShape.tile(i));
            rest[i]--;
        }
        return result;
    }

    static JsonObject score(JsonObject context, List<ScoringMeld> declared, List<Integer> exposed) {
        if (declared == null) return NO_WIN.deepCopy();
        var hand = ints(context.getAsJsonArray("hand"));
        int winning = num(context, "winning", 0);
        if (HandShape.index(winning) < 0 || hand.size() + 3 * declared.size() != 13)
            return NO_WIN.deepCopy();
        hand.add(winning);
        var all = new ArrayList<>(hand);
        all.addAll(exposed);
        if (all.stream().anyMatch(ShanghaiScoring::flower)) return NO_WIN.deepCopy();
        try {
            HandShape.counts(all);
        } catch (IllegalArgumentException invalid) {
            return NO_WIN.deepCopy();
        }
        var suits = new HashSet<Integer>();
        all.forEach(tile -> suits.add(tile / 10));
        boolean winds = suits.remove(4);
        boolean self = flag(context, "self", false);
        int best = 0, bestFan = -1;
        List<String> bestNames = List.of();
        boolean complete = false;
        for (var split : HandShape.divisions(HandShape.counts(hand), declared.size(), true)) {
            complete = true;
            var labels = new ArrayList<String>();
            int fan = 0;
            if (declared.stream().allMatch(m -> m.kind() == Kind.KONG && m.concealed())) {
                labels.add("门清"); fan++;
            }
            if (hand.size() == 2) {
                labels.add("大吊车"); fan++;
            }
            if (suits.size() == 1) {
                labels.add(winds ? "混一色" : "清一色"); fan += winds ? 1 : 2;
            }
            if (declared.stream().noneMatch(m -> m.kind() == Kind.SEQUENCE)
                    && split.groups().stream().noneMatch(HandShape.Group::sequence)) {
                labels.add("碰碰和"); fan++;
            }
            int physical = num(context, "flowers", 0) + (int) split.groups().stream()
                    .filter(m -> m.tile() >= 41 && !m.sequence()).count();
            for (var meld : declared) if (meld.kind() != Kind.SEQUENCE) {
                if (meld.tile() >= 41) physical++;
                if (meld.kind() == Kind.KONG) physical += meld.concealed() ? 2 : 1;
            }
            int bonus = physical == 0 ? 10 : physical;
            if (fan == 0 && bonus < (self ? 2 : 3)) continue;
            if (self && flag(context, "kongDraw", false)) {
                labels.add("杠开"); fan++;
            }
            if (flag(context, "robKong", false)) {
                labels.add("抢杠"); fan++;
            }
            int total = (1 + bonus) << Math.min(fan, 3);
            labels.add(physical == 0 ? "无花（10花）" : "花数（" + physical + "花）");
            labels.add("底花（1花）");
            if (fan > 3) labels.add("三番封顶");
            if (total > best || total == best && fan > bestFan) {
                best = total;
                bestFan = fan;
                bestNames = List.copyOf(labels);
            }
        }
        return obj("win", complete, "legal", best > 0 && (flag(context, "riichi", false)
                        || flag(context, "preview", false)), "base", best, "fan", Math.max(0, bestFan), "names", bestNames);
    }

    static int[] payments(int winner, int points, int discarder, Set<Integer> partners, boolean discarderReady) {
        var deltas = new int[4];
        if (discarder < 0) {
            for (int seat = 0; seat < 4; seat++) {
                if (seat == winner) continue;
                if (partners.isEmpty()) deltas[seat] = -points;
                else if (partners.contains(seat)) deltas[seat] = -5 * points;
            }
        } else if (discarderReady) {
            deltas[discarder] -= points;
            for (int partner : partners) deltas[partner] -= points;
        } else {
            deltas[discarder] -= points * (1 + partners.size());
        }
        for (int delta : deltas) deltas[winner] -= delta;
        return deltas;
    }
}
