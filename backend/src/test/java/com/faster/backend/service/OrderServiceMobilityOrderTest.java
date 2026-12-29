package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.RideVehicle;
import com.faster.backend.entity.User;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

/**
 * Full-codebase review fix round (2026-11) — createMobilityOrder received
 * a recipientPhone parameter (the same offlineCustomerPhone field O2O/
 * Direct-Delivery use) but never persisted it onto the Order and never
 * notified the recipient, unlike its two siblings which both do.
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceMobilityOrderTest {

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

    private static final long CUSTOMER_ID = 1L;
    private static final String RECIPIENT_PHONE = "+96171111111";

    @BeforeEach
    void setUp() {
        orderService = new OrderService(
                orderRepository, userRepository, locationService,
                messagingTemplate, ledgerService, communicationService,
                pricingService, pushNotificationService, dispatchService, new com.faster.backend.config.DispatchProperties(),
                org.mockito.Mockito.mock(com.faster.backend.service.MessageLimitService.class),
                org.mockito.Mockito.mock(StoreScheduleService.class));

        when(userRepository.findById(CUSTOMER_ID))
                .thenReturn(Optional.of(User.builder().id(CUSTOMER_ID).build()));
        when(pricingService.calculateRideFee(eq(RideVehicle.CAR), any(), any(), any(), any()))
                .thenReturn(new BigDecimal("5.00"));
        lenient().when(pricingService.calculateDriverCommission(any()))
                .thenReturn(new BigDecimal("1.00"));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> {
            Order order = inv.getArgument(0);
            order.setId(1L);
            return order;
        });
    }

    @Test
    void createMobilityOrder_persistsAndNotifiesRecipientPhoneWhenProvided() {
        Order saved = orderService.createMobilityOrder(
                CUSTOMER_ID, RideVehicle.CAR, 33.5, 36.3, "pickup",
                33.6, 36.4, "dropoff", RECIPIENT_PHONE, "notes", true);

        assertEquals(RECIPIENT_PHONE, saved.getOfflineCustomerPhone());
        verify(communicationService, times(1)).sendO2OTrackingLink(saved);
    }

    @Test
    void createMobilityOrder_noRecipientPhone_doesNotCrashAndStillSaves() {
        Order saved = orderService.createMobilityOrder(
                CUSTOMER_ID, RideVehicle.CAR, 33.5, 36.3, "pickup",
                33.6, 36.4, "dropoff", null, "notes", true);

        assertEquals(null, saved.getOfflineCustomerPhone());
        verify(communicationService, times(1)).sendO2OTrackingLink(saved);
    }

    @Test
    void createMobilityOrder_isOfferedToDriversWithTheRightVehicle() {
        Order saved = orderService.createMobilityOrder(
                CUSTOMER_ID, RideVehicle.CAR, 33.5, 36.3, "pickup",
                33.6, 36.4, "dropoff", null, "notes", true);

        assertEquals(RideVehicle.CAR, saved.getRideVehicle());
        ArgumentCaptor<com.faster.backend.service.DispatchService.Offer> offer =
                ArgumentCaptor.captor();
        verify(dispatchService).start(offer.capture());
        assertEquals(RideVehicle.CAR, offer.getValue().vehicle());
        assertEquals(LocationService.Pool.PEOPLE, offer.getValue().pool());
        assertEquals("New ride request", offer.getValue().pushTitle());
        assertEquals("NEW_ORDER", offer.getValue().message().get("type"));
        assertEquals(33.5, offer.getValue().lat());
    }
}
