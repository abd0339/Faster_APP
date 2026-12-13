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
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class EmailVerificationServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private EmailService emailService;
    @InjectMocks
    private EmailVerificationService service;

    private final User user = User.builder().id(4L).email("rana@example.test")
            .fullName("Rana").isEmailVerified(false).build();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseUrl", "https://faster-app.org");
        lenient().when(emailService.isEnabled()).thenReturn(true);
        lenient().when(userRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(user));
    }

    private String sentToken() {
        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendWelcome(eq("rana@example.test"), eq("Rana"), link.capture());
        assertTrue(link.getValue().startsWith(
                "https://faster-app.org/api/auth/verify-email?token="), link.getValue());
        return link.getValue().substring(link.getValue().indexOf('=') + 1);
    }

    @Test
    void onlyAHashOfTheLinkIsStored() {
        service.sendWelcome(user);
        String token = sentToken();

        assertTrue(token.length() >= 40);
        assertEquals(64, user.getEmailVerifyTokenHash().length());
        assertFalse(user.getEmailVerifyTokenHash().contains(token));
        assertEquals(EmailVerificationService.hash(token), user.getEmailVerifyTokenHash());
    }

    @Test
    void theLinkVerifiesAndStillSaysSoWhenOpenedAgain() {
        service.sendWelcome(user);
        String token = sentToken();
        when(userRepository.findByEmailVerifyTokenHash(EmailVerificationService.hash(token)))
                .thenReturn(Optional.of(user));

        assertEquals(EmailVerificationService.Result.VERIFIED, service.verify(token));
        assertTrue(user.getIsEmailVerified());

        // A mail scanner opened it first, or the person clicks twice, even late.
        user.setEmailVerifySentAt(LocalDateTime.now().minusDays(5));
        assertEquals(EmailVerificationService.Result.VERIFIED, service.verify(token));
    }

    @Test
    void anOldLinkHasExpired() {
        user.setEmailVerifyTokenHash(EmailVerificationService.hash("old"));
        user.setEmailVerifySentAt(LocalDateTime.now().minusHours(49));
        when(userRepository.findByEmailVerifyTokenHash(EmailVerificationService.hash("old")))
                .thenReturn(Optional.of(user));

        assertEquals(EmailVerificationService.Result.EXPIRED, service.verify("old"));
        assertFalse(user.getIsEmailVerified());
    }

    @Test
    void unknownOrMissingTokensDoNothing() {
        assertEquals(EmailVerificationService.Result.INVALID, service.verify("nope"));
        assertEquals(EmailVerificationService.Result.INVALID, service.verify(null));
        assertEquals(EmailVerificationService.Result.INVALID, service.verify("x".repeat(200)));
        verify(userRepository, never()).save(any());
    }

    @Test
    void aNewLinkWaitsAMinute() {
        user.setEmailVerifySentAt(LocalDateTime.now().minusSeconds(10));
        assertThrows(BusinessException.class, () -> service.resend(4L));

        user.setEmailVerifySentAt(LocalDateTime.now().minusSeconds(61));
        service.resend(4L);
        verify(emailService).sendVerifyLink(eq("rana@example.test"), eq("Rana"), any());
    }

    @Test
    void aVerifiedEmailNeedsNoLink() {
        user.setIsEmailVerified(true);
        assertThrows(BusinessException.class, () -> service.resend(4L));
        verify(emailService, never()).sendVerifyLink(any(), any(), any());
    }

    @Test
    void withoutAMailboxNothingIsStoredOrSent() {
        when(emailService.isEnabled()).thenReturn(false);
        service.sendWelcome(user);
        assertNull(user.getEmailVerifyTokenHash());
        verify(emailService, never()).sendWelcome(any(), any(), any());
        assertThrows(BusinessException.class, () -> service.resend(4L));
    }
}
