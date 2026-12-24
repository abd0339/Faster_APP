package com.faster.backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RegisterRequest {

    // ─── Full Name ───────────────────────────────────
    @NotBlank(message = "Full name is required")
    @Size(min = 3, max = 50, message = "Full name must be between 3 and 50 characters")
    private String fullName;

    // ─── Phone ───────────────────────────────────────
    @NotBlank(message = "Phone number is required")
    @Pattern(regexp = "^\\+?[0-9]{7,15}$", message = "Phone number must be valid (e.g. +96170123456)")
    private String phone;

    // ─── Email ───────────────────────────────────────
    @NotBlank(message = "Email is required")
    @Email(message = "Email must be a valid format (e.g. name@example.com)")
    @Size(max = 254, message = "Email is too long")
    private String email;

    // ─── Password ────────────────────────────────────
    @NotBlank(message = "Password is required")
    @Size(min = 8, message = "Password must be at least 8 characters")
    @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).*$", message = "Password must contain at least one uppercase letter, one lowercase letter, and one number")
    @Size(max = 72, message = "Password must be at most 72 characters")
    private String password;

    // ─── Role ────────────────────────────────────────
    @NotBlank(message = "Role is required")
    @Pattern(regexp = "^(MERCHANT|DRIVER|CUSTOMER)$", message = "Role must be MERCHANT, DRIVER, or CUSTOMER")
    private String role;

    // ─── Terms ───────────────────────────────────────
    // Version the user ticked the box for; the app requires it.
    @Size(max = 20, message = "Invalid terms version")
    private String termsVersion;
}