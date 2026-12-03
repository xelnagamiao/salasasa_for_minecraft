package cn.salasasa.local;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.math.BigInteger;
import static cn.salasasa.local.Wire.*;

/** All ordered four-seat rosters with a human, through real private requests and scheduled bot turns. */
public final class MixedSeatMatrix {
    private static final int[] KINDS = {-1, 0, 2, 3};
    private static final String[] SPEEDS = {"instant", "fast", "medium", "slow"};

    private static final class Alarm extends FutureTask<Void> implements ScheduledFuture<Void> {
        final long due, order;
        final Clock owner;

        Alarm(Runnable task, long due, long order, Clock owner) {
            super(task, null);
            this.due = due;
            this.order = order;
            this.owner = owner;
        }

        public long getDelay(TimeUnit unit) {
            return unit.convert(due - owner.clock, TimeUnit.NANOSECONDS);
        }
        public int compareTo(Delayed value) {
            Alarm other = (Alarm) value;
            return due != other.due ? Long.compare(due, other.due) : Long.compare(order, other.order);
        }
    }

    /** Only the wait is virtual. The actual bot, timeout, exchange and claim callbacks run unmodified. */
    static final class Clock extends ScheduledThreadPoolExecutor {
        final PriorityQueue<Alarm> timers = new PriorityQueue<>();
        long clock, sequence;
        Clock() { super(1); }
        @Override public ScheduledFuture<?> schedule(Runnable callback, long delay, TimeUnit unit) {
            var alarm = new Alarm(callback, clock + unit.toNanos(delay), ++sequence, this);
            timers.add(alarm);
            return alarm;
        }
        void next() throws Exception {
            Alarm next;
            do { next = timers.remove(); } while (next.isCancelled());
            clock = next.due;
            next.run();
            // Completing a real turn cancels that turn's alarm, including its own callback.
            if (!next.isCancelled()) next.get();
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void validateOpening(LocalMatch game, List<JsonObject> events) {
        for (var entry : events) {
            var packet = entry.getAsJsonObject("packet");
            if (packet == null) continue;
            var ask = packet.getAsJsonObject("ask_hand_action_info");
            if (ask == null || !flag(ask, "opening_buhua_complete", false)) continue;
            require(num(ask, "player_index", -1) == 0, "Wrong player has first discard");
            var viewer = game.identities.get(UUID.fromString(str(entry,"player","")));
            require(LocalMatch.choices(ask).contains("cut") == (viewer == game.seats.getFirst()),
                    "First discard available to the wrong seat");
        }
    }

    record Result(int cuts, int round, String finish) {}

    static Result play(String preset, String speed, int encoded, int target, long seed,
                       JsonObject settings, boolean varyHumanDecisions) throws Exception {
        return play(preset, speed, encoded, target, seed, settings, varyHumanDecisions, null);
    }

    private static Result play(String preset, String speed, int encoded, int target, long seed,
                       JsonObject settings, boolean varyHumanDecisions, Consumer<LocalMatch> capture) throws Exception {
        var names = new LinkedHashMap<UUID,String>();
        var bots = new HashMap<UUID,Integer>();
        for (int i=0; i<4; i++) {
            var id = new UUID(0, i + 1);
            names.put(id, "Seat" + i);
            int kind = KINDS[encoded >> (2*i) & 3];
            if (kind >= 0) bots.put(id, kind);
        }
        var config = obj("random_seed", "%064x".formatted(seed), "bot_speed", speed, "game_round", 1);
        settings.entrySet().forEach(e -> config.add(e.getKey(), e.getValue()));
        String witness = names.keySet().stream().filter(id -> !bots.containsKey(id)).findFirst().orElseThrow().toString();
        var events = new ArrayList<JsonObject>();
        try (var clock = new Clock()) {
            var game = new LocalMatch(clock, events::add, preset, names, bots, config);
            for (var setting : settings.entrySet()) {
                if ("detailed_config".equals(setting.getKey())) {
                    for (var detail : setting.getValue().getAsJsonObject().entrySet()) {
                        require(detail.getValue().equals(game.detail.get(detail.getKey())), "Lost " + detail);
                    }
                } else {
                    var expected = setting.getValue();
                    // Salasasa's Guobiao room validator fixes these three fields for Jinluo.
                    if (flag(settings, "jinluo_mode", false)) {
                        expected = switch (setting.getKey()) {
                            case "hepai_limit" -> new com.google.gson.JsonPrimitive(8);
                            case "open_cuohe", "tian_di_ren_he" -> new com.google.gson.JsonPrimitive(true);
                            default -> expected;
                        };
                    }
                    require(expected.equals(game.config.get(setting.getKey())), "Lost " + setting);
                }
            }
            game.start();
            int iterations=0, allCuts=0;
            boolean votedEnd = false;
            while (++iterations < 12000) {
                for (var entry : events) {
                    require(!str(entry, "event", "").equals("failed"), entry.toString());
                    var packet = entry.getAsJsonObject("packet");
                    if (packet == null) continue;
                    var info = packet.getAsJsonObject("game_info");
                    if (info != null) {
                        int view = num(info, "view_player_index", -1);
                        for (var raw : info.getAsJsonArray("players_info")) {
                            var row = raw.getAsJsonObject();
                            require(row.has("hand_tiles") == (num(row, "player_index", -1) == view), "Private hand leaked");
                        }
                    }
                    var action = packet.getAsJsonObject("do_action_info");
                    if (action != null && action.has("cut_tile_index") &&
                            str(entry, "player","").equals(witness))
                        allCuts++;
                    if (action != null && action.has("deal_tile")) {
                        var viewer = game.identities.get(UUID.fromString(str(entry,"player","")));
                        require(game.seats.indexOf(viewer) == num(action, "action_player", -1), "Private draw leaked");
                    }
                }
                validateOpening(game, events);
                events.clear();
                int cuts = game.seats.stream().mapToInt(p -> p.oldRiver.size()).sum();
                if (game.phase == LocalMatch.Phase.FINISHED) return new Result(allCuts, game.round, votedEnd ? "unlimited_vote" : "settled");
                if (target > 0 && (game.phase == LocalMatch.Phase.READY || cuts >= target
                        && (capture == null || game.seats.stream().allMatch(p -> !p.river.isEmpty())))) {
                    if (capture != null && game.phase != LocalMatch.Phase.READY) capture.accept(game);
                    return new Result(cuts, game.round, "hand");
                }
                if (varyHumanDecisions && game.riichi && num(game.detail, "extension_rounds", 4) == 0 &&
                        game.round > game.maxRound * 4 + 8) {
                    if (!votedEnd) {
                        var humans = names.keySet().stream().filter(id -> !bots.containsKey(id)).toList();
                        for (int i = 0; i < humans.size(); i++)
                            game.action(humans.get(i), SalasasaProtocol.vote(game.id, i == 0 ? "end" : "agree"));
                        require(game.votePhase.equals("end_countdown"), "Unlimited extension end vote did not pass");
                        votedEnd = true;
                    }
                    clock.next();
                    continue;
                }
                var actor = game.asks.keySet().stream().filter(p -> p.bot < 0).findFirst();
                if (actor.isEmpty()) { clock.next(); continue; }
                var human = actor.get();
                var response = game.automatic(human);
                // Exercise deferring a flower and passing a claim independently of the bot policy.
                var offered = LocalMatch.choices(game.asks.get(human));
                if (varyHumanDecisions && (game.tick + game.seats.indexOf(human)) % 3 == 0 &&
                        (game.phase == LocalMatch.Phase.FLOWERS || game.phase == LocalMatch.Phase.CLAIM) &&
                        offered.contains("pass")) {
                    response = obj("action", "pass");
                }
                String action = str(response, "action", "");
                JsonObject wire;
                if (action.equals("cut") || action.equals("riichi_cut")) {
                    int index = response.get("cutIndex").getAsInt();
                    int tile = response.get("TileId").getAsInt();
                    boolean draw = flag(response, "cutClass", false);
                    wire = action.equals("riichi_cut")
                            ? SalasasaProtocol.declareRiichi(game.id, tile, index, draw, game.tick)
                            : SalasasaProtocol.cut(game.channel, game.id, tile, index, draw, game.tick);
                    wire.addProperty("local_hand_index", index);
                } else {
                    var selected = response.has("selectedTiles") ? ints(response.getAsJsonArray("selectedTiles")) : null;
                    wire = SalasasaProtocol.action(game.channel, game.id, action, num(response, "targetTile", 0),
                            num(response, "chiComboIndex", 0), selected, null, game.tick, null);
                }
                game.action(human.id, wire);
            }
            throw new AssertionError("Table stopped advancing: " + game.phase + ", tick=" + game.tick);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--private-snapshots")) {
            if (args.length != 2 && args.length != 4)
                throw new IllegalArgumentException("--private-snapshots output [preset speed]");
            privateSnapshots(Path.of(args[1]), args.length == 4 ? args[2] : null,
                    args.length == 4 ? args[3] : null);
            return;
        }
        String preset = args[0];
        int target = Integer.parseInt(args[1]);
        try (var out = Files.newBufferedWriter(Path.of(args[2]))) {
            out.write("preset,speed,seat_pattern,seed,discards\n");
            for (int s=0; s<SPEEDS.length; s++) for (int roster=0; roster<256; roster++) {
                boolean human = false;
                for (int i=0; i<4; i++) if ((roster >> (2*i) & 3) == 0) human = true;
                if (!human) continue;
                long seed = 202612020L + s;
                try {
                    int cuts = play(preset, SPEEDS[s], roster, target, seed, new JsonObject(), false).cuts;
                    out.write("%s,%s,%d,%d,%d%n".formatted(preset,SPEEDS[s],roster,seed,cuts));
                    out.flush();
                } catch (Throwable failure) {
                    throw new AssertionError(preset+" speed="+SPEEDS[s]+" roster="+roster+" seed="+seed, failure);
                }
            }
        }
    }

    private static void privateSnapshots(Path output, String fixedPreset, String fixedSpeed) throws Exception {
        String[] presets = {"beginner","intermediate","advanced","majsoul","tenhou","sichuan","sichuan_exchange"};
        if (fixedPreset != null && (!Arrays.asList(presets).contains(fixedPreset)
                || !Arrays.asList(SPEEDS).contains(fixedSpeed)))
            throw new IllegalArgumentException("Unknown preset or speed: " + fixedPreset + " " + fixedSpeed);
        int rosters = 0, views = 0;
        try (var out = Files.newBufferedWriter(output)) {
            for (int roster = 0; roster < 256; roster++) {
                var kinds = new ArrayList<Integer>();
                for (int seat = 0; seat < 4; seat++) kinds.add(KINDS[roster >> (2 * seat) & 3]);
                if (!kinds.contains(-1)) continue;
                String preset = fixedPreset == null ? presets[rosters % presets.length] : fixedPreset;
                String speed = fixedSpeed == null ? SPEEDS[rosters % SPEEDS.length] : fixedSpeed;
                int pattern = roster;
                var frames = new ArrayList<JsonObject>();
                long seed = 202612030L + 173L * roster;
                if (fixedPreset != null)
                    seed += 100003L * (1 + 4 * Arrays.asList(presets).indexOf(preset) + Arrays.asList(SPEEDS).indexOf(speed));
                for (int attempt = 0; frames.isEmpty() && attempt < 32; attempt++) {
                    while (new TableRandom(BigInteger.valueOf(++seed)).below(4) != 0) { /* Preserve the ordered seats. */ }
                    long dealSeed = seed;
                    play(preset, speed, roster, 12, seed, new JsonObject(), false, game -> {
                        for (int seat = 0; seat < 4; seat++) {
                            var player = game.seats.get(seat);
                            require(player.bot == kinds.get(seat) && player.id.equals(new UUID(0, seat + 1)),
                                    "Seat order changed for roster " + pattern);
                            if (player.bot >= 0) continue;
                            var packet = game.snapshot(player);
                            frames.add(obj("roster", pattern, "kinds", kinds, "viewer", seat, "rule", game.rule,
                                    "preset", preset, "speed", speed, "seed", dealSeed, "tick", game.tick,
                                    "hand", player.hand, "packet", packet));
                        }
                    });
                }
                require(frames.size() == Collections.frequency(kinds, -1), "Missing snapshots for roster " + roster);
                for (var frame : frames) { out.write(frame.toString()); out.newLine(); }
                rosters++;
                views += frames.size();
            }
        }
        require(rosters == 175 && views == 256, "Unexpected roster/recipient cardinality");
        System.out.println("Exported " + views + " private player views of " + rosters + " ordered rosters");
    }
}
