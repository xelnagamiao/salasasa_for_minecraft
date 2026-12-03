package cn.salasasa.local.bot;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Decisions use this seat's concealed tiles, explicit legal actions and public table information
 * only.
 */
public final class BotStrategy {
    private final JsonObject view;
    private final List<Integer> hand;
    private final Set<String> actions;
    private final String rule;
    private final boolean sichuan, riichi;
    private final int melds, voidSuit;
    private final int[] visible = new int[34];

    private BotStrategy(int kind, JsonObject personal) {
        view = personal;
        hand = tiles(view, "hand");
        actions = new LinkedHashSet<>();
        for (var a : view.getAsJsonArray("actions")) actions.add(a.getAsString());
        if (actions.isEmpty()) throw new IllegalArgumentException("No legal actions for this seat");
        rule = view.has("rule") ? view.get("rule").getAsString() : "guobiao";
        sichuan = rule.equals("sichuan");
        riichi = rule.equals("riichi");
        melds = view.has("melds") ? view.getAsJsonArray("melds").size() : 0;
        voidSuit = number(view, "dingque", 0);
        for (int t : tiles(view, "visible")) markSeen(t);
    }

    public static JsonObject choose(int kind, JsonObject personal) {
        if (kind != 0 && kind != 2 && kind != 3)
            throw new IllegalArgumentException("Unknown robot ID " + kind);
        String rule = BotView.text(personal, "rule", "guobiao");
        if (kind == 2 && rule.equals("guobiao")) return GuobiaoHeuristic.efficiency(personal);
        if (kind == 2 && rule.equals("riichi")) return RiichiEfficiency.choose(personal);
        if (rule.equals("sichuan") && kind != 3) {
            var actions = BotView.actions(personal);
            if (kind == 2
                    || actions.contains("dingque")
                    || actions.contains("xueliu_exchange_three"))
                return SichuanHeuristic.efficiency(personal);
        }
        if (kind == 3 && rule.equals("riichi")) return RiichiHeuristic.choose(personal);
        if (kind == 3 && rule.equals("sichuan")) return SichuanHeuristic.choose(personal);
        if (kind == 3) return GuobiaoHeuristic.choose(personal);
        return new BotStrategy(kind, personal).chooseAction(kind);
    }

    static JsonObject efficiencyFallback(JsonObject personal) {
        return new BotStrategy(2, personal).chooseAction(2);
    }

    private JsonObject chooseAction(int kind) {
        for (String mandatory : List.of("ready", "buhua", "nuki"))
            if (actions.contains(mandatory))
                return target(
                        mandatory,
                        mandatory.equals("buhua")
                                ? hand.stream()
                                        .filter(t -> t >= 51 && t <= 58)
                                        .findFirst()
                                        .orElse(0)
                                : 0);
        if (kind == 0) {
            if (actions.contains("cut")) return discard("cut", lastLegal());
            if (actions.contains("pass")) return packet("pass");
        } else {
            if (!view.has("legal_win") || view.get("legal_win").getAsBoolean())
                for (String a : actions)
                    if (a.startsWith("hu_") || a.equals("hu") || a.equals("hora")) return packet(a);
            JsonObject kong = chooseKong();
            if (kong != null) return kong;
            if (actions.contains("riichi_cut") && !tiles(view, "riichi_candidate_cuts").isEmpty()) {
                Set<Integer> cuts = new HashSet<>(tiles(view, "riichi_candidate_cuts"));
                int index = bestCut(hand, melds, cuts).index;
                if (index >= 0) return discard("riichi_cut", index);
            }
            if (actions.contains("cut")) {
                int seat = number(view, "seat", -1);
                var declarations = view.getAsJsonArray("opponent_riichi");
                if (riichi
                        && declarations != null
                        && seat >= 0
                        && seat < declarations.size()
                        && declarations.get(seat).getAsBoolean())
                    return discard("cut", lastLegal());
                return discard("cut", bestCut(hand, melds, legalDiscards()).index);
            }
            if (actions.contains("pass")) {
                String call = chooseClaim();
                return target(call, call.equals("pass") ? 0 : number(view, "offered_tile", 0));
            }
        }
        for (String allowed :
                List.of("dealer_end", "dealer_continue", "force_pass", "pass", "jiuzhongjiupai"))
            if (actions.contains(allowed)) return packet(allowed);
        return packet(actions.iterator().next());
    }

    private Set<Integer> legalDiscards() {
        Set<Integer> legal =
                view.has("legal_discards")
                        ? new HashSet<>(tiles(view, "legal_discards"))
                        : new HashSet<>(hand);
        if (sichuan && voidSuit > 0 && hand.stream().anyMatch(t -> t / 10 == voidSuit))
            legal.removeIf(t -> t / 10 != voidSuit);
        return legal;
    }

    private int lastLegal() {
        var legal = legalDiscards();
        for (int i = hand.size() - 1; i >= 0; i--) if (legal.contains(hand.get(i))) return i;
        throw new IllegalArgumentException("No legal discard");
    }

    private JsonObject discard(String action, int index) {
        if (index < 0) throw new IllegalArgumentException("No legal discard");
        var p = target(action, hand.get(index));
        p.addProperty("cutIndex", index);
        p.addProperty(
                "cutClass",
                view.has("has_draw_slot")
                        && view.get("has_draw_slot").getAsBoolean()
                        && index == hand.size() - 1);
        return p;
    }

    private JsonObject chooseKong() {
        if (!actions.contains("angang") && !actions.contains("jiagang")) return null;
        var candidates = view.getAsJsonObject("kong_candidates");
        if (candidates == null) return null;
        Quality prior = quality(hand, melds);
        for (String action : List.of("angang", "jiagang"))
            if (actions.contains(action)) {
                for (int tile : tiles(candidates, action)) {
                    if (sichuan && tile / 10 == voidSuit) continue;
                    var after = new ArrayList<>(hand);
                    int count = action.equals("angang") ? 4 : 1;
                    if (!remove(after, tile, count)) continue;
                    if (!prior.better(quality(after, melds + (count == 4 ? 1 : 0))))
                        return target(action, tile);
                }
            }
        return null;
    }

    private String chooseClaim() {
        int incoming = number(view, "offered_tile", 0);
        if (HandShape.index(incoming) < 0) return "pass";
        int tile = HandShape.normal(incoming);
        Quality best = quality(hand, melds);
        String selected = "pass";
        for (String action :
                List.of(
                        "peng",
                        "chi_left",
                        "chi_mid",
                        "chi_right",
                        "gang",
                        "zhigang",
                        "minggang")) {
            if (!actions.contains(action)) continue;
            var rest = new ArrayList<>(hand);
            boolean kong = false;
            switch (action) {
                case "gang", "zhigang", "minggang" -> {
                    kong = true;
                    if (!remove(rest, tile, 3)) continue;
                }
                case "peng" -> {
                    if (!remove(rest, tile, 2)) continue;
                }
                default -> {
                    int[] offsets =
                            switch (action) {
                                case "chi_left" -> new int[] {-2, -1};
                                case "chi_mid" -> new int[] {-1, 1};
                                default -> new int[] {1, 2};
                            };
                    if (!remove(rest, tile + offsets[0], 1) || !remove(rest, tile + offsets[1], 1))
                        continue;
                }
            }
            Quality next =
                    kong
                            ? quality(rest, melds + 1)
                            : bestCut(rest, melds + 1, new HashSet<>(rest)).quality;
            if (next.better(best)) {
                best = next;
                selected = action;
            }
        }
        return selected;
    }

    private record Quality(int shanten, int acceptance) {
        boolean better(Quality other) {
            return shanten < other.shanten
                    || shanten == other.shanten && acceptance > other.acceptance;
        }
    }

    private record Cut(int index, Quality quality) {}

    private Cut bestCut(List<Integer> tiles, int opened, Set<Integer> legal) {
        var seen = new HashSet<Integer>();
        Cut best = new Cut(-1, new Quality(99, -1));
        for (int i = 0; i < tiles.size(); i++) {
            int cut = tiles.get(i);
            if (!legal.contains(cut) || !seen.add(cut)) continue;
            var rest = new ArrayList<>(tiles);
            rest.remove(i);
            var q = quality(rest, opened);
            if (q.better(best.quality)) best = new Cut(i, q);
        }
        return best;
    }

    private int distance(int[] c, int opened) {
        int regular = cn.salasasa.local.shape.PlatformShanten.general(c, opened);
        if (opened != 0 || java.util.Arrays.stream(c).sum() < 13) return regular;
        int pairs = 0, kinds = 0, terminals = 0, head = 0;
        for (int i = 0; i < 34; i++)
            if (c[i] > 0) {
                kinds++;
                if (c[i] > 1) pairs++;
                if (i >= 27 || i % 9 == 0 || i % 9 == 8) {
                    terminals++;
                    if (c[i] > 1) head = 1;
                }
            }
        return Math.min(
                regular, Math.min(6 - pairs + Math.max(0, 7 - kinds), 13 - terminals - head));
    }

    private Quality quality(List<Integer> tiles, int opened) {
        int[] c = counts(tiles);
        int d = distance(c, opened), acceptance = 0;
        if (d < 0) return new Quality(d, 999);
        for (int i = 0; i < 34; i++) {
            int available = 4 - visible[i] - c[i];
            if (available <= 0) continue;
            c[i]++;
            if (distance(c, opened) < d) acceptance += available;
            c[i]--;
        }
        return new Quality(d, acceptance);
    }

    private void markSeen(int raw) {
        int i = HandShape.index(raw);
        if (i >= 0) visible[i]++;
    }

    private static int[] counts(List<Integer> hand) {
        return HandShape.counts(hand.stream().filter(t -> HandShape.index(t) >= 0).toList());
    }

    private static boolean remove(List<Integer> tiles, int normalized, int n) {
        int found = 0;
        // Preserve red fives if a normal copy can perform the same call.
        for (int i = 0; i < tiles.size() && found < n; )
            if (tiles.get(i) == normalized) {
                tiles.remove(i);
                found++;
            } else i++;
        for (int i = 0; i < tiles.size() && found < n; )
            if (HandShape.normal(tiles.get(i)) == normalized) {
                tiles.remove(i);
                found++;
            } else i++;
        return found == n;
    }

    private static JsonObject target(String a, int tile) {
        var j = packet(a);
        if (tile != 0) j.addProperty("TileId", tile);
        return j;
    }

    private static JsonObject packet(String a) {
        var j = new JsonObject();
        j.addProperty("action_type", a);
        return j;
    }

    private static int number(JsonObject o, String key, int fallback) {
        return o.has(key) ? o.get(key).getAsInt() : fallback;
    }

    private static List<Integer> tiles(JsonObject o, String key) {
        var result = new ArrayList<Integer>();
        if (o != null && o.has(key))
            for (JsonElement e : o.getAsJsonArray(key)) result.add(e.getAsInt());
        return result;
    }
}
