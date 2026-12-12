package com.faster.backend.controller;

import com.faster.backend.entity.User;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.AccountService;
import com.faster.backend.service.EmailVerificationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class CurrentUserController {

    private final AuthenticatedUserResolver authResolver;
    private final AccountService accountService;
    private final EmailVerificationService emailVerificationService;

    // ─── GET /api/users/me ────────────────────────────
    @GetMapping("/api/users/me")
    public Map<String, Object> me(Authentication auth) {
        User user = authResolver.resolve(auth);
        return Map.of("id", user.getId(), "role", user.getRole(),
                "isEmailVerified", Boolean.TRUE.equals(user.getIsEmailVerified()));
    }

    // ─── POST /api/users/me/verify-email ──────────────
    // Sends a new verification link.
    @PostMapping("/api/users/me/verify-email")
    public Map<String, Object> resendVerification(Authentication auth) {
        emailVerificationService.resend(authResolver.resolveId(auth));
        return Map.of("message", "Link sent. Please check your email, including spam.");
    }

    // ─── POST /api/users/me/delete ────────────────────
    // Asks for the password again: an unlocked phone must not be enough.
    @PostMapping("/api/users/me/delete")
    public Map<String, Object> deleteAccount(
            @Valid @RequestBody DeleteAccountRequest request, Authentication auth) {
        accountService.deleteAccount(authResolver.resolveId(auth), request.getPassword());
        return Map.of("message", "Your account has been deleted.");
    }

    @Data
    public static class DeleteAccountRequest {
        @NotBlank(message = "Password is required")
        private String password;
    }
}
