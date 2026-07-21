package cn.heartisland.common.web.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

/**
 * Configuration bound by {@code CommonWebAutoConfiguration} to control CORS, max request
 * body size, and {@code X-Trace-Id} header exposure. The properties live under the
 * {@code heart-island.web} prefix and follow the defaults required by plan.md 6.3:
 *
 * <ul>
 *   <li>CORS origins default to {@code http://localhost:5173} (Vite dev server) and the
 *       environment can override via {@code heart-island.web.allowed-origins}.</li>
 *   <li>Request body size defaults to 96 MiB so the post image upload limit (10 MB for
 *       a single image, 9 images per post = up to 90 MB) is not choked at the framework layer;
 *       post-image per-file size limits remain the responsibility of common-file.</li>
 *   <li>{@code X-Trace-Id} is always exposed; the header is written by the
 *       {@link cn.heartisland.common.web.trace.TraceIdRequestFilter} rather than CORS
 *       configuration so it remains available even when CORS is disabled.</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "heart-island.web")
@Validated
public class CommonWebProperties {

    /**
     * Allowed CORS origins. Empty list disables cross-origin writes entirely.
     */
    @NotNull
    private List<@NotBlank String> allowedOrigins = new ArrayList<>(List.of("http://localhost:5173"));

    /**
     * Whether to send credentials (cookies) on CORS requests. Refresh tokens travel over
     * {@code HttpOnly} cookies so this MUST default to true.
     */
    private boolean allowCredentials = true;

    /**
     * Maximum multipart request body size. Spring Boot accepts DataSize suffixed values
     * such as {@code 96MB}.
     */
    @NotNull
    private DataSize maxRequestBodySize = DataSize.ofMegabytes(96);

    public List<String> getAllowedOrigins() { return allowedOrigins; }
    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
    public boolean isAllowCredentials() { return allowCredentials; }
    public void setAllowCredentials(boolean allowCredentials) { this.allowCredentials = allowCredentials; }
    public DataSize getMaxRequestBodySize() { return maxRequestBodySize; }
    public void setMaxRequestBodySize(DataSize maxRequestBodySize) { this.maxRequestBodySize = maxRequestBodySize; }
}
