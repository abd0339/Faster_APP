package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.faster.backend.config.DispatchProperties;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.RideVehicle;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

/**
 * Without both points an order cost the minimum, whatever the distance, and
 * without the pickup point no driver ever heard of it.
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceNeedsPlacesTest {

    private static final long CUSTOMER = 1L;
    private static final long STORE = 2L;
    private static final Double LAT = 33.89;
    private static final Double LNG = 35.5;

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private StoreScheduleService storeSchedules;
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
    @Mock
    private DispatchService dispatchService;
    @Mock
    private MessageLimitService messageLimits;

    private OrderService service;
    private final User store = User.builder().id(STORE).role(User.Role.MERCHANT)
            .isActive(true).isBlocked(false).build();

    @BeforeEach
    void setUp() {
        service = new OrderService(orderRepository, userRepository, locationService,
                messagingTemplate, ledgerService, communicationService, pricingService,
                pushNotificationService, dispatchService, new DispatchProperties(), messageLimits, storeSchedules);
        lenient().when(userRepository.findById(CUSTOMER))
                .thenReturn(Optional.of(User.builder().id(CUSTOMER).build()));
        lenient().when(userRepository.findById(STORE)).thenReturn(Optional.of(store));
        BigDecimal fee = new BigDecimal("1.50");
        lenient().when(pricingService.calculateRideFee(any(), any(), any(), any(), any())).thenReturn(fee);
        lenient().when(pricingService.calculateDeliveryFee(any(), any(), any(), any())).thenReturn(fee);
        lenient().when(pricingService.calculateDriverCommission(any())).thenReturn(BigDecimal.ONE);
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));
    }

    private void refused(ThrowingCallable order, String message) {
        assertThatThrownBy(order).isInstanceOf(BusinessException.class)
                .hasMessageContaining(message);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void aRideNeedsBothPlaces() {
        refused(() -> service.createMobilityOrder(CUSTOMER, RideVehicle.CAR,
                LAT, LNG, "a", null, null, "Tyre", null, null, true), "map");
        refused(() -> service.createMobilityOrder(CUSTOMER, RideVehicle.CAR,
                null, null, "Tripoli", LAT, LNG, "b", null, null, true), "map");
        refused(() -> service.createMobilityOrder(CUSTOMER, RideVehicle.CAR,
                LAT, null, "a", LAT, LNG, "b", null, null, true), "map");
    }

    @Test
    void aParcelNeedsBothPlaces() {
        refused(() -> service.createDirectDeliveryOrder(CUSTOMER, BigDecimal.TEN,
                null, null, "typed", LAT, LNG, "b", "+96170000000", null, true), "map");
        refused(() -> service.createDirectDeliveryOrder(CUSTOMER, BigDecimal.TEN,
                LAT, LNG, "a", null, null, "typed", "+96170000000", null, true), "map");
    }

    @Test
    void aStoreOrderNeedsTheCustomersPlaceAndTheStoresPin() {
        store.setStoreLatitude(LAT);
        store.setStoreLongitude(LNG);
        refused(() -> service.createOrder(STORE, CUSTOMER, List.of(), null, null, null,
                null, null, "typed", null, Order.OrderType.LOGISTICS, true), "map");

        store.setStoreLatitude(null);
        // A pickup point sent by the customer does not replace the store's own.
        refused(() -> service.createOrder(STORE, CUSTOMER, List.of(), LAT, LNG, "a",
                LAT, LNG, "b", null, Order.OrderType.LOGISTICS, true), "store has not set its location");
    }

    // The recipient of a phone order shares the place later, from the link.
    @Test
    void aPhoneOrderNeedsOnlyThePickup() {
        assertThat(service.createO2OOrder(STORE, "+96170000000", "near the bank",
                BigDecimal.TEN, LAT, LNG, "a", null, null)).isNotNull();
    }

    @Test
    void aPhoneOrderWithoutPickupWouldNeverReachADriver() {
        refused(() -> service.createO2OOrder(STORE, "+96170000000", "near the bank",
                BigDecimal.TEN, null, null, "typed", LAT, LNG), "your store's location");
    }

    @Test
    void aClosedStoreGetsNoOrders() {
        store.setStoreLatitude(LAT);
        store.setStoreLongitude(LNG);
        when(storeSchedules.closedMessage(STORE)).thenReturn(Optional.of("This store is closed."));
        refused(() -> service.createOrder(STORE, CUSTOMER, List.of(), null, null, null,
                LAT, LNG, "b", null, Order.OrderType.LOGISTICS, true), "store is closed");
    }
}
