package com.faster.backend.dto;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.RideVehicle;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * FIX (C2 — Critical): totalPrice and deliveryFee were REMOVED from this
 * DTO for standard app orders — a customer could POST
 * {"totalPrice": 0.01} and the platform's commission would be
 * calculated on a fake number. Standard LOGISTICS orders (customer's
 * own cart) still send item lines only — see below.
 *
 * FIX (product decision, O2O): O2O is different — the MERCHANT enters
 * their own order's price for a phone customer who isn't in the app.
 * That's the merchant's own sale, not a customer-supplied number, so
 * totalPrice IS trusted here specifically for isO2O=true requests.
 * deliveryFee is NEVER trusted from the client for ANY order type —
 * always computed server-side by PricingService from real distance.
 */
@Data
public class OrderRequest {

    // The app's own number for this order. The same number again gives the
    // same order instead of a second one (see OrderRequests).
    @Size(max = 64, message = "Invalid request key")
    private String requestKey;

    // ─── Which merchant (LOGISTICS / O2O orders only) ─
    // NOT required for MOBILITY (ride requests)
    private Long merchantId;

    // ─── Cart lines — required for standard LOGISTICS ─
    // (customer's own self-checkout cart). NOT used for
    // O2O (see totalPrice below) or MOBILITY.
    @Size(max = 50, message = "at most 50 different items in one order")
    private List<@NotNull(message = "empty order line") @Valid OrderItemLineRequest> items;

    // ─── Manual price — O2O ONLY ──────────────────────
    // The merchant's own entered price for a phone order.
    // Ignored/unused for standard LOGISTICS (those use
    // items above) and MOBILITY (no product involved).
    private BigDecimal totalPrice;

    // ─── Pickup location ──────────────────────────────
    // LOGISTICS/O2O: merchant store location
    // MOBILITY: customer current location (pickup point)
    //
    // Range-checked (not @NotNull — nullability is legitimate and
    // varies by order type, enforced manually per-branch in
    // OrderController/OrderService) the same way DriverLocationRequest
    // and MerchantLocationRequest already range-check coordinates:
    // without this, a value like
    // "1e400" — syntactically a valid JSON number — overflows to
    // Double.POSITIVE_INFINITY during deserialization and silently
    // bypassed PricingService's distance cap (fixed separately in
    // PricingService itself, but rejecting it here first means a
    // clean, immediate 400 instead of ever reaching pricing logic).
    @DecimalMin(value = "-90.0", message = "Invalid pickup latitude")
    @DecimalMax(value = "90.0", message = "Invalid pickup latitude")
    private Double pickupLat;

    @DecimalMin(value = "-180.0", message = "Invalid pickup longitude")
    @DecimalMax(value = "180.0", message = "Invalid pickup longitude")
    private Double pickupLng;
    @Size(max = 255, message = "Pickup address is too long")
    private String pickupAddress;

    // ─── Delivery location ────────────────────────────
    // LOGISTICS: customer home/delivery address
    // MOBILITY: customer destination
    // O2O: optional — only if merchant pins an exact map
    // location (Flow 1). May be null for the WhatsApp
    // "bridge link" flow (Flow 2) where the offline
    // customer shares location after order creation.
    @DecimalMin(value = "-90.0", message = "Invalid delivery latitude")
    @DecimalMax(value = "90.0", message = "Invalid delivery latitude")
    private Double deliveryLat;

    @DecimalMin(value = "-180.0", message = "Invalid delivery longitude")
    @DecimalMax(value = "180.0", message = "Invalid delivery longitude")
    private Double deliveryLng;
    @Size(max = 255, message = "Delivery address is too long")
    private String deliveryAddress;

    // ─── Notes ────────────────────────────────────────
    @Size(max = 500, message = "Notes are too long (500 characters max)")
    private String customerNotes;

    // Newer apps have a chat, so the driver does not get the customer's
    // number unless they share it. Missing from older apps.
    private Boolean hidePhone;

    // ─── Order type ───────────────────────────────────
    // LOGISTICS = package delivery (default)
    // MOBILITY = people transport (Uber-style ride)
    private Order.OrderType orderType;

    // ─── Ride vehicle (MOBILITY only) ─────────────────
    // Sets the minimum fare — see PricingService.calculateRideFee
    private RideVehicle rideVehicle;

    // ─── O2O fields (offline customer via phone) ──────
    // Set isO2O = true when merchant creates order
    // for a customer who called by phone
    private Boolean isO2O = false;

    // Required only when isO2O = true
    @Size(max = 20, message = "Phone number is too long")
    private String offlineCustomerPhone;

    // Landmark/address of offline customer
    @Size(max = 255, message = "Landmark is too long")
    private String offlineLandmark;
}