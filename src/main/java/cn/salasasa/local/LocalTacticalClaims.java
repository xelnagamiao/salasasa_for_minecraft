package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import com.google.gson.JsonObject;

import java.util.*;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** One discard's frozen offers, provisional announcements and bounded interrupt windows. */
final class LocalTacticalClaims {
    private enum Stage {
        OPENING,
        ANNOUNCED,
        RECHECK
    }

    private record Move(TablePlayer player, JsonObject data) {
        String action() {
            return str(data, "action", "pass");
        }

        boolean ron() {
            return action().startsWith("hu_");
        }

        int rank() {
            return switch (action()) {
                case "hu_first" -> 5;
                case "hu_second" -> 4;
                case "hu_third" -> 3;
                case "peng", "gang" -> 2;
                case "chi_left", "chi_mid", "chi_right" -> 1;
                default -> 0;
            };
        }
    }

    private final LocalMatch game;
    private final Map<TablePlayer, JsonObject> opening = new LinkedHashMap<>();
    private final Map<TablePlayer, Move> queued = new LinkedHashMap<>();
    private final Set<TablePlayer> forced = new HashSet<>(), locked = new HashSet<>();
    private final Set<Move> announced = new HashSet<>();
    private Move lead;
    private TablePlayer jingdiao;
    private long jingdiaoDeadline;
    private Stage stage;
    private int openingTick;
    private ScheduledFuture<?> callback;
    private boolean waitingForOccupant;

    LocalTacticalClaims(LocalMatch game) {
        this.game = game;
    }

    boolean enabled() {
        return !game.riichi && flag(game.config, "tactical_call", false);
    }

    void open() {
        reset();
        if (!enabled() || game.asks.isEmpty()) return;
        game.asks.forEach((player, ask) -> opening.put(player, ask.deepCopy()));
        openingTick = game.tick;
        stage = Stage.OPENING;
    }

    void reset() {
        if (callback != null) callback.cancel(false);
        callback = null;
        waitingForOccupant = false;
        stage = null;
        lead = null;
        jingdiao = null;
        jingdiaoDeadline = 0;
        opening.clear();
        forced.clear();
        locked.clear();
        queued.clear();
        announced.clear();
    }

    void resumeAfterEmptyTable() {
        if (!waitingForOccupant) return;
        waitingForOccupant = false;
        schedule(0);
    }

    boolean liveForce(TablePlayer player, int receiptTick) {
        return stage != null
                && opening.containsKey(player)
                && !locked.contains(player)
                && receiptTick >= openingTick
                && receiptTick <= game.tick;
    }

    boolean receive(TablePlayer player, JsonObject message) {
        if (stage == null) return false;
        Move move = new Move(player, message.deepCopy());
        if (move.action().equals("force_pass")) {
            // An opening force-pass in transit can arrive after the recheck's revision.
            if (locked.contains(player)) return true;
            forced.add(player);
            queued.remove(player);
        } else if (move.action().equals("nc_jingdiao") && (lead == null || !lead.ron())) {
            game.indicatorFlow.declare(player);
            jingdiao = player;
            jingdiaoDeadline = game.now() + TimeUnit.SECONDS.toNanos(graceSeconds());
            locked.add(player);
            queued.remove(player);
            game.claimDelivery.flush();
            stage = Stage.ANNOUNCED;
            if (callback != null) callback.cancel(false);
            schedule(0);
        } else if (move.rank() > 0) queued.put(player, move);
        game.answered(player, message);
        game.deadlines.remove(player);
        if (stage != Stage.ANNOUNCED && callback == null) schedule(0);
        return true;
    }

    private void schedule(long millis) {
        callback =
                game.loop.schedule(
                        () -> {
                            callback = null;
                            if (stage == null || game.phase != LocalMatch.Phase.CLAIM) return;
                            if (game.emptyTablePaused()) {
                                waitingForOccupant = true;
                                return;
                            }
                            if (game.frozen()) {
                                schedule(100);
                                return;
                            }
                            try {
                                if (stage == Stage.OPENING) selectOpening();
                                else if (stage == Stage.ANNOUNCED) recheck();
                                else collectRecheck();
                            } catch (RuntimeException ex) {
                                game.clearWindow();
                                game.phase = LocalMatch.Phase.FINISHED;
                                game.output.accept(
                                        obj("event", "failed", "message", ex.toString()));
                            }
                        },
                        millis,
                        TimeUnit.MILLISECONDS);
    }

    private void selectOpening() {
        if (queued.isEmpty()) {
            if (game.asks.isEmpty()) finish();
            return;
        }
        Comparator<Move> byRank = Comparator.comparingInt(Move::rank);
        if (!game.sichuan) {
            // Responses that arrived in the same executor turn display the lower claim first.
            lead =
                    queued.values().stream()
                            .min(
                                    byRank.thenComparingInt(
                                            m ->
                                                    Math.floorMod(
                                                            game.seats.indexOf(m.player)
                                                                    - game.source,
                                                            4)))
                            .orElseThrow();
            locked.add(lead.player);
        } else {
            boolean hasRon = queued.values().stream().anyMatch(Move::ron);
            // Ordinary Sichuan collects every live ron before ranking the farthest confirmed
            // winner. That gives intermediate seats which already passed one more opportunity.
            if (game.asks.values().stream()
                    .flatMap(a -> LocalMatch.choices(a).stream())
                    .anyMatch(a -> a.startsWith("hu_"))) return;
            if (hasRon) {
                lead = queued.values().stream().filter(Move::ron).min(byRank).orElseThrow();
                queued.values().stream().filter(Move::ron).forEach(m -> locked.add(m.player));
            } else lead = queued.values().stream().min(byRank.thenComparingInt(this::distance)).orElseThrow();
        }
        queued.remove(lead.player);
        if (!lead.ron() && opponents().isEmpty()) {
            finish();
            return;
        }
        announce();
        stage = Stage.ANNOUNCED;
        schedule(500);
    }

    private Map<TablePlayer, List<String>> opponents() {
        Map<TablePlayer, List<String>> out = new LinkedHashMap<>();
        for (var entry : opening.entrySet()) {
            TablePlayer player = entry.getKey();
            if (lead != null && player == lead.player || player.name.isEmpty() || forced.contains(player) || locked.contains(player))
                continue;
            var choices = new ArrayList<String>();
            for (String action : LocalMatch.choices(entry.getValue())) {
                int rank = new Move(player, obj("action", action)).rank();
                boolean closerEqualClaim = jingdiao != null && lead != null && rank == lead.rank()
                        && rank == 2 && distance(new Move(player, entry.getValue())) < distance(lead);
                if ((jingdiao == null || rank >= 2) && (rank > (lead == null ? 0 : lead.rank()) || closerEqualClaim))
                    choices.add(action);
            }
            if (!choices.isEmpty()) {
                choices.add("pass");
                choices.add("force_pass");
                out.put(player, choices);
            }
        }
        return out;
    }

    private Move strongestQueued(Map<TablePlayer, List<String>> competitors) {
        return queued.values().stream()
                .filter(m -> competitors.getOrDefault(m.player, List.of()).contains(m.action()))
                .max(Comparator.comparingInt(Move::rank))
                .orElse(null);
    }

    private int distance(Move move) {
        return Math.floorMod(game.seats.indexOf(move.player) - game.source, game.playerCount);
    }

    private void promote(Move next) {
        lead = next;
        if (!game.sichuan || next.ron()) locked.add(next.player);
        queued.remove(next.player);
        announce();
    }

    private void announce() {
        announced.add(lead);
        game.claimDelivery.flush();
        game.broadcast(
                game.packet(
                        "do_action",
                        "do_action_info",
                        obj(
                                "action_player",
                                game.seats.indexOf(lead.player),
                                "action_list",
                                List.of(lead.action()),
                                "action_tick",
                                game.tick,
                                "cut_tile",
                                game.lastTile,
                                "is_claim",
                                true)));
    }

    private void recheck() {
        Map<TablePlayer, List<String>> candidates = opponents();
        Move queuedClaim = strongestQueued(candidates);
        if (queuedClaim != null) {
            if (game.sichuan)
                for (Move move : queued.values())
                    if (move.ron() && candidates.containsKey(move.player)) locked.add(move.player);
            promote(queuedClaim);
            if (!opponents().isEmpty()) {
                schedule(500);
                return;
            }
            candidates = Map.of();
        }
        queued.clear();
        cancelOutstanding();
        if (candidates.isEmpty()) {
            finish();
            return;
        }
        stage = Stage.RECHECK;
        ++game.tick;
        int seconds = graceSeconds();
        for (var entry : candidates.entrySet()) {
            var player = entry.getKey();
            var details = opening.get(player).deepCopy();
            details.remove("action_list");
            details.addProperty("action_tick", game.tick);
            details.addProperty("remaining_time", seconds);
            details.addProperty("step_remaining", 0);
            details.addProperty("is_tactical_recheck", true);
            game.ask(player, entry.getValue(), details);
        }
    }

    private void collectRecheck() {
        if (game.sichuan && !game.asks.isEmpty()) return;
        Move next = strongestQueued(opponents());
        if (next != null) {
            if (game.sichuan)
                queued.values().stream().filter(Move::ron).forEach(m -> locked.add(m.player));
            promote(next);
            recheck();
        } else if (game.asks.isEmpty()) finish();
    }

    private void cancelOutstanding() {
        for (var future : game.alarms.values()) future.cancel(false);
        game.alarms.clear();
        game.asks.clear();
        game.deadlines.clear();
    }

    int graceSeconds() {
        return Math.max(1, num(game.config, "tactical_grace_seconds", game.rule.equals("nanchang") ? 3 : 5));
    }

    private void finish() {
        cancelOutstanding();
        if (jingdiao != null && lead == null) {
            long remaining = jingdiaoDeadline - game.now();
            if (remaining > 0) {
                stage = Stage.RECHECK;
                long stepMs = TimeUnit.MILLISECONDS.toNanos(1);
                schedule((remaining + stepMs - 1) / stepMs);
                return;
            }
        }
        stage = null;
        for (var entry : opening.entrySet()) {
            TablePlayer p = entry.getKey();
            var reply = game.answers.get(p);
            String action = reply == null ? "pass" : str(reply, "action", "pass");
            boolean chosen = lead != null && lead.player == p;
            boolean won =
                    chosen && lead.ron()
                            || game.sichuan && locked.contains(p) && action.startsWith("hu_");
            if (game.sichuan) {
                var offered = LocalMatch.choices(entry.getValue());
                if (game.exchange
                        && offered.contains("peng")
                        && (action.endsWith("pass") || lead == null))
                    p.passedPungs.add(normal(game.lastTile));
                if (!won
                        && !(chosen && lead.action().equals("peng"))
                        && offered.stream().anyMatch(a -> a.startsWith("hu_")))
                    p.passedRonFan =
                            Math.max(
                                    p.passedRonFan,
                                    num(
                                            LocalScoring.score(
                                                    game.rule,
                                                    game.context(p, game.lastTile, false)),
                                            "fan",
                                            0));
            }
            if (chosen) game.answers.put(p, lead.data);
            else if (!won)
                game.answers.put(p, obj("action", forced.contains(p) ? "force_pass" : "pass"));
        }
        game.resolveClaims();
    }

    boolean wasAnnounced(int seat, String action) {
        return announced.stream()
                .anyMatch(
                        move ->
                                game.seats.indexOf(move.player) == seat
                                        && move.action().equals(action));
    }
}
