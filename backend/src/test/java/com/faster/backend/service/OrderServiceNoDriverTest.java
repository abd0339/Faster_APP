package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.faster.backend.config.DispatchProperties;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.Order.OrderStatus;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

/** A driver who leaves an order, and an order that nobody takes. */
@ExtendWith(MockitoExtension.class)
class OrderServiceNoDriverTest {

    @Mock private OrderRepository orderRepository;
    @Mock private UserRepository userRepository;
    @Mock private LocationService locationService;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private LedgerService ledgerService;
    @Mock private CommunicationService communicationService;
    @Mock private PricingService pricingService;
    @Mock private PushNotificationService push;
    @Mock private DispatchService dispatchService;
    @Spy private DispatchProperties dispatchProperties;
    @Mock private MessageLimitService messageLimits;
    @Mock private StoreScheduleService storeSchedule;
    @InjectMocks private OrderService orderService;

    private final LocalDateTime now = LocalDateTime.now();

    private Order order(OrderStatus status) {
        Order order = Order.builder().id(9L).trackingCode("FST-TEST").status(status)
                .customer(User.builder().id(2L).build())
                .merchant(User.builder().id(3L).build())
                .driver(status == OrderStatus.PENDING ? null : User.builder().id(5L).build())
                .totalPrice(BigDecimal.TEN).deliveryFee(BigDecimal.ONE)
                .pickupLat(33.9).pickupLng(35.5).appliedOfferId(4L)
                .offlineCustomerPhone("+96170000001")
                .updatedAt(now.minusMinutes(61)).build();
        when(orderRepository.findById(9L)).thenReturn(Optional.of(order));
        return order;
    }

    // ─── A driver leaves ──────────────────────────────

    @Test
    void whenADriverLeavesTheSearchStartsAgain() {
        order(OrderStatus.READY_FOR_PICKUP);
        when(orderRepository.releaseToSearch(eq(9L), eq(5L), any())).thenReturn(1);

        Order after = orderService.updateStatus(9L, OrderStatus.CANCELLED, 5L, "Flat tyre");

        assertEquals(OrderStatus.PENDING, after.getStatus());
        assertNull(after.getDriver());
        assertNull(after.getCancelReason());
        verify(locationService).clearBusy(5L);
        verify(dispatchService).searchAgain(argThat(offer -> offer.orderId() == 9L), eq(5L));
        verify(push).sendToUser(eq(2L), anyString(), contains("another driver"), any());
        verify(push).sendToUser(eq(3L), anyString(), contains("another driver"), any());
        // It still needs its items.
        verifyNoInteractions(pricingService);
    }

    @Test
    void anOrderThatMovedOnMeanwhileIsNotTouched() {
        order(OrderStatus.ACCEPTED);
        when(orderRepository.releaseToSearch(eq(9L), eq(5L), any())).thenReturn(0);
        assertThrows(BusinessException.class,
                () -> orderService.updateStatus(9L, OrderStatus.CANCELLED, 5L, null));
        verifyNoInteractions(dispatchService, push);
    }

    @Test
    void aStoreThatCancelsEndsTheOrderAndTheRecipientIsTold() {
        Order order = order(OrderStatus.ACCEPTED);
        when(orderRepository.transitionStatus(eq(9L), any(), any(), any())).thenReturn(1);
        when(orderRepository.save(order)).thenReturn(order);

        assertEquals(OrderStatus.CANCELLED,
                orderService.updateStatus(9L, OrderStatus.CANCELLED, 3L, "Sold out").getStatus());
        verify(communicationService).sendOrderCancelledNotification(order);
        verify(dispatchService, never()).searchAgain(any(), anyLong());
    }

    @Test
    void aCustomerWhoCancelsInTimeAlsoTellsTheRecipient() {
        Order order = order(OrderStatus.PENDING);
        when(orderRepository.cancelIfPending(eq(9L), any())).thenReturn(1);
        orderService.cancelOrderByCustomer(9L, 2L);
        verify(communicationService).sendOrderCancelledNotification(order);
    }

    // The store has made the food and its driver left.
    @Test
    void preparedFoodIsNotCancelledByTheCustomer() {
        order(OrderStatus.PENDING).setStoreStartedAt(now);
        assertTrue(assertThrows(BusinessException.class,
                () -> orderService.cancelOrderByCustomer(9L, 2L))
                .getMessage().contains("already prepared"));
        verify(orderRepository, never()).cancelIfPending(anyLong(), any());
        verifyNoInteractions(pricingService);
    }

    @Test
    void bothSidesAreToldOnceThatNoDriverComes() {
        order(OrderStatus.PENDING);
        when(orderRepository.noteNoDriverAlert(eq(9L), eq(now), any())).thenReturn(1);
        assertEquals(Optional.of("FST-TEST"), orderService.warnNoDriver(9L, now));
        verify(push).sendToUser(eq(2L), anyString(), contains("keep looking"), any());
        verify(push).sendToUser(eq(3L), anyString(), contains("keep looking"), any());
    }

    // ─── Nobody takes it ──────────────────────────────

    @Test
    void anOrderNobodyTakesIsClosedAndEverybodyHearsIt() {
        Order order = order(OrderStatus.PENDING);
        when(orderRepository.closeIfUntaken(eq(9L), anyString(), eq(now), any())).thenReturn(1);

        orderService.closeUntaken(9L, now);

        verify(pricingService).restoreStockForOrder(9L);
        verify(pricingService).releaseOffer(4L);
        verify(dispatchService).stop(9L);
        verify(push).sendToUser(eq(2L), anyString(), contains("No driver"), any());
        verify(push).sendToUser(eq(3L), anyString(), contains("No driver"), any());
        verify(messagingTemplate).convertAndSend(eq("/topic/order/9"), any(Object.class));
        verify(communicationService).sendOrderCancelledNotification(order);
    }

    @Test
    void anOrderTakenAtTheLastMomentStays() {
        order(OrderStatus.PENDING);
        when(orderRepository.closeIfUntaken(eq(9L), anyString(), eq(now), any())).thenReturn(0);
        orderService.closeUntaken(9L, now);
        verifyNoInteractions(pricingService, dispatchService, push, communicationService);
    }

    // From before this rule existed: nobody wants a message about it now.
    @Test
    void anOrderForgottenForDaysIsClosedQuietly() {
        order(OrderStatus.PENDING).setUpdatedAt(now.minusDays(3));
        when(orderRepository.closeIfUntaken(eq(9L), anyString(), eq(now), any())).thenReturn(1);
        orderService.closeUntaken(9L, now);
        verify(pricingService).restoreStockForOrder(9L);
        verifyNoInteractions(push, communicationService);
    }
}
