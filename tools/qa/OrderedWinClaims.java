package cn.salasasa.local;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

/** Compare the production referee to the declared choices for every occupied roster. */
public final class OrderedWinClaims {
    private static final int[] KINDS = {-1, 0, 2, 3};

    public static void main(String[] args) throws Exception {
        String preset = args[0];
        boolean riichi = List.of("majsoul", "tenhou").contains(preset);
        var policies = riichi ? List.of("multi_ron", "head_bump", "three_ron_abort") : List.of("multi_ron");
        int end = args.length == 3 ? Integer.parseInt(args[2]) : 256;
        try (var output = Files.newBufferedWriter(Path.of(args[1]))) {
            output.write("roster,source,action,policy,human_win_mask,response_order,winners,outcome\n");
            for (int roster = 0; roster < end; roster++) {
                for (int source = 0; source < 4; source++) {
                    int[] roles = new int[4];
                    boolean occupied = false;
                    for (int d = 0; d < 4; d++) {
                        roles[d] = KINDS[(roster >> (2 * ((source + d) % 4))) & 3];
                        occupied |= roles[d] < 0;
                    }
                    if (!occupied) continue;
                    for (boolean rob : List.of(false, true)) {
                        // The original source of the called pung is furiten on this riichi kakan.
                        int eligible = rob && riichi ? 2 : 3;
                        var respondents = new ArrayList<Integer>();
                        int eligiblePeople = 0;
                        for (int d = 1; d <= eligible; d++) {
                            if (roles[d] < 0) {
                                eligiblePeople |= 1 << d;
                            }
                            respondents.add(roles[d] < 0 ? d : 0);
                        }
                        var orders = new ArrayList<List<Integer>>();
                        permutations(respondents, 0, orders);
                        for (var policy : policies) {
                            for (int mask = 0; mask < 16; mask++) {
                                if ((mask & ~eligiblePeople) != 0) continue;
                                for (var order : orders)
                                    examine(output, preset, roster, source, roles, rob, eligible, policy, mask, order);
                            }
                        }
                    }
                }
                output.flush();
            }
        }
    }

    private static void permutations(List<Integer> items, int i, List<List<Integer>> out) {
        if (i == items.size()) {
            out.add(List.copyOf(items));
            return;
        }
        var placed = new HashSet<Integer>();
        for (int j = i; j < items.size(); j++) {
            if (!placed.add(items.get(j))) continue;
            Collections.swap(items, i, j);
            permutations(items, i + 1, out);
            Collections.swap(items, i, j);
        }
    }

    private static void examine(BufferedWriter out, String preset, int roster, int source, int[] roles,
                                boolean rob, int eligible, String policy, int mask,
                                List<Integer> order) throws Exception {
        try (var table = new MixedRareOutcomes.Game(preset, source, roles, rob, policy)) {
            table.open();
            table.privateViews();
            var game = table.g;
            var before = table.scores();
            var expected = new ArrayList<Integer>();
            for (int d = 1; d <= eligible; d++)
                if ((roles[d] < 0 && (mask & (1 << d)) != 0) || roles[d] == 2 || roles[d] == 3)
                    expected.add((source + d) % 4);
            boolean abort = game.riichi && policy.equals("three_ron_abort") && expected.size() == 3;
            boolean allPassed = expected.isEmpty();
            if (abort) expected.clear();
            if ((game.gb || (game.riichi && policy.equals("head_bump"))) && expected.size() > 1)
                expected.subList(1, expected.size()).clear();
            for (int d : order) {
                check(game.phase == LocalMatch.Phase.CLAIM, "Claim window closed before all responses");
                if (d == 0) {
                    int pending = game.asks.size();
                    int clockSteps = 0;
                    do {
                        check(++clockSteps <= 16, "Bot callback did not answer its claim");
                        table.clock.next();
                    } while (game.phase == LocalMatch.Phase.CLAIM && game.asks.size() == pending);
                    check(game.phase != LocalMatch.Phase.CLAIM || game.asks.size() == pending - 1,
                            "An independent bot callback answered multiple seats");
                    continue;
                }
                var human = table.p(d);
                check(game.phase == LocalMatch.Phase.CLAIM && game.asks.containsKey(human), "Human's choice disappeared");
                table.act(human, (mask & (1 << d)) == 0 ? "pass" : table.winnerAction(human), 0);
            }
            check(game.phase != LocalMatch.Phase.CLAIM, "Responses did not finish the claim");
            if (game.riichi && !abort) table.readyUntil(expected.size());
            check(game.roundWinners.equals(expected), "Wrong winners " + game.roundWinners + ", expected " + expected);
            if (allPassed) {
                check(game.turn == (rob ? source : (source + 1) % 4), "All-pass sent the turn to the wrong player");
                check(game.kongs == (rob ? 1 : 0), "Kong not completed exactly once after pass");
            } else if (rob) {
                check(game.kongs == 0 && table.p(0).melds.getFirst().size() == 6, "Robbed pung lost its three-tile shape");
            }
            if (abort) check(game.outcome.equals("three_ron_abort") && table.scores().equals(before), "Three-ron abort payments");
            if (game.sichuan && !expected.isEmpty()) game.settleDeferred();
            if (!allPassed) MixedRareOutcomes.verifyDeltas(table, before);
            var after = table.scores();
            check(before.stream().mapToInt(Integer::intValue).sum() == after.stream().mapToInt(Integer::intValue).sum(), "Score conservation");
            if (!expected.isEmpty()) {
                check(after.get(source) < before.get(source), "Missing payment by source");
                for (int winner : expected) check(after.get(winner) > before.get(winner), "Missing payment to " + winner);
            }
            table.privateViews();
            String arrival = order.stream().map(d -> d == 0 ? "B" : String.valueOf(d)).collect(java.util.stream.Collectors.joining(""));
            String wins = expected.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(""));
            out.write(roster + "," + source + "," + (rob ? "kakan" : "discard") + "," + policy + "," + mask + ","
                    + arrival + "," + wins + "," + (abort ? "abort" : allPassed ? "pass" : "win") + "\n");
        } catch (Throwable ex) {
            throw new AssertionError("preset=" + preset + " roster=" + roster + " source=" + source + " rob=" + rob
                    + " policy=" + policy + " mask=" + mask + " order=" + order, ex);
        }
    }

    private static void check(boolean value, String msg) {
        if (!value) throw new AssertionError(msg);
    }
}
