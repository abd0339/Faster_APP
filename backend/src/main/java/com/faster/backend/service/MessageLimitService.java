package com.faster.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.UserRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Keeps one account, or one bad day, from spending all the SMS money.
 *
 * Every order with a recipient's phone sends messages we pay for, to a number
 * the sender typed. When the counter cannot be read nothing paid is sent: an
 * order without its message still works, an empty Twilio balance stops sign-ups.
 */
@Slf4j
@Service
public class MessageLimitService {

    private static final String SENDER_PREFIX = "messages:sender:";
    private static final String ORDERS_KEY = "messages:day:orders";
    private static final String CODES_KEY = "messages:day:codes";

    private final RedisDailyCounterService counter;
    private final UserRepository userRepository;
    private final EmailService emailService;
    private final int maxPerCustomer;
    private final int maxPerStore;
    private final int maxOrderMessages;
    private final int maxCodes;

    public MessageLimitService(
            RedisDailyCounterService counter,
            UserRepository userRepository,
            EmailService emailService,
            @Value("${app.messages.max-per-customer-day:10}") int maxPerCustomer,
            @Value("${app.messages.max-per-store-day:100}") int maxPerStore,
            @Value("${app.messages.max-order-messages-day:300}") int maxOrderMessages,
            @Value("${app.messages.max-codes-day:300}") int maxCodes) {
        this.counter = counter;
        this.userRepository = userRepository;
        this.emailService = emailService;
        this.maxPerCustomer = maxPerCustomer;
        this.maxPerStore = maxPerStore;
        this.maxOrderMessages = maxOrderMessages;
        this.maxCodes = maxCodes;
    }

    /** Call before saving an order that has a recipient's phone. */
    public void checkSender(User sender) {
        int max = sender.getRole() == User.Role.MERCHANT ? maxPerStore : maxPerCustomer;
        Long count = count(SENDER_PREFIX + sender.getId());
        if (count == null) {
            throw new BusinessException(
                    "Orders for another person are not available right now. Please try again in a few minutes.");
        }
        if (count > max) {
            log.warn("User {} reached the daily limit of {} orders for other people",
                    sender.getId(), max);
            throw new BusinessException("You can send " + max
                    + " orders to other people per day. Please try again tomorrow or contact support.");
        }
    }

    public boolean allowOrderMessage() {
        return allow(ORDERS_KEY, maxOrderMessages, "order messages");
    }

    public boolean allowCode() {
        return allow(CODES_KEY, maxCodes, "verification codes");
    }

    private boolean allow(String key, int max, String what) {
        Long count = count(key);
        if (count == null) {
            return false;
        }
        if (count == max + 1L) {
            tellAdmins(max, what);
        }
        return count <= max;
    }

    private Long count(String key) {
        try {
            return counter.incrementWithDailyWindow(key);
        } catch (Exception e) {
            log.error("Message counter unavailable, nothing paid is sent: {}", e.getMessage());
            return null;
        }
    }

    private void tellAdmins(int max, String what) {
        log.error("Daily limit of {} {} reached, no more are sent today", max, what);
        userRepository.findByRole(User.Role.ADMIN).stream()
                .map(User::getEmail)
                .filter(email -> email != null && !email.isBlank())
                .forEach(email -> emailService.sendAdminAlert(email,
                        "Faster: daily SMS limit reached",
                        "The limit of " + max + " " + what + " per day is reached. "
                                + "No more are sent until the 24 hours are over. "
                                + "Please check the message log for unusual senders."));
    }
}
