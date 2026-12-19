package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
    @Mock
    private EmailService emailService;
    @Mock
    private EmailVerificationService emailVerificationService;
    @Mock
    private com.faster.backend.security.LiveSessions liveSessions;
    @Mock
    private LoginThrottleService loginThrottle;

    private AuthService authService;
    private static final String EMAIL = "rana@example.test";
    private final User user = User.builder().id(1L).phone(PHONE).password("old")
                .email(EMAIL).fullName("Rana").isEmailVerified(false)
            .role(User.Role.CUSTOMER).isActive(true).isPhoneVerified(false).build();

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, otpRepository, passwordEncoder,
                jwtUtil, communicationService, otpRateLimitService,
                emailService, emailVerificationService, liveSessions, loginThrottle);
        lenient().when(userRepository.findByPhone(PHONE)).thenReturn(Optional.of(user));
        lenient().when(passwordEncoder.encode("New-Pass-1")).thenReturn("hashed");
    }

    private void activeCode(int claimed) {
        activeCode(claimed, OtpVerification.Channel.PHONE);
    }

    private void activeCode(int claimed, OtpVerification.Channel channel) {
        when(otpRepository.findTopByUserIdAndIsUsedFalseOrderByCreatedAtDesc(1L))
                .thenReturn(Optional.of(OtpVerification.builder().id(9L).userId(1L)
                        .code("123456").attempts(0).channel(channel)
                        .expiresAt(LocalDateTime.now().plusMinutes(5)).build()));
        lenient().when(otpRepository.claimAttempt(9L, 3)).thenReturn(claimed);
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
        // A reset also unlocks an account locked by wrong passwords.
        verify(loginThrottle).clear(1L);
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
        verify(loginThrottle, never()).clear(anyLong());
    }

    @Test
    void anAdminPasswordCannotBeResetWithACode() {
        user.setRole(User.Role.ADMIN);
        assertThrows(NotFoundException.class,
                () -> authService.resetPassword(PHONE, "123456", "New-Pass-1"));
        verify(otpRepository, never()).claimAttempt(anyLong(), eq(3));
    }

    @Test
    void anUnverifiedEmailGetsNoCode() {
        when(emailService.isEnabled()).thenReturn(true);
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));

        authService.sendPasswordResetCodeByEmail(" Rana@Example.test ");

        verify(otpRateLimitService).checkAndRecord(eq("email:" + EMAIL), any());
        verify(otpRepository, never()).save(any());
        verify(emailService, never()).sendPasswordResetCode(any(), any(), any(), anyInt());
    }

    @Test
    void aVerifiedEmailGetsACodeByEmailNotBySms() {
        user.setIsEmailVerified(true);
        when(emailService.isEnabled()).thenReturn(true);
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));

        authService.sendPasswordResetCodeByEmail(EMAIL);

        ArgumentCaptor<OtpVerification> saved = ArgumentCaptor.forClass(OtpVerification.class);
        verify(otpRepository).save(saved.capture());
        assertEquals(OtpVerification.Channel.EMAIL, saved.getValue().getChannel());
        verify(emailService).sendPasswordResetCode(
                eq(EMAIL), eq("Rana"), eq(saved.getValue().getCode()), eq(10));
        verify(otpRateLimitService).checkAndRecord(eq(PHONE), any());
        verifyNoInteractions(communicationService);
    }

    @Test
    void withoutAMailboxResetByEmailSaysSo() {
        assertThrows(BusinessException.class,
                () -> authService.sendPasswordResetCodeByEmail(EMAIL));
        verifyNoInteractions(otpRepository, otpRateLimitService);
    }

    @Test
    void resettingByEmailWarnsTheOwnerByEmail() {
        user.setIsEmailVerified(true);
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        activeCode(1, OtpVerification.Channel.EMAIL);

        authService.resetPasswordByEmail(EMAIL, "123456", "New-Pass-1");

        assertEquals("hashed", user.getPassword());
        assertNotNull(user.getPasswordChangedAt());
        assertFalse(user.getIsPhoneVerified(), "the code went to the email, not the phone");
        verify(emailService).sendPasswordChanged(EMAIL, "Rana");
    }

    @Test
    void noAlertGoesToAnUnverifiedEmail() {
        activeCode(1);
        authService.resetPassword(PHONE, "123456", "New-Pass-1");
        verify(emailService, never()).sendPasswordChanged(any(), any());
    }

    @Test
    void anEmailedCodeNeverVerifiesThePhone() {
        user.setIsEmailVerified(true);
        activeCode(1, OtpVerification.Channel.EMAIL);

        assertThrows(NotFoundException.class,
                () -> authService.verifyOtp(PHONE, "123456"));
        assertThrows(NotFoundException.class,
                () -> authService.resetPassword(PHONE, "123456", "New-Pass-1"));

        assertFalse(user.getIsPhoneVerified());
        assertEquals("old", user.getPassword());
        verify(otpRepository, never()).claimAttempt(anyLong(), eq(3));
    }

    @Test
    void anSmsCodeCannotResetByEmail() {
        user.setIsEmailVerified(true);
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        activeCode(1, OtpVerification.Channel.PHONE);

        assertThrows(NotFoundException.class,
                () -> authService.resetPasswordByEmail(EMAIL, "123456", "New-Pass-1"));
        assertEquals("old", user.getPassword());
    }

    @Test
    void codesFromBeforeTheChannelWasStoredCountAsSms() {
        activeCode(1, null);
        authService.resetPassword(PHONE, "123456", "New-Pass-1");
        assertEquals("hashed", user.getPassword());
    }

    @Test
    void aDifferentlyCasedEmailIsAlreadyRegistered() {
        when(userRepository.existsByPhone("+96170000009")).thenReturn(false);
        when(userRepository.existsByEmail(EMAIL)).thenReturn(true);
        com.faster.backend.dto.RegisterRequest request = new com.faster.backend.dto.RegisterRequest();
        request.setFullName("Rana");
        request.setPhone("+96170000009");
        request.setEmail(" Rana@Example.TEST ");
        request.setPassword("New-Pass-1");
        request.setRole("CUSTOMER");

        assertThrows(BusinessException.class, () -> authService.register(request));
        verify(userRepository, never()).save(any());
    }

    @Test
    void aNewPasswordEndsOpenLiveConnections() {
        activeCode(1);
        authService.resetPassword(PHONE, "123456", "New-Pass-1");
        verify(liveSessions).closeAll(EMAIL);
    }
}
