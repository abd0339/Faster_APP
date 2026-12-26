package com.faster.backend.controller;

import com.faster.backend.entity.MessageLog;
import com.faster.backend.repository.MessageLogRepository;
import com.faster.backend.security.TwilioSignature;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Webhook Twilio calls when a message's delivery status
 * changes — configured as the Status Callback URL.
 * (Set this in Twilio Console → Messaging → Services →
 * faster-app → Integration → Status Callback URL, or per
 * message if you prefer not to configure it globally.)
 *
 * Twilio posts these as application/x-www-form-urlencoded,
 * NOT JSON (this is the key difference from the old Vonage
 * webhook) — hence @RequestParam instead of @RequestBody.
 *
 * PUBLIC (no sign-in): Twilio's servers call this directly.
 * Their signature proves that it is them. It covers the address,
 * so the callback in the Twilio Console must be exactly
 * APP_BASE_URL + /api/webhooks/twilio/status.
 */
@Slf4j
@RestController
public class TwilioWebhookController {

    private static final String PATH = "/api/webhooks/twilio/status";

    private final MessageLogRepository messageLogRepository;
    private final String authToken;
    private final String url;

    public TwilioWebhookController(MessageLogRepository messageLogRepository,
            @Value("${twilio.auth-token:}") String authToken,
            @Value("${app.base.url:http://localhost:8080}") String baseUrl) {
        this.messageLogRepository = messageLogRepository;
        this.authToken = authToken;
        this.url = baseUrl + PATH;
    }

    // ─────────────────────────────────────────────────
    // POST /api/webhooks/twilio/status
    // Twilio's standard fields: MessageSid, MessageStatus,
    // ErrorCode (only present on failure)
    // ─────────────────────────────────────────────────
    @PostMapping(PATH)
    public ResponseEntity<Void> handleStatus(
            @RequestParam Map<String, String> form,
            @RequestHeader(value = "X-Twilio-Signature", required = false) String signature) {

        if (!TwilioSignature.isValid(authToken, url, form, signature)) {
            log.warn("Twilio status webhook without a valid signature refused");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String messageSid = form.get("MessageSid");
        String status = form.get("MessageStatus");
        String errorCode = form.get("ErrorCode");

        try {
            if (messageSid != null) {
                List<MessageLog> matches = messageLogRepository
                        .findByProviderMessageId(messageSid);

                for (MessageLog msgLog : matches) {
                    if ("delivered".equalsIgnoreCase(status)) {
                        msgLog.setStatus(MessageLog.DeliveryStatus.DELIVERED);
                        msgLog.setDeliveredAt(LocalDateTime.now());
                    } else if ("failed".equalsIgnoreCase(status)
                            || "undelivered".equalsIgnoreCase(status)) {
                        msgLog.setStatus(MessageLog.DeliveryStatus.FAILED);
                        msgLog.setErrorMessage(
                                "Twilio status: " + status
                                + (errorCode != null ? " (error " + errorCode + ")" : ""));
                    }
                    messageLogRepository.save(msgLog);
                }
            }

            log.info("📬 Twilio status webhook: sid={} status={} errorCode={}",
                    messageSid, status, errorCode);

        } catch (Exception e) {
            // Never let a malformed webhook throw a 500 —
            // Twilio retries aggressively on errors.
            log.warn("Twilio status webhook parse issue: {}", e.getMessage());
        }

        return ResponseEntity.ok().build();
    }
}
