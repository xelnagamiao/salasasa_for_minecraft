package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

final class SalasasaProtocolTest {
    @Test
    void versionHandshakeCarriesIndependentMcVersion() {
        var packet = SalasasaProtocol.version();
        assertEquals("send_release_version", packet.get("type").getAsString());
        assertEquals(SalasasaProtocol.RELEASE, packet.get("release_version").getAsInt());
        assertEquals(1, packet.get("mc_version").getAsInt());
        assertEquals("Salasasa for Minecraft (非官方修改版)", packet.get("version_declaration").getAsString());
    }
}
