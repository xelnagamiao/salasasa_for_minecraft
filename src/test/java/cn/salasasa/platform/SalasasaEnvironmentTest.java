package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.net.URI;

class SalasasaEnvironmentTest {
    @Test
    void localLoginAndLocalWatchTicketsUseTheSameUnityService() {
        var local = SalasasaEnvironment.fromId("local").orElseThrow();
        assertEquals(URI.create("ws://localhost:8081/game"), local.gameEndpoint());
        assertEquals(
                URI.create("http://localhost:8081/game/local-watch-ticket"),
                local.ticketVerifier());
    }

    @Test
    void theOfficialEnvironmentKeepsBothSecurePlatformRoutes() {
        var official = SalasasaEnvironment.fromId("official").orElseThrow();
        assertEquals(URI.create("wss://salasasa.cn/game"), official.gameEndpoint());
        assertEquals(
                URI.create("https://salasasa.cn/game/local-watch-ticket"),
                official.ticketVerifier());
        assertEquals(official.gameEndpoint(), SalasasaConnection.PUBLIC_ENDPOINT);
    }

    @Test
    void aPacketCannotSetTheVerificationAddress() {
        assertTrue(SalasasaEnvironment.fromId("http://localhost:12345/verify").isEmpty());
        assertTrue(SalasasaEnvironment.fromId("unknown").isEmpty());
    }
}
