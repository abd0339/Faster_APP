package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Full-codebase review fix round (2026-11) — covers the lost-update races
 * on cancelOrderByCustomer/disputeOrder (a stale-snapshot save() could
 * silently overwrite a concurrent acceptOrder's commit), the stock-restore
 * gap on cancellation (ItemService.releaseStock had no caller anywhere),
 * disputeOrder's notification blackout (no /topic/order/{id} broadcast, no
 * push — a total blackout for MOBILITY orders, which never have a
 * merchant), and AdminService.resolveDispute bypassing OrderService's
 * state machine entirely (no commission recorded, no broadcast).
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceDisputeAndCancelTest {

    private final com.faster.backend.service.DispatchService dispatchService =
            org.mockito.Mockito.mock(com.faster.backend.service.DispatchService.class);

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private LocationService locationService;

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @Mock
    private LedgerService ledgerService;

    @Mock
    private CommunicationService communicationService;

    @Mock
    private PricingService pricingService;

    @Mock
    private PushNotificationService pushNotificationService;

    private OrderService orderService;

    private static final long ORDER_ID = 99L;
    private static final long CUSTOMER_ID = 1L;
    private static final long DRIVER_ID = 2L;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(
                orderRepository, userRepository, locationService,
                messagingTemplate, ledgerService, communicationService,
                pricingService, pushNotificationService, dispatchService, new com.faster.backend.config.DispatchProperties(),
                org.mockito.Mockito.mock(com.faster.backend.service.MessageLimitService.class),
                org.mockito.Mockito.mock(StoreScheduleService.class));
    }

    private User customer() {
        return User.builder().id(CUSTOMER_ID).build();
    }

    // No driver yet: the state in which a customer can cancel.
    private Order pendingOrder() {
        return Order.builder()
                .id(ORDER_ID)
                .status(Order.OrderStatus.PENDING)
                .customer(customer())
                .createdAt(LocalDateTime.now().minusMinutes(15))
                .build();
    }

    // ───────────────────── cancelOrderByCustomer ─────────────────────

    // At once, after 9 minutes and after an hour: only the driver counts.
    @Test
    void cancelOrderByCustomer_worksAnyTimeBeforeADriverAccepts() {
        when(orderRepository.cancelIfPending(anyLong(), any())).thenReturn(1);
        for (int minutes : new int[] {0, 9, 11, 60}) {
            Order order = pendingOrder();
            order.setCreatedAt(LocalDateTime.now().minusMinutes(minutes));
            when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

            assertEquals(Order.OrderStatus.CANCELLED,
                    orderService.cancelOrderByCustomer(ORDER_ID, CUSTOMER_ID).getStatus());
        }
    }

    @Test
    void cancelOrderByCustomer_throwsWhenConcurrentAcceptWinsTheRace() {
        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(pendingOrder()));
        // Simulates a driver's acceptOrder committing ACCEPTED between this
        // method's read above and its atomic write below — the atomic
        // UPDATE's WHERE status='PENDING' guard matches zero rows.
        when(orderRepository.cancelIfPending(eq(ORDER_ID), any())).thenReturn(0);

        assertThrows(BusinessException.class,
                () -> orderService.cancelOrderByCustomer(ORDER_ID, CUSTOMER_ID));

        verify(pricingService, never()).restoreStockForOrder(anyLong());
    }

    @Test
    void cancelOrderByCustomer_restoresStockOnSuccess() {
        Order pending = pendingOrder();

        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(pending));
        when(orderRepository.cancelIfPending(eq(ORDER_ID), any())).thenReturn(1);

        Order result = orderService.cancelOrderByCustomer(ORDER_ID, CUSTOMER_ID);

        // FIX regression: this used to come back from a stale re-read
        // (see OrderService.cancelOrderByCustomer's own comment) and would
        // still report PENDING here even though the DB row was correctly
        // CANCELLED.
        assertEquals(Order.OrderStatus.CANCELLED, result.getStatus());
        verify(pricingService, times(1)).restoreStockForOrder(ORDER_ID);
    }

    // ───────────────────────── disputeOrder ──────────────────────────

    @Test
    void disputeOrder_throwsWhenConcurrentChangeWinsTheRace() {
        when(orderRepository.findByIdWithDriver(ORDER_ID))
                .thenReturn(Optional.of(takenOrder(Order.OrderStatus.ACCEPTED)));
        when(orderRepository.disputeIfNotTerminal(eq(ORDER_ID), any(), any()))
                .thenReturn(0);

        assertThrows(BusinessException.class,
                () -> orderService.disputeOrder(ORDER_ID, "never arrived", CUSTOMER_ID));
    }

    @Test
    void disputeOrder_broadcastsToOrderTopicAndNotifiesDriver() {
        // FIX regression: a MOBILITY order has no merchant at all — before
        // this fix, disputing one produced zero broadcast to /topic/order
        // and zero push to either party, since the old code only ever
        // messaged /topic/merchant/{id} (guarded on merchant != null) and
        // /topic/admin/disputes.
        User driver = User.builder().id(DRIVER_ID).build();
        Order pending = Order.builder()
                .id(ORDER_ID)
                .status(Order.OrderStatus.ACCEPTED)
                .customer(customer())
                .driver(driver)
                .trackingCode("FST-TEST")
                .build();

        when(orderRepository.findByIdWithDriver(ORDER_ID))
                .thenReturn(Optional.of(pending));
        when(orderRepository.disputeIfNotTerminal(eq(ORDER_ID), any(), any()))
                .thenReturn(1);

        orderService.disputeOrder(ORDER_ID, "never arrived", DRIVER_ID);

        verify(messagingTemplate, times(1))
                .convertAndSend(eq("/topic/order/" + ORDER_ID), any(Object.class));
        verify(messagingTemplate, times(1))
                .convertAndSend(eq("/topic/admin/disputes"), any(Object.class));
        verify(pushNotificationService, times(1))
                .sendToUser(eq(CUSTOMER_ID), any(), any(), any());
        verify(pushNotificationService, times(1))
                .sendToUser(eq(DRIVER_ID), any(), any(), any());
    }

    private Order takenOrder(Order.OrderStatus status) {
        Order order = pendingOrder();
        order.setTrackingCode("FST-TEST");
        order.setStatus(status);
        order.setDriver(User.builder().id(DRIVER_ID).build());
        return order;
    }

    // It would never end: nobody is told to deliver a disputed order.
    @Test
    void anOrderWithoutADriverIsCancelledInsteadOfDisputed() {
        when(orderRepository.findByIdWithDriver(ORDER_ID)).thenReturn(Optional.of(pendingOrder()));
        BusinessException e = assertThrows(BusinessException.class,
                () -> orderService.disputeOrder(ORDER_ID, "Too slow", CUSTOMER_ID));
        assertTrue(e.getMessage().contains("cancel"));
        verify(orderRepository, never()).disputeIfNotTerminal(any(), any(), any());
    }

    @Test
    void aProblemCanBeReportedForThreeDaysAfterTheDelivery() {
        Order order = takenOrder(Order.OrderStatus.DELIVERED);
        when(orderRepository.findByIdWithDriver(ORDER_ID)).thenReturn(Optional.of(order));

        order.setDeliveredAt(LocalDateTime.now().minusDays(3).minusMinutes(1));
        assertThrows(BusinessException.class,
                () -> orderService.disputeOrder(ORDER_ID, "Broken", CUSTOMER_ID));
        verify(orderRepository, never()).disputeIfNotTerminal(any(), any(), any());

        order.setDeliveredAt(LocalDateTime.now().minusDays(2));
        when(orderRepository.disputeIfNotTerminal(eq(ORDER_ID), any(), any())).thenReturn(1);
        assertEquals(Order.OrderStatus.DISPUTED,
                orderService.disputeOrder(ORDER_ID, "Broken", CUSTOMER_ID).getStatus());
    }

    // ───────────────────── whom the driver can call ──────────────────

    // As Spring sends it to the apps.
    private static final ObjectMapper JSON = Jackson2ObjectMapperBuilder.json().build();

    @Test
    void theDriverSeesTheNumbersOnlyDuringTheDelivery() throws Exception {
        Order order = takenOrder(Order.OrderStatus.PICKED_UP);
        order.setCustomer(User.builder().id(CUSTOMER_ID).fullName("Rana Khalil")
                .phone("+96170000001").build());
        order.setOfflineCustomerPhone("+96170000002");
        when(orderRepository.findOfDriver(eq(DRIVER_ID), eq(Long.MAX_VALUE), any()))
                .thenReturn(List.of(order));
        when(pricingService.attachItems(any())).thenAnswer(call -> call.getArgument(0));

        JsonNode now = JSON.valueToTree(orderService.getDriverOrders(DRIVER_ID, Long.MAX_VALUE, 50).get(0));
        assertEquals("Rana", now.get("customerName").asText());
        assertEquals("+96170000001", now.get("customerPhone").asText());
        assertEquals("+96170000002", now.get("offlineCustomerPhone").asText());

        order.setStatus(Order.OrderStatus.DELIVERED);
        String later = JSON.writeValueAsString(orderService.getDriverOrders(DRIVER_ID, Long.MAX_VALUE, 50).get(0));
        assertFalse(later.contains("+9617000000"), later);
        assertFalse(later.contains("Rana"), later);
        // Only hidden, not removed from the order.
        assertEquals("+96170000002", order.getOfflineCustomerPhone());
    }

    // The store and the customer get the same order without it.
    @Test
    void nobodyElseGetsTheCustomersNumber() throws Exception {
        Order order = takenOrder(Order.OrderStatus.PICKED_UP);
        order.setCustomer(User.builder().id(CUSTOMER_ID).fullName("Rana Khalil")
                .phone("+96170000001").build());
        assertFalse(JSON
                .writeValueAsString(order).contains("+96170000001"));
    }

    // ──────────────────────── resolveDispute ─────────────────────────

    @Test
    void resolveDispute_rejectsAnyResolutionOtherThanDeliveredOrCancelled() {
        assertThrows(BusinessException.class,
                () -> orderService.resolveDispute(ORDER_ID, Order.OrderStatus.PENDING));
        assertThrows(BusinessException.class,
                () -> orderService.resolveDispute(ORDER_ID, Order.OrderStatus.ACCEPTED));

        verify(orderRepository, never()).resolveIfDisputed(anyLong(), any(), any());
    }

    @Test
    void resolveDispute_throwsWhenOrderIsNotDisputed() {
        when(orderRepository.resolveIfDisputed(
                eq(ORDER_ID), eq(Order.OrderStatus.DELIVERED), any()))
                .thenReturn(0);

        assertThrows(BusinessException.class,
                () -> orderService.resolveDispute(ORDER_ID, Order.OrderStatus.DELIVERED));

        verify(ledgerService, never()).recordDriverCommission(any());
    }

    @Test
    void resolveDispute_toDelivered_recordsDriverCommission() {
        User driver = User.builder().id(DRIVER_ID).build();
        Order disputed = Order.builder()
                .id(ORDER_ID)
                .status(Order.OrderStatus.DISPUTED)
                .customer(customer())
                .driver(driver)
                .trackingCode("FST-TEST")
                .build();

        when(orderRepository.resolveIfDisputed(
                eq(ORDER_ID), eq(Order.OrderStatus.DELIVERED), any()))
                .thenReturn(1);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(disputed));
        when(orderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        orderService.resolveDispute(ORDER_ID, Order.OrderStatus.DELIVERED);

        verify(ledgerService, times(1)).recordDriverCommission(any());
        verify(pricingService, never()).restoreStockForOrder(anyLong());
    }

    @Test
    void resolveDispute_toCancelled_restoresStockNotCommission() {
        Order disputed = Order.builder()
                .id(ORDER_ID)
                .status(Order.OrderStatus.DISPUTED)
                .customer(customer())
                .trackingCode("FST-TEST")
                .build();

        when(orderRepository.resolveIfDisputed(
                eq(ORDER_ID), eq(Order.OrderStatus.CANCELLED), any()))
                .thenReturn(1);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(disputed));

        orderService.resolveDispute(ORDER_ID, Order.OrderStatus.CANCELLED);

        verify(pricingService, times(1)).restoreStockForOrder(ORDER_ID);
        verify(ledgerService, never()).recordDriverCommission(any());
        verify(ledgerService, times(1)).refundCommissions(disputed);
    }

    @Test
    void resolveDispute_toDelivered_keepsTheOriginalDeliveryTime() {
        LocalDateTime delivered = LocalDateTime.now().minusDays(3);
        Order disputed = Order.builder()
                .id(ORDER_ID).status(Order.OrderStatus.DISPUTED)
                .trackingCode("FST-TEST").deliveredAt(delivered).build();
        when(orderRepository.resolveIfDisputed(
                eq(ORDER_ID), eq(Order.OrderStatus.DELIVERED), any())).thenReturn(1);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(disputed));
        when(orderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertEquals(delivered, orderService.resolveDispute(
                ORDER_ID, Order.OrderStatus.DELIVERED).getDeliveredAt());
    }
}
