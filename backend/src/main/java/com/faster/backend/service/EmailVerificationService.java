package com.faster.backend.service;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Confirms that an email address belongs to the user, with a link. Only a
 * hash of the link's token is stored.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    public static final Duration LINK_VALID = Duration.ofHours(48);
    static final Duration RESEND_WAIT = Duration.ofSeconds(60);

    public enum Result { VERIFIED, EXPIRED, INVALID }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final EmailService emailService;

    @Value("${app.base.url:https://faster-app.org}")
    private String baseUrl;

    /** Welcome email with the first verification link. */
    @Transactional
    public void sendWelcome(User user) {
        if (!emailService.isEnabled()) {
            return;
        }
        String link = newLink(user);
        String to = user.getEmail();
        String name = user.getFullName();
        AfterCommit.run(() -> emailService.sendWelcome(to, name, link));
    }

    @Transactional
    public void resend(Long userId) {
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if (Boolean.TRUE.equals(user.getIsEmailVerified())) {
            throw new BusinessException("Your email is already verified.");
        }
        if (user.getEmailVerifySentAt() != null && LocalDateTime.now()
                .isBefore(user.getEmailVerifySentAt().plus(RESEND_WAIT))) {
            throw new BusinessException(
                    "We just sent you a link. Please wait a minute before asking again.");
        }
        if (!emailService.isEnabled()) {
            throw new BusinessException(
                    "Email is not available right now. Please try again later.");
        }
        String link = newLink(user);
        String to = user.getEmail();
        String name = user.getFullName();
        AfterCommit.run(() -> emailService.sendVerifyLink(to, name, link));
    }

    @Transactional
    public Result verify(String token) {
        if (token == null || token.isBlank() || token.length() > 100) {
            return Result.INVALID;
        }
        User user = userRepository.findByEmailVerifyTokenHash(hash(token)).orElse(null);
        if (user == null) {
            return Result.INVALID;
        }
        // Mail scanners often open links before the person does.
        if (Boolean.TRUE.equals(user.getIsEmailVerified())) {
            return Result.VERIFIED;
        }
        if (user.getEmailVerifySentAt() == null || LocalDateTime.now()
                .isAfter(user.getEmailVerifySentAt().plus(LINK_VALID))) {
            return Result.EXPIRED;
        }
        // The hash stays, so opening the same link again still says verified.
        user.setIsEmailVerified(true);
        userRepository.save(user);
        log.info("Email verified for user {}", user.getId());
        return Result.VERIFIED;
    }

    // A new link replaces the previous one.
    private String newLink(User user) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        user.setEmailVerifyTokenHash(hash(token));
        user.setEmailVerifySentAt(LocalDateTime.now());
        userRepository.save(user);
        return baseUrl + "/api/auth/verify-email?token=" + token;
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
