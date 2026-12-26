package com.faster.backend.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Twilio signs every call with our account's token: HMAC-SHA1 over the full
 * address, followed by each form field and its value, sorted by name.
 * https://www.twilio.com/docs/usage/security#validating-requests
 */
public final class TwilioSignature {

    private TwilioSignature() {
    }

    public static boolean isValid(String authToken, String url, Map<String, String> form, String signature) {
        if (authToken == null || authToken.isBlank() || signature == null) {
            return false;
        }
        StringBuilder signed = new StringBuilder(url);
        new TreeMap<>(form).forEach((name, value) -> signed.append(name).append(value));
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(authToken.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            byte[] expected = Base64.getEncoder().encode(
                    mac.doFinal(signed.toString().getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot check a Twilio signature", e);
        }
    }
}
