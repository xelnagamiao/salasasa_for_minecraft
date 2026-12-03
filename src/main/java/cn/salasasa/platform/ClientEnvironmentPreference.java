package cn.salasasa.platform;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** The game instance remembers only the platform environment chosen on its account screen. */
public final class ClientEnvironmentPreference {
    private final Path file;

    public ClientEnvironmentPreference(Path configDirectory) {
        file = configDirectory.resolve("salasasa").resolve("environment.txt");
    }

    public SalasasaEnvironment load() {
        try {
            if (Files.isRegularFile(file))
                return SalasasaEnvironment.fromId(Files.readString(file).strip())
                        .orElse(SalasasaEnvironment.OFFICIAL);
        } catch (IOException ignored) {
            // A read-only or unavailable preferences file still permits a manual selection.
        }
        return SalasasaEnvironment.OFFICIAL;
    }

    public void save(SalasasaEnvironment environment) throws IOException {
        Files.createDirectories(file.getParent());
        Path stage = Files.createTempFile(file.getParent(), "environment-", ".tmp");
        try {
            Files.writeString(stage, environment.id() + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(stage, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(stage, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(stage);
        }
    }
}
