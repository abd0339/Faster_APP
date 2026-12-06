package com.faster.backend.controller;

import com.faster.backend.entity.User;
import com.faster.backend.security.AuthenticatedUserResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class CurrentUserController {

    private final AuthenticatedUserResolver authResolver;

    // ─── GET /api/users/me ────────────────────────────
    @GetMapping("/api/users/me")
    public Map<String, Object> me(Authentication auth) {
        User user = authResolver.resolve(auth);
        return Map.of("id", user.getId(), "role", user.getRole());
    }
}
