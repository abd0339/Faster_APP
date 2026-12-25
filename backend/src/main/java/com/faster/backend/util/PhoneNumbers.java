package com.faster.backend.util;

import java.util.Optional;

import com.faster.backend.exception.BusinessException;

/**
 * The one spelling of a phone number: "+", country code, number, without the
 * leading zero used inside Lebanon. Every number that comes in goes through
 * here, so one phone is always one account and one limit.
 */
public final class PhoneNumbers {

    private static final String LEBANON = "961";

    private PhoneNumbers() {
    }

    public static String normalize(String phone) {
        return parse(phone).orElseThrow(() -> new BusinessException(
                "Enter a valid phone number, for example +961 70 123 456"));
    }

    /** Empty when it cannot be a phone number. */
    public static Optional<String> parse(String phone) {
        if (phone == null) {
            return Optional.empty();
        }
        StringBuilder clean = new StringBuilder();
        for (char c : phone.trim().toCharArray()) {
            if (Character.isDigit(c)) {
                clean.append(Character.digit(c, 10)); // also Arabic digits
            } else if (c == '+') {
                clean.append(c);
            } else if (" -./()\u00A0\u200E\u200F\u202A\u202C".indexOf(c) < 0) {
                return Optional.empty();
            }
        }
        String number = clean.toString();
        if (number.startsWith("00")) {
            number = "+" + number.substring(2);
        }
        if (!number.startsWith("+")) {
            boolean lebanese = number.startsWith("0") || number.length() <= 8;
            number = "+" + (lebanese ? LEBANON : "") + number;
        }
        if (number.startsWith("+" + LEBANON)) {
            String national = number.substring(1 + LEBANON.length()).replaceFirst("^0", "");
            // 03, landlines, or eight digits such as 70, 76 and 81.
            return national.matches("[1-9][0-9]{6}|[78][0-9]{7}")
                    ? Optional.of("+" + LEBANON + national)
                    : Optional.empty();
        }
        return number.matches("\\+[1-9][0-9]{7,14}") ? Optional.of(number) : Optional.empty();
    }

    /** Whether both are the same phone, however they were written. */
    public static boolean same(String a, String b) {
        Optional<String> first = parse(a);
        return first.isPresent() && first.equals(parse(b));
    }
}
