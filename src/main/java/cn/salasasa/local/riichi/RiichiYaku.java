package cn.salasasa.local.riichi;

import static cn.salasasa.local.riichi.RiichiHand.*;

import cn.salasasa.local.shape.HandShape;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class RiichiYaku {
    private final RiichiHand hand;
    private final int[] all;
    private final int winning;
    private final int aka, dora, ura, nuki;
    private final boolean sanma;
    private final Set<Integer> suits = new HashSet<>();
    private final Set<Integer> categories = new HashSet<>();
    private final boolean hasHonors, allOutside, allSimple, allGreen;
    private Result best;

    RiichiYaku(RiichiHand hand, List<Integer> complete, int winning) {
        this.hand = hand;
        this.winning = HandShape.normal(winning);
        List<Integer> every = new ArrayList<>(complete);
        every.addAll(hand.meldTiles);
        all = HandShape.counts(every);
        boolean outside = true, simple = true, green = true, honor = false;
        int red = 0;
        for (int t : every) {
            if (t == 105 || t == 205 || t == 305) red++;
            t = HandShape.normal(t);
            if (t >= 41) honor = true;
            else suits.add(t / 10);
            categories.add(t < 41 ? t / 10 : t <= 44 ? 4 : 5);
            outside &= terminalOrHonor(t);
            simple &= !terminalOrHonor(t);
            green &= t == 32 || t == 33 || t == 34 || t == 36 || t == 38 || t == 47;
        }
        allOutside = outside;
        allSimple = simple;
        allGreen = green;
        hasHonors = honor;
        sanma = string(hand.context, "sub_rule", "").equals("riichi/sanma");
        nuki = sanma ? number(hand.context, "flowers", 0) : 0;
        aka = hand.option("red_dora", true) ? red : 0;
        dora = countIndicators(tiles(hand.context, "dora"), true, hand.option("kan_dora", true));
        ura =
                hand.declared
                        ? countIndicators(
                                tiles(hand.context, "ura"),
                                hand.option("ura_dora", true),
                                hand.option("kan_dora", true) && hand.option("kan_ura_dora", true))
                        : 0;
    }

    private int countIndicators(List<Integer> indicators, boolean first, boolean extra) {
        int count = 0;
        for (int i = 0; i < indicators.size(); i++) {
            if (!(i == 0 ? first : extra) || !isTile(indicators.get(i))) continue;
            int bonus = Riichi.doraFromIndicator(indicators.get(i), sanma);
            count += all[HandShape.index(bonus)] + (bonus == 44 ? nuki : 0);
        }
        return count;
    }

    record Result(
            boolean legal,
            int fan,
            int fu,
            int yakuHan,
            int standardRon,
            int base,
            List<String> names,
            Map<String, Integer> yakuman,
            int units,
            int rawFu) {
        boolean betterThan(Result other) {
            if (other == null || legal != other.legal) return other == null || legal;
            if (base != other.base) return base > other.base;
            if (fan != other.fan) return fan > other.fan;
            if (fu != other.fu) return fu > other.fu;
            return rawFu > other.rawFu;
        }
    }

    private static final class Yaku {
        final Map<String, Integer> standard = new LinkedHashMap<>();
        final Map<String, Integer> limits = new LinkedHashMap<>();

        void add(String name, int han) {
            standard.put(name, han);
        }

        void limit(String name, int units) {
            limits.put(name, units);
        }
    }

    Result evaluate(List<Integer> complete) {
        int[] counts = HandShape.counts(complete);
        if (hand.melds.isEmpty() && HandShape.thirteenOrphans(counts)) {
            Yaku yaku = new Yaku();
            boolean thirteen = counts[HandShape.index(winning)] == 2;
            yaku.limit(thirteen ? "国士无双十三面" : "国士无双", thirteen ? doubleUnits() : 1);
            celestial(yaku);
            finish(yaku, 25, 25);
        }
        if (hand.melds.isEmpty() && HandShape.sevenPairs(counts, false)) {
            Yaku yaku = new Yaku();
            common(yaku);
            yaku.add("七对子", 2);
            if (hand.option("local_daisharin", false) && isDaisharin()) yaku.limit("大车轮", 1);
            finish(yaku, 25, 25);
        }
        for (var division : HandShape.divisions(counts, hand.melds.size(), true)) {
            List<Group> groups = new ArrayList<>(hand.melds);
            for (var g : division.groups())
                groups.add(new Group(g.tile(), g.sequence() ? Kind.SEQUENCE : Kind.TRIPLET, false));
            if (division.pair() == winning) regular(division.pair(), groups, -1);
            Set<Group> tried = new HashSet<>();
            for (int i = hand.melds.size(); i < groups.size(); i++)
                if (groups.get(i).accepts(winning) && tried.add(groups.get(i)))
                    regular(division.pair(), groups, i);
        }
        return best;
    }

    private int doubleUnits() {
        return hand.option("double_yakuman", false) ? 2 : 1;
    }

    private void celestial(Yaku y) {
        if (flag(hand.context, "firstTurn", false) && hand.self && hand.melds.isEmpty())
            y.limit(hand.seat == 0 ? "天和" : "地和", 1);
    }

    private void common(Yaku y) {
        celestial(y);
        if (hand.self && hand.closed) y.add("门前清自摸和", 1);
        if (hand.declared) y.add(hand.doubleRiichi ? "双立直" : "立直", hand.doubleRiichi ? 2 : 1);
        if (hand.declared && flag(hand.context, "ippatsu", false) && hand.option("ippatsu", true))
            y.add("一发", 1);
        if (flag(hand.context, "afterKong", false) && hand.self) y.add("岭上开花", 1);
        if (flag(hand.context, "robKong", false) && !hand.self) y.add("枪杠", 1);
        if (flag(hand.context, "lastTile", false)) y.add(hand.self ? "海底捞月" : "河底捞鱼", 1);
        if (allSimple && (hand.closed || hand.option("open_tanyao", true))) y.add("断幺九", 1);
        if (suits.isEmpty()) y.limit("字一色", 1);
        if (allOutside && !hasHonors) y.limit("清老头", 1);
        if (allOutside) y.add("混老头", 2);
        if (allGreen) y.limit("绿一色", 1);
        if (suits.size() == 1) form(y, hasHonors ? "混一色" : "清一色", hasHonors ? 3 : 6);
        if (hand.option("local_riichi_discard_ron", false)
                && flag(hand.context, "riichiDeclarationRon", false)) y.add("燕返", 1);
        if (hand.option("local_post_kan_discard_ron", false)
                && flag(hand.context, "postKanDiscardRon", false)) y.add("杠振", 1);
        if (hand.option("local_five_tile_groups", false) && categories.size() == 5) y.add("五门齐", 2);
    }

    private void form(Yaku y, String name, int closedHan) {
        y.add(name + (hand.closed ? "（门清）" : "（食下）"), hand.closed ? closedHan : closedHan - 1);
    }

    private int pairFu(int pair) {
        if (pair >= 45) return 2;
        boolean place = pair == 41 + hand.seat, prevailing = pair == 41 + hand.round;
        return place && prevailing
                ? hand.option("double_wind_pair_fu", 4)
                : place || prevailing ? 2 : 0;
    }

    private void regular(int pair, List<Group> groups, int completedGroup) {
        Yaku y = new Yaku();
        common(y);
        int fu = pairFu(pair);
        int sequences = 0, triplets = 0, concealed = 0, kongs = 0, dragons = 0, winds = 0;
        int[] sequencesAt = new int[50];
        boolean[] tripletAt = new boolean[50];
        boolean outside = terminalOrHonor(pair);
        boolean narrowWait = completedGroup < 0;
        for (int i = 0; i < groups.size(); i++) {
            Group g = groups.get(i);
            int t = g.tile();
            outside &= g.outside();
            if (g.sequence()) {
                sequences++;
                sequencesAt[t]++;
                if (i == completedGroup)
                    narrowWait =
                            winning == t + 1
                                    || (t % 10 == 1 && winning == t + 2)
                                    || (t % 10 == 7 && winning == t);
            } else {
                triplets++;
                tripletAt[t] = true;
                boolean open = g.open() || (i == completedGroup && !hand.self);
                int groupFu = open ? 2 : 4;
                if (!open) concealed++;
                if (g.kind() == Kind.KONG) {
                    kongs++;
                    groupFu *= 4;
                }
                if (terminalOrHonor(t)) groupFu *= 2;
                fu += groupFu;
                if (t >= 45) {
                    dragons++;
                    y.add("役牌·" + ("中白发".charAt(t - 45)), 1);
                }
                if (t >= 41 && t <= 44) {
                    winds++;
                    if (t == 41 + hand.seat) y.add("自风·" + ("东南西北".charAt(hand.seat)), 1);
                    if (t == 41 + hand.round) y.add("场风·" + ("东南西北".charAt(hand.round)), 1);
                }
            }
        }
        if (narrowWait) fu += 2;
        boolean pinfu = fu == 0 && sequences == 4 && hand.closed;
        if (pinfu) y.add("平和", 1);
        if (hand.closed && !hand.self) fu += 10;
        if (hand.self && !pinfu) fu += 2;
        if (!hand.closed && fu == 0) fu = 2;
        fu += 20;
        if (!allOutside && outside && sequences > 0)
            form(y, hasHonors ? "混全带幺九" : "纯全带幺九", hasHonors ? 2 : 3);
        if (triplets == 4) y.add("对对和", 2);
        if (concealed >= 3) y.add("三暗刻", 2);
        if (concealed == 4)
            y.limit(completedGroup < 0 ? "四暗刻单骑" : "四暗刻", completedGroup < 0 ? doubleUnits() : 1);
        if (kongs >= 3) y.add("三杠子", 2);
        if (kongs == 4) y.limit("四杠子", 1);
        if (dragons == 2 && pair >= 45) y.add("小三元", 2);
        if (dragons == 3) y.limit("大三元", 1);
        if (winds == 3 && pair >= 41 && pair <= 44) y.limit("小四喜", 1);
        if (winds == 4) y.limit("大四喜", doubleUnits());
        int identicalPairs = 0;
        boolean threeIdentical = false, consecutive = false;
        for (int suit = 1; suit <= 3; suit++) {
            int start = 10 * suit;
            if (sequencesAt[start + 1] > 0
                    && sequencesAt[start + 4] > 0
                    && sequencesAt[start + 7] > 0) form(y, "一气通贯", 2);
            for (int r = 1; r <= 7; r++) {
                int n = sequencesAt[start + r];
                identicalPairs += n / 2;
                threeIdentical |= n >= 3;
                consecutive |=
                        tripletAt[start + r]
                                && tripletAt[start + r + 1]
                                && tripletAt[start + r + 2];
            }
        }
        if (threeIdentical && hand.option("local_three_identical_sequences", false))
            y.add("一色三同顺", hand.closed ? 3 : 2);
        else if (hand.closed && identicalPairs > 0)
            y.add(identicalPairs == 2 ? "二杯口" : "一杯口", identicalPairs == 2 ? 3 : 1);
        for (int r = 1; r <= 9; r++) {
            if (sequencesAt[10 + r] > 0 && sequencesAt[20 + r] > 0 && sequencesAt[30 + r] > 0)
                form(y, "三色同顺", 2);
            if (tripletAt[10 + r] && tripletAt[20 + r] && tripletAt[30 + r]) y.add("三色同刻", 2);
        }
        if (hand.option("local_three_consecutive_triplets", false) && consecutive) y.add("三连刻", 2);
        if (hand.option("local_four_open_melds", false)
                && hand.melds.size() == 4
                && hand.melds.stream().allMatch(Group::open)) y.add("十二落抬", 1);
        if (hand.melds.isEmpty() && suits.size() == 1 && !hasHonors && chuuren()) {
            boolean pure =
                    all[HandShape.index(winning)]
                            == (winning % 10 == 1 || winning % 10 == 9 ? 4 : 2);
            y.limit(pure ? "纯正九莲宝灯" : "九莲宝灯", pure ? doubleUnits() : 1);
        }
        if (hand.option("local_daisharin", false) && isDaisharin()) y.limit("大车轮", 1);
        finish(y, ((fu + 9) / 10) * 10, fu);
    }

    private boolean chuuren() {
        int suit = suits.iterator().next() * 10;
        for (int n = 1; n <= 9; n++)
            if (all[HandShape.index(suit + n)] < (n == 1 || n == 9 ? 3 : 1)) return false;
        return true;
    }

    private boolean isDaisharin() {
        for (int t = 22; t <= 28; t++) if (all[HandShape.index(t)] != 2) return false;
        return hand.closed && !hasHonors && suits.size() == 1 && hand.melds.isEmpty();
    }

    private void finish(Yaku y, int fu, int rawFu) {
        List<String> names;
        int units = 0, fan, yakuHan, threshold;
        if (y.limits.isEmpty()) {
            yakuHan = y.standard.values().stream().mapToInt(Integer::intValue).sum();
            names = new ArrayList<>(y.standard.keySet());
            if (dora > 0) names.add("宝牌*" + dora);
            if (ura > 0) names.add("里宝牌*" + ura);
            if (aka > 0) names.add("赤宝牌*" + aka);
            if (nuki > 0) names.add("拔北宝牌*" + nuki);
            fan = yakuHan == 0 ? 0 : yakuHan + dora + ura + aka + nuki;
            if (fan == 0) fu = 0;
            threshold = RiichiPoints.ron(fan == 0 ? 0 : fan - ura, fu, 0, false, hand.config);
        } else {
            int allUnits =
                    hand.option("multiple_yakuman", true)
                            ? y.limits.values().stream().mapToInt(i -> i).sum()
                            : y.limits.values().stream().mapToInt(i -> i).max().orElse(1);
            units = Math.min(hand.option("yakuman_limit", 6), allUnits);
            fan = yakuHan = 13 * units;
            names = new ArrayList<>(y.limits.keySet());
            fu = 25;
            threshold = RiichiPoints.ron(fan, fu, units, false, hand.config);
        }
        boolean legal =
                yakuHan
                                >= Math.max(
                                        1,
                                        number(
                                                hand.context,
                                                "minimum",
                                                hand.option("hepai_limit", 1)))
                        && threshold >= hand.option("minimum_win_score", 0);
        int base =
                RiichiPoints.cost(fan, fu, units, hand.seat == 0, hand.self, 0, 0, hand.config)
                        .get("total")
                        .getAsInt();
        Result candidate =
                new Result(legal, fan, fu, yakuHan, threshold, base, names, y.limits, units, rawFu);
        if (candidate.betterThan(best)) best = candidate;
    }
}
