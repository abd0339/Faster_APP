package com.faster.backend.controller;

import com.faster.backend.dto.OrderQuoteResponse;
import com.faster.backend.dto.OrderRequest;
import com.faster.backend.dto.OrderStatusRequest;
import com.faster.backend.dto.SharedLocationRequest;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.OrderService;
import com.faster.backend.service.TrackingLinks;
import com.faster.backend.util.UtcTimestampSerializer;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class OrderController {

        private final OrderService orderService;
        private final OrderRepository orderRepository;
        private final AuthenticatedUserResolver authResolver;
        private final TrackingLinks trackingLinks;

        // ─────────────────────────────────────────────────
        // POST /api/orders/quote
        // FIX (C2): lets the customer app show the REAL,
        // server-computed price before the customer confirms.
        // Nothing is persisted — createOrder() below recomputes
        // from scratch regardless, so this is a display
        // convenience only, never a trusted value.
        // ─────────────────────────────────────────────────
        @PostMapping("/api/orders/quote")
        public ResponseEntity<?> quoteOrder(
                        @Valid @RequestBody OrderRequest req) {

                if (req.getMerchantId() == null) {
                        return ResponseEntity.badRequest()
                                        .body(Map.of("message",
                                                        "merchantId is required for a quote"));
                }

                OrderQuoteResponse quote = orderService.quoteLogisticsOrder(
                                req.getMerchantId(),
                                req.getItems(),
                                req.getPickupLat(),
                                req.getPickupLng(),
                                req.getDeliveryLat(),
                                req.getDeliveryLng());

                return ResponseEntity.ok(quote);
        }

        // ─────────────────────────────────────────────────
        // POST /api/orders/quote-delivery-fee
        // A merchant-free fee quote: takes only pickup and
        // delivery coordinates and returns the server-computed
        // delivery fee.
        //
        // Needed because the quote endpoint above requires a
        // merchantId (it prices a catalog cart), which Direct
        // Delivery doesn't have. This lets the customer app show
        // the REAL distance-based fee before they confirm,
        // instead of an editable box implying they set it.
        //
        // Display convenience only — createOrder() recomputes the
        // fee from scratch regardless, so this is never trusted.
        // ─────────────────────────────────────────────────
        @PostMapping("/api/orders/quote-delivery-fee")
        public ResponseEntity<?> quoteDeliveryFee(
                        @RequestBody Map<String, Double> body) {

                java.math.BigDecimal fee = orderService.quoteDeliveryFee(
                                body.get("pickupLat"),
                                body.get("pickupLng"),
                                body.get("deliveryLat"),
                                body.get("deliveryLng"));

                return ResponseEntity.ok(Map.of("deliveryFee", fee));
        }

        // ─────────────────────────────────────────────────
        // POST /api/orders/quote-ride
        // The real fare per vehicle (MOTO / CAR / TOKTOK) for a trip.
        // Missing coordinates quote the vehicle's minimum fare, which is
        // also what creating the ride without them would charge.
        // ─────────────────────────────────────────────────
        @PostMapping("/api/orders/quote-ride")
        public ResponseEntity<?> quoteRide(
                        @RequestBody Map<String, Double> body) {

                return ResponseEntity.ok(Map.of("fares", orderService.quoteRideFares(
                                body.get("pickupLat"),
                                body.get("pickupLng"),
                                body.get("deliveryLat"),
                                body.get("deliveryLng"))));
        }

        // ─────────────────────────────────────────────────
        // POST /api/orders
        // Who calls this:
        // MERCHANT → O2O (isO2O: true, offline customer by phone)
        // CUSTOMER → App order (LOGISTICS or MOBILITY)
        //
        // FIX (C2 — Critical): totalPrice/deliveryFee are no
        // longer read from the request. The client sends WHAT
        // was ordered (merchantId + item lines) and WHERE
        // (coordinates); OrderService + PricingService compute
        // the real price server-side from the merchant's own
        // catalog and real distance. See OrderRequest.java and
        // PricingService.java for the full explanation.
        // ─────────────────────────────────────────────────
        @PostMapping("/api/orders")
        public ResponseEntity<?> createOrder(
                        @Valid @RequestBody OrderRequest req,
                        Authentication auth) {

                User user = authResolver.resolve(auth);
                Order order;

                // ─── O2O: Merchant creates for offline customer ──
                if (Boolean.TRUE.equals(req.getIsO2O())) {

                        if (user.getRole() != User.Role.MERCHANT) {
                                return ResponseEntity.status(403)
                                                .body(Map.of("message",
                                                                "Only merchants can create O2O orders"));
                        }

                        if (req.getOfflineCustomerPhone() == null
                                        || req.getOfflineLandmark() == null) {
                                return ResponseEntity.badRequest()
                                                .body(Map.of("message",
                                                                "Phone and landmark are required for O2O orders"));
                        }

                        // O2O is a priced sale the merchant is entering on the
                        // customer's behalf — a $0 "sale" makes no sense, so
                        // zero itself is rejected, not just negative values.
                        ResponseEntity<?> priceRejection = requirePositivePrice(
                                        req.getTotalPrice(), false,
                                        "A valid order price is required for O2O orders");
                        if (priceRejection != null) {
                                return priceRejection;
                        }

                        order = orderService.createO2OOrder(
                                        user.getId(),
                                        req.getOfflineCustomerPhone(),
                                        req.getOfflineLandmark(),
                                        req.getTotalPrice(),
                                        req.getPickupLat(),
                                        req.getPickupLng(),
                                        req.getPickupAddress(),
                                        req.getDeliveryLat(),
                                        req.getDeliveryLng());

                } else if (req.getOrderType() == Order.OrderType.MOBILITY) {

                        // ─── MOBILITY: Customer requests a ride ──────────
                        // No items, no client-sent fee — server derives
                        // the ride fee from pickup→destination distance.
                        order = orderService.createMobilityOrder(
                                        user.getId(),
                                        req.getRideVehicle(),
                                        req.getPickupLat(),
                                        req.getPickupLng(),
                                        req.getPickupAddress(),
                                        req.getDeliveryLat(),
                                        req.getDeliveryLng(),
                                        req.getDeliveryAddress(),
                                        req.getOfflineCustomerPhone(),
                                        req.getCustomerNotes());

                } else if (req.getMerchantId() == null) {

                        // ─── DIRECT DELIVERY: customer sends a package ───
                        // FIX (blocker): this branch did not exist. A
                        // customer sending a parcel from A to B has NO
                        // merchant and NO catalog cart, so it fell into
                        // the store-order branch below and always failed
                        // with "merchantId is required for LOGISTICS
                        // orders" — the Direct Delivery feature was
                        // completely unusable.
                        //
                        // Pricing follows the same rule as O2O: the item
                        // value is the customer's own declared figure
                        // (it's their package — only they know what it's
                        // worth), while the delivery fee is ALWAYS
                        // server-computed from real distance. The client
                        // can never dictate the fee.
                        // Direct Delivery's "price" is the customer's own
                        // declared item value, not a sale — zero is a
                        // legitimate declaration (e.g. a document with no
                        // monetary value), so only negative is rejected,
                        // unlike O2O above.
                        ResponseEntity<?> priceRejection = requirePositivePrice(
                                        req.getTotalPrice(), true,
                                        "A valid item value is required");
                        if (priceRejection != null) {
                                return priceRejection;
                        }

                        // The recipient's phone is required: it's how the
                        // person receiving the parcel is told it's coming
                        // (free push if they're a user, SMS if not) and how
                        // the driver reaches them on arrival.
                        if (req.getOfflineCustomerPhone() == null
                                        || req.getOfflineCustomerPhone().isBlank()) {
                                return ResponseEntity.badRequest()
                                                .body(Map.of("message",
                                                                "Recipient phone number is required"));
                        }

                        order = orderService.createDirectDeliveryOrder(
                                        user.getId(),
                                        req.getTotalPrice(),
                                        req.getPickupLat(),
                                        req.getPickupLng(),
                                        req.getPickupAddress(),
                                        req.getDeliveryLat(),
                                        req.getDeliveryLng(),
                                        req.getDeliveryAddress(),
                                        req.getOfflineCustomerPhone(),
                                        req.getCustomerNotes());

                } else {

                        // ─── LOGISTICS: Customer orders from a store ─────
                        if (req.getMerchantId() == null) {
                                return ResponseEntity.badRequest()
                                                .body(Map.of("message",
                                                                "merchantId is required for LOGISTICS orders"));
                        }

                        if (req.getItems() == null || req.getItems().isEmpty()) {
                                return ResponseEntity.badRequest()
                                                .body(Map.of("message",
                                                                "Cart must contain at least one item"));
                        }

                        order = orderService.createOrder(
                                        req.getMerchantId(),
                                        user.getId(),
                                        req.getItems(),
                                        req.getPickupLat(),
                                        req.getPickupLng(),
                                        req.getPickupAddress(),
                                        req.getDeliveryLat(),
                                        req.getDeliveryLng(),
                                        req.getDeliveryAddress(),
                                        req.getCustomerNotes(),
                                        Order.OrderType.LOGISTICS);
                }

                return ResponseEntity.ok(order);
        }

        // ─────────────────────────────────────────────────
        // GET /api/orders/{id}
        // ─────────────────────────────────────────────────
        @GetMapping("/api/orders/{id}")
        public ResponseEntity<?> getOrderById(
                        @PathVariable Long id,
                        Authentication auth) {

                User user = authResolver.resolve(auth);
                // FIX: this returns the Order entity raw; a plain findById's
                // lazy driver proxy throws LazyInitializationException on
                // serialization once a driver is assigned (open-in-view is
                // false) — confirmed live. Must eagerly fetch driver.
                Order order = orderRepository.findByIdWithDriver(id)
                                .orElseThrow(() -> new NotFoundException("Order not found"));

                boolean isMerchant = order.getMerchant() != null &&
                                order.getMerchant().getId().equals(user.getId());
                boolean isDriver = order.getDriver() != null &&
                                order.getDriver().getId().equals(user.getId());
                boolean isCustomer = order.getCustomer() != null &&
                                order.getCustomer().getId().equals(user.getId());
                boolean isAdmin = user.getRole() == User.Role.ADMIN;

                if (!isMerchant && !isDriver && !isCustomer && !isAdmin) {
                        return ResponseEntity.status(403)
                                        .body(Map.of("message", "Access denied"));
                }

                return ResponseEntity.ok(orderService.withItems(order));
        }

        // ─────────────────────────────────────────────────
        // POST /api/orders/{id}/accept
        // ─────────────────────────────────────────────────
        @PostMapping("/api/orders/{id}/accept")
        public ResponseEntity<?> acceptOrder(
                        @PathVariable Long id,
                        Authentication auth) {

                User driver = authResolver.resolve(auth);

                if (driver.getRole() != User.Role.DRIVER) {
                        return ResponseEntity.status(403)
                                        .body(Map.of("message",
                                                        "Only drivers can accept orders"));
                }

                Order order = orderService.acceptOrder(driver.getId(), id);

                return ResponseEntity.ok(Map.of(
                                "message", "Order accepted successfully",
                                "trackingCode", order.getTrackingCode(),
                                "status", order.getStatus(),
                                "grandTotal", order.getGrandTotal(),
                                "deliveryAddress",
                                order.getDeliveryAddress() != null
                                                ? order.getDeliveryAddress()
                                                : ""));
        }

        // ─────────────────────────────────────────────────
        // PATCH /api/orders/{id}/status
        // ─────────────────────────────────────────────────
        @PatchMapping("/api/orders/{id}/status")
        public ResponseEntity<?> updateStatus(
                        @PathVariable Long id,
                        @Valid @RequestBody OrderStatusRequest req,
                        Authentication auth) {

                User user = authResolver.resolve(auth);

                if (req.getStatus() == Order.OrderStatus.DISPUTED) {
                        if (req.getDisputeReason() == null
                                        || req.getDisputeReason().isBlank()) {
                                return ResponseEntity.badRequest()
                                                .body(Map.of("message",
                                                                "Dispute reason is required"));
                        }
                        Order order = orderService.disputeOrder(
                                        id, req.getDisputeReason(), user.getId());
                        return ResponseEntity.ok(order);
                }

                Order order = orderService.updateStatus(
                                id, req.getStatus(), user.getId(), req.getCancelReason());

                return ResponseEntity.ok(Map.of(
                                "message", "Status updated to " + req.getStatus(),
                                "orderId", order.getId(),
                                "status", order.getStatus()));
        }

        // ─────────────────────────────────────────────────
        // GET /api/orders/merchant
        // ─────────────────────────────────────────────────
        @GetMapping("/api/orders/merchant")
        public ResponseEntity<List<Order>> getMerchantOrders(
                        Authentication auth) {
                User user = authResolver.resolve(auth);
                return ResponseEntity.ok(
                                orderService.getMerchantOrders(user.getId()));
        }

        // ─────────────────────────────────────────────────
        // GET /api/orders/driver
        // ─────────────────────────────────────────────────
        @GetMapping("/api/orders/driver")
        public ResponseEntity<List<Order>> getDriverOrders(
                        Authentication auth) {
                User user = authResolver.resolve(auth);
                return ResponseEntity.ok(
                                orderService.getDriverOrders(user.getId()));
        }

        // ─────────────────────────────────────────────────
        // GET /api/orders/driver/active
        // ─────────────────────────────────────────────────
        @GetMapping("/api/orders/driver/active")
        public ResponseEntity<List<Order>> getActiveDriverOrders(
                        Authentication auth) {
                User user = authResolver.resolve(auth);
                return ResponseEntity.ok(
                                orderService.getActiveDriverOrders(user.getId()));
        }

        // ─────────────────────────────────────────────────
        // GET /api/orders/customer
        // ─────────────────────────────────────────────────
        @GetMapping("/api/orders/customer")
        public ResponseEntity<List<Order>> getCustomerOrders(
                        Authentication auth) {
                Long customerId = authResolver.resolve(auth).getId();
                return ResponseEntity.ok(
                                orderService.getCustomerOrders(customerId));
        }

        // ─────────────────────────────────────────────────
        // GET /api/tracking/public/{trackingCode}
        // FIX: moved from /tracking/public/** to /api/tracking/public/**.
        // Previously nginx routed the human-facing tracking LINK
        // (sent via WhatsApp/SMS) straight to this JSON endpoint —
        // a customer clicking the link saw raw JSON text, not a
        // page. Now /tracking/public/** is served by the Flutter
        // SPA (a real page), which calls THIS endpoint internally
        // to fetch the data it needs. See nginx.conf and
        // PublicTrackingScreen (Flutter).
        //
        // Also now returns orderId (so the Flutter page can poll
        // status) and driver info once assigned.
        // ─────────────────────────────────────────────────
        @GetMapping("/api/tracking/public/{trackingCode}")
        public ResponseEntity<?> trackOrder(
                        @PathVariable String trackingCode) {

                Order order = orderService.trackOrder(trackingCode);

                Map<String, Object> response = new java.util.HashMap<>();
                response.put("orderId", order.getId());
                response.put("trackingCode", order.getTrackingCode());
                response.put("status", order.getStatus());
                response.put("cancelReason", order.getCancelReason());
                response.put("orderType", order.getOrderType());
                response.put("pickupAddress",
                                order.getPickupAddress() != null
                                                ? order.getPickupAddress()
                                                : "");
                response.put("deliveryAddress",
                                order.getDeliveryAddress() != null
                                                ? order.getDeliveryAddress()
                                                : "");
                response.put("deliveryLat", order.getDeliveryLat());
                response.put("deliveryLng", order.getDeliveryLng());
                response.put("grandTotal", order.getGrandTotal());
                response.put("deliveryFee", order.getDeliveryFee());
                response.put("createdAt",
                                UtcTimestampSerializer.format(order.getCreatedAt()));
                response.put("updatedAt",
                                UtcTimestampSerializer.format(order.getUpdatedAt()));

                if (order.getDriver() != null) {
                        response.put("driverName", order.getDriver().getFullName());
                        response.put("driverPhoto", order.getDriver().getPhotoUrl());
                        response.put("driverVehicleType",
                                        order.getDriver().getVehicleType() != null
                                                        ? order.getDriver().getVehicleType()
                                                        : "");
                        response.put("driverVehiclePlate",
                                        order.getDriver().getVehiclePlate() != null
                                                        ? order.getDriver().getVehiclePlate()
                                                        : "");
                }

                return ResponseEntity.ok(response);
        }

        // ─────────────────────────────────────────────────
        // PATCH /api/tracking/public/{trackingCode}/location
        // NEW — the offline customer opens their tracking
        // link and shares their location; this recomputes
        // the real distance-based delivery fee instead of
        // leaving it at the flat fallback used at order
        // creation when no coordinates were available yet.
        // Public — no auth. Drivers know the code, so the key from
        // the recipient's own link is needed as well.
        // ─────────────────────────────────────────────────
        @PatchMapping("/api/tracking/public/{trackingCode}/location")
        public ResponseEntity<?> updateTrackingLocation(
                        @PathVariable String trackingCode,
                        @RequestBody SharedLocationRequest body) {

                if (!trackingLinks.isKeyFor(trackingCode, body.key())) {
                        throw new ForbiddenException(
                                        "Please open the link from your message to share your location");
                }
                Order order = orderService.updateTrackingLocation(
                                trackingCode, body.lat(), body.lng());

                return ResponseEntity.ok(
                                buildLocationConfirmationResponse(order, "Location confirmed"));
        }

        // ─────────────────────────────────────────────────
        // PATCH /api/orders/{orderId}/cancel
        // Customer cancels their own order. Both rules (10-minute
        // window, and only before a driver accepts) are enforced in
        // OrderService — never trust the client's view of whether
        // the button should have been enabled.
        // ─────────────────────────────────────────────────
        @PatchMapping("/api/orders/{orderId}/cancel")
        public ResponseEntity<?> cancelOrder(
                        @PathVariable Long orderId,
                        Authentication auth) {

                User user = authResolver.resolve(auth);
                Order order = orderService.cancelOrderByCustomer(orderId, user.getId());

                return ResponseEntity.ok(Map.of(
                                "message", "Order cancelled",
                                "trackingCode", order.getTrackingCode(),
                                "status", order.getStatus()));
        }

        // PATCH /api/orders/{orderId}/hide
        // Takes a cancelled order off the caller's own list.
        @PatchMapping("/api/orders/{orderId}/hide")
        public ResponseEntity<?> hideOrder(
                        @PathVariable Long orderId,
                        Authentication auth) {

                User user = authResolver.resolve(auth);
                orderService.hideCancelledOrder(orderId, user.getId());
                return ResponseEntity.ok(Map.of("message", "Order removed from your list"));
        }

        // ─────────────────────────────────────────────────
        // GET /api/orders/{orderId}/driver-location
        // The live map's first position. 204 when there is none.
        // ─────────────────────────────────────────────────
        @GetMapping("/api/orders/{orderId}/driver-location")
        public ResponseEntity<?> getDriverLocation(
                        @PathVariable Long orderId,
                        Authentication auth) {

                User user = authResolver.resolve(auth);
                return orderService.getDriverPosition(orderId, user.getId())
                                .<ResponseEntity<?>>map(p -> ResponseEntity.ok(Map.of(
                                                "lat", p.lat(),
                                                "lng", p.lng(),
                                                "ageSeconds", Math.max(0, Duration.between(
                                                                p.at(), Instant.now()).toSeconds()))))
                                .orElseGet(() -> ResponseEntity.noContent().build());
        }

        // PATCH /api/orders/{orderId}/confirm-my-location
        // Optional: the recipient shares their exact location to
        // refine the fee and drop point. See the service method
        // for why this must never be required — the sender's
        // address remains the destination if they never tap.
        @PatchMapping("/api/orders/{orderId}/confirm-my-location")
        public ResponseEntity<?> confirmMyLocation(
                        @PathVariable Long orderId,
                        @RequestBody Map<String, Double> body,
                        Authentication auth) {

                User user = authResolver.resolve(auth);
                Order order = orderService.confirmRecipientLocation(
                                orderId, user.getPhone(),
                                body.get("lat"), body.get("lng"));

                return ResponseEntity.ok(
                                buildLocationConfirmationResponse(order, "Delivery location confirmed"));
        }

        // Shared by updateTrackingLocation and confirmMyLocation above —
        // both report whether the customer's shared location actually
        // got applied the same "honest" way: still 200 either way (the
        // flag must commit, not roll back, if the location was outside
        // the delivery-distance cap), but the message and
        // distanceFlagged field tell the truth about what happened.
        // FIX: O2O and Direct-Delivery's price checks used to differ by a
        // silent <= vs < operator with nothing marking whether that was
        // deliberate (O2O rejects $0, Direct-Delivery allows it) or
        // copy-paste drift. allowZero makes that policy an explicit,
        // visible parameter at each call site instead.
        private ResponseEntity<?> requirePositivePrice(
                        java.math.BigDecimal price, boolean allowZero, String errorMessage) {
                boolean invalid = price == null
                                || (allowZero
                                                ? price.compareTo(java.math.BigDecimal.ZERO) < 0
                                                : price.compareTo(java.math.BigDecimal.ZERO) <= 0);
                if (invalid) {
                        return ResponseEntity.badRequest()
                                        .body(Map.of("message", errorMessage));
                }
                return null;
        }

        private Map<String, Object> buildLocationConfirmationResponse(
                        Order order, String successMessage) {
                boolean flagged = Boolean.TRUE.equals(order.getIsDistanceFlagged());
                return Map.of(
                                "message", flagged
                                                ? "We received your location, but it's outside our delivery area — our team will review it"
                                                : successMessage,
                                "trackingCode", order.getTrackingCode(),
                                "deliveryFee", order.getDeliveryFee(),
                                "grandTotal", order.getGrandTotal(),
                                "distanceFlagged", flagged);
        }

}
