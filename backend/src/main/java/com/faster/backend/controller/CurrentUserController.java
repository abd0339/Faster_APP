package com.faster.backend.controller;

import com.faster.backend.entity.User;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.AccountService;
import com.faster.backend.service.EmailVerificationService;
import com.faster.backend.service.NameService;
import com.faster.backend.service.ProfilePhotoService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class CurrentUserController {

    private final AuthenticatedUserResolver authResolver;
    private final AccountService accountService;
    private final EmailVerificationService emailVerificationService;
    private final NameService nameService;
    private final ProfilePhotoService photoService;

    // ─── GET /api/users/me ────────────────────────────
    @GetMapping("/api/users/me")
    public Map<String, Object> me(Authentication auth) {
        User user = authResolver.resolve(auth);
        Map<String, Object> me = new java.util.HashMap<>();
        me.put("id", user.getId());
        me.put("role", user.getRole());
        me.put("isEmailVerified", Boolean.TRUE.equals(user.getIsEmailVerified()));
        me.put("photoUrl", user.getPhotoUrl());
        return me;
    }

    // ─── Profile picture (stores and drivers) ─────────
    @PostMapping("/api/users/me/photo")
    public Map<String, Object> uploadPhoto(
            @RequestParam("image") MultipartFile image, Authentication auth) {
        User user = photoService.upload(authResolver.resolveId(auth), image);
        return Map.of("message", "Picture updated", "photoUrl", user.getPhotoUrl());
    }

    @DeleteMapping("/api/users/me/photo")
    public Map<String, Object> removePhoto(Authentication auth) {
        photoService.remove(authResolver.resolveId(auth));
        return Map.of("message", "Picture removed");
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

    // ─── PATCH /api/users/me/name ─────────────────────
    // For a store, this is the store name customers see.
    @PatchMapping("/api/users/me/name")
    public Map<String, Object> changeName(
            @Valid @RequestBody NameRequest request, Authentication auth) {
        User user = nameService.changeOwnName(authResolver.resolveId(auth), request.getFullName());
        return Map.of("message", "Name updated", "fullName", user.getFullName());
    }

    @Data
    public static class NameRequest {
        @NotBlank(message = "Name is required")
        @jakarta.validation.constraints.Size(max = 100, message = "Name is too long")
        private String fullName;
    }

    @Data
    public static class DeleteAccountRequest {
        @NotBlank(message = "Password is required")
        @jakarta.validation.constraints.Size(max = 72, message = "Password must be at most 72 characters")
        private String password;
    }
}
