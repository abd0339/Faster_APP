package com.faster.backend.service;

import java.time.LocalDateTime;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.faster.backend.config.DispatchProperties;
import com.faster.backend.repository.OrderRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Closes orders that no driver took, so nobody waits for ever. */
@Slf4j
@Service
@RequiredArgsConstructor
public class UntakenOrders {

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final DispatchProperties properties;

    // Each order in its own transaction: one failure must not keep the rest.
    @Scheduled(fixedDelayString = "${dispatch.close-check-every-ms:60000}",
            initialDelayString = "${dispatch.close-check-every-ms:60000}")
    public void close() {
        LocalDateTime before = LocalDateTime.now().minusMinutes(properties.getCloseAfterMinutes());
        for (Long orderId : orderRepository.findUntaken(before)) {
            try {
                orderService.closeUntaken(orderId, before);
            } catch (RuntimeException e) {
                log.error("Closing untaken order {} failed: {}", orderId, e.getMessage());
            }
        }
    }
}
