package com.faster.backend.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.faster.backend.entity.ChatMessage;
import com.faster.backend.util.UtcTimestampSerializer;

import tools.jackson.databind.annotation.JsonSerialize;

/**
 * The chat of an order as one side sees it. Once the order has ended (open is
 * false) nobody sees the messages any more.
 *
 * @param topic      where new messages arrive
 * @param otherRead  the newest message the other side has read
 * @param unread     messages of the other side I have not read
 */
public record ChatView(boolean open, String topic, Long me, String otherName,
        List<Message> messages, long otherRead, long unread) {

    public record Message(Long id, Long senderId, String clientId, String text,
            @JsonSerialize(using = UtcTimestampSerializer.class) LocalDateTime sentAt) {

        public static Message of(ChatMessage message) {
            return new Message(message.getId(), message.getSenderId(), message.getClientId(),
                    message.getText(), message.getCreatedAt());
        }
    }
}
