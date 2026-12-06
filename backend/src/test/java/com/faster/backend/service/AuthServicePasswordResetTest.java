package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.faster.backend.entity.OtpVerification;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OtpVerificationRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.JwtUtil;

@ExtendWith(MockitoExtension.class)
class AuthServicePasswordResetTest {

    private static final String PHONE = "+96170000001";

    @Mock
    private UserRepository userRepository;
    @Mock
    private OtpVerificationRepository otpRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtUtil jwtUtil;
    @Mock
    private CommunicationService communicationService;
    @Mock
    private OtpRateLimitService otpRateLimitService;

    private AuthService authService;
    private final User user = User.builder().id(1L).phone(PHONE).password("old")
            .role(User.Role.CUSTOMER).isActive(true).isPhoneVerified(false).build();

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, otpRepository, passwordEncoder,
                jwtUtil, communicationService, otpRateLimitService);
        lenient().when(userRepository.findByPhone(PHONE)).thenReturn(Optional.of(user));
        lenient().when(passwordEncoder.encode("New-Pass-1")).thenReturn("hashed");
    }

    private void activeCode(int claimed) {
        when(otpRepository.findTopByUserIdAndIsUsedFalseOrderByCreatedAtDesc(1L))
                .thenReturn(Optional.of(OtpVerification.builder().id(9L).userId(1L)
                        .code("123456").attempts(0)
                        .expiresAt(LocalDateTime.now().plusMinutes(5)).build()));
        when(otpRepository.claimAttempt(9L, 3)).thenReturn(claimed);
    }

    @Test
    void sendsTheCodeBySmsInOneSegment() {
        authService.sendPasswordResetCode(PHONE);

        ArgumentCaptor<String> sms = ArgumentCaptor.forClass(String.class);
        verify(communicationService).sendOtpMessage(
                eq(PHONE), sms.capture(), eq(CommunicationService.Channel.SMS));
        assertTrue(sms.getValue().contains("password reset code is "));
        // Longer, or with non-ASCII characters, costs several times as much.
        assertTrue(sms.getValue().length() <= 160, sms.getValue());
        assertTrue(sms.getValue().chars().allMatch(c -> c < 128));
    }

    @Test
    void unknownInactiveAndAdminAccountsGetNoCodeButTheSameRateLimit() {
        when(userRepository.findByPhone("+96170000002")).thenReturn(Optional.empty());
        authService.sendPasswordResetCode("+96170000002");
        verify(otpRateLimitService).checkAndRecord(eq("+96170000002"), any());

        user.setRole(User.Role.ADMIN);
        authService.sendPasswordResetCode(PHONE);
        user.setRole(User.Role.CUSTOMER);
        user.setIsActive(false);
        authService.sendPasswordResetCode(PHONE);

        verifyNoInteractions(communicationService);
        verify(otpRepository, never()).save(any());
    }

    @Test
    void theRightCodeChangesThePasswordAndEndsOldSessions() {
        activeCode(1);

        authService.resetPassword(PHONE, "123456", "New-Pass-1");

        assertEquals("hashed", user.getPassword());
        assertNotNull(user.getPasswordChangedAt());
        assertTrue(user.getIsPhoneVerified());
        verify(otpRepository).deleteAllByUserId(1L);
    }

    @Test
    void aWrongCodeOrTooManyAttemptsChangesNothing() {
        activeCode(1);
        assertThrows(BusinessException.class,
                () -> authService.resetPassword(PHONE, "000000", "New-Pass-1"));

        activeCode(0);
        assertThrows(BusinessException.class,
                () -> authService.resetPassword(PHONE, "123456", "New-Pass-1"));

        assertEquals("old", user.getPassword());
        assertNull(user.getPasswordChangedAt());
    }

    @Test
    void anAdminPasswordCannotBeResetWithACode() {
        user.setRole(User.Role.ADMIN);
        assertThrows(NotFoundException.class,
                () -> authService.resetPassword(PHONE, "123456", "New-Pass-1"));
        verify(otpRepository, never()).claimAttempt(anyLong(), eq(3));
    }
}
