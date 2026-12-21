package cn.salasasa.platform;

import com.google.gson.*;

import java.util.*;

/** Bank each settlement by original seat. Current wind positions can change between hands. */
public final class MatchLedger {
    public record Player(String name, int uid, int score) {}

    public record Hand(int round, List<Integer> deltas, String description, boolean tsumo, List<Integer> totals) {
        public Hand(int round, List<Integer> deltas, String description) {
            this(round, deltas, description, false, List.of());
        }
    }

    private final Player[] players = new Player[4];
    private final int[] originals = new int[4];
    private final List<Hand> hands = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private String game = "";
    private String rule = "guobiao";
    private int round;
    private int playerCount = 4;
    private int startingScore;
    private boolean custom;

    public List<Player> players() {
        return Arrays.asList(players).subList(0, playerCount);
    }

    public List<Hand> hands() {
        return Collections.unmodifiableList(hands);
    }

    public boolean custom() {
        return custom;
    }

    public String rule() {
        return rule;
    }

    public int startingScore() {
        return startingScore;
    }

    public String formatRound(int roundIndex) {
        if (roundIndex <= 0) return "";
        if ("sichuan".equals(rule) || "hongque".equals(rule)) return "第" + roundIndex + "局";
        String winds = "东南西北";
        int windIdx = Math.floorMod((roundIndex - 1) / playerCount, 4);
        int handIdx = (roundIndex - 1) % playerCount + 1;
        if ("riichi".equals(rule)) return winds.charAt(windIdx) + "" + handIdx + "局";
        String nums = "一二三四";
        return winds.charAt(windIdx) + "" + nums.charAt(handIdx - 1) + "局";
    }

    public void clear() {
        Arrays.fill(players, null);
        Arrays.fill(originals, -1);
        seen.clear();
        hands.clear();
        game = "";
        rule = "guobiao";
        startingScore = 0;
        playerCount = 4;
        custom = false;
    }

    static int num(JsonObject o, String k, int fallback) {
        var v = o.get(k);
        return v == null || v.isJsonNull() ? fallback : v.getAsInt();
    }

    static String text(JsonObject o, String k) {
        var v = o.get(k);
        return v == null || v.isJsonNull() ? "" : v.getAsString();
    }

    public void accept(JsonObject packet) {
        if (packet.has("game_info")) snapshot(packet.getAsJsonObject("game_info"));
        if (game.isEmpty()) return;
        if (packet.has("settlement_restore")) {
            for (var replay : packet.getAsJsonArray("settlement_restore")) {
                if (!replay.isJsonObject()) continue;
                var prior = replay.getAsJsonObject();
                String priorId = text(prior, "gamestate_id");
                if ((priorId.isEmpty() || priorId.equals(game)) && prior.has("show_result_info"))
                    settle(prior.getAsJsonObject("show_result_info"));
            }
        }
        if (packet.has("show_result_info")) settle(packet.getAsJsonObject("show_result_info"));
        if (packet.has("refresh_player_tag_list_info"))
            totals(
                    packet.getAsJsonObject("refresh_player_tag_list_info")
                            .getAsJsonObject("player_to_score"));
        if (packet.has("game_end_info")) {
            var rows = packet.getAsJsonObject("game_end_info").getAsJsonObject("player_final_data");
            if (rows != null)
                for (var e : rows.entrySet()) {
                    var p = e.getValue().getAsJsonObject();
                    int seat = num(p, "original_player_index", -1);
                    if (seat < 0 || seat > 3) {
                        int uid = num(p, "user_id", -1);
                        for (int i = 0; i < 4; i++)
                            if (players[i] != null && uid > 10 && players[i].uid() == uid) seat = i;
                    }
                    if (seat >= 0 && seat < 4 && players[seat] != null)
                        setScore(seat, num(p, "score", players[seat].score));
                }
        }
    }

    private void snapshot(JsonObject g) {
        if (!g.has("gamestate_id") || !g.has("players_info")) return;
        boolean fresh = !game.equals(text(g, "gamestate_id"));
        if (fresh) clear();
        game = text(g, "gamestate_id");
        String r = text(g, "room_rule");
        if (!r.isEmpty()) rule = r.equals("GB") ? "guobiao" : r;
        boolean sanma = "riichi/sanma".equals(text(g, "sub_rule"));
        playerCount = sanma ? 3 : 4;
        if (fresh) startingScore = num(g, "starting_score", sanma ? 35000 : "riichi".equals(rule) ? 25000 : 0);
        round = num(g, "current_round", 1);
        custom = text(g, "room_type").equals("custom");
        List<List<Integer>> history = new ArrayList<>();
        List<Integer> rounds = new ArrayList<>();
        boolean hasHistory = false;
        for (var row : g.getAsJsonArray("players_info")) {
            var p = row.getAsJsonObject();
            int current = num(p, "player_index", -1),
                    orig = num(p, "original_player_index", current);
            if (orig < 0 || orig > 3 || current < 0 || current > 3) continue;
            originals[current] = orig;
            players[orig] =
                    new Player(text(p, "username"), num(p, "user_id", -1), num(p, "score", startingScore));
            JsonArray scores = p.getAsJsonArray("score_history");
            if (scores == null) continue;
            hasHistory = true;
            var numbers = p.getAsJsonArray("round_number_history");
            for (int h = 0; h < scores.size(); h++) {
                if (history.size() == h) {
                    history.add(new ArrayList<>(List.of(0, 0, 0, 0)));
                    rounds.add(
                            numbers != null && numbers.size() > h
                                    ? numbers.get(h).getAsInt()
                                    : h + 1);
                }
                history.get(h).set(orig, scores.get(h).getAsInt());
            }
        }
        if (!hasHistory) return;
        int[] running = {startingScore, startingScore, startingScore, startingScore};
        for (int h = 0; h < history.size(); h++) {
            var d = List.copyOf(history.get(h));
            for (int i = 0; i < 4; i++) running[i] += d.get(i);
            String label =
                    h < hands.size() && hands.get(h).deltas.equals(d)
                            ? hands.get(h).description
                            : "";
            boolean tsumo = h < hands.size() && hands.get(h).deltas.equals(d) && hands.get(h).tsumo;
            var row = new Hand(rounds.get(h), d, label, tsumo, List.of(running[0], running[1], running[2], running[3]));
            if (h == hands.size()) hands.add(row);
            else hands.set(h, row);
        }
    }

    private void settle(JsonObject result) {
        totals(result.getAsJsonObject("player_to_score"));
        var historyChanges = result.get("score_history_changes");
        var changes = historyChanges != null && historyChanges.isJsonObject()
                ? historyChanges.getAsJsonObject() : result.getAsJsonObject("score_changes");
        if (changes == null) return;
        String key = round + "/" + text(result, "action_tick") + "/" + changes;
        if (!seen.add(key)) return;
        // Both delta fields use original_player_index. Only player_to_score uses
        // the current wind positions and needs the translation in totals().
        List<Integer> deltas = List.of(
                num(changes, "0", 0), num(changes, "1", 0),
                num(changes, "2", 0), num(changes, "3", 0));
        String huClass = text(result, "hu_class");
        boolean isTsumo = "hu_self".equals(huClass)
                || (result.has("is_zimo") && !result.get("is_zimo").isJsonNull() && result.get("is_zimo").getAsBoolean());
        String label = huClass;
        var fan = result.getAsJsonArray("hu_fan");
        if (fan != null && !fan.isEmpty())
            label =
                    String.join(
                            " · ",
                            fan.asList().stream()
                                    .filter(JsonElement::isJsonPrimitive)
                                    .map(JsonElement::getAsString)
                                    .toList());
        if (!hands.isEmpty()) {
            var last = cn.satori.mahjong.Java17Compat.last(hands);
            if (last.round == round && last.description.isEmpty() && last.deltas.equals(deltas)) {
                hands.set(hands.size() - 1, new Hand(round, deltas, label, isTsumo, last.totals));
                return;
            }
        }
        hands.add(new Hand(round, deltas, label, isTsumo, computeTotals(deltas)));
    }

    private List<Integer> computeTotals(List<Integer> deltas) {
        int[] prev = new int[4];
        if (!hands.isEmpty() && cn.satori.mahjong.Java17Compat.last(hands).totals.size() == 4) {
            for (int i = 0; i < 4; i++) prev[i] = cn.satori.mahjong.Java17Compat.last(hands).totals.get(i);
        } else {
            Arrays.fill(prev, startingScore);
        }
        return List.of(prev[0] + deltas.get(0), prev[1] + deltas.get(1), prev[2] + deltas.get(2), prev[3] + deltas.get(3));
    }

    private void totals(JsonObject byWind) {
        if (byWind == null) return;
        for (int i = 0; i < 4; i++) {
            int orig = originals[i];
            if (orig >= 0 && players[orig] != null && byWind.has(Integer.toString(i)))
                setScore(orig, num(byWind, Integer.toString(i), players[orig].score));
        }
    }

    private void setScore(int seat, int amount) {
        Player p = players[seat];
        players[seat] = new Player(p.name, p.uid, amount);
    }
}
