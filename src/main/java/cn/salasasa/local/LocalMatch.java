package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.local.bot.BotStrategy;
import cn.salasasa.local.gb.Guobiao;
import cn.salasasa.local.riichi.Riichi;
import cn.salasasa.local.riichi.RiichiMatchPolicy;
import cn.salasasa.local.riichi.RiichiPoints;
import cn.salasasa.local.riichi.RiichiRound;
import cn.salasasa.local.shape.HandShape;
import cn.salasasa.local.sichuan.Sichuan;
import cn.salasasa.local.sichuan.SichuanSettlement;
import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.RuleCatalog;
import cn.salasasa.platform.PublicTableCall;
import cn.salasasa.platform.TurtleSticker;
import cn.satori.mahjong.protocol.SalasasaTableLayout;

import com.google.gson.*;

import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

final class LocalMatch {
    enum Phase {
        FLOWERS,
        EXCHANGE,
        EXCHANGE_ANIMATION,
        VOID,
        HAND,
        CLAIM,
        READY,
        FINISHED
    }

    final String id = UUID.randomUUID().toString(), rule, channel, preset;
    final List<TablePlayer> seats = new ArrayList<>();
    final Map<UUID, TablePlayer> identities = new HashMap<>();
    final ScheduledThreadPoolExecutor loop;
    final Consumer<JsonObject> output;
    final ClaimDelivery claimDelivery = new ClaimDelivery(this);
    final LocalTacticalClaims tacticalClaims = new LocalTacticalClaims(this);
    final JsonObject config, detail;
    final RiichiMatchPolicy policy;
    final RiichiTableFlow riichiFlow = new RiichiTableFlow(this);
    final BigInteger seed;
    final int maxRound, stepTime, roundTime, minimum, delay, playerCount;
    final boolean gb, riichi, sichuan, sanma, qingque, hongque, doubles, exchange, xueliu, casual, untimed;
    final HongqueTableFlow hongqueFlow;
    final ClassicalTableFlow classicalFlow;
    final HongzhongTableFlow hongzhongFlow;
    final ShanghaiTableFlow shanghaiFlow;
    final IndicatorTableFlow indicatorFlow;
    final WuhanTableFlow wuhanFlow;
    final boolean zhongyong;
    private record Discard(int seat, int tile) {}
    private final List<Discard> zhongyongDiscards = new ArrayList<>();
    final Set<TablePlayer> withdrawn = new LinkedHashSet<>();
    int withdrawalRevision;
    LocalWall wall;
    int round = 1,
            serial = 1,
            turn,
            dealer,
            tick,
            sticks,
            honba,
            lastTile,
            source,
            kongs,
            direction;
    boolean called, replacement, afterClaim, rob, closedKong, pendingNuki, nukiDraw;
    private boolean nukiAnnounced;
    String votePhase = "idle", voteKind = "";
    final Set<UUID> approvals = new HashSet<>();
    final List<Integer> dice = new ArrayList<>();
    final Map<TablePlayer, List<Integer>> exchanged = new HashMap<>(), received = new HashMap<>();
    final Map<TablePlayer, JsonObject> asks = new LinkedHashMap<>(),
            answers = new LinkedHashMap<>();
    final Map<TablePlayer, ScheduledFuture<?>> alarms = new HashMap<>();
    final Map<TablePlayer, Long> deadlines = new HashMap<>();
    final Map<TablePlayer, Long> lastSticker = new HashMap<>();
    final Map<TablePlayer, Long> lastHandSync = new HashMap<>();
    private final Map<UUID, List<Integer>> exposedHands = new HashMap<>();
    final List<JsonObject> settlements = new ArrayList<>();
    final List<Integer> teamRoundDifferences = new ArrayList<>();
    private boolean sichuanHandsRevealed;
    Runnable pendingCuoheResume;
    Phase phase;

    private final LongSupplier nanoTime;
    private final boolean realClock;
    private long openingHoldUntil;

    LocalMatch(
            ScheduledThreadPoolExecutor loop,
            Consumer<JsonObject> output,
            String preset,
            Map<UUID, String> names,
            Map<UUID, Integer> bots,
            JsonObject options) {
        this(loop, output, preset, names, bots, options, System::nanoTime, true);
    }

    LocalMatch(
            ScheduledThreadPoolExecutor loop,
            Consumer<JsonObject> output,
            String preset,
            Map<UUID, String> names,
            Map<UUID, Integer> bots,
            JsonObject options,
            LongSupplier nanoTime) {
        this(loop, output, preset, names, bots, options, nanoTime, false);
    }

    LocalMatch(
            ScheduledThreadPoolExecutor loop,
            Consumer<JsonObject> output,
            String preset,
            Map<UUID, String> names,
            Map<UUID, Integer> bots,
            JsonObject options,
            LongSupplier nanoTime,
            boolean realClock) {
        this.nanoTime = nanoTime;
        this.realClock = realClock;
        this.loop = loop;
        this.output = output;
        this.preset = preset;
        var spec = RuleCatalog.requirePreset(preset);
        if (!spec.hasLocalEngine()) throw new IllegalArgumentException("未知本地规则");
        playerCount = spec.seatCount();
        if (names.size() != playerCount) throw new IllegalArgumentException("玩家人数与规则不匹配");
        rule = spec.roomRule();
        gb = rule.equals("guobiao");
        riichi = rule.equals("riichi");
        sanma = riichi && playerCount == 3;
        qingque = rule.equals("qingque");
        hongque = rule.equals("hongque");
        hongqueFlow = hongque ? new HongqueTableFlow(this) : null;
        classicalFlow = rule.equals("classical") ? new ClassicalTableFlow(this) : null;
        hongzhongFlow = rule.equals("hongzhong") ? new HongzhongTableFlow(this) : null;
        shanghaiFlow = rule.equals("shanghai") ? new ShanghaiTableFlow(this) : null;
        indicatorFlow = rule.equals("beijing") || rule.equals("nanchang")
                ? new IndicatorTableFlow(this, spec) : null;
        wuhanFlow = rule.equals("wuhan") ? new WuhanTableFlow(this) : null;
        zhongyong = rule.equals("zhongyong");
        sichuan = rule.equals("sichuan");
        doubles = spec.subRule().equals("sichuan/doubles");
        xueliu = spec.subRule().equals(Sichuan.XUELIU_EXCHANGE_RULE);
        exchange = preset.equals("sichuan_exchange") || xueliu;
        channel = spec.channel();
        config = LobbyRules.tableConfig(preset, options);
        detail = riichi ? config.getAsJsonObject("detailed_config") : config;
        policy = new RiichiMatchPolicy(config);
        maxRound = num(config, "gameround", 1);
        stepTime = num(config, "stepTimerValue", 5);
        roundTime = num(config, "roundTimerValue", 20);
        casual = "casual".equals(str(config, "local_mode", ""));
        untimed = casual || roundTime == 0 && stepTime == 0;
        minimum = num(config, "hepai_limit", gb ? 8 : riichi || qingque ? 1 : 0);
        delay =
                switch (str(config, "bot_speed", "medium")) {
                    case "instant" -> 0;
                    case "fast" -> 500;
                    case "slow" -> 1500;
                    default -> 1000;
                };
        String hex = str(config, "random_seed", "0").strip().replaceFirst("^(0x|0X)", "");
        seed =
                hex.isEmpty() || hex.equals("0")
                        ? new BigInteger(256, new SecureRandom())
                        : new BigInteger(hex, 16);
        names.forEach(
                (uuid, name) -> {
                    int bot = bots.getOrDefault(uuid, -1);
                    if (bot != -1 && bot != 0 && bot != 2 && bot != 3)
                        throw new IllegalArgumentException("未知机器人");
                    var p =
                            new TablePlayer(
                                    uuid,
                                    name,
                                    bot < 0 ? 101 + seats.size() : bot,
                                    bot,
                                    riichi ? num(config, "starting_score", 25000) : 0);
                    seats.add(p);
                    identities.put(uuid, p);
                });
        if (seats.stream().noneMatch(p -> p.bot < 0))
            throw new IllegalArgumentException("至少需要一位真人玩家");
        if (indicatorFlow != null && indicatorFlow.nanchangStandard) new TableRandom(seed).shuffle(seats);
        else if (!hongque) Collections.rotate(seats, -new TableRandom(seed).below(playerCount));
        for (int i = 0; i < playerCount; i++) seats.get(i).original = i;
    }

    void start() {
        JsonObject ids = new JsonObject();
        for (var p : seats) ids.addProperty(p.id.toString(), p.uid);
        output.accept(obj("event", "started", "game", id, "seats", ids));
        beginRound();
    }

    void beginRound() {
        clearWindow();
        settlements.clear();
        zhongyongDiscards.clear();
        sichuanHandsRevealed = false;
        exchanged.clear();
        received.clear();
        dice.clear();
        direction = 0;
        kongs = 0;
        called = replacement = afterClaim = rob = pendingNuki = nukiDraw = false;
        policy.reset();
        kongLedger.clear();
        deferredWins.clear();
        roundWinners.clear();
        tenpai.clear();
        firstNextDealer = -1;
        lastWinner = -1;
        declaring = false;
        turn = sichuan || hongque ? dealer : 0;
        var random =
                new TableRandom(TableRandom.derive(seed, Integer.toString(gb || qingque || zhongyong ? round : serial)));
        if (indicatorFlow != null) indicatorFlow.roll(random);
        wall =
                new LocalWall(
                        rule,
                        playerCount,
                        gb && flag(config, "use_flowers", true) || shanghaiFlow != null,
                        flag(config, "red_dora", true),
                        random);
        for (var p : seats) p.reset(roundTime);
        if (hongque) {
            output.accept(obj("event", "seating", "players", seats.stream().map(p -> p.id.toString()).toList()));
            openingHoldUntil = realClock ? nanoTime.getAsLong() + TimeUnit.MILLISECONDS.toNanos(3850) : 0L;
            hongqueFlow.begin();
            return;
        }
        if (wuhanFlow != null) {
            wuhanFlow.deal();
        } else if (indicatorFlow != null) {
            indicatorFlow.deal(random);
        } else if (hongzhongFlow != null) {
            hongzhongFlow.opening();
        } else if (exchange && !xueliu) {
            dice.add(1 + random.below(6));
            dice.add(1 + random.below(6));
            int side = (dice.get(0) + dice.get(1) - 1) % 4;
            int offset = new int[] {0, 28, 54, 82}[side] + 2 * Collections.min(dice);
            Collections.rotate(wall.tiles, -offset);
            for (int batch : new int[] {4, 4, 4, 1})
                for (int j = 0; j < 4; j++)
                    for (int n = 0; n < batch; n++)
                        seats.get((dealer + j) % 4).hand.add(wall.draw(false));
        } else for (var p : seats) for (int i = 0; i < 13; i++) p.hand.add(wall.draw(false));
        if (!riichi && !qingque && classicalFlow == null && hongzhongFlow == null && indicatorFlow == null
                && wuhanFlow == null) {
            seats.get(turn).hand.add(wall.draw(false));
            seats.get(turn).drawn = !zhongyong && shanghaiFlow == null;
        }
        for (var p : seats) if (p.bot >= 0) sortBotHand(p);
        output.accept(
                obj(
                        "event",
                        "seating",
                        "players",
                        seats.stream().map(p -> p.id.toString()).toList()));
        for (var p : seats) send(p, snapshot(p));
        emitWorldView(true);
        // Hold bots until the 3.9s opening deal animation completes on clients in real matches.
        openingHoldUntil = realClock ? nanoTime.getAsLong() + TimeUnit.MILLISECONDS.toNanos(3850) : 0L;
        if (sichuan && !doubles) opening(exchange ? Phase.EXCHANGE : Phase.VOID);
        else if (doubles) handWindow();
        else if (classicalFlow != null) classicalFlow.begin();
        else if (shanghaiFlow != null) shanghaiFlow.begin();
        else if (indicatorFlow != null) indicatorFlow.begin();
        else if (zhongyong || hongzhongFlow != null || wuhanFlow != null) handWindow();
        else if (riichi || qingque) draw(turn, "deal_tile");
        else openingFlowers(0);
    }

    JsonObject packet(String name, String key, JsonObject data) {
        return obj(
                "type",
                "gamestate/" + channel + "/" + name,
                "gamestate_id",
                id,
                "success",
                true,
                key,
                data);
    }

    void deliver(String event, UUID recipient, JsonObject packet) {
        output.accept(obj("event", event, "player", recipient, "packet", packet));
    }

    void send(TablePlayer p, JsonObject packet) {
        claimDelivery.send(p, packet);
    }

    void sendNow(TablePlayer p, JsonObject packet) {
        if (p.bot < 0 && !p.disconnected) deliver("packet", p.id, packet);
    }

    void broadcast(JsonObject packet) {
        for (var p : seats) send(p, packet);
        emitWorldView();
        PublicTableCall.fromAction(packet.getAsJsonObject("do_action_info"), rule).forEach(this::emitWorldCall);
    }

    void emitWorldCall(PublicTableCall call) {
        output.accept(obj("event", "worldCall", "packet", call.payload()));
    }

    /** Public bystander projection synced to all nearby players on the server. */
    JsonObject publicSnapshot() {
        var rows = new JsonArray();
        for (int i = 0; i < playerCount; i++) {
            var other = seats.get(i);
            // Casual mode reveals all hands openly to bystanders; competitive mode masks concealed hands as blank tiles (0).
            var exposed = exposedHands.get(other.id);
            boolean revealed = exposed != null && !other.disconnected && exposed.equals(other.hand);
            if (exposed != null && !revealed) exposedHands.remove(other.id);
            var row = other.view(i, casual || sichuanHandsRevealed);
            if (!casual) row.remove("local_hand_layout");
            else row.getAsJsonObject("local_hand_layout").add("copy_ids", obj("v", other.hand.copyIds()).get("v"));
            if (casual && other.hoveredIndex >= 0) row.addProperty("hovered_index", other.hoveredIndex);
            if (sichuanHandsRevealed) row.addProperty("settlement_revealed", true);
            if (!casual && !sichuanHandsRevealed) {
                var blanks = new JsonArray();
                for (int tile : other.hand) blanks.add(revealed ? tile : 0);
                row.add("hand_tiles", blanks);
                if (revealed) row.addProperty("hand_revealed", true);
                if (hideConcealedKongs()) {
                    row.add(
                            "combination_mask",
                            obj("v", other.melds.stream().map(LocalMatch::publicMask).toList())
                                    .get("v"));
                }
            }
            if (riichi) riichiFlow.updateSnapshot(row, other, null);
            if (sichuan && !sichuanHandsRevealed) projectSichuanWinner(row, i, false);
            rows.add(row);
        }
        var allDora = wall == null ? List.<Integer>of() : wall.indicators(false);
        var baseDora = allDora.isEmpty() ? List.<Integer>of() : allDora.subList(0, 1);
        var kanDora = allDora.size() > 1 ? allDora.subList(1, allDora.size()) : List.<Integer>of();
        var snapshot = obj(
                "gamestate_id", id,
                "room_rule", rule,
                "sub_rule", str(config, "sub_rule", ""),
                "casual", casual,
                "current_round", round,
                "hand_serial", serial,
                "max_round", maxRound,
                "dealer_index", dealer,
                "current_player_index", turn,
                "tile_count", wall == null ? 0 : wuhanFlow != null ? wuhanFlow.playable() : wall.remaining(),
                "replacement_draws", wall == null ? 0 : wall.replacements(),
                "riichi_sticks", sticks,
                "honba", honba,
                "dora_tips", flag(config, "dora_tips", true),
                "red_dora", flag(config, "red_dora", true),
                "dora_indicators", baseDora,
                "kan_dora_indicators", kanDora,
                "players_info", rows);
        addRegionalInfo(snapshot, null);
        return snapshot;
    }

    void emitWorldView() {
        emitWorldView(false);
    }

    private void emitWorldView(boolean opening) {
        if (wall == null || phase == Phase.FINISHED) return;
        var packet = publicSnapshot();
        if (opening && riichi) packet.addProperty("opening_deal", true);
        output.accept(obj("event", "worldView", "casual", casual, "packet", packet));
    }

    void revealHand(UUID owner) {
        var p = identities.get(owner);
        if (casual || p == null || p.bot >= 0 || p.disconnected || p.hand.isEmpty()
                || phase == Phase.READY || phase == Phase.FINISHED || wall == null) return;
        List<Integer> snapshot = List.copyOf(p.hand);
        exposedHands.put(owner, snapshot);
        emitWorldView();
        loop.schedule(() -> {
            if (exposedHands.get(owner) == snapshot) {
                exposedHands.remove(owner);
                emitWorldView();
            }
        }, 15, TimeUnit.SECONDS);
    }

    JsonObject snapshot(TablePlayer p) {
        if (hongque) return hongqueFlow.snapshot(p, false);
        var rows = new JsonArray();
        for (int i = 0; i < playerCount; i++) {
            var other = seats.get(i);
            var row = other.view(i, other == p || casual);
            if (hideConcealedKongs() && other != p) {
                row.add(
                        "combination_mask",
                        obj("v", other.melds.stream().map(LocalMatch::publicMask).toList())
                                .get("v"));
            }
            if (riichi) riichiFlow.updateSnapshot(row, other, p);
            if (sichuan && !sichuanHandsRevealed) projectSichuanWinner(row, i, other == p);
            rows.add(row);
        }
        if (received.containsKey(p))
            rows.get(seats.indexOf(p))
                    .getAsJsonObject()
                    .add("sbr_received_tiles", obj("v", received.get(p)).get("v"));
        var info = config.deepCopy();
        addRegionalInfo(info, p);
        if (doubles) info.add("sichuan_teams", obj("team_by_player_index", List.of(0, 1, 0, 1),
                "settled_scores", obj("0", seats.get(0).baseScore + seats.get(2).baseScore,
                        "1", seats.get(1).baseScore + seats.get(3).baseScore)));
        if (unlimited()) info.add("unlimited_info", unlimitedInfo());
        var allDora = wall.indicators(false);
        var baseDora = allDora.isEmpty() ? List.<Integer>of() : allDora.subList(0, 1);
        var kanDora = allDora.size() > 1 ? allDora.subList(1, allDora.size()) : List.<Integer>of();
        for (var e :
                obj(
                                "gamestate_id",
                                id,
                                "room_rule",
                                rule,
                                "room_type",
                                "custom",
                                "room_id",
                                "1",
                                "current_round",
                                round,
                                "hand_serial",
                                serial,
                                "max_round",
                                maxRound,
                                "dealer_index",
                                dealer,
                                "current_player_index",
                                turn,
                                "view_player_index",
                                seats.indexOf(p),
                                "step_time",
                                stepTime,
                                "round_time",
                                roundTime,
                                "action_tick",
                                tick,
                                "tile_count",
                                wuhanFlow == null ? wall.remaining() : wuhanFlow.playable(),
                                "players_info",
                                rows,
                                "riichi_sticks",
                                sticks,
                                "honba",
                                honba,
                                "dora_tips",
                                flag(config, "dora_tips", true),
                                "red_dora",
                                flag(config, "red_dora", true),
                                "dora_indicators",
                                baseDora,
                                "replacement_draws",
                                wall.replacements(),
                                "kan_dora_indicators",
                                kanDora,
                                "sbr_exchange_direction",
                                direction)
                        .entrySet()) info.add(e.getKey(), e.getValue());
        var msg = packet("game_start", "game_info", info);
        msg.addProperty("timeout_auto_moqie", p.hosted);
        if (!settlements.isEmpty()) msg.add("settlement_restore", obj("v", settlements).get("v"));
        if (phase == Phase.READY) msg.add("settlement_sync", settlementSync());
        return msg;
    }

    private void projectSichuanWinner(JsonObject row, int seat, boolean own) {
        for (var win : deferredWins) {
            var detail = win.details();
            if (num(detail, "hepai_player_index", -1) != seat) continue;
            boolean self = flag(detail, "is_zimo", false);
            row.addProperty("blood_hu_zimo", self);
            row.addProperty("blood_hu_tile", self && !own ? 0 : num(detail, "hepai_tile", 0));
            row.addProperty("has_draw_slot", false);
            row.addProperty("hand_tiles_count", Math.max(0, seats.get(seat).hand.size() - 1));
            if (row.has("hand_tiles")) {
                var tiles = row.getAsJsonArray("hand_tiles");
                if (!tiles.isEmpty()) {
                    int last = tiles.size() - 1;
                    tiles.remove(last);
                    var layout = row.getAsJsonObject("local_hand_layout");
                    if (layout != null) {
                        if (layout.has("copy_ids")) layout.getAsJsonArray("copy_ids").remove(last);
                        layout.getAsJsonArray("order").asList().removeIf(index -> index.getAsInt() == last);
                    }
                }
            }
            return;
        }
    }

    void sendSnapshot(TablePlayer p) {
        var packet = snapshot(p);
        if (riichi) packet.addProperty("restore_hand", true);
        send(p, packet);
        if (seats.indexOf(p) == 0) emitWorldView();
    }

    TablePlayer human(UUID id) {
        var p = identities.get(id);
        if (p == null || p.bot >= 0) throw new IllegalArgumentException("无效玩家");
        return p;
    }

    void connection(UUID uuid, boolean online) {
        var p = human(uuid);
        if (phase == Phase.FINISHED) return;
        boolean wasEmpty = emptyTablePaused();
        boolean wasOnline = !p.disconnected;
        boolean voteChanged = wasOnline != online && votePhase.endsWith("voting");
        p.disconnected = !online;
        if (!online) updateHover(p, -1);
        if (!online) {
            // Casual mode allows players to freely leave and rejoin the table without ending the match.
            if (!casual && seats.stream().allMatch(s -> s.bot >= 0 || s.disconnected)) {
                end();
                return;
            }
        }
        if (online) {
            sendSnapshot(p);
            if (!voteChanged && !votePhase.equals("idle")) send(p, votePacket());
        }
        // A disconnected human without a cast ballot counts as agreeing. If the other voters
        // are still pending, reconnecting restores this seat's outstanding vote.
        if (voteChanged && !completeVoteIfUnanimous()) broadcast(votePacket());
        var ask = asks.get(p);
        if (ask != null) {
            if (wasOnline != online) arm(p);
            if (online) resendPendingAsk(p);
        }
        // Ensure any bot with an active pending ask continues playing cleanly after a player leaves or rejoins.
        for (var entry : asks.entrySet()) {
            var actor = entry.getKey();
            if (actor.bot >= 0) {
                var alarm = alarms.get(actor);
                if (alarm == null || alarm.isDone()) arm(actor);
            }
        }
        updateEmptyTablePause(wasEmpty);
    }

    void vacateSeat(UUID humanId, UUID replacementId) {
        if (phase == Phase.FINISHED || humanId == null) return;
        var p = identities.get(humanId);
        if (p == null || p.bot >= 0) return;
        connection(humanId, false);
        if (replacementId != null) humanTakeOver(humanId, replacementId, "玩家");
    }

    private static void sortBotHand(TablePlayer p) {
        if (p == null || p.bot < 0 || p.hand.size() <= 1) return;
        p.hand.automatic();
        int end = p.drawn ? p.hand.size() - 1 : p.hand.size();
        if (end > 1) p.hand.sortStanding(end, Comparator.comparingInt(t -> normal(t)));
    }

    void kickBot(UUID botId) {
        if (phase == Phase.FINISHED || botId == null) return;
        var p = identities.get(botId);
        if (p == null || p.bot < 0) return;
        boolean wasEmpty = emptyTablePaused();
        var alarm = alarms.remove(p);
        if (alarm != null) alarm.cancel(false);
        p.bot = -1;
        p.disconnected = true;
        p.name = "";
        int idx = seats.indexOf(p);
        var update = obj(
                "type", "gamestate/local_seat_update",
                "gamestate_id", id,
                "player_index", idx,
                "name", "",
                "bot_kind", -1,
                "empty", true);
        for (var s : seats) if (s.bot < 0 && !s.disconnected) sendNow(s, update);
        emitWorldView();
        updateEmptyTablePause(wasEmpty);
        if (emptyTablePaused()) return;
        if (phase == Phase.CLAIM && asks.containsKey(p) && !answers.containsKey(p)) {
            var pass = choices(asks.get(p)).contains("force_pass") ? "force_pass" : "pass";
            accept(p, obj("action", pass));
        } else if (asks.containsKey(p)) arm(p);
    }

    void addBotAtSeat(UUID oldId, UUID botId, String botName, int botKind) {
        if (phase == Phase.FINISHED || botId == null) return;
        var p = identities.get(oldId);
        if (p == null || p.bot >= 0 || !p.disconnected) return;
        boolean wasEmpty = emptyTablePaused();
        var alarm = alarms.remove(p);
        if (alarm != null) alarm.cancel(false);
        identities.remove(p.id);
        p.id = botId;
        p.name = botName;
        p.bot = botKind;
        p.disconnected = false;
        p.hosted = false;
        sortBotHand(p);
        identities.put(botId, p);
        int idx = seats.indexOf(p);
        var update = obj(
                "type", "gamestate/local_seat_update",
                "gamestate_id", id,
                "player_index", idx,
                "name", botName,
                "bot_kind", botKind,
                "empty", false);
        for (var s : seats) if (s.bot < 0 && !s.disconnected) sendNow(s, update);
        if (phase == Phase.READY && asks.containsKey(p)) {
            accept(p, obj("action", "ready"));
        } else if (asks.containsKey(p)) {
            deadlines.remove(p);
            arm(p);
        }
        emitWorldView();
        updateEmptyTablePause(wasEmpty);
    }

    void humanTakeOver(UUID oldId, UUID humanId, String humanName) {
        if (phase == Phase.FINISHED || humanId == null) return;
        boolean wasEmpty = emptyTablePaused();
        var p = oldId != null ? identities.get(oldId) : null;
        if (p == null) {
            for (var s : seats) {
                if (s.bot < 0 && s.disconnected) {
                    p = s;
                    break;
                }
            }
        }
        if (p == null) return;
        var alarm = alarms.remove(p);
        if (alarm != null) alarm.cancel(false);
        identities.remove(p.id);
        p.id = humanId;
        p.name = humanName;
        p.bot = -1;
        p.disconnected = false;
        p.hosted = false;
        identities.put(humanId, p);
        sendSnapshot(p);
        if (!votePhase.equals("idle")) send(p, votePacket());
        if (asks.containsKey(p)) {
            arm(p);
            resendPendingAsk(p);
        }
        for (var s : seats) if (s != p && s.bot < 0 && !s.disconnected) sendSnapshot(s);
        emitWorldView();
        updateEmptyTablePause(wasEmpty);
    }

    void clearWindow() {
        tacticalClaims.reset();
        pendingExchangeStep = null;
        for (var f : alarms.values()) f.cancel(false);
        alarms.clear();
        asks.clear();
        answers.clear();
        deadlines.clear();
    }

    void window(Phase next) {
        clearWindow();
        phase = next;
        tick++;
        if (!exposedHands.isEmpty()) {
            exposedHands.clear();
            emitWorldView();
        }
    }

    void ask(TablePlayer p, List<String> choices, JsonObject extra) {
        var ask =
                obj(
                        "action_list",
                        choices,
                        "player_index",
                        seats.indexOf(p),
                        "action_tick",
                        tick,
                        "remain_tiles",
                        wuhanFlow == null ? wall.remaining() : wuhanFlow.playable(),
                        "remaining_time",
                        p.bank,
                        "step_remaining",
                        stepTime);
        for (var e : extra.entrySet()) ask.add(e.getKey(), e.getValue());
        asks.put(p, ask);
        if (!hongque) send(p, askPacket(p, ask));
        arm(p);
    }

    JsonObject askPacket(TablePlayer p, JsonObject ask) {
        boolean claim = phase == Phase.CLAIM;
        return packet(
                claim ? "ask_other_action" : "broadcast_hand_action",
                claim ? "ask_other_action_info" : "ask_hand_action_info",
                ask);
    }

    private void resendPendingAsk(TablePlayer p) {
        var ask = asks.get(p);
        if (ask == null) return;
        if (hongque) {
            send(p, hongqueFlow.update(p, List.of()));
            return;
        }
        var retry = ask.deepCopy();
        if (retry.has("local_hand_tiles")) {
            retry.add("local_hand_tiles", obj("hand", p.hand).get("hand"));
            retry.addProperty("local_draw_slot", p.drawn);
            retry.add("local_hand_layout", p.handLayout());
        }
        long now = nanoTime.getAsLong();
        long left = frozenClocks.getOrDefault(p, Math.max(0,
                TimeUnit.NANOSECONDS.toMillis(deadlines.getOrDefault(p, now) - now)));
        var alarm = alarms.get(p);
        if (p.hosted && alarm != null && !frozen())
            left = Math.min(left, Math.max(0, alarm.getDelay(TimeUnit.MILLISECONDS)));
        long bank = Math.min(left, p.bank * 1000L);
        retry.addProperty("remaining_time_ms", bank);
        retry.addProperty("step_remaining_ms", left - bank);
        send(p, askPacket(p, retry));
    }

    boolean emptyTablePaused() {
        return casual && seats.stream().allMatch(p -> p.bot < 0 && p.disconnected);
    }

    private void updateEmptyTablePause(boolean wasEmpty) {
        boolean empty = emptyTablePaused();
        if (empty == wasEmpty) return;
        if (empty) {
            for (var alarm : alarms.values()) alarm.cancel(false);
            alarms.clear();
            deadlines.clear();
            return;
        }
        for (var player : asks.keySet()) if (!alarms.containsKey(player)) arm(player);
        tacticalClaims.resumeAfterEmptyTable();
        Runnable exchangeStep = pendingExchangeStep;
        pendingExchangeStep = null;
        if (exchangeStep != null) exchangeStep.run();
    }

    boolean frozen() {
        return emptyTablePaused() || Set.of("paused", "resume_voting", "resume_countdown", "end_countdown")
                        .contains(votePhase)
                || votePhase.equals("rejected") && voteKind.equals("resume");
    }

    long now() { return nanoTime.getAsLong(); }

    void arm(TablePlayer p) {
        var old = alarms.remove(p);
        if (old != null) old.cancel(false);
        if (frozen()) return;
        // Casual mode has no time limit and pauses cleanly when a human leaves their seat.
        if (p.bot < 0 && !p.name.isEmpty() && !p.hosted
                && (casual || untimed && !p.disconnected)) return;
        boolean recheck = asks.get(p) != null && flag(asks.get(p), "is_tactical_recheck", false);
        long ms = p.bot >= 0 ? delay : Math.max(300, (p.bank + stepTime) * 1000L);
        if (recheck) ms = p.bot >= 0 ? Math.min(delay, tacticalClaims.graceSeconds() * 1000L)
                : tacticalClaims.graceSeconds() * 1000L;
        long now = nanoTime.getAsLong();
        Long frozenMs = frozenClocks.remove(p);
        long deadline = frozenMs != null ? now + TimeUnit.MILLISECONDS.toNanos(frozenMs)
                : deadlines.getOrDefault(p, now + TimeUnit.MILLISECONDS.toNanos(ms));
        // The decision's deadline belongs to the window. Offline/hosted play schedules an
        // earlier automatic move without replacing the deadline the returning player owns.
        deadlines.put(p, deadline);
        long waitNs = Math.max(0, deadline - now);
        if (p.bot >= 0 && openingHoldUntil > now) {
            waitNs = Math.max(waitNs, openingHoldUntil - now);
        }
        if (hongque && phase == Phase.CLAIM && p.bot >= 0) {
            waitNs = Math.max(waitNs, hongqueFlow.nextBotCall() - now);
            waitNs += TimeUnit.MILLISECONDS.toNanos(num(asks.get(p), "bot_claim_order", 0));
        }
        if (p.disconnected || p.hosted) waitNs = Math.min(waitNs, TimeUnit.MILLISECONDS.toNanos(50));
        boolean graceTimedOut =
                recheck
                        && (p.bot >= 0
                                ? delay >= tacticalClaims.graceSeconds() * 1000L
                                : !p.hosted && !p.disconnected);
        int revision = tick;
        alarms.put(
                p,
                loop.schedule(
                        () -> {
                            if (revision != tick || !asks.containsKey(p) || frozen()) return;
                            try {
                                if (phase == Phase.CLAIM && wuhanFlow != null && wuhanFlow.expireClaim(p)) return;
                                if (p.bot < 0
                                        && !p.disconnected
                                        && !p.hosted
                                        && !graceTimedOut
                                        && phase == Phase.HAND) {
                                    p.consecutiveTimeouts++;
                                    if (p.consecutiveTimeouts >= 3) {
                                        p.hosted = true;
                                        hosting(p);
                                    }
                                }
                                var move = graceTimedOut ? obj("action", "pass") : automatic(p);
                                accept(p, move);
                            } catch (RuntimeException ex) {
                                clearWindow();
                                phase = Phase.FINISHED;
                                output.accept(obj("event", "failed", "message", ex.toString()));
                            }
                        },
                        waitNs,
                        TimeUnit.NANOSECONDS));
    }

    void hosting(TablePlayer p) {
        var msg =
                obj(
                        "type",
                        "gamestate/timeout_auto_moqie",
                        "gamestate_id",
                        id,
                        "timeout_auto_moqie",
                        p.hosted);
        send(p, msg);
    }

    void action(UUID uuid, JsonObject msg) {
        var p = human(uuid);
        if (!id.equals(str(msg, "gamestate_id", "")) || phase == Phase.FINISHED || p.disconnected)
            throw new IllegalArgumentException("对局已失效");
        String type = str(msg, "type", "");
        if (type.equals("salasasa/resync_hand")) {
            long now = nanoTime.getAsLong();
            Long previous = lastHandSync.get(p);
            if (previous != null && now - previous < TimeUnit.SECONDS.toNanos(2)) return;
            lastHandSync.put(p, now);
            var snapshot = snapshot(p);
            snapshot.addProperty("type", "gamestate/" + channel + "/hand_resync");
            send(p, snapshot);
            if (!votePhase.equals("idle")) send(p, votePacket());
            resendPendingAsk(p);
            return;
        }
        if (type.equals("gamestate/local_hover_tile")) {
            if (msg.has("revision") && num(msg, "revision", -1) != p.hand.revision()) return;
            int handIdx = num(msg, "hand_index", -1);
            if (handIdx < -1 || handIdx >= p.hand.size()) return;
            updateHover(p, handIdx);
            return;
        }
        if (type.equals("gamestate/local_reorder_hand")) {
            arrangeHand(p, msg);
            return;
        }
        if (type.equals("gamestate/local_drag_tile")) {
            previewHandDrag(p, msg);
            return;
        }
        p.consecutiveTimeouts = 0;
        if (type.equals("gamestate/send_sticker")) {
            int number = TurtleSticker.number(str(msg, "sticker", ""));
            long now = nanoTime.getAsLong();
            Long previous = lastSticker.get(p);
            if (number == 0 || previous != null && now - previous < TurtleSticker.COOLDOWN_NANOS) return;
            lastSticker.put(p, now);
            var info = obj("player_index", seats.indexOf(p), "original_player_index", p.original,
                    "sticker", "turtle/" + number);
            var frame = obj("type", "gamestate/broadcast_sticker", "success", true,
                    "gamestate_id", id, "sticker_info", info);
            for (var recipient : seats) sendNow(recipient, frame);
            return;
        }
        if (type.equals("gamestate/unlimited_end") && unlimited() && phase != Phase.READY) {
            if (flag(msg, "withdrawn", false) ? withdrawn.add(p) : withdrawn.remove(p)) {
                withdrawalRevision++;
                broadcast(obj("type", "gamestate/unlimited_update", "gamestate_id", id,
                        "unlimited_info", unlimitedInfo()));
            }
            return;
        }
        if (type.equals("cancel_timeout_auto_moqie")) {
            boolean wasHosted = p.hosted;
            p.hosted = false;
            hosting(p);
            if (wasHosted && asks.containsKey(p)) arm(p);
            return;
        }
        if (type.startsWith("gamestate/vote_")) {
            vote(p, type, msg);
            return;
        }
        if (hongque && type.equals("gamestate/hongque/action")) {
            if (!frozen() && str(msg, "action", "").equals("force_pass")
                    && hongqueFlow.receiveForcePass(p, num(msg, "action_tick", -1))) return;
            if (!frozen() && (!asks.containsKey(p) || num(msg, "action_tick", -1) != tick)
                    && hongqueFlow.obsoleteClaim(p, msg)) return;
            if (frozen() || !asks.containsKey(p) || num(msg, "action_tick", -1) != tick)
                throw new IllegalArgumentException("操作窗口已关闭");
            accept(p, msg);
            return;
        }
        String prefix = "gamestate/" + RuleCatalog.actionChannel(channel) + "/";
        if (riichi && type.equals(prefix + "set_ryuukyoku_tenpai")) {
            p.declareTenpai = flag(msg, "tenpai", true);
            return;
        }
        if (!frozen()
                && type.equals(prefix + "send_action")
                && str(msg, "action", "").equals("force_pass")
                && tacticalClaims.liveForce(p, num(msg, "action_tick", -1))) {
            tacticalClaims.receive(p, msg);
            return;
        }
        if (frozen() || !asks.containsKey(p) || num(msg, "action_tick", -1) != tick)
            throw new IllegalArgumentException("操作窗口已关闭");
        String a =
                type.equals(prefix + "cut_tile")
                        ? "cut"
                        : type.equals(prefix + "riichi_cut")
                                || shanghaiFlow != null && type.equals("gamestate/riichi/riichi_cut")
                                ? "riichi_cut"
                                : type.equals(prefix + "send_action") ? str(msg, "action", "") : "";
        msg.addProperty("action", a);
        accept(p, msg);
    }

    private JsonObject hoverPacket(TablePlayer p) {
        return obj("type", "gamestate/local_hover_tile", "gamestate_id", id,
                "player_index", seats.indexOf(p), "hand_index", p.hoveredIndex);
    }

    void updateHover(TablePlayer p, int index) {
        if (index == -1) clearHandDrag(p);
        if (p.hoveredIndex == index) return;
        p.hoveredIndex = index;
        if (casual) output.accept(obj("event", "worldHover", "packet", hoverPacket(p)));
    }

    private void arrangeHand(TablePlayer owner, JsonObject message) {
        boolean current = num(message, "revision", -1) == owner.hand.revision();
        var slots = message.get("slots");
        if (!current || frozen() || phase == Phase.READY || phase == Phase.EXCHANGE
                || phase == Phase.EXCHANGE_ANIMATION) {
            sendHandArrangement(owner, owner);
            return;
        }
        if (flag(message, "automatic", false)) owner.hand.automatic();
        else {
            if (slots == null || !slots.isJsonArray() || slots.getAsJsonArray().size() != owner.hand.size()) {
                sendHandArrangement(owner, owner);
                return;
            }
            var order = ints(slots.getAsJsonArray());
            if (new HashSet<>(order).size() != order.size()
                    || order.stream().anyMatch(i -> i < 0 || i >= owner.hand.size())) {
                sendHandArrangement(owner, owner);
                return;
            }
            owner.hand.arrange(order);
        }
        // Publish the new revision while observers still have the previous drag pose.
        owner.hoveredIndex = -1;
        for (var recipient : seats) if (recipient == owner || casual) sendHandArrangement(owner, recipient);
        emitWorldView();
        clearHandDrag(owner);
    }

    private void sendHandArrangement(TablePlayer owner, TablePlayer recipient) {
        send(recipient, obj("type", "gamestate/local_hand_layout", "gamestate_id", id,
                "player_index", seats.indexOf(owner), "local_hand_layout", owner.handLayout()));
    }

    private void previewHandDrag(TablePlayer owner, JsonObject message) {
        if (!casual) return;
        int index = num(message, "hand_index", -1);
        if (index == -1) { clearHandDrag(owner); return; }
        if (frozen() || phase == Phase.READY || phase == Phase.EXCHANGE || phase == Phase.EXCHANGE_ANIMATION
                || num(message, "revision", -1) != owner.hand.revision()) return;
        int slot = num(message, "slot", -1);
        int offset = num(message, "offset", 0);
        int depth = num(message, "depth", 0);
        int size = owner.hand.size();
        if (index < 0 || index >= size || slot < 0 || slot >= size
                || Math.abs((long) offset) > (size + 1) * 100L || Math.abs((long) depth) > 350) return;
        long now = nanoTime.getAsLong();
        if (owner.dragging && now - owner.lastDragUpdate < TimeUnit.MILLISECONDS.toNanos(40)) return;
        owner.lastDragUpdate = now;
        owner.dragging = true;
        relayHandDrag(owner, index, slot, offset, depth);
    }

    private void clearHandDrag(TablePlayer owner) {
        if (!owner.dragging) return;
        owner.dragging = false;
        relayHandDrag(owner, -1, 0, 0, 0);
    }

    private void relayHandDrag(TablePlayer owner, int index, int slot, int offset, int depth) {
        var packet = obj("type", "gamestate/local_drag_tile", "gamestate_id", id,
                "player_index", seats.indexOf(owner), "revision", owner.hand.revision(),
                "hand_index", index, "slot", slot, "offset", offset, "depth", depth);
        output.accept(obj("event", "worldHover", "packet", packet));
    }

    JsonObject context(TablePlayer p, int tile, boolean self) {
        var hand = new ArrayList<>(p.hand);
        if (self) cn.satori.mahjong.Java17Compat.removeLast(hand);
        int i = seats.indexOf(p);
        int publicCopies = 0;
        for (var s : seats) {
            publicCopies += Collections.frequency(s.river, tile);
            for (var m : s.melds)
                if (!gb || s == p || !concealed(m))
                    for (int n = 1; n < m.size(); n += 2)
                        if (normal(m.get(n)) == normal(tile)) publicCopies++;
        }
        boolean first = !called && p.oldRiver.isEmpty() && (!sichuan || roundWinners.isEmpty());
        boolean firstDealerCut =
                !self
                        && turn == dealer
                        && !rob
                        && first
                        && seats.stream().mapToInt(s -> s.oldRiver.size()).sum() == 1;
        var ctx =
                obj(
                        "hand",
                        hand,
                        "winning",
                        tile,
                        "melds",
                        p.melds,
                        "seatWind",
                        i,
                        "roundWind",
                        (round - 1) / playerCount % 4,
                        "self",
                        self,
                        "minimum",
                        minimum,
                        "flowers",
                        p.flowers.size(),
                        "lastTile",
                        wall.remaining() == 0 && !(self && nukiDraw),
                        "lastCopy",
                        publicCopies == (self ? 3 : 4),
                        "afterKong",
                        replacement,
                        "robKong",
                        rob && !pendingNuki,
                        "robNuki",
                        rob && pendingNuki,
                        "firstTurn",
                        first,
                        "riichi",
                        p.riichi,
                        "ippatsu",
                        p.ippatsu,
                        "dingque",
                        p.missing,
                        "sub_rule",
                        str(config, "sub_rule", ""),
                        "dora",
                        wall.indicators(false),
                        "ura",
                        wall.indicators(true),
                        "config",
                        config,
                        "kongDraw",
                        self && replacement,
                        "kongDiscard",
                        !self && replacement && !rob,
                        "robConcealedKong",
                        rob && closedKong,
                        "heaven",
                        self && i == dealer && first,
                        "earth",
                        self && i != dealer && first || firstDealerCut);
        if (gb) {
            boolean dealerOpening =
                    self
                            && i == dealer
                            && first
                            && seats.stream().allMatch(s -> s.oldRiver.isEmpty());
            ctx.addProperty("firstTurn", dealerOpening);
            ctx.addProperty(
                    "openingWin",
                    dealerOpening
                            ? "天和"
                            : self && first && i != dealer
                                    ? "人和"
                                    : firstDealerCut && i != dealer ? "地和" : "");
        }
        if (riichi) policy.decorate(ctx, i, turn);
        if (indicatorFlow != null) indicatorFlow.decorate(ctx, p, self);
        return ctx;
    }

    boolean offeredWin(TablePlayer p, int tile, boolean self) {
        if (wuhanFlow != null) return wuhanFlow.canWin(p, tile, self ? -1 : source);
        if (hongzhongFlow != null && !self) return false;
        if (p.wrongWin || p.won || !sichuan && p.hand.stream().anyMatch(t -> t >= 51 && t <= 58))
            return false;
        var ctx = context(p, tile, self);
        if (!self && riichi) {
            if (p.temporaryFuriten || p.permanentFuriten) return false;
            var waits = ints(Riichi.waits(ctx));
            if (p.oldRiver.stream().map(Wire::normal).anyMatch(waits::contains)) return false;
        }
        var result = LocalScoring.score(rule, ctx);
        if (indicatorFlow != null && (!flag(result, "legal", false) || !indicatorFlow.permitsWin(p, self, result)))
            return false;
        if (sichuan && !doubles && (!xueliu || p.flowers.isEmpty())
                && !self && num(result, "fan", 0) <= p.passedRonFan) return false;
        return flag(result, "legal", false)
                || (gb || riichi)
                        && flag(config, "open_cuohe", false)
                        && flag(result, "win", false);
    }

    boolean canCut(TablePlayer p, int tile, int index) {
        if (shanghaiFlow != null && ShanghaiScoring.flower(tile)) return false;
        if (indicatorFlow != null && indicatorFlow.locked(p)) return false;
        if (wuhanFlow != null && (wuhanFlow.sea() || wuhanFlow.special(tile) && !wuhanFlow.canKong())) return false;
        if (index < 0
                || index >= p.hand.size()
                || p.hand.get(index) != tile
                || p.forbidden.contains(normal(tile))) return false;
        if (p.riichi && index != p.hand.size() - 1) return false;
        if (xueliu && !p.flowers.isEmpty() && (!p.drawn || index != p.hand.size() - 1)) return false;
        return !sichuan
                || tile / 10 == p.missing
                || p.hand.stream().noneMatch(t -> t / 10 == p.missing);
    }

    JsonObject handContext(TablePlayer p) {
        return obj(
                "hand",
                p.hand,
                "melds",
                p.melds,
                "config",
                riichi ? config : detail,
                "riichi",
                p.riichi,
                "points",
                p.score,
                "liveTiles",
                wall.remaining(),
                "seatWind",
                seats.indexOf(p),
                "roundWind",
                (round - 1) / playerCount % 4);
    }

    void handWindow() {
        handWindow(false);
    }

    private void handWindow(boolean openingFlowersComplete) {
        window(Phase.HAND);
        var p = seats.get(turn);
        List<String> actions = new ArrayList<>();
        JsonObject extra = new JsonObject();
        addRegionalInfo(extra, p);
        if (wuhanFlow != null && wuhanFlow.sea()) {
            if (offeredWin(p, cn.satori.mahjong.Java17Compat.last(p.hand), true)) actions.add("hu_self");
            actions.add("pass");
            ask(p, actions, extra);
            broadcastHiddenHand(p, false);
            return;
        }
        if (shanghaiFlow != null && p.hand.stream().anyMatch(ShanghaiScoring::flower)) {
            ask(p, List.of("buhua"), extra);
            broadcastHiddenHand(p, false);
            return;
        }
        if (openingFlowersComplete) extra.addProperty("opening_buhua_complete", true);
        if (canNuki(p)) actions.add("nuki");
        boolean openingXueliu = xueliu && !called && turn == dealer
                && seats.stream().allMatch(seat -> seat.oldRiver.isEmpty());
        if (!afterClaim && !openingXueliu && offeredWin(p, cn.satori.mahjong.Java17Compat.last(p.hand), true)) {
            actions.add("hu_self");
            if (shanghaiFlow != null && p.bot != 0 || indicatorFlow != null && indicatorFlow.locked(p) && replacement) {
                ask(p, actions, extra);
                broadcastHiddenHand(p, false);
                return;
            }
        }
        if (gb && p.hand.stream().anyMatch(t -> t >= 51 && t <= 58)) actions.add("buhua");
        var concealed = new ArrayList<Integer>();
        var added = new ArrayList<Integer>();
        boolean canKongAfterClaim = indicatorFlow != null && indicatorFlow.beijing;
        if (!p.wrongWin && (qingque || (!afterClaim || canKongAfterClaim) && wall.remaining() > 0)
                && (!riichi || canRiichiKan())) {
            for (int tile : p.hand.stream().map(Wire::normal).distinct().toList()) {
                if (sichuan && tile / 10 == p.missing || tile > 47
                        || shanghaiFlow != null && ShanghaiScoring.flower(tile)
                        || hongzhongFlow != null && tile == HongzhongScoring.JOKER) continue;
                if ((p.count(tile) == 4 || wuhanFlow != null && wuhanFlow.special(tile))
                        && (!riichi || !p.riichi || Riichi.canAnkan(handContext(p), tile))
                        && postWinKongAllowed(p, "angang", tile))
                    concealed.add(tile);
                if ((!p.riichi || shanghaiFlow != null) && p.melds.stream().anyMatch(m -> isPung(m, tile))
                        && postWinKongAllowed(p, "jiagang", tile)) added.add(tile);
            }
        }
        if (shanghaiFlow != null && shanghaiFlow.forcesAddedKong(p, added)) {
            source = turn;
            lastTile = cn.satori.mahjong.Java17Compat.last(p.hand);
            closedKong = false;
            claimWindow(true);
            return;
        }
        if (!concealed.isEmpty()) actions.add("angang");
        if (!added.isEmpty()) actions.add("jiagang");
        extra.add("kong_candidates", obj("angang", concealed, "jiagang", added));
        if (riichi && !p.riichi && !p.wrongWin && !afterClaim) {
            var candidates = Riichi.candidateWaits(handContext(p));
            if (candidates.size() > 0) {
                actions.add("riichi_cut");
                extra.add("riichi_candidate_cuts", candidates);
            }
        }
        if (shanghaiFlow != null) {
            JsonObject candidates = shanghaiFlow.candidates(p);
            if (candidates.size() > 0) {
                actions.add("riichi_cut");
                extra.add("riichi_candidate_cuts", candidates);
            }
        }
        if (riichi && RiichiRound.nineTerminals(p.hand, !called && p.oldRiver.isEmpty(), config))
            actions.add("jiuzhongjiupai");
        if (indicatorFlow == null || !indicatorFlow.locked(p)) actions.add("cut");
        extra.add("forbidden_cut_tiles", obj("v", p.forbidden).get("v"));
        extra.add("local_hand_tiles", obj("v", p.hand).get("v"));
        extra.add("local_hand_layout", p.handLayout());
        extra.addProperty("local_draw_slot", p.drawn);
        if (sichuan) {
            var forced = xueliu && !p.flowers.isEmpty() && p.drawn ? List.of(cn.satori.mahjong.Java17Compat.last(p.hand))
                    : p.hand.stream().filter(t -> t / 10 == p.missing).distinct().toList();
            extra.add("forced_cut_tiles", obj("v", forced).get("v"));
            if (xueliu && !p.flowers.isEmpty()) extra.addProperty("local_draw_only", true);
        }
        extra.addProperty("deal_tile_type", nukiDraw ? "deal_nuki_tile" : replacement ? "deal_gang_tile" : "deal_tile");
        if (actions.isEmpty()) throw new IllegalStateException("当前规则没有合法行动");
        ask(p, actions, extra);
        broadcastHiddenHand(p, openingFlowersComplete);
    }

    private void broadcastHiddenHand(TablePlayer actor, boolean openingFlowersComplete) {
        var hidden =
                obj(
                        "action_list",
                        List.of(),
                        "player_index",
                        turn,
                        "remain_tiles",
                        wuhanFlow == null ? wall.remaining() : wuhanFlow.playable(),
                        "action_tick",
                        tick,
                        "remaining_time",
                        actor.bank);
        if (openingFlowersComplete) hidden.addProperty("opening_buhua_complete", true);
        if (phase == Phase.FLOWERS) hidden.addProperty("opening_buhua", true);
        for (var other : seats) if (other != actor) send(other, askPacket(actor, hidden));
    }

    static boolean isPung(List<Integer> mask, int tile) {
        return mask.size() == 6
                && normal(mask.get(1)) == tile
                && normal(mask.get(3)) == tile
                && normal(mask.get(5)) == tile;
    }

    void opening(Phase next) {
        window(next);
        for (var p : seats)
            ask(
                    p,
                    List.of(next == Phase.EXCHANGE ? "xueliu_exchange_three" : "dingque"),
                    new JsonObject());
    }

    void openingFlowers(int index) {
        for (int i = index; i < playerCount; i++) {
            var p = seats.get(i);
            if (p.hand.stream().anyMatch(t -> t >= 51 && t <= 58)) {
                turn = i;
                window(Phase.FLOWERS);
                ask(p, List.of("buhua", "pass"), obj("opening_buhua", true));
                broadcastHiddenHand(p, false);
                return;
            }
        }
        turn = 0;
        for (int i = 1; i < playerCount; i++) seats.get(i).drawn = false;
        handWindow(true);
    }

    JsonObject botView(TablePlayer p, JsonObject ask) {
        List<String> actions = choices(ask);
        var pub = new ArrayList<Integer>();
        var rivers = new ArrayList<List<Integer>>();
        var declared = new ArrayList<Boolean>();
        for (var s : seats) {
            rivers.add(s.oldRiver);
            declared.add(s.riichi);
            pub.addAll(s.river);
            for (var m : visibleMelds(s, p))
                for (int i = 1; i < m.size(); i += 2) pub.add(m.get(i));
        }
        pub.addAll(wall.indicators(false));
        var legal = new ArrayList<Integer>();
        for (int i = 0; i < p.hand.size(); i++)
            if (canCut(p, p.hand.get(i), i)) legal.add(p.hand.get(i));
        var personal =
                obj(
                        "rule",
                        rule,
                        "actions",
                        actions,
                        "hand",
                        p.hand,
                        "melds",
                        p.melds,
                        "legal_discards",
                        legal,
                        "has_draw_slot",
                        p.drawn,
                        "dingque",
                        p.missing,
                        "visible",
                        pub,
                        "opponent_discards",
                        rivers,
                        "opponent_riichi",
                        declared,
                        "seat",
                        seats.indexOf(p),
                        "offered_tile",
                        lastTile,
                        "riichi_candidate_cuts",
                        ask.has("riichi_candidate_cuts")
                                ? ask.getAsJsonObject("riichi_candidate_cuts").keySet().stream()
                                        .map(Integer::valueOf)
                                        .toList()
                                : List.of(),
                        "kong_candidates",
                        ask.getAsJsonObject("kong_candidates"));
        var opponents = new JsonArray();
        for (var s : seats)
            opponents.add(
                    obj(
                            "seat",
                            seats.indexOf(s),
                            "discards",
                            s.oldRiver,
                            "melds",
                            visibleMelds(s, p),
                            "dingque",
                            s.missing,
                            "won",
                            s.won,
                            "kong_income",
                            kongIncome(s),
                            "riichi",
                            s.riichi));
        personal.add("opponents", opponents);
        personal.addProperty("wall_left", wall.remaining());
        personal.addProperty("minimum", minimum);
        personal.addProperty("roundWind", (round - 1) / playerCount % 4);
        personal.addProperty("seatWind", seats.indexOf(p));
        personal.addProperty("flowers", p.flowers.size());
        personal.addProperty("sub_rule", str(config, "sub_rule", ""));
        personal.addProperty("last_draw", p.drawn ? cn.satori.mahjong.Java17Compat.last(p.hand) : 0);
        personal.addProperty("kong_income", kongIncome(p));
        personal.add("score_context", config.deepCopy());
        if (riichi) riichiFlow.botView(personal, p, ask, actions);
        return personal;
    }

    JsonObject automatic(TablePlayer p) {
        if (phase == Phase.READY) return obj("action", "ready");
        if (hongque) return hongqueFlow.automatic(p);
        var move = BotStrategy.choose(Math.max(p.bot, 0), botView(p, asks.get(p)));
        String a = str(move, "action_type", "pass");
        boolean pinnedDraw = xueliu && !p.flowers.isEmpty() || shanghaiFlow != null && p.riichi;
        if (pinnedDraw && p.drawn && a.equals("cut")) {
            move.addProperty("TileId", cn.satori.mahjong.Java17Compat.last(p.hand));
            move.addProperty("cutIndex", p.hand.size() - 1);
            move.addProperty("cutClass", true);
            move.addProperty("local_hand_index", p.hand.size() - 1);
        }
        move.addProperty("action", a);
        move.addProperty(
                "targetTile",
                a.equals("dingque") ? num(move, "dingque_suit", 1) : num(move, "TileId", 0));
        if (move.has("selected_tiles")) move.add("selectedTiles", move.get("selected_tiles"));
        return move;
    }

    static List<String> choices(JsonObject ask) {
        return ask.getAsJsonArray("action_list").asList().stream()
                .map(JsonElement::getAsString)
                .toList();
    }

    void accept(TablePlayer p, JsonObject msg) {
        JsonObject ask = asks.get(p);
        String a = str(msg, "action", "");
        if (ask == null || !choices(ask).contains(a))
            throw new IllegalArgumentException("此时不能进行该操作");
        if (hongque && phase != Phase.READY) {
            hongqueFlow.accept(p, msg, a);
            return;
        }
        if (classicalFlow != null && classicalFlow.accept(a)) return;
        if (indicatorFlow != null && indicatorFlow.acceptOpening(p, a, msg)) return;
        int target = num(msg, "targetTile", 0);
        switch (phase) {
            case HAND -> {
                if (wuhanFlow != null && a.equals("pass") && wuhanFlow.sea()) {
                    consumeClock(p);
                    draw(nextActive(turn), "deal_tile");
                    return;
                }
                if (a.equals("cut") || a.equals("riichi_cut")) {
                    int tile = num(msg, "TileId", 0), slot = num(msg, "cutIndex", -1);
                    int i = discardIndex(p, tile, msg, slot);
                    if (!canCut(p, tile, i)
                            || a.equals("riichi_cut")
                                    && !ask.getAsJsonObject("riichi_candidate_cuts")
                                            .has(Integer.toString(tile))) {
                        if (p.bot < 0 && !p.disconnected) {
                            // The UI has consumed its prompt. Restore this player's choices
                            // without restarting the turn or disclosing their hand to another seat.
                            resendPendingAsk(p);
                        }
                        throw new IllegalArgumentException("无效的弃牌");
                    }
                    consumeClock(p);
                    if (indicatorFlow != null && p.drawn && choices(ask).contains("hu_self"))
                        indicatorFlow.didNotWin(p, cn.satori.mahjong.Java17Compat.last(p.hand), true);
                    discard(p, i, slot, a.equals("riichi_cut"));
                } else if (a.equals("nuki")) {
                    consumeClock(p);
                    beginNuki(p);
                } else if (a.equals("buhua")) {
                    if (target == 0)
                        target =
                                p.hand.stream()
                                        .filter(t -> shanghaiFlow == null ? t >= 51 && t <= 58 : ShanghaiScoring.flower(t))
                                        .findFirst()
                                        .orElse(0);
                    boolean validFlower = shanghaiFlow == null ? target >= 51 && target <= 58 : ShanghaiScoring.flower(target);
                    if (!validFlower || !p.hand.contains(target))
                        throw new IllegalArgumentException("无效的花牌");
                    boolean drawn = p.drawn && cn.satori.mahjong.Java17Compat.last(p.hand) == target;
                    p.hand.remove(Integer.valueOf(target));
                    p.flowers.add(target);
                    p.drawn = false;
                    activity(turn, "buhua", obj("buhua_tile", target, "is_mo_buhua", drawn));
                    draw(turn, "deal_buhua_tile");
                } else if (a.equals("hu_self")) win(List.of(p), cn.satori.mahjong.Java17Compat.last(p.hand), -1);
                else if (a.equals("jiuzhongjiupai")) drawEnd("jiuzhongjiupai");
                else {
                    var candidates = ints(ask.getAsJsonObject("kong_candidates").getAsJsonArray(a));
                    if (target == 0 && candidates.size() == 1) target = cn.satori.mahjong.Java17Compat.first(candidates);
                    if (!candidates.contains(normal(target)))
                        throw new IllegalArgumentException("无效的杠牌");
                    if (wuhanFlow != null && a.equals("angang") && wuhanFlow.special(target)) {
                        wuhanFlow.specialKong(p, p.drawn && cn.satori.mahjong.Java17Compat.last(p.hand) == target ? p.hand.size() - 1
                                : p.hand.indexOf(target), true);
                        return;
                    }
                    source = turn;
                    lastTile = normal(target);
                    closedKong = a.equals("angang");
                    if (riichi) {
                        flip(policy.beforeKan());
                        int face = lastTile;
                        lastTile =
                                cn.satori.mahjong.Java17Compat.reversed(p.hand).stream()
                                        .filter(t -> normal(t) == face)
                                        .findFirst()
                                        .orElse(lastTile);
                    }
                    if (!closedKong || riichi && flag(detail, "kokushi_ankan_ron", false))
                        claimWindow(true);
                    else ownKong();
                }
            }
            case CLAIM -> {
                if (shanghaiFlow != null && !p.oldRiver.isEmpty() && choices(ask).contains("peng")
                        && !a.equals("peng") && !a.equals("gang")) p.passedPungs.add(lastTile);
                if (indicatorFlow != null && !a.startsWith("hu_")
                        && choices(ask).stream().anyMatch(s -> s.startsWith("hu_")))
                    indicatorFlow.didNotWin(p, lastTile, false);
                if (sichuan && !tacticalClaims.enabled() && !a.startsWith("hu_")) {
                    if (exchange && choices(ask).contains("peng") && a.endsWith("pass"))
                        p.passedPungs.add(normal(lastTile));
                    if (choices(ask).stream().anyMatch(s -> s.startsWith("hu_"))
                            && !a.equals("peng"))
                        p.passedRonFan =
                                Math.max(
                                        p.passedRonFan,
                                        num(
                                                LocalScoring.score(
                                                        rule, context(p, lastTile, false)),
                                                "fan",
                                                0));
                }
                if (a.startsWith("chi_")) {
                    var pairs = ask.getAsJsonObject("chi_candidates").getAsJsonArray(a);
                    if (num(msg, "chiComboIndex", 0) < 0
                            || num(msg, "chiComboIndex", 0) >= pairs.size())
                        throw new IllegalArgumentException("无效的吃牌");
                    msg.add("pair", pairs.get(num(msg, "chiComboIndex", 0)));
                }
                if (wuhanFlow != null) {
                    wuhanFlow.receiveClaim(p, msg);
                    return;
                }
                if (!flag(ask, "is_tactical_recheck", false)) consumeClock(p);
                if (!tacticalClaims.receive(p, msg)) {
                    answered(p, msg);
                    if (asks.isEmpty()) resolveClaims();
                }
            }
            case FLOWERS -> {
                if (a.equals("pass")) {
                    openingFlowers(turn + 1);
                    return;
                }
                if (target == 0)
                    target =
                            p.hand.stream()
                                    .filter(t -> t >= 51 && t <= 58)
                                    .findFirst()
                                    .orElseThrow();
                boolean drew = p.drawn && cn.satori.mahjong.Java17Compat.last(p.hand) == target;
                if (target < 51 || target > 58 || !p.hand.remove(Integer.valueOf(target)))
                    throw new IllegalArgumentException("无效的花牌");
                p.flowers.add(target);
                activity(turn, "buhua", obj("buhua_tile", target, "is_mo_buhua", drew));
                int tile = wall.draw(true);
                p.hand.add(tile);
                p.drawn = true;
                tick++;
                for (var viewer : seats) {
                    var data =
                            obj(
                                    "action_player",
                                    turn,
                                    "action_list",
                                    List.of("deal_buhua_tile"),
                                    "opening_buhua",
                                    true,
                                    "action_tick",
                                    tick,
                                    "tile_count",
                                    wall.remaining());
                    if (viewer == p || casual) data.addProperty("deal_tile", tile);
                    send(viewer, packet("do_action", "do_action_info", data));
                }
                openingFlowers(turn);
            }
            case EXCHANGE -> {
                var selected = ints(msg.getAsJsonArray("selectedTiles"));
                var copy = new ArrayList<>(p.hand);
                if (selected.size() != 3
                        || selected.stream().map(t -> t / 10).distinct().count() != 1
                        || !selected.stream().allMatch(t -> copy.remove((Integer) t)))
                    throw new IllegalArgumentException("请选择手中同门的三张牌");
                exchanged.put(p, selected);
                answered(p, msg);
                if (asks.isEmpty()) exchangeHands();
            }
            case VOID -> {
                if (target < 1 || target > 3) throw new IllegalArgumentException("请选择缺门");
                p.missing = target;
                answered(p, msg);
                if (asks.isEmpty()) {
                    broadcast(
                            packet(
                                    "dingque_done",
                                    "show_result_info",
                                    obj(
                                            "hu_class",
                                            "dingque_done",
                                            "player_to_dingque",
                                            bySeat(s -> s.missing),
                                            "action_tick",
                                            tick)));
                    handWindow();
                }
            }
            case READY -> {
                if (msg.has("settlement_id") && !resultId.equals(str(msg, "settlement_id", "")))
                    throw new IllegalArgumentException("本次结算已结束");
                answered(p, msg);
                readyStatus();
                if (asks.isEmpty()) nextRound();
            }
            default -> throw new IllegalArgumentException("对局已经结束");
        }
    }

    void consumeClock(TablePlayer p) {
        consumeClock(p, now());
    }

    void consumeClock(TablePlayer p, long received) {
        if (untimed || p.bot >= 0 || p.hosted || p.disconnected) return;
        long left = deadlines.getOrDefault(p, received) - received;
        p.bank = Math.min(p.bank, (int) Math.max(0, TimeUnit.NANOSECONDS.toSeconds(left) + 1));
    }

    void answered(TablePlayer p, JsonObject msg) {
        asks.remove(p);
        answers.put(p, msg);
        var f = alarms.remove(p);
        if (f != null) f.cancel(false);
    }

    JsonObject bySeat(java.util.function.ToIntFunction<TablePlayer> fn) {
        var o = new JsonObject();
        for (int i = 0; i < playerCount; i++) o.addProperty("" + i, fn.applyAsInt(seats.get(i)));
        return o;
    }

    private Runnable pendingExchangeStep;

    private void scheduleExchangeStep(Runnable step, long milliseconds) {
        int revision = tick;
        loop.schedule(() -> {
            if (phase != Phase.EXCHANGE_ANIMATION || tick != revision) return;
            if (emptyTablePaused()) pendingExchangeStep = step;
            else step.run();
        }, milliseconds, TimeUnit.MILLISECONDS);
    }

    void exchangeHands() {
        window(Phase.EXCHANGE_ANIMATION);
        var rng = TableRandom.fromText(TableRandom.derive(seed, Integer.toString(serial))
                + (xueliu ? ":exchange_three" : ":sbr-exchange"));
        dice.clear();
        if (xueliu) {
            direction = 1 + rng.below(3);
            exchangeMotion(direction);
            scheduleExchangeStep(this::completeExchange, 2750);
            return;
        }
        dice.add(1 + rng.below(6));
        dice.add(1 + rng.below(6));
        exchangeMotion(0);
        scheduleExchangeStep(
                () -> {
                    direction = 1 + (cn.satori.mahjong.Java17Compat.first(dice) - 1) / 2;
                    exchangeMotion(direction);
                    scheduleExchangeStep(this::completeExchange, 1900);
                },
                2350);
    }

    void exchangeMotion(int dir) {
        tick++;
        for (int i = 0; i < playerCount; i++) {
            var p = seats.get(i);
            var out = exchanged.get(p);
            var exchange = obj("dice", dice, "direction", dir, "outgoing_tiles", out);
            if (casual && dir != 0) {
                exchange.add("open_batches",
                        obj("batches", seats.stream().map(exchanged::get).toList()).get("batches"));
            }
            var motion =
                    obj(
                            "xueliu_exchange",
                            exchange,
                            "action_tick",
                            tick,
                            "player_index",
                            i,
                            "action_list",
                            List.of());
            send(p, askPacket(p, motion));
        }
    }

    void completeExchange() {
        if (phase != Phase.EXCHANGE_ANIMATION) return;
        for (var p : seats) for (int tile : exchanged.get(p)) p.hand.remove(Integer.valueOf(tile));
        for (int i = 0; i < playerCount; i++) {
            var p = seats.get((i + direction) % 4);
            var in = exchanged.get(seats.get(i));
            p.hand.addAll(in);
            received.put(p, in);
        }
        for (var p : seats) sendSnapshot(p);
        opening(Phase.VOID);
    }

    int nextActive(int from) {
        for (int n = 1; n <= playerCount; n++) {
            int i = (from + n) % playerCount;
            if (!seats.get(i).won) return i;
        }
        return -1;
    }

    void draw(int seat, String type) {
        turn = seat;
        afterClaim = false;
        nukiDraw = type.equals("deal_nuki_tile");
        replacement = type.equals("deal_gang_tile") || nukiDraw && flag(detail, "nuki_rinshan", true);
        if (wuhanFlow != null) wuhanFlow.draw(!type.equals("deal_tile"));
        if (seat < 0 || wall.remaining() <= 0) {
            drawEnd("liuju");
            return;
        }
        var p = seats.get(seat);
        updateHover(p, -1);
        p.passedPungs.clear();
        p.passedRonFan = -1;
        if (!riichi || str(detail, "furiten_clear", "draw").equals("draw"))
            p.temporaryFuriten = false;
        if (indicatorFlow != null) indicatorFlow.beforeDraw(!type.equals("deal_tile"), p);
        int tile = wall.draw(!type.equals("deal_tile"));
        p.hand.add(tile);
        p.drawn = true;
        if (riichi) riichiFlow.publicTags(-1);
        if (p.bot >= 0) sortBotHand(p);
        broadcastDraw(seat, type, tile, false);
        handWindow();
    }

    void broadcastDraw(int seat, String type, int tile, boolean openingFlower) {
        var p = seats.get(seat);
        tick++;
        for (var viewer : seats) {
            var data =
                    obj(
                            "action_player",
                            seat,
                            "action_list",
                            List.of(type),
                            "action_tick",
                            tick,
                            "tile_count",
                            wuhanFlow == null ? wall.remaining() : wuhanFlow.playable());
            if (openingFlower) data.addProperty("opening_buhua", true);
            addRegionalInfo(data, viewer == p ? p : null);
            if (viewer == p || casual) {
                data.addProperty("deal_tile", tile);
                addHandProjection(data, p);
            }
            send(viewer, packet("do_action", "do_action_info", data));
        }
        emitWorldView();
    }

    void activity(int actor, String a, JsonObject info) {
        updateHover(seats.get(actor), -1);
        info.addProperty("action_player", actor);
        info.addProperty("action_tick", ++tick);
        info.add("action_list", obj("v", List.of(a)).get("v"));
        addHandProjection(info, seats.get(actor));
        var others = info.deepCopy();
        if (!casual) {
            others.remove("local_hand_layout");
            others.remove("local_hand_tiles");
            others.remove("local_hand_index");
        }
        if (hideConcealedKongs() && a.equals("angang"))
            others.add("combination_mask", obj("v", publicMask(ints(info.getAsJsonArray("combination_mask")))).get("v"));
        for (int i = 0; i < seats.size(); i++)
            send(seats.get(i), packet("do_action", "do_action_info", i == actor ? info : others));
        emitWorldView();
        PublicTableCall.fromAction(info, rule).forEach(this::emitWorldCall);
    }

    static void addHandProjection(JsonObject packet, TablePlayer player) {
        packet.add("local_hand_layout", player.handLayout());
        packet.add("local_hand_tiles", obj("hand", player.hand).get("hand"));
    }

    private static boolean concealed(List<Integer> mask) {
        return mask.size() == 8
                && mask.get(0) == 2
                && mask.get(2) == 2
                && mask.get(4) == 2
                && mask.get(6) == 2;
    }

    private boolean hideConcealedKongs() {
        return gb || indicatorFlow != null || hongzhongFlow != null || wuhanFlow != null;
    }

    private void addRegionalInfo(JsonObject frame, TablePlayer viewer) {
        if (indicatorFlow != null) frame.add(indicatorFlow.infoKey(), indicatorFlow.info(viewer));
        if (wuhanFlow != null) frame.add("wuhan_info", wuhanFlow.info(viewer));
    }

    private static List<Integer> publicMask(List<Integer> mask) {
        return concealed(mask) ? List.of(2, 0, 2, 0, 2, 0, 2, 0) : mask;
    }

    private List<List<Integer>> visibleMelds(TablePlayer owner, TablePlayer viewer) {
        if (!hideConcealedKongs() || owner == viewer) return owner.melds;
        return owner.melds.stream().filter(m -> !concealed(m)).toList();
    }

    boolean declaring;

    /**
     * cutIndex follows the player's display sorting. Only a checked local hand index identifies a
     * physical copy.
     */
    static int discardIndex(TablePlayer p, int tile, JsonObject msg, int slot) {
        int last = p.hand.size() - 1;
        if (msg.has("local_hand_index")) {
            int index = num(msg, "local_hand_index", -1);
            if (index < 0 || index > last || p.hand.get(index) != tile) return -1;
            if (msg.has("cutClass") && flag(msg, "cutClass", false) != (p.drawn && index == last))
                return -1;
            return index;
        }
        if (p.drawn && last >= 0 && p.hand.get(last) == tile && flag(msg, "cutClass", false))
            return last;
        int handEnd = p.drawn ? last : last + 1;
        if (slot >= 0 && slot < handEnd && p.hand.get(slot) == tile) return slot;
        for (int i = handEnd - 1; i >= 0; i--) if (p.hand.get(i) == tile) return i;
        return p.drawn && last >= 0 && p.hand.get(last) == tile ? last : -1;
    }

    void discard(TablePlayer p, int i, int slot, boolean declaration) {
        if (wuhanFlow != null && wuhanFlow.special(p.hand.get(i))) {
            wuhanFlow.specialKong(p, i, false);
            return;
        }
        boolean owedPush = wuhanFlow != null && wuhanFlow.owesPush(p);
        declaring = declaration;
        rob = false;
        afterClaim = false;
        boolean hadDraw = p.drawn;
        int tile = p.hand.remove(i);
        boolean drawn = hadDraw && i == p.hand.size();
        p.drawn = false;
        if (p.bot >= 0) sortBotHand(p);
        p.forbidden.clear();
        p.river.add(tile);
        p.oldRiver.add(tile);
        if (zhongyong) zhongyongDiscards.add(new Discard(turn, tile));
        if (indicatorFlow != null) indicatorFlow.discard(p, tile, drawn);
        boolean riichiTurn = declaration || (riichi && p.pendingRiichiHorizontal);
        if (riichi && p.pendingRiichiHorizontal) p.pendingRiichiHorizontal = false;
        boolean turned = riichiTurn || indicatorFlow != null && !indicatorFlow.beijing && indicatorFlow.isJing(tile);
        p.sideways.add(turned);
        if (p.riichi) p.ippatsu = false;
        if (riichi && hadDraw && str(detail, "furiten_clear", "discard").equals("discard"))
            p.temporaryFuriten = false;
        claimDelivery.begin();
        var cut = obj("cut_tile", tile, "cut_class", drawn, "cut_tile_index", slot < 0 ? i : slot,
                "local_hand_index", i, "is_riichi_horizontal", turned);
        addRegionalInfo(cut, null);
        activity(
                turn,
                "cut",
                cut);
        if (riichi) flip(policy.discarded(turn, declaration, !called && p.oldRiver.size() == 1));
        if (shanghaiFlow != null) {
            if (declaration) shanghaiFlow.declared(p);
            for (int offset = 1; offset <= 3; offset++)
                if (!shanghaiFlow.openingFlowers((turn + offset) % playerCount)) return;
        }
        source = turn;
        lastTile = tile;
        if (wuhanFlow != null) wuhanFlow.discard(turn, tile, owedPush);
        claimWindow(false);
    }

    private boolean canRiichiKan() {
        return kongs < 4 && (!sanma || wall.replacements() < 8);
    }

    private boolean canNuki(TablePlayer player) {
        return sanma && !afterClaim && player.drawn && player.hand.contains(44)
                && wall.remaining() > 0 && wall.replacements() < 8
                && (!player.riichi || cn.satori.mahjong.Java17Compat.last(player.hand) == 44);
    }

    private void beginNuki(TablePlayer player) {
        if (!canNuki(player)) throw new IllegalArgumentException("当前状态不能拔北");
        policy.beforeNuki();
        source = turn;
        lastTile = 44;
        closedKong = false;
        nukiAnnounced = false;
        if ("none".equals(nukiRonMode())) {
            commitNuki();
        } else {
            pendingNuki = true;
            claimWindow(true);
        }
    }

    String nukiRonMode() {
        return str(detail, "nuki_ron", "all");
    }

    boolean canRobNuki(TablePlayer player) {
        if (!pendingNuki || !nukiRonMode().equals("kokushi")) return true;
        if (!player.melds.isEmpty() || player.hand.size() != 13) return false;
        var hand = new ArrayList<>(player.hand);
        hand.add(44);
        return cn.salasasa.local.shape.HandShape.thirteenOrphans(
                cn.salasasa.local.shape.HandShape.counts(hand));
    }

    private void commitNuki() {
        var player = seats.get(source);
        boolean drawn = cn.satori.mahjong.Java17Compat.last(player.hand) == 44;
        player.hand.remove(drawn ? player.hand.size() - 1 : player.hand.indexOf(44));
        player.flowers.add(44);
        player.drawn = false;
        pendingNuki = rob = false;
        breakFirstTurn();
        activity(source, "nuki", obj("buhua_tile", 44, "is_mo_buhua", drawn, "silent", nukiAnnounced));
        riichiFlow.publicTags(-1);
        draw(source, "deal_nuki_tile");
    }

    void claimWindow(boolean kong) {
        rob = kong;
        window(Phase.CLAIM);
        if (wuhanFlow != null) wuhanFlow.openClaims();
        int face = normal(lastTile);
        boolean onlyRon = riichi && riichiFlow.ronOnlyAfterFourKans();
        for (int distance = 1; distance < playerCount; distance++) {
            int i = (source + distance) % playerCount;
            var p = seats.get(i);
            // OMU GuobiaoGameState parity: peida (错和陪打) players cannot claim chi/peng/gang/hu.
            if (p.won || p.wrongWin) continue;
            List<String> actions = new ArrayList<>();
            JsonObject pairs = new JsonObject();
            if (canRobNuki(p) && offeredWin(p, lastTile, false)) {
                boolean allowed = true;
                if (kong && closedKong) {
                    var names =
                            LocalScoring.score(rule, context(p, lastTile, false))
                                    .getAsJsonArray("names");
                    allowed = names.asList().stream().anyMatch(e -> e.getAsString().contains("国士"));
                }
                if (allowed)
                    actions.add(List.of("hu_first", "hu_second", "hu_third").get(distance - 1));
            }
            if (!kong
                    && !onlyRon
                    && !p.riichi
                    && face <= 47
                    && (!sichuan || face / 10 != p.missing)
                    && (hongzhongFlow == null || face != HongzhongScoring.JOKER)
                    && (wuhanFlow == null || !wuhanFlow.special(face) && wall.remaining() > 0)
                    && (indicatorFlow == null || !indicatorFlow.beijing || face != indicatorFlow.special())
                    && (!(riichi || classicalFlow != null || zhongyong || hongzhongFlow != null) || wall.remaining() > 0)) {
                if (p.count(face) >= 2 && !p.passedPungs.contains(face)
                        && (indicatorFlow == null || !indicatorFlow.locked(p))
                        && (!xueliu || p.flowers.isEmpty())) actions.add("peng");
                if (p.count(face) >= 3 && (qingque || wall.remaining() > 0) && (!riichi || canRiichiKan())
                        && postWinKongAllowed(p, "gang", face)) actions.add("gang");
                boolean honorChow = indicatorFlow != null && !indicatorFlow.beijing && face >= 41;
                if (!sichuan && !sanma && hongzhongFlow == null && distance == 1 && (face < 40 || honorChow)
                        && (indicatorFlow == null || !indicatorFlow.locked(p))) {
                    for (int pos = 0; pos < 3; pos++) {
                        String key = List.of("chi_left", "chi_mid", "chi_right").get(pos);
                        if (honorChow) {
                            var needed = indicatorFlow.honorPair(face, pos);
                            if (needed.size() == 2 && p.hand.containsAll(needed)) {
                                actions.add(key);
                                pairs.add(key, obj("v", List.of(needed)).get("v"));
                            }
                            continue;
                        }
                        int a = face + (pos == 0 ? -2 : pos == 1 ? -1 : 1),
                                b = face + (pos == 0 ? -1 : pos == 1 ? 1 : 2);
                        if (a / 10 != face / 10
                                || b / 10 != face / 10
                                || a % 10 == 0
                                || b % 10 == 0) continue;
                        if (indicatorFlow != null && indicatorFlow.beijing
                                && (a == indicatorFlow.special() || b == indicatorFlow.special())) continue;
                        if (wuhanFlow != null && (wuhanFlow.special(a) || wuhanFlow.special(b))) continue;
                        var possible = new ArrayList<List<Integer>>();
                        for (int x : new LinkedHashSet<>(p.hand))
                            if (normal(x) == a)
                                for (int y : new LinkedHashSet<>(p.hand))
                                    if (normal(y) == b) {
                                        var pair = List.of(x, y);
                                        if (!riichi
                                                || flag(config, "allow_kuikae", false)
                                                || RiichiTableFlow.canDiscardAfterCall(
                                                        p.hand, pair, key, face))
                                            possible.add(pair);
                                    }
                        if (!possible.isEmpty()) {
                            actions.add(key);
                            pairs.add(key, obj("v", possible).get("v"));
                        }
                    }
                }
            }
            if (!kong && distance == 1 && indicatorFlow != null && indicatorFlow.canDeclare(p))
                actions.add("nc_jingdiao");
            if (shanghaiFlow != null) {
                if (!kong && p.riichi && shanghaiFlow.kongPreserves(p, "gang", face)
                        && wall.remaining() > 0) actions.add("gang");
                if (actions.stream().anyMatch(a -> a.startsWith("hu_")))
                    actions.removeIf(a -> !a.startsWith("hu_"));
            }
            if (actions.isEmpty()) continue;
            if (xueliu && !p.flowers.isEmpty() && cn.satori.mahjong.Java17Compat.first(actions).startsWith("hu_")
                    && !preservesFutureKong(p, lastTile)) {
                answers.put(p, obj("action", cn.satori.mahjong.Java17Compat.first(actions)));
                continue;
            }
            if (pendingNuki && asks.isEmpty()) {
                nukiAnnounced = true;
                broadcast(packet("do_action", "do_action_info", obj(
                        "action_player", source, "action_list", List.of("nuki"),
                        "is_claim", true, "cut_tile", lastTile, "action_tick", tick)));
            }
            if (shanghaiFlow == null || actions.stream().noneMatch(a -> a.startsWith("hu_"))) actions.add("pass");
            if (tacticalClaims.enabled()) actions.add("force_pass");
            ask(p, actions, obj("cut_tile", lastTile, "chi_candidates", pairs));
        }
        tacticalClaims.open();
        if (!kong) claimDelivery.decide(seats.get(source), asks);
        if (asks.isEmpty()) resolveClaims();
    }

    void resolveClaims() {
        claimDelivery.finish(
                answers.values().stream()
                        .map(m -> str(m, "action", "pass"))
                        .anyMatch(a -> !a.endsWith("pass")));
        var winners = new ArrayList<TablePlayer>();
        for (var e : answers.entrySet())
            if (str(e.getValue(), "action", "").startsWith("hu_")) winners.add(e.getKey());
        winners.sort(Comparator.comparingInt(p -> Math.floorMod(seats.indexOf(p) - source, playerCount)));
        if (!winners.isEmpty()) {
            if (riichi) {
                String policy = str(config, "hepai_way", "multi_ron");
                if (winners.size() == 3 && policy.equals("three_ron_abort")) {
                    drawEnd("three_ron_abort");
                    return;
                }
                if (policy.equals("head_bump")) winners.subList(1, winners.size()).clear();
            } else if ((gb || qingque || classicalFlow != null || zhongyong || indicatorFlow != null || wuhanFlow != null)
                    && winners.size() > 1)
                winners.subList(1, winners.size()).clear();
            win(winners, lastTile, source);
            return;
        }
        if (riichi) riichiFlow.passedRon();
        if (indicatorFlow != null)
            answers.forEach((player, answer) -> {
                if (str(answer, "action", "").equals("nc_jingdiao")) indicatorFlow.declare(player);
            });
        if (rob) {
            if (pendingNuki) commitNuki();
            else ownKong();
            return;
        }
        if (declaring && riichi) {
            var p = seats.get(source);
            p.riichi = true;
            p.ippatsu = true;
            p.score -= 1000;
            sticks++;
            declaring = false;
            riichiFlow.publicTags(source);
        } else if (riichi) riichiFlow.publicTags(-1);
        if (riichi && abortAfterCut()) return;
        TablePlayer best = null;
        int priority = 0;
        for (int d = 1; d < playerCount; d++) {
            var p = seats.get((source + d) % playerCount);
            var answer = answers.get(p);
            if (answer == null) continue;
            String action = str(answer, "action", "");
            int rank =
                    action.equals("gang") || action.equals("peng")
                            ? 2
                            : action.startsWith("chi_") ? 1 : 0;
            if (rank > priority) {
                best = p;
                priority = rank;
            }
        }
        if (best == null) {
            draw(nextActive(source), "deal_tile");
            return;
        }
        claimedMeld(best, answers.get(best));
    }

    private boolean postWinKongAllowed(TablePlayer p, String action, int tile) {
        if (shanghaiFlow != null) return shanghaiFlow.kongPreserves(p, action, tile);
        if (wuhanFlow != null) return wuhanFlow.canKong() && (action.equals("angang") || !wuhanFlow.special(tile));
        if (indicatorFlow != null) return indicatorFlow.handMeldAllowed(p, tile, action);
        if (!xueliu || p.flowers.isEmpty()) return true;
        if (!action.equals("gang") && (!p.drawn || cn.satori.mahjong.Java17Compat.last(p.hand) != tile)) return false;
        return waitsAfterKong(p, action, tile, p.hand).containsAll(p.flowers);
    }

    private boolean preservesFutureKong(TablePlayer p, int incomingTile) {
        if (p.flowers.contains(incomingTile) || wall.remaining() <= 0) return false;
        for (int tile : new HashSet<>(p.hand)) {
            if (p.count(tile) != 3) continue;
            var waits = waitsAfterKong(p, "gang", tile, p.hand);
            if (waits.containsAll(p.flowers) && !waits.contains(incomingTile)) return true;
        }
        for (var meld : p.melds) {
            int tile = meld.get(1);
            if (!isPung(meld, tile) || p.count(tile) != 0) continue;
            var hand = new ArrayList<>(p.hand);
            hand.add(tile);
            var waits = waitsAfterKong(p, "jiagang", tile, hand);
            if (waits.containsAll(p.flowers) && !waits.contains(incomingTile)) return true;
        }
        return false;
    }

    private static Set<Integer> waitsAfterKong(TablePlayer p, String action, int tile, List<Integer> hand) {
        if (tile / 10 == p.missing) return Set.of();
        var rest = new ArrayList<>(hand);
        int remove = switch (action) { case "angang" -> 4; case "gang" -> 3; default -> 1; };
        for (int i = 0; i < remove; i++) if (!rest.remove(Integer.valueOf(tile))) return Set.of();
        return new HashSet<>(HandShape.waits(HandShape.counts(rest),
                p.melds.size() + (action.equals("jiagang") ? 0 : 1), true, false));
    }

    void claimedMeld(TablePlayer p, JsonObject answer) {
        int i = seats.indexOf(p), face = normal(lastTile);
        String a = str(answer, "action", "");
        var mask = new ArrayList<Integer>();
        var from = seats.get(source);
        cn.satori.mahjong.Java17Compat.removeLast(from.river);
        boolean removedSideways = !from.sideways.isEmpty()
                && cn.satori.mahjong.Java17Compat.removeLast(from.sideways);
        if (riichi && removedSideways) from.pendingRiichiHorizontal = true;
        List<Integer> pair = ints(answer.getAsJsonArray("pair"));
        if (a.startsWith("chi_")) {
            for (int tile : pair) {
                p.hand.remove(Integer.valueOf(tile));
                mask.add(0);
                mask.add(tile);
            }
            int sideways = SalasasaTableLayout.claimedTileSlot(i, source, 3) * 2;
            mask.addAll(sideways, List.of(1, lastTile));
        } else {
            int groupSize = a.equals("gang") ? 4 : 3;
            int sideways = SalasasaTableLayout.claimedTileSlot(i, source, groupSize, playerCount);
            for (int j = 0; j < groupSize; j++) {
                mask.add(j == sideways ? 1 : 0);
                mask.add(j == sideways ? lastTile : p.take(face));
            }
        }
        breakFirstTurn();
        p.melds.add(mask);
        if (shanghaiFlow != null) shanghaiFlow.claim(i, source);
        if (indicatorFlow != null) indicatorFlow.meld(p, source, lastTile);
        if (wuhanFlow != null) wuhanFlow.claim(i, source);
        p.drawn = false;
        if (p.bot >= 0) sortBotHand(p);
        turn = i;
        if (riichi) {
            flip(policy.called(i, source, a, lastTile, obj("m", p.melds).getAsJsonArray("m")));
            riichiFlow.publicTags(-1);
        }
        var info = obj("cut_tile", lastTile, "cut_from_player", source, "combination_mask", mask);
        if (tacticalClaims.wasAnnounced(i, a)) info.addProperty("silent", true);
        if (a.equals("gang")) applyKong(p, a, source, info);
        activity(i, a, info);
        if (a.equals("gang")) {
            if (wuhanFlow != null) wuhanFlow.kong(i, lastTile, a);
            drawAfterKong(p);
            return;
        }
        if (riichi && !flag(config, "allow_kuikae", false)) {
            p.forbidden.addAll(RiichiTableFlow.forbidden(a, face));
        }
        afterClaim = true;
        replacement = false;
        handWindow();
    }

    void breakFirstTurn() {
        called = true;
        for (var s : seats) s.ippatsu = false;
    }

    void ownKong() {
        var p = seats.get(source);
        int face = normal(lastTile);
        boolean fromDraw = p.drawn && normal(cn.satori.mahjong.Java17Compat.last(p.hand)) == face;
        var mask = new ArrayList<Integer>();
        if (closedKong) {
            for (int n = 0; n < 4; n++) {
                mask.add(hideConcealedKongs() || n == 0 || n == 3 ? 2 : 0);
                mask.add(p.take(face));
            }
            p.melds.add(mask);
        } else {
            var old = p.melds.stream().filter(m -> isPung(m, face)).findFirst().orElseThrow();
            int insert = old.indexOf(1);
            if (insert < 0) insert = 0;
            mask.addAll(old);
            mask.add(insert, 3);
            mask.add(insert + 1, p.take(face));
            p.melds.set(p.melds.indexOf(old), mask);
        }
        rob = false;
        p.drawn = false;
        if (p.bot >= 0) sortBotHand(p);
        p.forbidden.clear();
        turn = source;
        breakFirstTurn();
        String a = closedKong ? "angang" : "jiagang";
        if (riichi) flip(policy.called(turn, turn, a, face, obj("m", p.melds).getAsJsonArray("m")));
        var info =
                obj(
                        "combination_mask",
                        mask,
                        "is_mo_gang",
                        fromDraw,
                        "combination_target",
                        (closedKong ? "G" : "k") + face);
        applyKong(p, a, source, info);
        activity(turn, a, info);
        if (wuhanFlow != null) wuhanFlow.kong(turn, face, a);
        drawAfterKong(p);
    }

    private void drawAfterKong(TablePlayer player) {
        if (indicatorFlow == null || !indicatorFlow.beforeKongDraw(player)) draw(turn, "deal_gang_tile");
    }

    void flip(int count) {
        for (int i = 0; i < count; i++) revealDora();
    }

    void revealDora() {
        wall.revealIndicator();
        var indicators = wall.indicators(false);
        var packet =
                obj(
                        "type",
                        "gamestate/riichi/update_dora",
                        "gamestate_id",
                        id,
                        "dora_indicators",
                        indicators.subList(0, 1),
                        "kan_dora_indicators",
                        indicators.subList(1, indicators.size()));
        broadcast(packet);
    }

    final List<SichuanSettlement.Kong> kongLedger = new ArrayList<>();

    private record PendingWin(JsonObject details, int[] payments) {}

    private final List<PendingWin> deferredWins = new ArrayList<>();

    int kongIncome(TablePlayer p) {
        int i = seats.indexOf(p);
        return kongLedger.stream().filter(k -> k.gainer() == i).mapToInt(k -> k.deltas()[i]).sum();
    }

    final List<Integer> roundWinners = new ArrayList<>(), tenpai = new ArrayList<>();
    String outcome = "", resultId = "";
    int firstNextDealer = -1, lastWinner = -1;

    boolean[] alreadyWon() {
        boolean[] won = new boolean[playerCount];
        for (int i = 0; i < playerCount; i++) won[i] = seats.get(i).won;
        return won;
    }

    void applyKong(TablePlayer p, String a, int from, JsonObject info) {
        kongs++;
        if (hongzhongFlow != null) hongzhongFlow.kong(p, a, from, info);
        if (indicatorFlow != null) indicatorFlow.kong(p, lastTile, a);
        if (!sichuan) return;
        var record = SichuanSettlement.kong(a, seats.indexOf(p), from, alreadyWon());
        if (xueliu && a.equals("gang")) {
            int[] delta = record.deltas();
            delta[from]--;
            delta[record.gainer()]++;
            record = new SichuanSettlement.Kong(record.gainer(), delta);
        }
        if (doubles) record = new SichuanSettlement.Kong(record.gainer(),
                SichuanSettlement.excludePartner(record.deltas(), record.gainer()));
        kongLedger.add(record);
        if (doubles) return;
        adjust(record.deltas());
        info.add("gang_score_changes", deltaMap(record.deltas()));
        info.addProperty(
                "gang_score_type",
                a.equals("angang") ? "xiayu2" : a.equals("jiagang") ? "xiayu1" : "guafeng");
    }

    JsonObject deltaMap(int[] delta) {
        var o = new JsonObject();
        for (int i = 0; i < playerCount; i++) o.addProperty("" + i, delta[i]);
        return o;
    }

    void adjust(int[] delta) {
        for (int i = 0; i < playerCount; i++) seats.get(i).score += delta[i];
    }

    boolean abortAfterCut() {
        boolean[] r = new boolean[playerCount];
        int[] ks = new int[playerCount];
        for (int i = 0; i < playerCount; i++) {
            r[i] = seats.get(i).riichi;
            ks[i] = (int) seats.get(i).melds.stream().filter(m -> m.size() == 8).count();
        }
        String reason =
                RiichiRound.fourWinds(seats.stream().map(s -> s.oldRiver).toList(), called, config)
                        ? "four_wind_abort"
                        : RiichiRound.fourKans(ks, config)
                                ? "four_kan_abort"
                                : RiichiRound.fourRiichi(r, config) ? "four_riichi_abort" : "";
        if (reason.isEmpty()) return false;
        drawEnd(reason);
        return true;
    }

    void win(List<TablePlayer> winners, int tile, int from) {
        if (xueliu) {
            xueliuWin(winners, tile, from);
            return;
        }
        boolean self = from < 0;
        if (wuhanFlow != null) {
            var winner = cn.satori.mahjong.Java17Compat.first(winners);
            int distance = Math.floorMod(seats.indexOf(winner) - from, playerCount);
            wuhanFlow.finish(winner, tile, from,
                    self ? "hu_self" : List.of("hu_first", "hu_second", "hu_third").get(distance - 1));
            return;
        }
        if (indicatorFlow != null) {
            var winner = cn.satori.mahjong.Java17Compat.first(winners);
            var quote = LocalScoring.score(rule, context(winner, tile, self));
            if (!flag(quote, "legal", false)) throw new IllegalArgumentException("未达到起和条件");
            int distance = Math.floorMod(seats.indexOf(winner) - from, playerCount);
            indicatorFlow.settle(winner, tile, from, quote,
                    self ? "hu_self" : List.of("hu_first", "hu_second", "hu_third").get(distance - 1));
            return;
        }
        if (hongzhongFlow != null) {
            var winner = cn.satori.mahjong.Java17Compat.first(winners);
            var evaluation = LocalScoring.score(rule, context(winner, tile, self));
            if (!flag(evaluation, "legal", false)) throw new IllegalArgumentException("红中麻将只能自摸");
            hongzhongFlow.win(winner, tile, evaluation);
            return;
        }
        if (classicalFlow != null) {
            var winner = cn.satori.mahjong.Java17Compat.first(winners);
            var evaluation = LocalScoring.score(rule, context(winner, tile, self));
            if (!flag(evaluation, "legal", false)) throw new IllegalArgumentException("未达到起和条件");
            classicalFlow.settle(winner, tile, from, evaluation);
            return;
        }
        if (riichi) winners = riichiFlow.firstStage(winners, tile, from);
        if (shanghaiFlow != null) winners = shanghaiFlow.firstSettlement(winners, tile, from);
        boolean[] won = alreadyWon();
        if (sichuan && firstNextDealer < 0)
            firstNextDealer = winners.size() > 1 ? from : seats.indexOf(cn.satori.mahjong.Java17Compat.first(winners));
        if (sichuan
                && !self
                && replacement
                && !kongLedger.isEmpty()
                && cn.satori.mahjong.Java17Compat.last(kongLedger).gainer() == from) {
            var back = SichuanSettlement.refund(cn.satori.mahjong.Java17Compat.removeLast(kongLedger));
            if (!doubles) {
                adjust(back);
                result(obj("hu_class", "gang_refund", "score_changes", deltaMap(back)), null);
            }
        }
        for (int n = 0; n < winners.size(); n++) {
            var p = winners.get(n);
            int i = seats.indexOf(p);
            var evaluation = LocalScoring.score(rule, context(p, tile, self));
            if (!flag(evaluation, "legal", false)) {
                if (riichi && flag(config, "open_cuohe", false) && flag(evaluation, "win", false)) {
                    riichiFlow.wrongWin(p, self, tile);
                    return;
                }
                if (gb && flag(config, "open_cuohe", false)) {
                    var penalty = Guobiao.wrongWin(i, num(config, "cuohe_type", 0));
                    adjust(penalty);
                    p.wrongWin = true;
                    // OMU GuobiaoGameState parity: broadcast peida tag, show cuohe settlement, wait for ready, then resume.
                    var tagMap = new JsonObject();
                    for (int sIdx = 0; sIdx < playerCount; sIdx++)
                        tagMap.add("" + sIdx, obj("v", seats.get(sIdx).tagList()).get("v"));
                    broadcast(packet("refresh_player_tag_list", "refresh_player_tag_list_info",
                            obj("player_to_tag_list", tagMap)));
                    var displayHand = new ArrayList<>(p.hand);
                    if (!self) displayHand.add(tile);
                    result(
                            obj(
                                    "hu_class",
                                    "cuohe",
                                    "hepai_player_index",
                                    i,
                                    "hepai_tile",
                                    tile,
                                    "hepai_player_hand",
                                    displayHand,
                                    "hu_fan",
                                    List.of("错和"),
                                    "score_changes",
                                    deltaMap(penalty)),
                            null);
                    boolean resumeSelf = self;
                    boolean resumeRob = rob;
                    int resumeFrom = from;
                    pendingCuoheResume = () -> {
                        if (resumeSelf) handWindow();
                        else if (resumeRob) ownKong();
                        else draw(nextActive(resumeFrom), "deal_tile");
                    };
                    beginReady();
                    return;
                }
                throw new IllegalArgumentException("未达到起和条件");
            }
            boolean first = n == 0 && (!riichi || !riichiFlow.previousStagePaid());
            int fan = num(evaluation, "fan", 0), usedSticks = first ? sticks : 0;
            int[] deltas =
                    shanghaiFlow != null
                            ? ShanghaiScoring.payments(i, num(evaluation, "base", 0), from,
                                    shanghaiFlow.partners(i), from >= 0 && seats.get(from).riichi)
                            : zhongyong
                            ? ZhongyongScoring.payments(i, fan, zhongyongPayer(i, tile, from))
                            : gb
                            ? Guobiao.payments(i, from, fan)
                            : qingque ? qingquePayments(i, from, num(evaluation, "base", 0))
                            : riichi
                                    ? ints(
                                                    Riichi.payments(
                                                            evaluation,
                                                            i,
                                                            from,
                                                            0,
                                                            first ? honba : 0,
                                                            usedSticks,
                                                            config))
                                            .stream()
                                            .mapToInt(v -> v)
                                            .toArray()
                                    : SichuanSettlement.payWin(
                                            i,
                                            from,
                                            num(evaluation, "base", 1),
                                            self,
                                            exchange,
                                            won);
            if (doubles) deltas = SichuanSettlement.excludePartner(deltas, i);
            if (riichi) sticks = 0;
            boolean defer = sichuan;
            if (!defer) adjust(deltas);
            roundWinners.add(i);
            lastWinner = i;
            if (sichuan) p.won = true;
            var winningHand = new ArrayList<>(p.hand);
            if (!self) winningHand.add(tile);
            var data =
                    obj(
                            "hepai_player_index",
                            i,
                            "hepai_tile",
                            tile,
                            "win_player_index",
                            i,
                            "is_zimo",
                            self,
                            "ron_discarder_index",
                            from,
                            "is_qianggang",
                            rob,
                            "hu_fan",
                            evaluation.get("names"),
                            "hu_score",
                            gb || zhongyong
                                    ? fan
                                    : qingque ? evaluation.get("fan")
                                    : riichi
                                            ? num(evaluation, "score", 0)
                                            : num(evaluation, "base", 1),
                            "hu_class",
                            self
                                    ? "hu_self"
                                    : List.of("hu_first", "hu_second", "hu_third")
                                            .get(Math.floorMod(i - from - 1, playerCount)),
                            "score_changes",
                            deltaMap(deltas),
                            "multi_ron",
                            winners.size() > 1 || shanghaiFlow != null && shanghaiFlow.multipleWinners());
            boolean ongoing = defer && !bloodBattleFinished();
            data.addProperty("round_continues", ongoing);
            data.add("hepai_player_hand", obj("v", winningHand).get("v"));
            data.add("hepai_player_combination_mask", obj("v", p.melds).get("v"));
            if (zhongyong) data.addProperty("recycle_discard", !self && !rob);
            if (shanghaiFlow != null) {
                data.addProperty("recycle_discard", !self && !rob && !shanghaiFlow.hasPendingWinners());
                if (!shanghaiFlow.partners(i).isEmpty()) data.getAsJsonArray("hu_fan").add("承包结算");
                firstNextDealer = shanghaiFlow.multipleWinners() ? from : i;
            }
            if (sichuan && !self) {
                data.addProperty("recycle_discard", n == winners.size() - 1);
                if (rob && n == 0) {
                    // The local engine has not yet promoted the pung or consumed this tile.
                    var declarer = seats.get(from);
                    declarer.take(normal(tile));
                    declarer.drawn = false;
                    data.addProperty("local_robbed_hand_count", declarer.hand.size());
                }
                p.hand.add(tile);
            }
            if (defer) {
                var settled = data.deepCopy();
                settled.remove("local_robbed_hand_count");
                deferredWins.add(new PendingWin(settled, deltas));
                data.remove("hepai_player_hand");
                data.remove("hepai_player_combination_mask");
                data.remove("hu_score");
                data.remove("score_changes");
                data.addProperty("suppress_hand_reveal", true);
                data.addProperty("defer_score_settlement", true);
            }
            if (riichi) {
                data.add("score_changes", riichiFlow.originalDeltas(deltas));
                riichiFlow.enrichWin(data, evaluation, p, usedSticks);
            }
            result(data, defer && self ? p : null);
        }
        if (riichi && riichiFlow.waitForNextWinner()) return;
        if (shanghaiFlow != null && shanghaiFlow.hasPendingWinners()) {
            if (phase != Phase.FINISHED) beginReady();
            return;
        }
        pendingNuki = false;
        boolean robbedKong = rob;
        declaring = false;
        rob = false;
        if (sichuan && !bloodBattleFinished()) {
            if (!self && !robbedKong
                    && !seats.get(from).river.isEmpty()
                    && cn.satori.mahjong.Java17Compat.last(seats.get(from).river) == tile) {
                cn.satori.mahjong.Java17Compat.removeLast(seats.get(from).river);
                cn.satori.mahjong.Java17Compat.removeLast(seats.get(from).sideways);
            }
            draw(nextActive(seats.indexOf(cn.satori.mahjong.Java17Compat.last(winners))), "deal_tile");
            return;
        }
        if (doubles) {
            drawEnd("team_finished");
            return;
        }
        if (sichuan) settleDeferred(true);
        finishRound("win");
    }

    private int zhongyongPayer(int winner, int tile, int from) {
        if (from < 0) return -1;
        int last = zhongyongDiscards.size() - 1;
        while (last >= 0 && zhongyongDiscards.get(last).seat() != winner) last--;
        if (last >= 0 && zhongyongDiscards.get(last).tile() == tile) return -1;
        for (int i = last + 1; i < zhongyongDiscards.size(); i++) {
            var discard = zhongyongDiscards.get(i);
            if (discard.tile() == tile) return discard.seat();
        }
        return from;
    }

    void result(JsonObject data, TablePlayer hiddenDrawOwner) {
        String outcome = str(data, "hu_class", "");
        if (hideConcealedKongs() && (outcome.startsWith("hu_") || outcome.equals("liuju"))) {
            var revealed = new JsonObject();
            for (int seat = 0; seat < playerCount; seat++) {
                var kongs = seats.get(seat).melds.stream().filter(LocalMatch::concealed).toList();
                if (!kongs.isEmpty()) revealed.add(Integer.toString(seat), obj("masks", kongs).get("masks"));
            }
            if (revealed.size() > 0) data.add("revealed_angang_masks", revealed);
        }
        if (tacticalClaims.wasAnnounced(
                num(data, "hepai_player_index", -1), outcome))
            data.addProperty("silent", true);
        data.addProperty("action_tick", ++tick);
        data.add("player_to_score", bySeat(p -> p.score));
        if (!riichi && data.has("score_changes")) {
            var changes = data.getAsJsonObject("score_changes");
            var original = new JsonObject();
            for (int i = 0; i < playerCount; i++)
                original.addProperty("" + seats.get(i).original, num(changes, "" + i, 0));
            data.add("score_history_changes", original);
        }
        var packet = packet("show_result", "show_result_info", data);
        if (hiddenDrawOwner == null) {
            settlements.add(packet.deepCopy());
            broadcast(packet);
        } else {
            var publicPacket = packet.deepCopy();
            publicPacket.getAsJsonObject("show_result_info").addProperty("hepai_tile", 0);
            settlements.add(publicPacket);
            for (var p : seats) send(p, p == hiddenDrawOwner ? packet : publicPacket);
        }
    }

    private void xueliuWin(List<TablePlayer> winners, int tile, int from) {
        boolean self = from < 0;
        if (firstNextDealer < 0) firstNextDealer = winners.size() > 1 ? from : seats.indexOf(cn.satori.mahjong.Java17Compat.first(winners));
        boolean robbed = rob;
        if (robbed && !self) {
            var sourcePlayer = seats.get(from);
            sourcePlayer.take(tile);
            sourcePlayer.drawn = false;
        }
        for (int i = 0; i < winners.size(); i++) {
            var p = winners.get(i);
            int seat = seats.indexOf(p);
            var score = LocalScoring.score(rule, context(p, tile, self));
            if (!flag(score, "legal", false)) throw new IllegalArgumentException("未达到起和条件");
            int base = num(score, "base", 0);
            var delta = SichuanSettlement.payWin(seat, from, base, self, true, alreadyWon());
            adjust(delta);
            if (self) cn.satori.mahjong.Java17Compat.removeLast(p.hand);
            p.flowers.add(tile);
            p.drawn = false;
            boolean last = i == winners.size() - 1;
            if (last && !self && !robbed && !seats.get(from).river.isEmpty()) {
                cn.satori.mahjong.Java17Compat.removeLast(seats.get(from).river);
                cn.satori.mahjong.Java17Compat.removeLast(seats.get(from).sideways);
            }
            var data = obj("hepai_player_index", seat, "hepai_tile", tile, "is_zimo", self,
                    "ron_discarder_index", from, "is_qianggang", robbed, "recycle_discard", last,
                    "hu_fan", score.get("names"), "hu_score", base, "hu_class", self ? "hu_self"
                            : List.of("hu_first", "hu_second", "hu_third").get(i),
                    "round_continues", true, "suppress_hand_reveal", true, "score_changes", deltaMap(delta),
                    "multi_ron", winners.size() > 1);
            if (robbed && i == 0) data.addProperty("local_robbed_hand_count", seats.get(from).hand.size());
            result(data, null);
        }
        rob = false;
        draw(seats.indexOf(cn.satori.mahjong.Java17Compat.last(winners)), "deal_tile");
    }

    private int[] qingquePayments(int winner, int discarder, int base) {
        int[] deltas = new int[playerCount];
        if (discarder < 0) Arrays.fill(deltas, -base);
        else deltas[discarder] = -3 * base;
        deltas[winner] = 3 * base;
        return deltas;
    }

    private boolean unlimited() {
        return qingque && flag(config, "unlimited_rounds", false);
    }

    private JsonObject unlimitedInfo() {
        return obj("revision", withdrawalRevision, "enabled", true,
                "finishing", phase == Phase.READY && !withdrawn.isEmpty(), "current_round", round,
                "withdrawn_players", withdrawn.stream().map(p -> obj("user_id", p.uid, "username", p.name)).toList());
    }

    private boolean bloodBattleFinished() {
        return roundWinners.size() >= 3
                || doubles && roundWinners.size() == 2
                   && (roundWinners.get(0) + 2) % 4 == roundWinners.get(1);
    }

    void drawEnd(String reason) {
        if (wuhanFlow != null) {
            wuhanFlow.finish(null, 0, -1, reason);
            return;
        }
        if (indicatorFlow != null) {
            indicatorFlow.settle(null, 0, -1, new JsonObject(), reason);
            return;
        }
        if (hongzhongFlow != null) {
            hongzhongFlow.draw(reason);
            return;
        }
        if (riichi && reason.equals("liuju")) reason = "ryuukyoku";
        if (xueliu) {
            settleXueliuWall();
            finishRound(reason);
            return;
        }
        if (sichuan) {
            List<JsonObject> views =
                    seats.stream()
                            .map(
                                    p ->
                                            obj(
                                                    "hand",
                                                    p.hand,
                                                    "melds",
                                                    p.melds,
                                                    "dingque",
                                                    p.missing,
                                                    "discards",
                                                    p.oldRiver,
                                                    "won",
                                                    p.won))
                            .toList();
            var checks = doubles && bloodBattleFinished() ? List.<SichuanSettlement.Check>of()
                    : SichuanSettlement.finish(views, kongLedger, config,
                            str(config, "sub_rule", "sichuan/standard"), lastWinner);
            if (doubles) {
                settleSichuanDoubles(checks, reason);
                finishRound(reason);
                return;
            }
            boolean needsFallback = checks.isEmpty() && deferredWins.isEmpty();
            settleSichuanRound(checks.isEmpty());
            for (int index = 0; index < checks.size(); index++) {
                var check = checks.get(index);
                int seat = check.seat();
                var player = seats.get(seat);
                adjust(check.deltas());
                result(
                        obj(
                                "hu_class",
                                "liuju",
                                "liuju_step",
                                "chajiao",
                                "hepai_player_index",
                                seat,
                                "liuju_status",
                                obj("" + seat, check.status()),
                                "liuju_hands",
                                obj("" + seat, player.hand),
                                "hepai_player_combination_mask",
                                player.melds,
                                "tenpai_tiles",
                                obj("" + seat, check.waits()),
                                "liuju_status_final",
                                index == checks.size() - 1,
                                "liuju_refund",
                                check.refunded(),
                                "score_changes",
                                deltaMap(check.deltas())),
                        null);
            }
            if (needsFallback) result(obj("hu_class", "liuju", "liuju_step", "final",
                    "liuju_status_final", true, "score_changes", deltaMap(new int[playerCount])), null);
            finishRound(reason);
            return;
        }
        var deltas = new int[playerCount];
        if (riichi && reason.equals("ryuukyoku")) {
            result(riichiFlow.exhaust(deltas), null);
        } else if (gb && reason.equals("liuju")) {
            var hands = new JsonObject();
            var waiting = new JsonObject();
            for (int seat = 0; seat < seats.size(); seat++) {
                var player = seats.get(seat);
                if (player.wrongWin) continue;
                var waits = Guobiao.waits(player.hand, obj("melds", player.melds).getAsJsonArray("melds"));
                if (waits.isEmpty()) continue;
                hands.add("" + seat, obj("hand", player.hand).get("hand"));
                waiting.add("" + seat, obj("waits", waits.stream().sorted().toList()).get("waits"));
            }
            result(obj("hu_class", reason, "hepai_player_index", -1, "tenpai_hands", hands,
                    "tenpai_tiles", waiting, "score_changes", deltaMap(deltas)), null);
        } else
            result(
                    obj(
                            "hu_class",
                            reason,
                            "hepai_player_index",
                            -1,
                            "tenpai_hands",
                            new JsonObject(),
                            "score_changes",
                            deltaMap(deltas)),
                    null);
        finishRound(reason);
    }

    void finishRound(String reason) {
        finishRound(reason, () -> {});
    }

    void finishRound(String reason, Runnable present) {
        outcome = reason;
        for (var p : seats) {
            p.history.add(p.score - p.baseScore);
            p.rounds.add(round);
        }
        if (phase == Phase.FINISHED) return;
        beginReady(present);
    }

    private void settleXueliuWall() {
        sichuanHandsRevealed = true;
        var revealed = new JsonObject();
        var hands = new ArrayList<JsonObject>();
        for (int i = 0; i < playerCount; i++) {
            var p = seats.get(i);
            var hand = obj("hand", p.hand, "melds", p.melds, "dingque", p.missing);
            hands.add(hand);
            revealed.add("" + i, hand.get("hand"));
        }
        result(obj("hu_class", "liuju", "liuju_step", "reveal_hu", "liuju_hu_hands", revealed), null);
        var checks = SichuanSettlement.finishXueliu(hands, config);
        for (int i = 0; i < checks.size(); i++) {
            var check = checks.get(i);
            String seat = Integer.toString(check.seat());
            var p = seats.get(check.seat());
            adjust(check.deltas());
            result(obj("hu_class", "liuju", "liuju_step", "chajiao", "hepai_player_index", check.seat(),
                    "liuju_status", obj(seat, check.status()), "liuju_hands", obj(seat, p.hand),
                    "hepai_player_combination_mask", p.melds, "liuju_status_final", i + 1 == checks.size(),
                    "score_changes", deltaMap(check.deltas()), "tenpai_tiles", obj(seat, check.waits())), null);
        }
    }

    private void settleSichuanDoubles(List<SichuanSettlement.Check> checks, String reason) {
        sichuanHandsRevealed = true;
        var before = bySeat(p -> p.score);
        var players = new JsonArray();
        var events = new JsonArray();
        var bySeat = new HashMap<Integer, SichuanSettlement.Check>();
        for (var check : checks) bySeat.put(check.seat(), check);
        for (var kong : kongLedger) {
            int actor = kong.gainer();
            var p = seats.get(actor);
            var check = bySeat.get(actor);
            var delta = check == null || check.status().equals("ting") ? kong.deltas() : new int[4];
            adjust(delta);
            events.add(doublesEvent("kong", actor, p.hand, p.melds, delta, "杠", List.of()));
        }
        for (var win : deferredWins) {
            var data = win.details();
            int actor = num(data, "hepai_player_index", -1);
            adjust(win.payments());
            events.add(doublesEvent(flag(data, "is_zimo", false) ? "zimo" : "ron", actor,
                    data.get("hepai_player_hand"), data.get("hepai_player_combination_mask"), win.payments(),
                    "", data.get("hu_fan")));
        }
        for (var check : checks) {
            var actor = check.seat();
            var p = seats.get(actor);
            adjust(check.deltas());
            events.add(doublesEvent(check.status().startsWith("hua_zhu") ? "penalty" : "chajiao",
                    actor, p.hand, p.melds, check.deltas(), check.status(), List.of()));
        }
        for (int i = 0; i < 4; i++) {
            var p = seats.get(i);
            var check = bySeat.get(i);
            players.add(obj("seat", i, "original_seat", p.original, "team_id", i % 2, "username", p.name,
                    "hand", p.hand, "melds", p.melds, "status", p.won ? "hu"
                            : check == null ? "unfinished" : check.status()));
        }
        var change = new int[4];
        for (int i = 0; i < 4; i++) change[i] = seats.get(i).score - num(before, "" + i, 0);
        var summary = obj("version", 2, "round", round, "max_rounds", maxRound * 4, "dealer_seat", dealer,
                "reason", reason, "players", players, "events", events,
                "scores_before", before, "scores_after", bySeat(p -> p.score), "changes", deltaMap(change),
                "team_totals", List.of(seats.get(0).score + seats.get(2).score, seats.get(1).score + seats.get(3).score),
                "team_changes", List.of(change[0] + change[2], change[1] + change[3]));
        teamRoundDifferences.add((change[0] + change[2]) - (change[1] + change[3]));
        var revealed = new JsonObject();
        for (int seat = 0; seat < playerCount; seat++)
            revealed.add("" + seat, obj("hand", seats.get(seat).hand).get("hand"));
        result(obj("hu_class", "liuju", "liuju_step", "board_summary", "sichuan_settlement", summary,
                "liuju_hu_hands", revealed,
                "liuju_status_final", true, "score_changes", deltaMap(change)), null);
        deferredWins.clear();
    }

    private JsonObject doublesEvent(String kind, int actor, Object hand, Object melds,
            int[] change, String detail, Object fans) {
        int payers = (int) Arrays.stream(change).filter(score -> score < 0).count();
        return obj("kind", kind, "seat", actor, "hand", hand, "melds", melds, "changes", deltaMap(change),
                "detail", detail, "fans", fans, "points", -Arrays.stream(change).min().orElse(0),
                "per_payer", payers > 1, "duration_ms", 2500);
    }

    private void beginReady() {
        beginReady(() -> {});
    }

    private void beginReady(Runnable present) {
        window(Phase.READY);
        resultId = UUID.randomUUID().toString();
        for (var p : seats) if (p.bot < 0) ask(p, List.of("ready"), new JsonObject());
        present.run();
        readyStatus();
        if (asks.isEmpty()) nextRound();
    }

    void settleDeferred(boolean finalPanel) {
        if (deferredWins.isEmpty()) return;
        settleSichuanRound(finalPanel);
    }

    private void settleSichuanRound(boolean finalPanel) {
        sichuanHandsRevealed = true;
        JsonObject revealed = new JsonObject();
        for (int seat = 0; seat < seats.size(); seat++)
            revealed.add("" + seat, obj("hand", seats.get(seat).hand).get("hand"));
        result(
                obj("hu_class", "liuju", "liuju_step", "reveal_hu", "liuju_hu_hands", revealed),
                null);
        emitWorldView();
        for (int index = 0; index < deferredWins.size(); index++) {
            var win = deferredWins.get(index);
            var data = win.details();
            adjust(win.payments());
            data.addProperty("liuju_step", "settle_hu");
            data.addProperty("round_continues", false);
            data.addProperty("suppress_hand_reveal", true);
            data.addProperty("liuju_status_final", finalPanel && index == deferredWins.size() - 1);
            result(data, null);
        }
        deferredWins.clear();
    }

    void readyStatus() {
        var sync = settlementSync();
        var msg = packet("ready_status", "ready_status_info", obj("player_to_ready", sync.get("player_to_ready")));
        msg.add("settlement_sync", sync);
        broadcast(msg);
    }

    JsonObject settlementSync() {
        var ready = new JsonObject();
        for (int i = 0; i < playerCount; i++) ready.addProperty("" + i, !asks.containsKey(seats.get(i)));
        return obj(
                        "phase",
                        "waiting_ready",
                        "gamestate_id",
                        id,
                        "result_id",
                        resultId,
                        "remaining_ms",
                        untimed ? 0 : (roundTime + stepTime) * 1000,
                        "player_to_ready",
                        ready);
    }

    void nextRound() {
        if (pendingCuoheResume != null) {
            var resume = pendingCuoheResume;
            pendingCuoheResume = null;
            resume.run();
            return;
        }
        if (shanghaiFlow != null && shanghaiFlow.presentNextWinner()) return;
        if (riichi) {
            if (riichiFlow.continueWin()) return;
            var initial = seats.stream().sorted(Comparator.comparingInt(p -> p.original)).toList();
            var winners = roundWinners.stream().map(i -> seats.get(i).original).toList();
            var ready = tenpai.stream().map(i -> seats.get(i).original).toList();
            var next =
                    RiichiRound.advance(
                            outcome,
                            cn.satori.mahjong.Java17Compat.first(seats).original,
                            winners,
                            ready,
                            round,
                            honba,
                            initial.stream().mapToInt(p -> p.score).toArray(),
                            config);
            if (flag(next, "end", false)) {
                end();
                return;
            }
            if (!flag(next, "renchan", false)) Collections.rotate(seats, -1);
            round = num(next, "round", round + 1);
            honba = num(next, "honba", 0);
        } else if (indicatorFlow != null) {
            boolean repeat = indicatorFlow.nanchangStandard ? lastWinner <= 0 : indicatorFlow.beijing && lastWinner == 0;
            if (!repeat) {
                if (round >= 4 * maxRound) {
                    end();
                    return;
                }
                round++;
                int next = indicatorFlow.beijing || indicatorFlow.nanchangStandard ? 1 : lastWinner;
                if (next > 0) Collections.rotate(seats, -next);
            }
        } else if (hongzhongFlow != null || shanghaiFlow != null) {
            if (round >= 4 * maxRound) {
                end();
                return;
            }
            round++;
            int next = shanghaiFlow == null ? lastWinner : firstNextDealer;
            if (next > 0) Collections.rotate(seats, -next);
        } else if (classicalFlow != null || zhongyong || wuhanFlow != null) {
            if (zhongyong || wuhanFlow != null || lastWinner != dealer) {
                if (round >= 4 * maxRound) {
                    end();
                    return;
                }
                round++;
                Collections.rotate(seats, -1);
            }
        } else {
            if (unlimited() ? !withdrawn.isEmpty() : round >= 4 * maxRound) {
                end();
                return;
            }
            round++;
            if (doubles) {
                dealer = (dealer + 1) % playerCount;
            } else if (sichuan) {
                if (firstNextDealer >= 0) dealer = firstNextDealer;
            } else if (!hongque && (round == 5 || round == 9 || round == 13)) {
                int[] order =
                        round == 5
                                ? new int[] {1, 0, 3, 2}
                                : round == 9 ? new int[] {2, 3, 1, 0} : new int[] {3, 2, 0, 1};
                seats.sort(
                        Comparator.comparingInt(
                                p -> {
                                    for (int n = 0; n < 4; n++)
                                        if (order[n] == p.original) return n;
                                    throw new AssertionError();
                                }));
            } else if (!hongque) Collections.rotate(seats, -1);
        }
        serial++;
        beginRound();
    }

    void end() {
        if (phase == Phase.FINISHED) return;
        clearWindow();
        phase = Phase.FINISHED;
        // Acknowledgements pace result screens; votes and the last disconnect cannot
        // cancel wins that the arbiter has already confirmed.
        if (riichi) riichiFlow.settleConfirmedWins();
        if (shanghaiFlow != null) while (shanghaiFlow.presentNextWinner()) { /* Apply confirmed payments. */ }
        if (sichuan) settleDeferred(true);
        var standings = new JsonObject();
        List<TablePlayer> entry =
                seats.stream().sorted(Comparator.comparingInt(s -> s.original)).toList();
        JsonArray pts = null;
        if (riichi) {
            var fin =
                    RiichiPoints.finalScores(
                            entry.stream().mapToInt(p -> p.score).toArray(),
                            num(config, "starting_score", 25000),
                            sticks,
                            config);
            sticks = fin.get("sticks").getAsInt();
            pts = fin.getAsJsonArray("points");
            for (int i = 0; i < playerCount; i++)
                entry.get(i).score = fin.getAsJsonArray("scores").get(i).getAsInt();
        }
        var sorted =
                entry.stream()
                        .sorted(cn.satori.mahjong.Java17Compat.reversed(Comparator.comparingInt((TablePlayer s) -> s.score)))
                        .toList();
        int teamWinner = doubles ? winningSichuanTeam() : -1;
        boolean competitionRanking = exchange || indicatorFlow != null && indicatorFlow.nanchangStandard;
        for (int rank = 0; rank < playerCount; rank++) {
            var p = sorted.get(rank);
            int place =
                    doubles ? (teamWinner < 0 || seats.indexOf(p) % 2 == teamWinner ? 1 : 2)
                    : competitionRanking
                            ? 1 + (int) entry.stream().filter(s -> s.score > p.score).count()
                            : rank + 1;
            int ties = (int) entry.stream().filter(s -> s.score == p.score).count();
            double competition = competitionRanking ? 5 - place - (ties - 1) * 0.5 : 0;
            var row =
                    obj(
                            "user_id",
                            p.uid,
                            "username",
                            p.name,
                            "rank",
                            place,
                            "score",
                            p.score,
                            "original_player_index",
                            p.original,
                            "pt",
                            pts == null
                                    ? competition
                                    : pts.get(p.original).getAsDouble()
                                            - riichiFlow.resultPenalty(p));
            if (competitionRanking) row.addProperty("competition_points", competition);
            if (doubles) row.addProperty("team_id", seats.indexOf(p) % 2);
            standings.add("" + seats.indexOf(p), row);
        }
        broadcast(
                packet(
                        "game_end",
                        "game_end_info",
                        obj("player_final_data", standings, "master_seed", seed.toString())));
        long drain = claimDelivery.drainDelay();
        if (drain == 0) output.accept(obj("event", "ended", "game", id));
        else
            loop.schedule(
                    () -> output.accept(obj("event", "ended", "game", id)),
                    drain,
                    TimeUnit.NANOSECONDS);
    }

    private int winningSichuanTeam() {
        int blue = seats.get(0).score + seats.get(2).score;
        int red = seats.get(1).score + seats.get(3).score;
        if (blue != red) return blue > red ? 0 : 1;
        for (var difference : cn.satori.mahjong.Java17Compat.reversed(teamRoundDifferences))
            if (difference != 0) return difference > 0 ? 0 : 1;
        return -1;
    }

    private record Ballot(UUID voter, String kind) {}

    private final Map<Ballot, Long> cooldown = new HashMap<>();
    private int voteGeneration;
    private long voteDeadline, pauseDeadline;
    private UUID refusal;
    private final Map<TablePlayer, Long> frozenClocks = new HashMap<>();

    JsonObject votePacket() {
        var votes = new JsonObject();
        int agreed = 0, humans = 0;
        for (var p : seats) {
            String cast;
            if (p.bot >= 0) cast = "bot";
            else {
                humans++;
                cast =
                        p.id.equals(refusal)
                                ? "refuse"
                                : approvals.contains(p.id) || p.disconnected ? "agree" : "pending";
                if (cast.equals("agree")) agreed++;
            }
            votes.addProperty(Integer.toString(seats.indexOf(p)), cast);
        }
        long countdown =
                Math.max(
                        0,
                        TimeUnit.NANOSECONDS.toSeconds(
                                voteDeadline - nanoTime.getAsLong() + 999_999_999));
        return obj(
                "type",
                "gamestate/vote_update",
                "gamestate_id",
                id,
                "success",
                true,
                "vote_info",
                obj(
                        "phase",
                        votePhase,
                        "vote_type",
                        voteKind,
                        "votes",
                        votes,
                        "agree",
                        agreed,
                        "refuse",
                        refusal == null ? 0 : 1,
                        "total",
                        humans,
                        "countdown",
                        countdown));
    }

    void votePhase(String phase, long seconds, Runnable atEnd) {
        votePhase = phase;
        int generation = ++voteGeneration;
        voteDeadline = seconds == 0 ? 0 : nanoTime.getAsLong() + TimeUnit.SECONDS.toNanos(seconds);
        broadcast(votePacket());
        if (atEnd != null)
            loop.schedule(
                    () -> {
                        if (voteGeneration == generation && this.phase != Phase.FINISHED)
                            atEnd.run();
                    },
                    seconds,
                    TimeUnit.SECONDS);
    }

    void resumePlay() {
        votePhase("idle", 0, null);
        for (var seat : asks.keySet()) {
            arm(seat);
            // Only unanswered windows are present in asks. Restore the owner's prompt and clock
            // if an input sent as the pause took effect consumed its previous client-side copy.
            if (seat.bot < 0 && !seat.disconnected) resendPendingAsk(seat);
        }
        frozenClocks.clear();
    }

    void rejectVote() {
        boolean resume = voteKind.equals("resume");
        votePhase(
                "rejected",
                5,
                () -> {
                    refusal = null;
                    if (resume)
                        votePhase(
                                "paused",
                                Math.max(
                                        0,
                                        TimeUnit.NANOSECONDS.toSeconds(
                                                pauseDeadline - nanoTime.getAsLong())),
                                this::resumePlay);
                    else votePhase("idle", 0, null);
                });
    }

    void vote(TablePlayer p, String type, JsonObject msg) {
        if (type.equals("gamestate/vote_start") || type.equals("gamestate/vote_resume")) {
            boolean resume = type.endsWith("_resume");
            String kind = resume ? "resume" : str(msg, "vote_type", "");
            if (resume
                    ? !votePhase.equals("paused")
                    : !votePhase.equals("idle") || !Set.of("pause", "end").contains(kind))
                throw new IllegalArgumentException("已有投票");
            var key = new Ballot(p.id, kind);
            long now = nanoTime.getAsLong();
            if (cooldown.getOrDefault(key, 0L) > now)
                throw new IllegalArgumentException("发起投票过于频繁");
            cooldown.put(key, now + TimeUnit.MINUTES.toNanos(5));
            voteKind = kind;
            approvals.clear();
            refusal = null;
            approvals.add(p.id);
            votePhase(resume ? "resume_voting" : "voting", 20, this::rejectVote);
        } else if (type.equals("gamestate/vote_response")) {
            if (!votePhase.endsWith("voting")) return;
            var response = str(msg, "vote", "");
            if (response.equals("refuse")) {
                refusal = p.id;
                rejectVote();
                return;
            }
            if (!response.equals("agree")) throw new IllegalArgumentException("无效投票");
            approvals.add(p.id);
            broadcast(votePacket());
        } else throw new IllegalArgumentException("无效投票");
        completeVoteIfUnanimous();
    }

    private boolean completeVoteIfUnanimous() {
        if (seats.stream().anyMatch(s -> s.bot < 0 && !s.disconnected && !approvals.contains(s.id)))
            return false;
        cooldown.keySet().removeIf(key -> key.kind.equals(voteKind));
        if (voteKind.equals("pause")) {
            long now = nanoTime.getAsLong();
            for (var e : deadlines.entrySet())
                frozenClocks.put(
                        e.getKey(), Math.max(1, TimeUnit.NANOSECONDS.toMillis(e.getValue() - now)));
            for (var f : alarms.values()) f.cancel(false);
            pauseDeadline = now + TimeUnit.SECONDS.toNanos(1000);
            votePhase("paused", 1000, this::resumePlay);
        } else if (voteKind.equals("resume")) votePhase("resume_countdown", 5, this::resumePlay);
        else votePhase("end_countdown", 5, this::end);
        return true;
    }
}
