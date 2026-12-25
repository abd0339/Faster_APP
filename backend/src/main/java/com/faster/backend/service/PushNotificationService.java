package com.faster.backend.service;

import com.faster.backend.entity.DeviceToken;
import com.faster.backend.repository.DeviceTokenRepository;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.ApnsConfig;
import com.google.firebase.messaging.Aps;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import com.google.firebase.messaging.WebpushConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * PushNotificationService — Phase 4 (FCM).
 *
 * Purely ADDITIVE: sends a push to every device a user is
 * logged into, ALONGSIDE the existing WebSocket broadcasts
 * and Twilio messages already fired at each order lifecycle
 * event — never replacing them. If Firebase Admin SDK was
 * never initialized (missing service account, same guard as
 * FirebaseConfig — see that class), or a specific device's
 * token is invalid, this is logged and swallowed. A push
 * failure can NEVER block an order from updating or a
 * notification from being sent through the other channels.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushNotificationService {

    private final DeviceTokenRepository deviceTokenRepository;

    // iPhones show a notification without sound or vibration unless the
    // message asks for one.
    private static final ApnsConfig IOS_CONFIG = ApnsConfig.builder()
            .setAps(Aps.builder().setSound("default").build())
            .build();

    // Self-injected proxy reference. sendToToken below is called from
    // sendToUser's loop (itself @Async), so by the time a dead-token
    // cleanup is needed there's no transaction on the current thread —
    // routing the cleanup through `self` (rather than a plain call,
    // which bypasses Spring's proxy the same way LedgerService's own
    // self-invocation issue did) lets removeDeadToken's own
    // @Transactional actually take effect. @Lazy breaks the
    // construction-time circular reference to this same bean.
    @Lazy
    @Autowired
    private PushNotificationService self;

    /** Whether the person uses the app on a device that gets pushes. */
    public boolean canReach(Long userId) {
        return deviceTokenRepository.existsByUserId(userId);
    }

    /**
     * Sends a push to every device the given user is
     * registered on. [data] is optional extra payload the
     * Flutter app can use to route a tap on the notification
     * (e.g. {"type": "order_status", "orderId": "123"}).
     *
     * @Async — this is called from inside OrderService.updateStatus's
     * transaction, which (for DELIVERED) is also holding the driver's
     * row lock from LedgerService.recordDriverCommission. Running the
     * blocking FirebaseMessaging HTTP call on the request thread would
     * hold that lock for however long Firebase takes to respond; firing
     * it on a separate thread lets the transaction commit (and release
     * the lock) immediately instead. Requires @EnableAsync on
     * BackendApplication. Call site never awaits a result or an
     * exception from this method, matching the class's existing
     * "never blocking, failures swallowed" contract.
     */
    @Async("pushNotificationExecutor")
    public void sendToUser(Long userId, String title, String body,
            Map<String, String> data) {
        send(deviceTokenRepository.findByUserId(userId), title, body, data, null);
    }

    /**
     * Same push to several users, for something only useful for a short
     * time. Delivered urgently, so it wakes a sleeping phone, and dropped if
     * a phone is unreachable for longer than {@code expiresAfter}.
     */
    @Async("pushNotificationExecutor")
    public void sendUrgentToUsers(List<Long> userIds, String title, String body,
            Map<String, String> data, Duration expiresAfter) {
        send(deviceTokenRepository.findByUserIdIn(userIds), title, body, data, expiresAfter);
    }

    private void send(List<DeviceToken> devices, String title, String body,
            Map<String, String> data, Duration expiresAfter) {

        if (devices.isEmpty()) {
            // Perfectly normal — user has no registered device
            // (never opened the app on a version with FCM, or
            // never granted notification permission). Not an error.
            return;
        }

        // FIX: this used to call sendToToken (one blocking FirebaseMessaging
        // HTTP call) per device, in a sequential loop — a user logged into
        // several devices paid for every extra device in added latency.
        // sendEachForMulticast sends the whole batch (up to 500 tokens) in
        // one call; a per-token failure in the response is handled exactly
        // like sendToToken's old catch block did (dead-token cleanup for
        // UNREGISTERED/INVALID_ARGUMENT, log-and-swallow otherwise).
        List<String> tokens = devices.stream()
                .map(DeviceToken::getFcmToken)
                .toList();

        try {
            Notification notification = Notification.builder()
                    .setTitle(title)
                    .setBody(body)
                    .build();

            MulticastMessage.Builder messageBuilder = MulticastMessage.builder()
                    .addAllTokens(tokens)
                    .setNotification(notification)
                    .setApnsConfig(IOS_CONFIG);

            if (data != null) {
                messageBuilder.putAllData(data);
            }
            if (expiresAfter != null) {
                messageBuilder
                        .setAndroidConfig(AndroidConfig.builder()
                                .setPriority(AndroidConfig.Priority.HIGH)
                                .setTtl(expiresAfter.toMillis())
                                .build())
                        .setApnsConfig(ApnsConfig.builder()
                                .setAps(Aps.builder().setSound("default").build())
                                .putHeader("apns-priority", "10")
                                .putHeader("apns-expiration", String.valueOf(
                                        Instant.now().plus(expiresAfter).getEpochSecond()))
                                .build())
                        .setWebpushConfig(WebpushConfig.builder()
                                .putHeader("TTL", String.valueOf(expiresAfter.toSeconds()))
                                .putHeader("Urgency", "high")
                                .build());
            }

            BatchResponse response = FirebaseMessaging.getInstance()
                    .sendEachForMulticast(messageBuilder.build());

            List<SendResponse> responses = response.getResponses();
            for (int i = 0; i < responses.size(); i++) {
                handleSendResponse(tokens.get(i), responses.get(i));
            }

        } catch (IllegalStateException e) {
            // FirebaseApp never initialized — same config issue
            // FirebaseConfig already warns about at startup.
            // Never let this bubble up and break the caller.
            log.warn("Push not sent — Firebase not initialized: {}",
                    e.getMessage());
        } catch (Exception e) {
            log.error("❌ Unexpected push failure | error={}", e.getMessage());
        }
    }

    // One multicast recipient's outcome — same handling sendToToken's
    // catch block used to do per blocking call, now per batch entry.
    private void handleSendResponse(String token, SendResponse response) {
        if (response.isSuccessful()) {
            log.info("✅ Push sent | token={}... | messageId={}",
                    token.substring(0, Math.min(12, token.length())),
                    response.getMessageId());
            return;
        }

        FirebaseMessagingException e = response.getException();
        MessagingErrorCode code = e != null ? e.getMessagingErrorCode() : null;

        if (code == MessagingErrorCode.UNREGISTERED
                || code == MessagingErrorCode.INVALID_ARGUMENT) {
            // Token is dead (app uninstalled, token rotated, malformed) —
            // clean it up so we stop trying. Routed through
            // self.removeDeadToken (see the `self` field comment) so the
            // derived delete query gets its own transaction even when this
            // runs on sendToUser's @Async thread, which has none of its
            // own. Guarded separately so a cleanup failure can never
            // escape and abort the rest of this response loop.
            try {
                self.removeDeadToken(token);
                log.info("🗑️ Removed dead device token after push failure");
            } catch (Exception cleanupError) {
                log.warn("Failed to remove dead device token "
                        + "(will retry on next push): {}",
                        cleanupError.getMessage());
            }
        } else {
            log.error("❌ Push failed | error={}",
                    e != null ? e.getMessage() : "unknown");
        }
    }

    /**
     * Sends to a single known FCM token directly — used when
     * the caller already has the token and doesn't need a
     * user lookup (rare; sendToUser above is the normal path).
     */
    public void sendToToken(String token, String title, String body,
            Map<String, String> data) {

        try {
            Message.Builder messageBuilder = Message.builder()
                    .setToken(token)
                    .setApnsConfig(IOS_CONFIG)
                    .setNotification(Notification.builder()
                            .setTitle(title)
                            .setBody(body)
                            .build());

            if (data != null) {
                messageBuilder.putAllData(data);
            }

            String response = FirebaseMessaging.getInstance()
                    .send(messageBuilder.build());

            log.info("✅ Push sent | token={}... | messageId={}",
                    token.substring(0, Math.min(12, token.length())), response);

        } catch (FirebaseMessagingException e) {
            if (e.getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED
                    || e.getMessagingErrorCode() == MessagingErrorCode.INVALID_ARGUMENT) {
                // Token is dead (app uninstalled, token rotated,
                // malformed) — clean it up so we stop trying. Routed
                // through self.removeDeadToken (see the `self` field
                // comment) so the derived delete query gets its own
                // transaction even when this runs on sendToUser's
                // @Async thread, which has none of its own. Guarded
                // separately so a cleanup failure can never escape
                // this catch block and abort sendToUser's per-device
                // loop for this user's remaining devices.
                try {
                    self.removeDeadToken(token);
                    log.info("🗑️ Removed dead device token after push failure");
                } catch (Exception cleanupError) {
                    log.warn("Failed to remove dead device token "
                            + "(will retry on next push): {}",
                            cleanupError.getMessage());
                }
            } else {
                log.error("❌ Push failed | error={}", e.getMessage());
            }
        } catch (IllegalStateException e) {
            // FirebaseApp never initialized — same config issue
            // FirebaseConfig already warns about at startup.
            // Never let this bubble up and break the caller.
            log.warn("Push not sent — Firebase not initialized: {}",
                    e.getMessage());
        } catch (Exception e) {
            log.error("❌ Unexpected push failure | error={}", e.getMessage());
        }
    }

    /**
     * Deletes a single dead FCM token. A derived deleteByX query needs
     * an active transaction to execute (same requirement as
     * unregisterDevice below) — split out so sendToToken's cleanup gets
     * one even when called from sendToUser's @Async thread.
     */
    @Transactional
    public void removeDeadToken(String token) {
        deviceTokenRepository.deleteByFcmToken(token);
    }

    /**
     * Registers or updates a device's FCM token for a user.
     * Upserts by token — if this exact token already exists
     * (same device re-registering), just updates which user
     * it belongs to instead of creating a duplicate row.
     */
    public void registerDevice(Long userId, String fcmToken, String platform) {
        DeviceToken device = deviceTokenRepository.findByFcmToken(fcmToken)
                .orElse(DeviceToken.builder()
                        .fcmToken(fcmToken)
                        .build());

        device.setUserId(userId);
        device.setPlatform(platform != null ? platform.toUpperCase() : "UNKNOWN");
        deviceTokenRepository.save(device);
    }

    /**
     * Unregisters a device — called on logout, so a signed-out
     * device stops receiving pushes meant for that user.
     *
     * FIX: derived delete queries (deleteByX) require an active
     * transaction to execute — without @Transactional here,
     * Spring throws "No EntityManager with actual transaction
     * available for current thread" the moment this runs.
     */
    @Transactional
    public void unregisterDevice(Long userId, String fcmToken) {
        deviceTokenRepository.deleteByUserIdAndFcmToken(userId, fcmToken);
    }
}