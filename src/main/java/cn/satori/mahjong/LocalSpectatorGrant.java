package cn.satori.mahjong;

import cn.salasasa.platform.SalasasaEnvironment;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** A challenge is tied to a table session, the requesting MC player and a single target seat. */
final class LocalSpectatorGrant {
    final String id = UUID.randomUUID().toString();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    final UUID target;
    final String targetName;
    String nonce;
    long issuedAt;
    long verifiedUntil;
    boolean checking;
    SalasasaEnvironment issuer;

    LocalSpectatorGrant(UUID target, String targetName) {
        this.target = target;
        this.targetName = targetName;
        renew();
    }

    void renew() {
        nonce = UUID.randomUUID().toString().replace("-", "");
        issuedAt = System.nanoTime();
        checking = false;
    }

    JsonObject challenge() {
        JsonObject json = new JsonObject();
        json.addProperty("challenge", nonce);
        json.addProperty("target", targetName);
        return json;
    }

    CompletableFuture<Boolean> verify(String ticket, SalasasaEnvironment environment) {
        // The client selects an environment. The MC host owns both verifier addresses.
        URI uri =
                URI.create(
                        System.getProperty(
                                "salasasa.watchVerifier", environment.ticketVerifier().toString()));
        boolean local =
                "localhost".equals(uri.getHost())
                        || "127.0.0.1".equals(uri.getHost())
                        || "[::1]".equals(uri.getHost());
        if (!"https".equals(uri.getScheme()) && !(local && "http".equals(uri.getScheme())))
            return CompletableFuture.completedFuture(false);
        var data = new JsonObject();
        data.addProperty("ticket", ticket);
        data.addProperty("challenge", nonce);
        var request =
                HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(7))
                        .header("Content-Type", "application/json")
                        .POST(
                                HttpRequest.BodyPublishers.ofString(
                                        data.toString(), StandardCharsets.UTF_8))
                        .build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(
                        reply ->
                                reply.statusCode() == 200
                                        && JsonParser.parseString(reply.body())
                                                .getAsJsonObject()
                                                .get("verified")
                                                .getAsBoolean())
                .exceptionally(error -> false);
    }
}
