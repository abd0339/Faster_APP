package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class DriverServiceLocationTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private LocationService locationService;
    @Mock
    private SimpMessagingTemplate messagingTemplate;

    private DriverService driverService;

    @BeforeEach
    void setUp() {
        driverService = new DriverService(
                userRepository, orderRepository, locationService, messagingTemplate);
    }

    private User.UserBuilder onlineDriver() {
        return User.builder().id(5L).role(User.Role.DRIVER)
                .isOnline(true).isBlocked(false)
                .verificationStatus(User.DriverVerificationStatus.APPROVED)
                .driverMode(User.DriverMode.HYBRID);
    }

    @Test
    void livePresenceNeedsNoDatabaseLookup() {
        when(locationService.updateLocation(5L, 33.9, 35.5)).thenReturn(true);

        assertTrue(driverService.recordLocation(5L, 33.9, 35.5));
        verifyNoInteractions(userRepository);
    }

    @Test
    void theCustomerSeesTheDriverOnlyWhileTheirOrderIsCarried() {
        when(locationService.updateLocation(5L, 33.9, 35.5)).thenReturn(true);
        when(locationService.liveOrder(5L)).thenReturn(null, 9L);

        driverService.recordLocation(5L, 33.9, 35.5);
        verifyNoInteractions(messagingTemplate);

        driverService.recordLocation(5L, 33.9, 35.5);
        verify(messagingTemplate).convertAndSend("/topic/driver-position/9", (Object) Map.of(
                "orderId", 9L, "lat", 33.9, "lng", 35.5));
    }

    @Test
    void expiredPresenceIsRestoredInTheDriversOwnMode() {
        when(userRepository.findById(5L)).thenReturn(Optional.of(onlineDriver().build()));

        assertTrue(driverService.recordLocation(5L, 33.9, 35.5));
        verify(locationService).driverOnline(eq(5L), eq(33.9), eq(35.5), eq("HYBRID"), any(), any());
    }

    @Test
    void offlineBlockedOrUnapprovedDriversAreNotRestored() {
        for (User driver : java.util.List.of(
                onlineDriver().isOnline(false).build(),
                onlineDriver().isBlocked(true).build(),
                onlineDriver().verificationStatus(
                        User.DriverVerificationStatus.REJECTED).build())) {
            when(userRepository.findById(5L)).thenReturn(Optional.of(driver));
            assertFalse(driverService.recordLocation(5L, 33.9, 35.5));
        }
        verify(locationService, never())
                .driverOnline(anyLong(), anyDouble(), anyDouble(), any(), any(), any());
    }

    @Test
    void presenceIsClearedOnlyAfterTheDatabaseCommit() {
        User driver = onlineDriver().build();
        TransactionSynchronizationManager.initSynchronization();
        try {
            driverService.removeFromDispatch(driver);

            assertFalse(driver.getIsOnline());
            verify(locationService, never()).driverOffline(anyLong());

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
            verify(locationService).driverOffline(5L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aDriverWithAnOrderCannotGoOffline() {
        User driver = onlineDriver().build();
        when(userRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(driver));
        when(orderRepository.driverHasActiveOrder(5L)).thenReturn(true, false);

        assertThrows(BusinessException.class, () -> driverService.goOffline(5L));
        assertTrue(driver.getIsOnline());
        verify(locationService, never()).driverOffline(5L);

        driverService.goOffline(5L);
        assertFalse(driver.getIsOnline());
        verify(locationService).driverOffline(5L);
    }
}
