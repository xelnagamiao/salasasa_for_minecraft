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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Server-side account bindings. Platform account grants never enter a block update or saved world.
 */
final class MixedTableRoom {
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    private record Account(int uid, String name, String lease, SalasasaEnvironment environment) {}

    private record Handoff(SalasasaEnvironment environment, JsonObject body, Map<Integer, UUID> players) {}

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
    private final Map<UUID, Account> accounts = new LinkedHashMap<>();
    private final Map<UUID, Binding> challenges = new HashMap<>();
    private final Map<UUID, Binding> verifying = new HashMap<>();
    private Handoff handoff;
    private boolean busy;
    private int generation;

    MixedTableRoom(TableSession session, TableBlockEntity table) {
        this.session = session;
        this.table = table;
    }

    boolean publishing() {
        return busy || handoff != null;
    }

    boolean retryable() {
        return handoff != null && !busy;
    }

    boolean mayReturnToSeat(UUID player, int chair) {
        return handoff != null && player.equals(handoff.players.get(chair));
    }

    private static int logical(int chair) {
        return TableOrientation.cloudSeat(chair);
    }

    void decorate(
            JsonObject state,
            JsonArray seats,
            ServerPlayer viewer,
            Map<Integer, ServerPlayer> live) {
        state.addProperty("created", session.lobby.created());
        state.addProperty("publishing", publishing());
        state.addProperty("retryPublish", retryable());
        state.addProperty("bound", accounts.containsKey(viewer.getUUID()));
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
        if (issuer == null) {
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
                    if (!verifying.remove(id, b) || publishing() || session.localPlaying()
                            || !session.seated().containsValue(p)) return;
                    if (!success(reply)) {
                        session.error(p, text(reply, "message"));
                        return;
                    }
                    int uid = reply.get("uid").getAsInt();
                    if (accounts.entrySet().stream()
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
                    session.broadcast();
                });
    }

    void publish(ServerPlayer p, JsonObject config) {
        if (busy) return;
        if (handoff != null) {
            if (handoff.players.containsValue(p.getUUID())) submit(p, false);
            return;
        }
        if (!p.getUUID().equals(session.host())) return;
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
        data.addProperty("display", true);
        byte[] nonce = new byte[32];
        new SecureRandom().nextBytes(nonce);
        data.addProperty("key", Base64.getUrlEncoder().withoutPadding().encodeToString(nonce));
        Map<Integer, UUID> players = new HashMap<>();
        live.forEach((chair, player) -> players.put(chair, player.getUUID()));
        handoff = new Handoff(owner.environment, data, Map.copyOf(players));
        submit(p, true);
    }

    private void submit(ServerPlayer requester, boolean retryOnce) {
        Handoff current = handoff;
        busy = true;
        session.broadcast();
        call(current.environment, "handoff", current.body.deepCopy(), reply -> {
            busy = false;
            if (success(reply) && reply.has("handed_off") && reply.get("handed_off").getAsBoolean()) {
                String displayToken = text(reply, "display_token");
                reply.remove("display_token");
                session.finishHandoff(current.players, reply);
                if (!displayToken.isEmpty()) session.connectHandDisplay(current.environment, tableId, displayToken);
                return;
            }
            if (reply.has("retry") || (success(reply) && !reply.has("closed"))) {
                if (retryOnce) {
                    var server = ((ServerLevel) table.getLevel()).getServer();
                    CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(() -> server.execute(() -> {
                        if (handoff == current && !busy) submit(requester, false);
                    }));
                }
                if (!retryOnce) session.error(requester, "尚未收到 Salasasa 确认，请重试公开房间");
            } else {
                handoff = null;
                session.error(requester, reply.has("closed") ? "此 Salasasa 服务还未支持房间交接" : text(reply, "message"));
                // A fresh seat login is needed if a pending grant expired or a player disconnected.
                accounts.clear();
            }
            session.broadcast();
        });
    }

    void clearAccount(UUID id) {
        challenges.remove(id);
        verifying.remove(id);
        accounts.remove(id);
    }

    void departed(UUID id) {
        clearAccount(id);
    }

    void clear() {
        generation++;
        accounts.clear();
        challenges.clear();
        verifying.clear();
        handoff = null;
        busy = false;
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
        URI uri = URI.create(System.getProperty("salasasa.tableEndpoint", env.tableEndpoint().toString()));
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
        var req =
                HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(8))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(j.toString()))
                        .build();
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenApply(res -> {
                    JsonObject reply = JsonParser.parseString(res.body()).getAsJsonObject();
                    if (res.statusCode() >= 500) reply.addProperty("retry", true);
                    return reply;
                })
                .exceptionally(
                        ex -> {
                            JsonObject r = new JsonObject();
                            r.addProperty("retry", true);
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
