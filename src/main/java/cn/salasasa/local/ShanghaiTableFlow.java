package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.ScoringMeld.Kind;
import cn.salasasa.local.shape.HandShape;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;

/** Qiaoma opening flower order, lock-hand declarations, and reciprocal contract ledger. */
final class ShanghaiTableFlow {
    private final LocalMatch table;
    private final boolean[] openingComplete = new boolean[4];
    private final List<List<Integer>> sources = List.of(new ArrayList<>(), new ArrayList<>(),
            new ArrayList<>(), new ArrayList<>());
    private final Map<TablePlayer, List<Integer>> locked = new HashMap<>();
    private final java.util.ArrayDeque<TablePlayer> pendingWinners = new java.util.ArrayDeque<>();
    private int winningTile, discardSource;
    private boolean multipleWinners;

    ShanghaiTableFlow(LocalMatch table) {
        this.table = table;
    }

    void begin() {
        java.util.Arrays.fill(openingComplete, false);
        sources.forEach(List::clear);
        locked.clear();
        pendingWinners.clear();
        multipleWinners = false;
        if (openingFlowers(0)) table.handWindow();
    }

    boolean openingFlowers(int seat) {
        if (openingComplete[seat]) return true;
        var player = table.seats.get(seat);
        while (true) {
            int flower = player.hand.stream().filter(ShanghaiScoring::flower).findFirst().orElse(0);
            if (flower == 0) break;
            player.hand.remove(Integer.valueOf(flower));
            player.flowers.add(flower);
            table.activity(seat, "buhua", obj("buhua_tile", flower, "opening_buhua", true));
            if (table.wall.remaining() == 0) {
                table.drawEnd("liuju");
                return false;
            }
            int replacement = table.wall.draw(true);
            player.hand.add(replacement);
            player.drawn = false;
            table.broadcastDraw(seat, "deal_buhua_tile", replacement, true);
        }
        openingComplete[seat] = true;
        return true;
    }

    JsonObject candidates(TablePlayer player) {
        var choices = new JsonObject();
        if (player.riichi || player.hand.stream().anyMatch(ShanghaiScoring::flower)) return choices;
        var used = new ArrayList<Integer>();
        var declared = LocalScoring.scoringMelds(obj("masks", player.melds).getAsJsonArray("masks"), used);
        for (int tile : player.hand.stream().distinct().sorted().toList()) {
            if (player.forbidden.contains(tile)) continue;
            var rest = new ArrayList<>(player.hand);
            rest.remove(Integer.valueOf(tile));
            var waits = ShanghaiScoring.waits(rest, declared.size(), used);
            if (!waits.isEmpty()) choices.add(Integer.toString(tile), obj("waits", waits).get("waits"));
        }
        return choices;
    }

    void declared(TablePlayer player) {
        player.riichi = true;
        var used = new ArrayList<Integer>();
        var declared = LocalScoring.scoringMelds(obj("masks", player.melds).getAsJsonArray("masks"), used);
        locked.put(player, ShanghaiScoring.waits(player.hand, declared.size(), used));
        var playerTags = new JsonObject();
        for (int i = 0; i < 4; i++) {
            playerTags.add(Integer.toString(i), obj("tags", table.seats.get(i).riichi
                    ? List.of("declared_ready") : List.of()).get("tags"));
        }
        table.broadcast(table.packet("refresh_player_tag_list", "refresh_player_tag_list_info",
                obj("player_to_tag_list", playerTags)));
    }

    boolean kongPreserves(TablePlayer player, String kind, int tile) {
        if (!player.riichi) return true;
        if (kind.equals("angang") && (!player.drawn || cn.satori.mahjong.Java17Compat.last(player.hand) != tile)) return false;
        var expected = locked.getOrDefault(player, List.of());
        if (expected.isEmpty()) return false;
        int remove = switch (kind) { case "angang" -> 4; case "gang" -> 3; default -> 1; };
        var rest = new ArrayList<>(player.hand);
        for (int i = 0; i < remove; i++) if (!rest.remove(Integer.valueOf(tile))) return false;
        var used = new ArrayList<Integer>();
        LocalScoring.scoringMelds(obj("masks", player.melds).getAsJsonArray("masks"), used);
        for (int i = 0; i < remove; i++) used.add(tile);
        if (kind.equals("gang")) used.add(tile);
        if (!expected.equals(ShanghaiScoring.waits(rest, player.melds.size() + (kind.equals("jiagang") ? 0 : 1), used)))
            return false;
        if (kind.equals("jiagang")) return true;
        var before = new ArrayList<>(player.hand);
        if (kind.equals("angang")) cn.satori.mahjong.Java17Compat.removeLast(before);
        for (int winning : expected) {
            var complete = new ArrayList<>(before);
            complete.add(winning);
            if (HandShape.divisions(HandShape.counts(complete), player.melds.size(), true).stream()
                    .anyMatch(split -> split.groups().stream().noneMatch(g -> !g.sequence() && g.tile() == tile)))
                return false;
        }
        return true;
    }

    boolean forcesAddedKong(TablePlayer player, List<Integer> candidates) {
        if (player.bot == 0 || !player.riichi || !player.drawn || !candidates.contains(cn.satori.mahjong.Java17Compat.last(player.hand)))
            return false;
        if (!player.flowers.isEmpty()) return true;
        var melds = LocalScoring.scoringMelds(obj("masks", player.melds).getAsJsonArray("masks"), new ArrayList<>());
        if (melds.stream().anyMatch(meld -> meld.kind() == Kind.KONG || meld.tile() >= 41 && meld.tile() <= 44))
            return true;
        for (int wind = 41; wind <= 44; wind++) if (player.count(wind) >= 3) return true;
        return false;
    }

    List<TablePlayer> firstSettlement(List<TablePlayer> winners, int tile, int source) {
        if (winners.size() < 2) return winners;
        winningTile = tile;
        discardSource = source;
        multipleWinners = true;
        pendingWinners.addAll(winners.subList(1, winners.size()));
        return List.of(cn.satori.mahjong.Java17Compat.first(winners));
    }

    boolean multipleWinners() { return multipleWinners; }

    boolean hasPendingWinners() { return !pendingWinners.isEmpty(); }

    boolean presentNextWinner() {
        if (pendingWinners.isEmpty()) return false;
        table.win(List.of(cn.satori.mahjong.Java17Compat.removeFirst(pendingWinners)), winningTile, discardSource);
        return true;
    }

    void claim(int receiver, int donor) {
        if (!table.seats.get(donor).riichi) sources.get(receiver).add(donor);
    }

    Set<Integer> partners(int winner) {
        var partners = new HashSet<Integer>();
        for (int seat = 0; seat < 4; seat++) {
            if (seat == winner) continue;
            if (contract(winner, seat) || contract(seat, winner)) partners.add(seat);
        }
        return partners;
    }

    private boolean contract(int receiver, int donor) {
        long from = sources.get(receiver).stream().filter(s -> s == donor).count();
        if (from >= 4) return true;
        if (from < 3) return false;
        var scoreMelds = LocalScoring.scoringMelds(obj("masks", table.seats.get(receiver).melds)
                .getAsJsonArray("masks"), new ArrayList<>());
        var suits = new HashSet<Integer>();
        boolean pungs = true;
        for (var meld : scoreMelds) {
            if (meld.kind() == Kind.KONG && meld.concealed()) continue;
            if (meld.tile() < 40) suits.add(meld.tile() / 10);
            if (meld.kind() == Kind.SEQUENCE) pungs = false;
        }
        return pungs || suits.size() <= 1;
    }
}
