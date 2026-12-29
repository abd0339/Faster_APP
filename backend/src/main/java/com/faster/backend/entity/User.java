package com.faster.backend.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Email;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

// Writes only the columns that changed: a slow request (a picture upload)
// must not put back an old debt or online flag it read earlier.
@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "users")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties({ "hibernateLazyInitializer",
        "handler", "password" })
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ─── Identity ───────────────────────────────────
    @Column(nullable = false)
    private String fullName;

    @Column(nullable = false, unique = true)
    private String phone;

    @Email
    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String password;

    // Sessions that started before this are no longer valid.
    @Column(name = "password_changed_at")
    @JsonIgnore
    private LocalDateTime passwordChangedAt;

    // Version of the Terms and Privacy Policy agreed to at registration.
    @Column(name = "terms_version", length = 20)
    @JsonIgnore
    private String termsVersion;

    @Column(name = "terms_accepted_at")
    @JsonIgnore
    private LocalDateTime termsAcceptedAt;

    // ─── Role ────────────────────────────────────────
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    // ─── Account Status ──────────────────────────────
    @Builder.Default
    private Boolean isActive = true;

    // Is email verified?
    @Builder.Default
    private Boolean isEmailVerified = false;

    // SHA-256 of the token in the latest verification link.
    @Column(name = "email_verify_token_hash", length = 64, unique = true)
    @JsonIgnore
    private String emailVerifyTokenHash;

    @Column(name = "email_verify_sent_at")
    @JsonIgnore
    private LocalDateTime emailVerifySentAt;

    // Is phone verified?
    @Builder.Default
    private Boolean isPhoneVerified = false;

    // ─── Driver-specific fields ──────────────────────
    @Builder.Default
    private BigDecimal debtAmount = BigDecimal.ZERO;

    @Builder.Default
    private Boolean isBlocked = false;

    // Written by an admin, for this user only: never part of an order.
    @JsonIgnore
    private String blockReason;
    @JsonIgnore
    private String rejectionReason;

    @Enumerated(EnumType.STRING)
    private DriverMode driverMode;

    @Builder.Default
    private Boolean isOnline = false;

    // ─── Driver Verification (Phase 2) ──────────────────
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private DriverVerificationStatus verificationStatus = DriverVerificationStatus.PENDING;

    // Vehicle info
    private String vehicleType; // MOTO / CAR / TOKTOK
    private String vehiclePlate;

    // ─── Merchant store location (Role.MERCHANT only) ─
    // Null until the merchant sets it via
    // PUT /api/merchant/location. PricingService falls
    // back to the flat minimum delivery fee while this
    // is null — see PricingService.calculateDeliveryFee().
    private Double storeLatitude;
    private Double storeLongitude;
    private String storeAddress;

    // ─── Document paths (PRIVATE storage — never public) ─
    // These store a RELATIVE path under the private upload
    // root (e.g. "drivers/42/profile-<uuid>.jpg"), never a
    // public URL. Files are served only through the
    // authenticated /api/driver/documents/{type} and
    // /api/admin/drivers/{id}/documents/{type} endpoints —
    // see FileStorageService and DriverController.
    private String driverPhotoUrl;
    private String nationalIdUrl;
    private String vehiclePaperUrl;

    // NEW — driver's license, front and back
    // (national ID stays a single photo per product decision)
    private String driverLicenseFrontUrl;
    private String driverLicenseBackUrl;

    // ─── Public profile picture (stores and drivers) ─
    private String photoUrl;

    // ─── What customers see on the page of a store ───
    @JsonIgnore
    private String storeCoverUrl;
    @Column(length = 300)
    @JsonIgnore
    private String storeDescription;

    // ─── Timestamps ──────────────────────────────────
    @Column(updatable = false)
    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    // ─── Enums ───────────────────────────────────────
    public enum Role {
        MERCHANT,
        DRIVER,
        CUSTOMER,
        ADMIN
    }

    public enum DriverMode {
        PEOPLE,
        PACKAGE,
        HYBRID
    }

    public enum DriverVerificationStatus {
    PENDING,     // Just registered, docs not submitted
    SUBMITTED,   // Driver uploaded docs, waiting admin
    APPROVED,    // Admin approved → can go online
    REJECTED     // Admin rejected → needs to resubmit
    }

    /** What a blocked user is told. */
    public String blockedText() {
        String paused = "Your account has been paused. ";
        if (blockReason != null) {
            return paused + "Reason: " + blockReason
                    + (blockReason.matches(".*[.!?]") ? "" : ".") + " Please contact support.";
        }
        if (debtAmount != null && debtAmount.signum() > 0) {
            return paused + "Please pay your commission of $" + debtAmount
                    + " via OMT or WishMoney, then contact support.";
        }
        return paused + "Please contact support.";
    }

    /** The vehicles drivers can register: rides are matched by these. */
    public static boolean isKnownVehicle(String vehicleType) {
        return vehicleType != null && java.util.Set.of("MOTO", "CAR", "TOKTOK", "VAN")
                .contains(vehicleType.trim().toUpperCase());
    }
}
