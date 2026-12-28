package com.faster.backend.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The tracking link in the recipient's message.
 *
 * Drivers and stores see the tracking code, so the code alone only shows the
 * order. The key in the link proves that somebody got the message, and only
 * then may they set the delivery place. It is calculated from the code, so
 * nothing has to be stored.
 */
@Component
public class TrackingLinks {

    // Same letters as the tracking code: easy to read, and cheap in an SMS.
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int KEY_LENGTH = 10;

    private final byte[] secret;
    private final String baseUrl;

    public TrackingLinks(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.base.url:http://localhost:8080}") String baseUrl) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.baseUrl = baseUrl;
    }

    public String urlFor(String trackingCode) {
        return baseUrl + "/tracking/public/" + pathEndFor(trackingCode);
    }

    /** What follows /tracking/public/, for a button that already has the address. */
    public String pathEndFor(String trackingCode) {
        return trackingCode + "?k=" + keyFor(trackingCode);
    }

    public boolean isKeyFor(String trackingCode, String key) {
        return key != null && MessageDigest.isEqual(
                keyFor(trackingCode).getBytes(StandardCharsets.UTF_8),
                key.getBytes(StandardCharsets.UTF_8));
    }

    String keyFor(String trackingCode) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] hash = mac.doFinal(
                    ("recipient-link:" + trackingCode).getBytes(StandardCharsets.UTF_8));
            StringBuilder key = new StringBuilder(KEY_LENGTH);
            for (int i = 0; i < KEY_LENGTH; i++) {
                key.append(ALPHABET.charAt(hash[i] & 31));
            }
            return key.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot create the tracking key", e);
        }
    }
}
