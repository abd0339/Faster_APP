package com.faster.backend.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Consumer;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.faster.backend.config.DispatchProperties;
import com.faster.backend.repository.OrderRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Closes orders that no driver took, so nobody waits for ever. One that the
 * store has already prepared gets more time, and support is told first.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UntakenOrders {

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final DispatchProperties properties;
    private final AdminAlerts adminAlerts;

    // Each order in its own transaction: one failure must not keep the rest.
    @Scheduled(fixedDelayString = "${dispatch.close-check-every-ms:60000}",
            initialDelayString = "${dispatch.close-check-every-ms:60000}")
    public void close() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime before = now.minusMinutes(properties.getCloseAfterMinutes());
        LocalDateTime preparedBefore = now.minusMinutes(properties.getClosePreparedAfterMinutes());
        each(orderRepository.findUntaken(before), id -> orderService.closeUntaken(id, before));
        each(orderRepository.findPreparedUntaken(preparedBefore),
                id -> orderService.closeUntaken(id, preparedBefore));
        each(orderRepository.findPreparedUntaken(before), id -> warn(id, before));
    }

    private void warn(Long orderId, LocalDateTime before) {
        orderService.warnNoDriver(orderId, before).ifPresent(trackingCode -> adminAlerts.send(
                "Faster: no driver for a prepared order",
                "The store has prepared order " + trackingCode + ", its driver left, and no other driver"
                        + " took it for " + properties.getCloseAfterMinutes() + " minutes. Please call the"
                        + " store and the customer. The search goes on; the order is closed after "
                        + properties.getClosePreparedAfterMinutes() + " minutes without a driver."));
    }

    private static void each(List<Long> orderIds, Consumer<Long> action) {
        for (Long orderId : orderIds) {
            try {
                action.accept(orderId);
            } catch (RuntimeException e) {
                log.error("Untaken order {} could not be handled: {}", orderId, e.getMessage());
            }
        }
    }
}
