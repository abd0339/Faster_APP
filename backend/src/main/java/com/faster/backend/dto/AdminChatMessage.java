package com.faster.backend.dto;

import java.time.LocalDateTime;

import com.faster.backend.util.UtcTimestampSerializer;

import tools.jackson.databind.annotation.JsonSerialize;

public record AdminChatMessage(String sender, boolean fromDriver, String text,
        @JsonSerialize(using = UtcTimestampSerializer.class) LocalDateTime sentAt) {
}
