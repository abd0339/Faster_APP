package com.faster.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ChatSendRequest(
        @NotBlank(message = "Invalid message key")
        @Pattern(regexp = "[A-Za-z0-9-]{8,40}", message = "Invalid message key")
        String clientId,
        @NotBlank(message = "Write a message first")
        @Size(max = 500, message = "Your message is too long (500 characters max)")
        String text) {
}
