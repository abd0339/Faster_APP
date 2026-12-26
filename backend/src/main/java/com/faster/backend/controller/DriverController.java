package com.faster.backend.controller;

import java.util.Map;

import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.faster.backend.dto.DriverLocationRequest;
import com.faster.backend.dto.DriverStatusRequest;
import com.faster.backend.entity.DriverDocumentType;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.DriverService;
import com.faster.backend.service.FileStorageService;
import com.faster.backend.service.LocationService;

import jakarta.validation.Valid;
import lombok.Data;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/driver")
@RequiredArgsConstructor
public class DriverController {

    private final DriverService driverService;
    private final LocationService locationService;
    private final UserRepository userRepository;
    private final FileStorageService fileStorageService;
    private final AuthenticatedUserResolver authResolver;

    // ─── POST /api/driver/online ──────────────────────
    @PostMapping("/online")
    public ResponseEntity<?> goOnline(
            @Valid @RequestBody DriverStatusRequest req,
            Authentication auth) {

        Long driverId = authResolver.resolveId(auth);
        User driver = driverService.goOnline(
                driverId, req.getLat(), req.getLng(), req.getMode());

        return ResponseEntity.ok(Map.of(
                "message", "You are now online",
                "mode", driver.getDriverMode(),
                "isOnline", true));
    }

    // ─── POST /api/driver/offline ─────────────────────
    @PostMapping("/offline")
    public ResponseEntity<?> goOffline(Authentication auth) {
        Long driverId = authResolver.resolveId(auth);
        driverService.goOffline(driverId);
        return ResponseEntity.ok(Map.of(
                "message", "You are now offline",
                "isOnline", false));
    }

    // ─── PATCH /api/driver/mode ───────────────────────
    @PatchMapping("/mode")
    public ResponseEntity<?> switchMode(
            @Valid @RequestBody DriverStatusRequest req,
            Authentication auth) {

        Long driverId = authResolver.resolveId(auth);
        User driver = driverService.switchMode(
                driverId, req.getMode(), req.getLat(), req.getLng());

        return ResponseEntity.ok(Map.of(
                "message", "Mode switched to " + req.getMode(),
                "mode", driver.getDriverMode()));
    }

    // ─── POST /api/driver/location ────────────────────
    @PostMapping("/location")
    public ResponseEntity<?> updateLocation(
            @Valid @RequestBody DriverLocationRequest req,
            Authentication auth) {

        Long driverId = authResolver.resolveId(auth);

        if (!driverService.recordLocation(
                driverId, req.getLat(), req.getLng())) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "You must be online first"));
        }

        return ResponseEntity.ok(Map.of("message", "Location updated"));
    }

    // ─── GET /api/driver/status ───────────────────────
    // Returns driverId + online status + verificationStatus
    // Flutter uses verificationStatus to decide which screen to show
    // Also returns which documents are already uploaded (booleans
    // only — never raw paths) so the verification screen can show
    // "already uploaded" state instead of re-asking every time.
    @GetMapping("/status")
    public ResponseEntity<?> getStatus(Authentication auth) {

        Long driverId = authResolver.resolveId(auth);
        User driver = userRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException("Driver not found"));

        boolean isOnline = locationService.isDriverOnline(driverId);
        String mode = locationService.getDriverMode(driverId);

        // NOTE: Map.of() caps out at 10 key-value pairs (20 args).
        // This response needs more, so Map.ofEntries() is used instead —
        // it has no such limit.
        return ResponseEntity.ok(Map.ofEntries(
                Map.entry("driverId", driverId),
                Map.entry("isOnline", isOnline),
                Map.entry("mode", mode != null ? mode : "OFFLINE"),
                Map.entry("verificationStatus",
                        driver.getVerificationStatus() != null
                                ? driver.getVerificationStatus().name()
                                : "PENDING"),
                Map.entry("rejectionReason",
                        driver.getRejectionReason() != null
                                ? driver.getRejectionReason() : ""),
                Map.entry("vehicleType",
                        driver.getVehicleType() != null
                                ? driver.getVehicleType() : ""),
                Map.entry("vehiclePlate",
                        driver.getVehiclePlate() != null
                                ? driver.getVehiclePlate() : ""),
                Map.entry("isBlocked",
                        Boolean.TRUE.equals(driver.getIsBlocked())),
                Map.entry("hasProfilePhoto", driver.getDriverPhotoUrl() != null),
                Map.entry("hasNationalId", driver.getNationalIdUrl() != null),
                Map.entry("hasLicenseFront", driver.getDriverLicenseFrontUrl() != null),
                Map.entry("hasLicenseBack", driver.getDriverLicenseBackUrl() != null)));
    }

    // ─────────────────────────────────────────────────
    // POST /api/driver/documents/{docType}  (multipart)
    // Driver uploads one document at a time. docType is
    // one of PROFILE_PHOTO / NATIONAL_ID / LICENSE_FRONT /
    // LICENSE_BACK. Stored in PRIVATE storage — never
    // reachable via a public URL, only through the GET
    // endpoint below (self) or the admin equivalent.
    // ─────────────────────────────────────────────────
    @PostMapping("/documents/{docType}")
    public ResponseEntity<?> uploadDocument(
            @PathVariable String docType,
            @RequestParam("file") MultipartFile file,
            Authentication auth) {

        DriverDocumentType type = DriverDocumentType.fromString(docType);
        if (type == null) {
            throw new BusinessException(
                    "Invalid document type. Must be one of "
                    + java.util.Arrays.toString(DriverDocumentType.values()));
        }

        Long driverId = authResolver.resolveId(auth);
        User driver = userRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException("Driver not found"));

        String relativePath = fileStorageService
                .savePrivateImage(file, "drivers", driverId);

        String old = type.get(driver);
        type.set(driver, relativePath);
        // The admin approved the old photo, not this one.
        if (driver.getVerificationStatus() == User.DriverVerificationStatus.APPROVED) {
            driver.setVerificationStatus(User.DriverVerificationStatus.SUBMITTED);
        }
        userRepository.save(driver);
        fileStorageService.deletePrivateImage(old);

        return ResponseEntity.ok(Map.of(
                "message", type + " uploaded successfully",
                "docType", type.name()));
    }

    // ─────────────────────────────────────────────────
    // GET /api/driver/documents/{docType}
    // Driver views their OWN uploaded document. Streams
    // the actual image bytes — this endpoint requires a
    // valid JWT (enforced by SecurityConfig's DRIVER role
    // rule on /api/driver/**), so the file can never be
    // fetched without authentication regardless of URL
    // guessing.
    // ─────────────────────────────────────────────────
    @GetMapping("/documents/{docType}")
    public ResponseEntity<Resource> viewOwnDocument(
            @PathVariable String docType,
            Authentication auth) {

        DriverDocumentType type = DriverDocumentType.fromString(docType);
        if (type == null) {
            throw new BusinessException("Invalid document type");
        }

        Long driverId = authResolver.resolveId(auth);
        User driver = userRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException("Driver not found"));

        String relativePath = resolveDocPath(driver, type);
        Resource resource = fileStorageService.loadPrivateImage(relativePath);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        FileStorageService.guessImageContentType(relativePath)))
                .body(resource);
    }

    // ─── POST /api/driver/profile (JSON body) ─────────
    // Driver submits vehicle info for admin review.
    //
    // FIX: previously this marked the driver SUBMITTED with
    // zero documents on file — the admin had to collect ID
    // photos manually over WhatsApp. Now profile photo and
    // national ID are required before SUBMITTED; license
    // front/back stay optional (product decision — driver's
    // license isn't blocking, matches "not necessary now").
    // ─────────────────────────────────────────────────
    @PostMapping("/profile")
    public ResponseEntity<?> submitProfile(
            @jakarta.validation.Valid @RequestBody DriverProfileRequest req,
            Authentication auth) {

        Long driverId = authResolver.resolveId(auth);
        User driver = userRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException("Driver not found"));

        if (driver.getVerificationStatus() == User.DriverVerificationStatus.APPROVED) {
            throw new BusinessException(
                    "You are already approved. Contact support to change your vehicle.");
        }

        if (req.getVehicleType() != null) {
            if (!User.isKnownVehicle(req.getVehicleType())) {
                throw new BusinessException("Vehicle type must be MOTO, CAR, TOKTOK or VAN");
            }
            driver.setVehicleType(req.getVehicleType().trim().toUpperCase());
        }
        if (req.getVehiclePlate() != null) {
            driver.setVehiclePlate(req.getVehiclePlate()
                    .toUpperCase().trim());
        }
        if (req.getDriverMode() != null) {
            try {
                driver.setDriverMode(User.DriverMode
                        .valueOf(req.getDriverMode()));
            } catch (Exception e) {
                driver.setDriverMode(User.DriverMode.PACKAGE);
            }
        }

        // Required documents check — the actual fix
        if (driver.getDriverPhotoUrl() == null
                || driver.getNationalIdUrl() == null) {
            throw new BusinessException(
                    "Please upload your profile photo and "
                    + "national ID before submitting for review.");
        }

        driver.setVerificationStatus(
                User.DriverVerificationStatus.SUBMITTED);

        userRepository.save(driver);

        return ResponseEntity.ok(Map.of(
                "message",
                "Profile submitted for review. "
                + "The admin will review your documents shortly.",
                "verificationStatus", "SUBMITTED"));
    }

    // ─── WebSocket: Driver GPS via STOMP ──────────────
    @MessageMapping("/driver.location")
    public void handleWebSocketLocation(
            @Payload DriverLocationRequest req,
            Authentication auth) {

        if (auth == null) return;
        Long driverId = authResolver.resolveId(auth);
        driverService.recordLocation(
                driverId, req.getLat(), req.getLng());
    }

    // ─── Inner DTO for profile submission ─────────────
    @Data
    public static class DriverProfileRequest {
        private String vehicleType;  // MOTO / CAR / TOKTOK / VAN
        @jakarta.validation.constraints.Size(max = 20, message = "Plate number is too long")
        private String vehiclePlate;
        private String driverMode;   // PACKAGE / PEOPLE / HYBRID
        private Double currentLat;
        private Double currentLng;
        @jakarta.validation.constraints.Size(max = 255, message = "Location is too long")
        private String currentLocation;
    }

    // ─── Helpers ───────────────────────────────────────
    private String resolveDocPath(User driver, DriverDocumentType type) {
        String path = type.get(driver);
        if (path == null) {
            throw new NotFoundException(
                    "No " + type.name().toLowerCase().replace("_", " ")
                    + " uploaded yet");
        }
        return path;
    }

}