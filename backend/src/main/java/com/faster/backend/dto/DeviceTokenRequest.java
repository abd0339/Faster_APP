package com.faster.backend.dto;

import jakarta.validation.constraints.Size;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** Body for POST /api/devices/register */
@Data
public class DeviceTokenRequest {

    @NotBlank(message = "FCM token is required")
    @Size(max = 512, message = "Device token is too long")
    private String fcmToken;

    // ANDROID / IOS / WEB — informational only
    @Size(max = 20, message = "Platform is too long")
    private String platform;
}