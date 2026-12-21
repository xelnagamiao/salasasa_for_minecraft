package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.platform.RuleCatalog;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shared setup for Beijing's visible hun and Nanchang's wall-positioned jing. */
final class IndicatorTableFlow {
    private final LocalMatch table;
    final boolean beijing;
    final boolean nanchangStandard;
    private final List<Integer> dice = new ArrayList<>(), jingDice = new ArrayList<>();
    private final Set<TablePlayer> tianting = new HashSet<>(), discardedHun = new HashSet<>();
    private final Map<TablePlayer, Integer> reserved = new HashMap<>();
    private final Map<TablePlayer, Integer> missed = new HashMap<>();
    private final List<JsonObject> transfers = new ArrayList<>(), kongs = new ArrayList<>();
    private final int[] kongChanges = new int[4];
    private boolean openingDecision, pendingSupplement;
    private int indicator, indicatorIndex;

    IndicatorTableFlow(LocalMatch table, RuleCatalog.Spec spec) {
        this.table = table;
        beijing = spec.roomRule().equals("beijing");
        nanchangStandard = spec.subRule().equals(RuleCatalog.NANCHANG_STANDARD);
    }

    void roll(TableRandom random) {
        dice.clear();
        jingDice.clear();
        for (int i = 0; i < (beijing ? 4 : 2); i++) dice.add(1 + random.below(6));
    }

    void deal(TableRandom random) {
        tianting.clear();
        discardedHun.clear();
        reserved.clear();
        missed.clear();
        transfers.clear();
        kongs.clear();
        Arrays.fill(kongChanges, 0);
        openingDecision = pendingSupplement = false;
        int side = (dice.get(0) + dice.get(1) - 1) % 4;
        int advance = beijing ? dice.stream().mapToInt(n -> n).sum() : Collections.min(dice);
        Collections.rotate(table.wall.tiles, -((side * 34 + advance * 2) % 136));
        for (int batch = 0; batch < 3; batch++)
            for (var player : table.seats)
                for (int tile = 0; tile < 4; tile++) player.hand.add(table.wall.draw(false));
        for (var player : table.seats) player.hand.add(table.wall.draw(false));
        cn.satori.mahjong.Java17Compat.first(table.seats).hand.add(table.wall.draw(false));
        cn.satori.mahjong.Java17Compat.first(table.seats).drawn = true;
        if (beijing) {
            indicator = table.wall.draw(false);
            indicatorIndex = -1;
        } else {
            jingDice.add(1 + random.below(6));
            jingDice.add(1 + random.below(6));
            indicatorIndex = table.wall.tiles.size() - 2 * (cn.satori.mahjong.Java17Compat.first(jingDice) + cn.satori.mahjong.Java17Compat.last(jingDice));
            indicator = table.wall.tiles.get(indicatorIndex);
        }
    }

    void begin() {
        if (!beijing) {
            table.handWindow();
            return;
        }
        var choices = table.seats.subList(1, 4).stream()
                .filter(p -> !BeijingScoring.logicalWaits(p.hand, 0, special(), false).isEmpty()).toList();
        if (choices.isEmpty()) {
            table.handWindow();
            return;
        }
        openingDecision = true;
        table.window(LocalMatch.Phase.HAND);
        for (var player : choices) table.ask(player, List.of("tianting", "pass"), obj("beijing_info", info(player)));
    }

    int special() { return WildcardShapes.successor(indicator); }

    boolean isJing(int tile) { return tile == indicator || tile == special(); }

    String infoKey() { return beijing ? "beijing_info" : "nanchang_info"; }

    JsonObject info(TablePlayer viewer) {
        var info = obj("indicator", indicator, "base_hand_tiles", 13, "hand_number", table.serial,
                "dice", dice, "self_has_draw_slot", viewer != null && viewer.drawn);
        if (beijing) {
            info.addProperty("hun", special());
            info.add("tian_ting", obj("v", table.seats.stream().map(tianting::contains).toList()).get("v"));
            info.add("discarded_hun", obj("v", table.seats.stream().map(discardedHun::contains).toList()).get("v"));
        } else {
            info.addProperty("rule_version", nanchangStandard ? "nanchang-standard" : "mil-nanchang-2026");
            info.addProperty("secondary", special());
            info.addProperty("indicator_index", indicatorIndex);
            info.add("jing_dice", obj("v", jingDice).get("v"));
            info.add("declared_jingdiao", obj("v", table.seats.stream().map(reserved::containsKey).toList()).get("v"));
            if (viewer != null && reserved.containsKey(viewer)) info.addProperty("self_reserved_jing", reserved.get(viewer));
        }
        return info;
    }

    void decorate(JsonObject context, TablePlayer player, boolean self) {
        context.addProperty("indicator", indicator);
        context.addProperty("winner", table.seats.indexOf(player));
        context.addProperty("dealer", table.dealer);
        context.addProperty("payer", self ? -1 : table.source);
        if (beijing) {
            context.addProperty("discarded_hun", discardedHun.contains(player));
            context.addProperty("tianting", tianting.contains(player));
            context.addProperty("beijing_earth", table.seats.indexOf(player) != 0
                    && player.oldRiver.isEmpty() && (!self || player.drawn && !table.replacement));
        } else {
            context.add("own_discards", obj("v", player.oldRiver).get("v"));
            var jing = NanchangScoring.jing(indicator);
            context.addProperty("other_has_jing", table.seats.stream()
                    .anyMatch(other -> other != player && other.hand.stream().anyMatch(jing::contains)));
            context.addProperty("jingdiao", reserved.containsKey(player));
        }
    }

    boolean permitsWin(TablePlayer player, boolean self, JsonObject evaluation) {
        if (self) return player.drawn;
        if (beijing) return true;
        if (reserved.containsKey(player)) return false;
        int fan = effective(player, evaluation, false);
        if (fan <= missed.getOrDefault(player, -1)) return false;
        if (num(evaluation, "fixed", 0) != 0 || !canDeclare(player)) return true;
        int floor = Integer.MAX_VALUE;
        int seat = table.seats.indexOf(player);
        for (int i = 0; i < 34; i++) {
            var candidate = table.context(player, cn.salasasa.local.shape.HandShape.tile(i), false);
            candidate.addProperty("other_has_jing", true);
            candidate.addProperty("heaven", false);
            candidate.addProperty("earth", false);
            var score = LocalScoring.score("nanchang", candidate);
            if (flag(score, "win", false))
                floor = Math.min(floor, NanchangScoring.cappedFan(num(score, "fan", 0) + (seat == 0 ? 1 : 0), nanchangStandard));
        }
        return NanchangScoring.cappedFan(num(evaluation, "fan", 0) + (seat == 0 ? 1 : 0), nanchangStandard)
                > (floor == Integer.MAX_VALUE ? 6 : floor);
    }

    private int effective(TablePlayer player, JsonObject quote, boolean self) {
        int doubledFan = num(quote, "fan", 0) * 2
                + (cn.satori.mahjong.Java17Compat.first(table.seats) == player ? 2 : 0) + (self || table.source == 0 ? 1 : 0);
        return num(quote, "fixed", 0) > 0 ? 12 : nanchangStandard ? doubledFan : Math.min(12, doubledFan);
    }

    void didNotWin(TablePlayer player, int tile, boolean self) {
        if (beijing) return;
        var quote = LocalScoring.score("nanchang", table.context(player, tile, self));
        if (flag(quote, "legal", false)) missed.merge(player, effective(player, quote, self), Math::max);
    }

    void discard(TablePlayer actor, int tile, boolean drawn) {
        if (!beijing) return;
        if (!drawn) tianting.remove(actor);
        if (tile == special()) discardedHun.add(actor);
    }

    boolean locked(TablePlayer player) { return reserved.containsKey(player); }

    boolean canDeclare(TablePlayer player) {
        return !beijing && !player.wrongWin && !locked(player)
                && !NanchangScoring.jingdiao(player.hand, melds(player), NanchangScoring.jing(indicator)).isEmpty();
    }

    void declare(TablePlayer player) {
        if (!canDeclare(player)) return;
        var jing = List.of(indicator, special());
        int tile = jing.stream().filter(player.hand::contains)
                .min(java.util.Comparator.comparingInt(player::count)).orElseThrow();
        reserved.put(player, tile);
        table.activity(table.seats.indexOf(player), "nc_jingdiao", obj(infoKey(), info(null)));
    }

    boolean acceptOpening(TablePlayer player, String action, JsonObject packet) {
        if (openingDecision) {
            table.consumeClock(player);
            table.answered(player, packet);
            if (action.equals("tianting")) {
                tianting.add(player);
                table.activity(table.seats.indexOf(player), "tianting", obj(infoKey(), info(null)));
            }
            if (table.asks.isEmpty()) {
                openingDecision = false;
                table.handWindow();
            }
            return true;
        }
        if (!pendingSupplement) return false;
        if (action.equals("nc_jingdiao")) declare(player);
        pendingSupplement = false;
        table.draw(table.seats.indexOf(player), "deal_gang_tile");
        return true;
    }

    void beforeDraw(boolean tail, TablePlayer player) {
        missed.remove(player);
        if (indicatorIndex >= 0) {
            int size = table.wall.tiles.size();
            int removed = tail ? size - (table.wall.replacements() % 2 == 0 && size > 1 ? 2 : 1) : 0;
            if (indicatorIndex == removed) indicatorIndex = -1;
            else if (removed < indicatorIndex) indicatorIndex--;
        }
    }

    boolean beforeKongDraw(TablePlayer player) {
        if (!canDeclare(player)) return false;
        table.window(LocalMatch.Phase.HAND);
        pendingSupplement = true;
        table.ask(player, List.of("nc_jingdiao", "nc_draw"), obj(infoKey(), info(player)));
        return true;
    }

    boolean handMeldAllowed(TablePlayer player, int tile, String kind) {
        if (beijing) return tile != special();
        if (!kind.equals("gang") && !player.drawn) return false;
        if (!locked(player)) return true;
        if (!kind.equals("gang") && cn.satori.mahjong.Java17Compat.last(player.hand) != tile) return false;
        int remove = kind.equals("angang") ? 4 : kind.equals("gang") ? 3 : 1;
        var rest = new ArrayList<>(player.hand);
        for (int i = 0; i < remove; i++) if (!rest.remove(Integer.valueOf(tile))) return false;
        var melds = new ArrayList<>(melds(player));
        if (!kind.equals("jiagang"))
            melds.add(new ScoringMeld(tile, ScoringMeld.Kind.KONG, kind.equals("angang")));
        return rest.contains(reserved.get(player)) && !NanchangScoring.jingdiao(rest, melds,
                NanchangScoring.jing(indicator)).isEmpty();
    }

    List<Integer> honorPair(int tile, int position) {
        if (beijing || tile < 41) return List.of();
        if (tile >= 45) return position == 1 ? List.of(45,46,47).stream().filter(t -> t != tile).toList() : List.of();
        return List.of(List.of(41,42,43), List.of(41,42,44), List.of(41,43,44), List.of(42,43,44))
                .stream().filter(group -> group.contains(tile)).toList().get(position).stream().filter(t -> t != tile).toList();
    }

    void meld(TablePlayer player, int from, int tile) {
        tianting.remove(player);
        if (!beijing && NanchangScoring.jing(indicator).contains(tile))
            transfers.add(obj("payer", from, "receiver", table.seats.indexOf(player), "tile", tile));
    }

    void kong(TablePlayer player, int tile, String kind) {
        if (beijing) {
            tianting.remove(player);
            return;
        }
        int seat = table.seats.indexOf(player);
        int amount = NanchangScoring.jing(indicator).contains(tile) ? 10 : kind.equals("angang") ? 2 : 1;
        var deltas = new int[] {-amount,-amount,-amount,-amount};
        deltas[seat] = amount * 3;
        kongs.add(obj("actor", seat, "tile", tile, "kind", kind, "changes", deltas));
        for (int i = 0; i < 4; i++) kongChanges[i] += deltas[i];
    }

    List<ScoringMeld> melds(TablePlayer player) {
        return LocalScoring.scoringMelds(obj("masks", player.melds).getAsJsonArray("masks"), new ArrayList<>(), !beijing);
    }

    private int value(int tile) { return tile == indicator ? 2 : tile == special() ? 1 : 0; }
    private static int charge(int units) { return units >= 5 ? units * (units - 3) : units; }

    private int[] settleJing(int winner, int received) {
        var bases = new int[4];
        for (int i = 0; i < 4; i++) {
            var player = table.seats.get(i);
            bases[i] = player.hand.stream().mapToInt(this::value).sum() + player.river.stream().mapToInt(this::value).sum()
                    + melds(player).stream().flatMap(m -> m.tiles().stream()).mapToInt(this::value).sum();
            if (i == winner && received != 0) bases[i] += value(received);
        }
        int sole = -1;
        for (int i = 0; i < 4; i++) if (bases[i] != 0) sole = sole == -1 ? i : -2;
        var changes = new int[4];
        for (int receiver = 0; receiver < 4; receiver++) {
            int target = receiver;
            var relevant = transfers.stream().filter(e -> num(e, "receiver", -1) == target).toList();
            int prior = bases[receiver] - relevant.stream().mapToInt(e -> value(num(e, "tile", 0))).sum();
            int[] charges = new int[4];
            for (int i = 0; i < 4; i++) if (i != receiver) charges[i] = charge(bases[receiver]);
            for (var transfer : relevant) {
                int payer = num(transfer, "payer", -1), amount = value(num(transfer, "tile", 0));
                int difference = charge(prior + amount) - charge(prior) - amount;
                prior += amount;
                for (int i = 0; i < 4; i++) if (i != receiver && i != payer) charges[i] -= difference;
                charges[payer] += 2 * difference;
            }
            if (receiver == sole) {
                int lastPayer = relevant.isEmpty() ? -1 : num(cn.satori.mahjong.Java17Compat.last(relevant), "payer", -1);
                for (int i = 0; i < 4; i++) if (i != receiver)
                    charges[lastPayer < 0 ? i : lastPayer] += charge(bases[receiver]);
            }
            for (int i = 0; i < 4; i++) {
                changes[i] -= charges[i];
                changes[receiver] += charges[i];
            }
        }
        return changes;
    }

    void settle(TablePlayer winner, int tile, int from, JsonObject evaluation, String reason) {
        int seat = winner == null ? -1 : table.seats.indexOf(winner);
        table.lastWinner = seat;
        int[] win = new int[4];
        if (winner != null) {
            if (beijing) {
                int points = num(evaluation, "base", 1);
                if (from < 0) {
                    Arrays.fill(win, -points);
                    win[seat] = 3 * points;
                } else {
                    win[from] = -points;
                    win[seat] = points;
                }
            } else {
                win = ints(evaluation.getAsJsonArray("changes")).stream().mapToInt(i -> i).toArray();
            }
            if (from >= 0) {
                var giver = table.seats.get(from);
                if (table.rob) {
                    giver.hand.remove(Integer.valueOf(tile));
                    giver.drawn = false;
                } else {
                    cn.satori.mahjong.Java17Compat.removeLast(giver.river);
                    cn.satori.mahjong.Java17Compat.removeLast(giver.sideways);
                }
                if (!beijing) meld(winner, from, tile);
            }
        }
        int[] jing = beijing ? new int[4] : settleJing(seat, from >= 0 ? tile : 0);
        var adjustments = new int[4];
        for (int i = 0; i < 4; i++) adjustments[i] = win[i] + jing[i] + kongChanges[i];
        table.adjust(adjustments);
        var ledger = obj("winner", seat, "win_changes", win, "jing_changes", jing,
                "kong_changes", kongChanges, "changes", adjustments, "kong", kongs);
        var result = obj("hu_class", reason, "hepai_player_index", seat, "score_changes",
                table.deltaMap(adjustments), infoKey(), info(null));
        if (nanchangStandard) result.addProperty("next_status",
                table.round == 4 * table.maxRound && seat > 0 ? "match_end" : "round_end_by_ready");
        result.getAsJsonObject(infoKey()).add("ledger", ledger);
        if (winner != null) {
            var hand = new ArrayList<>(winner.hand);
            if (from >= 0) hand.add(tile);
            result.add("hepai_player_hand", obj("v", hand).get("v"));
            result.add("hepai_player_combination_mask", obj("v", winner.melds).get("v"));
            if (nanchangStandard) {
                String unit = num(evaluation, "fixed", 0) == 0 ? "番" : "分";
                var entries = evaluation.getAsJsonObject("fan_values").entrySet().stream()
                        .map(entry -> "NC|" + entry.getValue().getAsInt() + "|" + unit + "|" + entry.getKey()).toList();
                result.add("hu_fan", obj("v", entries).get("v"));
            } else result.add("hu_fan", evaluation.get("names"));
            result.addProperty("hu_score", num(evaluation, "base", 0));
            result.addProperty("hepai_tile", tile);
            result.addProperty("ron_discarder_index", from);
            result.addProperty("is_qianggang", table.rob);
            result.addProperty("recycle_discard", from >= 0 && !table.rob);
        }
        table.result(result, null);
        table.finishRound(winner == null ? reason : "win");
    }
}
