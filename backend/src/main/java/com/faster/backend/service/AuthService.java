package com.faster.backend.service;

import com.faster.backend.dto.AuthResponse;
import com.faster.backend.dto.LoginRequest;
import com.faster.backend.dto.RegisterRequest;
import com.faster.backend.entity.OtpVerification;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OtpVerificationRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.JwtUtil;
import com.faster.backend.security.LiveSessions;
import com.faster.backend.util.AfterCommit;
import com.faster.backend.util.PhoneNumbers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import jakarta.servlet.http.HttpServletRequest;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final OtpVerificationRepository otpRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final CommunicationService communicationService;

    // ─── OTP config ───────────────────────────────────
    private static final int OTP_EXPIRY_MINUTES = 10;
    private static final int OTP_MAX_ATTEMPTS = 3;
    private static final String NO_ACTIVE_CODE = "No active code found. Request a new one.";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final OtpRateLimitService otpRateLimitService;
    private final EmailService emailService;
    private final EmailVerificationService emailVerificationService;
    private final LiveSessions liveSessions;
    private final LoginThrottleService loginThrottle;

    // ─────────────────────────────────────────────────
    // REGISTER
    // ─────────────────────────────────────────────────
    @Transactional
    public AuthResponse register(RegisterRequest request) {

        String phone = PhoneNumbers.normalize(request.getPhone());
        // Stored in lower case, so it must be compared in lower case.
        String email = request.getEmail().trim().toLowerCase();
        Optional<User> unfinished = unfinishedSignUp(email, request.getPassword());
        if (findByPhone(request.getPhone())
                .filter(owner -> unfinished.isEmpty()
                        || !owner.getId().equals(unfinished.get().getId()))
                .isPresent()) {
            throw new BusinessException("Phone number is already registered");
        }
        if (unfinished.isPresent()) {
            return correctSignUp(unfinished.get(), phone, request);
        }
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException("Email address is already registered");
        }

        User user = User.builder()
                .fullName(request.getFullName())
                .phone(phone)
                .email(email)
                .password(passwordEncoder.encode(request.getPassword()))
                .role(User.Role.valueOf(request.getRole().toUpperCase()))
                .isPhoneVerified(false)
                .isEmailVerified(false)
                .termsVersion(request.getTermsVersion())
                .termsAcceptedAt(request.getTermsVersion() != null
                        ? LocalDateTime.now() : null)
                .build();

        userRepository.save(user);

        // FIX (Firebase Phone Auth removed): Firebase's real-SMS
        // delivery turned out to be unreliable specifically for
        // Lebanese numbers (documented Google-side issue, error
        // "auth/error-code:-39" — a 503 from Firebase's own
        // backend, confirmed across multiple real registration
        // attempts). Twilio SMS is proven 100% reliable for the
        // same numbers, so registration goes back to auto-sending
        // via Twilio directly — no more separate Firebase step.
        sendOtp(user);
        emailVerificationService.sendWelcome(user);

        return AuthResponse.builder()
                .role(user.getRole().name())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .isBlocked(false)
                .isPhoneVerified(false)
                .requiresOtp(true)
                .message("Account created! Verifying your phone number...")
                .build();
    }

    // Somebody who typed a wrong number can never confirm it. The same email
    // and password may then sign up again with the right one.
    private Optional<User> unfinishedSignUp(String email, String password) {
        Optional<User> user = userRepository.findByEmail(email)
                .filter(found -> !Boolean.TRUE.equals(found.getIsPhoneVerified()));
        if (user.isEmpty()) {
            return user;
        }
        Long id = user.get().getId();
        loginThrottle.checkNotLocked(id);
        if (!passwordEncoder.matches(password, user.get().getPassword())) {
            loginThrottle.recordFailure(id);
            return Optional.empty();
        }
        return user;
    }

    private AuthResponse correctSignUp(User user, String phone, RegisterRequest request) {
        user.setFullName(request.getFullName());
        user.setPhone(phone);
        user.setRole(User.Role.valueOf(request.getRole().toUpperCase()));
        userRepository.save(user);
        otpRepository.deleteAllByUserId(user.getId());
        sendOtp(user);
        return AuthResponse.builder()
                .role(user.getRole().name())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .isBlocked(user.getIsBlocked())
                .isPhoneVerified(false)
                .requiresOtp(true)
                .message("We sent a code to your new number.")
                .build();
    }

    // ─────────────────────────────────────────────────
    // VERIFY OTP
    // noRollbackFor: a rejected code must still count as an attempt. With
    // the default rollback the count was undone by the very exception that
    // reports the wrong code, so guesses were unlimited.
    // ─────────────────────────────────────────────────
    @Transactional(noRollbackFor = BusinessException.class)
    public AuthResponse verifyOtp(String phone, String code) {

        User user = findByPhone(phone)
                .orElseThrow(() -> new NotFoundException(
                        "No account found with this phone number"));

        if (Boolean.TRUE.equals(user.getIsPhoneVerified())) {
            throw new BusinessException("Phone number is already verified");
        }

        consumeCode(user, code, OtpVerification.Channel.PHONE);

        user.setIsPhoneVerified(true);
        userRepository.save(user);

        log.info("✅ Phone verified for user {} ({})", user.getFullName(), phone);

        String token = jwtUtil.generateToken(user.getEmail(), user.getRole().name());

        return AuthResponse.builder()
                .token(token)
                .role(user.getRole().name())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .isBlocked(user.getIsBlocked())
                .isPhoneVerified(true)
                .requiresOtp(false)
                .message("Phone verified! Welcome to Faster, " + user.getFullName() + "!")
                .build();
    }

    // ─────────────────────────────────────────────────
    // FORGOT PASSWORD — send a code by SMS
    // Unknown numbers go through the same rate limit and get the same
    // answer, so this cannot be used to find out who has an account.
    // Admin accounts are excluded: whoever gets hold of a phone number must
    // not get the whole platform with it. They use infra/set-password.sh.
    // ─────────────────────────────────────────────────
    @Transactional
    public void sendPasswordResetCode(String phone) {
        Optional<User> user = findResettable(phone);
        if (user.isEmpty()) {
            otpRateLimitService.checkAndRecord(
                    PhoneNumbers.parse(phone).orElse(phone), resolveClientIp());
            return;
        }
        otpRepository.deleteAllByUserId(user.get().getId());
        sendOtp(user.get(), "your password reset code is ");
    }

    // ─────────────────────────────────────────────────
    // RESET PASSWORD — code from the SMS plus a new password
    // Also signs out every existing session (passwordChangedAt).
    // ─────────────────────────────────────────────────
    @Transactional(noRollbackFor = BusinessException.class)
    public void resetPassword(String phone, String code, String newPassword) {
        User user = findResettable(phone)
                .orElseThrow(() -> new NotFoundException(NO_ACTIVE_CODE));
        changePassword(user, code, newPassword, OtpVerification.Channel.PHONE);
        // The code proved that the phone is theirs.
        user.setIsPhoneVerified(true);
        userRepository.save(user);
    }

    // ─────────────────────────────────────────────────
    // FORGOT PASSWORD BY EMAIL — only to a verified address
    // An unverified address may have been mistyped and belong to someone
    // else, who must not be able to take over the account with it.
    // ─────────────────────────────────────────────────
    @Transactional
    public void sendPasswordResetCodeByEmail(String email) {
        if (!emailService.isEnabled()) {
            throw new BusinessException(
                    "Reset by email is not available right now. Please use your phone number.");
        }
        String address = email.trim().toLowerCase();
        Optional<User> found = findResettableByEmail(address);
        if (found.isEmpty()) {
            otpRateLimitService.checkAndRecord("email:" + address, resolveClientIp());
            return;
        }
        User user = found.get();
        otpRepository.deleteAllByUserId(user.getId());
        String code = createCode(user, OtpVerification.Channel.EMAIL);
        String name = user.getFullName();
        AfterCommit.run(() -> emailService.sendPasswordResetCode(
                address, name, code, OTP_EXPIRY_MINUTES));
        log.info("📧 Password reset code emailed for user {}", user.getId());
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public void resetPasswordByEmail(String email, String code, String newPassword) {
        User user = findResettableByEmail(email.trim().toLowerCase())
                .orElseThrow(() -> new NotFoundException(NO_ACTIVE_CODE));
        changePassword(user, code, newPassword, OtpVerification.Channel.EMAIL);
        userRepository.save(user);
    }

    // Also signs out every existing session (passwordChangedAt).
    private void changePassword(User user, String code, String newPassword,
            OtpVerification.Channel channel) {
        consumeCode(user, code, channel);
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(LocalDateTime.now());
        Long userId = user.getId();
        AfterCommit.run(() -> loginThrottle.clear(userId));
        String signedIn = user.getEmail();
        AfterCommit.run(() -> liveSessions.closeAll(signedIn));
        log.info("🔑 Password reset for user {}", user.getId());
        if (Boolean.TRUE.equals(user.getIsEmailVerified())) {
            String to = user.getEmail();
            String name = user.getFullName();
            AfterCommit.run(() -> emailService.sendPasswordChanged(to, name));
        }
    }

    private Optional<User> findResettableByEmail(String email) {
        return userRepository.findByEmail(email)
                .filter(user -> Boolean.TRUE.equals(user.getIsEmailVerified()))
                .filter(user -> user.getRole() != User.Role.ADMIN)
                .filter(user -> !Boolean.FALSE.equals(user.getIsActive()));
    }

    // Accounts made before every number was stored in one spelling are
    // still found with the spelling they were made with.
    private Optional<User> findByPhone(String phone) {
        return PhoneNumbers.parse(phone).flatMap(userRepository::findByPhone)
                .or(() -> userRepository.findByPhone(phone));
    }

    private Optional<User> findResettable(String phone) {
        return findByPhone(phone)
                .filter(user -> user.getRole() != User.Role.ADMIN)
                .filter(user -> !Boolean.FALSE.equals(user.getIsActive()));
    }

    // ─────────────────────────────────────────────────
    // Accepts a code once, or throws. Callers need
    // noRollbackFor = BusinessException so that wrong attempts count.
    // A code only proves the channel it was sent to: an emailed code says
    // nothing about who holds the phone.
    // ─────────────────────────────────────────────────
    private void consumeCode(User user, String code, OtpVerification.Channel channel) {

        OtpVerification otp = otpRepository
                .findTopByUserIdAndIsUsedFalseOrderByCreatedAtDesc(user.getId())
                .filter(found -> found.wasSentTo(channel))
                .orElseThrow(() -> new NotFoundException(NO_ACTIVE_CODE));

        if (LocalDateTime.now().isAfter(otp.getExpiresAt())) {
            otpRepository.deleteAllByUserId(user.getId());
            throw new BusinessException("Code has expired. Request a new one.");
        }

        if (otpRepository.claimAttempt(otp.getId(), OTP_MAX_ATTEMPTS) == 0) {
            otpRepository.deleteAllByUserId(user.getId());
            throw new BusinessException(
                    "Too many wrong attempts. Request a new code.");
        }

        if (!otp.getCode().equals(code.trim())) {
            int remaining = Math.max(0,
                    OTP_MAX_ATTEMPTS - otp.getAttempts() - 1);
            throw new BusinessException(
                    "Wrong code. " + remaining + " attempt(s) remaining.");
        }

        otpRepository.deleteAllByUserId(user.getId());
        otpRateLimitService.clear(user.getPhone());
    }

    // ─────────────────────────────────────────────────
    // RESEND OTP
    // Always by SMS: codes by WhatsApp do not arrive until its message
    // template is approved. Older apps still ask for WhatsApp.
    // ─────────────────────────────────────────────────
    @Transactional
    public AuthResponse resendOtp(String phone) {

        User user = findByPhone(phone)
                .orElseThrow(() -> new NotFoundException(
                        "No account found with this phone number"));

        if (Boolean.TRUE.equals(user.getIsPhoneVerified())) {
            throw new BusinessException("Phone number is already verified");
        }

        otpRepository.deleteAllByUserId(user.getId());
        sendOtp(user);

        return AuthResponse.builder()
                .role(user.getRole().name())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .isPhoneVerified(false)
                .requiresOtp(true)
                .message("New code sent via SMS to " + maskPhone(phone) + ".")
                .build();
    }

    // ─────────────────────────────────────────────────
    // LOGIN — unchanged except sendOtp() now takes a channel
    // ─────────────────────────────────────────────────
    @Transactional
    public AuthResponse login(LoginRequest request) {

        if (request.getEmail() == null && request.getPhone() == null) {
            throw new BusinessException("Please provide your email or phone number");
        }

        User user;
        if (request.getEmail() != null && !request.getEmail().isBlank()) {
            user = userRepository.findByEmail(request.getEmail().toLowerCase())
                    .orElseThrow(() -> new NotFoundException(
                            "No account found with this email address"));
        } else {
            user = findByPhone(request.getPhone())
                    .orElseThrow(() -> new NotFoundException(
                            "No account found with this phone number"));
        }

        loginThrottle.checkNotLocked(user.getId());
        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            if (loginThrottle.recordFailure(user.getId())) {
                throw new BusinessException(loginThrottle.lockedMessage());
            }
            throw new BusinessException("Incorrect password. Please try again");
        }
        loginThrottle.clear(user.getId());

        if (Boolean.FALSE.equals(user.getIsActive())) {
            throw new BusinessException("This account has been deactivated. Contact support");
        }

        if (Boolean.TRUE.equals(user.getIsBlocked())) {
            throw new BusinessException(
                    "Your account has been paused by admin. "
                            + "Please settle your outstanding commission "
                            + "via OMT or WishMoney, then contact admin.");
        }

        if (Boolean.FALSE.equals(user.getIsPhoneVerified())) {
            boolean onItsWay = hasUsableCode(user);
            if (!onItsWay) {
                otpRepository.deleteAllByUserId(user.getId());
                sendOtp(user);
            }
            return AuthResponse.builder()
                    .role(user.getRole().name())
                    .fullName(user.getFullName())
                    .email(user.getEmail())
                    .phone(user.getPhone())
                    .isPhoneVerified(false)
                    .requiresOtp(true)
                    .message("Please verify your phone number. We sent "
                            + (onItsWay ? "the" : "a new") + " code via SMS to "
                            + maskPhone(user.getPhone()) + ".")
                    .build();
        }

        String token = jwtUtil.generateToken(user.getEmail(), user.getRole().name());

        return AuthResponse.builder()
                .token(token)
                .role(user.getRole().name())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .isBlocked(user.getIsBlocked())
                .isPhoneVerified(true)
                .requiresOtp(false)
                .message("Welcome back, " + user.getFullName() + "!")
                .build();
    }

    // ─────────────────────────────────────────────────
    // PRIVATE HELPERS
    // ─────────────────────────────────────────────────

    // A code was sent a moment ago and there is time to type it.
    private boolean hasUsableCode(User user) {
        return otpRepository.findTopByUserIdAndIsUsedFalseOrderByCreatedAtDesc(user.getId())
                .filter(otp -> otp.wasSentTo(OtpVerification.Channel.PHONE)
                        && otp.getAttempts() < OTP_MAX_ATTEMPTS
                        && otp.getExpiresAt().isAfter(LocalDateTime.now().plusMinutes(2)))
                .isPresent();
    }

    private void sendOtp(User user) {
        sendOtp(user, "your verification code is ");
    }

    private void sendOtp(User user, String purpose) {
        String code = createCode(user, OtpVerification.Channel.PHONE);

        // COST FIX: GSM-7 only — no emoji, no em dash, no curly
        // quotes. Any of those forces the whole SMS into UCS-2,
        // dropping the limit from 160 chars/segment to 67 and
        // tripling the Twilio cost (OTP: $0.36 -> $1.08). Keep this
        // message plain ASCII and under 160 characters; verify with
        // Twilio's Message Segment Calculator before changing it.
        String message = "Faster App: " + purpose
                + code + ". It expires in " + OTP_EXPIRY_MINUTES
                + " minutes. If you did not request this, ignore this message.";

        communicationService.sendOtpMessage(
                user.getPhone(), message, CommunicationService.Channel.SMS);

        log.info("📲 OTP sent to {} for user {}", maskPhone(user.getPhone()), user.getId());
    }

    // Saves a new code and counts it against the account's daily limit.
    private String createCode(User user, OtpVerification.Channel channel) {
        String code = String.format("%06d", RANDOM.nextInt(900000) + 100000);

        OtpVerification otp = OtpVerification.builder()
                .userId(user.getId())
                .phone(user.getPhone())
                .channel(channel)
                .code(code)
                .expiresAt(LocalDateTime.now().plusMinutes(OTP_EXPIRY_MINUTES))
                .attempts(0)
                .isUsed(false)
                .build();

        otpRepository.save(otp);

        // Record/check the rate limit only AFTER the OTP row is
        // actually persisted. The Redis writes inside checkAndRecord
        // are not part of this JPA transaction, so if they ran first
        // and otpRepository.save() then failed, the DB insert would
        // roll back while the Redis cooldown/day-count stayed
        // committed — burning a real attempt for an OTP that was
        // never created. Running it after the save means a save
        // failure never touches Redis at all.
        otpRateLimitService.checkAndRecord(
                user.getPhone(), resolveClientIp());
        return code;
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 6)
            return "***";
        return phone.substring(0, 4) + "***" + phone.substring(phone.length() - 4);
    }

    private String resolveClientIp() {
        try {
            RequestAttributes attrs =
                    RequestContextHolder.getRequestAttributes();

            if (!(attrs instanceof ServletRequestAttributes servletAttrs)) {
                return null;
            }

            HttpServletRequest request = servletAttrs.getRequest();

            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                // nginx is the only reverse proxy in front of this
                // service and appends the real client IP with
                // $proxy_add_x_forwarded_for — it does NOT overwrite
                // a client-supplied header, so "client, proxy1, ..."
                // may start with attacker-chosen entries. Only the
                // LAST entry (the one nginx itself added) is trusted;
                // taking the first would let anyone spoof a fresh IP
                // on every request and bypass the per-IP daily cap.
                String[] parts = forwarded.split(",");
                return parts[parts.length - 1].trim();
            }

            return request.getRemoteAddr();

        } catch (Exception e) {
            // Never fail an OTP send because the IP could not be read.
            return null;
        }
    }
}