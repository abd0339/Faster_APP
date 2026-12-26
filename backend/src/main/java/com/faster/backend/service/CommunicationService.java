package com.faster.backend.service;

import com.faster.backend.entity.MessageLog;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.MessageLogRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.Mask;
import com.faster.backend.util.PhoneNumbers;
import com.faster.backend.util.SmsText;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

// ─────────────────────────────────────────────────────
// CommunicationService — Twilio ONLY.
//
// FIX (channel default flipped): WhatsApp requires an
// approved Meta Message Template for any message to someone
// who hasn't messaged the business first — confirmed via
// real testing that this blocks OTP, tracking links, and
// broadcasts alike for brand-new recipients (error 63016,
// every time, no exceptions). No approved template exists
// yet. SMS has no such restriction and is proven 100%
// reliable for real Lebanese numbers. SMS is now the
// default/primary channel platform-wide; WhatsApp remains
// available and will become useful again once a Message
// Template is approved by Meta — a separate, future task.
//
// Much simpler than Vonage here: BOTH channels use the same
// Messages API endpoint with simple Basic Auth (Account SID
// + Auth Token) — no JWT, no private key file to manage.
//
// TWO CHANNELS, CALLER CHOOSES:
//   Channel.SMS (default/primary) — sent through the
//     Messaging Service (alphanumeric sender "FasterApp"
//     with a real phone number as automatic fallback —
//     Twilio picks whichever actually works per destination
//     country, so Lebanon is handled correctly either way).
//   Channel.WHATSAPP (available, not yet reliable for new
//     contacts) — sent via the approved WhatsApp Business
//     sender. Works fine for anyone who has messaged the
//     business first; fails with error 63016 for anyone who
//     hasn't, until a Message Template is approved.
//
// Every message is logged to message_logs (channel + status)
// for audit. A failed send NEVER throws back to the caller —
// logged and swallowed, so a broken provider can never block
// an order or registration from completing.
// ─────────────────────────────────────────────────────
@Slf4j
@Service
@RequiredArgsConstructor
public class CommunicationService {

        private final MessageLogRepository messageLogRepository;
        private final RestTemplate restTemplate;

        // NEW: used to check whether an "offline" recipient is really
        // already a registered user — if so we reach them by FREE push
        // instead of paid SMS. See sendO2OTrackingLink.
        private final UserRepository userRepository;
        private final PushNotificationService pushNotificationService;
        private final TrackingLinks trackingLinks;
        private final MessageLimitService messageLimits;

        public enum Channel {
                WHATSAPP, SMS
        }

        @Value("${twilio.default-channel:SMS}")
        private String defaultChannelName;

        // ─── Twilio credentials — same for both channels ──
        @Value("${twilio.account-sid:}")
        private String twilioAccountSid;

        @Value("${twilio.auth-token:}")
        private String twilioAuthToken;

        // ─── SMS — routed through the Messaging Service ───
        // Twilio automatically picks the Alphanumeric Sender
        // ("FasterApp") or the pooled phone number, whichever
        // actually works for the destination country.
        @Value("${twilio.messaging-service-sid:}")
        private String twilioMessagingServiceSid;

        private static final String TWILIO_MESSAGES_URL = "https://api.twilio.com/2010-04-01/Accounts/%s/Messages.json";

        // ─────────────────────────────────────────────────
        // PUBLIC API — message types the system sends
        // ─────────────────────────────────────────────────

        // ─────────────────────────────────────────────────
        // O2O TRACKING LINK — push first, SMS as fallback
        //
        // The recipient is "offline" only in the sense that the
        // SENDER typed their phone number instead of picking them
        // from a list. They may already be a user of this app.
        //
        // If they are, we reach them by FCM push — free, and with
        // live in-app tracking — instead of a ~$0.36 SMS. As the
        // user base grows the SMS bill SHRINKS rather than rising
        // with order volume.
        //
        // IMPORTANT (deadlock avoided): the push invites the
        // recipient to SHARE THEIR EXACT LOCATION, but this is
        // purely optional refinement. The order already has a
        // destination — the address the sender typed — and a
        // computed fee. If the recipient ignores the push entirely,
        // the delivery proceeds normally on the typed address.
        // Confirmation only makes the fee more accurate; it is
        // never required for the order to work.
        // ─────────────────────────────────────────────────
        // FIX: this ran the blocking Twilio HTTP call (postToTwilio) on
        // the caller's own request thread -- for sendO2OTrackingLink and
        // sendDriverAssignedNotification below, that caller is
        // OrderService's createOrder/acceptOrder transaction, the same
        // kind of blocking-call-inside-a-transaction problem
        // PushNotificationService.sendToUser was already given @Async
        // for. Every method here is already a fire-and-forget void with
        // failures swallowed inside sendMessage's own try/catch, so
        // dispatching off-thread changes nothing about caller behavior.
        @Async("communicationExecutor")
        public void sendO2OTrackingLink(Order order) {
                if (order.getOfflineCustomerPhone() == null
                                || order.getOfflineCustomerPhone().isBlank())
                        return;

                String trackingUrl = trackingLinks.urlFor(order.getTrackingCode());

                var existingUser = userRepository
                                .findByPhone(order.getOfflineCustomerPhone());

                if (existingUser.isPresent()
                                && pushNotificationService.canReach(existingUser.get().getId())) {
                        User recipient = existingUser.get();

                        // Wording deliberately says "confirm" as an
                        // optional improvement, not a required step —
                        // the delivery is already going ahead.
                        pushNotificationService.sendToUser(
                                        recipient.getId(),
                                        "A delivery is on its way to you",
                                        "Order " + order.getTrackingCode()
                                                        + " - pay $" + order.getGrandTotal()
                                                        + " cash. Tap to track, or share your exact"
                                                        + " location to help your driver find you.",
                                        Map.of("type", "incoming_delivery",
                                                        "orderId", String.valueOf(order.getId()),
                                                        "trackingCode", order.getTrackingCode()));

                        logPush(order.getOfflineCustomerPhone(),
                                        MessageLog.MessageType.O2O_TRACKING_LINK,
                                        "Incoming delivery push for " + order.getTrackingCode(), order);

                        log.info("✅ O2O recipient is a registered user - sent FREE "
                                        + "push instead of SMS (saved ~$0.36)");
                        return;
                }

                sendMessage(order.getOfflineCustomerPhone(),
                                buildO2OMessage(order, trackingUrl),
                                MessageLog.MessageType.O2O_TRACKING_LINK,
                                order.getId(), order.getTrackingCode(), defaultChannel());
        }

        // Same push-first rule as the tracking link above.
        @Async("communicationExecutor")
        public void sendDriverAssignedNotification(Order order) {
                if (order.getOfflineCustomerPhone() == null
                                || order.getOfflineCustomerPhone().isBlank())
                        return;
                if (order.getDriver() == null)
                        return;

                String trackingUrl = trackingLinks.urlFor(order.getTrackingCode());
                String driverName = order.getDriver().getFullName();
                String vehicleType = order.getDriver().getVehicleType() != null
                                ? order.getDriver().getVehicleType()
                                : "vehicle";
                String plate = order.getDriver().getVehiclePlate() != null
                                ? order.getDriver().getVehiclePlate()
                                : "";

                var existingUser = userRepository
                                .findByPhone(order.getOfflineCustomerPhone());

                if (existingUser.isPresent()
                                && pushNotificationService.canReach(existingUser.get().getId())) {
                        pushNotificationService.sendToUser(
                                        existingUser.get().getId(),
                                        "Your driver is on the way",
                                        driverName + " (" + vehicleType
                                                        + (plate.isBlank() ? "" : ", " + plate)
                                                        + ") is heading to you.",
                                        Map.of("type", "driver_assigned",
                                                        "orderId", String.valueOf(order.getId()),
                                                        "trackingCode", order.getTrackingCode()));
                        log.info("✅ Driver-assigned push sent free (saved ~$0.36)");
                        return;
                }

                sendMessage(order.getOfflineCustomerPhone(),
                                "Faster App: your driver" + before(" ", driverName, 30) + " ("
                                                + vehicleType + before(", ", plate, 20)
                                                + ") is on the way. Track: " + trackingUrl,
                                MessageLog.MessageType.O2O_DRIVER_ASSIGNED,
                                order.getId(), order.getTrackingCode(), defaultChannel());
        }

        // The recipient knows from the first message that something is coming.
        @Async("communicationExecutor")
        public void sendOrderCancelledNotification(Order order) {
                String phone = order.getOfflineCustomerPhone();
                if (phone == null || phone.isBlank())
                        return;

                String text = "order " + order.getTrackingCode()
                                + " was cancelled and will not come. You have nothing to pay.";
                var existingUser = userRepository.findByPhone(phone);
                if (existingUser.isPresent()
                                && pushNotificationService.canReach(existingUser.get().getId())) {
                        pushNotificationService.sendToUser(existingUser.get().getId(),
                                        "Delivery cancelled", "The " + text,
                                        Map.of("type", "incoming_delivery",
                                                        "orderId", String.valueOf(order.getId()),
                                                        "trackingCode", order.getTrackingCode()));
                        logPush(phone, MessageLog.MessageType.O2O_TRACKING_LINK, text, order);
                        return;
                }
                sendMessage(phone, "Faster App: " + text,
                                MessageLog.MessageType.O2O_TRACKING_LINK,
                                order.getId(), order.getTrackingCode(), defaultChannel());
        }

        @Async("communicationExecutor")
        public void sendDriverDebtNotification(User driver, String amountDue) {
                if (driver.getPhone() == null)
                        return;

                String debt = "your outstanding commission is $" + amountDue
                                + ". Please settle via OMT or WishMoney, then send"
                                + " your receipt to the admin on WhatsApp to"
                                + " reactivate your account.";

                if (pushNotificationService.canReach(driver.getId())) {
                        pushNotificationService.sendToUser(driver.getId(), "Commission to pay",
                                        "Hello " + driver.getFullName() + ", " + debt,
                                        Map.of("type", "debt_notice"));
                        logPush(driver.getPhone(),
                                        MessageLog.MessageType.DRIVER_DEBT_NOTIFICATION, debt, null);
                        return;
                }

                String message = "Faster App: hello" + before(" ", driver.getFullName(), 30) + ", " + debt;

                sendMessage(driver.getPhone(), message,
                                MessageLog.MessageType.DRIVER_DEBT_NOTIFICATION,
                                null, null, defaultChannel());
        }

        private static String announcement(String text) {
                return "Faster App: " + text + " - The Faster Team";
        }

        /** Refuses an announcement that could not be read as an SMS. */
        public void checkAnnouncement(String phone, String text) {
                var user = userRepository.findByPhone(phone);
                if (user.isPresent() && pushNotificationService.canReach(user.get().getId())) {
                        return; // A push can carry any language.
                }
                if (SmsText.losesWords(text)) {
                        throw new BusinessException("This person gets an SMS, which can only use"
                                        + " Latin letters. Please write the message in English or French.");
                }
                if (SmsText.parts(SmsText.clean(announcement(text))) > 2) {
                        throw new BusinessException(
                                        "This message is too long for an SMS. Please use at most 270 characters.");
                }
        }

        @Async("communicationExecutor")
        public void sendPlatformAnnouncement(String phone, String announcementText) {
                if (phone == null || phone.isBlank())
                        return;

                var user = userRepository.findByPhone(phone);
                if (user.isPresent() && pushNotificationService.canReach(user.get().getId())) {
                        pushNotificationService.sendToUser(user.get().getId(), "Faster App",
                                        announcementText, Map.of("type", "announcement"));
                        logPush(phone, MessageLog.MessageType.PLATFORM_ANNOUNCEMENT,
                                        announcementText, null);
                        return;
                }

                String message = announcement(announcementText);

                sendMessage(phone, message,
                                MessageLog.MessageType.PLATFORM_ANNOUNCEMENT,
                                null, null, defaultChannel());
        }

        @Async("communicationExecutor")
        public void sendOtpMessage(String phone, String messageBody) {
                sendOtpMessage(phone, messageBody, defaultChannel());
        }

        // Explicit channel choice — called when the user taps
        // "Resend via SMS instead" after not receiving the
        // WhatsApp OTP. See AuthService.resendOtp().
        @Async("communicationExecutor")
        public void sendOtpMessage(String phone, String messageBody, Channel channel) {
                if (phone == null || phone.isBlank())
                        return;
                sendMessage(phone, messageBody,
                                MessageLog.MessageType.OTP_VERIFICATION,
                                null, null, channel);
        }

        // ─────────────────────────────────────────────────
        // CORE SEND — routes to WhatsApp or SMS
        // ─────────────────────────────────────────────────
        private void sendMessage(
                        String toPhone, String text, MessageLog.MessageType type,
                        Long orderId, String trackingCode, Channel channel) {

                String body = channel == Channel.SMS ? SmsText.clean(text) : text;
                MessageLog msgLog = MessageLog.builder()
                                .recipientPhone(toPhone)
                                .messageType(type)
                                .provider("twilio")
                                .channel(channel.name())
                                // Codes can reset a password: never store them.
                                .messageBody(type == MessageLog.MessageType.OTP_VERIFICATION
                                                ? body.replaceAll("\\b[0-9]{6}\\b", "******")
                                                : body)
                                .status(MessageLog.DeliveryStatus.PENDING)
                                .relatedOrderId(orderId)
                                .trackingCode(trackingCode)
                                .build();

                if (!allowed(type)) {
                        msgLog.setStatus(MessageLog.DeliveryStatus.FAILED);
                        msgLog.setErrorMessage("Not sent: daily limit reached");
                        messageLogRepository.save(msgLog);
                        return;
                }
                msgLog = messageLogRepository.save(msgLog);

                try {
                        String providerMessageId = (channel == Channel.WHATSAPP)
                                        ? sendViaTwilioWhatsApp(toPhone, body)
                                        : sendViaTwilioSms(toPhone, body);

                        msgLog.setStatus(MessageLog.DeliveryStatus.SENT);
                        msgLog.setProviderMessageId(providerMessageId);
                        messageLogRepository.save(msgLog);

                        log.info("✅ Message sent via twilio/{} to {} | type={} | id={}",
                                        channel, Mask.phone(toPhone), type, providerMessageId);

                } catch (Exception e) {
                        msgLog.setStatus(MessageLog.DeliveryStatus.FAILED);
                        msgLog.setErrorMessage(e.getMessage());
                        messageLogRepository.save(msgLog);

                        log.error("❌ Message failed via twilio/{} to {} | type={} | error={}",
                                        channel, Mask.phone(toPhone), type, Mask.text(e.getMessage()));
                }
        }

        // So that the admin's list also shows who was reached without an SMS.
        private void logPush(String phone, MessageLog.MessageType type, String body, Order order) {
                messageLogRepository.save(MessageLog.builder()
                                .recipientPhone(phone)
                                .messageType(type)
                                .provider("fcm")
                                .channel("PUSH")
                                .messageBody(body)
                                .status(MessageLog.DeliveryStatus.SENT)
                                .relatedOrderId(order == null ? null : order.getId())
                                .trackingCode(order == null ? null : order.getTrackingCode())
                                .build());
        }

        // What an admin sends on purpose is not limited.
        private boolean allowed(MessageLog.MessageType type) {
                return switch (type) {
                        case OTP_VERIFICATION -> messageLimits.allowCode();
                        case O2O_TRACKING_LINK, O2O_DRIVER_ASSIGNED ->
                                messageLimits.allowOrderMessage();
                        default -> true;
                };
        }

        // ─────────────────────────────────────────────────
        // TWILIO SMS — via Messaging Service
        // Twilio automatically selects the Alphanumeric Sender
        // ("FasterApp") or falls back to the pooled phone number
        // depending on what the destination country supports.
        // ─────────────────────────────────────────────────
        private String sendViaTwilioSms(String toPhone, String body) {
                String url = String.format(TWILIO_MESSAGES_URL, twilioAccountSid);

                MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
                form.add("To", PhoneNumbers.normalize(toPhone));
                form.add("MessagingServiceSid", twilioMessagingServiceSid);
                form.add("Body", body);

                return postToTwilio(url, form);
        }

        // ─────────────────────────────────────────────────
        // TWILIO WHATSAPP — via the same Messaging Service pool
        // FIX: your WhatsApp Business sender (+17124301474,
        // "Faster Delivery App") is now registered IN the same
        // Messaging Service senders pool as the SMS senders —
        // no more sandbox, no more hardcoded number. Twilio
        // auto-routes to the WhatsApp-capable sender in the pool
        // whenever "To" has a whatsapp: prefix, exactly like it
        // auto-picks Alphanumeric vs phone number for plain SMS.
        // ─────────────────────────────────────────────────
        private String sendViaTwilioWhatsApp(String toPhone, String body) {
                String url = String.format(TWILIO_MESSAGES_URL, twilioAccountSid);

                MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
                form.add("To", "whatsapp:" + PhoneNumbers.normalize(toPhone));
                form.add("MessagingServiceSid", twilioMessagingServiceSid);
                form.add("Body", body);

                return postToTwilio(url, form);
        }

        private String postToTwilio(String url, MultiValueMap<String, String> form) {
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
                headers.setBasicAuth(twilioAccountSid, twilioAuthToken);

                HttpEntity<MultiValueMap<String, String>> entity = new HttpEntity<>(form, headers);

                ResponseEntity<Map> response = restTemplate.exchange(
                                url, HttpMethod.POST, entity, Map.class);

                Map<?, ?> responseBody = response.getBody();
                if (responseBody == null || responseBody.get("sid") == null) {
                        throw new BusinessException(
                                        "Twilio returned empty response: " + response.getStatusCode());
                }

                Object errorCode = responseBody.get("error_code");
                if (errorCode != null) {
                        Object errorMsg = responseBody.get("error_message");
                        throw new BusinessException(
                                        "Twilio error " + errorCode + ": " + errorMsg);
                }

                return responseBody.get("sid").toString();
        }

        // ─────────────────────────────────────────────────
        // MESSAGE BUILDER — O2O full message
        // ─────────────────────────────────────────────────
        private String buildO2OMessage(Order order, String trackingUrl) {
                String address = order.getDeliveryAddress() != null
                                ? order.getDeliveryAddress()
                                : order.getOfflineCustomerLandmark();

                return "Faster App: " + whatIsComing(order)
                                + before(" to ", address, 40)
                                + ". Order " + order.getTrackingCode()
                                + ". Total to pay: $" + order.getGrandTotal()
                                + " cash. You will get a message when a driver takes it."
                                + " Track: " + trackingUrl;
        }

        private static String whatIsComing(Order order) {
                if (order.getMerchant() != null) {
                        return "your order" + before(" from ", order.getMerchant().getFullName(), 30);
                }
                String sender = order.getCustomer() == null || order.getCustomer().getFullName() == null
                                ? "" : order.getCustomer().getFullName().trim().split("\\s+")[0];
                sender = SmsText.part(sender, 30);
                String who = sender.isEmpty() ? "someone" : sender;
                return order.getOrderType() == Order.OrderType.MOBILITY
                                ? who + " booked a ride for you"
                                : who + " is sending you a parcel";
        }

        // Nothing at all when the name cannot be written in an SMS.
        private static String before(String words, String name, int max) {
                String part = SmsText.part(name, max);
                return part.isEmpty() ? "" : words + part;
        }

        // ─────────────────────────────────────────────────
        // HELPERS
        // ─────────────────────────────────────────────────
        private Channel defaultChannel() {
                try {
                        return Channel.valueOf(defaultChannelName.toUpperCase());
                } catch (Exception e) {
                        // Fallback if the configured value is invalid —
                        // SMS, matching the platform default (WhatsApp
                        // is blocked by Meta for new contacts).
                        return Channel.SMS;
                }
        }
}
