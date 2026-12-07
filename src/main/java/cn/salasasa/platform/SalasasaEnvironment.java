package cn.salasasa.platform;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Salasasa account environments offered by the Minecraft client:
 * official remote service, local development service, or a user-specified custom server domain.
 */
public final class SalasasaEnvironment {
    static final URI LEGACY_OFFICIAL_GAME_ENDPOINT = URI.create("wss://salasasa.cn/game");

    public static final SalasasaEnvironment OFFICIAL =
            new SalasasaEnvironment(
                    "official",
                    "wss://ws.salasasa.cn/game",
                    "https://ws.salasasa.cn/game/minecraft-table",
                    "salasasa.cn");
    public static final SalasasaEnvironment LOCAL =
            new SalasasaEnvironment(
                    "local",
                    "ws://localhost:8081/game",
                    "http://localhost:8081/game/minecraft-table",
                    "localhost:8081");

    private static final String CUSTOM_PREFIX = "custom:";

    private final String id;
    private final URI gameEndpoint;
    private final URI tableEndpoint;
    private final String displayHost;

    private SalasasaEnvironment(String id, String gameEndpoint, String tableEndpoint, String displayHost) {
        this.id = id;
        this.gameEndpoint = URI.create(gameEndpoint);
        this.tableEndpoint = URI.create(tableEndpoint);
        this.displayHost = displayHost;
    }

    public String id() {
        return id;
    }

    public URI gameEndpoint() {
        return gameEndpoint;
    }

    public URI tableEndpoint() {
        return tableEndpoint;
    }

    public String displayHost() {
        return displayHost;
    }

    public boolean isOfficial() {
        return OFFICIAL.equals(this);
    }

    public boolean isLocal() {
        return LOCAL.equals(this);
    }

    public boolean isCustom() {
        return id.startsWith(CUSTOM_PREFIX);
    }

    /**
     * Parses a user-supplied custom server domain (e.g. {@code mahjong.example.com},
     * {@code play.example.com:8443}, {@code https://example.com}, or {@code http://127.0.0.1:8081})
     * into a validated custom Salasasa environment.
     */
    public static Optional<SalasasaEnvironment> custom(String raw) {
        if (raw == null) return Optional.empty();
        String s = raw.strip();
        if (s.isEmpty() || s.length() > 253) return Optional.empty();
        boolean insecure = false;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("ws://")) {
            insecure = true;
            s = s.substring(s.indexOf("://") + 3);
        } else if (lower.startsWith("https://") || lower.startsWith("wss://")) {
            s = s.substring(s.indexOf("://") + 3);
        }
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.isEmpty() || s.contains("/") || s.contains("?") || s.contains("#") || s.contains("@")) {
            return Optional.empty();
        }
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch) || ch < 0x21 || ch > 0x7E) return Optional.empty();
        }
        String normalized = s.toLowerCase(Locale.ROOT);
        try {
            URI parsed = URI.create((insecure ? "http://" : "https://") + normalized);
            String host = parsed.getHost();
            if (host == null || host.isBlank()) return Optional.empty();
            int port = parsed.getPort();
            if (port == 0 || port > 65535) return Optional.empty();
            String authority = port > 0 ? (host + ":" + port) : host;
            String envId = CUSTOM_PREFIX + (insecure ? "http://" : "") + authority;
            String ws = (insecure ? "ws://" : "wss://") + authority + "/game";
            String tableEndpoint = (insecure ? "http://" : "https://") + authority + "/game/minecraft-table";
            return Optional.of(new SalasasaEnvironment(envId, ws, tableEndpoint, authority));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public static Optional<SalasasaEnvironment> fromId(String id) {
        if (id == null) return Optional.empty();
        if (OFFICIAL.id.equals(id)) return Optional.of(OFFICIAL);
        if (LOCAL.id.equals(id)) return Optional.of(LOCAL);
        if (id.startsWith(CUSTOM_PREFIX)) return custom(id.substring(CUSTOM_PREFIX.length()));
        return Optional.empty();
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof SalasasaEnvironment other && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return id;
    }
}
