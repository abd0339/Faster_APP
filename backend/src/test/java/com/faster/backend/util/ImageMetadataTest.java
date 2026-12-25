package com.faster.backend.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

/** Every test hides the text GPSHOME in a real picture and looks for it afterwards. */
class ImageMetadataTest {

    private static final String SECRET = "GPSHOME";

    private static byte[] picture(String format) throws Exception {
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 40; x++) {
            image.setRGB(x, x % 30, 0xFF8800 + x);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, out));
        return out.toByteArray();
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    private static byte[] segment(int marker, byte[] data) {
        int length = data.length + 2;
        return join(new byte[] {(byte) 0xFF, (byte) marker, (byte) (length >> 8), (byte) length}, data);
    }

    // As an iPhone (big endian) or a Samsung (little endian) writes it.
    private static byte[] exif(ByteOrder order, int orientation) {
        ByteBuffer tiff = ByteBuffer.allocate(26 + SECRET.length()).order(order);
        tiff.put((order == ByteOrder.BIG_ENDIAN ? "MM" : "II").getBytes(StandardCharsets.US_ASCII));
        tiff.putShort((short) 42).putInt(8).putShort((short) 1);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1)
                .putShort((short) orientation).putShort((short) 0);
        tiff.putInt(0).put(SECRET.getBytes(StandardCharsets.US_ASCII));
        return join("Exif\0\0".getBytes(StandardCharsets.US_ASCII), tiff.array());
    }

    private static boolean hasSecret(byte[] image) {
        return new String(image, StandardCharsets.ISO_8859_1).contains(SECRET);
    }

    private static void assertSamePixels(byte[] expected, byte[] actual) throws Exception {
        BufferedImage a = ImageIO.read(new ByteArrayInputStream(expected));
        BufferedImage b = ImageIO.read(new ByteArrayInputStream(actual));
        assertNotNull(b, "the picture no longer opens");
        assertArrayEquals(a.getRGB(0, 0, 40, 30, null, 0, 40), b.getRGB(0, 0, 40, 30, null, 0, 40));
    }

    @Test
    void aJpegLosesItsLocationButKeepsItsPixelsAndRotation() throws Exception {
        byte[] plain = picture("jpg");
        for (ByteOrder order : new ByteOrder[] {ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
            byte[] photo = join(Arrays.copyOf(plain, 2), segment(0xE1, exif(order, 6)),
                    segment(0xE1, ("http://ns.adobe.com/xap/1.0/\0" + SECRET).getBytes()),
                    segment(0xED, SECRET.getBytes()), segment(0xFE, SECRET.getBytes()),
                    Arrays.copyOfRange(plain, 2, plain.length),
                    SECRET.getBytes()); // a second photo or a video after the end

            byte[] clean = ImageMetadata.strip(photo);

            assertFalse(hasSecret(clean));
            assertSamePixels(plain, clean);
            // The rotation is the only thing left, readable by a second pass.
            String exif = new String(clean, StandardCharsets.ISO_8859_1);
            int at = exif.indexOf("Exif\0\0MM");
            assertTrue(at > 0);
            assertEquals(6, clean[at + 6 + 8 + 2 + 9]);
            assertArrayEquals(clean, ImageMetadata.strip(clean));
        }
    }

    @Test
    void aJpegWithoutHiddenDataIsUnchanged() throws Exception {
        byte[] plain = picture("jpg");
        assertArrayEquals(plain, ImageMetadata.strip(plain));
    }

    @Test
    void aPngLosesItsLocation() throws Exception {
        byte[] plain = picture("png");
        int end = plain.length - 12; // IEND
        byte[] photo = join(Arrays.copyOf(plain, end), chunk("eXIf"), chunk("tEXt"), chunk("iTXt"),
                Arrays.copyOfRange(plain, end, plain.length), SECRET.getBytes());

        byte[] clean = ImageMetadata.strip(photo);

        assertArrayEquals(plain, clean);
        assertSamePixels(plain, clean);
    }

    private static byte[] chunk(String name) {
        byte[] body = (name + SECRET).getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(body);
        return join(ByteBuffer.allocate(4).putInt(SECRET.length()).array(), body,
                ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    @Test
    void aWebpLosesItsLocationAndItsSizeIsCorrected() {
        byte[] header = riffChunk("VP8X", new byte[] {0x1C, 0, 0, 0, 39, 0, 0, 29, 0, 0});
        byte[] pixels = riffChunk("VP8 ", new byte[] {1, 2, 3});
        byte[] clean = ImageMetadata.strip(webp(header, pixels,
                riffChunk("EXIF", SECRET.getBytes()), riffChunk("XMP ", SECRET.getBytes())));

        byte[] flagsCleared = riffChunk("VP8X", new byte[] {0x10, 0, 0, 0, 39, 0, 0, 29, 0, 0});
        assertArrayEquals(webp(flagsCleared, pixels), clean);
    }

    private static byte[] riffChunk(String name, byte[] data) {
        return join(name.getBytes(), little(data.length), data, new byte[data.length & 1]);
    }

    private static byte[] webp(byte[]... chunks) {
        byte[] body = join(chunks);
        return join("RIFF".getBytes(), little(body.length + 4), "WEBP".getBytes(), body);
    }

    private static byte[] little(int value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array();
    }

    @Test
    void aDamagedFileIsRefusedInsteadOfPublished() throws Exception {
        byte[] jpeg = picture("jpg");
        byte[] png = picture("png");
        assertThrows(IllegalArgumentException.class, () -> ImageMetadata.strip(Arrays.copyOf(jpeg, 30)));
        assertThrows(IllegalArgumentException.class, () -> ImageMetadata.strip(Arrays.copyOf(png, 30)));
    }
}
