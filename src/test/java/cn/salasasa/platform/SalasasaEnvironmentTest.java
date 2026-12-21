package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.net.URI;

class SalasasaEnvironmentTest {
    @Test
    void localLoginAndRoomHandoffUseTheSameService() {
        var local = SalasasaEnvironment.fromId("local").orElseThrow();
        assertEquals(URI.create("ws://localhost:8081/game"), local.gameEndpoint());
        assertEquals(
                URI.create("http://localhost:8081/game/minecraft-table"),
                local.tableEndpoint());
    }

    @Test
    void theOfficialEnvironmentKeepsBothSecurePlatformRoutes() {
        var official = SalasasaEnvironment.fromId("official").orElseThrow();
        assertEquals(URI.create("wss://ws.salasasa.cn/game"), official.gameEndpoint());
        assertEquals(
                URI.create("https://ws.salasasa.cn/game/minecraft-table"),
                official.tableEndpoint());
        assertEquals(official.gameEndpoint(), SalasasaConnection.PUBLIC_ENDPOINT);
        assertEquals(41, SalasasaProtocol.version().get("release_version").getAsInt());
        assertEquals(1, SalasasaProtocol.version().get("mc_version").getAsInt());
    }

    @Test
    void aPacketCannotSetTheVerificationAddress() {
        assertTrue(SalasasaEnvironment.fromId("http://localhost:12345/verify").isEmpty());
        assertTrue(SalasasaEnvironment.fromId("unknown").isEmpty());
        assertTrue(SalasasaEnvironment.custom("example.com/evil").isEmpty());
        assertTrue(SalasasaEnvironment.custom("user@example.com").isEmpty());
    }

    @Test
    void customServerDomainResolvesGameAndTicketRoutesConsistently() {
        var custom = SalasasaEnvironment.custom("Mahjong.Example.CN:8443").orElseThrow();
        assertTrue(custom.isCustom());
        assertEquals("custom:mahjong.example.cn:8443", custom.id());
        assertEquals(URI.create("wss://mahjong.example.cn:8443/game"), custom.gameEndpoint());
        assertEquals(
                URI.create("https://mahjong.example.cn:8443/game/minecraft-table"),
                custom.tableEndpoint());
        assertEquals(custom, SalasasaEnvironment.fromId(custom.id()).orElseThrow());

        var insecure = SalasasaEnvironment.custom("http://127.0.0.1:9000").orElseThrow();
        assertEquals(URI.create("ws://127.0.0.1:9000/game"), insecure.gameEndpoint());
        assertEquals(
                URI.create("http://127.0.0.1:9000/game/minecraft-table"),
                insecure.tableEndpoint());
        assertNotEquals(custom, insecure);
    }
}
