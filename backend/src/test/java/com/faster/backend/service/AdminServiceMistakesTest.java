package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.LedgerRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.LiveSessions;

/** What one wrong tap of an admin must not do. */
@ExtendWith(MockitoExtension.class)
class AdminServiceMistakesTest {

    @Mock private UserRepository userRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private LedgerRepository ledgerRepository;
    @Mock private LedgerService ledgerService;
    @Mock private OrderService orderService;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private DriverService driverService;
    @Mock private FileStorageService fileStorageService;
    @Mock private LiveSessions liveSessions;
    @Mock private CommunicationService communicationService;
    @InjectMocks private AdminService admins;

    private static final long ADMIN = 1L;
    private static final long DRIVER = 7L;

    private final User admin = User.builder().id(ADMIN).role(User.Role.ADMIN)
            .isActive(true).isBlocked(false).build();
    private final User driver = User.builder().id(DRIVER).role(User.Role.DRIVER)
            .phone("+96170000007").vehicleType("CAR")
            .verificationStatus(User.DriverVerificationStatus.SUBMITTED).build();

    @BeforeEach
    void setUp() {
        lenient().when(userRepository.findById(ADMIN)).thenReturn(Optional.of(admin));
        lenient().when(userRepository.findById(DRIVER)).thenReturn(Optional.of(driver));
    }

    // Nobody could have let them in again.
    @Test
    void anAdminCannotLockThemselvesOut() {
        assertThrows(BusinessException.class, () -> admins.blockUser(ADMIN, null, ADMIN));
        assertThrows(BusinessException.class, () -> admins.deactivateUser(ADMIN, ADMIN));
        assertThrows(BusinessException.class, () -> admins.deleteUser(ADMIN, ADMIN));

        assertFalse(admin.getIsBlocked());
        verify(userRepository, never()).delete(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    void aRejectedDriverHearsWhy() {
        admins.rejectDriver(DRIVER, " The ID photo is too dark. ");
        assertEquals(User.DriverVerificationStatus.REJECTED, driver.getVerificationStatus());
        verify(communicationService).sendPlatformAnnouncement(
                eq("+96170000007"), contains("The ID photo is too dark."));
    }

    @Test
    void aReasonIsNeededAndMustArrive() {
        assertThrows(BusinessException.class, () -> admins.rejectDriver(DRIVER, "  "));
        // For example Arabic to somebody who gets an SMS.
        doThrow(new BusinessException("Please write in English"))
                .when(communicationService).checkAnnouncement(anyString(), anyString());
        assertThrows(BusinessException.class, () -> admins.rejectDriver(DRIVER, "Too dark"));
        assertEquals(User.DriverVerificationStatus.SUBMITTED, driver.getVerificationStatus());
        verify(communicationService, never()).sendPlatformAnnouncement(any(), any());
    }

    // "We'll notify you", said the app, and nothing came.
    @Test
    void anApprovedDriverIsTold() {
        admins.approveDriver(DRIVER);
        assertEquals(User.DriverVerificationStatus.APPROVED, driver.getVerificationStatus());
        verify(communicationService).sendPlatformAnnouncement(
                eq("+96170000007"), contains("approved"));
    }

    @Test
    void aDriverWithoutAVehicleIsNotApproved() {
        driver.setVehicleType(null);
        assertThrows(BusinessException.class, () -> admins.approveDriver(DRIVER));
        verify(communicationService, never()).sendPlatformAnnouncement(any(), any());
    }
}
