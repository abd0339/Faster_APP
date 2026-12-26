package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

/**
 * Full-codebase review fix round (2026-11) — acceptOrder used to check
 * only driver.getIsBlocked(), never driver.getVerificationStatus(). Only
 * goOnline enforced APPROVED, and nothing forces an already-online driver
 * offline when an admin later rejects their verification — so a driver
 * rejected for fraud after going online could keep accepting orders
 * indefinitely.
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceAcceptOrderTest {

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

    private static final long DRIVER_ID = 2L;
    private static final long ORDER_ID = 99L;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(
                orderRepository, userRepository, locationService,
                messagingTemplate, ledgerService, communicationService,
                pricingService, pushNotificationService, dispatchService,
                new com.faster.backend.config.DispatchProperties(),
                org.mockito.Mockito.mock(com.faster.backend.service.MessageLimitService.class),
                org.mockito.Mockito.mock(StoreScheduleService.class));
    }

    private User driverWith(User.DriverVerificationStatus status, boolean blocked) {
        return User.builder()
                .id(DRIVER_ID)
                .role(User.Role.DRIVER)
                .isBlocked(blocked)
                .verificationStatus(status)
                .build();
    }

    @Test
    void acceptOrder_rejectsRejectedDriverEvenIfNotBlocked() {
        when(userRepository.findByIdForUpdate(DRIVER_ID))
                .thenReturn(Optional.of(
                        driverWith(User.DriverVerificationStatus.REJECTED, false)));

        assertThrows(BusinessException.class,
                () -> orderService.acceptOrder(DRIVER_ID, ORDER_ID));
    }

    @Test
    void acceptOrder_rejectsPendingVerificationDriver() {
        when(userRepository.findByIdForUpdate(DRIVER_ID))
                .thenReturn(Optional.of(
                        driverWith(User.DriverVerificationStatus.PENDING, false)));

        assertThrows(BusinessException.class,
                () -> orderService.acceptOrder(DRIVER_ID, ORDER_ID));
    }

    @Test
    void acceptOrder_allowsApprovedUnblockedDriver() {
        User driver = driverWith(User.DriverVerificationStatus.APPROVED, false);
        Order order = Order.builder().id(ORDER_ID).build();

        when(userRepository.findByIdForUpdate(DRIVER_ID)).thenReturn(Optional.of(driver));
        when(orderRepository.assignDriver(anyLong(), anyLong(), any())).thenReturn(1);
        lenient().when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        assertDoesNotThrow(() -> orderService.acceptOrder(DRIVER_ID, ORDER_ID));
    }

    // A push or an SMS cannot be taken back when saving fails.
    @Test
    void acceptOrder_nobodyIsToldBeforeItIsSaved() {
        User driver = driverWith(User.DriverVerificationStatus.APPROVED, false);
        Order order = Order.builder().id(ORDER_ID).trackingCode("FST-1")
                .orderType(Order.OrderType.LOGISTICS)
                .customer(User.builder().id(5L).build())
                .offlineCustomerPhone("+96170000000").build();
        when(userRepository.findByIdForUpdate(DRIVER_ID)).thenReturn(Optional.of(driver));
        when(orderRepository.assignDriver(anyLong(), anyLong(), any())).thenReturn(1);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        TransactionSynchronizationManager.initSynchronization();
        try {
            orderService.acceptOrder(DRIVER_ID, ORDER_ID);
            verifyNoInteractions(pushNotificationService, communicationService);

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
            verify(pushNotificationService).sendToUser(eq(5L), any(), any(), any());
            verify(communicationService).sendDriverAssignedNotification(order);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void acceptOrder_onlyTheVehicleTheRideWasPricedForMayTakeIt() {
        User motoDriver = driverWith(User.DriverVerificationStatus.APPROVED, false);
        motoDriver.setVehicleType("MOTO");
        when(userRepository.findByIdForUpdate(DRIVER_ID)).thenReturn(Optional.of(motoDriver));
        when(orderRepository.findRideVehicleById(ORDER_ID))
                .thenReturn(Optional.of(com.faster.backend.entity.RideVehicle.CAR));

        assertThrows(BusinessException.class,
                () -> orderService.acceptOrder(DRIVER_ID, ORDER_ID));
        org.mockito.Mockito.verify(orderRepository, org.mockito.Mockito.never())
                .assignDriver(anyLong(), anyLong(), any());
    }

    @Test
    void acceptOrder_aDriverWithAJobCannotTakeASecondOne() {
        User driver = driverWith(User.DriverVerificationStatus.APPROVED, false);
        when(userRepository.findByIdForUpdate(DRIVER_ID)).thenReturn(Optional.of(driver));
        when(orderRepository.driverHasActiveOrder(DRIVER_ID)).thenReturn(true);

        BusinessException e = assertThrows(BusinessException.class,
                () -> orderService.acceptOrder(DRIVER_ID, ORDER_ID));
        assertEquals("Finish your current order before taking a new one.", e.getMessage());
        org.mockito.Mockito.verify(orderRepository, org.mockito.Mockito.never())
                .assignDriver(anyLong(), anyLong(), any());
    }

    // ─── Remove a cancelled order from my list ────────
    private Order orderOf(Long customerId, Long merchantId) {
        return Order.builder().id(ORDER_ID)
                .customer(customerId == null ? null : User.builder().id(customerId).build())
                .merchant(merchantId == null ? null : User.builder().id(merchantId).build())
                .build();
    }

    @Test
    void hide_theCustomerHidesOnlyTheirOwnCopy() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(orderOf(5L, 7L)));
        when(orderRepository.hideForCustomer(ORDER_ID, 5L)).thenReturn(1);

        assertDoesNotThrow(() -> orderService.hideCancelledOrder(ORDER_ID, 5L));
        org.mockito.Mockito.verify(orderRepository, org.mockito.Mockito.never())
                .hideForMerchant(anyLong(), anyLong());
    }

    @Test
    void hide_theStoreHidesItsCopy() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(orderOf(null, 7L)));
        when(orderRepository.hideForMerchant(ORDER_ID, 7L)).thenReturn(1);

        assertDoesNotThrow(() -> orderService.hideCancelledOrder(ORDER_ID, 7L));
    }

    @Test
    void hide_anOrderThatIsNotCancelledStays() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(orderOf(5L, 7L)));
        when(orderRepository.hideForCustomer(ORDER_ID, 5L)).thenReturn(0);

        BusinessException e = assertThrows(BusinessException.class,
                () -> orderService.hideCancelledOrder(ORDER_ID, 5L));
        assertEquals("Only cancelled orders can be removed from your list.", e.getMessage());
    }

    @Test
    void hide_someoneElsesOrderIsRefused() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(orderOf(5L, 7L)));

        assertThrows(com.faster.backend.exception.ForbiddenException.class,
                () -> orderService.hideCancelledOrder(ORDER_ID, 99L));
        org.mockito.Mockito.verify(orderRepository, org.mockito.Mockito.never())
                .hideForCustomer(anyLong(), anyLong());
    }
}
