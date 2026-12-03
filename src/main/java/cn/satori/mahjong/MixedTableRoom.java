package cn.satori.mahjong;

import cn.salasasa.platform.SalasasaEnvironment;
import cn.satori.mahjong.protocol.TableOrientation;

import com.google.gson.*;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.net.URI;
import java.net.http.*;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;

/**
 * Server-side account bindings. Platform account grants never enter a block update or saved world.
 */
final class MixedTableRoom {
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    private record Account(int uid, String name, String lease, SalasasaEnvironment environment) {}

    record Binding(String nonce, long expires) {
        static Binding consume(Map<UUID, Binding> pending, UUID player, String reply, long now) {
            Binding current = pending.get(player);
            if (current == null) return null;
            if (current.expires <= now) {
                pending.remove(player, current);
                return null;
            }
            if (!current.nonce.equals(reply)) return null;
            return pending.remove(player, current) ? current : null;
        }
    }

    private final TableSession session;
    private final TableBlockEntity table;
    private final String tableId = UUID.randomUUID().toString().replace("-", "");
    private final String key;
    private final Map<UUID, Account> accounts = new LinkedHashMap<>();
    private final Map<UUID, Binding> challenges = new HashMap<>();
    private final Map<UUID, Binding> verifying = new HashMap<>();
    private final Map<UUID, Integer> participants = new HashMap<>();
    private final Set<UUID> joining = new HashSet<>();
    private final Set<UUID> leaving = new HashSet<>();
    private JsonObject snapshot = new JsonObject();
    private SalasasaEnvironment environment;
    private boolean busy, polling;
    private long nextPoll, nextCheck;
    private int generation;

    MixedTableRoom(TableSession session, TableBlockEntity table) {
        this.session = session;
        this.table = table;
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    boolean published() {
        return snapshot.has("room_id");
    }

    boolean playing() {
        return published() && snapshot.get("playing").getAsBoolean();
    }

    boolean publishing() {
        return busy;
    }

    boolean reserved(UUID player) {
        return participants.containsKey(player);
    }

    boolean member(UUID id) {
        Account account = accounts.get(id);
        if (!published() || account == null) return false;
        if (playing()) {
            if (!Objects.equals(participants.get(id), account.uid)) return false;
            JsonArray winds = snapshot.getAsJsonArray("winds");
            // Disconnect removes a user from the waiting roster. The running game keeps its four players.
            if (winds != null && winds.size() == 4) return winds.contains(new JsonPrimitive(account.uid));
        }
        return index(account.uid) >= 0;
    }

    private static int logical(int chair) {
        return TableOrientation.cloudSeat(chair);
    }

    private int index(int uid) {
        JsonArray seats = snapshot.getAsJsonArray("seats");
        if (seats != null)
            for (int i = 0; i < seats.size(); i++)
                if (seats.get(i).isJsonObject()
                        && seats.get(i).getAsJsonObject().get("uid").getAsInt() == uid) return i;
        return -1;
    }

    private int userAt(int chair) {
        if (!published()) return -1;
        JsonArray winds = snapshot.getAsJsonArray("winds");
        if (playing() && winds != null && winds.size() == 4)
            return winds.get(logical(chair)).getAsInt();
        JsonElement s = snapshot.getAsJsonArray("seats").get(logical(chair));
        return s.isJsonObject() ? s.getAsJsonObject().get("uid").getAsInt() : -1;
    }

    boolean allows(ServerPlayer p, int chair) {
        if (busy) return false;
        if (!published()) return true;
        int occupant = userAt(chair);
        if (occupant < 0 && !playing()) return true;
        if (Objects.equals(participants.get(p.getUUID()), occupant)) return true;
        if (playing()
                && occupant > 10
                && participants.containsValue(occupant)
                && snapshot.has("game"))
            session.watchSeat(
                    p, chair, occupant + "/" + snapshot.get("game").getAsString(), environment);
        else session.error(p, "这个座位已由平台玩家占用");
        return false;
    }

    void decorate(
            JsonObject state,
            JsonArray seats,
            ServerPlayer viewer,
            Map<Integer, ServerPlayer> live) {
        state.addProperty("created", session.lobby.created());
        state.addProperty("publicRoom", published());
        state.addProperty("publishing", busy);
        state.addProperty("platformPlaying", playing());
        state.addProperty("bound", accounts.containsKey(viewer.getUUID()));
        if (environment != null) state.addProperty("tableEnvironment", environment.id());
        if (published()) {
            if (snapshot.has("bot_speed"))
                state.getAsJsonObject("options").add("bot_speed", snapshot.get("bot_speed"));
            state.addProperty("roomId", snapshot.get("room_id").getAsString());
            state.addProperty("instanceId", snapshot.get("instance_id").getAsString());
            state.addProperty(
                    "roster_revision",
                    snapshot.has("roster_revision")
                            ? snapshot.get("roster_revision").getAsLong()
                            : 0);
            Account a = accounts.get(viewer.getUUID());
            state.addProperty("host", a != null && a.uid == snapshot.get("owner").getAsInt());
        }
        for (int i = 0; i < 4; i++) {
            JsonObject s = seats.get(i).getAsJsonObject();
            ServerPlayer p = live.get(i);
            Account a = p == null ? null : accounts.get(p.getUUID());
            if (p != null) {
                s.addProperty("uuid", p.getUUID().toString());
                s.addProperty("isHost", p.getUUID().equals(session.host()));
            }
            if (a != null) {
                s.addProperty("platformId", a.uid);
                s.addProperty("profileName", a.name);
                s.addProperty("profileEnvironment", a.environment.id());
            }
            int uid = userAt(i);
            int pos = playing() ? index(uid) : logical(i);
            if (uid >= 0 && pos >= 0 && (p == null || a != null && a.uid == uid)) {
                JsonObject profile = snapshot.getAsJsonArray("seats").get(pos).getAsJsonObject();
                String name = profile.get("name").getAsString();
                if (uid <= 10) {
                    s.addProperty("bot", true);
                    s.addProperty("botKind", uid);
                } else {
                    s.addProperty("platformId", uid);
                    s.addProperty("profileEnvironment", environment.id());
                    s.addProperty("profileName", name);
                }
                if (p == null) s.addProperty("name", name);
                s.addProperty("ready", uid <= 10 || profile.get("ready").getAsBoolean());
                s.addProperty("isHost", uid == snapshot.get("owner").getAsInt());
            }
        }
    }

    void login(ServerPlayer p) {
        UUID id = p.getUUID();
        verifying.remove(id);
        Binding proof =
                new Binding(
                        UUID.randomUUID().toString().replace("-", ""),
                        System.nanoTime() + 60_000_000_000L);
        challenges.put(id, proof);
        JsonObject j = new JsonObject();
        j.addProperty("table", tableId);
        j.addProperty("challenge", proof.nonce);
        if (environment != null) j.addProperty("environment", environment.id());
        session.send(p, "bindSeat", j, true);
    }

    void authenticate(ServerPlayer p, JsonObject data) {
        UUID id = p.getUUID();
        Binding b = Binding.consume(challenges, id, text(data, "challenge"), System.nanoTime());
        if (b == null) {
            session.error(p, "座位验证已过期，请重新登录");
            return;
        }
        SalasasaEnvironment issuer =
                SalasasaEnvironment.fromId(text(data, "environment")).orElse(null);
        if (issuer == null || environment != null && !Objects.equals(issuer, environment)) {
            session.error(p, "请连接同桌使用的平台环境");
            return;
        }
        JsonObject j = new JsonObject();
        j.addProperty("challenge", b.nonce);
        j.addProperty("ticket", text(data, "ticket"));
        verifying.put(id, b);
        call(
                issuer,
                "bind",
                j,
                reply -> {
                    if (!verifying.remove(id, b) || busy || session.localPlaying()
                            || !session.seated().containsValue(p)) return;
                    if (!success(reply)) {
                        session.error(p, text(reply, "message"));
                        return;
                    }
                    int uid = reply.get("uid").getAsInt();
                    if (participants.containsKey(id) && !Objects.equals(participants.get(id), uid)
                            || accounts.entrySet().stream()
                                    .anyMatch(
                                            e ->
                                                    !e.getKey().equals(id)
                                                            && e.getValue().uid == uid)) {
                        session.error(p, "该座位需要使用独立且匹配的账号");
                        return;
                    }
                    accounts.put(
                            id,
                            new Account(uid, text(reply, "name"), text(reply, "lease"), issuer));
                    session.send(p, "boundSeat", new JsonObject(), true);
                    if (published()) join(p);
                    session.broadcast();
                });
    }

    void publish(ServerPlayer p, JsonObject config) {
        if (!p.getUUID().equals(session.host()) || busy || published()) return;
        Map<Integer, ServerPlayer> live = session.seated();
        Account owner = accounts.get(p.getUUID());
        if (owner == null
                || live.values().stream()
                        .anyMatch(
                                v ->
                                        accounts.get(v.getUUID()) == null
                                                || !Objects.equals(
                                                        accounts.get(v.getUUID()).environment,
                                                        owner.environment))) {
            session.error(p, "请所有在座真人登录同一个服务（含同一指定服务器）后再公开");
            return;
        }
        busy = true;
        environment = owner.environment;
        JsonObject data = new JsonObject();
        JsonArray seats = new JsonArray();
        for (int i = 0; i < 4; i++) {
            ServerPlayer v = live.get(logical(i));
            Integer bot = session.botKind(logical(i));
            if (v != null) seats.add(accounts.get(v.getUUID()).lease);
            else if (bot != null) {
                var entry = new JsonObject();
                entry.addProperty("bot", bot);
                seats.add(entry);
            } else seats.add(JsonNull.INSTANCE);
        }
        data.add("seats", seats);
        data.add("config", config);
        data.addProperty("owner", owner.lease);
        session.broadcast();
        call(
                environment,
                "publish",
                data,
                reply -> {
                    busy = false;
                    if (!success(reply)) {
                        environment = null;
                        session.error(p, text(reply, "message"));
                    } else {
                        live.values()
                                .forEach(
                                        v -> {
                                            Account a = accounts.get(v.getUUID());
                                            if (a != null) participants.put(v.getUUID(), a.uid);
                                        });
                        session.publicRoomOpened();
                        apply(reply);
                        for (var v : live.values())
                            if (!session.seated().containsValue(v)) departed(v.getUUID());
                    }
                    session.broadcast();
                });
    }

    void transfer(ServerPlayer p, JsonObject data) {
        if (!published()) {
            session.transferLocal(p, data);
            return;
        }
        if (playing() || busy) return;
        Account a = accounts.get(p.getUUID());
        if (a == null) return;
        JsonObject req = new JsonObject();
        req.addProperty("lease", a.lease);
        req.addProperty("target", data.get("uid").getAsInt());
        call(
                environment,
                "transfer",
                req,
                r -> {
                    if (success(r)) apply(r);
                    else session.error(p, text(r, "message"));
                });
    }

    private void join(ServerPlayer p) {
        Account a = accounts.get(p.getUUID());
        if (a == null || playing() || !joining.add(p.getUUID())) return;
        Integer chair =
                session.seated().entrySet().stream()
                        .filter(e -> e.getValue() == p)
                        .map(Map.Entry::getKey)
                        .findFirst()
                        .orElse(null);
        if (chair == null) {
            joining.remove(p.getUUID());
            return;
        }
        JsonObject req = new JsonObject();
        req.addProperty("seat", logical(chair));
        req.addProperty("lease", a.lease);
        call(
                environment,
                "join",
                req,
                r -> {
                    joining.remove(p.getUUID());
                    if (success(r) && !r.has("closed")) {
                        participants.put(p.getUUID(), a.uid);
                        apply(r);
                        if (!session.seated().containsValue(p)) departed(p.getUUID());
                    } else {
                        session.error(p, text(r, "message"));
                        if (!member(p.getUUID())) p.stopRiding();
                    }
                });
    }

    void clearAccount(UUID id) {
        challenges.remove(id);
        verifying.remove(id);
        accounts.remove(id);
    }

    void departed(UUID id) {
        challenges.remove(id);
        verifying.remove(id);
        if (playing() || busy || joining.contains(id)) return;
        Account a = accounts.get(id);
        if (!published() || a == null || !participants.containsKey(id)) {
            accounts.remove(id);
            return;
        }
        if (!leaving.add(id)) return;
        JsonObject req = new JsonObject();
        req.addProperty("lease", a.lease);
        call(
                environment,
                "leave",
                req,
                r -> {
                    leaving.remove(id);
                    if (!success(r)) {
                        nextPoll = 0;
                        return;
                    }
                    participants.remove(id);
                    ServerPlayer seated =
                            session.seated().values().stream()
                                    .filter(player -> player.getUUID().equals(id))
                                    .findFirst()
                                    .orElse(null);
                    if (seated == null) accounts.remove(id, a);
                    apply(r);
                    if (seated != null && published()) join(seated);
                });
    }

    private void apply(JsonObject r) {
        if (r.has("closed")) {
            if (published()) {
                snapshot = new JsonObject();
                participants.clear();
                environment = null;
                if (session.seated().isEmpty()) session.lobby.clear();
                session.releaseChunk();
                session.broadcast();
            }
            return;
        }
        if (!r.has("room_id")) return;
        if (published()
                && snapshot.has("sequence")
                && r.has("sequence")
                && snapshot.get("sequence").getAsLong() > r.get("sequence").getAsLong()) return;
        var old = snapshot.deepCopy();
        old.remove("sequence");
        var content = r.deepCopy();
        content.remove("sequence");
        boolean changed = !old.equals(content);
        if (!published()) session.retainChunk();
        snapshot = r;
        if (!playing())
            participants
                    .entrySet()
                    .removeIf(e -> !accounts.containsKey(e.getKey()) && index(e.getValue()) < 0);
        var live = session.seated();
        for (var e : live.entrySet()) {
            // A pending sign-in can lose the empty chair to a platform move/join.
            if (!participants.containsKey(e.getValue().getUUID())
                    && !joining.contains(e.getValue().getUUID())
                    && userAt(e.getKey()) >= 0) {
                session.error(e.getValue(), "当前座位已由平台玩家占用");
                e.getValue().stopRiding();
            }
        }
        for (var e : live.entrySet()) {
            ServerPlayer player = e.getValue();
            Integer uid = participants.get(player.getUUID());
            if (uid == null) continue;
            int destination = index(uid);
            if (playing() && r.has("winds")) {
                for (int wind = 0; wind < 4; wind++)
                    if (r.getAsJsonArray("winds").get(wind).getAsInt() == uid) destination = wind;
            }
            if (destination >= 0) session.move(player, TableOrientation.chairForSeat(destination));
            else if (!playing()
                    && !leaving.contains(player.getUUID())
                    && !joining.contains(player.getUUID())) {
                participants.remove(player.getUUID());
                session.error(player, "你已离开平台房间");
                player.stopRiding();
            }
        }
        if (changed) session.broadcast();
    }

    void tick() {
        long now = System.nanoTime();
        if (published() && !polling && now >= nextPoll) {
            nextPoll = now + 1_000_000_000L;
            polling = true;
            call(
                    environment,
                    "status",
                    new JsonObject(),
                    r -> {
                        polling = false;
                        if (success(r)) apply(r);
                    });
            if (!playing()) {
                var live = session.seated();
                for (UUID id : List.copyOf(participants.keySet()))
                    if (live.values().stream().noneMatch(p -> p.getUUID().equals(id))) departed(id);
            }
        }
        if (!accounts.isEmpty() && now >= nextCheck) {
            nextCheck = now + 25_000_000_000L;
            var activeEnvs =
                    accounts.values().stream()
                            .map(Account::environment)
                            .distinct()
                            .toList();
            for (SalasasaEnvironment issuer : activeEnvs) {
                var entries =
                        accounts.entrySet().stream()
                                .filter(e -> Objects.equals(e.getValue().environment, issuer))
                                .map(e -> Map.entry(e.getKey(), e.getValue()))
                                .limit(4)
                                .toList();
                if (entries.isEmpty()) continue;
                JsonArray tokens = new JsonArray();
                entries.forEach(e -> tokens.add(e.getValue().lease));
                while (tokens.size() < 4) tokens.add(JsonNull.INSTANCE);
                JsonObject request = new JsonObject();
                request.add("seats", tokens);
                call(
                        issuer,
                        "check",
                        request,
                        r -> {
                            if (!success(r) || !r.has("valid")) return;
                            boolean changed = false;
                            for (int i = 0; i < entries.size(); i++)
                                if (r.getAsJsonArray("valid").get(i).getAsInt() == 0)
                                    changed |=
                                            accounts.remove(
                                                    entries.get(i).getKey(),
                                                    entries.get(i).getValue());
                            if (changed) session.broadcast();
                        });
            }
        }
    }

    void clear() {
        generation++;
        accounts.clear();
        challenges.clear();
        verifying.clear();
        participants.clear();
        joining.clear();
        leaving.clear();
        session.lobby.clear();
        environment = null;
        snapshot = new JsonObject();
        busy = false;
        polling = false;
    }

    private static String text(JsonObject j, String k) {
        return j.has(k) && !j.get(k).isJsonNull() ? j.get(k).getAsString() : "";
    }

    private static boolean success(JsonObject j) {
        return j.has("ok") && j.get("ok").getAsBoolean();
    }

    private void call(SalasasaEnvironment env, String op, JsonObject j, Consumer<JsonObject> done) {
        int epoch = generation;
        var server = ((ServerLevel) table.getLevel()).getServer();
        URI uri =
                URI.create(
                        System.getProperty(
                                "salasasa.tableEndpoint",
                                URI.create(
                                                System.getProperty(
                                                        "salasasa.watchVerifier",
                                                        env.ticketVerifier().toString()))
                                        .resolve("minecraft-table")
                                        .toString()));
        boolean loopback =
                Set.of("localhost", "127.0.0.1", "[::1]")
                        .contains(Objects.toString(uri.getHost(), ""));
        if (!"https".equals(uri.getScheme()) && !(loopback && "http".equals(uri.getScheme()))) {
            JsonObject r = new JsonObject();
            r.addProperty("message", "平台需要 HTTPS 或本机 HTTP");
            done.accept(r);
            return;
        }
        j.addProperty("op", op);
        j.addProperty("table", tableId);
        j.addProperty("key", key);
        var req =
                HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(8))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(j.toString()))
                        .build();
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenApply(res -> JsonParser.parseString(res.body()).getAsJsonObject())
                .exceptionally(
                        ex -> {
                            JsonObject r = new JsonObject();
                            r.addProperty("message", "无法连接 Salasasa 牌桌服务");
                            return r;
                        })
                .thenAccept(
                        r ->
                                server.execute(
                                        () -> {
                                            if (generation == epoch) done.accept(r);
                                        }));
    }
}
