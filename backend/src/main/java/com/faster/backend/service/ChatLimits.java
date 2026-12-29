package com.faster.backend.service;

import java.time.Duration;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import com.faster.backend.exception.BusinessException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Keeps one person from flooding another with messages. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatLimits {

    private static final String PREFIX = "chat:limit:";

    private final StringRedisTemplate redis;

    /** Counts one more within the window and refuses the one too many. */
    void check(String what, int max, Duration window, String message) {
        Long count;
        try {
            count = redis.opsForValue().increment(PREFIX + what);
            // Also when an earlier expiry was lost: it would count for ever.
            if (count != null && (count == 1 || Long.valueOf(-1).equals(redis.getExpire(PREFIX + what)))) {
                redis.expire(PREFIX + what, window);
            }
        } catch (RuntimeException e) {
            // A message at the door matters more than the limit.
            log.warn("Chat limit could not be counted: {}", e.getMessage());
            return;
        }
        if (count != null && count > max) {
            throw new BusinessException(message);
        }
    }
}
