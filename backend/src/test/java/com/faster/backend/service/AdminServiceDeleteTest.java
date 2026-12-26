package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.LedgerRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

/**
 * AdminService.deleteUser/deleteOrder — real hard deletes for junk/test
 * records, guarded by Postgres's own FK constraints (RESTRICT, no
 * cascade) against a user/order with real order, catalog, or ledger
 * history. flush() forces the DELETE to run inside the try, since
 * Hibernate otherwise defers it to commit time.
 */
@ExtendWith(MockitoExtension.class)
class AdminServiceDeleteTest {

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

    private static final long USER_ID = 42L;
    private static final long ORDER_ID = 99L;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(
                userRepository, orderRepository, ledgerRepository, ledgerService,
                orderService, messagingTemplate, driverService,
                fileStorageService, liveSessions, communicationService);
    }

    @Test
    void deleteUser_deletesWhenNoHistoryExists() {
        User user = User.builder().id(USER_ID).role(User.Role.CUSTOMER).build();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        doNothing().when(userRepository).flush();

        adminService.deleteUser(USER_ID, 1L);

        verify(userRepository).delete(user);
        verify(userRepository).flush();
    }

    @Test
    void deleteUser_removesThePictureAndTheDocumentsFromTheDisk() {
        User driver = User.builder().id(USER_ID).role(User.Role.DRIVER)
                .nationalIdUrl("drivers/42/id.jpg").build();
        driver.setPhotoUrl("/uploads/profiles/me.jpg");
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(driver));

        adminService.deleteUser(USER_ID, 1L);

        verify(fileStorageService).deleteImage("/uploads/profiles/me.jpg");
        verify(fileStorageService).deletePrivateImage("drivers/42/id.jpg");
    }

    @Test
    void deleteUser_throwsBusinessExceptionWhenHistoryBlocksIt() {
        User user = User.builder().id(USER_ID).role(User.Role.MERCHANT).build();
        user.setPhotoUrl("/uploads/profiles/me.jpg");
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        doThrow(new DataIntegrityViolationException("FK violation"))
                .when(userRepository).flush();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> adminService.deleteUser(USER_ID, 1L));
        assert ex.getMessage().toLowerCase().contains("block or");
        verify(fileStorageService, never()).deleteImage(any());
    }

    @Test
    void deleteUser_throwsNotFoundWhenUserMissing() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class,
                () -> adminService.deleteUser(USER_ID, 1L));
        verify(userRepository, never()).delete(any());
    }

    @Test
    void deleteOrder_deletesWhenNoHistoryExists() {
        Order order = Order.builder().id(ORDER_ID).build();
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        doNothing().when(orderRepository).flush();

        adminService.deleteOrder(ORDER_ID);

        verify(orderRepository).delete(order);
        verify(orderRepository).flush();
    }

    @Test
    void deleteOrder_throwsBusinessExceptionWhenHistoryBlocksIt() {
        Order order = Order.builder().id(ORDER_ID).build();
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        doThrow(new DataIntegrityViolationException("FK violation"))
                .when(orderRepository).flush();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> adminService.deleteOrder(ORDER_ID));
        assert ex.getMessage().toLowerCase().contains("cancel or resolve");
    }

    @Test
    void deleteOrder_throwsNotFoundWhenOrderMissing() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class,
                () -> adminService.deleteOrder(ORDER_ID));
        verify(orderRepository, never()).delete(any());
    }
}
