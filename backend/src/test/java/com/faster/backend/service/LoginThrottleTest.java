package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.faster.backend.dto.LoginRequest;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.OtpVerificationRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.JwtUtil;
import com.faster.backend.security.LiveSessions;

@ExtendWith(MockitoExtension.class)
class LoginThrottleTest {

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;

    private LoginThrottleService throttle;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(values);
        throttle = new LoginThrottleService(redis, 10, 15);
    }

    @Test
    void theFirstWrongPasswordStartsA15MinuteWindow() {
        when(values.increment("login:fail:7")).thenReturn(1L);
        assertFalse(throttle.recordFailure(7L));
        verify(redis).expire("login:fail:7", Duration.ofMinutes(15));
    }

    @Test
    void theTenthWrongPasswordLocksTheAccount() {
        when(values.increment("login:fail:7")).thenReturn(10L);
        assertTrue(throttle.recordFailure(7L));
        verify(redis, never()).expire(anyString(), any(Duration.class));
    }

    @Test
    void aLockedAccountIsRefused() {
        when(values.get("login:fail:7")).thenReturn("10");
        BusinessException e = assertThrows(BusinessException.class,
                () -> throttle.checkNotLocked(7L));
        assertTrue(e.getMessage().contains("15 minutes"));
    }

    @Test
    void aFewWrongPasswordsDoNotLock() {
        when(values.get("login:fail:7")).thenReturn("9");
        throttle.checkNotLocked(7L);
    }

    @Test
    void loginStillWorksWhenRedisIsDown() {
        when(values.get(anyString())).thenThrow(new RuntimeException("down"));
        when(values.increment(anyString())).thenThrow(new RuntimeException("down"));
        throttle.checkNotLocked(7L);
        assertFalse(throttle.recordFailure(7L));
    }

    // ─── Through AuthService.login ─────────────────────

    @Mock private UserRepository userRepository;
    @Mock private OtpVerificationRepository otpRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtUtil jwtUtil;
    @Mock private CommunicationService communicationService;
    @Mock private OtpRateLimitService otpRateLimitService;
    @Mock private EmailService emailService;
    @Mock private EmailVerificationService emailVerificationService;
    @Mock private LiveSessions liveSessions;
    @Mock private LoginThrottleService mockThrottle;

    private final User user = User.builder().id(7L).phone("+96170000007")
            .email("sami@example.test").password("hash").fullName("Sami")
            .role(User.Role.CUSTOMER).isActive(true).isBlocked(false)
            .isPhoneVerified(true).build();

    private AuthService auth() {
        when(userRepository.findByEmail("sami@example.test")).thenReturn(Optional.of(user));
        return new AuthService(userRepository, otpRepository, passwordEncoder, jwtUtil,
                communicationService, otpRateLimitService, emailService,
                emailVerificationService, liveSessions, mockThrottle);
    }

    private LoginRequest request(String password) {
        LoginRequest r = new LoginRequest();
        r.setEmail("sami@example.test");
        r.setPassword(password);
        return r;
    }

    @Test
    void login_aLockedAccountIsRefusedEvenWithTheRightPassword() {
        AuthService service = auth();
        org.mockito.Mockito.doThrow(new BusinessException("locked"))
                .when(mockThrottle).checkNotLocked(7L);
        assertThrows(BusinessException.class, () -> service.login(request("right")));
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void login_theWrongPasswordThatLocksSaysSo() {
        AuthService service = auth();
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        when(mockThrottle.recordFailure(7L)).thenReturn(true);
        when(mockThrottle.lockedMessage()).thenReturn("Too many wrong passwords.");
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.login(request("wrong")));
        assertEquals("Too many wrong passwords.", e.getMessage());
    }

    @Test
    void login_aWrongPasswordIsCounted() {
        AuthService service = auth();
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.login(request("wrong")));
        assertEquals("The email or the password is not right. Please try again.", e.getMessage());
        verify(mockThrottle).recordFailure(7L);
        verify(mockThrottle, never()).clear(7L);
    }

    // Otherwise anybody could ask which numbers have an account.
    @Test
    void login_anUnknownAccountSoundsLikeAWrongPassword() {
        AuthService service = auth();
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        LoginRequest unknown = request("wrong");
        unknown.setEmail("nobody@example.test");
        Exception wrong = assertThrows(BusinessException.class, () -> service.login(request("wrong")));
        Exception none = assertThrows(BusinessException.class, () -> service.login(unknown));
        assertEquals(wrong.getMessage(), none.getMessage());
        verify(passwordEncoder).encode("wrong");
    }

    @Test
    void login_aGoodLoginForgetsEarlierMistakes() {
        AuthService service = auth();
        when(passwordEncoder.matches("right", "hash")).thenReturn(true);
        try {
            service.login(request("right"));
        } catch (RuntimeException ignored) {
            // Token creation is mocked; only the throttle matters here.
        }
        verify(mockThrottle).clear(7L);
    }
}
