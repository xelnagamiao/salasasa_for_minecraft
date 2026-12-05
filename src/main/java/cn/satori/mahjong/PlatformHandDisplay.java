package cn.satori.mahjong;

import cn.salasasa.platform.SalasasaEnvironment;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Set;
import java.util.function.Consumer;

/** A read-only physical table binding. The token never goes to Minecraft players. */
final class PlatformHandDisplay implements WebSocket.Listener, AutoCloseable {
    private final MinecraftServer server;
    private final Consumer<JsonObject> receive;
    private final String table, token;
    private final StringBuilder frame = new StringBuilder();
    private volatile WebSocket socket;
    private volatile boolean closed;
    private boolean ready;
    private boolean sending;
    private long lastSeen = System.nanoTime();

    PlatformHandDisplay(MinecraftServer server, String table, String token, Consumer<JsonObject> receive) {
        this.server = server;
        this.table = table;
        this.token = token;
        this.receive = receive;
    }

    void connect(SalasasaEnvironment environment) {
        URI endpoint = URI.create(System.getProperty("salasasa.tableEndpoint", environment.tableEndpoint().toString()));
        boolean local = "http".equals(endpoint.getScheme()) && endpoint.getHost() != null
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(endpoint.getHost());
        if (!local && !"https".equals(endpoint.getScheme())) {
            fail();
            return;
        }
        String target = endpoint.resolve("minecraft-display/stream").toASCIIString();
        URI websocket = URI.create((local ? "ws" : "wss") + target.substring(target.indexOf(':')));
        HttpClient.newHttpClient().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                .buildAsync(websocket, this).exceptionally(error -> { fail(); return null; });
    }

    @Override public void onOpen(WebSocket ws) {
        socket = ws;
        if (closed) {
            ws.abort();
            return;
        }
        var proof = new JsonObject();
        proof.addProperty("table", table);
        proof.addProperty("token", token);
        ws.sendText(proof.toString(), true).exceptionally(error -> { fail(); return null; });
        ws.request(1);
    }

    @Override public java.util.concurrent.CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
        if (frame.length() + data.length() > 8192) {
            fail();
            return null;
        }
        frame.append(data);
        if (last) {
            try {
                var packet = JsonParser.parseString(frame.toString()).getAsJsonObject();
                server.execute(() -> {
                    if (!closed) {
                        lastSeen = System.nanoTime();
                        if ("ready".equals(packet.get("type").getAsString())) ready = true;
                        receive.accept(packet);
                    }
                });
            } catch (RuntimeException invalid) {
                fail();
                return null;
            }
            frame.setLength(0);
        }
        ws.request(1);
        return null;
    }

    @Override public java.util.concurrent.CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
        fail();
        return null;
    }
    @Override public void onError(WebSocket ws, Throwable error) { fail(); }

    boolean expired() { return System.nanoTime() - lastSeen > 10_000_000_000L; }

    boolean request(int seat) {
        WebSocket ws = socket;
        if (closed || !ready || sending || ws == null) return false;
        var request = new JsonObject();
        request.addProperty("type", "request");
        request.addProperty("seat", seat);
        sending = true;
        ws.sendText(request.toString(), true).whenComplete((unused, error) -> server.execute(() -> {
            sending = false;
            if (error != null) fail();
        }));
        return true;
    }

    private void fail() {
        server.execute(() -> { if (!closed) receive.accept(null); });
    }

    @Override public void close() {
        closed = true;
        WebSocket ws = socket;
        if (ws != null) ws.abort();
    }
}
