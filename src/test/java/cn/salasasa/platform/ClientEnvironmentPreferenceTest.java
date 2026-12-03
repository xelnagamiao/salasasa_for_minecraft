package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientEnvironmentPreferenceTest {
    @Test
    void remembersOnlyTheExplicitChoiceAcrossSessions(@TempDir Path config) throws Exception {
        var preference = new ClientEnvironmentPreference(config);
        assertEquals(SalasasaEnvironment.OFFICIAL, preference.load());
        preference.save(SalasasaEnvironment.LOCAL);
        assertEquals(SalasasaEnvironment.LOCAL, new ClientEnvironmentPreference(config).load());
        Path file = config.resolve("salasasa/environment.txt");
        assertEquals("local", Files.readString(file).strip());
        Files.writeString(file, "unexpected");
        assertEquals(SalasasaEnvironment.OFFICIAL, preference.load());
        preference.save(SalasasaEnvironment.OFFICIAL);
        assertEquals("official", Files.readString(file).strip());
    }
}
