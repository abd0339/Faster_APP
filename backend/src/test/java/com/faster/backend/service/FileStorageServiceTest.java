package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Optional;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import com.faster.backend.entity.User;
import com.faster.backend.repository.UserRepository;

/**
 * Full-codebase review cleanup round (2026-11) — saveImage/savePrivateImage
 * and deleteImage/deletePrivateImage were each duplicated independently;
 * now both pairs share storeValidatedImage/deleteStoredFile. These tests
 * cover the shared helpers through both public entry points to confirm
 * the refactor preserved behavior for each.
 */
class FileStorageServiceTest {

    private FileStorageService service;

    @TempDir
    Path tempDir;

    // Minimal valid PNG magic-byte header (looksLikeImage only reads 12
    // bytes), padded so file.getSize() reflects a real small file.
    // One orange pixel.
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR42mP4"
                    + "38EAAAQRAYhPXesHAAAAAElFTkSuQmCC");

    @BeforeEach
    void setUp() {
        service = new FileStorageService();
        ReflectionTestUtils.setField(service, "uploadDir",
                tempDir.resolve("uploads").toString());
        ReflectionTestUtils.setField(service, "privateUploadDir",
                tempDir.resolve("private-uploads").toString());
    }

    private Path onDisk(String url) {
        return tempDir.resolve(url.substring(1));
    }

    private MockMultipartFile pngFile() {
        return new MockMultipartFile(
                "file", "photo.png", "image/png", PNG);
    }

    @Test
    void aStoreCoverIsSavedAndRemovedAgain() {
        UserRepository users = mock(UserRepository.class);
        User store = new User();
        store.setRole(User.Role.MERCHANT);
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(store));
        when(users.save(store)).thenReturn(store);
        StoreProfileService profile = new StoreProfileService(users, service);

        String url = profile.uploadCover(7L, pngFile()).getStoreCoverUrl();
        assertTrue(url.startsWith("/uploads/covers/"), url);
        assertTrue(Files.exists(onDisk(url)));

        assertNull(profile.removeCover(7L).getStoreCoverUrl());
        assertFalse(Files.exists(onDisk(url)));
    }

    @Test
    void saveImage_savesUnderUploadDirAndReturnsPublicUrl() throws IOException {
        String url = service.saveImage(pngFile(), "items");

        // The upload root here is an absolute path, as in production. The
        // URL must be the one nginx serves, with no trace of that path.
        assertTrue(url.matches("/uploads/items/[0-9a-f-]+\\.png"), url);

        Path saved = onDisk(url);
        assertTrue(Files.exists(saved));
    }

    @Test
    void saveImage_rejectsDisallowedSubfolder() {
        assertThrows(IllegalArgumentException.class,
                () -> service.saveImage(pngFile(), "not-a-real-folder"));
    }

    @Test
    void saveImage_rejectsContentThatIsNotActuallyAnImage() {
        MockMultipartFile notAnImage = new MockMultipartFile(
                "file", "fake.png", "image/png", "not a real png".getBytes());

        assertThrows(IllegalArgumentException.class,
                () -> service.saveImage(notAnImage, "items"));
    }

    private static byte[] picture(String format, int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY), format, out);
        return out.toByteArray();
    }

    private String refusal(byte[] content, String type) {
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", type, content);
        String message = assertThrows(IllegalArgumentException.class,
                () -> service.saveImage(file, "items")).getMessage();
        assertThrows(IllegalArgumentException.class, () -> service.savePrivateImage(file, "drivers", 1L));
        assertFalse(Files.exists(tempDir.resolve("uploads")), "nothing is saved");
        assertFalse(Files.exists(tempDir.resolve("private-uploads")), "nothing is saved");
        return message;
    }

    // A small file that needs a lot of memory on the phone that shows it.
    @Test
    void aPictureWithTooManyPixelsIsRefused() throws IOException {
        for (String format : new String[] {"png", "jpg"}) {
            assertTrue(refusal(picture(format, 4097, 10), "image/png").contains("4096 x 4096"));
            assertTrue(refusal(picture(format, 10, 4097), "image/png").contains("4096 x 4096"));
        }
        assertTrue(service.saveImage(new MockMultipartFile(
                "file", "a.png", "image/png", picture("png", 4096, 4096)), "items").endsWith(".png"));
    }

    @Test
    void aGifIsRefusedWhateverItIsCalled() throws IOException {
        assertEquals("Please choose a JPG, PNG or WebP picture",
                refusal(picture("gif", 10, 10), "image/gif"));
        refusal(picture("gif", 10, 10), "image/png");
        refusal("GIF89a/*<script>alert(1)</script>".getBytes(), "image/png");
    }

    @Test
    void theNameOfTheFileDoesNotDecideItsType() throws IOException {
        String url = service.saveImage(new MockMultipartFile(
                "file", "page.html", "image/png", picture("jpg", 10, 10)), "items");
        assertTrue(url.endsWith(".jpg"), url);
    }

    @Test
    void deleteImage_removesAFileSavedBySaveImage() {
        String url = service.saveImage(pngFile(), "items");
        Path saved = onDisk(url);
        assertTrue(Files.exists(saved));

        service.deleteImage(url);

        assertFalse(Files.exists(saved));
    }

    @Test
    void deleteImage_cannotEscapeTheUploadRoot() throws IOException {
        Path outside = Files.createFile(tempDir.resolve("secret.txt"));

        service.deleteImage("/uploads/../secret.txt");

        assertTrue(Files.exists(outside));
    }

    @Test
    void deleteImage_withNullOrBlank_doesNothing() {
        assertDoesNotThrowOnNullOrBlankDelete();
    }

    private void assertDoesNotThrowOnNullOrBlankDelete() {
        service.deleteImage(null);
        service.deleteImage("");
        service.deleteImage("   ");
    }

    @Test
    void savePrivateImage_savesUnderPrivateUploadDirAndReturnsRelativePath() {
        String relativePath = service.savePrivateImage(pngFile(), "drivers", 42L);

        assertEquals(true, relativePath.startsWith("drivers/42/"));
        assertTrue(relativePath.endsWith(".png"));

        // Must NOT be a public URL (no leading slash, no uploadDir prefix).
        assertFalse(relativePath.startsWith("/"));
    }

    @Test
    void savePrivateImage_rejectsDisallowedSubfolder() {
        assertThrows(IllegalArgumentException.class,
                () -> service.savePrivateImage(pngFile(), "items", 1L));
    }

    @Test
    void savePrivateImage_requiresEntityId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.savePrivateImage(pngFile(), "drivers", null));
    }

    @Test
    void loadPrivateImage_resolvesWhatSavePrivateImageReturned() {
        String relativePath = service.savePrivateImage(pngFile(), "drivers", 7L);

        assertTrue(service.loadPrivateImage(relativePath).exists());
    }

    @Test
    void loadPrivateImage_rejectsPathTraversalAttempt() {
        assertThrows(IllegalArgumentException.class,
                () -> service.loadPrivateImage("../../etc/passwd"));
    }

    @Test
    void deletePrivateImage_removesAFileSavedBySavePrivateImage() {
        String relativePath = service.savePrivateImage(pngFile(), "drivers", 9L);
        assertTrue(service.loadPrivateImage(relativePath).exists());

        service.deletePrivateImage(relativePath);

        assertThrows(IllegalArgumentException.class,
                () -> service.loadPrivateImage(relativePath));
    }

    @Test
    void bothSavePaths_rejectOversizedFiles() {
        byte[] big = new byte[6 * 1024 * 1024];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        MockMultipartFile tooBig = new MockMultipartFile(
                "file", "big.png", "image/png", big);

        assertThrows(IllegalArgumentException.class,
                () -> service.saveImage(tooBig, "items"));
        assertThrows(IllegalArgumentException.class,
                () -> service.savePrivateImage(tooBig, "drivers", 1L));
    }
}
