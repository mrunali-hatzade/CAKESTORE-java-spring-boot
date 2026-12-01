package com.cakeplatform.api.security.ratelimit;

import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Configures the Lettuce Redis connection and Bucket4j ProxyManager for distributed rate limiting.
 * Enforces fail-fast startup when app.rate-limit.require-redis=true (production),
 * while allowing clean fallback to in-memory mode in local dev/test when Redis is absent.
 */
@Configuration
@Slf4j
public class RedisRateLimitConfig {

    private RedisClient redisClient;
    private StatefulRedisConnection<String, byte[]> connection;

    @Bean
    public ProxyManager<String> bucket4jProxyManager(
            RateLimitProperties properties,
            @Value("${spring.data.redis.host:}") String host,
            @Value("${spring.data.redis.port:6379}") int port,
            @Value("${spring.data.redis.password:}") String password,
            @Value("${spring.data.redis.database:0}") int database,
            @Value("${spring.data.redis.ssl.enabled:false}") boolean sslEnabled,
            @Value("${spring.data.redis.timeout:2000ms}") Duration timeout
    ) {
        if (!properties.isEnabled() || "in-memory".equalsIgnoreCase(properties.getMode())) {
            log.info("Rate limiting running in {} mode; Redis ProxyManager not initialized.", properties.getMode());
            return null;
        }

        if (host == null || host.isBlank()) {
            if (properties.isRequireRedis() || "redis".equalsIgnoreCase(properties.getMode())) {
                throw new IllegalStateException("Redis host is required when app.rate-limit.mode=redis or require-redis=true");
            }
            log.info("No Redis host configured; rate limiting will use in-memory backend.");
            return null;
        }

        try {
            RedisURI.Builder uriBuilder = RedisURI.builder()
                    .withHost(host.trim())
                    .withPort(port)
                    .withDatabase(database)
                    .withSsl(sslEnabled)
                    .withTimeout(timeout != null ? timeout : Duration.ofSeconds(2));

            if (password != null && !password.isBlank()) {
                uriBuilder.withPassword(password.toCharArray());
            }

            RedisURI redisUri = uriBuilder.build();
            this.redisClient = RedisClient.create(redisUri);
            this.redisClient.setOptions(ClientOptions.builder()
                    .autoReconnect(true)
                    .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                    .socketOptions(SocketOptions.builder()
                            .connectTimeout(Duration.ofMillis(1000))
                            .build())
                    .timeoutOptions(TimeoutOptions.enabled(Duration.ofMillis(1000)))
                    .build());
            this.connection = this.redisClient.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));

            // Verify connectivity on startup
            String pong = this.connection.sync().ping();
            log.info("Connected to Redis for distributed rate limiting (host={}, port={}, ssl={}, ping={}).",
                    host, port, sslEnabled, pong);

            return LettuceBasedProxyManager.builderFor(this.connection)
                    .withExpirationStrategy(
                            ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10))
                    )
                    .build();
        } catch (RuntimeException ex) {
            closeResources();
            if (properties.isRequireRedis() || "redis".equalsIgnoreCase(properties.getMode())) {
                throw new IllegalStateException(
                        "Failed to initialize required Redis distributed rate-limiting backend (host=" + host + ", port=" + port + ")",
                        ex);
            }
            log.warn("Redis unavailable during startup (host={}, port={}); falling back to in-memory rate limiting in '{}' mode: {}",
                    host, port, properties.getMode(), ex.getMessage());
            return null;
        }
    }

    @PreDestroy
    public void closeResources() {
        if (connection != null) {
            try {
                connection.close();
            } catch (Exception ignored) {
            }
            connection = null;
        }
        if (redisClient != null) {
            try {
                redisClient.shutdown();
            } catch (Exception ignored) {
            }
            redisClient = null;
        }
    }
}
