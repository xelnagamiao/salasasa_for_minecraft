package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.riichi.Riichi;
import cn.salasasa.local.riichi.RiichiPoints;
import cn.salasasa.local.riichi.RiichiRound;
import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonObject;

import java.util.*;

/**
 * Event and settlement decisions for a riichi table. All methods run on the match
 * thread.
 */
final class RiichiTableFlow {
    private final LocalMatch game;
    private final Map<TablePlayer, Integer> endPenalties = new HashMap<>();
    private final Map<TablePlayer, JsonObject> lastTags = new HashMap<>();
    private List<TablePlayer> multiple = List.of();
    private int multipleIndex, tile, discarder;

    RiichiTableFlow(LocalMatch game) {
        this.game = game;
    }

    private JsonObject hand(TablePlayer p) {
        List<Integer> concealed = p.hand;
        if (p.drawn && concealed.size() % 3 == 2)
            concealed = concealed.subList(0, concealed.size() - 1);
        return obj("hand", concealed, "melds", p.melds, "config", game.config);
    }

    boolean furiten(TablePlayer p) {
        if (p.temporaryFuriten || p.permanentFuriten) return true;
        if (p.oldRiver.isEmpty()) return false;
        return Riichi.furiten(ints(Riichi.waits(hand(p))), p.oldRiver, false, false);
    }

    private boolean shapeWait(TablePlayer p, int tile, boolean concealedKong) {
        if (concealedKong) {
            if (!flag(game.detail, "kokushi_ankan_ron", false) || !p.melds.isEmpty()) return false;
            List<Integer> complete = new ArrayList<>(p.hand);
            complete.add(tile);
            try {
                return HandShape.thirteenOrphans(HandShape.counts(complete));
            } catch (IllegalArgumentException ex) {
                return false;
            }
        }
        return Riichi.waits(hand(p)).asList().stream().anyMatch(w -> w.getAsInt() == normal(tile));
    }

    void passedRon() {
        for (int i = 0; i < game.playerCount; i++)
            if (i != game.source) {
                TablePlayer p = game.seats.get(i);
                if ((!game.pendingNuki || game.canRobNuki(p))
                        && shapeWait(p, game.lastTile, game.rob && game.closedKong)) {
                    p.temporaryFuriten = true;
                    if (p.riichi) p.permanentFuriten = true;
                }
            }
    }

    List<String> tags(TablePlayer p, boolean owner) {
        List<String> tags = new ArrayList<>();
        if (p.riichi) {
            tags.add("riichi");
            if (game.policy.doubleRiichi(game.seats.indexOf(p))) tags.add("daburu_riichi");
            if (p.ippatsu) tags.add("ippatsu");
        }
        if (owner && furiten(p)) tags.add("furiten");
        return tags;
    }

    void publicTags(int declaration) {
        List<List<String>> privateTags = game.seats.stream().map(p -> tags(p, true)).toList();
        for (TablePlayer viewer : game.seats) {
            var map = new JsonObject();
            for (int i = 0; i < game.playerCount; i++) {
                var p = game.seats.get(i);
                var tags = privateTags.get(i);
                if (p != viewer)
                    tags = tags.stream().filter(tag -> !tag.equals("furiten")).toList();
                map.add("" + i, obj("v", tags).get("v"));
            }
            if (map.equals(lastTags.put(viewer, map)) && declaration < 0) continue;
            var data = obj("player_to_tag_list", map);
            if (declaration >= 0) {
                data.add("player_to_score", game.bySeat(p -> p.score));
                data.addProperty("riichi_sticks", game.sticks);
                data.addProperty("riichi_accepted_player_index", declaration);
            }
            game.send(
                    viewer,
                    game.packet(
                            declaration >= 0 ? "riichi_accepted" : "refresh_player_tag_list",
                            "refresh_player_tag_list_info",
                            data));
        }
    }

    static Set<Integer> forbidden(String call, int face) {
        Set<Integer> result = new HashSet<>();
        result.add(face);
        if (call.equals("chi_left") && face % 10 > 3) result.add(face - 3);
        if (call.equals("chi_right") && face % 10 < 7) result.add(face + 3);
        return result;
    }

    static boolean canDiscardAfterCall(
            List<Integer> hand, List<Integer> used, String action, int face) {
        var remaining = new ArrayList<>(hand);
        for (int id : used) if (!remaining.remove(Integer.valueOf(id))) return false;
        var prohibited = forbidden(action, face);
        return remaining.stream().anyMatch(id -> !prohibited.contains(normal(id)));
    }

    boolean ronOnlyAfterFourKans() {
        if (game.kongs < 4) return false;
        int[] counts =
                game.seats.stream()
                        .mapToInt(p -> (int) p.melds.stream().filter(m -> m.size() == 8).count())
                        .toArray();
        return RiichiRound.fourKans(counts, game.config);
    }

    void updateSnapshot(JsonObject row, TablePlayer p, TablePlayer viewer) {
        row.add("tag_list", obj("v", tags(p, p == viewer)).get("v"));
    }

    void enrichWin(JsonObject result, JsonObject evaluation, TablePlayer p, int depositCount) {
        int fan = num(evaluation, "fan", 0);
        result.addProperty("han", fan);
        result.addProperty("fu", num(evaluation, "fu", 0));
        result.addProperty("honba", game.honba);
        result.addProperty("riichi_sticks_collected", depositCount);
        result.add("dora_indicators", obj("v", game.wall.indicators(false)).get("v"));
        var ura = new ArrayList<Integer>();
        if (p.riichi) {
            var indicators = game.wall.indicators(true);
            if (flag(game.detail, "ura_dora", true)) ura.add(cn.satori.mahjong.Java17Compat.first(indicators));
            if (flag(game.detail, "kan_ura_dora", true) && flag(game.detail, "kan_dora", true))
                ura.addAll(indicators.subList(1, indicators.size()));
        }
        result.add("ura_dora_indicators", obj("v", ura).get("v"));
        for (var entry :
                Map.of("宝牌", "dora_count", "里宝牌", "ura_dora_count", "赤宝牌", "aka_count")
                        .entrySet()) {
            int count = 0;
            for (var name : evaluation.getAsJsonArray("names")) {
                String text = name.getAsString(), prefix = entry.getKey() + "*";
                if (text.startsWith(prefix))
                    count += Integer.parseInt(text.substring(prefix.length()));
            }
            result.addProperty(entry.getValue(), count);
        }
        if (evaluation.has("daiminkan_pao_liable")) {
            result.add("pao_liable_player_index", evaluation.get("daiminkan_pao_liable"));
            result.addProperty("pao_type", "大明杠岭上包付");
        }
        if (!multiple.isEmpty()) {
            result.addProperty("multi_ron", true);
            if (multipleIndex == 0) {
                var reveal = new JsonObject();
                for (TablePlayer winner : multiple)
                    reveal.add("" + game.seats.indexOf(winner), obj("v", winner.hand).get("v"));
                result.add("simultaneous_hu_hands", reveal);
            }
        }
    }

    void wrongWin(TablePlayer player, boolean self, int winTile) {
        boolean[] paid = new boolean[game.playerCount];
        for (int i = 0; i < game.playerCount; i++) paid[i] = game.seats.get(i).riichi;
        int i = game.seats.indexOf(player);
        var penalty = RiichiRound.chombo(i, 0, paid, game.config);
        int[] delta = ints(penalty.getAsJsonArray("changes")).stream().mapToInt(v -> v).toArray();
        game.adjust(delta);
        game.sticks -= num(penalty, "refunded", 0);
        endPenalties.merge(player, num(penalty, "resultPenalty", 0), Integer::sum);
        game.result(
                obj(
                        "hu_class",
                        "cuohe",
                        "hu_fan",
                        List.of("错和"),
                        "han",
                        1,
                        "fu",
                        0,
                        "hepai_player_index",
                        i,
                        "hepai_tile",
                        winTile,
                        "is_zimo",
                        self,
                        "hepai_player_hand",
                        player.hand,
                        "hepai_player_combination_mask",
                        player.melds,
                        "honba",
                        game.honba,
                        "riichi_sticks_collected",
                        0,
                        "score_changes",
                        originalDeltas(delta)),
                null);
        multiple = List.of();
        game.declaring = game.rob = false;
        game.finishRound("cuohe");
    }

    int resultPenalty(TablePlayer p) {
        return endPenalties.getOrDefault(p, 0);
    }

    void botView(JsonObject view, TablePlayer player, JsonObject ask, List<String> actions) {
        view.add(
                "opponent_discards",
                obj("v", game.seats.stream().map(p -> p.river).toList()).get("v"));
        view.add(
                "opponent_melds",
                obj("v", game.seats.stream().map(p -> p.melds).toList()).get("v"));
        view.add("dora_indicators", obj("v", game.wall.indicators(false)).get("v"));
        // Salasasa's standard four-player AI estimates live copies from rivers
        // and exposed groups. It values the turned indicators separately.
        var publicCopies = new ArrayList<>(ints(view.getAsJsonArray("visible")));
        for (int indicator : game.wall.indicators(false))
            publicCopies.remove(Integer.valueOf(indicator));
        view.add("heuristic_visible", obj("v", publicCopies).get("v"));
        view.addProperty("round_wind", (game.round - 1) / game.playerCount % 4);
        view.addProperty("dealer_seat", 0);
        view.addProperty("open_tanyao", flag(game.detail, "open_tanyao", true));
        view.addProperty("furiten", furiten(player));
        view.addProperty("wall_left", game.wall.tiles.size());
        if (ask.has("riichi_candidate_cuts"))
            view.add("riichi_waits", ask.get("riichi_candidate_cuts"));
        for (String action : actions)
            if (action.startsWith("hu_")) {
                boolean self = action.equals("hu_self");
                int tile = self ? cn.satori.mahjong.Java17Compat.last(player.hand) : game.lastTile;
                view.addProperty(
                        "legal_win",
                        flag(Riichi.score(game.context(player, tile, self)), "legal", false));
                break;
            }
    }

    JsonObject originalDeltas(int[] delta) {
        JsonObject result = new JsonObject();
        for (int i = 0; i < game.playerCount; i++) result.addProperty("" + game.seats.get(i).original, delta[i]);
        return result;
    }

    List<TablePlayer> firstStage(List<TablePlayer> winners, int winningTile, int source) {
        if (winners.size() < 2) return winners;
        multiple = List.copyOf(winners);
        multipleIndex = 0;
        tile = winningTile;
        discarder = source;
        return List.of(cn.satori.mahjong.Java17Compat.first(multiple));
    }

    boolean previousStagePaid() {
        return !multiple.isEmpty() && multipleIndex > 0;
    }

    boolean waitForNextWinner() {
        if (multipleIndex + 1 >= multiple.size()) {
            multiple = List.of();
            return false;
        }
        if (game.phase == LocalMatch.Phase.FINISHED) return true;
        game.window(LocalMatch.Phase.READY);
        game.resultId = UUID.randomUUID().toString();
        for (TablePlayer p : game.seats) game.ask(p, List.of("ready"), new JsonObject());
        game.readyStatus();
        return true;
    }

    boolean continueWin() {
        if (multiple.isEmpty()) return false;
        game.win(List.of(multiple.get(++multipleIndex)), tile, discarder);
        return true;
    }

    void settleConfirmedWins() {
        while (!multiple.isEmpty()) continueWin();
    }

    JsonObject exhaust(int[] delta) {
        List<Integer> nagashi = new ArrayList<>();
        JsonObject hands = new JsonObject(), waiting = new JsonObject();
        for (int i = 0; i < game.playerCount; i++) {
            TablePlayer p = game.seats.get(i);
            var waits = Riichi.waits(hand(p));
            if ((p.riichi || p.declareTenpai) && !waits.isEmpty()) {
                game.tenpai.add(i);
                hands.add("" + i, obj("v", p.hand).get("v"));
                waiting.add("" + i, waits);
            }
            if (RiichiPoints.nagashi(p.oldRiver, p.river.size(), !p.melds.isEmpty(), game.config))
                nagashi.add(i);
        }
        var changes = RiichiPoints.drawPayments(game.tenpai, nagashi, 0, game.config);
        for (int i = 0; i < game.playerCount; i++) delta[i] = changes.get(i).getAsInt();
        game.adjust(delta);
        return obj(
                "hu_class",
                "ryuukyoku",
                "hepai_player_index",
                -1,
                "tenpai_tiles",
                waiting,
                "tenpai_hands",
                hands,
                "exhaustive_penalty",
                Arrays.stream(delta).anyMatch(v -> v != 0),
                "nagashi_mangan_winners",
                nagashi,
                "score_changes",
                originalDeltas(delta));
    }
}
