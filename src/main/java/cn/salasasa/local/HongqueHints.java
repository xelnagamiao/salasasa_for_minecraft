package cn.salasasa.local;

import cn.salasasa.platform.HongqueTiles;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Client-local preview for the ranked Hongque rules. The server still adjudicates every action. */
final class HongqueHints {
    private static final int COLOURS = 14, RANKS = 9, TILE_COUNT = COLOURS * RANKS;
    private static final GroupIndex INDEX = new GroupIndex();

    private record Group(BigInteger mask, List<Integer> numbers, List<Integer> colours, int step, boolean rainbow) {
        boolean sequence() { return step != 0; }
    }

    private HongqueHints() {}

    static JsonObject waits(JsonObject request, List<Integer> hand) {
        var response = new JsonObject();
        try {
            BigInteger concealed = mask(hand);
            var open = new ArrayList<Group>();
            BigInteger owned = concealed;
            for (var entry : request.getAsJsonArray("melds")) {
                var tiles = new ArrayList<Integer>();
                var row = entry.getAsJsonArray();
                for (int i = 1; i < row.size(); i += 2) tiles.add(row.get(i).getAsInt());
                BigInteger groupMask = mask(tiles);
                var group = INDEX.groups.get(groupMask);
                if (group == null || owned.and(groupMask).signum() != 0) return response;
                owned = owned.or(groupMask);
                open.add(group);
            }
            var partitions = new HashMap<BigInteger, List<List<Group>>>();
            if (Wire.flag(request, "discard_pending", false)) {
                for (int tile : hand) response.add(Integer.toString(tile),
                        afterDiscard(concealed.clearBit(index(tile)), open, owned, partitions));
            } else response.add("0", afterDiscard(concealed, open, owned, partitions));
        } catch (IllegalArgumentException badTile) {
            return new JsonObject();
        }
        return response;
    }

    private static JsonArray afterDiscard(BigInteger hand, List<Group> open, BigInteger owned,
                                          Map<BigInteger, List<List<Group>>> memo) {
        int[] normal = new int[TILE_COUNT], kong = new int[TILE_COUNT];
        for (Group group : INDEX.groups.values()) {
            BigInteger missing = group.mask.andNot(hand);
            if (missing.bitCount() != 1 || missing.and(owned).signum() != 0) continue;
            int slot = missing.getLowestSetBit();
            for (var rest : partitions(hand.andNot(group.mask), memo)) {
                var all = new ArrayList<>(open);
                all.add(group);
                all.addAll(rest);
                normal[slot] = Math.max(normal[slot], points(all, open.isEmpty()));
            }
        }
        for (int i = 0; i < open.size(); i++) {
            BigInteger meld = open.get(i).mask;
            for (Group extended : INDEX.byTile.get(meld.getLowestSetBit())) {
                if (!extended.mask.and(meld).equals(meld)) continue;
                BigInteger added = extended.mask.xor(meld);
                BigInteger missing = added.andNot(hand);
                if (missing.bitCount() != 1 || missing.and(owned).signum() != 0) continue;
                int slot = missing.getLowestSetBit();
                if (normal[slot] > 0) continue;
                for (var rest : partitions(hand.andNot(added), memo)) {
                    var all = new ArrayList<>(open);
                    all.set(i, extended);
                    all.addAll(rest);
                    kong[slot] = Math.max(kong[slot], points(all, false));
                }
            }
        }
        var rows = new JsonArray();
        for (int i = 0; i < TILE_COUNT; i++) {
            if (normal[i] <= 0 && kong[i] <= 0) continue;
            var row = Wire.obj("tile", id(i), "points", Math.max(normal[i], kong[i]));
            if (normal[i] == 0) row.addProperty("only", "tsumo");
            rows.add(row);
        }
        return rows;
    }

    private static List<List<Group>> partitions(BigInteger hand, Map<BigInteger, List<List<Group>>> memo) {
        if (hand.signum() == 0) return List.of(List.of());
        var known = memo.get(hand);
        if (known != null) return known;
        var choices = new ArrayList<List<Group>>();
        for (Group group : INDEX.byTile.get(hand.getLowestSetBit())) {
            if (!hand.and(group.mask).equals(group.mask)) continue;
            for (var rest : partitions(hand.xor(group.mask), memo)) {
                var groups = new ArrayList<Group>();
                groups.add(group);
                groups.addAll(rest);
                choices.add(groups);
            }
        }
        memo.put(hand, choices);
        return choices;
    }

    private static int points(List<Group> groups, boolean closed) {
        int base = (closed ? 5 : 3), fan = closed ? 1 : 0;
        int coverage = 0, rainbow = 0, total = 0;
        int[] colourCounts = new int[COLOURS];
        var matches = new HashMap<List<Integer>, Integer>();
        var triplets = new HashMap<Integer, Integer>();
        var sequences = new HashMap<List<Integer>, Integer>();
        var mirror = new HashMap<List<Integer>, Integer>();
        var numbers = new java.util.TreeSet<Integer>();
        var runs = new ArrayList<Group>();
        boolean terminal = true, pure = true, half = true;
        for (Group group : groups) {
            int size = group.numbers.size();
            base += size - 3;
            total += size;
            numbers.addAll(group.numbers);
            terminal &= group.numbers.contains(1) || group.numbers.contains(9);
            if (group.rainbow) rainbow++;
            if (group.sequence()) {
                runs.add(group);
                sequences.merge(group.numbers, 1, Integer::sum);
                if (!group.rainbow && group.colours.getFirst().equals(group.colours.getLast())) fan++;
            } else {
                triplets.merge(group.numbers.getFirst(), 1, Integer::sum);
                if (size >= 4) fan++;
            }
            matches.merge(group.colours, 1, Integer::sum);
            mirror.merge(group.numbers, 1, Integer::sum);
            for (int colour : group.colours) {
                colourCounts[colour]++;
                coverage |= 1 << (colour / 2);
                if ((colour & 1) == 1) coverage |= 1 << ((colour / 2 + 1) % 7);
                pure &= (colour & 1) == 0;
                half &= (colour & 1) == 1;
            }
        }
        fan += stacked(triplets, 2, 6, 12) + stacked(sequences, 1, 3, 6) + stacked(matches, 2, 6, 12);
        int max = java.util.Arrays.stream(colourCounts).max().orElse(0);
        if (max >= 7) fan += max >= 9 ? 6 : 3;
        if (rainbow > 0) fan += rainbow >= 2 ? 12 : 6;
        long levels = java.util.Arrays.stream(colourCounts).filter(count -> count > 0).count();
        int primary = Integer.bitCount(coverage);
        if (primary == 1) fan += 18;
        else if (levels == 14) fan += 12;
        else if (levels == total) fan += 6;
        else if (primary == 2) fan += 12;
        else if (primary == 3) fan += 6;
        if (pure || half) fan += 2;
        if (numbers.size() == 1) fan += 18;
        else if (numbers.size() == 2) fan += 12;
        else if (numbers.size() == 3 && arithmetic(List.copyOf(numbers))) fan += 6;
        else if (fitsFourSlots(numbers)) fan += 3;
        if (terminal) fan += 2;
        if (mirror.entrySet().stream().allMatch(row -> row.getValue().equals(mirror.get(
                row.getKey().reversed().stream().map(n -> 10 - n).toList())))) fan += 2;
        if (runs.isEmpty() && numbers.size() > 2) fan += 3;
        if (runs.size() == groups.size()) fan++;
        fan += switch (groups.size()) { case 1 -> 6; case 2 -> 3; case 3 -> 1; default -> 0; };
        if (hasDragon(runs)) fan += 3;
        fan += consecutive(runs);
        return fan == 0 ? 1 : base * fan;
    }

    private static int stacked(Map<?, Integer> counts, int two, int three, int four) {
        return counts.values().stream().mapToInt(n -> n >= 4 ? four : n == 3 ? three : n == 2 ? two : 0).sum();
    }

    private static boolean arithmetic(List<Integer> sequence) {
        int step = sequence.get(1) - sequence.getFirst();
        if (step <= 0) return false;
        for (int i = 2; i < sequence.size(); i++) if (sequence.get(i) - sequence.get(i - 1) != step) return false;
        return true;
    }

    private static boolean fitsFourSlots(java.util.Set<Integer> numbers) {
        if (numbers.size() < 3 || numbers.size() > 4) return false;
        for (int step = 1; step <= 2; step++)
            for (int n = 1; n + 3 * step <= 9; n++)
                if (java.util.Set.of(n, n + step, n + 2 * step, n + 3 * step).containsAll(numbers)) return true;
        return false;
    }

    private static boolean hasDragon(List<Group> runs) {
        int[] covered = new int[1];
        subsets(runs, selected -> {
            if (selected.isEmpty() || selected.size() > 3 || selected.stream().map(Group::step).distinct().count() != 1) return;
            var numbers = selected.stream().flatMap(g -> g.numbers.stream()).toList();
            if (numbers.size() == 9 && new HashSet<>(numbers).size() == 9) covered[0] = 1;
        });
        return covered[0] != 0;
    }

    private static int consecutive(List<Group> runs) {
        int[] best = new int[1];
        subsets(runs, selected -> {
            int size = selected.size();
            if (size < 3 || size > 4 || size <= best[0]) return;
            if (selected.stream().map(Group::step).distinct().count() != 1
                    || selected.stream().mapToInt(g -> g.numbers.size()).distinct().count() != 1) return;
            var starts = selected.stream().map(g -> g.numbers.getFirst()).sorted().toList();
            if (arithmetic(starts)) best[0] = size;
        });
        return best[0] == 4 ? 6 : best[0] == 3 ? 3 : 0;
    }

    private static void subsets(List<Group> groups, Consumer<List<Group>> visit) {
        for (int mask = 1; mask < (1 << groups.size()); mask++) {
            var selected = new ArrayList<Group>();
            for (int i = 0; i < groups.size(); i++) if ((mask & (1 << i)) != 0) selected.add(groups.get(i));
            visit.accept(selected);
        }
    }

    private static BigInteger mask(List<Integer> tiles) {
        BigInteger mask = BigInteger.ZERO;
        for (int tile : tiles) {
            int bit = index(tile);
            if (mask.testBit(bit)) throw new IllegalArgumentException("Duplicate Hongque tile");
            mask = mask.setBit(bit);
        }
        return mask;
    }

    private static int id(int slot) { return 1001 + (slot / RANKS) * 10 + slot % RANKS; }

    private static int index(int id) {
        if (id < 1001 || id > 1139 || HongqueTiles.code(id) == null) throw new IllegalArgumentException("Invalid Hongque tile");
        return (id - 1000) / 10 * RANKS + (id % 10) - 1;
    }

    private static final class GroupIndex {
        final Map<BigInteger, Group> groups = new HashMap<>();
        final List<List<Group>> byTile = new ArrayList<>(TILE_COUNT);

        GroupIndex() {
            for (int i = 0; i < TILE_COUNT; i++) byTile.add(new ArrayList<>());
            for (int step = 1; step <= 2; step++)
                for (int rank = 1; rank <= 9; rank++)
                    for (int colour = 0; colour < COLOURS; colour++)
                        addRun(rank, 0, colour, step, COLOURS / step);
            for (int step = -4; step <= 4; step++) {
                if (step == 0) continue;
                for (int rank = 1; rank <= 9; rank++)
                    for (int colour = 0; colour < COLOURS; colour++)
                        for (int advance = 0; advance <= 2; advance++)
                            addRun(rank, step, colour, advance, 9);
            }
        }

        private void addRun(int rank, int step, int colour, int advance, int max) {
            BigInteger mask = BigInteger.ZERO;
            var numbers = new ArrayList<Integer>();
            var colours = new ArrayList<Integer>();
            int coverage = 0;
            for (int i = 0; i < max && rank >= 1 && rank <= 9; i++, rank += step, colour = (colour + advance) % COLOURS) {
                mask = mask.setBit(colour * RANKS + rank - 1);
                numbers.add(rank);
                colours.add(colour);
                coverage |= 1 << (colour / 2);
                if ((colour & 1) == 1) coverage |= 1 << ((colour / 2 + 1) % 7);
                if (i < 2 || groups.containsKey(mask)) continue;
                var group = new Group(mask, numbers.stream().sorted().toList(), colours.stream().sorted().toList(),
                        Math.abs(step), Integer.bitCount(coverage) == 7);
                groups.put(mask, group);
                for (BigInteger bits = mask; bits.signum() != 0; bits = bits.clearBit(bits.getLowestSetBit()))
                    byTile.get(bits.getLowestSetBit()).add(group);
            }
        }
    }
}
