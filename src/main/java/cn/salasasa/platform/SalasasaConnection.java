package cn.salasasa.platform;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** A single client-owned session. Pass Minecraft::execute as the serial dispatch executor. */
public final class SalasasaConnection implements AutoCloseable {
    public static final URI PUBLIC_ENDPOINT = SalasasaEnvironment.OFFICIAL.gameEndpoint();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final int MAX_MESSAGE = 4 * 1024 * 1024;
    private final URI uri;
    private final Executor dispatch;
    private final Consumer<JsonObject> onMessage;
    private final Consumer<String> onDisconnect;
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "Salasasa game heartbeat");
        t.setDaemon(true);
        return t;
    });
    private boolean connecting;
    private volatile boolean closed;
    private volatile long lastReceived = System.nanoTime();
    private WebSocket socket;
    private CompletableFuture<Void> outbound = CompletableFuture.completedFuture(null);

    public SalasasaConnection(URI endpoint, Executor dispatch, Consumer<JsonObject> onMessage, Consumer<String> onDisconnect) {
        boolean local = "ws".equals(endpoint.getScheme()) &&
                Set.of("localhost","127.0.0.1","[::1]").contains(Objects.toString(endpoint.getHost(), ""));
        if (endpoint.getHost() == null || (!local && !"wss".equals(endpoint.getScheme()))
                || endpoint.getQuery() != null || endpoint.getUserInfo() != null || endpoint.getFragment() != null)
            throw new IllegalArgumentException("平台地址须使用 WSS 或本机回环 WS");
        this.uri = URI.create(endpoint.toASCIIString().replaceFirst("/$", "") + "/" + UUID.randomUUID());
        this.dispatch = Objects.requireNonNull(dispatch);
        this.onMessage = Objects.requireNonNull(onMessage);
        this.onDisconnect = Objects.requireNonNull(onDisconnect);
    }

    public synchronized CompletableFuture<Void> connect() {
        if (closed || connecting) return CompletableFuture.failedFuture(new IllegalStateException("会话已经启动或关闭"));
        connecting = true;
        return CLIENT.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10)).buildAsync(uri, new Listener())
                .thenCompose(connected -> {
                    synchronized (this) {
                        if (closed) {
                            connected.abort();
                            return CompletableFuture.failedFuture(new IllegalStateException("会话已关闭"));
                        }
                        socket = connected;
                        return send(SalasasaProtocol.version()).thenRun(() ->
                            heartbeat.scheduleAtFixedRate(this::ping, 2, 2, TimeUnit.SECONDS));
                    }
                }).whenComplete((unused, error) -> { if (error != null) finish("连接平台失败"); });
    }

    public synchronized CompletableFuture<Void> send(JsonObject payload) {
        if (closed || socket == null) return CompletableFuture.failedFuture(new IllegalStateException("尚未连接平台"));
        // The JDK rejects simultaneous sendText calls; preserve game input order and do not retry actions.
        String text = payload.toString();
        WebSocket target = socket;
        outbound = outbound.thenCompose(ignored -> target.sendText(text, true)).thenApply(ignored -> null);
        outbound.whenComplete((unused, error) -> { if (error != null) finish("发送失败，连接已断开"); });
        return outbound;
    }

    private void ping() {
        if (System.nanoTime() - lastReceived > TimeUnit.SECONDS.toNanos(15)) {
            finish("平台连接超时");
            return;
        }
        JsonObject ping = SalasasaProtocol.message("ping");
        ping.addProperty("client_ts", System.currentTimeMillis());
        send(ping);
    }

    private synchronized void finish(String reason) {
        if (closed) return;
        closed = true;
        heartbeat.shutdownNow();
        if (socket != null) socket.abort();
        dispatch.execute(() -> onDisconnect.accept(reason));
    }

    @Override public void close() { finish("已断开连接"); }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder input = new StringBuilder();

        @Override public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            lastReceived = System.nanoTime();
            if (input.length() + (long) data.length() > MAX_MESSAGE) {
                finish("平台消息过大");
                return null;
            }
            input.append(data);
            if (last) {
                try {
                    JsonObject message = JsonParser.parseString(input.toString()).getAsJsonObject();
                    input.setLength(0);
                    if (message.has("type") && !"pong".equals(message.get("type").getAsString()))
                        dispatch.execute(() -> onMessage.accept(message));
                } catch (RuntimeException e) {
                    finish("平台返回了无效消息");
                    return null;
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket webSocket, int code, String reason) {
            finish("平台已断开连接（" + code + "）");
            return null;
        }

        @Override public void onError(WebSocket webSocket, Throwable e) { finish("平台连接出错"); }
    }
}
