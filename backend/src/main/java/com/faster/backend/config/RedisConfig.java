package com.faster.backend.config;

import com.faster.backend.dto.PublicMenuDTO;
import com.faster.backend.service.MenuCacheService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;

@Slf4j
@Configuration
@EnableCaching
public class RedisConfig implements CachingConfigurer {

    // ─── If Redis fails, serve from the database ─────
    // Without this, a Redis hiccup made every cached endpoint (the store
    // menu) fail. A failed read now counts as a miss, so the data comes
    // from the database; a failed write or delete is only logged (cache
    // entries expire after 5 minutes anyway).
    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
                log.warn("Cache read failed ({}::{}), using the database: {}", cache.getName(), key, e.getMessage());
            }

            @Override
            public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
                log.warn("Cache write failed ({}::{}): {}", cache.getName(), key, e.getMessage());
            }

            @Override
            public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
                log.error("Cache delete failed ({}::{}); old data may show for up to 5 minutes: {}",
                        cache.getName(), key, e.getMessage());
            }

            @Override
            public void handleCacheClearError(RuntimeException e, Cache cache) {
                log.error("Cache clear failed ({}); old data may show for up to 5 minutes: {}",
                        cache.getName(), e.getMessage());
            }
        };
    }

    // ─── Counters and other simple values ────────────
    private GenericJacksonJsonRedisSerializer redisSerializer() {
        return new GenericJacksonJsonRedisSerializer(new ObjectMapper());
    }

    // ─── Store menu: a typed list, so it comes back as menu objects ──
    static JacksonJsonRedisSerializer<List<PublicMenuDTO.CategoryDTO>> menuSerializer() {
        ObjectMapper mapper = new ObjectMapper();
        JavaType type = mapper.getTypeFactory()
                .constructCollectionType(List.class, PublicMenuDTO.CategoryDTO.class);
        return new JacksonJsonRedisSerializer<>(mapper, type);
    }

    // ─── General purpose Redis template ──────────────
    @Bean
    public RedisTemplate<String, Object> redisTemplate(
            RedisConnectionFactory factory) {

        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);

        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(redisSerializer());
        template.setHashValueSerializer(redisSerializer());

        template.afterPropertiesSet();
        return template;
    }

    // ─── Cache Manager (for @Cacheable annotations) ──
    @Bean
    public RedisCacheManager cacheManager(
            RedisConnectionFactory factory) {

        RedisCacheConfiguration config = RedisCacheConfiguration
                .defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(5))
                .serializeKeysWith(
                    RedisSerializationContext.SerializationPair
                        .fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(
                    RedisSerializationContext.SerializationPair
                        .fromSerializer(redisSerializer()));

        return RedisCacheManager.builder(factory)
                .cacheDefaults(config)
                .withCacheConfiguration(MenuCacheService.CACHE, config
                        .serializeValuesWith(RedisSerializationContext.SerializationPair
                                .fromSerializer(menuSerializer())))
                .build();
    }
}