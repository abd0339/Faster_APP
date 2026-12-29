package com.faster.backend.dto;

import jakarta.validation.constraints.Positive;

public record ChatReadRequest(@Positive(message = "Invalid message") long lastId) {
}
