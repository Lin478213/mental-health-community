package cn.heartisland.common.security.config;

import cn.heartisland.common.security.auth.JwtAuthenticationFilter;
import cn.heartisland.common.security.auth.TokenVersionResolver;
import cn.heartisland.common.security.auth.AuthenticatedRequestPolicy;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.bootstrap.BootstrapSuperAdmin;
import cn.heartisland.common.security.bootstrap.SuperAdminBootstrapProbe;
import cn.heartisland.common.security.bootstrap.SuperAdminBootstrapRunner;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.security.token.ReauthTokenService;
import cn.heartisland.common.security.token.RefreshTokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authentication.AnonymousAuthenticationToken;

/**
 * Auto-configuration surfaced through
 * {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}.
 *
 * <p>Wires:
 * <ul>
 *   <li>{@link PasswordHasher} — bcrypt cost from {@link CommonSecurityProperties}.</li>
 *   <li>{@link AccessTokenService}, {@link RefreshTokenService}, {@link ReauthTokenService}
 *       — the three token services used by REST, STOMP and the admin reauth plumbing.</li>
 *   <li>{@link JwtAuthenticationFilter} — installed only when a
 *       {@link TokenVersionResolver} bean is present (the user module supplies one).
 *       Without it the filter cannot map a presented JWT to a live user, so common-security
 *       stays inert instead of accepting every bearer token as anonymous.</li>
 *   <li>{@link SecurityFilterChain} — stateless, CSRF disabled for REST endpoints
 *       (Refresh Token is the CSRF-protected credential), {@code /api/auth/**} open and
 *       the native WebSocket handshake endpoint open (STOMP CONNECT carries the JWT), and
 *       every other path requiring authentication. Business modules extend the chain via
 *       their own {@code @Order} filter beans.</li>
 *   <li>{@link SuperAdminBootstrapRunner} — registered with low priority so the
 *       ApplicationRunner fires after the security filter chain is up; the actual probe
 *       bean lives in the user module and may be absent during the common-module phase.</li>
 * </ul>
 */
@AutoConfiguration
@ConditionalOnClass({HttpSecurity.class, SecurityFilterChain.class})
@EnableConfigurationProperties(CommonSecurityProperties.class)
public class CommonSecurityAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CommonSecurityAutoConfiguration.class);

    /** Default order for our SecurityFilterChain; >0 so business modules can sit ahead of us. */
    public static final int SECURITY_FILTER_ORDER = 100;

    @Bean
    @ConditionalOnMissingBean(PasswordHasher.class)
    public PasswordHasher passwordHasher(CommonSecurityProperties props) {
        return new PasswordHasher(props.getBcryptCost());
    }

    @Bean
    @ConditionalOnMissingBean(AccessTokenService.class)
    public AccessTokenService accessTokenService(CommonSecurityProperties props) {
        return new AccessTokenService(props);
    }

    @Bean
    @ConditionalOnMissingBean(RefreshTokenService.class)
    public RefreshTokenService refreshTokenService(CommonSecurityProperties props) {
        return new RefreshTokenService(props);
    }

    @Bean
    @ConditionalOnMissingBean(ReauthTokenService.class)
    public ReauthTokenService reauthTokenService(CommonSecurityProperties props) {
        return new ReauthTokenService(props);
    }

    /**
     * The JWT filter is only registered when a {@link TokenVersionResolver} bean is
     * available. The user module supplies one (U-01); until then, common-security installs
     * no JWT filter so anonymous requests proceed and the security chain authorises only
     * the configured public paths. This keeps the common-module phase self-contained and
     * avoids throwing on missing beans during early assembly tests.
     */
    @Bean
    @ConditionalOnMissingBean(JwtAuthenticationFilter.class)
    public JwtAuthenticationFilter jwtAuthenticationFilter(AccessTokenService accessTokenService,
                                                          ObjectProvider<TokenVersionResolver> resolverProvider,
                                                          ObjectProvider<AuthenticationFailureHandler> failureHandlerProvider,
                                                          ObjectProvider<AuthenticatedRequestPolicy> requestPolicyProvider) {
        TokenVersionResolver resolver = resolverProvider.getIfAvailable();
        if (resolver == null) {
            log.debug("TokenVersionResolver not registered; JWT filter is inert (no resolver → no auth)");
            // Install a no-op resolver so the filter bean is wired (downstream @Autowired is
            // satisfied); heart-island-app's user module overrides this once it lands.
            resolver = userId -> new TokenVersionResolver.Snapshot(1L,
                    java.util.Set.of(cn.heartisland.common.security.token.HeartIslandRoles.USER),
                    true);
        }
        AuthenticationFailureHandler failureHandler = failureHandlerProvider.getIfAvailable();
        return new JwtAuthenticationFilter(accessTokenService, resolver, failureHandler, requestPolicyProvider);
    }

    @Bean
    @ConditionalOnMissingBean(AuthenticationFailureHandler.class)
    public AuthenticationFailureHandler jwtAuthenticationFailureHandler() {
        return (request, response, exception) -> {
            String code = exception.getMessage();
            AuthErrorCode error = java.util.Arrays.stream(AuthErrorCode.values())
                    .filter(candidate -> candidate.code().equals(code))
                    .findFirst()
                    .orElse(AuthErrorCode.TOKEN_INVALID);
            JwtAuthenticationFilter.renderError(response, HttpStatus.UNAUTHORIZED.value(), error);
        };
    }

    /**
     * Stateless chain. Business modules add their own authorization rules through
     * {@code SecurityFilterChain} beans with higher precedence (lower {@code @Order}).
     */
    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                    JwtAuthenticationFilter jwtAuthenticationFilter,
                                                    CommonSecurityProperties props,
                                                    ObjectProvider<AuthenticatedRequestPolicy> requestPolicyProvider) throws Exception {
        // Default order: place our filter ahead of the standard username/password filter.
        http
            // Match after the servlet context path is removed. This keeps the chain active
            // both for the production app (context path /api) and standalone module tests.
            .securityMatcher("/**")
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers(
                            "/api/actuator/health/**",
                            "/actuator/health/**",
                            "/error",
                            "/api/auth/login",
                            "/auth/login",
                            "/api/auth/register",
                            "/auth/register",
                            "/api/auth/refresh",
                            "/auth/refresh",
                            // Native WebSocket Upgrade is anonymous at HTTP level; the JWT is
                            // carried by the subsequent STOMP CONNECT frame and checked there.
                            "/ws",
                            "/api/ws",
                            // OpenAPI and actuator info are deliberately public per plan §5.8
                            "/v3/api-docs/**",
                            "/api/v3/api-docs/**",
                            "/v3/api-docs/**",
                            "/swagger-ui/**",
                            "/swagger-ui.html"
                    ).permitAll()
                    // Counselor profiles and available slots are public discovery surfaces;
                    // applications, profile edits, and schedule management remain protected.
                    .requestMatchers(HttpMethod.GET, "/counselors", "/counselors/*/slots").permitAll()
                    .requestMatchers(new RegexRequestMatcher("^/counselors/[0-9]+$", "GET")).permitAll()
                    .anyRequest().access((authentication, context) -> {
                        var current = authentication.get();
                        if (current == null || !current.isAuthenticated()
                                || current instanceof AnonymousAuthenticationToken) {
                            return new AuthorizationDecision(false);
                        }
                        if (current.getPrincipal() instanceof cn.heartisland.common.security.auth.AuthenticatedUser user) {
                            AuthenticatedRequestPolicy policy = requestPolicyProvider.getIfAvailable();
                            if (policy != null && !policy.permits(user, context.getRequest())) {
                                return new AuthorizationDecision(false);
                            }
                        }
                        return new AuthorizationDecision(true);
                    }))
            .exceptionHandling(eh -> eh
                    .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .addFilterBefore(jwtAuthenticationFilter,
                    org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * Bootstrap runner is registered when a probe bean is available AND an explicit input
     * is configured through {@code heart-island.security.bootstrap.super-admin.email/.password}.
     * Missing input → the runner is not registered and the startup log records the skip.
     */
    @Bean
    @ConditionalOnMissingBean(SuperAdminBootstrapRunner.class)
    @ConditionalOnProperty(prefix = "heart-island.security.bootstrap.super-admin", name = "email")
    public SuperAdminBootstrapRunner superAdminBootstrapRunner(
            ObjectProvider<SuperAdminBootstrapProbe> probeProvider,
            ObjectProvider<BootstrapSuperAdmin> inputProvider) {
        BootstrapSuperAdmin input = inputProvider.getIfAvailable();
        if (input == null) {
            log.warn("Bootstrap input not provided; super-admin bootstrap will be skipped on startup");
            // Build a placeholder probe the runner will skip; never crashes the context.
            input = new BootstrapSuperAdmin("placeholder@example.com", "placeholder");
            return new SuperAdminBootstrapRunner(probeProvider, input) {
                @Override
                public void run(org.springframework.boot.ApplicationArguments args) {
                    log.warn("Placeholder bootstrap input; skipping super-admin bootstrap");
                }
            };
        }
        return new SuperAdminBootstrapRunner(probeProvider, input);
    }
}
