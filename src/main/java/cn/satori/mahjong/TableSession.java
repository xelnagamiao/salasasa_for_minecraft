package cn.satori.mahjong;

import cn.salasasa.local.LocalRulesHost;
import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.SalasasaEnvironment;

import com.google.gson.*;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.phys.AABB;

import java.util.*;

/** Server-thread owner of four physical seats. Account credentials stay on each client. */
public final class TableSession implements AutoCloseable {
    private static final Set<TableSession> RUNNING = new HashSet<>();
    private static final Set<String> PRESETS =
            Set.of(
                    "beginner",
                    "intermediate",
                    "advanced",
                    "mcrpl",
                    "majsoul",
                    "tenhou",
                    "sichuan",
                    "sichuan_exchange");
    private final TableBlockEntity table;
    private final Set<UUID> ready = new HashSet<>();
    private record Bot(UUID id, int kind) {
        String name() {
            return switch (kind) {
                case 0 -> "摸切罗伯特";
                case 2 -> "牌效罗伯特";
                case 3 -> "高性能罗伯特";
                default -> throw new IllegalStateException("Unknown bot");
            };
        }
    }
    private static final List<Integer> BOT_KINDS = List.of(0, 2, 3);
    private final Map<Integer, Bot> bots = new HashMap<>();
    private final Map<UUID, Integer> matchSeats = new HashMap<>();
    private final List<UUID> originalMatchSeats = new ArrayList<>(4);
    private Map<Integer, UUID> last = Map.of();
    private long rosterRevision;
    private String preset = "beginner";
    private JsonObject options = new JsonObject();
    private UUID host;
    private final LinkedHashSet<UUID> arrival = new LinkedHashSet<>();
    private final MixedTableRoom mixed;
    final TableLobbyState lobby = new TableLobbyState();
    private LocalRulesHost engine;
    private int generation;
    private boolean launching;
    private final Map<UUID, LocalSpectatorGrant> watches = new HashMap<>();
    private final Map<UUID, Long> nearbyViewVersions = new HashMap<>();
    private JsonObject lastWorldView;
    private long worldViewVersion;
    private int sceneChairOffset;
    private static final long SECOND = 1_000_000_000L;

    private boolean canWatch(ServerPlayer p) {
        return engine != null
                && p != null
                && p.level() == table.getLevel()
                && !p.isPassenger()
                && !matchSeats.containsKey(p.getUUID())
                && p.distanceToSqr(table.getBlockPos().getCenter()) <= 64;
    }

    private void stopWatching(UUID observer) {
        LocalSpectatorGrant grant = watches.remove(observer);
        if (grant != null && engine != null && grant.verifiedUntil != 0) engine.unwatch(observer);
    }

    private void requestWatch(ServerPlayer p, int seat) {
        if (!canWatch(p)) return;
        var player = seated().get(seat);
        if (player == null) return;
        var previous = watches.get(p.getUUID());
        if (previous != null
                && previous.target.equals(player.getUUID())
                && System.nanoTime() - previous.issuedAt < SECOND) return;
        stopWatching(p.getUUID());
        var grant = new LocalSpectatorGrant(player.getUUID(), player.getGameProfile().getName());
        watches.put(p.getUUID(), grant);
        send(p, "localWatch", grant.challenge(), true);
    }

    private void maintainWatches() {
        if (watches.isEmpty() || !(table.getLevel() instanceof ServerLevel level)) return;
        long now = System.nanoTime();
        for (var id : List.copyOf(watches.keySet())) {
            var grant = watches.get(id);
            var p = level.getServer().getPlayerList().getPlayer(id);
            if (!canWatch(p)
                    || (grant.verifiedUntil != 0 && now >= grant.verifiedUntil)
                    || (grant.verifiedUntil == 0 && now - grant.issuedAt > 300 * SECOND)) {
                if (p != null) send(p, "localWatchEnd", new JsonPrimitive("本地观战已结束"), false);
                stopWatching(id);
            } else if (grant.verifiedUntil != 0
                    && grant.verifiedUntil - now < 40 * SECOND
                    && grant.nonce.isEmpty()) {
                grant.renew();
                send(p, "localWatch", grant.challenge(), false);
            }
        }
    }

    private void verifyWatch(ServerPlayer p, JsonObject data) {
        var id = p.getUUID();
        var grant = watches.get(id);
        if (grant == null || !canWatch(p) || grant.checking || grant.nonce.isEmpty()) return;
        var nonce = data.get("challenge").getAsString();
        var ticket = data.get("ticket").getAsString();
        if (!grant.nonce.equals(nonce) || !ticket.matches("[A-Za-z0-9_-]{43}")) return;
        var environment = environmentOf(data);
        if (environment == null || grant.issuer != null && !java.util.Objects.equals(grant.issuer, environment)) return;
        grant.checking = true;
        var server = ((ServerLevel) table.getLevel()).getServer();
        grant.verify(ticket, environment)
                .thenAccept(
                        ok ->
                                server.execute(
                                        () -> {
                                            if (watches.get(id) != grant
                                                    || !grant.nonce.equals(nonce)) return;
                                            if (!ok || !canWatch(p)) {
                                                send(
                                                        p,
                                                        "localWatchEnd",
                                                        new JsonPrimitive(
                                                                "Salasasa 未确认本次观战，请重新登录或检查平台验票服务"),
                                                        false);
                                                stopWatching(id);
                                                return;
                                            }
                                            boolean first = grant.verifiedUntil == 0;
                                            grant.issuer = environment;
                                            grant.verifiedUntil = System.nanoTime() + 90 * SECOND;
                                            grant.nonce = "";
                                            grant.checking = false;
                                            if (first) engine.watch(id, grant.target);
                                        }));
    }

    TableSession(TableBlockEntity table) {
        this.table = table;
        mixed = new MixedTableRoom(this, table);
    }

    Map<Integer, ServerPlayer> seated() {
        var found = new TreeMap<Integer, ServerPlayer>();
        if (table.getLevel() instanceof ServerLevel level) {
            for (var seat :
                    level.getEntitiesOfClass(
                            TableSeatEntity.class, new AABB(table.getBlockPos()).inflate(3))) {
                if (seat.center().equals(table.getBlockPos())
                        && seat.getFirstPassenger() instanceof ServerPlayer p)
                    found.put(seat.direction(), p);
            }
        }
        return found;
    }

    public Integer matchSeatOf(UUID id) {
        return engine != null ? matchSeats.get(id) : null;
    }

    public boolean hasBotAtChair(int chair) {
        return !mixed.published() && bots.containsKey(chair);
    }

    public boolean isOpenMatchSeat(int chair) {
        return engine != null && !bots.containsKey(chair) && !seated().containsKey(chair);
    }

    public boolean allowsSeat(ServerPlayer p, int seat) {
        if (!mixed.allows(p, seat)) return false;
        if (launching && !Objects.equals(matchSeats.get(p.getUUID()), seat)) return false;
        var occupant = seated().get(seat);
        var watch = occupant == null ? null : lobby.watch(occupant.getUUID());
        if (watch != null && occupant != p && !p.isPassenger()) {
            watchSeat(p, seat, watch.target(), watch.environment());
            return false;
        }
        if (engine != null && !Objects.equals(matchSeats.get(p.getUUID()), seat)) {
            if (!bots.containsKey(seat) && occupant == null) {
                if (matchSeats.containsKey(p.getUUID())) {
                    error(p, "请右键自己原来的座位");
                    return false;
                }
                UUID oldId = null;
                for (var entry : matchSeats.entrySet()) {
                    if (entry.getValue() == seat) {
                        oldId = entry.getKey();
                        break;
                    }
                }
                if (oldId != null) {
                    replaceMatchSeat(oldId, p.getUUID(), seat);
                    engine.humanTakeOver(oldId, p.getUUID(), p.getGameProfile().getName());
                    return true;
                }
            }
            requestWatch(p, seat);
            return false;
        }
        if (!mixed.published() && bots.containsKey(seat)) {
            error(p, "这个座位已有机器人");
            return false;
        }
        return true;
    }

    public void open(ServerPlayer p) {
        refresh();
        send(p, "seat", state(p), true);
        if (engine != null && matchSeats.containsKey(p.getUUID())) engine.resume(p.getUUID());
    }

    void send(ServerPlayer p, String type, JsonElement body, boolean open) {
        var j = new JsonObject();
        j.addProperty("salasasa", type);
        j.add("body", body);
        if (type.equals("localWatch") || type.equals("localView") || type.equals("localWatchEnd")) {
            // A national-standard wind change can physically move the watched player.
            // Include the authoritative current chair with their snapshot and later actions.
            var grant = watches.get(p.getUUID());
            if (grant != null) j.addProperty("watchGrant", grant.id);
            Integer chair = grant == null ? null : matchSeats.get(grant.target);
            if (chair != null) j.addProperty("chair", chair);
        }
        SatoriMahjong.hostedState(
                p,
                new HostedPackets.State(
                        p.level().dimension(), table.getBlockPos(), false, open, j.toString()));
    }

    private JsonObject state(ServerPlayer player) {
        var j = new JsonObject();
        var seats = new JsonArray();
        var live = seated();
        for (int i = 0; i < 4; i++) {
            var p = live.get(i);
            var s = new JsonObject();
            if (p != null) {
                s.addProperty("name", p.getGameProfile().getName());
                s.addProperty("ready", ready.contains(p.getUUID()));
                if (p == player) j.addProperty("myChair", i);
            } else if (!mixed.published() && bots.containsKey(i)) {
                var bot = bots.get(i);
                s.addProperty("uuid", bot.id().toString());
                s.addProperty("name", bot.name());
                s.addProperty("ready", true);
                s.addProperty("isHost", false);
                s.addProperty("bot", true);
                s.addProperty("botKind", bot.kind());
            }
            seats.add(s);
        }
        j.add("seats", seats);
        j.addProperty("roster_revision", rosterRevision);
        j.addProperty("preset", preset);
        var visibleOptions = options.deepCopy();
        visibleOptions.remove("password");
        j.add("options", visibleOptions);
        j.addProperty("host", player.getUUID().equals(host));
        j.addProperty("ready", ready.contains(player.getUUID()));
        j.addProperty("canStart", player.getUUID().equals(host) && canStart(live));
        var kinds = new JsonArray();
        BOT_KINDS.forEach(kinds::add);
        j.add("botKinds", kinds);
        j.addProperty("personalLobby", lobby.browsing(player.getUUID()));
        j.addProperty("remote", lobby.browsing(player.getUUID()) || mixed.member(player.getUUID()));
        j.addProperty("playing", engine != null || launching);
        mixed.decorate(j, seats, player, live);
        return j;
    }

    boolean isCompetitiveLocal() {
        return !options.has("local_mode") || !"casual".equals(options.get("local_mode").getAsString());
    }

    boolean onlineLocked() {
        return lobby.anyBrowsing()
                || mixed.published()
                || mixed.publishing()
                || (localPlaying() && isCompetitiveLocal());
    }

    void broadcast() {
        updateLabel();
        syncBots();
        table.setOnlineProtected(onlineLocked());
        for (var p : seated().values()) send(p, "seat", state(p), false);
    }

    private void syncBots() {
        int packed = 0;
        if (!mixed.published()) {
            for (var entry : bots.entrySet()) {
                int chair = entry.getKey();
                if (chair < 0 || chair > 3) continue;
                int tier = switch (entry.getValue().kind()) {
                    case 3 -> 3;
                    case 2 -> 2;
                    default -> 1;
                };
                packed |= (tier << (chair * 4));
            }
        }
        table.setBotSeats(packed);
    }

    UUID host() {
        return host;
    }

    boolean localPlaying() {
        return engine != null || launching;
    }

    void publicRoomOpened() {
        lobby.openRoom();
        bots.clear();
        options.remove("password");
        if (!table.gameId().isEmpty()) marker("");
    }

    void transferLocal(ServerPlayer actor, JsonObject request) {
        refresh();
        if (localPlaying() || mixed.published() || mixed.publishing()) {
            error(actor, "当前牌桌不能转让本地房主");
            return;
        }
        if (!request.has("uuid") || !request.has("roster_revision")) {
            error(actor, "请从当前座位列表选择接任的真人玩家");
            return;
        }
        UUID target;
        long expected;
        try {
            target = UUID.fromString(request.get("uuid").getAsString());
            expected = request.get("roster_revision").getAsBigDecimal().longValueExact();
        } catch (IllegalArgumentException | ArithmeticException | UnsupportedOperationException invalid) {
            error(actor, "座位信息无效，请重新选择");
            return;
        }
        if (!lobby.canTransferHost(actor.getUUID(), host, target, last.values(), expected, rosterRevision)) {
            error(actor, "座位或房主已变化，请从同桌的其他真人玩家中重新选择");
            return;
        }
        host = target;
        rosterRevision++;
        ready.clear();
        broadcast();
    }

    private void moveWaiting(ServerPlayer actor, JsonObject request) {
        if (!lobby.created() || engine != null
                || launching
                || mixed.publishing()
                || mixed.published()) {
            error(actor, "当前牌桌已锁定座位");
            return;
        }
        refresh();
        if (!request.has("roster_revision")
                || request.get("roster_revision").getAsLong() != rosterRevision) {
            error(actor, "座位已变化，请重新选择");
            return;
        }
        int source = request.get("source").getAsInt(), target = request.get("target").getAsInt();
        var live = seated();
        var occupant = live.get(source);
        var other = live.get(target);
        var sourceBot = bots.get(source);
        var targetBot = bots.get(target);
        if (target < 0
                || target >= 4
                || source == target
                || occupant == null && sourceBot == null
                || !actor.getUUID().equals(host) && (occupant != actor || other != null || targetBot != null)) {
            error(actor, "只能移到空位，交换在座玩家需要房主操作");
            return;
        }
        bots.remove(source);
        bots.remove(target);
        if (sourceBot != null) bots.put(target, sourceBot);
        if (targetBot != null) bots.put(source, targetBot);
        if (occupant != null) move(occupant, target);
        if (other != null) move(other, source);
        if (occupant == null && other == null) {
            rosterRevision++;
            ready.clear();
            broadcast();
        } else refresh();
    }

    Integer botKind(int chair) {
        var bot = bots.get(chair);
        return bot == null ? null : bot.kind();
    }

    private boolean canStart(Map<Integer, ServerPlayer> live) {
        return lobby.created() && engine == null && !launching && !mixed.published() && !mixed.publishing()
                && host != null && live.size() + bots.size() == 4
                && live.values().stream().allMatch(p -> p.getUUID().equals(host) || ready.contains(p.getUUID()));
    }

    private boolean currentRoster(ServerPlayer actor, JsonObject request) {
        if (request.has("roster_revision") && request.get("roster_revision").getAsLong() == rosterRevision)
            return true;
        error(actor, "座位已变化，请重新选择");
        return false;
    }

    private void editBot(ServerPlayer actor, JsonObject request, boolean add) {
        if (!lobby.created() || !actor.getUUID().equals(host) || engine != null || mixed.published()
                || mixed.publishing() || !currentRoster(actor, request)) return;
        int chair = request.get("chair").getAsInt();
        if (chair < 0 || chair > 3 || seated().containsKey(chair) || bots.containsKey(chair) == add) return;
        if (add) {
            int kind = request.get("botKind").getAsInt();
            if (!BOT_KINDS.contains(kind)) return;
            bots.put(chair, new Bot(UUID.randomUUID(), kind));
        } else bots.remove(chair);
        ready.clear();
        rosterRevision++;
    }

    void watchSeat(ServerPlayer p, int chair, String target, SalasasaEnvironment issuer) {
        var j = new JsonObject();
        j.addProperty("salasasa", "watch");
        j.addProperty("body", target);
        j.addProperty("chair", chair);
        j.addProperty("environment", issuer.id());
        SatoriMahjong.hostedState(
                p,
                new HostedPackets.State(
                        p.level().dimension(), table.getBlockPos(), false, true, j.toString()));
    }

    void move(ServerPlayer p, int chair) {
        if (p.getVehicle() instanceof TableSeatEntity mount
                && mount.center().equals(table.getBlockPos())
                && mount.direction() != chair) {
            mount.configure(table.getBlockPos(), chair);
            p.setYRot(180 + chair * 90);
            p.setYBodyRot(p.getYRot());
            p.setYHeadRot(p.getYRot());
        }
    }

    void error(ServerPlayer player, String message) {
        send(player, "error", new JsonPrimitive(message), false);
        player.displayClientMessage(cn.salasasa.platform.PlatformText.notice(message), true);
    }

    private void updateLabel() {
        int humans = seated().size();
        if (!lobby.created()) {
            table.label(humans > 0 ? "等待入座 " + humans + "/4" : "");
            return;
        }
        int total = Math.min(4, humans + (mixed.published() ? 0 : bots.size()));
        boolean playing = engine != null || mixed.playing();
        String label = TableRoomLabel.describeCompact(preset, options, mixed.published(), playing, total);
        table.label(label);
    }

    public void refresh() {
        maintainWatches();
        syncNearbyWorldView();
        mixed.tick();
        var live = seated();
        var ids = new TreeMap<Integer, UUID>();
        live.forEach((seat, p) -> ids.put(seat, p.getUUID()));
        if (last.equals(ids) && (ids.isEmpty() || (host != null && ids.containsValue(host)))) {
            // A world save can retain a visual marker, but active sessions never survive a server
            // restart.
            if (!lobby.hasWatch()
                    && engine == null
                    && !launching
                    && !mixed.published()
                    && !table.gameId().isEmpty()) marker("");
            return;
        }
        if (launching && !ids.values().containsAll(last.values())) close();
        if (engine != null)
            for (UUID id : last.values()) if (!ids.containsValue(id)) engine.disconnect(id);
        for (UUID old : last.values()) if (!ids.containsValue(old)) {
            lobby.leave(old);
            mixed.departed(old);
        }
        arrival.retainAll(ids.values());
        arrival.addAll(ids.values());
        last = ids;
        rosterRevision++;
        ready.clear();
        if (!ids.containsValue(host)) host = arrival.stream().findFirst().orElse(null);
        if (ids.isEmpty()
                && engine == null
                && !launching
                && !mixed.published()
                && !mixed.publishing()) {
            lobby.clear();
            mixed.clear();
            bots.clear();
            options = new JsonObject();
            preset = "beginner";
        }
        if (!lobby.hasWatch() && table.gameId().equals("salasasa:watch")) {
            marker("");
        }
        broadcast();
    }

    private void marker(String text) {
        table.link(text);
    }

    private static SalasasaEnvironment environmentOf(JsonObject data) {
        // Earlier clients only support the official environment.
        if (!data.has("environment")) return SalasasaEnvironment.OFFICIAL;
        return SalasasaEnvironment.fromId(data.get("environment").getAsString()).orElse(null);
    }

    public static void request(ServerPlayer p, HostedPackets.Request packet) {
        if (packet.control()
                || !p.level().dimension().equals(packet.dimension())
                || p.distanceToSqr(packet.pos().getCenter()) > 64
                || !(p.level().getBlockEntity(packet.pos()) instanceof TableBlockEntity table))
            return;
        try {
            var request = JsonParser.parseString(packet.json()).getAsJsonObject();
            switch (request.get("kind").getAsString()) {
                case "localWatchTicket" -> table.session.verifyWatch(p, request);
                case "localUnwatch" -> table.session.stopWatching(p.getUUID());
                default -> {
                    if (p.getVehicle() instanceof TableSeatEntity seat
                            && seat.center().equals(packet.pos())) table.session.handle(p, request);
                }
            }
        } catch (Exception e) {
            p.displayClientMessage(
                    Component.literal("牌桌操作失败：" + e.getClass().getSimpleName()), true);
        }
    }

    private void handle(ServerPlayer p, JsonObject j) throws Exception {
        var id = p.getUUID();
        var live = seated();
        if (launching) return;
        switch (j.get("kind").getAsString()) {
            case "seatLogin" -> {
                if (!localPlaying() && !mixed.publishing()) mixed.login(p);
                return;
            }
            case "seatProof" -> {
                if (!localPlaying() && !mixed.publishing()) mixed.authenticate(p, j);
                return;
            }
            case "clearSeatAccount" -> {
                if (engine == null && !mixed.published() && !mixed.publishing()) {
                    mixed.clearAccount(id);
                    ready.remove(id);
                    broadcast();
                }
                return;
            }
            case "transferSeatHost" -> {
                mixed.transfer(p, j);
                return;
            }
            case "moveWaitingSeat" -> {
                moveWaiting(p, j);
                return;
            }
            case "publishRoom" -> {
                if (lobby.created() && engine == null && id.equals(host)) {
                    mixed.publish(p, LobbyRules.tableConfig(preset, options));
                }
                return;
            }
            case "createLobbyRoom" -> {
                if (!lobby.browsing(id)
                        || !id.equals(host)
                        || live.size() != 1
                        || engine != null
                        || mixed.published()
                        || mixed.publishing()) return;
                String selected = j.get("preset").getAsString();
                if (!PRESETS.contains(selected)) return;
                preset = selected;
                options = LobbyRules.tableConfig(preset, j.getAsJsonObject("options"));
                mixed.publish(p, options);
                return;
            }
            case "createLocalRoom" -> {
                if (!id.equals(host)) {
                    error(p, "房主已变化，只有当前房主能创建房间");
                    return;
                }
                if (!lobby.created() && lobby.hasWatch()) {
                    error(p,"同桌有玩家正在进行平台对局，请在本局结束后建房");
                    return;
                }
                if (lobby.created() || engine != null || mixed.publishing() || mixed.published()) {
                    error(p, "该牌桌已有房间");
                    return;
                }
                if (!j.has("preset") || !j.has("options") || !j.get("options").isJsonObject()) {
                    error(p, "请先选择规则并确认房间设置");
                    return;
                }
                String selected = j.get("preset").getAsString();
                if (!PRESETS.contains(selected)) {
                    error(p, "请选择支持的规则预设");
                    return;
                }
                JsonObject selectedOptions;
                try {
                    selectedOptions = LocalRoomSettings.read(selected, j.getAsJsonObject("options"));
                } catch (IllegalArgumentException invalid) {
                    error(p, invalid.getMessage());
                    return;
                }
                if (!lobby.createLocal(id, host)) return;
                preset = selected;
                options = selectedOptions;
                rosterRevision++;
                ready.clear();
                broadcast();
                send(p, "localRoomConfigured", JsonNull.INSTANCE, false);
                return;
            }
            case "addLocalBot" -> editBot(p, j, true);
            case "removeLocalBot" -> editBot(p, j, false);
            case "setLocalBotSpeed" -> {
                if (!lobby.created() || !id.equals(host) || localPlaying() || mixed.published() || mixed.publishing()) {
                    error(p, "只有本地候场房间的房主能调整机器人速度");
                    return;
                }
                if (!currentRoster(p, j)) return;
                if (!j.has("bot_speed") || !j.get("bot_speed").isJsonPrimitive()
                        || !j.getAsJsonPrimitive("bot_speed").isString()) {
                    error(p, "机器人速度无效");
                    return;
                }
                try {
                    options.addProperty("bot_speed", LocalRoomSettings.botSpeed(j.get("bot_speed").getAsString()));
                } catch (IllegalArgumentException invalid) {
                    error(p, invalid.getMessage());
                    return;
                }
                broadcast();
                return;
            }
            case "startLocalRoom" -> {
                if (id.equals(host) && currentRoster(p, j) && canStart(live)) start(live);
            }
            case "configure" -> {
                if (!id.equals(host)
                        || engine != null
                        || !lobby.created()
                        || mixed.published()
                        || mixed.publishing()) {
                    error(p, "只能由当前房主修改本地候场房间设置");
                    return;
                }
                String selected = j.get("preset").getAsString();
                if (!PRESETS.contains(selected)) {
                    error(p, "请选择支持的规则预设");
                    return;
                }
                try {
                    options = LocalRoomSettings.read(selected, j.has("options") ? j.getAsJsonObject("options") : new JsonObject());
                } catch (IllegalArgumentException invalid) {
                    error(p, invalid.getMessage());
                    return;
                }
                preset = selected;
                rosterRevision++;
                ready.clear();
                broadcast();
                send(p, "localRoomConfigured", JsonNull.INSTANCE, false);
                return;
            }
            case "online" -> {
                if (engine != null || mixed.published() || mixed.publishing() || !lobby.connect(id)) return;
                send(p,"seat",state(p),false);
                return;
            }
            case "offline" -> {
                if (!lobby.browsing(id)) return;
                lobby.leave(id);
                if (!lobby.hasWatch() && table.gameId().equals("salasasa:watch")) marker("");
                send(p,"seat",state(p),false);
                return;
            }
            case "watchClear" -> {
                if (!lobby.browsing(id)) return;
                lobby.clearWatch(id);
                if (!lobby.hasWatch()) marker("");
                return;
            }
            case "watchTarget" -> {
                if (!lobby.browsing(id)) return;
                String target = j.get("id").getAsString();
                if (!target.matches("[1-9][0-9]{0,9}/[A-Za-z0-9_-]{1,96}")
                        || Long.parseLong(target.substring(0, target.indexOf('/')))
                                > Integer.MAX_VALUE) return;
                var environment = environmentOf(j);
                if (environment == null) return;
                lobby.watch(id,target,environment);
                marker("salasasa:watch");
                return;
            }
            case "ready" -> {
                if (!lobby.created() || engine != null || mixed.published() || mixed.publishing())
                    return;
                if (j.has("roster_revision")
                        && j.get("roster_revision").getAsLong() != rosterRevision) {
                    error(p, "座位已变化，请重新准备");
                    return;
                }
                if (id.equals(host)) {
                    // Older clients used the ready button to ask the host to start.
                    if (canStart(live)) start(live);
                } else if (!ready.add(id)) ready.remove(id);
            }
            case "action" -> {
                if (engine != null && matchSeats.containsKey(id))
                    engine.action(id, j.getAsJsonObject("packet"));
                return;
            }
            case "shareOwnSeat" -> {
                if (engine != null && matchSeats.containsKey(id))
                    engine.shareOwnSeat(id, j.has("enabled") && j.get("enabled").getAsBoolean());
                return;
            }
            case "kickLocalBot" -> {
                Integer chair = requestedMatchChair(j);
                if (engine != null && chair != null) kickBotAtChair(p, chair);
                return;
            }
            case "addLocalMatchBot" -> {
                Integer chair = requestedMatchChair(j);
                int kind = j.has("botKind") ? j.get("botKind").getAsInt() : -1;
                if (engine != null && chair != null && BOT_KINDS.contains(kind)) addBotAtChair(chair, kind);
                return;
            }
            default -> {
                return;
            }
        }
        broadcast();
    }

    private void start(Map<Integer, ServerPlayer> live) throws Exception {
        if (!canStart(live)) return;
        var names = new LinkedHashMap<UUID, String>();
        var botKinds = new HashMap<UUID, Integer>();
        for (int chair = 3; chair >= 0; chair--) {
            var p = live.get(chair);
            if (p != null) {
                names.put(p.getUUID(), p.getGameProfile().getName());
                matchSeats.put(p.getUUID(), chair);
            } else {
                var bot = bots.get(chair);
                names.put(bot.id(), bot.name());
                matchSeats.put(bot.id(), chair);
                botKinds.put(bot.id(), bot.kind());
            }
        }
        var server = ((ServerLevel) table.getLevel()).getServer();
        var epoch = ++generation;
        launching = true;
        broadcast();
        retainChunk();
        String selected = preset;
        JsonObject config = LobbyRules.tableConfig(preset, options);
        config.add("game_round", config.remove("gameround"));
        config.remove("stepTimerValue");
        config.remove("roundTimerValue");
        config.addProperty("step_timer", 0);
        config.addProperty("round_timer", 0);
        Thread.ofVirtual()
                .name("Salasasa table startup")
                .start(
                        () -> {
                            LocalRulesHost prepared = null;
                            try {
                                prepared =
                                        LocalRulesHost.open(
                                                e ->
                                                        server.execute(
                                                                () -> {
                                                                    if (generation == epoch)
                                                                        event(server, e);
                                                                }));
                                var worker = prepared;
                                if (!server.isRunning()) {
                                    worker.close();
                                    return;
                                }
                                server.execute(
                                        () -> {
                                            if (epoch != generation) {
                                                worker.close();
                                                return;
                                            }
                                            launching = false;
                                            engine = worker;
                                            try {
                                                worker.start(selected, names, botKinds, config);
                                            } catch (RuntimeException error) {
                                                startupFailed(error);
                                            }
                                        });
                            } catch (Exception e) {
                                if (prepared != null) prepared.close();
                                if (server.isRunning())
                                    server.execute(
                                            () -> {
                                                if (generation == epoch) startupFailed(e);
                                            });
                            }
                        });
    }

    private void startupFailed(Exception error) {
        var reason = new JsonObject();
        reason.addProperty("event", "failed");
        reason.addProperty("message", "本地规则服务启动失败：" + error.getMessage());
        for (var p : seated().values()) send(p, "notice", reason, false);
        close();
        refresh();
    }

    void retainChunk() {
        if (!(table.getLevel() instanceof ServerLevel level)) return;
        var chunk = new net.minecraft.world.level.ChunkPos(table.getBlockPos());
        if (RUNNING.stream().noneMatch(other -> other.sameChunk(level, chunk)))
            level.getChunkSource().addRegionTicket(SatoriMahjong.LOCAL_MATCH_TICKET, chunk, 2, chunk);
        RUNNING.add(this);
    }

    private boolean sameChunk(ServerLevel level, net.minecraft.world.level.ChunkPos chunk) {
        return table.getLevel() == level
                && chunk.equals(new net.minecraft.world.level.ChunkPos(table.getBlockPos()));
    }

    void releaseChunk() {
        if (!RUNNING.remove(this) || !(table.getLevel() instanceof ServerLevel level)) return;
        var chunk = new net.minecraft.world.level.ChunkPos(table.getBlockPos());
        if (RUNNING.stream().noneMatch(other -> other.sameChunk(level, chunk)))
            level.getChunkSource()
                    .removeRegionTicket(SatoriMahjong.LOCAL_MATCH_TICKET, chunk, 2, chunk);
    }

    /**
     * Keep MC chair + relative wind index constant for every view. Ordinary wind rotations need no
     * movement; on GB seat swaps, preserve as many of the occupied chairs as possible.
     */
    private void alignPhysicalSeats(JsonArray order) {
        if (order.size() != 4 || matchSeats.size() != 4) return;
        var players = order.asList().stream().map(x -> UUID.fromString(x.getAsString())).toList();
        if (!new HashSet<>(players).equals(matchSeats.keySet())) return;
        if (originalMatchSeats.isEmpty()) originalMatchSeats.addAll(players);
        int[] votes = new int[4];
        for (int index = 0; index < 4; index++)
            votes[(matchSeats.get(players.get(index)) + index) % 4]++;
        int offset = 0;
        for (int i = 1; i < 4; i++) if (votes[i] > votes[offset]) offset = i;
        sceneChairOffset = offset;
        var live = seated();
        var nextBots = new HashMap<Integer, Bot>();
        for (int index = 0; index < 4; index++) {
            var id = players.get(index);
            int chair = Math.floorMod(offset - index, 4);
            int old = matchSeats.put(id, chair);
            if (bots.containsKey(old)) nextBots.put(chair, bots.get(old));
            if (old == chair) continue;
            var player = live.get(old);
            if (player != null
                    && player.getUUID().equals(id)
                    && player.getVehicle() instanceof TableSeatEntity mount) {
                mount.configure(table.getBlockPos(), chair);
                player.setYRot(180 + chair * 90);
                player.setYHeadRot(player.getYRot());
                player.setYBodyRot(player.getYRot());
            }
        }
        bots.clear();
        bots.putAll(nextBots);
        syncBots();
    }

    private void syncNearbyWorldView() {
        if (lastWorldView == null || engine == null || !(table.getLevel() instanceof ServerLevel level)) return;
        var seatedPlayers = new HashSet<>(seated().values());
        var center = table.getBlockPos().getCenter();
        for (ServerPlayer player : level.players()) {
            if (seatedPlayers.contains(player)) {
                nearbyViewVersions.remove(player.getUUID());
                continue;
            }
            if (player.distanceToSqr(center) > 64.0 * 64.0) {
                if (nearbyViewVersions.remove(player.getUUID()) != null) {
                    send(player, "worldViewClear", JsonNull.INSTANCE, false);
                }
                continue;
            }
            Long seen = nearbyViewVersions.get(player.getUUID());
            if (seen == null || seen != worldViewVersion) {
                nearbyViewVersions.put(player.getUUID(), worldViewVersion);
                send(player, "worldView", lastWorldView, false);
            }
        }
    }

    private void clearNearbyWorldView() {
        lastWorldView = null;
        if (nearbyViewVersions.isEmpty() || !(table.getLevel() instanceof ServerLevel level)) {
            nearbyViewVersions.clear();
            return;
        }
        for (UUID id : List.copyOf(nearbyViewVersions.keySet())) {
            var player = level.getServer().getPlayerList().getPlayer(id);
            if (player != null) send(player, "worldViewClear", JsonNull.INSTANCE, false);
        }
        nearbyViewVersions.clear();
    }

    private void event(MinecraftServer server, JsonObject e) {
        switch (e.get("event").getAsString()) {
            case "seating" -> alignPhysicalSeats(e.getAsJsonArray("players"));
            case "started" -> marker("salasasa:local");
            case "worldView" -> {
                lastWorldView = e.getAsJsonObject("packet");
                lastWorldView.addProperty("chair_offset", sceneChairOffset);
                worldViewVersion++;
                syncNearbyWorldView();
            }
            case "worldHover" -> {
                var packet = e.getAsJsonObject("packet");
                for (UUID observer : nearbyViewVersions.keySet()) {
                    var player = server.getPlayerList().getPlayer(observer);
                    if (player != null) send(player, "worldHover", packet, false);
                }
            }
            case "relay" -> {
                UUID id = UUID.fromString(e.get("player").getAsString());
                var player = server.getPlayerList().getPlayer(id);
                if (player != null && matchSeats.containsKey(id) && seated().containsValue(player))
                    send(player, "ownView", e.get("packet"), false);
            }
            case "packet" -> {
                UUID id = UUID.fromString(e.get("player").getAsString());
                var p = server.getPlayerList().getPlayer(id);
                if (p != null && seated().containsValue(p)) send(p, "game", e.get("packet"), false);
                else {
                    var grant = watches.get(id);
                    if (grant != null && canWatch(p) && grant.verifiedUntil > System.nanoTime())
                        send(p, "localView", e.get("packet"), false);
                }
            }
            case "ended", "failed" -> {
                for (var p : seated().values()) send(p, "notice", e, false);
                for (var id : watches.keySet()) {
                    var viewer = server.getPlayerList().getPlayer(id);
                    if (viewer != null)
                        send(viewer, "localWatchEnd", new JsonPrimitive("本桌对局已结束"), false);
                }
                close();
                refresh();
            }
            case "rejected" -> {
                if (e.has("player")) {
                    var p =
                            server.getPlayerList()
                                    .getPlayer(UUID.fromString(e.get("player").getAsString()));
                    if (p != null) send(p, "notice", e, false);
                }
            }
        }
    }

    /** Outside-table right-click on a bot chair only removes its occupant. */
    public static boolean tryToggleChairBot(TableBlockEntity table, ServerPlayer player, int chair) {
        if (table == null || player == null || player.isPassenger()) return false;
        var session = table.session;
        if (session == null || session.mixed.published() || session.mixed.publishing()) return false;
        if (!session.lobby.created() && session.engine == null) return false;
        if (session.bots.containsKey(chair)) {
            session.kickBotAtChair(player, chair);
            return true;
        }
        return false;
    }

    private void kickBotAtChair(ServerPlayer actor, int chair) {
        var removed = bots.remove(chair);
        if (removed == null) return;
        rosterRevision++;
        if (engine != null) engine.kickBot(removed.id());
        syncBots();
        broadcast();
        if (actor != null) {
            actor.displayClientMessage(
                    Component.literal("已移除机器人 " + removed.name() + "，右键空座即可落座接管"), true);
        }
    }

    private Integer requestedMatchChair(JsonObject request) {
        int index = request.has("seat_original_index") ? request.get("seat_original_index").getAsInt() : -1;
        return index >= 0 && index < originalMatchSeats.size() ? matchSeats.get(originalMatchSeats.get(index)) : null;
    }

    private void replaceMatchSeat(UUID oldId, UUID newId, int chair) {
        matchSeats.remove(oldId);
        matchSeats.put(newId, chair);
        int index = originalMatchSeats.indexOf(oldId);
        if (index >= 0) originalMatchSeats.set(index, newId);
    }

    private void addBotAtChair(int chair, int kind) {
        if (!isOpenMatchSeat(chair)) return;
        UUID oldId = matchSeats.entrySet().stream().filter(e -> e.getValue() == chair)
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (oldId == null) return;
        var added = new Bot(UUID.randomUUID(), kind);
        replaceMatchSeat(oldId, added.id(), chair);
        bots.put(chair, added);
        rosterRevision++;
        engine.addBotAtSeat(oldId, added.id(), added.name(), added.kind());
        syncBots();
        broadcast();
    }

    public static void stop(MinecraftServer server) {
        for (var t : List.copyOf(RUNNING))
            if (t.table.getLevel() instanceof ServerLevel l && l.getServer() == server) t.close();
    }

    @Override
    public void close() {
        generation++;
        launching = false;
        var old = engine;
        engine = null;
        releaseChunk();
        clearNearbyWorldView();
        watches.clear();
        lobby.clear();
        mixed.clear();
        table.label("");
        table.setBotSeats(0);
        table.setOnlineProtected(false);
        ready.clear();
        bots.clear();
        matchSeats.clear();
        originalMatchSeats.clear();
        sceneChairOffset = 0;
        last = Map.of();
        arrival.clear();
        host = null;
        if (!table.gameId().isEmpty()) marker("");
        if (old != null) old.close();
    }
}
