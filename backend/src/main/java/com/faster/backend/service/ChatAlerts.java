package com.faster.backend.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;

import com.faster.backend.repository.ChatRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The push notification about a new message. It waits a moment, because
 * whoever has the chat open has read it by then, and several messages in a row
 * make one notification. The text is not in it: notifications are shown on
 * locked phones and stay there after the chat has closed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatAlerts {

    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final Duration ONE_PER = Duration.ofSeconds(60);
    private static final String PREFIX = "chat:alert:";

    private final TaskScheduler dispatchScheduler;
    private final StringRedisTemplate redis;
    private final ChatRepository chats;
    private final PushNotificationService pushNotificationService;

    void newMessage(Long orderId, String trackingCode, Long driverId, Long receiverId,
            String senderName, Long messageId) {
        dispatchScheduler.schedule(() -> alert(
                orderId, trackingCode, driverId, receiverId, senderName, messageId),
                Instant.now().plus(WAIT));
    }

    /** They are looking: the next message they miss is worth a new alert. */
    void read(Long orderId, Long userId) {
        try {
            redis.delete(key(orderId, userId));
        } catch (RuntimeException e) {
            log.warn("Chat alert could not be reset: {}", e.getMessage());
        }
    }

    void alert(Long orderId, String trackingCode, Long driverId, Long receiverId,
            String senderName, Long messageId) {
        try {
            if (chats.lastRead(orderId, driverId, receiverId) >= messageId
                    || !Boolean.TRUE.equals(redis.opsForValue()
                            .setIfAbsent(key(orderId, receiverId), "1", ONE_PER))) {
                return;
            }
        } catch (RuntimeException e) {
            log.warn("Chat alert check failed, sending it: {}", e.getMessage());
        }
        pushNotificationService.sendToUser(receiverId,
                "New message from " + senderName,
                "Tap to read it. Order " + trackingCode,
                Map.of("type", receiverId.equals(driverId) ? "driver_chat" : "chat", "orderId", String.valueOf(orderId),
                        "trackingCode", trackingCode));
    }

    private static String key(Long orderId, Long userId) {
        return PREFIX + orderId + ":" + userId;
    }
}
