package com.faster.backend.service;

import com.faster.backend.entity.Order;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Makes one order out of one request, also when the app sends it again
 * because the answer was lost on the way.
 */
@Service
@RequiredArgsConstructor
public class OrderRequests {

    private static final String IN_WORK = "-";
    private static final Duration WORK_TIME = Duration.ofMinutes(1);
    private static final Duration REMEMBERED = Duration.ofMinutes(30);

    private final StringRedisTemplate redis;
    private final OrderRepository orders;

    /** Runs {@code create}, or gives back the order the same key already made. */
    public ResponseEntity<?> once(Long userId, String requestKey, Supplier<ResponseEntity<?>> create) {
        if (requestKey == null || requestKey.isBlank()) {
            return create.get(); // an older version of the app
        }
        String key = "order-request:" + userId + ":" + requestKey;
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, IN_WORK, WORK_TIME))) {
            return existing(key);
        }
        ResponseEntity<?> answer = null;
        try {
            answer = create.get();
            return answer;
        } finally {
            if (answer != null && answer.getBody() instanceof Order order) {
                redis.opsForValue().set(key, String.valueOf(order.getId()), REMEMBERED);
            } else {
                redis.delete(key); // refused: the same order may be tried again
            }
        }
    }

    private ResponseEntity<?> existing(String key) {
        String id = redis.opsForValue().get(key);
        if (id == null || id.equals(IN_WORK)) {
            throw new BusinessException(
                    "Your order is being placed. Please look in your orders in a moment.");
        }
        return ResponseEntity.of(orders.findByIdWithDriver(Long.valueOf(id)));
    }
}
