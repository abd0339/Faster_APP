package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.scheduling.TaskScheduler;

import com.faster.backend.repository.ChatRepository;

class ChatAlertsTest {

    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final ChatRepository chats = mock(ChatRepository.class);
    private final PushNotificationService push = mock(PushNotificationService.class);
    private final ChatAlerts alerts = new ChatAlerts(scheduler, redis, chats, push);

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
    }

    private void alert(long messageId) {
        alerts.alert(50L, "FST-1", 2L, 1L, "Samir", messageId);
    }

    @Test
    void aMessageWaitsBeforeItBecomesANotification() {
        alerts.newMessage(50L, "FST-1", 2L, 1L, "Samir", 7L);
        verifyNoInteractions(push);

        ArgumentCaptor<Runnable> later = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<Instant> when = ArgumentCaptor.forClass(Instant.class);
        verify(scheduler).schedule(later.capture(), when.capture());
        assertThat(when.getValue()).isAfter(Instant.now().plusSeconds(2));
        later.getValue().run();
        verify(push).sendToUser(eq(1L), eq("New message from Samir"), anyString(),
                eq(Map.of("type", "chat", "orderId", "50", "trackingCode", "FST-1")));
    }

    // Their apps open it in different places.
    @Test
    void theDriverGetsTheirOwnKind() {
        alerts.alert(50L, "FST-1", 2L, 2L, "Rana", 7L);
        verify(push).sendToUser(eq(2L), anyString(), anyString(),
                eq(Map.of("type", "driver_chat", "orderId", "50", "trackingCode", "FST-1")));
    }

    @Test
    void whoHasReadItHearsNothing() {
        when(chats.lastRead(50L, 2L, 1L)).thenReturn(7L);
        alert(7L);
        verifyNoInteractions(push);
        alert(8L);
        verify(push).sendToUser(anyLong(), anyString(), anyString(), any());
    }

    @Test
    void severalInARowMakeOneNotificationUntilSomebodyLooks() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true, false);
        alert(7L);
        alert(8L);
        verify(push).sendToUser(anyLong(), anyString(), anyString(), any());
        verifyNoMoreInteractions(push);

        alerts.read(50L, 1L);
        verify(redis).delete("chat:alert:50:1");
    }

    @Test
    void withoutRedisItIsSentAnyway() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("down"));
        alert(7L);
        verify(push).sendToUser(anyLong(), anyString(), anyString(), any());
    }
}
