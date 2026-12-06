package cn.salasasa.local;

import cn.salasasa.local.shape.HandShape;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Qingque 13-tile scoring using the platform's joint fan table. */
final class QingqueScoring {
    // Ordinal positions match QingqueFan.cs and fan_cache.json. The wait query has no occasional fans.
    private enum Fan {
        TRIVIAL, HEAVENLY, EARTHLY, REPLACEMENT, LAST_DRAW, LAST_CLAIM, ROB_KONG,
        THIRTEEN_ORPHANS, SEVEN_PAIRS, CONCEALED_HAND,
        FOUR_CONCEALED_KONGS, THREE_CONCEALED_KONGS, TWO_CONCEALED_KONGS, CONCEALED_KONG,
        FOUR_KONGS, THREE_KONGS, TWO_KONGS, FOUR_CONCEALED_TRIPLETS, THREE_CONCEALED_TRIPLETS,
        ALL_TRIPLETS, TWELVE_HOG, EIGHT_HOG, THREE_DOUBLE_PAIRS, TWO_DOUBLE_PAIRS, DOUBLE_PAIR,
        ALL_HONOURS, BIG_FOUR_WINDS, LITTLE_FOUR_WINDS, FOUR_WIND_PAIRS, THREE_WIND_TRIPLETS,
        SEVEN_WIND_PAIRS, SIX_WIND_PAIRS, BIG_THREE_DRAGONS, LITTLE_THREE_DRAGONS, SIX_DRAGON_PAIRS,
        THREE_DRAGON_PAIRS, FAN_TILE_4T, FAN_TILE_3T, FAN_TILE_2T, FAN_TILE_1T, FAN_TILE_7P, FAN_TILE_6P,
        FAN_TILE_5P, FAN_TILE_4P, FAN_TILE_3P, FAN_TILE_2P, FAN_TILE_1P, ALL_TERMINALS,
        ALL_TERMINALS_AND_HONOURS, PURE_OUTSIDE_HAND, MIXED_OUTSIDE_HAND, NINE_GATES, FULL_FLUSH,
        HALF_FLUSH, ALL_TYPES, MIXED_ONE_NUMBER, TWO_NUMBERS, TWO_CONSECUTIVE_NUMBERS,
        THREE_CONSECUTIVE_NUMBERS, FOUR_CONSECUTIVE_NUMBERS, CONNECTED_NUMBERS, GAPPED_NUMBERS,
        REFLECTED_HAND, REFLECTED_HAND_2, COMMON_NUMBER, QUADRUPLE_SEQUENCE, TRIPLE_SEQUENCE,
        TWO_DOUBLE_SEQUENCES, DOUBLE_SEQUENCE, FOUR_SHIFTED_TRIPLETS, THREE_SHIFTED_TRIPLETS,
        FOUR_SHIFTED_SEQUENCES, THREE_SHIFTED_SEQUENCES, FOUR_CHAINED_SEQUENCES, THREE_CHAINED_SEQUENCES,
        PURE_STRAIGHT, SEVEN_SHIFTED_PAIRS, SIX_SHIFTED_PAIRS, FIVE_SHIFTED_PAIRS, FOUR_SHIFTED_PAIRS,
        MIXED_TRIPLE_TRIPLET, MIXED_TRIPLE_SEQUENCE, TWO_TRIPLE_PAIRS, MIXED_TRIPLE_PAIR,
        MIXED_SHIFTED_TRIPLETS, MIXED_STRAIGHT, MIRRORED_HAND, THREE_MIRRORED_PAIRS, TWO_MIRRORED_PAIRS,
        TWO_SHORT_STRAIGHTS
    }

    enum Kind { SEQUENCE, TRIPLET, KONG }
    record Meld(int tile, Kind kind, boolean concealed) {
        int suit() { return tile / 10; }
        int rank() { return rankOf(tile); }
    }

    private static final Map<String, Double> CACHE = loadCache();
    private static final JsonObject DISPLAY = loadResource("qingque-fan-display.json");

    private QingqueScoring() {}

    record Evaluation(double fan, List<String> names) {}

    static double fan(List<Integer> rest, List<Meld> declared, int winningTile, int seatWind, boolean selfDraw) {
        return evaluate(rest, declared, winningTile, seatWind, selfDraw, EnumSet.noneOf(Fan.class)).fan();
    }

    static JsonObject score(JsonObject context, List<Meld> declared) {
        if (declared == null) return Wire.obj("win", false, "legal", false, "fan", 0, "names", List.of());
        boolean selfDraw = Wire.flag(context, "self", false);
        var occasion = EnumSet.noneOf(Fan.class);
        if (selfDraw && Wire.flag(context, "heaven", false)) occasion.add(Fan.HEAVENLY);
        if (!selfDraw && Wire.flag(context, "earth", false)) occasion.add(Fan.EARTHLY);
        if (selfDraw && Wire.flag(context, "kongDraw", false)) occasion.add(Fan.REPLACEMENT);
        if (!selfDraw && Wire.flag(context, "robKong", false)) occasion.add(Fan.ROB_KONG);
        if (Wire.flag(context, "lastTile", false)) occasion.add(selfDraw ? Fan.LAST_DRAW : Fan.LAST_CLAIM);
        var result = evaluate(Wire.ints(context.getAsJsonArray("hand")), declared,
                Wire.num(context, "winning", 0), 41 + Wire.num(context, "seatWind", 0), selfDraw, occasion);
        return Wire.obj("win", result.fan() > 0, "legal", result.fan() >= 1, "fan", result.fan(),
                "base", (int) Math.rint(result.fan() * result.fan()), "names", result.names());
    }

    private static Evaluation evaluate(List<Integer> rest, List<Meld> declared, int winningTile,
            int seatWind, boolean selfDraw, EnumSet<Fan> occasion) {
        var closed = new ArrayList<>(rest);
        closed.add(winningTile);
        int[] counts = HandShape.counts(closed);
        var all = new ArrayList<>(closed);
        for (var meld : declared) {
            int tile = meld.tile();
            if (meld.kind() == Kind.SEQUENCE) all.addAll(List.of(tile - 1, tile, tile + 1));
            else {
                all.addAll(List.of(tile, tile, tile));
                if (meld.kind() == Kind.KONG) all.add(tile);
            }
        }
        var hand = new Hand(HandShape.counts(all), winningTile, seatWind, declared);
        Fans best = null;
        if (declared.isEmpty() && HandShape.thirteenOrphans(counts)) best = hand.orphans();
        if (declared.isEmpty() && HandShape.sevenPairs(counts, true)) best = hand.evaluate(List.of(), 0, true);
        for (var division : HandShape.divisions(counts, declared.size(), true)) {
            var groups = new ArrayList<>(declared);
            var concealed = new ArrayList<Meld>();
            for (var group : division.groups()) {
                int tile = group.tile();
                if (group.sequence()) concealed.add(new Meld(tile + 1, Kind.SEQUENCE, false));
                else concealed.add(new Meld(tile, Kind.TRIPLET,
                        selfDraw || tile != winningTile || counts[HandShape.index(tile)] == 4));
            }
            concealed.sort(java.util.Comparator.comparingInt(
                    m -> 2 * HandShape.index(m.tile()) + (m.kind() == Kind.SEQUENCE ? 1 : 0)));
            groups.addAll(concealed);
            var candidate = hand.evaluate(groups, division.pair(), false);
            if (best == null || candidate.score() > best.score()) best = candidate;
        }
        return best == null ? new Evaluation(0, List.of()) : best.finish(occasion);
    }

    private static Map<String, Double> loadCache() {
        var values = new HashMap<String, Double>();
        var root = loadResource("qingque-fan-cache.json");
        for (var value : root.getAsJsonArray("fan_cache")) {
            var row = value.getAsJsonObject();
            values.put(row.get("code").getAsString(), row.get("value").getAsDouble());
        }
        return Map.copyOf(values);
    }

    private static JsonObject loadResource(String name) {
        try (var reader = new InputStreamReader(Objects.requireNonNull(
                QingqueScoring.class.getResourceAsStream("/data/salasasa/platform/" + name)),
                StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + name, e);
        }
    }

    private static final class Fans {
        private final char[] key = new char[96];
        private final EnumSet<Fan> present = EnumSet.noneOf(Fan.class);

        Fans() {
            Arrays.fill(key, '0');
            set(Fan.TRIVIAL, true);
        }

        void set(Fan fan, boolean present) {
            if (present) {
                key[95 - fan.ordinal()] = '1';
                this.present.add(fan);
            }
        }

        double score() {
            return CACHE.getOrDefault(new String(key), 0.0);
        }

        Evaluation finish(EnumSet<Fan> occasion) {
            present.addAll(occasion);
            var omitted = EnumSet.of(Fan.TRIVIAL);
            var fanValues = Fan.values();
            for (var rule : DISPLAY.getAsJsonArray("coverage")) {
                var ordinals = rule.getAsJsonArray();
                if (!present.contains(fanValues[ordinals.get(0).getAsInt()])) continue;
                for (int i = 1; i < ordinals.size(); i++) omitted.add(fanValues[ordinals.get(i).getAsInt()]);
            }
            if (present.containsAll(EnumSet.of(Fan.REFLECTED_HAND, Fan.REFLECTED_HAND_2, Fan.FULL_FLUSH)))
                omitted.add(Fan.REFLECTED_HAND_2);
            double bonus = occasion.stream().mapToInt(fan -> fan == Fan.HEAVENLY || fan == Fan.EARTHLY ? 16 : 4).sum();
            var names = DISPLAY.getAsJsonArray("names");
            return new Evaluation(score() + bonus, present.stream().filter(fan -> !omitted.contains(fan))
                    .map(fan -> names.get(fan.ordinal()).getAsString()).toList());
        }
    }

    private record Hand(int[] counts, int winning, int wind, List<Meld> declared) {
        int count(int tile) {
            int index = HandShape.index(tile);
            return index >= 0 ? counts[index] : 0;
        }

        Fans orphans() {
            var fans = new Fans();
            fans.set(Fan.THIRTEEN_ORPHANS, true);
            fans.set(Fan.CONCEALED_HAND, true);
            fans.set(Fan.ALL_TERMINALS_AND_HONOURS, true);
            fans.set(Fan.MIXED_OUTSIDE_HAND, true);
            fans.set(Fan.FAN_TILE_1P, fanTileGroups(false) > 0);
            return fans;
        }

        Fans evaluate(List<Meld> groups, int pair, boolean sevenPairs) {
            var fans = new Fans();
            fans.set(Fan.SEVEN_PAIRS, sevenPairs);
            fans.set(Fan.CONCEALED_HAND, declared.stream().allMatch(Meld::concealed));
            int kongs = 0, concealedKongs = 0, concealedTriplets = 0, sequences = 0;
            for (var meld : groups) {
                switch (meld.kind()) {
                    case SEQUENCE -> sequences++;
                    case KONG -> {
                        kongs++;
                        if (meld.concealed()) {
                            concealedKongs++;
                            concealedTriplets++;
                        }
                    }
                    case TRIPLET -> {
                        if (meld.concealed()) concealedTriplets++;
                    }
                }
            }
            fans.set(Fan.FOUR_CONCEALED_KONGS, concealedKongs == 4);
            fans.set(Fan.THREE_CONCEALED_KONGS, concealedKongs >= 3);
            fans.set(Fan.TWO_CONCEALED_KONGS, concealedKongs >= 2);
            fans.set(Fan.CONCEALED_KONG, concealedKongs >= 1);
            fans.set(Fan.FOUR_KONGS, kongs == 4);
            fans.set(Fan.THREE_KONGS, kongs >= 3);
            fans.set(Fan.TWO_KONGS, kongs >= 2);
            fans.set(Fan.FOUR_CONCEALED_TRIPLETS, concealedTriplets == 4);
            fans.set(Fan.THREE_CONCEALED_TRIPLETS, concealedTriplets >= 3);
            fans.set(Fan.ALL_TRIPLETS, !sevenPairs && sequences == 0);
            int quads = (int) Arrays.stream(counts).filter(n -> n == 4).count();
            fans.set(Fan.TWELVE_HOG, quads - kongs == 3);
            fans.set(Fan.EIGHT_HOG, quads - kongs >= 2);
            fans.set(Fan.THREE_DOUBLE_PAIRS, sevenPairs && quads >= 3);
            fans.set(Fan.TWO_DOUBLE_PAIRS, sevenPairs && quads >= 2);
            fans.set(Fan.DOUBLE_PAIR, sevenPairs && quads >= 1);
            honorFans(fans, sevenPairs);
            numberFans(fans, groups, pair, sevenPairs, kongs);
            if (sevenPairs) pairFans(fans);
            else meldFans(fans, groups);
            return fans;
        }

        private int fanTileGroups(boolean sevenPairs) {
            int result = 0;
            for (int tile : new int[] {wind, 45, 46, 47}) {
                if (count(tile) >= 2) result++;
                if (sevenPairs && count(tile) == 4) result++;
            }
            return result;
        }

        private void honorFans(Fans fans, boolean sevenPairs) {
            int windPairTypes = 0, windTriplets = 0, windPairs = 0;
            int dragonPairTypes = 0, dragonTriplets = 0, dragonPairs = 0;
            for (int tile = 41; tile <= 47; tile++) {
                int count = count(tile);
                if (tile <= 44) {
                    if (count >= 2) windPairTypes++;
                    if (count >= 3) windTriplets++;
                    windPairs += count / 2;
                } else {
                    if (count >= 2) dragonPairTypes++;
                    if (count >= 3) dragonTriplets++;
                    dragonPairs += count / 2;
                }
            }
            fans.set(Fan.BIG_FOUR_WINDS, !sevenPairs && windTriplets == 4);
            fans.set(Fan.LITTLE_FOUR_WINDS, !sevenPairs && windPairTypes + windTriplets == 7);
            fans.set(Fan.THREE_WIND_TRIPLETS, !sevenPairs && windTriplets >= 3);
            fans.set(Fan.FOUR_WIND_PAIRS, sevenPairs && windPairTypes == 4);
            fans.set(Fan.SEVEN_WIND_PAIRS, sevenPairs && windPairs == 7);
            fans.set(Fan.SIX_WIND_PAIRS, sevenPairs && windPairs >= 6);
            fans.set(Fan.BIG_THREE_DRAGONS, !sevenPairs && dragonTriplets == 3);
            fans.set(Fan.LITTLE_THREE_DRAGONS, !sevenPairs && dragonPairTypes + dragonTriplets == 5);
            fans.set(Fan.SIX_DRAGON_PAIRS, sevenPairs && dragonPairs == 6);
            fans.set(Fan.THREE_DRAGON_PAIRS, sevenPairs && dragonPairTypes == 3);
            int valueTriplets = dragonTriplets + (count(wind) >= 3 ? 1 : 0);
            fans.set(Fan.FAN_TILE_4T, !sevenPairs && valueTriplets >= 4);
            fans.set(Fan.FAN_TILE_3T, !sevenPairs && valueTriplets >= 3);
            fans.set(Fan.FAN_TILE_2T, !sevenPairs && valueTriplets >= 2);
            fans.set(Fan.FAN_TILE_1T, !sevenPairs && valueTriplets >= 1);
            int valuePairs = dragonPairs + count(wind) / 2;
            fans.set(Fan.FAN_TILE_7P, sevenPairs && valuePairs >= 7);
            fans.set(Fan.FAN_TILE_6P, sevenPairs && valuePairs >= 6);
            fans.set(Fan.FAN_TILE_5P, sevenPairs && valuePairs >= 5);
            int groups = fanTileGroups(sevenPairs);
            fans.set(Fan.FAN_TILE_4P, groups >= 4);
            fans.set(Fan.FAN_TILE_3P, groups >= 3);
            fans.set(Fan.FAN_TILE_2P, groups >= 2);
            fans.set(Fan.FAN_TILE_1P, groups >= 1);
        }

        private void numberFans(Fans fans, List<Meld> groups, int pair, boolean sevenPairs, int kongs) {
            int ranks = 0;
            int[] suits = new int[5];
            int winds = 0, dragons = 0;
            for (int i = 0; i < counts.length; i++) {
                if (counts[i] == 0) continue;
                int tile = HandShape.tile(i);
                suits[tile / 10] += counts[i];
                if (tile < 40) ranks |= 1 << rankOf(tile);
                else if (tile <= 44) winds += counts[i];
                else dragons += counts[i];
            }
            int suitKinds = (suits[1] > 0 ? 1 : 0) + (suits[2] > 0 ? 1 : 0) + (suits[3] > 0 ? 1 : 0);
            boolean honors = suits[4] > 0;
            int kinds = Integer.bitCount(ranks);
            int min = Integer.numberOfTrailingZeros(ranks);
            int max = 31 - Integer.numberOfLeadingZeros(ranks);
            int span = max - min;
            boolean onlyTerminals = (ranks & ~((1 << 1) | (1 << 9))) == 0;
            boolean outside = sevenPairs ? onlyTerminals
                    : (pair >= 40 || terminal(pair)) && groups.stream().allMatch(m -> m.kind() == Kind.SEQUENCE
                            ? m.rank() == 2 || m.rank() == 8 : m.suit() == 4 || terminal(m.tile()));
            fans.set(Fan.ALL_HONOURS, suitKinds == 0);
            fans.set(Fan.ALL_TERMINALS, onlyTerminals && !honors);
            fans.set(Fan.ALL_TERMINALS_AND_HONOURS, onlyTerminals);
            fans.set(Fan.PURE_OUTSIDE_HAND, outside && !honors);
            fans.set(Fan.MIXED_OUTSIDE_HAND, outside);
            fans.set(Fan.FULL_FLUSH, suitKinds == 1 && !honors);
            fans.set(Fan.HALF_FLUSH, suitKinds <= 1);
            fans.set(Fan.ALL_TYPES, !sevenPairs && suitKinds == 3 && winds > 0 && dragons > 0);
            fans.set(Fan.MIXED_ONE_NUMBER, kinds <= 1);
            fans.set(Fan.TWO_NUMBERS, !honors && kinds == 2);
            fans.set(Fan.TWO_CONSECUTIVE_NUMBERS, !honors && kinds == 2 && span == 1);
            fans.set(Fan.THREE_CONSECUTIVE_NUMBERS, !honors && kinds <= 3 && span <= 2);
            fans.set(Fan.FOUR_CONSECUTIVE_NUMBERS, !honors && kinds <= 4 && span <= 3);
            fans.set(Fan.NINE_GATES, !sevenPairs && kongs == 0 && suitKinds == 1 && !honors && nineGates());
            fans.set(Fan.GAPPED_NUMBERS, !honors && kinds > 2 && gapped(ranks));
            if (!honors) {
                int axis = sevenPairs ? min + max : 2 * rankOf(pair);
                fans.set(Fan.CONNECTED_NUMBERS, connected(groups, pair, sevenPairs));
                fans.set(Fan.REFLECTED_HAND, reflected(groups, sevenPairs, axis, 0));
                int fixedSuit = sevenPairs ? reflectionSuit(suits) : pair / 10;
                fans.set(Fan.REFLECTED_HAND_2, fixedSuit > 0 && reflected(groups, sevenPairs, axis, fixedSuit));
                fans.set(Fan.COMMON_NUMBER, !sevenPairs && groups.stream().allMatch(m ->
                        Math.abs(m.rank() - rankOf(pair)) <= (m.kind() == Kind.SEQUENCE ? 1 : 0)));
            }
        }

        private boolean nineGates() {
            int suit = winning / 10;
            for (int rank = 1; rank <= 9; rank++) {
                int tile = suit * 10 + rank;
                int expected = (rank == 1 || rank == 9 ? 3 : 1) + (tile == winning ? 1 : 0);
                if (count(tile) != expected) return false;
            }
            return true;
        }

        private boolean connected(List<Meld> groups, int pair, boolean sevenPairs) {
            int[] ranks = new int[10];
            if (sevenPairs) {
                for (int rank = 1; rank <= 9; rank++)
                    for (int suit = 1; suit <= 3; suit++) ranks[rank] += count(suit * 10 + rank) / 2;
            } else {
                ranks[rankOf(pair)]++;
                for (var meld : groups) {
                    ranks[meld.rank()]++;
                    if (meld.kind() == Kind.SEQUENCE) {
                        ranks[meld.rank() - 1]++;
                        ranks[meld.rank() + 1]++;
                    }
                }
            }
            int used = 0, first = 10, last = 0;
            for (int rank = 1; rank <= 9; rank++) {
                if (ranks[rank] > 1) return false;
                if (ranks[rank] == 1) {
                    first = Math.min(first, rank);
                    last = rank;
                    used++;
                }
            }
            return used == last - first + 1;
        }

        private boolean reflected(List<Meld> groups, boolean sevenPairs, int axis, int fixedSuit) {
            if (sevenPairs) {
                for (int i = 0; i < 27; i++) {
                    if (counts[i] == 0) continue;
                    int tile = HandShape.tile(i);
                    int opposite = axis - rankOf(tile);
                    if (opposite < 1 || opposite > 9
                            || count(reflectSuit(tile / 10, fixedSuit) * 10 + opposite) != counts[i]) return false;
                }
                return true;
            }
            return groupPairs(groups, (a, b) -> a.rank() + b.rank() == axis
                    && a.suit() == reflectSuit(b.suit(), fixedSuit) && sameType(a, b), true);
        }

        private void pairFans(Fans fans) {
            int longest = 0, tripleRanks = 0;
            boolean doubleTriple = false, threeMirrors = false, twoMirrors = false;
            for (int suit = 1; suit <= 3; suit++) {
                int run = 0;
                for (int rank = 1; rank <= 9; rank++) {
                    run = count(suit * 10 + rank) >= 2 ? run + 1 : 0;
                    longest = Math.max(longest, run);
                }
                for (int other = suit + 1; other <= 3; other++) {
                    int shared = 0;
                    boolean doubleMirror = false;
                    for (int rank = 1; rank <= 9; rank++) {
                        int own = count(suit * 10 + rank), theirs = count(other * 10 + rank);
                        if (own >= 2 && theirs >= 2) shared++;
                        if (own == 4 && theirs == 4) doubleMirror = true;
                    }
                    threeMirrors |= shared >= 3 || shared >= 2 && doubleMirror;
                    twoMirrors |= shared >= 2 || doubleMirror;
                }
            }
            for (int rank = 1; rank <= 9; rank++) {
                int a = count(10 + rank), b = count(20 + rank), c = count(30 + rank);
                if (a >= 2 && b >= 2 && c >= 2) tripleRanks++;
                if (a + b + c == 12) doubleTriple = true;
            }
            fans.set(Fan.SEVEN_SHIFTED_PAIRS, longest >= 7);
            fans.set(Fan.SIX_SHIFTED_PAIRS, longest >= 6);
            fans.set(Fan.FIVE_SHIFTED_PAIRS, longest >= 5);
            fans.set(Fan.FOUR_SHIFTED_PAIRS, longest >= 4);
            fans.set(Fan.TWO_TRIPLE_PAIRS, tripleRanks >= 2 || doubleTriple);
            fans.set(Fan.MIXED_TRIPLE_PAIR, tripleRanks >= 1);
            fans.set(Fan.THREE_MIRRORED_PAIRS, threeMirrors);
            fans.set(Fan.TWO_MIRRORED_PAIRS, twoMirrors);
        }
    }

    private static void meldFans(Fans fans, List<Meld> groups) {
        int[] sequenceRanks = new int[4], tripletRanks = new int[4];
        int equivalent = 0, mixedTripletPairs = 0, meldSuits = 0;
        for (int i = 0; i < groups.size(); i++) {
            var group = groups.get(i);
            if (group.suit() < 4) {
                meldSuits |= 1 << group.suit();
                int[] ranks = group.kind() == Kind.SEQUENCE ? sequenceRanks : tripletRanks;
                ranks[group.suit()] |= 1 << group.rank();
            }
            for (var other : groups.subList(i + 1, groups.size())) {
                if (group.kind() == other.kind() && group.tile() == other.tile()) equivalent++;
                if (group.kind() != Kind.SEQUENCE && other.kind() != Kind.SEQUENCE
                        && group.suit() != other.suit() && group.rank() == other.rank()) mixedTripletPairs++;
            }
        }
        fans.set(Fan.QUADRUPLE_SEQUENCE, equivalent == 6);
        fans.set(Fan.TRIPLE_SEQUENCE, equivalent >= 3);
        fans.set(Fan.TWO_DOUBLE_SEQUENCES, equivalent == 2 || equivalent > 3);
        fans.set(Fan.DOUBLE_SEQUENCE, equivalent >= 1);
        fans.set(Fan.FOUR_SHIFTED_TRIPLETS, sameSuitPattern(tripletRanks, 1, 6, 1, 4));
        fans.set(Fan.THREE_SHIFTED_TRIPLETS, sameSuitPattern(tripletRanks, 1, 7, 1, 3));
        fans.set(Fan.FOUR_SHIFTED_SEQUENCES, sameSuitPattern(sequenceRanks, 2, 5, 1, 4));
        fans.set(Fan.THREE_SHIFTED_SEQUENCES, sameSuitPattern(sequenceRanks, 2, 6, 1, 3));
        fans.set(Fan.FOUR_CHAINED_SEQUENCES, sameSuitPattern(sequenceRanks, 2, 2, 2, 4));
        fans.set(Fan.THREE_CHAINED_SEQUENCES, sameSuitPattern(sequenceRanks, 2, 4, 2, 3));
        fans.set(Fan.PURE_STRAIGHT, sameSuitPattern(sequenceRanks, 2, 2, 3, 3));
        fans.set(Fan.MIXED_TRIPLE_TRIPLET, mixedTripletPairs == 3);
        fans.set(Fan.MIXED_TRIPLE_SEQUENCE, (sequenceRanks[1] & sequenceRanks[2] & sequenceRanks[3]) != 0);
        fans.set(Fan.MIXED_SHIFTED_TRIPLETS, mixedPattern(tripletRanks, 1, 7, 1));
        fans.set(Fan.MIXED_STRAIGHT, mixedPattern(sequenceRanks, 2, 2, 3));
        fans.set(Fan.MIRRORED_HAND, Integer.bitCount(meldSuits) == 2 && groupPairs(groups,
                (a, b) -> a.suit() < 4 && b.suit() < 4 && a.suit() != b.suit()
                        && a.rank() == b.rank() && sameType(a, b), false));
        fans.set(Fan.TWO_SHORT_STRAIGHTS, groupPairs(groups,
                (a, b) -> a.kind() == Kind.SEQUENCE && b.kind() == Kind.SEQUENCE
                        && a.suit() == b.suit() && Math.abs(a.rank() - b.rank()) == 3, false));
    }

    private static boolean groupPairs(List<Meld> groups, java.util.function.BiPredicate<Meld, Meld> matches,
                                      boolean selfMatch) {
        boolean[] used = new boolean[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            if (used[i]) continue;
            for (int j = selfMatch ? 0 : i + 1; j < groups.size(); j++) {
                if (!used[j] && matches.test(groups.get(i), groups.get(j))) {
                    used[i] = used[j] = true;
                    break;
                }
            }
            if (selfMatch && !used[i]) return false;
        }
        for (boolean matched : used) if (!matched) return false;
        return groups.size() == 4;
    }

    private static boolean sameType(Meld a, Meld b) {
        return (a.kind() == Kind.SEQUENCE) == (b.kind() == Kind.SEQUENCE);
    }

    private static boolean sameSuitPattern(int[] ranks, int first, int last, int span, int length) {
        for (int start = first; start <= last; start++) {
            int pattern = 0;
            for (int i = 0; i < length; i++) pattern |= 1 << (start + i * span);
            for (int suit = 1; suit <= 3; suit++) if ((ranks[suit] & pattern) == pattern) return true;
        }
        return false;
    }

    private static boolean mixedPattern(int[] ranks, int first, int last, int step) {
        for (int start = first; start <= last; start++)
            for (int a = 1; a <= 3; a++)
                for (int b = 1; b <= 3; b++) {
                    if (a != b && (ranks[a] & (1 << start)) != 0
                            && (ranks[b] & (1 << (start + step))) != 0
                            && (ranks[6 - a - b] & (1 << (start + 2 * step))) != 0) return true;
                }
        return false;
    }

    private static int rankOf(int tile) { return tile < 40 ? tile % 10 : 0; }

    private static boolean terminal(int tile) { return rankOf(tile) == 1 || rankOf(tile) == 9; }

    private static boolean gapped(int ranks) {
        for (int pattern : new int[] {0b1010101010, 0b10101010100, 0b10010010, 0b100100100, 0b1001001000})
            if ((ranks & ~pattern) == 0) return true;
        return false;
    }

    private static int reflectionSuit(int[] suits) {
        if (suits[2] == suits[3]) return 1;
        if (suits[1] == suits[3]) return 2;
        return suits[1] == suits[2] ? 3 : 0;
    }

    private static int reflectSuit(int suit, int fixed) {
        return fixed == 0 || fixed == suit ? suit : 6 - fixed - suit;
    }
}
