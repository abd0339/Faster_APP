package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.faster.backend.entity.Item;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.repository.DeviceTokenRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.LedgerRepository;
import com.faster.backend.repository.MessageLogRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.OrderFeedbackRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.OtpVerificationRepository;
import com.faster.backend.repository.StoreScheduleRepository;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private LedgerRepository ledgerRepository;
    @Mock
    private DeviceTokenRepository deviceTokenRepository;
    @Mock
    private OtpVerificationRepository otpRepository;
    @Mock
    private MessageLogRepository messageLogRepository;
    @Mock
    private OfferRepository offerRepository;
    @Mock
    private ItemRepository itemRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private StoreScheduleRepository scheduleRepository;
    @Mock
    private OrderFeedbackRepository feedbackRepository;
    @Mock
    private DriverService driverService;
    @Mock
    private MenuCacheService menuCacheService;
    @Mock
    private FileStorageService fileStorageService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private EmailService emailService;
    @Mock
    private com.faster.backend.security.LiveSessions liveSessions;

    @InjectMocks
    private AccountService accountService;

    @BeforeEach
    void setUp() {
        lenient().when(passwordEncoder.matches("right", "hash")).thenReturn(true);
        lenient().when(passwordEncoder.encode(any())).thenReturn("random");
    }

    private User user(User.Role role) {
        User user = User.builder().id(7L).role(role).fullName("Rana").phone("+96170000007")
                .email("rana@example.test").password("hash").isActive(true)
                .debtAmount(BigDecimal.ZERO).build();
        when(userRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(user));
        return user;
    }

    private void assertRefused(String password) {
        assertThrows(BusinessException.class,
                () -> accountService.deleteAccount(7L, password));
        verify(userRepository, never()).delete(any());
        verify(userRepository, never()).save(any());
        verifyNoInteractions(deviceTokenRepository, messageLogRepository, driverService);
    }

    @Test
    void theWrongPasswordDeletesNothing() {
        user(User.Role.CUSTOMER);
        assertRefused("wrong");
    }

    @Test
    void adminsCannotDeleteThemselves() {
        user(User.Role.ADMIN);
        assertRefused("right");
    }

    @Test
    void anUnfinishedOrderHasToFinishFirst() {
        user(User.Role.CUSTOMER);
        when(orderRepository.existsUnfinishedForUser(7L)).thenReturn(true);
        assertRefused("right");
    }

    @Test
    void aDriverHasToSettleTheirDebtFirst() {
        user(User.Role.DRIVER).setDebtAmount(new BigDecimal("4.20"));
        assertRefused("right");
    }

    @Test
    void aStoreHasToSettleItsBalanceFirst() {
        user(User.Role.MERCHANT);
        when(ledgerRepository.getLatestBalance(7L)).thenReturn(new BigDecimal("12.00"));
        assertRefused("right");
    }

    @Test
    void aStoreCannotLeaveBeforeItsSalesAreBilled() {
        user(User.Role.MERCHANT);
        when(orderRepository.findUnbilledDeliveries(eq(7L), any()))
                .thenReturn(List.of(new Order()));
        assertRefused("right");
    }

    @Test
    void moneyOwedToTheUserIsNotLost() {
        user(User.Role.DRIVER).setDebtAmount(new BigDecimal("-3.00"));
        assertRefused("right");
    }

    @Test
    void withoutHistoryEverythingIsDeleted() {
        User store = user(User.Role.MERCHANT);
        store.setStoreCoverUrl("/uploads/covers/c.jpg");
        when(itemRepository.findByMerchantIdOrderByDisplayOrderAsc(7L)).thenReturn(
                List.of(Item.builder().id(1L).imageUrl("/uploads/a.jpg").build()));

        accountService.deleteAccount(7L, "right");

        verify(userRepository).delete(store);
        verify(messageLogRepository).deleteByRecipientPhone("+96170000007");
        verify(fileStorageService).deleteImage("/uploads/a.jpg");
        verify(fileStorageService).deleteImage("/uploads/covers/c.jpg");
        verify(menuCacheService).evictMenuCache(7L);
    }

    @Test
    void aCustomerWithOrdersIsMadeAnonymous() {
        User customer = user(User.Role.CUSTOMER);
        when(orderRepository.existsForUser(7L)).thenReturn(true);

        accountService.deleteAccount(7L, "right");

        assertEquals("Deleted user", customer.getFullName());
        verify(feedbackRepository).eraseReviewsOf(7L);
        verify(feedbackRepository).deleteReportsOf(7L);
        verify(liveSessions).closeAll("rana@example.test");
        assertFalse(customer.getPhone().contains("70000007"));
        assertFalse(customer.getEmail().contains("rana"));
        assertEquals("random", customer.getPassword());
        assertFalse(customer.getIsActive());
        verify(orderRepository).eraseContactPhone("+96170000007");
        verify(emailService, never()).sendAccountDeleted(any(), any());
        verify(messageLogRepository).deleteByRecipientPhone("+96170000007");
        verify(userRepository, never()).delete(any());
    }

    @Test
    void aDriverWithDeliveriesIsClosedButStaysIdentifiable() {
        User driver = user(User.Role.DRIVER);
        when(orderRepository.existsForUser(7L)).thenReturn(true);

        accountService.deleteAccount(7L, "right");

        assertEquals("Rana", driver.getFullName());
        assertEquals("+96170000007", driver.getPhone());
        assertFalse(driver.getIsActive());
        assertTrue(driver.getPasswordChangedAt() != null);
        verify(orderRepository, never()).eraseContactPhone(any());
        verify(driverService).removeFromDispatch(driver);
        verify(deviceTokenRepository).deleteByUserId(7L);
    }

    @Test
    void aVerifiedEmailIsToldBeforeItIsErased() {
        User customer = user(User.Role.CUSTOMER);
        customer.setIsEmailVerified(true);
        when(orderRepository.existsForUser(7L)).thenReturn(true);

        accountService.deleteAccount(7L, "right");

        verify(emailService).sendAccountDeleted("rana@example.test", "Rana");
        assertEquals("Deleted user", customer.getFullName());
    }

    @Test
    void aStoreWithOrdersLosesItsCover() {
        User store = user(User.Role.MERCHANT);
        store.setStoreCoverUrl("/uploads/covers/c.jpg");
        when(orderRepository.existsForUser(7L)).thenReturn(true);

        accountService.deleteAccount(7L, "right");

        assertNull(store.getStoreCoverUrl());
        verify(fileStorageService).deleteImage("/uploads/covers/c.jpg");
    }
}
