package com.faster.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class LoginRequest {

    // ─── Can login with email OR phone ───────────────
    // Just send one of them, the other can be null
    @Size(max = 254, message = "Email is too long")
    private String email;

    @Size(max = 20, message = "Phone number is too long")
    private String phone;

    // ─── Password ────────────────────────────────────
    @NotBlank(message = "Password is required")
    @Size(min = 8, message = "Password must be at least 8 characters")
    // Not 72 as at registration: older accounts may have a longer one.
    @Size(max = 256, message = "Password is too long")
    private String password;
}