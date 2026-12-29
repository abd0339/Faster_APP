package com.faster.backend.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Base64;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

class ImageHeaderTest {

    private static byte[] picture(String format) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }

    private static void assertRefused(byte[] file) {
        assertThrows(IllegalArgumentException.class, () -> ImageHeader.read(file));
    }

    @Test
    void readsTypeAndSizeOfJpgAndPng() throws Exception {
        assertEquals(new ImageHeader("jpg", 300, 200), ImageHeader.read(picture("jpg")));
        assertEquals(new ImageHeader("png", 300, 200), ImageHeader.read(picture("png")));
    }

    // The starts of three real WebP pictures: normal, lossless, with Exif.
    @Test
    void readsTheSizeOfEveryKindOfWebp() {
        for (String start : new String[] {
                "UklGRr4AAABXRUJQVlA4ILIAAADwEACdASosAcgAPm0=",
                "UklGRiQAAABXRUJQVlA4TBgAAAAvK8ExAAdQrSKXov8=",
                "UklGRvIAAABXRUJQVlA4WAoAAAAIAAAAKwEAxwAAVlA="}) {
            assertEquals(new ImageHeader("webp", 300, 200),
                    ImageHeader.read(Base64.getDecoder().decode(start)));
        }
    }

    @Test
    void refusesEverythingElse() throws Exception {
        assertRefused(new byte[0]);
        assertRefused("<html></html>".getBytes());
        assertRefused(picture("gif"));
        assertRefused("RIFF1234WAVEfmt ....................".getBytes());
        assertRefused(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9});
        for (String format : new String[] {"jpg", "png"}) {
            assertRefused(Arrays.copyOf(picture(format), 20));
        }
    }
}
