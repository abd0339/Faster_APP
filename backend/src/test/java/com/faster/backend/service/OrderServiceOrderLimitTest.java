package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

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

@ExtendWith(MockitoExtension.class)
class OrderServiceOrderLimitTest {

    private static final long SENDER = 1L;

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
    private final User sender = User.builder().id(SENDER).build();

    @BeforeEach
    void setUp() {
        service = new OrderService(orderRepository, userRepository, locationService,
                messagingTemplate, ledgerService, communicationService, pricingService,
                pushNotificationService, dispatchService, new DispatchProperties(), messageLimits, storeSchedules);
        when(userRepository.findById(SENDER)).thenReturn(Optional.of(sender));
        BigDecimal fee = new BigDecimal("5.00");
        lenient().when(pricingService.calculateRideFee(any(), any(), any(), any(), any())).thenReturn(fee);
        lenient().when(pricingService.calculateDeliveryFee(any(), any(), any(), any())).thenReturn(fee);
        lenient().when(pricingService.calculateDriverCommission(any())).thenReturn(BigDecimal.ONE);
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));
    }

    private Order ride(String recipientPhone) {
        return service.createMobilityOrder(SENDER, RideVehicle.CAR, 33.9, 35.5, "a",
                33.8, 35.5, "b", recipientPhone, null, true);
    }

    private void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable order) {
        assertThatThrownBy(order).isInstanceOf(BusinessException.class);
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(communicationService);
    }

    // 25 parcels in 5 seconds were 25 paid SMS.
    @Test
    void nothingIsSavedOrSentAfterTheDailyLimit() {
        doThrow(new BusinessException("limit")).when(messageLimits).checkSender(sender);

        refused(() -> ride("+96170000000"));
        refused(() -> service.createDirectDeliveryOrder(SENDER, BigDecimal.TEN, 33.9, 35.5,
                "a", 33.8, 35.5, "b", "+96170000000", null, true));
        refused(() -> service.createO2OOrder(SENDER, "+96170000000", "b", BigDecimal.TEN,
                33.9, 35.5, "a", 33.8, 35.5));
    }

    @Test
    void aRideForMyselfDoesNotCount() {
        ride(null);
        ride(" ");
        verifyNoInteractions(messageLimits);
    }

    @Test
    void aSixthOpenOrderIsRefused() {
        when(orderRepository.countOpenByCustomer(SENDER)).thenReturn(5L);
        refused(() -> ride(null));
    }
}
