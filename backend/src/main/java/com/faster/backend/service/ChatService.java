package com.faster.backend.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.faster.backend.dto.AdminChatMessage;
import com.faster.backend.dto.ChatView;
import com.faster.backend.entity.ChatMessage;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.ChatRepository;
import com.faster.backend.repository.OrderFeedbackRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.AfterCommit;
import com.faster.backend.util.UtcTimestampSerializer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The chat between the driver who carries an order and its customer. It opens
 * when a driver accepts and closes for both when the order ends or the driver
 * leaves. Every call checks both again: nothing is trusted from before.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    static final int KEPT_DAYS = 14;

    private static final int PER_MINUTE = 20;
    private static final int PER_ORDER = 300;

    private final ChatRepository chats;
    private final OrderRepository orders;
    private final UserRepository users;
    private final OrderFeedbackRepository feedback;
    private final OrderService orderService;
    private final ChatLimits limits;
    private final ChatAlerts alerts;
    private final SimpMessagingTemplate messagingTemplate;

    /** Where the messages of an order with this driver arrive. */
    public static String topic(Long orderId, Long driverId) {
        return "/topic/chat/" + orderId + "/" + driverId;
    }

    @Transactional(readOnly = true)
    public ChatView read(Long orderId, User user, long after) {
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));
        Room room = room(order, user);
        if (!room.open()) {
            return new ChatView(false, null, user.getId(), null, List.of(), 0, 0);
        }
        Long driverId = order.getDriver().getId();
        List<ChatMessage> messages = chats
                .findByOrderIdAndDriverIdAndIdGreaterThanOrderById(orderId, driverId, after);
        long read = chats.lastRead(orderId, driverId, user.getId());
        // The driver gets only the first name, as on the order.
        String otherName = driverId.equals(user.getId())
                ? OrderService.firstName(room.other().getFullName()) : room.other().getFullName();
        return new ChatView(true, topic(orderId, driverId), user.getId(), otherName,
                messages.stream().map(ChatView.Message::of).toList(),
                chats.lastRead(orderId, driverId, room.other().getId()),
                messages.stream().filter(message -> message.getId() > read
                        && !message.getSenderId().equals(user.getId())).count());
    }

    @Transactional
    public ChatView.Message send(Long orderId, User sender, String clientId, String text) {
        // Locked: the order cannot end or change its driver until this is
        // saved, so nothing is ever written into a closed chat.
        Order order = lockedOrder(orderId);
        Room room = room(order, sender);
        if (!room.open()) {
            throw new BusinessException("This chat is closed because the order has ended.");
        }
        ChatMessage before = chats.findByOrderIdAndSenderIdAndClientId(orderId, sender.getId(), clientId)
                .orElse(null);
        if (before != null) {
            return ChatView.Message.of(before);
        }
        String clean = text.replaceAll("[\\p{Cntrl}&&[^\n]]", " ")
                .replaceAll("\\n{3,}", "\n\n").strip();
        if (clean.isEmpty()) {
            throw new BusinessException("Write a message first");
        }
        limits.check("minute:" + orderId + ":" + sender.getId(), PER_MINUTE, Duration.ofMinutes(1),
                "You are sending messages too fast. Please wait a moment.");
        limits.check("order:" + orderId + ":" + sender.getId(), PER_ORDER, Duration.ofDays(1),
                "You have sent too many messages for this order. Please call instead.");

        Long driverId = order.getDriver().getId();
        boolean added = chats.add(orderId, driverId, sender.getId(), clientId, clean, LocalDateTime.now()) == 1;
        ChatView.Message message = ChatView.Message.of(chats
                .findByOrderIdAndSenderIdAndClientId(orderId, sender.getId(), clientId).orElseThrow());
        if (added) {
            Map<String, Object> event = new HashMap<>();
            event.put("type", "MESSAGE");
            event.put("id", message.id());
            event.put("senderId", message.senderId());
            event.put("clientId", clientId);
            event.put("text", message.text());
            event.put("sentAt", UtcTimestampSerializer.format(message.sentAt()));
            Long receiverId = room.other().getId();
            String senderName = OrderService.firstName(sender.getFullName());
            String trackingCode = order.getTrackingCode();
            AfterCommit.run(() -> {
                messagingTemplate.convertAndSend(topic(orderId, driverId), (Object) event);
                alerts.newMessage(orderId, trackingCode, driverId, receiverId, senderName, message.id());
            });
        }
        return message;
    }

    @Transactional
    public void markRead(Long orderId, User user, long lastId) {
        Order order = lockedOrder(orderId);
        if (!room(order, user).open()) {
            return;
        }
        Long driverId = order.getDriver().getId();
        if (chats.markRead(orderId, driverId, user.getId(), lastId, LocalDateTime.now()) == 0) {
            return;
        }
        long read = chats.lastRead(orderId, driverId, user.getId());
        AfterCommit.run(() -> {
            alerts.read(orderId, user.getId());
            messagingTemplate.convertAndSend(topic(orderId, driverId), (Object) Map.of(
                    "type", "READ", "userId", user.getId(), "lastId", read));
        });
    }

    /**
     * For support, and only when somebody reported a problem with the order.
     * Who looked, and when, is kept.
     */
    @Transactional
    public List<AdminChatMessage> readAsAdmin(Long orderId, Long adminId) {
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));
        boolean reported = order.getDisputeReason() != null
                || feedback.findByOrderId(orderId)
                        .filter(f -> Boolean.FALSE.equals(f.getDriverThumbsUp())).isPresent();
        if (!reported) {
            throw new BusinessException(
                    "A chat can only be read after a problem with its order was reported.");
        }
        chats.noteOpening(orderId, adminId, LocalDateTime.now());
        log.info("Admin {} opened the chat of order {}", adminId, orderId);
        List<ChatMessage> messages = chats.findByOrderIdOrderById(orderId);
        Set<Long> senders = messages.stream().map(ChatMessage::getSenderId).collect(Collectors.toSet());
        Map<Long, String> names = users.findAllById(senders).stream()
                .collect(Collectors.toMap(User::getId, User::getFullName));
        return messages.stream().map(message -> new AdminChatMessage(
                names.getOrDefault(message.getSenderId(), "Deleted user"),
                message.getSenderId().equals(message.getDriverId()),
                message.getText(), message.getCreatedAt())).toList();
    }

    @Scheduled(cron = "0 30 4 * * *", zone = "Asia/Beirut")
    @Transactional
    public void deleteOldChats() {
        LocalDateTime before = LocalDateTime.now().minusDays(KEPT_DAYS);
        int deleted = chats.deleteOlderThan(before);
        chats.deleteReadsOlderThan(before);
        if (deleted > 0) {
            log.info("{} chat messages older than {} days deleted", deleted, KEPT_DAYS);
        }
    }

    private Order lockedOrder(Long orderId) {
        return orders.findByIdForShare(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));
    }

    private record Room(boolean open, User other) {
    }

    // Refuses everybody who is not the driver of now or the customer.
    private Room room(Order order, User user) {
        User driver = order.getDriver();
        User customer = orderService.customerOf(order).orElse(null);
        boolean isDriver = driver != null && driver.getId().equals(user.getId());
        boolean isCustomer = customer != null && customer.getId().equals(user.getId());
        if (!isDriver && !isCustomer) {
            throw new ForbiddenException("You are not part of this order's chat");
        }
        boolean open = driver != null && customer != null && isDriver != isCustomer && order.carried();
        return new Room(open, isDriver ? customer : driver);
    }
}
