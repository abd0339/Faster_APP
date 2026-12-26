package com.faster.backend.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hides private values, for logs and for messages anybody could ask for. */
public final class Mask {

    private static final Pattern PHONE = Pattern.compile("\\+[0-9]{8,15}");
    private static final Pattern EMAIL = Pattern.compile("([\\w.+-])[\\w.+-]*@([\\w.-]+)");

    private Mask() {
    }

    /** "+961****56" */
    public static String phone(String phone) {
        if (phone == null || phone.length() < 8) {
            return "***";
        }
        return phone.substring(0, 4) + "****" + phone.substring(phone.length() - 2);
    }

    /** The numbers and email addresses inside a longer text. */
    public static String text(String text) {
        if (text == null) {
            return null;
        }
        String withoutPhones = PHONE.matcher(text)
                .replaceAll(found -> Matcher.quoteReplacement(phone(found.group())));
        return EMAIL.matcher(withoutPhones).replaceAll("$1***@$2");
    }
}
