package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** MIL 2025 Wuhan opening, single-tile kongs, four sea-bottom draws, and liability. */
final class WuhanTableFlow {
    private record Rain(int suit, Set<Integer> payers) {}
    private final LocalMatch table;
    private final Map<Integer, Rain> rain = new HashMap<>();
    private final Map<TablePlayer, Long> claimReceipts = new HashMap<>();
    private final Set<Integer> pushLiability = new HashSet<>();
    private final List<Set<Integer>> added = List.of(new HashSet<>(),new HashSet<>(),new HashSet<>(),new HashSet<>());
    private final List<JsonObject> bonusEvents = new ArrayList<>();
    private int indicator, previousGold = -1;
    private WuhanScoring.Indicator rule;
    private boolean sea;

    WuhanTableFlow(LocalMatch table) {
        this.table = table;
    }

    void deal() {
        rain.clear();
        pushLiability.clear();
        bonusEvents.clear();
        added.forEach(Set::clear);
        indicator = 0;
        rule = null;
        sea = false;
        table.wall.reserve(9);
        for (int batch = 0; batch < 3; batch++)
            for (var player : table.seats)
                for (int tile = 0; tile < 4; tile++) player.hand.add(table.wall.draw(false));
        for (var player : table.seats) player.hand.add(table.wall.draw(false));
        cn.satori.mahjong.Java17Compat.first(table.seats).hand.add(table.wall.draw(false));
        cn.satori.mahjong.Java17Compat.first(table.seats).drawn = true;
    }

    boolean special(int tile) { return rule == null ? tile == 45 : rule.special(tile); }
    boolean sea() { return sea; }
    boolean canKong() { return !sea && table.wall.tiles.size() > 13; }

    void openClaims() { claimReceipts.clear(); }

    void receiveClaim(TablePlayer player, JsonObject reply) {
        table.answers.put(player, reply);
        claimReceipts.put(player, table.now());
        resolveIfDecided();
    }

    boolean expireClaim(TablePlayer player) {
        Long received = claimReceipts.get(player);
        if (received == null) return false;
        table.consumeClock(player, received);
        table.answered(player, table.answers.get(player));
        resolveIfDecided();
        return true;
    }

    private void resolveIfDecided() {
        int best = table.answers.values().stream().mapToInt(reply -> claimRank(str(reply, "action", "pass"))).max().orElse(0);
        var undecided = table.asks.keySet().stream().filter(player -> !table.answers.containsKey(player)).toList();
        if (!undecided.isEmpty() && (best == 0 || undecided.stream().anyMatch(player -> {
            var choices = LocalMatch.choices(table.asks.get(player));
            return !choices.contains("pass") || choices.stream().anyMatch(action -> claimRank(action) >= best);
        }))) return;
        long resolvedAt = table.now();
        for (var player : List.copyOf(table.asks.keySet())) {
            table.consumeClock(player, claimReceipts.getOrDefault(player, resolvedAt));
            table.answered(player, table.answers.getOrDefault(player, obj("action", "pass")));
        }
        table.resolveClaims();
    }

    private static int claimRank(String action) {
        if (action.startsWith("hu_")) return 3;
        if (action.equals("peng") || action.equals("gang")) return 2;
        return action.startsWith("chi_") ? 1 : 0;
    }

    int playable() { return Math.max(0, table.wall.tiles.size() - visibleReserve()); }

    private int visibleReserve() {
        return sea ? table.wall.tiles.size() - table.wall.remaining() : 10 - table.wall.replacements() % 2;
    }

    private void revealIndicator() {
        if (rule != null) return;
        indicator = table.wall.draw(false);
        rule = WuhanScoring.indicator(indicator);
        table.activity(table.turn, "wuhan_indicator", obj("wuhan_info", info(null)));
    }

    void discard(int actor, int tile, boolean owed) {
        for (var entry : rain.entrySet()) {
            if (entry.getKey() != actor && tile / 10 != entry.getValue().suit())
                entry.getValue().payers().add(actor);
        }
        if (owed) pushLiability.add(actor);
        revealIndicator();
    }

    boolean owesPush(TablePlayer player) {
        if (rule == null || allPublicMinimum() || player.hand.stream().noneMatch(rule.skins()::contains)) return false;
        var rows = tableRows();
        var values = rows.stream().map(row -> WuhanScoring.tableFan(row, rule)).toList();
        for (int i = 0; i < 4; i++) {
            if (rows.get(i).open() == 0) continue;
            int own = values.get(i), lowest = Integer.MAX_VALUE;
            for (int j = 0; j < 4; j++) if (i != j) lowest = Math.min(lowest, values.get(j));
            if (own + lowest >= 10) return true;
        }
        return false;
    }

    private boolean allPublicMinimum() {
        return rule != null && tableRows().stream().mapToInt(row -> WuhanScoring.tableFan(row, rule))
                .sorted().limit(2).sum() >= 6;
    }

    void draw(boolean supplement) {
        if (!supplement && !sea && table.wall.tiles.size() <= 14) {
            sea = true;
            table.wall.reserve(Math.max(0, table.wall.tiles.size() - 4));
        }
    }

    void specialKong(TablePlayer player, int index, boolean draw) {
        if (!canKong()) throw new IllegalArgumentException("末四张不能开杠");
        boolean fromDraw = player.drawn && index == player.hand.size() - 1;
        int tile = player.hand.remove(index);
        player.drawn = false;
        player.flowers.add(tile);
        table.activity(table.turn, "buhua", obj("buhua_tile", tile, "is_mo_buhua", fromDraw, "wuhan_info", info(null)));
        revealIndicator();
        bonus(table.turn);
        table.draw(draw ? table.turn : (table.turn + 1) % 4, draw ? "deal_gang_tile" : "deal_tile");
    }

    void claim(int receiver, int payer) {
        var publicMelds = tableRows().get(receiver).melds().stream().filter(m -> !m.concealed()).toList();
        if (publicMelds.size() != 3) return;
        var suits = publicMelds.stream().flatMap(m -> m.tiles().stream()).map(t -> t / 10).distinct().toList();
        if (suits.size() == 1 && cn.satori.mahjong.Java17Compat.first(suits) < 4)
            rain.put(receiver, new Rain(cn.satori.mahjong.Java17Compat.first(suits), new HashSet<>(Set.of(payer))));
    }

    void kong(int actor, int tile, String kind) {
        if (kind.equals("jiagang")) added.get(actor).add(tile);
        bonus(actor);
    }

    private void bonus(int actor) {
        if (!bonusEvents.isEmpty() || rule == null) return;
        var row = tableRows().get(actor);
        long skins = row.specials().stream().filter(rule.skins()::contains).count();
        int units = row.melds().stream().filter(m -> m.kind() == ScoringMeld.Kind.KONG)
                .mapToInt(m -> m.concealed() ? 2 : 1).sum();
        for (int tile : row.specials()) units += tile == rule.joker() ? 2 : 1;
        if (skins < 7 && units < 10) return;
        int amount = rule.joker() >= 41 || WuhanScoring.jiang(rule.joker()) ? 200 : 100;
        var changes = new int[] {-amount,-amount,-amount,-amount};
        changes[actor] = 3 * amount;
        table.adjust(changes);
        String kind = skins >= 7 ? "七皮" : "十杠";
        bonusEvents.add(obj("kind", kind, "changes", table.deltaMap(changes)));
        table.activity(actor, "wuhan_bonus", obj("gang_score_changes", table.deltaMap(changes),
                "gang_score_type", kind, "wuhan_info", info(null)));
    }

    JsonObject info(TablePlayer viewer) {
        var rows = tableRows();
        var obligations = new JsonObject();
        rain.forEach((seat, entry) -> obligations.add(Integer.toString(seat), obj("suit", entry.suit(),
                "payers", entry.payers().stream().sorted().toList())));
        return obj("indicator", indicator == 0 ? null : indicator, "joker", rule == null ? null : rule.joker(),
                "skins", rule == null ? List.of(45) : rule.skins().stream().sorted().toList(),
                "sea", sea, "wall_reserve", visibleReserve(), "rain", obligations,
                "previous_gold", previousGold < 0 ? null : previousGold,
                "fan_by_player", rows.stream().map(row -> rule == null ? 0 : WuhanScoring.tableFan(row, rule)).toList(),
                "push_liability", pushLiability.stream().sorted().toList(),
                "self_has_draw_slot", viewer != null && viewer.drawn);
    }

    private List<WuhanScoring.Seat> tableRows() {
        var rows = new ArrayList<WuhanScoring.Seat>(4);
        for (int i = 0; i < 4; i++) {
            var player = table.seats.get(i);
            var melds = LocalScoring.scoringMelds(obj("masks", player.melds).getAsJsonArray("masks"), new ArrayList<>());
            rows.add(new WuhanScoring.Seat(melds, player.flowers, added.get(i)));
        }
        return rows;
    }

    private record Win(WuhanScoring.Fan fan, WuhanScoring.Payment payment) {}

    private Win evaluate(TablePlayer player, int tile, int source) {
        if (rule == null || source < 0 && !player.drawn || source >= 0 && (special(tile) || sea)) return null;
        var rows = tableRows();
        int winner = table.seats.indexOf(player);
        if (rows.get(winner).open() == 0) return null;
        var hand = new ArrayList<>(player.hand);
        if (source >= 0) hand.add(tile);
        var fan = WuhanScoring.evaluate(hand, rows.get(winner).melds(), rule,
                source < 0 && table.replacement, source < 0 && sea, table.rob);
        if (fan == null) return null;
        var liable = new HashSet<Integer>();
        if (!allPublicMinimum()) liable.addAll(pushLiability);
        if (source >= 0 && (table.rob || player.hand.size() == 1 && !table.seats.get(source).hand.stream()
                .allMatch(t -> WuhanScoring.jiang(t) && t != rule.joker()))) liable.add(source);
        if (fan.names().contains("清一色") && rain.containsKey(winner)) liable.addAll(rain.get(winner).payers());
        int priorSeat = -1;
        for (int i = 0; i < 4; i++) if (table.seats.get(i).original == previousGold) priorSeat = i;
        var payment = WuhanScoring.settle(fan, winner, source, rows, rule, priorSeat, liable);
        return payment == null ? null : new Win(fan, payment);
    }

    boolean canWin(TablePlayer player, int tile, int source) {
        return !player.wrongWin && evaluate(player, tile, source) != null;
    }

    void finish(TablePlayer player, int tile, int source, String outcome) {
        var info = info(null);
        info.add("bonus_events", obj("v", bonusEvents).get("v"));
        var data = obj("hu_class", outcome, "wuhan_info", info);
        if (player == null) {
            previousGold = -1;
            data.add("score_changes", table.deltaMap(new int[4]));
        } else {
            Win win = evaluate(player, tile, source);
            if (win == null) throw new IllegalArgumentException("未达到逐家六番和牌条件");
            int seat = table.seats.indexOf(player);
            var hand = new ArrayList<>(player.hand);
            if (source >= 0) {
                hand.add(tile);
                var from = table.seats.get(source);
                if (table.rob) {
                    from.hand.remove(Integer.valueOf(tile));
                    from.drawn = false;
                } else {
                    cn.satori.mahjong.Java17Compat.removeLast(from.river);
                    cn.satori.mahjong.Java17Compat.removeLast(from.sideways);
                }
            }
            table.adjust(win.payment().changes());
            previousGold = win.payment().gold() ? player.original : -1;
            int minimum = Integer.MAX_VALUE;
            for (int i = 0; i < 4; i++) if (i != seat) minimum = Math.min(minimum, win.payment().fans()[i]);
            data.addProperty("hepai_player_index", seat);
            data.addProperty("hepai_tile", tile);
            data.addProperty("hu_score", minimum);
            data.addProperty("ron_discarder_index", source);
            data.addProperty("is_qianggang", table.rob);
            data.addProperty("recycle_discard", source >= 0 && !table.rob);
            data.add("hepai_player_hand", obj("v", hand).get("v"));
            data.add("hepai_player_combination_mask", obj("v", player.melds).get("v"));
            data.add("hepai_player_huapai", obj("v", player.flowers).get("v"));
            data.add("hu_fan", obj("v", win.fan().names()).get("v"));
            data.add("score_changes", table.deltaMap(win.payment().changes()));
            info.add("detail", obj("gold", win.payment().gold(), "fan_by_player", win.payment().fans(),
                    "total", win.payment().changes()[seat], "fan_names", win.fan().names()));
        }
        info.add("round_score_changes", table.bySeat(p -> p.score - p.baseScore));
        var revealed = new JsonObject();
        for (int i = 0; i < table.playerCount; i++)
            revealed.add(Integer.toString(i), obj("hand", table.seats.get(i).hand).get("hand"));
        data.add("revealed_hands", revealed);
        table.result(data, null);
        table.finishRound(player == null ? outcome : "win");
    }
}
