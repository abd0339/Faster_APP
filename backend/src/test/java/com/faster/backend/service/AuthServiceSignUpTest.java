package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.faster.backend.dto.AuthResponse;
import com.faster.backend.dto.LoginRequest;
import com.faster.backend.dto.RegisterRequest;
import com.faster.backend.entity.OtpVerification;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OtpVerificationRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.JwtUtil;
import com.faster.backend.security.LiveSessions;

/** A new account until its phone number is confirmed. */
@ExtendWith(MockitoExtension.class)
class AuthServiceSignUpTest {

    @Mock private UserRepository userRepository;
    @Mock private OtpVerificationRepository otpRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtUtil jwtUtil;
    @Mock private CommunicationService communicationService;
    @Mock private OtpRateLimitService otpRateLimitService;
    @Mock private EmailService emailService;
    @Mock private EmailVerificationService emailVerificationService;
    @Mock private LiveSessions liveSessions;
    @Mock private LoginThrottleService loginThrottle;
    @InjectMocks private AuthService auth;

    private final User sami = User.builder().id(7L).phone("+96170000007")
            .email("sami@example.test").password("hash").fullName("Sami")
            .role(User.Role.CUSTOMER).isActive(true).isBlocked(false)
            .isPhoneVerified(false).build();

    @BeforeEach
    void setUp() {
        lenient().when(userRepository.findByEmail("sami@example.test")).thenReturn(Optional.of(sami));
        lenient().when(userRepository.existsByEmail("sami@example.test")).thenReturn(true);
        lenient().when(userRepository.findByPhone("+96170000007")).thenReturn(Optional.of(sami));
        lenient().when(passwordEncoder.matches("right", "hash")).thenReturn(true);
        lenient().when(passwordEncoder.encode(anyString())).thenReturn("hash");
    }

    private AuthResponse login() {
        LoginRequest request = new LoginRequest();
        request.setEmail("sami@example.test");
        request.setPassword("right");
        return auth.login(request);
    }

    private void codeInTheDatabase(LocalDateTime expires, int attempts) {
        when(otpRepository.findTopByUserIdAndIsUsedFalseOrderByCreatedAtDesc(7L))
                .thenReturn(Optional.of(OtpVerification.builder().userId(7L).phone("+96170000007")
                        .channel(OtpVerification.Channel.PHONE).code("123456")
                        .expiresAt(expires).attempts(attempts).isUsed(false).build()));
    }

    // "Please wait 40 seconds" instead of the code screen, although the code
    // had arrived.
    @Test
    void signingInAgainKeepsTheCodeThatWasSent() {
        codeInTheDatabase(LocalDateTime.now().plusMinutes(9), 0);
        assertTrue(login().getRequiresOtp());
        verify(otpRepository, never()).deleteAllByUserId(any());
        verify(communicationService, never()).sendOtpMessage(any(), any(), any());
    }

    @Test
    void aCodeThatCannotBeUsedIsReplaced() {
        codeInTheDatabase(LocalDateTime.now().plusSeconds(30), 0);
        assertTrue(login().getRequiresOtp());
        verify(communicationService).sendOtpMessage(eq("+96170000007"), anyString(),
                eq(CommunicationService.Channel.SMS));
    }

    @Test
    void aCodeWithoutAttemptsLeftIsReplaced() {
        codeInTheDatabase(LocalDateTime.now().plusMinutes(9), 3);
        assertTrue(login().getRequiresOtp());
        verify(communicationService).sendOtpMessage(any(), anyString(), any());
    }

    // WhatsApp is not approved yet: that code never arrived.
    @Test
    void aNewCodeGoesBySms() {
        assertTrue(auth.resendOtp("+96170000007").getMessage().contains("SMS"));
        verify(communicationService).sendOtpMessage(eq("+96170000007"), anyString(),
                eq(CommunicationService.Channel.SMS));
    }

    private RegisterRequest signUp(String phone, String password) {
        RegisterRequest request = new RegisterRequest();
        request.setFullName("Sami K");
        request.setPhone(phone);
        request.setEmail("Sami@example.test");
        request.setPassword(password);
        request.setRole("DRIVER");
        return request;
    }

    @Test
    void aWrongNumberCanBeCorrectedBySigningUpAgain() {
        AuthResponse answer = auth.register(signUp("70 000 008", "right"));

        assertTrue(answer.getRequiresOtp());
        assertEquals("+96170000008", sami.getPhone());
        assertEquals("Sami K", sami.getFullName());
        assertEquals(User.Role.DRIVER, sami.getRole());
        assertFalse(sami.getIsPhoneVerified());
        verify(userRepository).save(sami);
        verify(otpRepository).deleteAllByUserId(7L);
        verify(communicationService).sendOtpMessage(eq("+96170000008"), anyString(), any());
    }

    @Test
    void theSameNumberMayBeSentAgain() {
        assertTrue(auth.register(signUp("70 000 007", "right")).getRequiresOtp());
        assertEquals("+96170000007", sami.getPhone());
    }

    @Test
    void nobodyElseCanTakeTheAccount() {
        assertThrows(BusinessException.class, () -> auth.register(signUp("70 000 008", "wrong")));
        sami.setIsPhoneVerified(true);
        assertThrows(BusinessException.class, () -> auth.register(signUp("70 000 008", "right")));
        assertEquals("+96170000007", sami.getPhone());
        verify(userRepository, never()).save(any());
    }

    @Test
    void theNumberOfSomebodyElseStaysRefused() {
        when(userRepository.findByPhone("+96170000009"))
                .thenReturn(Optional.of(User.builder().id(9L).build()));
        assertThrows(BusinessException.class, () -> auth.register(signUp("70 000 009", "right")));
        assertEquals("+96170000007", sami.getPhone());
    }
}
