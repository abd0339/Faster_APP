package com.faster.backend.util;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

/**
 * Removes hidden information from a picture before it becomes public.
 *
 * Phones store where a photo was taken (GPS), when, and with which device
 * inside the file, and the app's image picker keeps it. A driver's profile
 * picture taken at home would give away their address.
 *
 * The picture itself is not re-compressed: only the metadata blocks are left
 * out. A JPEG's rotation is kept, or the photo would show sideways. A GIF is
 * returned as it is: cameras do not make them.
 */
public final class ImageMetadata {

    private static final byte[] EXIF = {'E', 'x', 'i', 'f', 0, 0};
    private static final Set<String> PNG_METADATA =
            Set.of("eXIf", "tEXt", "zTXt", "iTXt", "tIME");

    private ImageMetadata() {
    }

    /** @throws IllegalArgumentException if the file is damaged */
    public static byte[] strip(byte[] image) {
        try {
            if (image.length >= 2 && u8(image, 0) == 0xFF && u8(image, 1) == 0xD8) {
                return jpeg(image);
            }
            if (image.length >= 8 && u8(image, 0) == 0x89 && image[1] == 'P') {
                return png(image);
            }
            if (image.length >= 12 && image[0] == 'R' && image[8] == 'W') {
                return webp(image);
            }
            return image;
        } catch (IndexOutOfBoundsException e) {
            throw new IllegalArgumentException("File content is not a valid image");
        }
    }

    // ─── JPEG: a list of segments, each FF <marker> <length> <data> ──
    private static byte[] jpeg(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 2);
        int at = 2;
        while (true) {
            while (u8(in, at) != 0xFF || u8(in, at + 1) == 0xFF) {
                at++; // padding, or stray bytes some cameras leave
            }
            int marker = u8(in, at + 1);
            if (marker == 0xD9) {
                // The end. Anything after it (a hidden video or a second
                // photo with its own GPS) is left out too.
                out.write(in, at, 2);
                return out.toByteArray();
            }
            int length = u16(in, at + 2);
            int end = at + 2 + length;
            if (length < 2 || end > in.length) {
                throw new IllegalArgumentException("File content is not a valid image");
            }
            if (marker == 0xE1) {
                int orientation = orientation(in, at + 4, end);
                if (orientation > 1) {
                    writeOrientation(out, orientation);
                }
            } else if (marker != 0xED && marker != 0xFE) { // Photoshop/IPTC, comment
                out.write(in, at, end - at);
            }
            at = end;
            if (marker == 0xDA) {
                // Compressed data follows, up to the next real marker. A
                // photo cut off here is still shown by phones, so keep it.
                int start = at;
                while (at + 1 < in.length && !(u8(in, at) == 0xFF && isMarker(u8(in, at + 1)))) {
                    at++;
                }
                if (at + 1 >= in.length) {
                    out.write(in, start, in.length - start);
                    return out.toByteArray();
                }
                out.write(in, start, at - start);
            }
        }
    }

    // Inside compressed data FF 00 is a plain FF, and D0-D7 are restarts.
    private static boolean isMarker(int b) {
        return b != 0x00 && b != 0xFF && !(b >= 0xD0 && b <= 0xD7);
    }

    /** The rotation (1-8) stored in an Exif segment, or 1. */
    private static int orientation(byte[] in, int from, int end) {
        for (int i = 0; i < EXIF.length; i++) {
            if (from + i >= end || in[from + i] != EXIF[i]) {
                return 1;
            }
        }
        int tiff = from + EXIF.length;
        if (tiff + 8 > end) {
            return 1;
        }
        boolean little = in[tiff] == 'I';
        long offset = u32(in, tiff + 4, little);
        if (offset < 8 || tiff + offset + 2 > end) {
            return 1;
        }
        int directory = tiff + (int) offset;
        int entries = u16(in, directory, little);
        for (int i = 0; i < entries; i++) {
            int entry = directory + 2 + i * 12;
            if (entry + 12 > end) {
                return 1;
            }
            if (u16(in, entry, little) == 0x0112) {
                int value = u16(in, entry + 8, little);
                return value >= 1 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    private static void writeOrientation(ByteArrayOutputStream out, int orientation) {
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xE1, 0, 34});
        out.writeBytes(EXIF);
        out.writeBytes(new byte[] {
                'M', 'M', 0, 42, 0, 0, 0, 8,                          // header
                0, 1,                                                 // one entry
                0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0,
                0, 0, 0, 0});                                         // no more
    }

    // ─── PNG: 8 bytes, then chunks <length> <name> <data> <crc> ──
    private static byte[] png(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 8);
        int at = 8;
        while (at < in.length) {
            long end = at + 12L + u32(in, at, false);
            String name = new String(in, at + 4, 4, StandardCharsets.ISO_8859_1);
            if (end > in.length) {
                throw new IllegalArgumentException("File content is not a valid image");
            }
            if (!PNG_METADATA.contains(name)) {
                out.write(in, at, (int) end - at);
            }
            if (name.equals("IEND")) {
                break;
            }
            at = (int) end;
        }
        return out.toByteArray();
    }

    // ─── WebP: "RIFF" <size> "WEBP", then chunks <name> <size> <data> ──
    private static byte[] webp(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 12);
        int at = 12;
        while (at + 8 <= in.length) {
            String name = new String(in, at, 4, StandardCharsets.ISO_8859_1);
            long size = u32(in, at + 4, true);
            long end = at + 8 + size + (size & 1);
            if (end > in.length) {
                throw new IllegalArgumentException("File content is not a valid image");
            }
            if (!name.equals("EXIF") && !name.equals("XMP ")) {
                byte[] chunk = Arrays.copyOfRange(in, at, (int) end);
                if (name.equals("VP8X")) {
                    chunk[8] &= ~0x0C; // "has Exif" and "has XMP"
                }
                out.writeBytes(chunk);
            }
            at = (int) end;
        }
        byte[] result = out.toByteArray();
        int size = result.length - 8;
        for (int i = 0; i < 4; i++) {
            result[4 + i] = (byte) (size >>> (8 * i));
        }
        return result;
    }

    private static int u8(byte[] b, int at) {
        return b[at] & 0xFF;
    }

    private static int u16(byte[] b, int at) {
        return u16(b, at, false);
    }

    private static int u16(byte[] b, int at, boolean little) {
        return little ? u8(b, at) | u8(b, at + 1) << 8 : u8(b, at) << 8 | u8(b, at + 1);
    }

    private static long u32(byte[] b, int at, boolean little) {
        long high = u16(b, little ? at + 2 : at, little);
        long low = u16(b, little ? at : at + 2, little);
        return high << 16 | low;
    }
}
