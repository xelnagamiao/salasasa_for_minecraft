package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.platform.HongqueTiles;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Hongque v1.6 actions. The shared match owns the seats, action clock and ready lifecycle. */
final class HongqueTableFlow {
    private record Kong(int index, int tile, HongqueHints.Group group) {}
    private record Plan(List<HongqueHints.Group> groups, List<Kong> kongs, HongqueHints.Score score) {}
    private record Choice(String id, String kind, int priority, List<Integer> used,
                          HongqueHints.Group group, Kong kong, Plan plan) {}

    private final LocalMatch game;
    private final Map<TablePlayer, List<Choice>> candidates = new HashMap<>();
    private final Map<TablePlayer, List<Choice>> openingClaims = new LinkedHashMap<>();
    private final Map<TablePlayer, Choice> rons = new LinkedHashMap<>();
    private final Set<TablePlayer> forcePassed = new HashSet<>();
    private final Map<TablePlayer, Choice> announced = new HashMap<>();
    private final LinkedHashMap<Integer, Set<TablePlayer>> issuedClaimWindows = new LinkedHashMap<>();
    private Map.Entry<TablePlayer, Choice> activeClaim;
    private int openingClaimTick;
    private long nextBotCall;
    private JsonObject lastDiscard, result;
    private int eventId;

    HongqueTableFlow(LocalMatch game) { this.game = game; }

    void begin() {
        result = lastDiscard = null;
        game.afterClaim = false;
        game.turn = game.dealer;
        for (int i = 0; i < 11; i++)
            for (int offset = 0; offset < 4; offset++)
                game.seats.get((game.dealer + offset) % 4).hand.add(game.wall.draw(false));
        var player = game.seats.get(game.turn);
        player.hand.add(game.wall.draw(false));
        player.drawn = true;
        openHand(List.of(), true);
    }

    JsonObject snapshot(TablePlayer player, boolean opening) {
        var rows = game.seats.stream().map(p -> {
            int seat = game.seats.indexOf(p);
            var row = obj("index", seat, "user_id", p.uid, "username", p.name, "hand_count", p.hand.size(),
                    "discards", codes(p.river), "melds", melds(p), "score", p.score, "supplements", p.supplements,
                    "online", !p.disconnected, "local_bot_kind", p.bot,
                    "score_history", p.history, "round_number_history", p.rounds);
            if (p == player || game.casual) LocalMatch.addHandProjection(row, p);
            return row;
        }).toList();
        var body = body(player, List.of());
        var actor = game.seats.get(game.turn);
        if (actor.drawn)
            body.add("pending_draw", obj("player", game.turn, "tile", actor == player || game.casual
                    ? HongqueTiles.code(cn.satori.mahjong.Java17Compat.last(actor.hand)) : "AX0"));
        body.add("players", obj("v", rows).get("v"));
        body.add("hand", obj("v", codes(player.hand)).get("v"));
        body.addProperty("max_round", game.maxRound * 4);
        body.addProperty("tips", flag(game.config, "tips", true));
        body.addProperty("pointer_tips", flag(game.config, "pointer_tips", true));
        body.addProperty("count_tips", flag(game.config, "count_tips", false));
        body.addProperty("sync_mode", opening ? "round_start" : "reconnect");
        var packet = game.packet(opening ? "game_start" : "reconnect", "hongque_state", body);
        if (game.phase == LocalMatch.Phase.READY) packet.add("settlement_sync", game.settlementSync());
        return packet;
    }

    JsonObject update(TablePlayer player, List<JsonObject> events) {
        var publicEvents = events.stream().map(event -> {
            String type = str(event, "type", "");
            int actor = num(event, "player", -1);
            if (actor < 0 || actor >= game.seats.size() || type.equals("claim_apply")) return event;
            var projected = event.deepCopy();
            if (game.casual || game.seats.get(actor) == player) {
                LocalMatch.addHandProjection(projected, game.seats.get(actor));
            } else {
                projected.remove("local_hand_index");
                if (type.equals("draw") || type.equals("supplement")) projected.addProperty("tile", "AX0");
            }
            return projected;
        }).toList();
        return game.packet("update", "hongque_state", body(player, publicEvents));
    }

    private JsonObject body(TablePlayer player, List<JsonObject> events) {
        var ask = game.asks.get(player);
        var actions = ask == null ? List.of() : LocalMatch.choices(ask);
        var display = ask == null || actions.contains("ready") ? List.<Choice>of()
                : candidates.getOrDefault(player, List.of());
        return obj("sub_rule", "hongque/v1.6", "phase", switch (game.phase) {
                    case CLAIM -> "claim"; case READY -> "round_end"; case FINISHED -> "finished"; default -> "turn";
                }, "you", game.seats.indexOf(player), "room_type", "custom", "round", game.round,
                "dealer", game.dealer, "current_player", game.turn, "state_version", game.tick,
                "action_tick", game.tick, "wall_count", game.wall.remaining(), "legal_actions", actions,
                "candidates", display.stream().map(this::wireChoice).toList(),
                "events", events, "last_discard", lastDiscard, "round_result", result);
    }

    private JsonObject wireChoice(Choice choice) {
        var tiles = choice.plan() == null ? choice.group().tiles()
                : choice.plan().groups().stream().flatMap(group -> group.tiles().stream()).toList();
        return obj("id", choice.id(), "kind", choice.kind(), "tiles", codes(tiles), "hand_tiles", codes(choice.used()));
    }

    private void send(List<JsonObject> events) {
        for (var event : events) {
            int actor = num(event, "player", -1);
            if (actor >= 0 && actor < game.seats.size() && !str(event, "type", "").equals("claim_apply"))
                game.updateHover(game.seats.get(actor), -1);
        }
        for (var p : game.seats) game.send(p, update(p, events));
        game.emitWorldView();
        for (var event : events) {
            var call = cn.salasasa.platform.PublicTableCall.fromHongque(event);
            if (call != null) game.emitWorldCall(call);
        }
    }

    private void openHand(List<JsonObject> events, boolean opening) {
        game.window(LocalMatch.Phase.HAND);
        candidates.clear();
        var player = game.seats.get(game.turn);
        boolean supplement = canSupplement(player);
        var actions = new ArrayList<String>();
        var choices = new ArrayList<Choice>();
        if (!player.hand.isEmpty()) actions.add("discard");
        if (!game.afterClaim || !supplement && player.hand.size() <= 1) {
            boolean heavenly = game.seats.stream().allMatch(seat -> seat.oldRiver.isEmpty());
            for (var plan : plans(player, player.hand, true, heavenly, game.wall.remaining() == 0)) {
                if (game.afterClaim && player.hand.size() == 1 && plan.kongs().isEmpty()) continue;
                choices.add(new Choice("win-" + choices.size(), "win", 12, List.of(), null, null, plan));
            }
            if (!choices.isEmpty()) actions.add("win");
        }
        if (player.hand.size() > 1 || supplement) {
            var options = kongs(player.hand, groups(player));
            for (Kong kong : options) {
                choices.add(new Choice("kong-" + choices.size(), "kong", 0,
                        List.of(kong.tile()), kong.group(), kong, null));
            }
            if (!options.isEmpty()) actions.add("kong");
        }
        if (supplement) actions.add("supplement");
        if (actions.isEmpty()) {
            finish(List.of(), false);
            return;
        }
        candidates.put(player, choices);
        game.ask(player, actions, new JsonObject());
        if (opening) {
            for (var seat : game.seats) game.send(seat, snapshot(seat, true));
            game.emitWorldView();
        } else send(events);
    }

    private boolean canSupplement(TablePlayer player) {
        return player.supplements < 2 && game.wall.remaining() > 0;
    }

    private void discard(TablePlayer player, int tile, JsonObject message) {
        int index = LocalMatch.discardIndex(player, tile, message, -1);
        if (index < 0) throw new IllegalArgumentException("手牌中没有这张牌");
        boolean drawn = player.drawn && index == player.hand.size() - 1;
        player.hand.remove(index);
        player.drawn = false;
        player.river.add(tile);
        player.oldRiver.add(tile);
        player.sideways.add(false);
        game.source = game.turn;
        game.lastTile = tile;
        lastDiscard = obj("player", game.source, "tile", HongqueTiles.code(tile));
        var event = event("discard", game.source, tile);
        event.addProperty("cut_class", drawn);
        event.addProperty("local_hand_index", index);
        game.window(LocalMatch.Phase.CLAIM);
        candidates.clear();
        openingClaims.clear();
        rons.clear();
        forcePassed.clear();
        announced.clear();
        activeClaim = null;
        openingClaimTick = game.tick;
        nextBotCall = 0;
        for (int distance = 1; distance < 4; distance++) {
            int seat = (game.source + distance) % 4;
            var claimant = game.seats.get(seat);
            var choices = claims(claimant, tile, distance);
            if (choices.isEmpty()) continue;
            openingClaims.put(claimant, choices);
        }
        askClaims(false);
        send(List.of(event));
        if (game.asks.isEmpty()) resolveClaims();
    }

    private List<Choice> claims(TablePlayer player, int tile, int distance) {
        var choices = new ArrayList<Choice>();
        var hand = new ArrayList<>(player.hand);
        hand.add(tile);
        for (Plan plan : plans(player, hand, false))
            choices.add(new Choice("ron-" + choices.size(), "win", 12, List.of(), null, null, plan));
        var owned = HongqueHints.mask(hand);
        for (var group : HongqueHints.groupsAt(tile)) {
            if (!owned.and(group.mask()).equals(group.mask())) continue;
            var used = new ArrayList<>(group.tiles());
            used.remove(Integer.valueOf(tile));
            if (used.size() == player.hand.size() && !canSupplement(player)) continue;
            String kind = kind(group);
            int priority = (group.rainbow() ? 12 : group.sequence() ? 6 : 9) - distance;
            choices.add(new Choice("call-" + choices.size(), kind, priority, used, group, null, null));
        }
        return choices.stream().sorted(cn.satori.mahjong.Java17Compat.reversed(Comparator.comparingInt(Choice::priority))).toList();
    }

    private void resolveClaims() {
        if (activeClaim == null) {
            draw((game.source + 1) % 4);
            return;
        }
        var first = activeClaim;
        if (!rons.isEmpty()) {
            var wins = rons.entrySet().stream().sorted(Comparator.comparingInt(
                    entry -> Math.floorMod(game.seats.indexOf(entry.getKey()) - game.source, 4))).toList();
            if (str(game.config, "hepai_way", "multi_ron").equals("head_bump")) wins = wins.subList(0, 1);
            finish(wins, true);
            return;
        }
        var player = first.getKey();
        var selected = first.getValue();
        selected.used().forEach(tile -> player.hand.remove(tile));
        var source = game.seats.get(game.source);
        cn.satori.mahjong.Java17Compat.removeLast(source.river);
        cn.satori.mahjong.Java17Compat.removeLast(source.sideways);
        int claimed = game.lastTile;
        player.melds.add(meldMask(selected.group(), claimed));
        game.turn = game.seats.indexOf(player);
        game.afterClaim = true;
        lastDiscard = null;
        var event = event(selected.kind(), game.turn, claimed);
        event.addProperty("from_player", game.source);
        event.add("tiles", obj("v", codes(selected.group().tiles())).get("v"));
        event.add("hand_tiles", obj("v", codes(selected.used())).get("v"));
        event.addProperty("silent", true);
        openHand(List.of(event), false);
    }

    private void askClaims(boolean recheck) {
        candidates.clear();
        for (var entry : openingClaims.entrySet()) {
            var player = entry.getKey();
            if (player.name.isEmpty() || forcePassed.contains(player) || rons.containsKey(player)
                    || activeClaim != null && activeClaim.getKey() == player) continue;
            var options = entry.getValue().stream().filter(choice -> activeClaim == null
                    || choice.priority() > activeClaim.getValue().priority()
                    || choice.plan() != null && activeClaim.getValue().plan() != null).toList();
            if (!options.isEmpty()) candidates.put(player, options);
        }
        // When bots have decisions in the same window, let the weaker application be seen first.
        var ordered = candidates.keySet().stream().sorted(Comparator.comparingInt(this::botPriority)
                .thenComparingInt(game.seats::indexOf)).toList();
        int botOrder = 0;
        for (var player : ordered) {
            var ask = obj("is_tactical_recheck", recheck);
            if (player.bot >= 0) ask.addProperty("bot_claim_order", botOrder++);
            game.ask(player, List.of("claim", "pass", "force_pass"), ask);
        }
        if (!ordered.isEmpty()) {
            issuedClaimWindows.put(game.tick, Set.copyOf(ordered));
            if (issuedClaimWindows.size() > 16) {
                var first = issuedClaimWindows.entrySet().iterator();
                if (first.hasNext()) { first.next(); first.remove(); }
            }
        }
    }

    private int botPriority(TablePlayer player) {
        var chosen = automatic(player);
        return str(chosen, "action", "").equals("claim") ? choice(player, chosen).priority() : 0;
    }

    boolean receiveForcePass(TablePlayer player, int tick) {
        if (game.phase != LocalMatch.Phase.CLAIM || tick < openingClaimTick || tick > game.tick
                || !issuedClaimWindows.getOrDefault(tick, Set.of()).contains(player) || rons.containsKey(player)
                || activeClaim != null && activeClaim.getKey() == player) return false;
        if (game.asks.containsKey(player)) accept(player, obj("action", "force_pass"), "force_pass");
        else forcePassed.add(player);
        return true;
    }

    boolean obsoleteClaim(TablePlayer player, JsonObject message) {
        return switch (str(message, "action", "")) {
            case "claim", "pass", "force_pass" ->
                    issuedClaimWindows.getOrDefault(num(message, "action_tick", -1), Set.of()).contains(player);
            default -> false;
        };
    }

    private void draw(int actor) {
        if (game.wall.remaining() == 0) {
            finish(List.of(), false);
            return;
        }
        game.turn = actor;
        var p = game.seats.get(actor);
        int tile = game.wall.draw(false);
        p.hand.add(tile);
        p.drawn = true;
        game.afterClaim = false;
        openHand(List.of(event("draw", actor, tile)), false);
    }

    void accept(TablePlayer p, JsonObject message, String action) {
        if (game.phase == LocalMatch.Phase.CLAIM) {
            var selected = action.equals("claim") ? choice(p, message) : null;
            if (!flag(game.asks.get(p), "is_tactical_recheck", false)) game.consumeClock(p);
            if (action.equals("force_pass")) forcePassed.add(p);
            game.answered(p, message);
            if (selected != null) {
                activeClaim = Map.entry(p, selected);
                if (selected.plan() != null) rons.put(p, selected);
                var announcement = event("claim_apply", game.seats.indexOf(p), game.lastTile);
                announcement.addProperty("kind", selected.kind());
                announcement.addProperty("from_player", game.source);
                boolean fresh = !selected.equals(announced.put(p, selected));
                game.window(LocalMatch.Phase.CLAIM);
                nextBotCall = game.now() + TimeUnit.MILLISECONDS.toNanos(500);
                askClaims(true);
                send(fresh ? List.of(announcement) : List.of());
            } else game.send(p, update(p, List.of()));
            if (game.asks.isEmpty()) resolveClaims();
            return;
        }
        game.consumeClock(p);
        switch (action) {
            case "discard" -> discard(p, HongqueTiles.id(str(message, "tile", "")), message);
            case "supplement" -> {
                int tile = game.wall.draw(true);
                p.supplements++;
                p.hand.add(tile);
                p.drawn = true;
                game.afterClaim = false;
                openHand(List.of(event("supplement", game.turn, tile)), false);
            }
            case "kong" -> {
                var motion = kong(p, choice(p, message).kong());
                if (p.hand.isEmpty()) game.afterClaim = false;
                openHand(List.of(motion), false);
            }
            case "win" -> finish(List.of(Map.entry(p, choice(p, message))), false);
            default -> throw new IllegalArgumentException("未知虹雀操作");
        }
    }

    private Choice choice(TablePlayer p, JsonObject message) {
        String id = str(message, "candidate_id", "");
        String action = str(message, "action", "");
        return candidates.getOrDefault(p, List.of()).stream()
                .filter(value -> (id.isEmpty() || value.id().equals(id)) && switch (action) {
                    case "win" -> value.plan() != null;
                    case "kong" -> value.kong() != null;
                    case "claim" -> true;
                    default -> false;
                }).findFirst().orElseThrow(() -> new IllegalArgumentException("无效的虹雀组合"));
    }

    JsonObject automatic(TablePlayer p) {
        var choices = candidates.getOrDefault(p, List.of());
        var win = choices.stream().filter(choice -> choice.plan() != null).findFirst().orElse(null);
        if (game.phase == LocalMatch.Phase.CLAIM) {
            if (p.bot != 2 && p.bot != 3) return obj("action", "pass");
            if (win != null) return obj("action", "claim", "candidate_id", win.id());
            if (!choices.isEmpty()) return obj("action", "claim", "candidate_id", cn.satori.mahjong.Java17Compat.first(choices).id());
            return obj("action", "pass");
        }
        if (win != null) return obj("action", "win", "candidate_id", win.id());
        if (p.bot != 0) {
            var kong = choices.stream().filter(choice -> choice.kong() != null).findFirst().orElse(null);
            if (kong != null) return obj("action", "kong", "candidate_id", kong.id());
            if (canSupplement(p)) return obj("action", "supplement");
        }
        int discard = p.hand.isEmpty() ? 0 : cn.satori.mahjong.Java17Compat.last(p.hand);
        if (p.bot == 2 || p.bot == 3)
            discard = p.hand.stream().min(Comparator.comparingInt(tile -> affinity(p.hand, tile))).orElse(0);
        return discard == 0 ? obj("action", "supplement")
                : obj("action", "discard", "tile", HongqueTiles.code(discard));
    }

    private static int affinity(List<Integer> hand, int tile) {
        var mask = HongqueHints.mask(hand);
        return HongqueHints.groupsAt(tile).stream().mapToInt(group -> mask.and(group.mask()).bitCount() >= 3 ? 1 : 0).sum();
    }

    private void finish(List<Map.Entry<TablePlayer, Choice>> winners, boolean ron) {
        var before = game.bySeat(player -> player.score);
        var settled = new ArrayList<JsonObject>();
        var motions = new ArrayList<JsonObject>();
        for (var winner : winners) {
            var p = winner.getKey();
            int chair = game.seats.indexOf(p);
            var plan = winner.getValue().plan();
            int tile = ron ? game.lastTile : p.drawn ? cn.satori.mahjong.Java17Compat.last(p.hand) : 0;
            for (var step : plan.kongs()) motions.add(kong(p, step));
            var hand = new ArrayList<>(p.hand);
            if (ron) hand.add(tile);
            int[] changes = new int[4];
            changes[chair] = plan.score().points();
            if (ron) changes[game.source] = -(plan.score().points() / 15) * 5;
            game.adjust(changes);
            settled.add(obj("player", chair, "hand", codes(hand), "winning_tile", HongqueTiles.code(tile),
                    "melds", melds(p), "base", plan.score().base(), "fan_total", plan.score().total(),
                    "points", plan.score().points(), "score_changes", game.deltaMap(changes), "silent", ron,
                    "fans", plan.score().fans().stream().map(fan -> obj("name", fan.name(), "value", fan.value(),
                            "count", fan.count(), "total", fan.value() * fan.count())).toList()));
        }
        if (!winners.isEmpty()) game.dealer = game.seats.indexOf(cn.satori.mahjong.Java17Compat.first(winners).getKey());
        String reason = settled.isEmpty() ? "draw" : ron ? "ron" : "self_draw";
        result = obj("reason", reason, "scores", game.bySeat(player -> player.score), "winners", settled);
        candidates.clear();
        for (int i = 0; i < game.seats.size(); i++) game.seats.get(i).baseScore = num(before, "" + i, 0);
        game.finishRound(reason, () -> send(motions));
    }

    long nextBotCall() { return nextBotCall; }

    private JsonObject kong(TablePlayer p, Kong step) {
        int claimed = claimedTile(p.melds.get(step.index()));
        if (p.drawn && cn.satori.mahjong.Java17Compat.last(p.hand) == step.tile()) p.drawn = false;
        p.hand.remove(Integer.valueOf(step.tile()));
        p.melds.set(step.index(), meldMask(step.group(), claimed));
        var event = event("kong", game.seats.indexOf(p), step.tile());
        event.addProperty("meld_index", step.index());
        event.addProperty("claimed_tile", HongqueTiles.code(claimed));
        event.add("tiles", obj("v", codes(step.group().tiles())).get("v"));
        event.add("hand_tiles", obj("v", codes(List.of(step.tile()))).get("v"));
        return event;
    }

    private JsonObject event(String type, int player, int tile) {
        return obj("id", ++eventId, "type", type, "player", player, "tile", HongqueTiles.code(tile));
    }

    private static List<Plan> plans(TablePlayer p, List<Integer> hand, boolean self) {
        return plans(p, hand, self, false, false);
    }

    private static List<Plan> plans(TablePlayer p, List<Integer> hand, boolean self, boolean heavenly, boolean last) {
        var unique = new LinkedHashMap<List<java.math.BigInteger>, Plan>();
        searchPlans(hand, groups(p), List.of(), self, heavenly, last, unique, new HashSet<>());
        return unique.values().stream().sorted(cn.satori.mahjong.Java17Compat.reversed(Comparator.comparingInt((Plan plan) -> plan.score().points()))
                .thenComparing(cn.satori.mahjong.Java17Compat.reversed(Comparator.comparingInt((Plan plan) -> plan.score().total())))
                .thenComparingInt(plan -> plan.kongs().size())).toList();
    }

    private static void searchPlans(List<Integer> hand, List<HongqueHints.Group> open, List<Kong> steps,
            boolean self, boolean heavenly, boolean last, Map<List<java.math.BigInteger>, Plan> results,
            HashSet<List<HongqueHints.Group>> visited) {
        if (!visited.add(open)) return;
        for (var partition : HongqueHints.partitions(HongqueHints.mask(hand), new HashMap<>())) {
            var all = new ArrayList<>(partition);
            all.addAll(open);
            if (all.isEmpty()) continue;
            var key = all.stream().map(HongqueHints.Group::mask).sorted().toList();
            results.putIfAbsent(key, new Plan(all, steps, HongqueHints.score(all, open.isEmpty(), heavenly, last)));
        }
        if (!self) return;
        for (var step : kongs(hand, open)) {
            var remainder = new ArrayList<>(hand);
            remainder.remove(Integer.valueOf(step.tile()));
            var melds = new ArrayList<>(open);
            melds.set(step.index(), step.group());
            var path = new ArrayList<>(steps);
            path.add(step);
            searchPlans(remainder, melds, path, true, heavenly, last, results, visited);
        }
    }

    private static List<Kong> kongs(List<Integer> hand, List<HongqueHints.Group> open) {
        var result = new ArrayList<Kong>();
        for (int i = 0; i < open.size(); i++) {
            var group = open.get(i);
            for (int tile : hand) {
                var all = new ArrayList<>(group.tiles());
                all.add(tile);
                var expanded = HongqueHints.group(all);
                if (expanded != null) result.add(new Kong(i, tile, expanded));
            }
        }
        return result;
    }

    private static List<HongqueHints.Group> groups(TablePlayer p) {
        return p.melds.stream().map(mask -> HongqueHints.group(meldTiles(mask))).toList();
    }

    private static List<JsonObject> melds(TablePlayer player) {
        return player.melds.stream().map(mask -> obj("tiles", codes(meldTiles(mask)),
                "claimed_tile", HongqueTiles.code(claimedTile(mask)))).toList();
    }

    private static List<Integer> meldTiles(List<Integer> mask) {
        var tiles = new ArrayList<Integer>();
        for (int i = 1; i < mask.size(); i += 2) tiles.add(mask.get(i));
        return tiles;
    }

    private static int claimedTile(List<Integer> mask) {
        for (int i = 0; i < mask.size(); i += 2) if (mask.get(i) == 1) return mask.get(i + 1);
        return 0;
    }

    private static List<Integer> meldMask(HongqueHints.Group group, int claimed) {
        var mask = new ArrayList<Integer>();
        for (int tile : group.tiles()) { mask.add(tile == claimed ? 1 : 0); mask.add(tile); }
        return mask;
    }

    private static String kind(HongqueHints.Group group) {
        return group.rainbow() ? "rainbow" : group.sequence() ? "sequence" : "triplet";
    }

    private static List<String> codes(List<Integer> tiles) {
        return tiles.stream().map(HongqueTiles::code).toList();
    }
}
