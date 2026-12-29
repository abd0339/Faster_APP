package com.faster.backend.service;

import com.faster.backend.exception.BusinessException;
import com.faster.backend.util.ImageHeader;
import com.faster.backend.util.ImageMetadata;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.UUID;

/**
 * Stores uploaded images.
 *
 * Two completely separate storage roots:
 *
 *  1. PUBLIC  (app.upload.dir) — item photos, offer banners.
 *     Served directly by nginx at /uploads/**, world-readable
 *     by design. Untouched by this change.
 *
 *  2. PRIVATE (app.private-upload.dir) — driver documents
 *     (profile photo, national ID, license front/back).
 *     NEW. This directory is NOT mounted into the nginx
 *     container and has NO nginx location block at all —
 *     it is physically unreachable from the internet. The
 *     only way to read these bytes is through the
 *     authenticated Spring endpoints in DriverController /
 *     AdminController, which check the JWT + role before
 *     calling loadPrivateImage() below. This is the fix for
 *     the PII exposure risk flagged when adding driver
 *     document uploads — see Faster_Logistics_File_Storage_Architecture.md.
 */
@Service
@Slf4j
public class FileStorageService {

    @Value("${app.upload.dir}")
    private String uploadDir;

    @Value("${app.private-upload.dir}")
    private String privateUploadDir;

    private static final Set<String> ALLOWED_SUBFOLDERS =
            Set.of("items", "offers", "profiles", "covers");

    // Only "drivers" exists today. Kept as an explicit
    // allow-list (not a free-form path) so a future caller
    // can never pass an arbitrary subFolder string through
    // to disk.
    private static final Set<String> ALLOWED_PRIVATE_SUBFOLDERS =
            Set.of("drivers");

    // URL prefix nginx and FileStorageConfig serve the public root under.
    // Independent of where that root lives on disk (/app/uploads in prod).
    private static final String PUBLIC_URL_PREFIX = "/uploads/";

    private static final long MAX_BYTES = 5L * 1024 * 1024;

    // More than any phone screen shows. The app sends at most 1600.
    private static final int MAX_SIDE = 4096;

    // ═════════════════════════════════════════════════
    // PUBLIC STORAGE — unchanged from before
    // ═════════════════════════════════════════════════

    public String saveImage(MultipartFile file, String subFolder) {

        if (!ALLOWED_SUBFOLDERS.contains(subFolder)) {
            throw new IllegalArgumentException("Invalid upload folder");
        }

        Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
        Path targetDir = root.resolve(subFolder).normalize();
        String fileName = storeValidatedImage(
                file, root, targetDir, "Failed to save image");

        return PUBLIC_URL_PREFIX + subFolder + "/" + fileName;
    }

    public void deleteImage(String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank()) return;
        if (!imageUrl.startsWith(PUBLIC_URL_PREFIX)) {
            log.warn("Refusing to delete unrecognized image URL: {}", imageUrl);
            return;
        }
        Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
        Path filePath = root.resolve(
                imageUrl.substring(PUBLIC_URL_PREFIX.length())).normalize();
        deleteStoredFile(root, filePath, "upload");
    }

    // ═════════════════════════════════════════════════
    // PRIVATE STORAGE — driver documents (NEW)
    // ═════════════════════════════════════════════════

    /**
     * Saves a private document (driver photo, national ID,
     * license front/back). Returns a RELATIVE path — never
     * a public URL — meant to be stored in the User entity
     * and later resolved only via loadPrivateImage().
     *
     * @param entityId used to namespace the folder, e.g.
     *                 "drivers/{entityId}/..." — matches the
     *                 storage layout in the architecture doc.
     */
    public String savePrivateImage(MultipartFile file, String subFolder, Long entityId) {

        if (!ALLOWED_PRIVATE_SUBFOLDERS.contains(subFolder)) {
            throw new IllegalArgumentException("Invalid private upload folder");
        }
        if (entityId == null) {
            throw new IllegalArgumentException("entityId is required");
        }

        Path root = Paths.get(privateUploadDir).toAbsolutePath().normalize();
        Path targetDir = root.resolve(subFolder)
                .resolve(String.valueOf(entityId))
                .normalize();
        String fileName = storeValidatedImage(
                file, root, targetDir, "Failed to save document");

        // Relative path stored in DB — NOT servable by nginx,
        // only resolvable through loadPrivateImage() below.
        return subFolder + "/" + entityId + "/" + fileName;
    }

    /**
     * Loads a private document for streaming back through an
     * authenticated controller endpoint. The caller (controller)
     * is responsible for checking the requester is either the
     * document owner (driver viewing their own doc) or an ADMIN
     * before calling this — this method only guarantees the
     * resolved path cannot escape the private root.
     */
    public Resource loadPrivateImage(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new IllegalArgumentException("Document not found");
        }
        try {
            Path root = Paths.get(privateUploadDir).toAbsolutePath().normalize();
            Path filePath = root.resolve(relativePath).normalize();

            // Defense in depth: never resolve outside the private root
            if (!filePath.startsWith(root)) {
                throw new IllegalArgumentException("Invalid document path");
            }
            if (!Files.exists(filePath)) {
                throw new IllegalArgumentException("Document not found");
            }

            Resource resource = new UrlResource(filePath.toUri());
            if (!resource.exists() || !resource.isReadable()) {
                throw new IllegalArgumentException("Document not found");
            }
            return resource;

        } catch (MalformedURLException e) {
            throw new IllegalArgumentException("Document not found");
        }
    }

    public void deletePrivateImage(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) return;
        Path root = Paths.get(privateUploadDir).toAbsolutePath().normalize();
        Path filePath = root.resolve(relativePath).normalize();
        deleteStoredFile(root, filePath, "private document");
    }

    // ═════════════════════════════════════════════════
    // SHARED HELPERS
    // ═════════════════════════════════════════════════

    /**
     * Validates, checks, and copies an uploaded image into targetDir
     * (under root), returning the generated filename. saveImage and
     * savePrivateImage each used to run this same ~35-line pipeline
     * independently — the path-traversal guard and the content
     * check are security-relevant, so a future fix to either now only
     * has to land in one place.
     */
    private String storeValidatedImage(
            MultipartFile file, Path root, Path targetDir, String ioErrorMessage) {

        validateImage(file);

        try {
            byte[] image = file.getBytes();
            // The type comes from the content: the name can say anything.
            ImageHeader header = ImageHeader.read(image);
            if (header.width() > MAX_SIDE || header.height() > MAX_SIDE) {
                throw new IllegalArgumentException("This picture is too large. Please choose one with at most "
                        + MAX_SIDE + " x " + MAX_SIDE + " pixels");
            }
            // Phones hide the place a photo was taken inside the file.
            image = ImageMetadata.strip(image);

            Files.createDirectories(targetDir);

            String fileName = UUID.randomUUID() + "." + header.extension();
            Path targetPath = targetDir.resolve(fileName).normalize();

            if (!targetPath.startsWith(root)) {
                throw new IllegalArgumentException("Invalid target path");
            }

            Files.write(targetPath, image);

            return fileName;

        } catch (IOException e) {
            throw new BusinessException(ioErrorMessage);
        }
    }

    /**
     * Verifies filePath is still under root, then deletes it if present.
     * Shared by deleteImage and deletePrivateImage.
     */
    private void deleteStoredFile(Path root, Path filePath, String context) {
        if (!filePath.startsWith(root)) {
            log.warn("Refusing to delete {} path outside its root: {}", context, filePath);
            return;
        }
        try {
            Files.deleteIfExists(filePath);
        } catch (IOException e) {
            log.error("Could not delete {}: {}", context, filePath);
        }
    }

    private void validateImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("No file provided");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            throw new IllegalArgumentException("Only image files are allowed");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new IllegalArgumentException("Image size must be less than 5MB");
        }
    }

    /**
     * Guesses an image's MIME type from its stored filename extension.
     * DriverController and AdminController each wrote this out
     * independently (one as a helper method, one as an inline ternary
     * chain) for the exact same purpose — streaming a driver document
     * back with the right Content-Type.
     */
    public static String guessImageContentType(String path) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }
}
