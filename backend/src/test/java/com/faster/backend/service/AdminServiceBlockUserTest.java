package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.faster.backend.entity.User;
import com.faster.backend.repository.LedgerRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

/**
 * Full-codebase review fix round (2026-11) — driver_dashboard_screen.dart
 * already has a handler for a "BLOCKED" message on /topic/driver/{id}
 * (stops the GPS stream, disconnects, shows "Account paused"), but
 * nothing in the backend ever sent one — a driver blocked while already
 * online and connected got no proactive signal.
 */
@ExtendWith(MockitoExtension.class)
class AdminServiceBlockUserTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private LedgerRepository ledgerRepository;

    @Mock
    private LedgerService ledgerService;

    @Mock
    private OrderService orderService;

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @Mock
    private DriverService driverService;

    @Mock
    private FileStorageService fileStorageService;

    @Mock
    private com.faster.backend.security.LiveSessions liveSessions;

    @Mock
    private CommunicationService communicationService;

    private AdminService adminService;

    private static final long DRIVER_ID = 7L;
    private static final long MERCHANT_ID = 8L;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(
                userRepository, orderRepository, ledgerRepository, ledgerService,
                orderService, messagingTemplate, driverService,
                fileStorageService, liveSessions, communicationService);
    }

    @Test
    void blockUser_broadcastsBlockedToDriverTopic() {
        User driver = User.builder().id(DRIVER_ID).role(User.Role.DRIVER).build();
        when(userRepository.findById(DRIVER_ID)).thenReturn(Optional.of(driver));

        adminService.blockUser(DRIVER_ID, null, 1L);

        verify(messagingTemplate, times(1))
                .convertAndSend(eq("/topic/driver/" + DRIVER_ID), any(Object.class));
    }

    @Test
    void blockUser_doesNotBroadcastForNonDrivers() {
        User merchant = User.builder().id(MERCHANT_ID).role(User.Role.MERCHANT).build();
        when(userRepository.findById(MERCHANT_ID)).thenReturn(Optional.of(merchant));

        adminService.blockUser(MERCHANT_ID, null, 1L);

        verify(messagingTemplate, never())
                .convertAndSend(eq("/topic/driver/" + MERCHANT_ID), any(Object.class));
    }

    // Every blocked user was told to pay a commission, customers too.
    @Test
    void theReasonIsKeptUntilTheUserIsUnblocked() {
        User customer = User.builder().id(MERCHANT_ID).role(User.Role.CUSTOMER).build();
        when(userRepository.findById(MERCHANT_ID)).thenReturn(Optional.of(customer));

        assertEquals("Three false orders", adminService
                .blockUser(MERCHANT_ID, " Three false orders ", 1L).getBlockReason());
        assertEquals("Your account has been paused. Reason: Three false orders."
                + " Please contact support.", customer.blockedText());

        adminService.unblockUser(MERCHANT_ID);
        assertNull(customer.getBlockReason());
    }

    @Test
    void withoutAReasonOnlySomebodyWithADebtHearsAboutMoney() {
        User user = User.builder().id(DRIVER_ID).role(User.Role.DRIVER).build();
        when(userRepository.findById(DRIVER_ID)).thenReturn(Optional.of(user));

        assertNull(adminService.blockUser(DRIVER_ID, "  ", 1L).getBlockReason());
        assertEquals("Your account has been paused. Please contact support.", user.blockedText());

        user.setDebtAmount(new BigDecimal("12.50"));
        assertTrue(user.blockedText().contains("commission of $12.50"));
    }

    @Test
    void theReasonOfARefusalIsKeptUntilTheApproval() {
        User driver = User.builder().id(DRIVER_ID).role(User.Role.DRIVER).vehicleType("CAR").build();
        when(userRepository.findById(DRIVER_ID)).thenReturn(Optional.of(driver));

        adminService.rejectDriver(DRIVER_ID, "Photo too dark");
        assertEquals("Photo too dark", driver.getRejectionReason());
        adminService.approveDriver(DRIVER_ID);
        assertNull(driver.getRejectionReason());
    }

    @Test
    void losingEligibilityTakesADriverOutOfDispatch() {
        User driver = User.builder().id(DRIVER_ID).role(User.Role.DRIVER).build();
        when(userRepository.findById(DRIVER_ID)).thenReturn(Optional.of(driver));

        adminService.blockUser(DRIVER_ID, null, 1L);
        adminService.rejectDriver(DRIVER_ID, "Too dark");
        adminService.deactivateUser(DRIVER_ID, 1L);

        verify(driverService, times(3)).removeFromDispatch(driver);
    }

    // A blocked store went on receiving its orders on the open connection.
    @Test
    void blockingAnyoneEndsTheirOpenConnections() {
        User store = User.builder().id(MERCHANT_ID).email("shop@example.test")
                .role(User.Role.MERCHANT).build();
        when(userRepository.findById(MERCHANT_ID)).thenReturn(Optional.of(store));

        adminService.blockUser(MERCHANT_ID, null, 1L);
        adminService.deactivateUser(MERCHANT_ID, 1L);

        verify(liveSessions, times(2)).closeAll("shop@example.test");
    }
}
