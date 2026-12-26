package com.faster.backend.controller;

import java.util.Map;

import org.springframework.data.redis.connection.RedisConnectionCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * GET /api/health: 200 when the app can work, so the database and Redis answer
 * too; else 503. Used by Docker, deploy.sh and the outside monitor.
 * GET /api/health/live: 200 as long as this program answers at all.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class HealthController {

    // The check itself hangs while the database does not answer.
    private static final long TOO_OLD_NANOS = 20_000_000_000L;

    private final JdbcTemplate database;
    private final StringRedisTemplate redis;

    private volatile boolean good;
    private volatile long goodAt;

    // Checked in the background: anybody may call the address below, so it
    // must not cost a database connection each time.
    @Scheduled(fixedDelay = 5000)
    public void check() {
        boolean before = good;
        try {
            database.queryForObject("SELECT 1", Integer.class);
            redis.execute((RedisCallback<String>) RedisConnectionCommands::ping);
            goodAt = System.nanoTime();
            good = true;
            if (!before) {
                log.info("The database and Redis answer");
            }
        } catch (RuntimeException e) {
            good = false;
            if (before) {
                log.error("The database or Redis does not answer: {}", e.getMessage());
            }
        }
    }

    @GetMapping("/api/health")
    public ResponseEntity<Map<String, String>> health() {
        boolean up = good && System.nanoTime() - goodAt < TOO_OLD_NANOS;
        return ResponseEntity.status(up ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("status", up ? "UP" : "DOWN", "service", "Faster Backend"));
    }

    @GetMapping("/api/health/live")
    public ResponseEntity<Map<String, String>> live() {
        return ResponseEntity.ok(Map.of("status", "UP"));
    }
}
