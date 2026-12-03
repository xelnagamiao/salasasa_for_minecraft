package cn.salasasa.platform;

import java.net.URI;
import java.util.Optional;

/** The two Salasasa account environments offered by the Unity and Minecraft clients. */
public enum SalasasaEnvironment {
    OFFICIAL("official", "wss://salasasa.cn/game", "https://salasasa.cn/game/local-watch-ticket"),
    LOCAL("local", "ws://localhost:8081/game", "http://localhost:8081/game/local-watch-ticket");

    private final String id;
    private final URI gameEndpoint;
    private final URI ticketVerifier;

    SalasasaEnvironment(String id, String gameEndpoint, String ticketVerifier) {
        this.id = id;
        this.gameEndpoint = URI.create(gameEndpoint);
        this.ticketVerifier = URI.create(ticketVerifier);
    }

    public String id() {
        return id;
    }

    public URI gameEndpoint() {
        return gameEndpoint;
    }

    public URI ticketVerifier() {
        return ticketVerifier;
    }

    public static Optional<SalasasaEnvironment> fromId(String id) {
        for (var environment : values()) {
            if (environment.id.equals(id)) return Optional.of(environment);
        }
        return Optional.empty();
    }
}
