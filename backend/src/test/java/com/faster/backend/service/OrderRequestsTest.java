package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.ResponseEntity;

import com.faster.backend.entity.Order;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OrderRepository;

@ExtendWith(MockitoExtension.class)
class OrderRequestsTest {

    private static final String KEY = "order-request:9:abc";

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> values;
    @Mock
    private OrderRepository orders;

    private OrderRequests requests() {
        return new OrderRequests(redis, orders);
    }

    private static ResponseEntity<?> mustNotRun() {
        throw new AssertionError("a second order");
    }

    @Test
    void remembersTheOrderOfAKey() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(eq(KEY), any(), any(Duration.class))).thenReturn(true);

        requests().once(9L, "abc", () -> ResponseEntity.ok(Order.builder().id(7L).build()));

        verify(values).set(eq(KEY), eq("7"), any(Duration.class));
        verify(redis, never()).delete(KEY);
    }

    @Test
    void theSameKeyGivesTheSameOrder() {
        Order first = Order.builder().id(7L).build();
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(eq(KEY), any(), any(Duration.class))).thenReturn(false);
        when(values.get(KEY)).thenReturn("7");
        when(orders.findByIdWithDriver(7L)).thenReturn(Optional.of(first));

        assertEquals(first, requests().once(9L, "abc", OrderRequestsTest::mustNotRun).getBody());
    }

    @Test
    void aRequestInWorkIsNotStartedAgain() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(eq(KEY), any(), any(Duration.class))).thenReturn(false);
        when(values.get(KEY)).thenReturn("-");

        assertThrows(BusinessException.class,
                () -> requests().once(9L, "abc", OrderRequestsTest::mustNotRun));
    }

    @Test
    void aRefusedOrderMayBeTriedAgain() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(eq(KEY), any(), any(Duration.class))).thenReturn(true);

        assertThrows(BusinessException.class, () -> requests().once(9L, "abc", () -> {
            throw new BusinessException("This store is closed.");
        }));
        requests().once(9L, "abc", () -> ResponseEntity.badRequest().build());

        verify(redis, times(2)).delete(KEY);
    }

    @Test
    void anOlderAppWithoutAKeyStillOrders() {
        Order order = Order.builder().id(7L).build();
        assertEquals(order, requests().once(9L, null, () -> ResponseEntity.ok(order)).getBody());
        verifyNoInteractions(redis);
    }
}
