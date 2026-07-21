package cn.heartisland.app.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.nio.file.Path;
import java.util.List;

@Validated
@ConfigurationProperties(prefix = "heart-island")
public record HeartIslandProperties(
        @NotBlank String environment,
        Path storageRoot,
        @NotEmpty List<@NotBlank String> allowedOrigins
) {
    public HeartIslandProperties {
        if (storageRoot == null) {
            throw new IllegalArgumentException("heart-island.storage-root must be configured");
        }
        storageRoot = storageRoot.toAbsolutePath().normalize();
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
}
