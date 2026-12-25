package com.faster.backend.util;

import java.text.Normalizer;

/**
 * Text for a paid SMS. One character outside the GSM-7 alphabet, such as an
 * Arabic letter or an emoji, makes the whole message cost more than twice as
 * much.
 */
public final class SmsText {

    private static final String GSM7 = "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?"
            + "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà";
    // Take two places each.
    private static final String GSM7_EXTENDED = "^{}\\[~]|€";

    private SmsText() {
    }

    /** The text in GSM-7: accents and quotes replaced, the rest left out. */
    public static String clean(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(c -> out.append(plain(c)));
        return out.toString().replaceAll(" {2,}", " ").trim();
    }

    /**
     * A name or address inside a message, at most {@code max} long. Empty when
     * most of it cannot be written in GSM-7: a leftover says nothing.
     */
    public static String part(String text, int max) {
        String clean = clean(text);
        if (letters(clean) * 2 < letters(text)) {
            return "";
        }
        return clean.length() <= max ? clean : clean.substring(0, max).trim();
    }

    /** Whether letters, not only symbols, would be missing. */
    public static boolean losesWords(String text) {
        return letters(clean(text)) < letters(text);
    }

    /** How many messages are paid for. */
    public static int parts(String text) {
        int length = 0;
        for (char c : text.toCharArray()) {
            if (GSM7.indexOf(c) >= 0) {
                length++;
            } else if (GSM7_EXTENDED.indexOf(c) >= 0) {
                length += 2;
            } else {
                return text.length() <= 70 ? 1 : (text.length() + 66) / 67;
            }
        }
        return length <= 160 ? 1 : (length + 152) / 153;
    }

    private static long letters(String text) {
        return text == null ? 0 : text.codePoints().filter(Character::isLetter).count();
    }

    private static String plain(int c) {
        if (isGsm7(c)) {
            return Character.toString(c);
        }
        if (Character.isDigit(c)) {
            return Integer.toString(Character.digit(c, 10));
        }
        if (Character.isSpaceChar(c) || Character.isWhitespace(c)) {
            return " ";
        }
        switch (c) {
            case 0x2018, 0x2019, 0x02BC, '`':
                return "'";
            case 0x201C, 0x201D, 0x00AB, 0x00BB:
                return "\"";
            case 0x2010, 0x2011, 0x2012, 0x2013, 0x2014:
                return "-";
            case 0x2026:
                return "...";
            case 0x060C:
                return ",";
            default:
                // An accented letter without its accent.
                int base = Normalizer.normalize(Character.toString(c), Normalizer.Form.NFD).codePointAt(0);
                return isGsm7(base) ? Character.toString(base) : "";
        }
    }

    private static boolean isGsm7(int c) {
        return GSM7.indexOf(c) >= 0 || GSM7_EXTENDED.indexOf(c) >= 0;
    }
}
