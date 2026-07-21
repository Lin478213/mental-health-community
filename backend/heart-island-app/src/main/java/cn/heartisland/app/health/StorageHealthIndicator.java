package cn.heartisland.app.health;

import cn.heartisland.app.config.HeartIslandProperties;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Component("storage")
public class StorageHealthIndicator implements HealthIndicator {

    private final Path storageRoot;

    public StorageHealthIndicator(HeartIslandProperties properties) {
        this.storageRoot = properties.storageRoot();
    }

    @Override
    public Health health() {
        try {
            Files.createDirectories(storageRoot);
            if (!Files.isDirectory(storageRoot) || !Files.isWritable(storageRoot)) {
                return Health.down()
                        .withDetail("reason", "storage root is not a writable directory")
                        .build();
            }
            return Health.up().withDetail("root", storageRoot.toString()).build();
        } catch (IOException | SecurityException exception) {
            return Health.down()
                    .withDetail("reason", "storage root is unavailable")
                    .withException(exception)
                    .build();
        }
    }
}
