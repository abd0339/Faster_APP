package com.faster.backend.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.faster.backend.dto.OrderDriver;
import com.faster.backend.dto.OrderLine;
import com.faster.backend.util.PhoneNumbers;
import com.faster.backend.util.UtcTimestampSerializer;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.annotation.JsonSerialize;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.Hibernate;
import org.hibernate.annotations.DynamicUpdate;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Entity
@Table(name = "orders", indexes = {
                @Index(name = "idx_order_merchant", columnList = "merchant_id"),
                @Index(name = "idx_order_driver", columnList = "driver_id"),
                @Index(name = "idx_order_customer", columnList = "customer_id"),
                @Index(name = "idx_order_status", columnList = "status"),
                @Index(name = "idx_order_tracking", columnList = "tracking_code"),
                @Index(name = "idx_order_created", columnList = "created_at")
})
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties({ "hibernateLazyInitializer",
                "handler" })
// Write only the columns a transaction changed. A full-row update from a
// location or price change would put back a stale status and driver_id if a
// driver accepted the order in the meantime.
@DynamicUpdate
public class Order {

        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        // ─── Unique tracking code for O2O link ───────────
        // Format: FST-7K2MQ9XR4T
        @Column(nullable = false, unique = true)
        private String trackingCode;

        // ─── Three sides of the order ────────────────────
        // Nullable — MOBILITY orders have no merchant
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "merchant_id", nullable = true)
        @JsonIgnore
        private User merchant;

        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "driver_id")
        @JsonIgnore
        private User driver;

        @JsonProperty("driver")
        public OrderDriver driverCard() {
                return OrderDriver.of(this);
        }

        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "customer_id")
        @JsonIgnore
        private User customer;

        // Rides and parcels sent by a customer have no store. The apps need
        // to know: only a store can mark an order as preparing or ready.
        @JsonProperty("hasStore")
        public boolean hasStore() {
                return merchant != null;
        }

        // For the driver, who has to find it. Null where the query did not
        // load the store.
        @JsonProperty("storeName")
        public String storeName() {
                return merchant != null && Hibernate.isInitialized(merchant)
                                ? merchant.getFullName() : null;
        }

        // ─── O2O Bridge (offline customer) ───────────────
        // Used when merchant creates order for phone customer
        private String offlineCustomerPhone;
        private String offlineCustomerLandmark;

        // A customer with the app can chat, so their number is theirs to give.
        // True for orders of older apps, which have no chat.
        @Builder.Default
        @Column(name = "phone_shared", nullable = false)
        @JsonIgnore
        private Boolean phoneShared = true;

        /**
         * Whether this user is the customer of the order: the one who placed
         * it, or on a phone order of a store the one it is for.
         */
        public boolean isFor(User user) {
                return customer != null
                                ? customer.getId().equals(user.getId())
                                : PhoneNumbers.same(offlineCustomerPhone, user.getPhone());
        }

        /** A driver has it and it has not ended. */
        public boolean carried() {
                return switch (status) {
                        case ACCEPTED, PREPARING, READY_FOR_PICKUP, PICKED_UP -> true;
                        default -> false;
                };
        }

        // ─── Whom the driver can reach ────────────────────
        // Not columns: set only on what the driver of this order gets, and
        // only until the order has ended. With a name the driver can chat;
        // the number is only there when the customer shares it.
        @Transient
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String customerName;
        @Transient
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String customerPhone;
        // ─── O2O price review flag (M3 fix) ──────────────
        // O2O totalPrice is still manually entered by the
        // merchant (phone orders can include off-catalog
        // items, so full catalog recompute isn't viable) —
        // see PricingService.validateO2OPrice(). This is a
        // review flag, not a block: a suspiciously low price
        // still goes through, but shows up in
        // GET /api/admin/orders/price-flagged for manual review.
        @Builder.Default
        private Boolean isPriceFlagged = false;
        private String priceFlagReason;

        // ─── Delivery-distance review flag (input-hardening) ─
        // Flagged when the delivery distance exceeds the
        // configured cap — see PricingService
        // .exceedsMaxDeliveryDistance(). Also a review flag,
        // not a block: shows up in
        // GET /api/admin/orders/distance-flagged for manual
        // review.
        @Builder.Default
        private Boolean isDistanceFlagged = false;
        private String distanceFlagReason;

        // ─── Order type ───────────────────────────────────
        @Enumerated(EnumType.STRING)
        @Column(nullable = false)
        @Builder.Default
        private OrderType orderType = OrderType.LOGISTICS;

        // ─── Ride vehicle (MOBILITY only) ─────────────────
        // The fare was priced for it, so only matching drivers may accept.
        @Enumerated(EnumType.STRING)
        @Column(name = "ride_vehicle", length = 20)
        private RideVehicle rideVehicle;

        // ─── Order status lifecycle ───────────────────────
        @Enumerated(EnumType.STRING)
        @Column(nullable = false)
        @Builder.Default
        private OrderStatus status = OrderStatus.PENDING;

        // ─── FINANCIALS ───────────────────────────────────

        // Product value only (what driver pays merchant)
        @Column(nullable = false, name = "total_price", precision = 10, scale = 2)
        private BigDecimal totalPrice;

        // Delivery fee charged to customer
        // This is what the driver earns per trip
        @Builder.Default
        @Column(name = "delivery_fee", precision = 10, scale = 2)
        private BigDecimal deliveryFee = BigDecimal.ZERO;

        // Platform commission = 20% of delivery fee ONLY
        // Auto-calculated on order creation
        @Builder.Default
        @Column(name = "commission_amount", precision = 10, scale = 2)
        private BigDecimal commissionAmount = BigDecimal.ZERO;

        // Grand total customer pays
        // = totalPrice + deliveryFee
        @Builder.Default
        @Column(name = "grand_total", precision = 10, scale = 2)
        private BigDecimal grandTotal = BigDecimal.ZERO;

        // What driver pays merchant at pickup (= totalPrice)
        @Builder.Default
        @Column(name = "driver_pays_merchant", precision = 10, scale = 2)
        private BigDecimal driverPaysMerchant = BigDecimal.ZERO;

        // Merchant daily commission = 10% of daily sales
        // Calculated and stored per order for daily totals
        @Builder.Default
        @Column(name = "merchant_commission", precision = 10, scale = 2)
        private BigDecimal merchantCommission = BigDecimal.ZERO;

        // The USD/LBP rate when the order was made. Everybody sees the prices
        // in LBP with this one, also after the rate has changed.
        @Column(name = "exchange_rate", precision = 14, scale = 2)
        private BigDecimal exchangeRate;

        // ─── Offer included in the price (store orders) ───
        @Column(name = "applied_offer_id")
        private Long appliedOfferId;

        // ─── Already in a nightly merchant commission entry ─
        @Builder.Default
        @Column(name = "merchant_commission_billed")
        @JsonIgnore
        private Boolean merchantCommissionBilled = false;

        // ─── What was ordered (store orders) ──────────────
        // Not a column: filled in by PricingService.attachItems for the
        // people who handle or placed the order.
        @Transient
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private List<OrderLine> items;

        // ─── Location data ────────────────────────────────
        private Double pickupLat;
        private Double pickupLng;
        private String pickupAddress;

        private Double deliveryLat;
        private Double deliveryLng;
        private String deliveryAddress;

        // ─── Timing ──────────────────────────────────────
        @JsonSerialize(using = UtcTimestampSerializer.class)
        private LocalDateTime acceptedAt;
        @JsonSerialize(using = UtcTimestampSerializer.class)
        private LocalDateTime pickedUpAt;
        @JsonSerialize(using = UtcTimestampSerializer.class)
        private LocalDateTime deliveredAt;
        // Stays when the driver leaves: a customer cannot cancel food that is
        // already being made.
        @JsonSerialize(using = UtcTimestampSerializer.class)
        private LocalDateTime storeStartedAt;
        @JsonIgnore
        private LocalDateTime noDriverAlertAt;

        @Builder.Default
        private Integer estimatedPrepMinutes = 15;

        // ─── Notes & Dispute ─────────────────────────────
        @Column(columnDefinition = "TEXT")
        private String customerNotes;

        @Column(columnDefinition = "TEXT")
        private String disputeReason;

        // Why the store cancelled, for the customer
        @Column(name = "cancel_reason")
        private String cancelReason;

        // Taken off the customer's or the store's own list. The order stays.
        @Builder.Default
        @Column(name = "hidden_by_customer", nullable = false)
        @com.fasterxml.jackson.annotation.JsonIgnore
        private Boolean hiddenByCustomer = false;

        @Builder.Default
        @Column(name = "hidden_by_merchant", nullable = false)
        @com.fasterxml.jackson.annotation.JsonIgnore
        private Boolean hiddenByMerchant = false;

        // ─── Timestamps ──────────────────────────────────
        @Column(updatable = false)
        @JsonSerialize(using = UtcTimestampSerializer.class)
        private LocalDateTime createdAt;
        @JsonSerialize(using = UtcTimestampSerializer.class)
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

        // ─── Order Type ───────────────────────────────────
        public enum OrderType {
                LOGISTICS, // Package delivery
                MOBILITY // People transport
        }

        // ─── Order Status ─────────────────────────────────
        public enum OrderStatus {
                PENDING, // Waiting for driver
                ACCEPTED, // Driver accepted
                PREPARING, // Merchant preparing
                READY_FOR_PICKUP, // Ready at merchant
                PICKED_UP, // Driver has the package
                DELIVERED, // Completed ✅
                CANCELLED, // Cancelled ❌
                DISPUTED // Problem reported ⚠️
        }
}