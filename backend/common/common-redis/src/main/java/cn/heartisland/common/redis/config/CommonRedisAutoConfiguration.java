package cn.heartisland.common.redis.config;

import cn.heartisland.common.redis.lock.DistributedLock;
import cn.heartisland.common.redis.lock.FallbackDistributedLock;
import cn.heartisland.common.redis.lock.LocalMutexLock;
import cn.heartisland.common.redis.lock.RedisDistributedLock;
import cn.heartisland.common.redis.ratelimit.FallbackRateLimiter;
import cn.heartisland.common.redis.ratelimit.LocalTokenBucketRateLimiter;
import cn.heartisland.common.redis.ratelimit.RateLimiter;
import cn.heartisland.common.redis.ratelimit.RedisRateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Auto-configuration exposed through
 * {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}.
 *
 * <p>{@code @AutoConfigureBefore(RedisAutoConfiguration.class)} would have been the natural
 * position, but our beans depend on {@link StringRedisTemplate}, which itself depends on
 * the connection factory Spring Boot auto-configures. We declare the dependency through
 * {@code @AutoConfigureAfter} on Spring's own auto-configuration (via class name since
 * common-redis intentionally does not pull the Boot web starter) and a runtime overlay in
 * the {@link RateLimiter}/{@link DistributedLock} beans:
 * <ul>
 *   <li>Primary implementations ({@link RedisRateLimiter}, {@link RedisDistributedLock})
 *       wrap a {@link StringRedisTemplate}.</li>
 *   <li>If {@code fallback-enabled=true} (the default) we compose a
 *       {@link FallbackRateLimiter}/{@link FallbackDistributedLock}; otherwise the primary
 *       is wired directly so a Redis outage surfaces as a connection failure.</li>
 *   <li>If Spring Boot's RedisAutoConfiguration is absent (no {@link RedisConnectionFactory}
 *       on the classpath) we still expose the local-only implementations so downstream
 *       business modules always see the {@link RateLimiter}/{@link DistributedLock} beans.</li>
 * </ul>
 */
@AutoConfiguration
@AutoConfigureAfter(name = "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration")
@ConditionalOnClass({StringRedisTemplate.class, RedisConnectionFactory.class})
@EnableConfigurationProperties(CommonRedisProperties.class)
public class CommonRedisAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CommonRedisAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(RateLimiter.class)
    public RateLimiter heartIslandRateLimiter(StringRedisTemplate redisTemplate,
                                               CommonRedisProperties props) {
        RedisRateLimiter primary = new RedisRateLimiter(redisTemplate);
        if (!props.isFallbackEnabled()) {
            log.info("heart-island.redis.fallback-enabled=false; wiring Redis-only rate limiter");
            return primary;
        }
        LocalTokenBucketRateLimiter fallback =
                new LocalTokenBucketRateLimiter(props.getLocalRateLimitMaxEntries());
        return new FallbackRateLimiter(primary, fallback,
                props.getFailThreshold(), props.getFallbackCoolDown());
    }

    @Bean
    @ConditionalOnMissingBean(DistributedLock.class)
    public DistributedLock heartIslandDistributedLock(StringRedisTemplate redisTemplate,
                                                       CommonRedisProperties props) {
        RedisDistributedLock primary = new RedisDistributedLock(redisTemplate);
        if (!props.isFallbackEnabled()) {
            log.info("heart-island.redis.fallback-enabled=false; wiring Redis-only distributed lock");
            return primary;
        }
        LocalMutexLock fallback = new LocalMutexLock(props.getLocalLockMaxEntries());
        return new FallbackDistributedLock(primary, fallback,
                props.getFailThreshold(), props.getFallbackCoolDown());
    }
}