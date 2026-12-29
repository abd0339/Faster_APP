package com.faster.backend.util;

import java.nio.charset.StandardCharsets;

/**
 * What kind of picture a file really is and how many pixels it has, read
 * from its first bytes. The picture is not opened: 48 KB can hold 20,000 x
 * 20,000 pixels, which need more than 1 GB of memory once opened.
 */
public record ImageHeader(String extension, long width, long height) {

    private static final String NOT_AN_IMAGE = "Please choose a JPG, PNG or WebP picture";

    /** @throws IllegalArgumentException if it is no JPG, PNG or WebP picture */
    public static ImageHeader read(byte[] file) {
        try {
            ImageHeader header = null;
            if (u8(file, 0) == 0xFF && u8(file, 1) == 0xD8) {
                header = jpeg(file);
            } else if (u8(file, 0) == 0x89 && text(file, 1).equals("PNG\r")) {
                header = png(file);
            } else if (text(file, 0).equals("RIFF") && text(file, 8).equals("WEBP")) {
                header = webp(file);
            }
            if (header != null && header.width > 0 && header.height > 0) {
                return header;
            }
        } catch (IndexOutOfBoundsException e) {
            // Cut off: refused below.
        }
        throw new IllegalArgumentException(NOT_AN_IMAGE);
    }

    // The size is in the "start of frame" segment, before the pixels.
    private static ImageHeader jpeg(byte[] b) {
        int at = 2;
        while (true) {
            while (u8(b, at) != 0xFF || u8(b, at + 1) == 0xFF) {
                at++;
            }
            int marker = u8(b, at + 1);
            if (marker >= 0xC0 && marker <= 0xCF
                    && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                return new ImageHeader("jpg", big(b, at + 7, 2), big(b, at + 5, 2));
            }
            if (marker == 0xDA || marker == 0xD9) {
                return null;
            }
            at += 2 + Math.max(2, (int) big(b, at + 2, 2));
        }
    }

    private static ImageHeader png(byte[] b) {
        return text(b, 12).equals("IHDR")
                ? new ImageHeader("png", big(b, 16, 4), big(b, 20, 4)) : null;
    }

    private static ImageHeader webp(byte[] b) {
        return switch (text(b, 12)) {
            case "VP8X" -> new ImageHeader("webp", little(b, 24, 3) + 1, little(b, 27, 3) + 1);
            case "VP8L" -> {
                long bits = little(b, 21, 4);
                yield new ImageHeader("webp", (bits & 0x3FFF) + 1, (bits >> 14 & 0x3FFF) + 1);
            }
            case "VP8 " -> new ImageHeader("webp", little(b, 26, 2) & 0x3FFF, little(b, 28, 2) & 0x3FFF);
            default -> null;
        };
    }

    private static int u8(byte[] b, int at) {
        return b[at] & 0xFF;
    }

    private static String text(byte[] b, int at) {
        return new String(b, at, 4, StandardCharsets.ISO_8859_1);
    }

    private static long big(byte[] b, int at, int bytes) {
        long value = 0;
        for (int i = 0; i < bytes; i++) {
            value = value << 8 | u8(b, at + i);
        }
        return value;
    }

    private static long little(byte[] b, int at, int bytes) {
        long value = 0;
        for (int i = bytes - 1; i >= 0; i--) {
            value = value << 8 | u8(b, at + i);
        }
        return value;
    }
}
