package com.faster.backend.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

// The site must not say it is healthy while nobody can sign in.
class HealthControllerTest {

    private final JdbcTemplate database = mock(JdbcTemplate.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final HealthController controller = new HealthController(database, redis);

    private int statusAfterACheck() {
        controller.check();
        return controller.health().getStatusCode().value();
    }

    @Test
    void healthyOnlyAfterBothAnswered() {
        assertEquals(503, controller.health().getStatusCode().value());
        assertEquals(200, statusAfterACheck());
    }

    @Test
    void downWithoutTheDatabase_andUpAgainAfterwards() {
        doThrow(new CannotGetJdbcConnectionException("gone"))
                .when(database).queryForObject(anyString(), eq(Integer.class));
        assertEquals(503, statusAfterACheck());
        assertEquals(200, controller.live().getStatusCode().value());

        doReturn(1).when(database).queryForObject(anyString(), eq(Integer.class));
        assertEquals(200, statusAfterACheck());
    }

    @Test
    void downWithoutRedis() {
        doThrow(new RedisConnectionFailureException("gone"))
                .when(redis).execute(any(RedisCallback.class));
        assertEquals(503, statusAfterACheck());
    }

    // The check itself waits for a database that does not answer.
    @Test
    void downWhenTheLastCheckIsOld() {
        assertEquals(200, statusAfterACheck());
        ReflectionTestUtils.setField(controller, "goodAt", System.nanoTime() - 30_000_000_000L);
        assertEquals(503, controller.health().getStatusCode().value());
    }
}
