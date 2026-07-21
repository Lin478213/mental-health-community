package cn.heartisland.common.web.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.web.error.GlobalExceptionHandler;
import cn.heartisland.common.web.trace.TraceIdRequestFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.MultipartConfigFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import jakarta.servlet.MultipartConfigElement;
import java.time.Clock;
import java.util.List;

/**
 * common-web auto-configuration surfaced through
 * {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}.
 *
 * <p>Wires the {@link TraceIdRequestFilter} with {@link Ordered#HIGHEST_PRECEDENCE} so
 * the filter bounds the rest of the request chain, the {@link GlobalExceptionHandler}
 * advice that converts exceptions to standard {@link cn.heartisland.common.core.response.ApiResponse}
 * payloads with stable error codes, a {@link CorsFilter} that reads allowed origins
 * from {@link CommonWebProperties}, and a max-request-body configuration matching the
 * PRD image upload size envelope.
 *
 * <p>Filter ordering note: the trace filter sits above the Spring Security chain so even
 * authentication failures render with a TraceId-bearing body. The CORS filter is
 * registered as a regular Spring bean rather than via WebMvc callback so it runs in the
 * servlet filter chain and intercepts preflight responses with the same cross-origin
 * headers as actual requests.
 */
@AutoConfiguration
@AutoConfigureAfter(name = "org.springframework.boot.actuate.autoconfigure.tracing.MicrometerTracingAutoConfiguration")
@EnableConfigurationProperties(CommonWebProperties.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({TraceContextView.class, EnableWebMvc.class})
public class CommonWebAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CommonWebAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(TraceIdRequestFilter.class)
    public TraceIdRequestFilter traceIdRequestFilter(TraceContextView traceContext) {
        return new TraceIdRequestFilter(traceContext);
    }

    @Bean
    public FilterRegistrationBean<TraceIdRequestFilter> traceIdFilterRegistration(
            TraceIdRequestFilter traceIdRequestFilter
    ) {
        FilterRegistrationBean<TraceIdRequestFilter> registration = new FilterRegistrationBean<>(traceIdRequestFilter);
        // Boot's ServerHttpObservationFilter runs at HIGHEST_PRECEDENCE + 1. Running
        // immediately inside it exposes the active server span while remaining ahead
        // of CORS and Spring Security.
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        registration.addUrlPatterns("/*");
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionHandler globalExceptionHandler(
            TraceContextView traceContext,
            Clock clock
    ) {
        return new GlobalExceptionHandler(traceContext, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public Clock commonWebClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(CorsFilter.class)
    public CorsFilter corsFilter(CommonWebProperties properties) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(properties.getAllowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Authorization", "Content-Type", "X-Trace-Id", "traceparent", "tracestate",
                "Idempotency-Key", "X-Reauth-Token", "X-Requested-With"
        ));
        config.setExposedHeaders(List.of("X-Trace-Id", "Retry-After"));
        config.setAllowCredentials(properties.isAllowCredentials());
        config.setMaxAge(3600L);
        config.validateAllowCredentials();
        source.registerCorsConfiguration("/**", config);
        log.debug("common-web CORS configured with origins={}", properties.getAllowedOrigins());
        return new CorsFilter(source);
    }

    @Bean
    public FilterRegistrationBean<CorsFilter> corsFilterRegistration(CorsFilter corsFilter) {
        FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(corsFilter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 3);
        registration.addUrlPatterns("/*");
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean(MultipartConfigElement.class)
    public MultipartConfigElement multipartConfigElement(CommonWebProperties properties) {
        MultipartConfigFactory factory = new MultipartConfigFactory();
        factory.setMaxRequestSize(properties.getMaxRequestBodySize());
        return factory.createMultipartConfig();
    }
}
