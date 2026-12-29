package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.Order.OrderStatus;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class OrderServiceUpdateStatusTest {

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

    @BeforeEach
    void setUp() {
        orderService = new OrderService(
                orderRepository, userRepository, locationService,
                messagingTemplate, ledgerService, communicationService,
                pricingService, pushNotificationService, dispatchService, new com.faster.backend.config.DispatchProperties(),
                org.mockito.Mockito.mock(com.faster.backend.service.MessageLimitService.class),
                org.mockito.Mockito.mock(StoreScheduleService.class));
    }

    private Order order(OrderStatus status) {
        return Order.builder().id(9L).trackingCode("FST-TEST").status(status)
                .merchant(User.builder().id(3L).build())
                .driver(User.builder().id(5L).build())
                .build();
    }

    @Test
    void losingARaceChangesNothing() {
        when(orderRepository.findById(9L)).thenReturn(Optional.of(order(OrderStatus.PENDING)));
        when(orderRepository.transitionStatus(
                eq(9L), eq(OrderStatus.PENDING), eq(OrderStatus.CANCELLED), any())).thenReturn(0);

        assertThrows(BusinessException.class,
                () -> orderService.updateStatus(9L, OrderStatus.CANCELLED, 3L, null));

        verify(orderRepository, never()).save(any());
        verifyNoInteractions(pricingService, messagingTemplate);
    }

    @Test
    void deliveryRecordsTheTimeAndTheCommission() {
        when(orderRepository.findById(9L)).thenReturn(Optional.of(order(OrderStatus.PICKED_UP)));
        when(orderRepository.transitionStatus(
                eq(9L), eq(OrderStatus.PICKED_UP), eq(OrderStatus.DELIVERED), any())).thenReturn(1);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        Order saved = orderService.updateStatus(9L, OrderStatus.DELIVERED, 5L, null);

        assertEquals(OrderStatus.DELIVERED, saved.getStatus());
        assertNotNull(saved.getDeliveredAt());
        verify(ledgerService).recordDriverCommission(saved);
    }

    @Test
    void sharingALocationCannotRepriceARide() {
        Order ride = order(OrderStatus.PENDING);
        ride.setOrderType(Order.OrderType.MOBILITY);
        when(orderRepository.findByTrackingCode("FST-TEST")).thenReturn(Optional.of(ride));

        assertThrows(BusinessException.class,
                () -> orderService.updateTrackingLocation("FST-TEST", 33.9, 35.5));
        verify(orderRepository, never()).save(any());
    }

    @Test
    void appsHearAboutAChangeOnlyOnceItIsSaved() {
        when(orderRepository.findById(9L)).thenReturn(Optional.of(order(OrderStatus.ACCEPTED)));
        when(orderRepository.transitionStatus(eq(9L), any(), any(), any())).thenReturn(1);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        TransactionSynchronizationManager.initSynchronization();
        try {
            orderService.updateStatus(9L, OrderStatus.PREPARING, 3L, null);
            verifyNoInteractions(messagingTemplate);

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
            verify(messagingTemplate).convertAndSend(eq("/topic/merchant/3"), any(Object.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void thePickupPushWaitsForTheSave() {
        Order collected = order(OrderStatus.READY_FOR_PICKUP);
        collected.setCustomer(User.builder().id(2L).build());
        allowStep(collected);

        TransactionSynchronizationManager.initSynchronization();
        try {
            orderService.updateStatus(9L, OrderStatus.PICKED_UP, 5L, null);
            verifyNoInteractions(pushNotificationService);

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
            verify(pushNotificationService).sendToUser(eq(2L), any(), any(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ─── Who presses which step ───────────────────────

    private void allowStep(Order order) {
        when(orderRepository.findById(9L)).thenReturn(Optional.of(order));
        when(orderRepository.transitionStatus(eq(9L), any(), any(), any())).thenReturn(1);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private void refused(OrderStatus from, OrderStatus to, long userId) {
        when(orderRepository.findById(9L)).thenReturn(Optional.of(order(from)));
        assertThrows(BusinessException.class,
                () -> orderService.updateStatus(9L, to, userId, null), from + " to " + to);
    }

    @Test
    void theStorePreparesAndTheDriverDelivers() {
        refused(OrderStatus.ACCEPTED, OrderStatus.PREPARING, 5L);
        refused(OrderStatus.PREPARING, OrderStatus.READY_FOR_PICKUP, 5L);
        refused(OrderStatus.ACCEPTED, OrderStatus.PICKED_UP, 5L);
        refused(OrderStatus.READY_FOR_PICKUP, OrderStatus.PICKED_UP, 3L);
        refused(OrderStatus.PICKED_UP, OrderStatus.DELIVERED, 3L);
        verify(orderRepository, never()).transitionStatus(any(), any(), any(), any());
    }

    @Test
    void theDriverHearsWhenTheOrderIsReady() {
        allowStep(order(OrderStatus.PREPARING));

        orderService.updateStatus(9L, OrderStatus.READY_FOR_PICKUP, 3L, null);

        verify(messagingTemplate).convertAndSend(eq("/topic/driver/5"), any(Object.class));
        verify(pushNotificationService).sendToUser(eq(5L), any(), contains("FST-TEST"), any());
    }

    @Test
    void pickingUpWithoutReadyWorksAndOpensTheMap() {
        allowStep(order(OrderStatus.PREPARING));

        orderService.updateStatus(9L, OrderStatus.PICKED_UP, 5L, null);

        verify(locationService).startLive(5L, 9L);
    }

    @Test
    void withoutAStoreEveryStepIsTheDrivers() {
        Order ride = order(OrderStatus.ACCEPTED);
        ride.setMerchant(null);
        allowStep(ride);

        assertEquals(OrderStatus.PICKED_UP,
                orderService.updateStatus(9L, OrderStatus.PICKED_UP, 5L, null).getStatus());
    }

    // ─── Live map ─────────────────────────────────────

    @Test
    void onlyTheCustomerSeesTheDriverAndOnlyOnTheWay() {
        Order mine = order(OrderStatus.READY_FOR_PICKUP);
        mine.setCustomer(User.builder().id(2L).build());
        when(orderRepository.findById(9L)).thenReturn(Optional.of(mine));

        assertThrows(ForbiddenException.class, () -> orderService.getDriverPosition(9L, person(7L)));
        assertTrue(orderService.getDriverPosition(9L, person(2L)).isEmpty());
        verifyNoInteractions(locationService);

        mine.setStatus(OrderStatus.PICKED_UP);
        LocationService.Position here = new LocationService.Position(33.9, 35.5, Instant.now());
        when(locationService.lastPosition(5L)).thenReturn(Optional.of(here));
        assertEquals(Optional.of(here), orderService.getDriverPosition(9L, person(2L)));

        // A store's phone order is for the one with that number.
        mine.setCustomer(null);
        mine.setOfflineCustomerPhone("+96170000008");
        assertEquals(Optional.of(here), orderService.getDriverPosition(9L, person(8L)));
        assertThrows(ForbiddenException.class, () -> orderService.getDriverPosition(9L, person(2L)));
    }

    private static User person(Long id) {
        return User.builder().id(id).phone("+9617000000" + id).build();
    }

    @Test
    void whenAStoreRefusesTheCustomerAndTheDriverAreTold() {
        Order refused = order(OrderStatus.ACCEPTED);
        refused.setCustomer(User.builder().id(2L).build());
        when(orderRepository.findById(9L)).thenReturn(Optional.of(refused));
        when(orderRepository.transitionStatus(eq(9L), any(), any(), any())).thenReturn(1);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        Order saved = orderService.updateStatus(
                9L, OrderStatus.CANCELLED, 3L, " An item has run out ");

        assertEquals("An item has run out", saved.getCancelReason());
        verify(pushNotificationService).sendToUser(
                eq(2L), any(), contains("An item has run out"), any());
        verify(pushNotificationService).sendToUser(eq(5L), any(), any(), any());
        verify(messagingTemplate).convertAndSend(eq("/topic/driver/5"), any(Object.class));
    }

    @Test
    void aClosedStoreTakesNoOrders() {
        when(userRepository.findById(3L)).thenReturn(
                Optional.of(User.builder().id(3L).isActive(false).build()));

        assertThrows(BusinessException.class, () -> orderService.quoteLogisticsOrder(
                3L, List.of(), 33.9, 35.5, 33.9, 35.5));
        verifyNoInteractions(pricingService);
    }

    @Test
    void cancellationPushesWaitForTheSave() {
        Order refused = order(OrderStatus.ACCEPTED);
        refused.setCustomer(User.builder().id(2L).build());
        when(orderRepository.findById(9L)).thenReturn(Optional.of(refused));
        when(orderRepository.transitionStatus(eq(9L), any(), any(), any())).thenReturn(1);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        TransactionSynchronizationManager.initSynchronization();
        try {
            orderService.updateStatus(9L, OrderStatus.CANCELLED, 3L, "Closing");
            verifyNoInteractions(pushNotificationService);

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
            verify(pushNotificationService).sendToUser(eq(2L), any(), any(), any());
            verify(pushNotificationService).sendToUser(eq(5L), any(), any(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
