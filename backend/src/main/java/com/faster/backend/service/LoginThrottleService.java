package com.faster.backend.service;

import com.faster.backend.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Locks an account for a while after too many wrong passwords.
 *
 * Mobile carriers in Lebanon put many phones behind one IP address, so the
 * per-IP limit in nginx has to stay loose. This per-account limit is what
 * stops someone guessing one person's password from many addresses.
 *
 * If Redis is down, login still works (nginx still limits per IP).
 */
@Slf4j
@Service
public class LoginThrottleService {

    private static final String PREFIX = "login:fail:";

    private final StringRedisTemplate redis;
    private final int maxFailures;
    private final Duration lockTime;

    public LoginThrottleService(StringRedisTemplate redis,
            @Value("${app.login.max-failures:10}") int maxFailures,
            @Value("${app.login.lock-minutes:15}") long lockMinutes) {
        this.redis = redis;
        this.maxFailures = maxFailures;
        this.lockTime = Duration.ofMinutes(lockMinutes);
    }

    /** Throws if the account is locked. Call before checking the password. */
    public void checkNotLocked(Long userId) {
        String count;
        try {
            count = redis.opsForValue().get(PREFIX + userId);
        } catch (Exception e) {
            log.error("Login throttle unavailable: {}", e.getMessage());
            return;
        }
        if (count != null && Long.parseLong(count) >= maxFailures) {
            throw new BusinessException(lockedMessage());
        }
    }

    /** Counts a wrong password. Returns true if the account is now locked. */
    public boolean recordFailure(Long userId) {
        try {
            String key = PREFIX + userId;
            Long count = redis.opsForValue().increment(key);
            // Also when the key has no expiry (-1), so a lost EXPIRE can
            // never lock the account forever.
            if (count != null && (count == 1
                    || Long.valueOf(-1L).equals(redis.getExpire(key)))) {
                redis.expire(key, lockTime);
            }
            if (count != null && count >= maxFailures) {
                log.warn("Login locked for user {} after {} wrong passwords", userId, count);
                return true;
            }
        } catch (Exception e) {
            log.error("Login throttle unavailable: {}", e.getMessage());
        }
        return false;
    }

    /** Forgets wrong passwords after a good login or a password reset. */
    public void clear(Long userId) {
        try {
            redis.delete(PREFIX + userId);
        } catch (Exception e) {
            log.error("Could not clear login throttle for user {}: {}", userId, e.getMessage());
        }
    }

    public String lockedMessage() {
        return "Too many wrong passwords. Please wait " + lockTime.toMinutes()
                + " minutes, or reset your password.";
    }
}
