package com.faster.backend.service;

import com.faster.backend.dto.CartPrice;
import com.faster.backend.dto.OrderItemLineRequest;
import com.faster.backend.dto.OrderSummary;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.RideVehicle;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.AfterCommit;
import com.faster.backend.util.Paging;
import com.faster.backend.util.PhoneNumbers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderService {

        private static final int MAX_OPEN_ORDERS = 5;

        private final OrderRepository orderRepository;
        private final UserRepository userRepository;
        private final LocationService locationService;
        private final SimpMessagingTemplate messagingTemplate;
        private final LedgerService ledgerService;
        private final CommunicationService communicationService;
        private final PricingService pricingService;
        private final PushNotificationService pushNotificationService;
        private final DispatchService dispatchService;
        private final com.faster.backend.config.DispatchProperties dispatchProperties;
        private final MessageLimitService messageLimits;
        private final StoreScheduleService storeSchedules;

        // This exact call was copy-pasted at all 4 order-creation call
        // sites plus both delivery-fee-recalculation call sites (6
        // total) — a rate or rounding-mode change had to land in all
        // 6 correctly, and nothing enforced that it did. The rate
        // itself now lives on PricingService (shared with
        // LedgerService, which posts the actual debit this is an
        // estimate of — see PricingService.calculateDriverCommission's
        // own doc). Deliberately NOT unifying the surrounding
        // grandTotal/totalPrice assembly the same way — those genuinely
        // differ per order type (e.g. MOBILITY has no separate item
        // total), so forcing one shared shape there would be the wrong
        // kind of simplification.
        private BigDecimal calculateDriverCommission(BigDecimal deliveryFee) {
                return pricingService.calculateDriverCommission(deliveryFee);
        }

        // ─────────────────────────────────────────────────
        // quoteDeliveryFee, updateTrackingLocation, and
        // confirmRecipientLocation all take
        // raw lat/lng off a Map<String, Double> request body — unlike
        // OrderRequest (createOrder), there is no DTO/@Valid layer in
        // front of them, so a finite-but-out-of-range value (e.g.
        // pickupLat + 360, which wraps back onto a real point on the
        // sphere) was never caught by PricingService's non-finite-
        // distance guard. That let a garbage coordinate pass the
        // distance cap at a near-zero computed distance and get
        // persisted as deliveryLat/deliveryLng and broadcast to a
        // real driver's map. Reject both non-finite AND out-of-range
        // values here, before any flag-path, fee calculation, or DB
        // read runs — this matters most for updateTrackingLocation,
        // which is PUBLIC and unauthenticated (anyone holding a
        // tracking code can call it).
        private void validateLatitude(Double lat) {
                if (lat != null && (!Double.isFinite(lat) || lat < -90.0 || lat > 90.0)) {
                        throw new BusinessException("Invalid latitude");
                }
        }

        private void validateLongitude(Double lng) {
                if (lng != null && (!Double.isFinite(lng) || lng < -180.0 || lng > 180.0)) {
                        throw new BusinessException("Invalid longitude");
                }
        }

        private void validateCoordinates(Double lat, Double lng) {
                validateLatitude(lat);
                validateLongitude(lng);
        }

        private static final Duration STORE_ALERT_EXPIRY = Duration.ofHours(1);

        // ─────────────────────────────────────────────────
        // FIX (M2): ORDER STATUS STATE MACHINE
        //
        // Previously updateStatus() accepted ANY newStatus from
        // any authorized party with zero validation of the
        // current state — a single PATCH request could jump
        // PENDING → DELIVERED directly, skipping PREPARING,
        // READY_FOR_PICKUP, and PICKED_UP entirely, which would
        // immediately trigger driver commission for work that
        // was never actually done.
        //
        // This map is the single source of truth for which
        // transitions are legal from which state. ACCEPTED is
        // deliberately absent as a reachable target here — it
        // can ONLY happen through acceptOrder()'s atomic
        // assignDriver() update, never through this generic
        // status endpoint.
        // ─────────────────────────────────────────────────
        private static final Map<Order.OrderStatus, Set<Order.OrderStatus>> ALLOWED_TRANSITIONS = new EnumMap<>(
                        Order.OrderStatus.class);

        static {
                ALLOWED_TRANSITIONS.put(Order.OrderStatus.PENDING,
                                EnumSet.of(Order.OrderStatus.CANCELLED));
                ALLOWED_TRANSITIONS.put(Order.OrderStatus.ACCEPTED,
                                EnumSet.of(Order.OrderStatus.PREPARING,
                                                Order.OrderStatus.PICKED_UP,
                                                Order.OrderStatus.CANCELLED));
                ALLOWED_TRANSITIONS.put(Order.OrderStatus.PREPARING,
                                EnumSet.of(Order.OrderStatus.READY_FOR_PICKUP,
                                                Order.OrderStatus.PICKED_UP,
                                                Order.OrderStatus.CANCELLED));
                ALLOWED_TRANSITIONS.put(Order.OrderStatus.READY_FOR_PICKUP,
                                EnumSet.of(Order.OrderStatus.PICKED_UP,
                                                Order.OrderStatus.CANCELLED));
                // Once picked up, the driver has the physical goods —
                // cancellation is no longer a valid outcome, only delivery.
                ALLOWED_TRANSITIONS.put(Order.OrderStatus.PICKED_UP,
                                EnumSet.of(Order.OrderStatus.DELIVERED));
                // Terminal states — no transitions out via this endpoint.
                // DISPUTED is entered only through disputeOrder(), and
                // resolved only through AdminService.resolveDispute().
                ALLOWED_TRANSITIONS.put(Order.OrderStatus.DELIVERED,
                                EnumSet.noneOf(Order.OrderStatus.class));
                ALLOWED_TRANSITIONS.put(Order.OrderStatus.CANCELLED,
                                EnumSet.noneOf(Order.OrderStatus.class));
                ALLOWED_TRANSITIONS.put(Order.OrderStatus.DISPUTED,
                                EnumSet.noneOf(Order.OrderStatus.class));
        }

        // On a store order the store says when it prepares the order and when
        // it is ready, and the driver when it is picked up and delivered. The
        // driver may pick up without "ready", in case the store forgets it.
        // Without a store (rides, parcels) every step is the driver's.
        private static void requireOwnStep(Order order,
                        Order.OrderStatus next, boolean isMerchant) {
                if (!order.hasStore() || next == Order.OrderStatus.CANCELLED) {
                        return;
                }
                boolean storeStep = next == Order.OrderStatus.PREPARING
                                || next == Order.OrderStatus.READY_FOR_PICKUP;
                if (storeStep && !isMerchant) {
                        throw new BusinessException(
                                        "Only the store can mark this order as "
                                                        + (next == Order.OrderStatus.PREPARING
                                                                        ? "preparing." : "ready."));
                }
                if (!storeStep && isMerchant) {
                        throw new BusinessException(
                                        "Only the driver can mark this order as "
                                                        + (next == Order.OrderStatus.PICKED_UP
                                                                        ? "picked up." : "delivered."));
                }
                if (next == Order.OrderStatus.PICKED_UP
                                && order.getStatus() == Order.OrderStatus.ACCEPTED) {
                        throw new BusinessException(
                                        "The store has not started preparing this order yet. "
                                                        + "Please ask the store to press Start preparing.");
                }
        }

        // ─────────────────────────────────────────────────
        // QUOTE — display-only, never trusted for creation
        // ─────────────────────────────────────────────────
        public com.faster.backend.dto.OrderQuoteResponse quoteLogisticsOrder(
                        Long merchantId,
                        List<OrderItemLineRequest> items,
                        Double pickupLat, Double pickupLng,
                        Double deliveryLat, Double deliveryLng) {

                User merchant = getAvailableStore(merchantId);

                // Pickup for a store order is always the STORE's
                // location, never a client-supplied value — same
                // C2 rule as pricing itself. Falls back to whatever
                // was passed in (normally null from the storefront
                // flow) only while the merchant hasn't set one yet;
                // PricingService then applies its flat min-fee.
                Double effectivePickupLat = merchant.getStoreLatitude() != null
                                ? merchant.getStoreLatitude() : pickupLat;
                Double effectivePickupLng = merchant.getStoreLongitude() != null
                                ? merchant.getStoreLongitude() : pickupLng;

                refuseTooFar(effectivePickupLat, effectivePickupLng, deliveryLat, deliveryLng);

                CartPrice price = pricingService.priceCart(merchantId, items,
                                pricingService.calculateDeliveryFee(
                                                effectivePickupLat, effectivePickupLng,
                                                deliveryLat, deliveryLng));

                return com.faster.backend.dto.OrderQuoteResponse.builder()
                                .subtotal(price.subtotal())
                                .discount(price.discount())
                                .offerTitle(price.offer() != null
                                                ? price.offer().getTitle() : null)
                                .totalPrice(price.itemsTotal())
                                .deliveryFee(price.deliveryFee())
                                .grandTotal(price.grandTotal())
                                .exchangeRate(pricingService.lbpRate())
                                .build();
        }

        private void refuseTooFar(Double pickupLat, Double pickupLng,
                        Double deliveryLat, Double deliveryLng) {
                if (pricingService.exceedsMaxDeliveryDistance(
                                pickupLat, pickupLng, deliveryLat, deliveryLng)) {
                        throw new BusinessException(
                                        "This address is too far away. Please choose one that is nearer.");
                }
        }

        // Without the point the price would be the minimum for any distance.
        private static void requirePlace(Double lat, Double lng, String what) {
                if (lat == null || lng == null) {
                        throw new BusinessException(
                                        "Choose the " + what + " from the list or on the map");
                }
        }

        // Every order rings the phones of nearby drivers, and one for somebody
        // else also costs us an SMS.
        private void limitOrders(User customer, String recipientPhone) {
                if (orderRepository.countOpenByCustomer(customer.getId()) >= MAX_OPEN_ORDERS) {
                        throw new BusinessException("You already have " + MAX_OPEN_ORDERS
                                        + " open orders. Please wait until one is finished, or cancel it.");
                }
                if (recipientPhone != null && !recipientPhone.isBlank()) {
                        messageLimits.checkSender(customer);
                }
        }

        // ─────────────────────────────────────────────────
        // CREATE STANDARD ORDER (LOGISTICS)
        // ─────────────────────────────────────────────────
        @Transactional
        public Order createOrder(Long merchantId,
                        Long customerId,
                        List<OrderItemLineRequest> items,
                        Double pickupLat,
                        Double pickupLng,
                        String pickupAddress,
                        Double deliveryLat,
                        Double deliveryLng,
                        String deliveryAddress,
                        String customerNotes,
                        Order.OrderType orderType,
                        boolean phoneShared) {

                User merchant = getAvailableStore(merchantId);
                User customer = getUser(customerId);
                storeSchedules.closedMessage(merchantId).ifPresent(message -> {
                        throw new BusinessException(message);
                });
                if (merchant.getStoreLatitude() == null || merchant.getStoreLongitude() == null) {
                        throw new BusinessException(
                                        "This store has not set its location yet, so it cannot take orders");
                }
                requirePlace(deliveryLat, deliveryLng, "delivery address");

                // Same store-location resolution as quoteLogisticsOrder()
                // above — see comment there. Keep in sync.
                Double effectivePickupLat = merchant.getStoreLatitude() != null
                                ? merchant.getStoreLatitude() : pickupLat;
                Double effectivePickupLng = merchant.getStoreLongitude() != null
                                ? merchant.getStoreLongitude() : pickupLng;
                String effectivePickupAddress = merchant.getStoreAddress() != null
                                ? merchant.getStoreAddress() : pickupAddress;

                BigDecimal actualDeliveryFee = pricingService.calculateDeliveryFee(
                                effectivePickupLat, effectivePickupLng, deliveryLat, deliveryLng);
                CartPrice price = pricingService.priceCart(
                                merchantId, items, actualDeliveryFee);

                BigDecimal driverCommission = calculateDriverCommission(actualDeliveryFee);
                BigDecimal merchantCommission =
                                pricingService.calculateMerchantCommission(price.itemsTotal());

                refuseTooFar(effectivePickupLat, effectivePickupLng, deliveryLat, deliveryLng);

                Order order = Order.builder()
                                .trackingCode(generateTrackingCode())
                                .merchant(merchant)
                                .customer(customer)
                                .orderType(Order.OrderType.LOGISTICS)
                                .status(Order.OrderStatus.PENDING)
                                .totalPrice(price.itemsTotal())
                                .deliveryFee(actualDeliveryFee)
                                .commissionAmount(driverCommission)
                                .grandTotal(price.grandTotal())
                                .driverPaysMerchant(price.driverPaysMerchant())
                                .merchantCommission(merchantCommission)
                                .appliedOfferId(price.offer() != null
                                                ? price.offer().getId() : null)
                                .estimatedPrepMinutes(pricingService.prepMinutes(items))
                                .pickupLat(effectivePickupLat)
                                .pickupLng(effectivePickupLng)
                                .pickupAddress(effectivePickupAddress)
                                .deliveryLat(deliveryLat)
                                .deliveryLng(deliveryLng)
                                .deliveryAddress(deliveryAddress)
                                .customerNotes(customerNotes)
                                .phoneShared(phoneShared)
                                .exchangeRate(pricingService.lbpRate())
                                .build();

                limitOrders(customer, null);
                Order saved = orderRepository.save(order);

                pricingService.claimOffer(price.offer());
                pricingService.decrementStockForOrder(saved.getId(), items);
                pricingService.attachItems(List.of(saved));
                alertStore(saved);

                notifyNearestDrivers(
                                saved, effectivePickupLat, effectivePickupLng,
                                Order.OrderType.LOGISTICS);

                log.info("📦 LOGISTICS order {} | Merchant: {} | Total: ${}",
                                saved.getId(), merchantId, saved.getGrandTotal());

                return saved;
        }

        // ─────────────────────────────────────────────────
        // CREATE MOBILITY ORDER (Uber-style ride)
        // ─────────────────────────────────────────────────
        @Transactional
        public Order createMobilityOrder(
                        Long customerId,
                        RideVehicle vehicle,
                        Double pickupLat,
                        Double pickupLng,
                        String pickupAddress,
                        Double deliveryLat,
                        Double deliveryLng,
                        String deliveryAddress,
                        String recipientPhone,
                        String customerNotes,
                        boolean phoneShared) {

                User customer = getUser(customerId);
                recipientPhone = recipientPhone == null || recipientPhone.isBlank()
                                ? null : PhoneNumbers.normalize(recipientPhone);
                requirePlace(pickupLat, pickupLng, "pickup point");
                requirePlace(deliveryLat, deliveryLng, "destination");

                BigDecimal actualFee = pricingService.calculateRideFee(
                                vehicle, pickupLat, pickupLng, deliveryLat, deliveryLng);

                BigDecimal driverCommission = calculateDriverCommission(actualFee);

                BigDecimal totalPrice = BigDecimal.ZERO
                                .setScale(2, RoundingMode.HALF_UP);
                BigDecimal grandTotal = actualFee;

                Order order = Order.builder()
                                .trackingCode(generateTrackingCode())
                                .merchant(null)
                                .customer(customer)
                                .orderType(Order.OrderType.MOBILITY)
                                .rideVehicle(vehicle)
                                .status(Order.OrderStatus.PENDING)
                                .totalPrice(totalPrice)
                                .deliveryFee(actualFee)
                                .commissionAmount(driverCommission)
                                .grandTotal(grandTotal)
                                .driverPaysMerchant(BigDecimal.ZERO)
                                .merchantCommission(BigDecimal.ZERO)
                                .pickupLat(pickupLat)
                                .pickupLng(pickupLng)
                                .pickupAddress(pickupAddress)
                                .deliveryLat(deliveryLat)
                                .deliveryLng(deliveryLng)
                                .deliveryAddress(deliveryAddress)
                                // FIX: this parameter used to be silently
                                // dropped — forwarded by the controller from
                                // the same offlineCustomerPhone field O2O/
                                // Direct-Delivery use, but never persisted or
                                // notified here. A ride booked "for someone
                                // else" left no trace of whose ride it was
                                // and never told that person it was coming.
                                .offlineCustomerPhone(recipientPhone)
                                .customerNotes(customerNotes)
                                .phoneShared(phoneShared)
                                .exchangeRate(pricingService.lbpRate())
                                .build();

                limitOrders(customer, recipientPhone);
                Order saved = orderRepository.save(order);

                // No-ops when recipientPhone is null/blank (the common
                // case — most rides are for the customer themselves, not
                // booked for someone else).
                afterCommit(() -> communicationService.sendO2OTrackingLink(saved));

                notifyNearestDrivers(
                                saved, pickupLat, pickupLng,
                                Order.OrderType.MOBILITY);

                log.info("🚗 MOBILITY order {} | Fee: ${}",
                                saved.getId(), actualFee);

                return saved;
        }

        // ─────────────────────────────────────────────────
        // CANCEL ORDER BY CUSTOMER
        //
        // Any time while no driver has accepted (status PENDING), also when
        // the cancel and the accept arrive at the same moment. Once a
        // driver has accepted, they may already be travelling to the
        // pickup. Letting a customer cancel at that point wastes the
        // driver's time and fuel with no compensation, which is
        // exactly how you lose drivers. After acceptance the
        // customer must go through the dispute flow instead.
        //
        // No commission or ledger entries are touched here because
        // nothing has been earned yet — commission is only recorded
        // on delivery.
        // ─────────────────────────────────────────────────
        @Transactional
        public Order cancelOrderByCustomer(Long orderId, Long customerId) {

                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));

                // Must be the customer's own order
                if (order.getCustomer() == null
                                || !order.getCustomer().getId().equals(customerId)) {
                        throw new ForbiddenException(
                                        "You can only cancel your own orders");
                }

                if (order.getStatus() == Order.OrderStatus.CANCELLED) {
                        throw new BusinessException("This order is already cancelled");
                }

                // A driver has already taken it
                if (order.getStatus() != Order.OrderStatus.PENDING) {
                        throw new BusinessException(
                                        "A driver has already accepted this order, so it "
                                                        + "can no longer be cancelled. Please contact "
                                                        + "support if there is a problem.");
                }

                // Its driver left, but the store has made it.
                if (order.getStoreStartedAt() != null) {
                        throw new BusinessException(
                                        "The store has already prepared this order, so it can no "
                                                        + "longer be cancelled. We are looking for another "
                                                        + "driver. Please contact support if there is a problem.");
                }

                // Atomic write — the checks above ran against a snapshot that
                // can go stale the instant a driver's acceptOrder commits
                // first; this WHERE-guarded update (not the checks above) is
                // what actually prevents a lost update. See
                // OrderRepository.cancelIfPending's own comment.
                LocalDateTime now = LocalDateTime.now();
                int updated = orderRepository.cancelIfPending(orderId, now);
                if (updated == 0) {
                        throw new BusinessException(
                                        "A driver has already accepted this order, so it "
                                                        + "can no longer be cancelled. Please contact "
                                                        + "support if there is a problem.");
                }

                // FIX: re-querying by id here used to return the SAME
                // stale, already-managed entity from this transaction's
                // Hibernate session (loaded above) instead of a fresh row
                // — a bulk @Modifying UPDATE like cancelIfPending writes
                // straight to the DB without updating that in-memory
                // instance, so the client-facing response showed "PENDING"
                // instead of "CANCELLED" even though the DB was correct.
                // Setting the field the atomic query just persisted avoids
                // both the staleness and an extra query (same fix as
                // disputeOrder's identical pattern above).
                order.setStatus(Order.OrderStatus.CANCELLED);
                order.setUpdatedAt(now);
                Order saved = order;

                releaseReservations(saved);
                afterCommit(() -> dispatchService.stop(orderId));
                tellRecipientAboutCancellation(saved);

                broadcast(
                                "/topic/order/" + saved.getId(),
                                buildStatusUpdate(saved));

                // Let the merchant know, if this order had one
                if (saved.getMerchant() != null) {
                        broadcast(
                                        "/topic/merchant/" + saved.getMerchant().getId(),
                                        buildStatusUpdate(saved));
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        saved.getMerchant().getId(),
                                        "Order cancelled",
                                        "Order " + saved.getTrackingCode()
                                                        + " was cancelled by the customer.",
                                        Map.of("type", "order_cancelled",
                                                        "orderId", String.valueOf(saved.getId()),
                                                        "trackingCode", saved.getTrackingCode())));
                }

                log.info("🚫 Order {} cancelled by customer", orderId);

                return saved;
        }

        // ─────────────────────────────────────────────────
        // QUOTE DELIVERY FEE (coordinates only, no merchant)
        // Used by the customer app's Direct Delivery form to
        // display the real distance-based fee before the order
        // is placed. Purely a read — nothing is persisted, and
        // createDirectDeliveryOrder() recomputes independently.
        // ─────────────────────────────────────────────────
        public BigDecimal quoteDeliveryFee(
                        Double pickupLat, Double pickupLng,
                        Double deliveryLat, Double deliveryLng) {

                validateCoordinates(pickupLat, pickupLng);
                validateCoordinates(deliveryLat, deliveryLng);
                refuseTooFar(pickupLat, pickupLng, deliveryLat, deliveryLng);

                return pricingService.calculateDeliveryFee(
                                pickupLat, pickupLng, deliveryLat, deliveryLng);
        }

        // ─────────────────────────────────────────────────
        // QUOTE RIDE FARES
        // One fare per vehicle, from the same calculation that prices
        // the ride on creation, so the customer confirms the real fare.
        // ─────────────────────────────────────────────────
        public Map<RideVehicle, BigDecimal> quoteRideFares(
                        Double pickupLat, Double pickupLng,
                        Double deliveryLat, Double deliveryLng) {

                validateCoordinates(pickupLat, pickupLng);
                validateCoordinates(deliveryLat, deliveryLng);

                Map<RideVehicle, BigDecimal> fares = new EnumMap<>(RideVehicle.class);
                for (RideVehicle vehicle : RideVehicle.values()) {
                        fares.put(vehicle, pricingService.calculateRideFee(
                                        vehicle, pickupLat, pickupLng, deliveryLat, deliveryLng));
                }
                return fares;
        }

        // ─────────────────────────────────────────────────
        // CREATE DIRECT DELIVERY ORDER (customer sends a parcel)
        // FIX (blocker): this method did not exist, so the
        // customer "Direct Delivery" feature always failed with
        // "merchantId is required for LOGISTICS orders".
        //
        // This is a customer sending a package from point A to
        // point B — no merchant, no catalog, no cart. It's the
        // customer-initiated sibling of an O2O order, and follows
        // the same pricing rule:
        // • itemValue = customer's own declared figure (it's
        // their package; only they know what it's worth, and
        // it only matters for the driver's cash collection)
        // • deliveryFee = ALWAYS server-computed from real
        // distance via PricingService — never client-supplied
        // ─────────────────────────────────────────────────
        @Transactional
        public Order createDirectDeliveryOrder(
                        Long customerId,
                        BigDecimal itemValue,
                        Double pickupLat,
                        Double pickupLng,
                        String pickupAddress,
                        Double deliveryLat,
                        Double deliveryLng,
                        String deliveryAddress,
                        String recipientPhone,
                        String customerNotes,
                        boolean phoneShared) {

                User customer = getUser(customerId);
                recipientPhone = PhoneNumbers.normalize(recipientPhone);
                requirePlace(pickupLat, pickupLng, "pickup point");
                requirePlace(deliveryLat, deliveryLng, "delivery address");

                if (itemValue == null) {
                        itemValue = BigDecimal.ZERO;
                }
                // Must run BEFORE setScale below — see
                // PricingService.rejectIfScaleIsDangerous's comment. A
                // client-supplied BigDecimal with an extreme scale (e.g.
                // "1e10000000") makes setScale itself take several
                // seconds, so checking after it would be too late —
                // the thread is already stuck.
                pricingService.rejectIfScaleIsDangerous(itemValue);
                itemValue = itemValue.setScale(2, RoundingMode.HALF_UP);

                // See PricingService.validateDirectDeliveryItemValue's comment —
                // bounds itemValue well under the total_price/grand_total
                // columns' NUMERIC(10,2) real max, so neither can overflow
                // on save.
                pricingService.validateDirectDeliveryItemValue(itemValue);

                BigDecimal actualDeliveryFee = pricingService.calculateDeliveryFee(
                                pickupLat, pickupLng, deliveryLat, deliveryLng);

                BigDecimal driverCommission = calculateDriverCommission(actualDeliveryFee);

                BigDecimal grandTotal = itemValue
                                .add(actualDeliveryFee)
                                .setScale(2, RoundingMode.HALF_UP);

                refuseTooFar(pickupLat, pickupLng, deliveryLat, deliveryLng);

                Order order = Order.builder()
                                .trackingCode(generateTrackingCode())
                                .merchant(null)
                                .customer(customer)
                                .orderType(Order.OrderType.LOGISTICS)
                                .status(Order.OrderStatus.PENDING)
                                .totalPrice(itemValue)
                                .deliveryFee(actualDeliveryFee)
                                .commissionAmount(driverCommission)
                                .grandTotal(grandTotal)
                                // No merchant involved, so the driver owes
                                // nothing to a merchant and there is no
                                // merchant commission to record.
                                .driverPaysMerchant(BigDecimal.ZERO)
                                .merchantCommission(BigDecimal.ZERO)
                                .pickupLat(pickupLat)
                                .pickupLng(pickupLng)
                                .pickupAddress(pickupAddress)
                                .deliveryLat(deliveryLat)
                                .deliveryLng(deliveryLng)
                                .deliveryAddress(deliveryAddress)
                                // The RECIPIENT's phone — the person receiving the
                                // parcel, not the sender. Stored in the same field
                                // O2O uses so the existing notification logic works
                                // unchanged: if this phone belongs to a registered
                                // user they get a FREE push, otherwise a paid SMS
                                // with the tracking link. See CommunicationService
                                // .sendO2OTrackingLink().
                                .offlineCustomerPhone(recipientPhone)
                                .customerNotes(customerNotes)
                                .phoneShared(phoneShared)
                                .exchangeRate(pricingService.lbpRate())
                                .build();

                limitOrders(customer, recipientPhone);
                Order saved = orderRepository.save(order);

                // Tell the recipient their parcel is coming (push if
                // they're a user, SMS if not — handled downstream).
                afterCommit(() -> communicationService.sendO2OTrackingLink(saved));

                notifyNearestDrivers(
                                saved, pickupLat, pickupLng,
                                Order.OrderType.LOGISTICS);

                log.info("📦 DIRECT DELIVERY order {} | Fee: ${}",
                                saved.getId(), actualDeliveryFee);

                return saved;
        }

        // FIX (product decision): O2O is a merchant-entered phone
        // order for something that may not map cleanly to catalog
        // items (a custom order, a mix of things, a verbal price).
        // totalPrice is now MANUAL — trusted merchant input, since
        // only the merchant sets their own order's sale price (the
        // original C2 exploit was about a CUSTOMER faking a price
        // on ANY merchant's order, which this is not).
        //
        // deliveryFee stays 100% server-computed via PricingService,
        // exactly as before — that part never changes, regardless
        // of order type.
        // ─────────────────────────────────────────────────
        @Transactional
        public Order createO2OOrder(Long merchantId,
                        String offlinePhone,
                        String offlineLandmark,
                        BigDecimal totalPrice,
                        Double pickupLat,
                        Double pickupLng,
                        String pickupAddress,
                        Double deliveryLat,
                        Double deliveryLng) {

                User merchant = getUser(merchantId);
                offlinePhone = PhoneNumbers.normalize(offlinePhone);

                // FIX: this used to feed the raw client-supplied
                // pickupLat/pickupLng straight into the fee calculation
                // and the persisted order — unlike createOrder/
                // quoteLogisticsOrder, which both resolve pickup from the
                // merchant's own registered store location first. Without
                // this, a merchant could submit a pickup point close to
                // the delivery address to understate the computed
                // distance, shrinking both the delivery fee and the
                // driver's 20% commission on it while the driver still
                // has to travel the real distance to the real store.
                Double effectivePickupLat = merchant.getStoreLatitude() != null
                                ? merchant.getStoreLatitude() : pickupLat;
                Double effectivePickupLng = merchant.getStoreLongitude() != null
                                ? merchant.getStoreLongitude() : pickupLng;
                String effectivePickupAddress = merchant.getStoreAddress() != null
                                ? merchant.getStoreAddress() : pickupAddress;
                // The recipient may still share the delivery place later, but
                // without a pickup no driver would ever be asked.
                if (effectivePickupLat == null || effectivePickupLng == null) {
                        throw new BusinessException(
                                        "Please set your store's location on the map first");
                }

                if (totalPrice == null
                                || totalPrice.compareTo(BigDecimal.ZERO) <= 0) {
                        throw new BusinessException(
                                        "Order price must be greater than 0");
                }
                // Must run BEFORE setScale below — see
                // PricingService.rejectIfScaleIsDangerous's comment. The
                // compareTo(ZERO) check above is safe regardless
                // of scale (comparing to zero is a pure signum check), but it
                // does NOT catch a huge-but-positive value — that's this
                // guard's job, before the expensive setScale call.
                pricingService.rejectIfScaleIsDangerous(totalPrice);
                totalPrice = totalPrice.setScale(2, RoundingMode.HALF_UP);

                // M3 fix — still manual (see the comment above this
                // method), but bounded: hard-rejects an obvious typo
                // or commission-dodge attempt, soft-flags anything
                // merely low for admin review via
                // GET /api/admin/orders/price-flagged.
                String priceFlagReason = pricingService.validateO2OPrice(totalPrice);
                if (priceFlagReason != null) {
                        log.warn("O2O price flagged for review — order by merchant {}: {}",
                                        merchantId, priceFlagReason);
                }

                BigDecimal actualDeliveryFee = pricingService.calculateDeliveryFee(
                                effectivePickupLat, effectivePickupLng, deliveryLat, deliveryLng);

                BigDecimal driverCommission = calculateDriverCommission(actualDeliveryFee);

                BigDecimal grandTotal = totalPrice
                                .add(actualDeliveryFee)
                                .setScale(2, RoundingMode.HALF_UP);

                BigDecimal merchantCommission =
                                pricingService.calculateMerchantCommission(totalPrice);

                String trackingCode = generateTrackingCode();

                refuseTooFar(effectivePickupLat, effectivePickupLng, deliveryLat, deliveryLng);

                Order order = Order.builder()
                                .trackingCode(trackingCode)
                                .merchant(merchant)
                                .offlineCustomerPhone(offlinePhone)
                                .offlineCustomerLandmark(offlineLandmark)
                                .orderType(Order.OrderType.LOGISTICS)
                                .status(Order.OrderStatus.PENDING)
                                .totalPrice(totalPrice)
                                .deliveryFee(actualDeliveryFee)
                                .commissionAmount(driverCommission)
                                .grandTotal(grandTotal)
                                .driverPaysMerchant(totalPrice)
                                .merchantCommission(merchantCommission)
                                .pickupLat(effectivePickupLat)
                                .pickupLng(effectivePickupLng)
                                .pickupAddress(effectivePickupAddress)
                                .deliveryLat(deliveryLat)
                                .deliveryLng(deliveryLng)
                                .deliveryAddress(offlineLandmark)
                                .isPriceFlagged(priceFlagReason != null)
                                .priceFlagReason(priceFlagReason)
                                .exchangeRate(pricingService.lbpRate())
                                .build();

                messageLimits.checkSender(merchant);
                Order saved = orderRepository.save(order);

                // No stock decrement here anymore — O2O is a manual
                // price entry, not tied to specific catalog item
                // quantities, so there's nothing to decrement.

                notifyNearestDrivers(
                                saved, effectivePickupLat, effectivePickupLng,
                                Order.OrderType.LOGISTICS);

                afterCommit(() -> communicationService.sendO2OTrackingLink(saved));

                return saved;
        }

        // ─────────────────────────────────────────────────
        // REMOVE A CANCELLED ORDER FROM MY LIST
        // Only hides it for the person asking: the order stays for the
        // other side, the admin and the accounts.
        // ─────────────────────────────────────────────────
        @Transactional
        public void hideCancelledOrder(Long orderId, Long userId) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));
                boolean isCustomer = order.getCustomer() != null
                                && order.getCustomer().getId().equals(userId);
                boolean isMerchant = order.getMerchant() != null
                                && order.getMerchant().getId().equals(userId);
                if (!isCustomer && !isMerchant) {
                        throw new ForbiddenException("This is not your order");
                }
                int updated = isCustomer
                                ? orderRepository.hideForCustomer(orderId, userId)
                                : orderRepository.hideForMerchant(orderId, userId);
                if (updated == 0) {
                        throw new BusinessException(
                                        "Only cancelled orders can be removed from your list.");
                }
        }

        // ─────────────────────────────────────────────────
        // GET CUSTOMER ORDERS
        // ─────────────────────────────────────────────────
        public List<Order> getCustomerOrders(Long customerId, long before, int limit) {
                return pricingService.attachItems(orderRepository
                                .findOfCustomer(customerId, before, Paging.of(limit)));
        }

        // ─────────────────────────────────────────────────
        // DRIVER ACCEPTS ORDER
        // The ONLY path that moves an order out of PENDING.
        // Atomic update prevents double-accept race condition.
        // ─────────────────────────────────────────────────
        @Transactional
        public Order acceptOrder(Long driverId, Long orderId) {

                // Locked until commit: two taps by the same driver on two
                // offers run one after the other, so the second one sees the
                // first job below.
                User driver = userRepository.findByIdForUpdate(driverId)
                                .orElseThrow(() -> new NotFoundException("User not found"));

                if (Boolean.TRUE.equals(driver.getIsBlocked())) {
                        throw new BusinessException(
                                        driver.blockedText());
                }

                // FIX: only goOnline re-checked verificationStatus — once a
                // driver was online, acceptOrder never re-checked it, so a
                // driver whose verification an admin later REJECTED (fraud,
                // fake documents) could keep accepting orders indefinitely
                // since nothing forces an already-online driver offline when
                // that happens. Same gate goOnline already applies.
                if (driver.getVerificationStatus() != User.DriverVerificationStatus.APPROVED) {
                        throw new BusinessException(
                                        "Your account is pending verification. " +
                                                        "Please complete your profile and wait " +
                                                        "for admin approval.");
                }

                if (orderRepository.driverHasActiveOrder(driverId)) {
                        throw new BusinessException(
                                        "Finish your current order before taking a new one.");
                }

                orderRepository.findRideVehicleById(orderId)
                                .filter(vehicle -> !vehicle.isServedBy(driver.getVehicleType()))
                                .ifPresent(vehicle -> {
                                        throw new BusinessException(
                                                        "This ride was requested for a "
                                                                        + vehicle.name().toLowerCase()
                                                                        + ", which does not match your vehicle.");
                                });

                int updated = orderRepository.assignDriver(
                                orderId, driverId, LocalDateTime.now());

                if (updated == 0) {
                        throw new BusinessException(
                                        "Order is no longer available — " +
                                                        "another driver already accepted it.");
                }

                Order saved = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));

                // The driver before left after the store had started: this one
                // can collect it, the store need not start again.
                if (saved.getStoreStartedAt() != null) {
                        saved.setStatus(Order.OrderStatus.PREPARING);
                }

                afterCommit(() -> dispatchService.taken(orderId, driverId));

                if (saved.getMerchant() != null) {
                        broadcast(
                                        "/topic/merchant/" +
                                                        saved.getMerchant().getId(),
                                        buildStatusUpdate(saved));
                }

                broadcast(
                                "/topic/order/" + orderId,
                                buildStatusUpdate(saved));

                if (saved.getCustomer() != null) {
                        // NEW (Phase 4) — push, additive alongside the
                        // WebSocket broadcast above. Never blocks the
                        // order flow if it fails — see PushNotificationService.
                        // Only a ride comes to the customer first.
                        boolean ride = saved.getOrderType() == Order.OrderType.MOBILITY;
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        saved.getCustomer().getId(),
                                        ride ? "Driver on the way! 🚗" : "Driver found",
                                        driver.getFullName() + (ride
                                                        ? " is heading to you now."
                                                        : " is going to collect your order."),
                                        Map.of("type", "order_status",
                                                        "orderId", String.valueOf(orderId),
                                                        "trackingCode", saved.getTrackingCode())));
                }

                if (saved.getOfflineCustomerPhone() != null) {
                        afterCommit(() -> communicationService.sendDriverAssignedNotification(saved));
                }

                return saved;
        }

        // ─────────────────────────────────────────────────
        // UPDATE ORDER STATUS
        // FIX (M2): every transition is now checked against
        // ALLOWED_TRANSITIONS before anything is persisted.
        // A request to jump straight to DELIVERED (or any
        // other non-adjacent state) is rejected with a clear
        // 422 BusinessException instead of silently succeeding.
        // ─────────────────────────────────────────────────
        @Transactional
        public Order updateStatus(Long orderId,
                        Order.OrderStatus newStatus,
                        Long requesterId,
                        String cancelReason) {

                Order order = orderRepository
                                .findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));

                boolean isMerchant = order.getMerchant() != null &&
                                order.getMerchant().getId().equals(requesterId);
                boolean isDriver = order.getDriver() != null &&
                                order.getDriver().getId().equals(requesterId);

                if (!isMerchant && !isDriver) {
                        throw new ForbiddenException(
                                        "Not authorized to update this order");
                }

                // ─── State machine check (the M2 fix) ─────────
                Set<Order.OrderStatus> allowedNext = ALLOWED_TRANSITIONS.getOrDefault(
                                order.getStatus(),
                                EnumSet.noneOf(Order.OrderStatus.class));

                if (!allowedNext.contains(newStatus)) {
                        throw new BusinessException(
                                        "Cannot change order status from "
                                                        + order.getStatus() + " to " + newStatus
                                                        + ". Allowed next status"
                                                        + (allowedNext.size() == 1 ? " is " : "es are ")
                                                        + (allowedNext.isEmpty()
                                                                        ? "none — this order is in a final state"
                                                                        : allowedNext));
                }

                requireOwnStep(order, newStatus, isMerchant);
                if (newStatus == Order.OrderStatus.CANCELLED && !isMerchant) {
                        return leaveOrder(order, requesterId);
                }

                // Atomic write — the check above ran against a snapshot that a
                // concurrent accept, cancel or dispute may have outdated.
                LocalDateTime now = LocalDateTime.now();
                int updated = orderRepository.transitionStatus(
                                orderId, order.getStatus(), newStatus, now);
                if (updated == 0) {
                        throw new BusinessException(
                                        "This order was just updated by someone else. "
                                                        + "Refresh and try again.");
                }

                switch (newStatus) {
                        case PREPARING ->
                                order.setStoreStartedAt(now);
                        case PICKED_UP ->
                                order.setPickedUpAt(now);
                        case DELIVERED ->
                                order.setDeliveredAt(now);
                        default -> {
                        }
                }

                if (newStatus == Order.OrderStatus.CANCELLED
                                && cancelReason != null && !cancelReason.isBlank()) {
                        order.setCancelReason(cancelReason.trim());
                }
                order.setStatus(newStatus);
                Order saved = orderRepository.save(order);

                if (newStatus == Order.OrderStatus.DELIVERED
                                || newStatus == Order.OrderStatus.CANCELLED) {
                        releaseDriver(saved);
                }
                if (newStatus == Order.OrderStatus.PICKED_UP && saved.getDriver() != null) {
                        Long driverId = saved.getDriver().getId();
                        afterCommit(() -> locationService.startLive(driverId, orderId));
                }
                if (isMerchant && saved.getDriver() != null
                                && newStatus != Order.OrderStatus.CANCELLED) {
                        tellDriverAboutStore(saved);
                }
                if (newStatus == Order.OrderStatus.DELIVERED) {
                        ledgerService.recordDriverCommission(saved);
                } else if (newStatus == Order.OrderStatus.CANCELLED) {
                        afterCommit(() -> dispatchService.stop(orderId));
                        // A merchant/driver-initiated cancellation through this
                        // endpoint decremented stock at creation the same as a
                        // customer-initiated one (cancelOrderByCustomer) — give
                        // it back the same way.
                        releaseReservations(saved);
                        tellOthersAboutCancellation(saved);
                }

                broadcast(
                                "/topic/order/" + orderId,
                                buildStatusUpdate(saved));

                // NEW (Phase 4) — push, additive alongside the
                // WebSocket broadcast above and never blocking on
                // failure. Only for statuses a customer actually
                // cares about seeing as a notification.
                if (saved.getCustomer() != null) {
                        String pushTitle = switch (newStatus) {
                                case ACCEPTED -> "Order Accepted ✅";
                                case PICKED_UP -> "Order Picked Up 📦";
                                case DELIVERED -> "Order Delivered! 🎉";
                                default -> null;
                        };
                        if (pushTitle != null) {
                                afterCommit(() -> pushNotificationService.sendToUser(
                                                saved.getCustomer().getId(),
                                                pushTitle,
                                                "Order " + saved.getTrackingCode()
                                                                + (newStatus == Order.OrderStatus.PICKED_UP
                                                                                ? " is on the way. Tap to follow your driver on the map."
                                                                                : " — tap to view details."),
                                                Map.of("type", "order_status",
                                                                "orderId", String.valueOf(orderId),
                                                                "trackingCode", saved.getTrackingCode())));
                        }
                }

                if (saved.getMerchant() != null) {
                        broadcast(
                                        "/topic/merchant/" +
                                                        saved.getMerchant().getId(),
                                        buildStatusUpdate(saved));
                }

                return saved;
        }

        // ─────────────────────────────────────────────────
        // A DRIVER LEAVES THE ORDER
        // The customer still wants it, so the search starts again.
        // ─────────────────────────────────────────────────
        private Order leaveOrder(Order order, Long driverId) {
                LocalDateTime now = LocalDateTime.now();
                if (orderRepository.releaseToSearch(order.getId(), driverId, now) == 0) {
                        throw new BusinessException(
                                        "This order was just updated by someone else. "
                                                        + "Refresh and try again.");
                }
                releaseDriver(order);
                order.setDriver(null);
                order.setStatus(Order.OrderStatus.PENDING);
                order.setAcceptedAt(null);
                order.setUpdatedAt(now);

                if (order.getPickupLat() != null && order.getPickupLng() != null) {
                        DispatchService.Offer offer = buildOffer(order, order.getPickupLat(),
                                        order.getPickupLng(), order.getOrderType());
                        afterCommit(() -> dispatchService.searchAgain(offer, driverId));
                }
                tellCustomerAndStore(order, "Looking for a new driver",
                                "The driver of order " + order.getTrackingCode()
                                                + " cannot come. We are looking for another driver.");
                log.info("🔁 Order {}: driver {} left, searching again",
                                order.getId(), driverId);
                return order;
        }

        // ─────────────────────────────────────────────────
        // NOBODY TOOK THE ORDER
        // Waiting since before the given time. Called by UntakenOrders.
        // ─────────────────────────────────────────────────
        @Transactional
        public void closeUntaken(Long orderId, LocalDateTime before) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));
                LocalDateTime waitingSince = order.getUpdatedAt();
                LocalDateTime now = LocalDateTime.now();
                String reason = "No driver was available.";
                if (orderRepository.closeIfUntaken(orderId, reason, before, now) == 0) {
                        return;
                }
                order.setStatus(Order.OrderStatus.CANCELLED);
                order.setCancelReason(reason);
                order.setUpdatedAt(now);

                releaseReservations(order);
                afterCommit(() -> dispatchService.stop(orderId));
                log.info("⌛ Order {}: closed, no driver took it", orderId);

                // Forgotten for days: a message now would only confuse.
                if (waitingSince.isBefore(now.minusDays(1))) {
                        return;
                }
                tellCustomerAndStore(order, "Order cancelled",
                                "No driver took order " + order.getTrackingCode()
                                                + ", so it was cancelled. You can order again.");
                tellRecipientAboutCancellation(order);
        }

        /** Tells both sides once that no driver comes for a prepared order. */
        @Transactional
        public Optional<String> warnNoDriver(Long orderId, LocalDateTime before) {
                if (orderRepository.noteNoDriverAlert(orderId, before, LocalDateTime.now()) == 0) {
                        return Optional.empty();
                }
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));
                tellCustomerAndStore(order, "Still looking for a driver",
                                "No driver has taken order " + order.getTrackingCode()
                                                + " yet. We keep looking, and our support team knows about it.");
                log.warn("⌛ Order {}: prepared, but no driver", orderId);
                return Optional.of(order.getTrackingCode());
        }

        // On the open screen, and by push for everybody else.
        private void tellCustomerAndStore(Order order, String title, String text) {
                Map<String, Object> update = buildStatusUpdate(order);
                broadcast("/topic/order/" + order.getId(), update);
                if (order.getCustomer() != null) {
                        Long customerId = order.getCustomer().getId();
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        customerId, title, text, pushData("order_status", order)));
                }
                if (order.getMerchant() != null) {
                        Long merchantId = order.getMerchant().getId();
                        broadcast("/topic/merchant/" + merchantId, update);
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        merchantId, title, text, pushData("store_order", order)));
                }
        }

        private static Map<String, String> pushData(String type, Order order) {
                return Map.of("type", type,
                                "orderId", String.valueOf(order.getId()),
                                "trackingCode", order.getTrackingCode());
        }

        private void tellRecipientAboutCancellation(Order order) {
                if (order.getOfflineCustomerPhone() != null) {
                        afterCommit(() -> communicationService.sendOrderCancelledNotification(order));
                }
        }

        // ─────────────────────────────────────────────────
        // LIVE MAP
        // Where the driver is now, for a customer who just opened the map;
        // after that the updates come over the WebSocket. Only while the
        // driver carries the order: before and after, where they are is
        // nobody's business.
        // ─────────────────────────────────────────────────
        public Optional<LocationService.Position> getDriverPosition(
                        Long orderId, Long customerId) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));
                if (order.getCustomer() == null
                                || !order.getCustomer().getId().equals(customerId)) {
                        throw new ForbiddenException("Access denied");
                }
                if (order.getStatus() != Order.OrderStatus.PICKED_UP
                                || order.getDriver() == null) {
                        return Optional.empty();
                }
                return locationService.lastPosition(order.getDriver().getId());
        }

        // ─────────────────────────────────────────────────
        // DISPUTE ORDER
        // FIX (M2, minor extension): an order that's already
        // CANCELLED or already DISPUTED can't be disputed
        // again. DELIVERED orders CAN still be disputed
        // (e.g. customer complains after the fact) — that's
        // intentional, not a gap, but only for a few days.
        // ─────────────────────────────────────────────────
        private static final int DISPUTE_DAYS = 3;

        @Transactional
        public Order disputeOrder(Long orderId,
                        String reason,
                        Long requesterId) {

                // FIX: this entity is returned raw by the controller (not a
                // curated field map), so driver must be eagerly fetched —
                // a disputed order realistically already has one assigned,
                // and a plain findById's lazy proxy throws
                // LazyInitializationException when Jackson serializes the
                // response (confirmed live; spring.jpa.open-in-view is
                // false).
                Order order = orderRepository
                                .findByIdWithDriver(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));

                boolean isParty = (order.getMerchant() != null &&
                                order.getMerchant().getId().equals(requesterId))
                                || (order.getDriver() != null &&
                                                order.getDriver().getId().equals(requesterId))
                                || (order.getCustomer() != null &&
                                                order.getCustomer().getId().equals(requesterId));

                if (!isParty) {
                        throw new ForbiddenException(
                                        "Not authorized to dispute this order");
                }

                if (order.getStatus() == Order.OrderStatus.CANCELLED
                                || order.getStatus() == Order.OrderStatus.DISPUTED) {
                        throw new BusinessException(
                                        "This order is " + order.getStatus()
                                                        + " and cannot be disputed");
                }
                if (order.getDriver() == null) {
                        throw new BusinessException(
                                        "No driver has taken this order yet. You can cancel it instead.");
                }
                if (order.getDeliveredAt() != null && order.getDeliveredAt()
                                .isBefore(LocalDateTime.now().minusDays(DISPUTE_DAYS))) {
                        throw new BusinessException(
                                        "A problem can be reported until " + DISPUTE_DAYS
                                                        + " days after the delivery. Please contact support.");
                }

                // Atomic write — same race this guards against as
                // cancelIfPending (a concurrent accept/cancel/status-update
                // could otherwise be silently overwritten by a stale save()).
                LocalDateTime now = LocalDateTime.now();
                int updated = orderRepository.disputeIfNotTerminal(
                                orderId, reason, now);
                if (updated == 0) {
                        throw new BusinessException(
                                        "This order was just cancelled or disputed "
                                                        + "by someone else and cannot be disputed again.");
                }

                // FIX: re-querying by id here used to return a STALE
                // entity -- order was already loaded into this
                // transaction's Hibernate session above, and a bulk
                // @Modifying UPDATE (disputeIfNotTerminal) writes straight
                // to the DB without touching that already-managed instance,
                // so Hibernate's identity map handed back the pre-update
                // object instead of issuing a fresh SELECT (confirmed live:
                // the HTTP response showed the order's old status and
                // disputeReason even though the DB row was correctly
                // DISPUTED). Setting the exact fields the atomic query just
                // persisted avoids both the staleness and an extra query.
                order.setStatus(Order.OrderStatus.DISPUTED);
                order.setDisputeReason(reason);
                order.setUpdatedAt(now);
                Order saved = order;
                releaseDriver(saved);

                // FIX: this used to only reach the merchant (if any) and the
                // admin dispute queue — for a MOBILITY order (no merchant at
                // all) that meant a dispute produced zero realtime signal to
                // either the customer or the driver, unlike every other
                // status-mutating method in this class.
                broadcast(
                                "/topic/order/" + orderId,
                                buildStatusUpdate(saved));

                if (saved.getMerchant() != null) {
                        broadcast(
                                        "/topic/merchant/" +
                                                        saved.getMerchant().getId(),
                                        buildStatusUpdate(saved));
                }

                if (saved.getCustomer() != null) {
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        saved.getCustomer().getId(),
                                        "Order Disputed",
                                        "Order " + saved.getTrackingCode()
                                                        + " has been disputed and is under review.",
                                        Map.of("type", "order_status",
                                                        "orderId", String.valueOf(orderId),
                                                        "trackingCode", saved.getTrackingCode())));
                }

                if (saved.getDriver() != null) {
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        saved.getDriver().getId(),
                                        "Order Disputed",
                                        "Order " + saved.getTrackingCode()
                                                        + " has been disputed and is under review.",
                                        Map.of("type", "order_status",
                                                        "orderId", String.valueOf(orderId),
                                                        "trackingCode", saved.getTrackingCode())));
                }

                broadcast(
                                "/topic/admin/disputes",
                                buildStatusUpdate(saved));

                return saved;
        }

        // ─────────────────────────────────────────────────
        // ADMIN RESOLVES A DISPUTE
        // FIX: AdminService.resolveDispute used to set the status
        // directly from an unconstrained enum value with no
        // state-machine check, no driver-commission recording, and no
        // broadcast at all — an admin resolving a dispute to DELIVERED
        // silently never paid the driver's commission, and nobody's
        // app was ever told the dispute was resolved.
        //
        // Only two outcomes make real business sense for a disputed
        // order: the delivery is confirmed to have actually happened
        // (DELIVERED — records driver commission, same as the normal
        // delivery path) or the order is voided (CANCELLED — restores
        // any stock it decremented, same as a customer cancellation).
        // Any other target status would bypass the state machine for
        // no real business reason, so it's rejected outright.
        // ─────────────────────────────────────────────────
        @Transactional
        public Order resolveDispute(Long orderId, Order.OrderStatus resolution) {

                if (resolution != Order.OrderStatus.DELIVERED
                                && resolution != Order.OrderStatus.CANCELLED) {
                        throw new BusinessException(
                                        "A dispute can only be resolved to DELIVERED or "
                                                        + "CANCELLED, not " + resolution);
                }

                int updated = orderRepository.resolveIfDisputed(
                                orderId, resolution, LocalDateTime.now());
                if (updated == 0) {
                        throw new BusinessException("Order is not in disputed state");
                }

                Order saved = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));

                if (resolution == Order.OrderStatus.DELIVERED) {
                        // An order disputed after delivery keeps its real
                        // delivery time.
                        if (saved.getDeliveredAt() == null) {
                                saved.setDeliveredAt(LocalDateTime.now());
                        }
                        saved = orderRepository.save(saved);
                        ledgerService.recordDriverCommission(saved);
                } else {
                        ledgerService.refundCommissions(saved);
                        releaseReservations(saved);
                }

                broadcast(
                                "/topic/order/" + orderId,
                                buildStatusUpdate(saved));

                if (saved.getMerchant() != null) {
                        broadcast(
                                        "/topic/merchant/" +
                                                        saved.getMerchant().getId(),
                                        buildStatusUpdate(saved));
                }

                String pushBody = "Order " + saved.getTrackingCode()
                                + " — the dispute has been resolved as " + resolution + ".";
                Map<String, String> pushData = Map.of("type", "order_status",
                                "orderId", String.valueOf(orderId),
                                "trackingCode", saved.getTrackingCode());
                List<Long> told = new java.util.ArrayList<>();
                if (saved.getCustomer() != null) {
                        told.add(saved.getCustomer().getId());
                }
                if (saved.getDriver() != null) {
                        told.add(saved.getDriver().getId());
                }
                afterCommit(() -> told.forEach(userId -> pushNotificationService.sendToUser(
                                userId, "Dispute Resolved", pushBody, pushData)));

                log.info("⚖️ Dispute resolved for order {} -> {}",
                                orderId, resolution);

                return saved;
        }

        // ─────────────────────────────────────────────────
        // TRACK ORDER (public — O2O SMS link)
        // ─────────────────────────────────────────────────
        public Order trackOrder(String trackingCode) {
                return orderRepository
                                .findByTrackingCode(trackingCode)
                                .orElseThrow(() -> new NotFoundException(
                                                "Order not found. Check your tracking code."));
        }

        // ─────────────────────────────────────────────────
        // Shared by confirmRecipientLocation and updateTrackingLocation:
        // flag (don't reject) when the reported location is beyond the
        // configured delivery-distance cap. The order may already exist
        // and even be accepted by a driver, so throwing here would roll
        // back this whole @Transactional method — including the flag.
        // Instead: leave the existing delivery location and money alone,
        // mark the order for admin review, and still save/broadcast/return
        // normally. Returns the saved, already-broadcast order when
        // flagged (the caller should return it immediately); empty when
        // the location is within range (the caller should proceed).
        // ─────────────────────────────────────────────────
        private Optional<Order> flagIfExceedsDistance(
                        Order order, double lat, double lng, String logContext) {

                if (!pricingService.exceedsMaxDeliveryDistance(
                                order.getPickupLat(), order.getPickupLng(), lat, lng)) {
                        return Optional.empty();
                }

                order.setIsDistanceFlagged(true);
                order.setDistanceFlagReason(
                                "Reported location is beyond the maximum delivery distance from pickup");

                Order saved = orderRepository.save(order);

                broadcast(
                                "/topic/order/" + saved.getId(),
                                buildStatusUpdate(saved));

                log.warn("⚠️ {} exceeds max delivery distance — flagged for review",
                                logContext);

                return Optional.of(saved);
        }

        // A ride's fare is fixed when the customer confirms it, and its
        // destination is where the passenger is going, not where they are.
        private void rejectIfRide(Order order) {
                if (order.getOrderType() == Order.OrderType.MOBILITY) {
                        throw new BusinessException(
                                        "The destination of a ride cannot be changed here");
                }
        }

        // Clears any PREVIOUS flag from an earlier out-of-range attempt —
        // the recipient/customer is allowed to retry (e.g. their GPS was
        // briefly inaccurate), and once a good location comes in this
        // update is no longer something admin needs to review.
        private void clearDistanceFlag(Order order) {
                order.setIsDistanceFlagged(false);
                order.setDistanceFlagReason(null);
        }

        // Once the driver has the goods, a new place would change the trip and
        // the price the driver agreed to.
        private void rejectIfOnTheWay(Order order) {
                switch (order.getStatus()) {
                        case PENDING, ACCEPTED, PREPARING, READY_FOR_PICKUP -> {
                        }
                        default -> throw new BusinessException(
                                        "The delivery place can no longer be changed");
                }
        }

        // ─────────────────────────────────────────────────
        // CONFIRM RECIPIENT LOCATION
        // ─────────────────────────────────────────────────
        @Transactional
        public Order confirmRecipientLocation(
                        Long orderId, String recipientPhone, Double lat, Double lng) {

                if (lat == null || lng == null) {
                        throw new BusinessException("Both lat and lng are required");
                }
                validateCoordinates(lat, lng);

                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));

                // SECURITY (added): the recipientPhone argument comes from
                // the CALLER'S OWN authenticated account (see
                // OrderController.confirmMyLocation, which passes
                // user.getPhone(), never a value from the request body).
                // Without this check any logged-in user could POST an
                // arbitrary orderId and move somebody else's delivery to
                // their own location — redirecting a stranger's parcel and
                // altering what that person is charged.
                if (!PhoneNumbers.same(order.getOfflineCustomerPhone(), recipientPhone)) {
                        throw new ForbiddenException(
                                        "This delivery is not addressed to you");
                }
                rejectIfRide(order);

                rejectIfOnTheWay(order);

                // Flag (don't reject) when the reported location is beyond the
                // configured delivery-distance cap — see flagIfExceedsDistance's
                // own doc for why this is a flag, not a rejection.
                Optional<Order> flagged = flagIfExceedsDistance(
                                order, lat, lng,
                                "Recipient-confirmed location for order " + orderId);
                if (flagged.isPresent()) {
                        return flagged.get();
                }

                // Clear any PREVIOUS flag from an earlier out-of-range
                // attempt — the recipient is allowed to retry (e.g. their
                // GPS was briefly inaccurate), and once a good location
                // comes in this update is no longer something admin needs
                // to review. Without this, OrderController's honest
                // flagged/success response would stay stuck on "flagged"
                // forever after a single bad attempt, even once the
                // recipient fixes it.
                clearDistanceFlag(order);

                order.setDeliveryLat(lat);
                order.setDeliveryLng(lng);

                // Recompute delivery fee and totals based on the confirmed recipient location
                BigDecimal newDeliveryFee = pricingService.calculateDeliveryFee(
                                order.getPickupLat(), order.getPickupLng(), lat, lng);

                BigDecimal newDriverCommission = calculateDriverCommission(newDeliveryFee);

                applyDeliveryFee(order, newDeliveryFee);
                order.setCommissionAmount(newDriverCommission);

                Order saved = orderRepository.save(order);

                broadcast(
                                "/topic/order/" + saved.getId(),
                                buildStatusUpdate(saved));

                log.info("📍 Recipient confirmed location for order {} — delivery fee recalculated to ${}",
                                orderId, newDeliveryFee);

                return saved;
        }

        // ─────────────────────────────────────────────────
        // UPDATE TRACKING LOCATION (public — O2O bridge link)
        // NEW — when an offline customer opens their tracking
        // link and shares their location, this recomputes the
        // real distance-based delivery fee instead of leaving
        // it at the flat fallback that PricingService uses when
        // no coordinates are available yet at order creation.
        //
        // Only allowed before pickup, see rejectIfOnTheWay.
        // ─────────────────────────────────────────────────
        @Transactional
        public Order updateTrackingLocation(
                        String trackingCode, Double lat, Double lng) {

                if (lat == null || lng == null) {
                        throw new BusinessException(
                                        "Both lat and lng are required");
                }
                validateCoordinates(lat, lng);

                Order order = orderRepository
                                .findByTrackingCode(trackingCode)
                                .orElseThrow(() -> new NotFoundException(
                                                "Order not found. Check your tracking code."));
                rejectIfRide(order);

                rejectIfOnTheWay(order);

                // Flag (don't reject) when the reported location is beyond the
                // configured delivery-distance cap — see flagIfExceedsDistance's
                // own doc for why this is a flag, not a rejection.
                Optional<Order> flagged = flagIfExceedsDistance(
                                order, lat, lng,
                                "Tracking location for " + trackingCode);
                if (flagged.isPresent()) {
                        return flagged.get();
                }

                // Clear any PREVIOUS flag from an earlier out-of-range
                // attempt — see confirmRecipientLocation's identical
                // comment above for why.
                clearDistanceFlag(order);

                order.setDeliveryLat(lat);
                order.setDeliveryLng(lng);

                // Recompute delivery fee, commission, and grand total
                // now that we have real coordinates on both ends
                BigDecimal newDeliveryFee = pricingService.calculateDeliveryFee(
                                order.getPickupLat(), order.getPickupLng(), lat, lng);

                BigDecimal newDriverCommission = calculateDriverCommission(newDeliveryFee);

                applyDeliveryFee(order, newDeliveryFee);
                order.setCommissionAmount(newDriverCommission);

                Order saved = orderRepository.save(order);

                // Let the merchant/driver know the price just updated
                broadcast(
                                "/topic/order/" + saved.getId(),
                                buildStatusUpdate(saved));

                log.info("📍 Location confirmed for order {} — delivery fee recalculated to ${}",
                                saved.getId(), newDeliveryFee);

                return saved;
        }

        public Order withItems(Order order) {
                return pricingService.attachItems(List.of(order)).get(0);
        }

        // The newest orders below the id "before". See Paging.
        public List<Order> getMerchantOrders(Long merchantId, long before, int limit) {
                return pricingService.attachItems(orderRepository
                                .findOfMerchant(merchantId, before, Paging.of(limit)));
        }

        // Counted here, because the apps hold only the newest orders.
        public OrderSummary getSummary(Long driverOrMerchantId) {
                long active = 0;
                long delivered = 0;
                BigDecimal fees = BigDecimal.ZERO;
                for (Object[] row : orderRepository.totalsByStatus(driverOrMerchantId)) {
                        long orders = ((Number) row[1]).longValue();
                        if (row[0] == Order.OrderStatus.DELIVERED) {
                                delivered = orders;
                                fees = new BigDecimal(row[2].toString());
                        } else if (row[0] != Order.OrderStatus.CANCELLED) {
                                active += orders;
                        }
                }
                return new OrderSummary(active, delivered, fees);
        }

        public List<Order> getDriverOrders(Long driverId, long before, int limit) {
                List<Order> orders = orderRepository
                                .findOfDriver(driverId, before, Paging.of(limit));
                return pricingService.attachItems(
                                orders.stream().map(this::forDriver).toList());
        }

        /**
         * What the driver of the order sees. While they carry it they can reach
         * the customer; afterwards who it was and where they live is nobody's
         * business any more. A copy, so nothing of it is ever saved.
         */
        public Order forDriver(Order order) {
                if (order.carried()) {
                        User customer = customerOf(order).orElse(null);
                        return order.toBuilder()
                                        .customerName(customer == null
                                                        ? null : firstName(customer.getFullName()))
                                        .customerPhone(order.getCustomer() != null
                                                        && Boolean.TRUE.equals(order.getPhoneShared())
                                                                        ? customer.getPhone() : null)
                                        .build();
                }
                boolean fromStore = order.hasStore();
                return order.toBuilder()
                                .offlineCustomerPhone(null)
                                .offlineCustomerLandmark(null)
                                .customerNotes(null)
                                .deliveryAddress(null).deliveryLat(null).deliveryLng(null)
                                .pickupAddress(fromStore ? order.getPickupAddress() : null)
                                .pickupLat(fromStore ? order.getPickupLat() : null)
                                .pickupLng(fromStore ? order.getPickupLng() : null)
                                .build();
        }

        /**
         * The customer of an order who has the app: the one who placed it, or
         * the one a store's phone order is for if that number has an account.
         */
        public Optional<User> customerOf(Order order) {
                if (order.getCustomer() != null) {
                        return Optional.of(order.getCustomer());
                }
                return order.getOfflineCustomerPhone() == null ? Optional.empty()
                                : userRepository.findByPhone(order.getOfflineCustomerPhone());
        }

        static String firstName(String fullName) {
                return fullName == null || fullName.isBlank()
                                ? "Customer" : fullName.trim().split("\\s+")[0];
        }

        /** The customer shows the driver their number, or hides it again. */
        @Transactional
        public void sharePhone(Long orderId, Long customerId, boolean shared) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new NotFoundException("Order not found"));
                if (order.getCustomer() == null || !order.getCustomer().getId().equals(customerId)) {
                        throw new ForbiddenException("Access denied");
                }
                if (order.getStatus() != Order.OrderStatus.PENDING && !order.carried()) {
                        throw new BusinessException("This order has ended.");
                }
                if (Boolean.valueOf(shared).equals(order.getPhoneShared())) {
                        return;
                }
                order.setPhoneShared(shared);
                if (order.getDriver() != null) {
                        broadcast("/topic/driver/" + order.getDriver().getId(), Map.of(
                                        "type", "ORDER_UPDATE",
                                        "orderId", orderId,
                                        "status", order.getStatus(),
                                        "message", shared
                                                        ? firstName(order.getCustomer().getFullName())
                                                                        + " shared their phone number with you."
                                                        : ""));
                }
        }

        public List<Order> getActiveDriverOrders(Long driverId) {
                return orderRepository.findActiveOrdersByDriver(driverId).stream()
                                .map(this::forDriver).toList();
        }

        public List<Order> getActiveMerchantOrders(Long merchantId) {
                return orderRepository.findActiveOrdersByMerchant(merchantId);
        }

        // ─────────────────────────────────────────────────
        // PRIVATE HELPERS
        // ─────────────────────────────────────────────────
        // Offered in waves by DispatchService once the order is saved.
        private void notifyNearestDrivers(
                        Order order,
                        Double pickupLat,
                        Double pickupLng,
                        Order.OrderType orderType) {

                if (pickupLat == null || pickupLng == null || order.getId() == null)
                        return;

                DispatchService.Offer offer = buildOffer(order, pickupLat, pickupLng, orderType);
                afterCommit(() -> dispatchService.start(offer));
        }

        // A driver who comes online after the first waves would otherwise
        // never hear about an order that is still waiting.
        //
        // Orders whose waves may still be running are left alone. Each driver
        // gets at most one order per run, the oldest first: several at once
        // would hide each other on their screen.
        @Scheduled(fixedDelayString = "${dispatch.reoffer-every-ms:30000}")
        @Transactional(readOnly = true)
        public void reofferWaitingOrders() {
                LocalDateTime now = LocalDateTime.now();
                LocalDateTime oldest = now.minusMinutes(dispatchProperties.getCloseAfterMinutes());
                LocalDateTime oldestPrepared = now.minusMinutes(
                                dispatchProperties.getClosePreparedAfterMinutes());
                LocalDateTime newest = now.minusSeconds(
                                dispatchProperties.getGiveUpAfterSeconds() + 10);
                Set<Long> alreadyServed = new HashSet<>();
                for (Order order : orderRepository
                                .findByStatusAndDriverIsNullAndUpdatedAtBetweenOrderByCreatedAtAsc(
                                                Order.OrderStatus.PENDING, oldestPrepared, newest)) {
                        if (order.getPickupLat() == null || order.getPickupLng() == null)
                                continue;
                        if (order.getStoreStartedAt() == null && order.getUpdatedAt().isBefore(oldest))
                                continue;
                        try {
                                alreadyServed.addAll(dispatchService.reoffer(
                                                buildOffer(order, order.getPickupLat(),
                                                                order.getPickupLng(), order.getOrderType()),
                                                alreadyServed,
                                                () -> orderRepository.existsByIdAndStatusAndDriverIsNull(
                                                                order.getId(), Order.OrderStatus.PENDING)));
                        } catch (RuntimeException e) {
                                log.error("Re-offering order {} failed: {}", order.getId(), e.getMessage());
                        }
                }
        }

        private DispatchService.Offer buildOffer(
                        Order order,
                        Double pickupLat,
                        Double pickupLng,
                        Order.OrderType orderType) {

                boolean ride = orderType == Order.OrderType.MOBILITY;
                Map<String, Object> message = buildOrderNotification(order);
                String pickup = message.get("pickupAddress").toString();
                return new DispatchService.Offer(
                                order.getId(),
                                ride ? LocationService.Pool.PEOPLE : LocationService.Pool.PACKAGE,
                                ride ? order.getRideVehicle() : null,
                                pickupLat, pickupLng, message,
                                ride ? "New ride request" : "New delivery order",
                                "Pickup: " + (pickup.isBlank() ? "see order" : pickup)
                                                + ". Your fee: $" + order.getDeliveryFee());
        }

        // The code is all that protects the public tracking page, which shows
        // the address and accepts a new delivery location, so it must not be
        // guessable: 10 symbols out of 32 is 50 random bits.
        private static final SecureRandom TRACKING_RANDOM = new SecureRandom();
        private static final String TRACKING_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

        private String generateTrackingCode() {
                StringBuilder code = new StringBuilder("FST-");
                for (int i = 0; i < 10; i++) {
                        code.append(TRACKING_ALPHABET.charAt(
                                        TRACKING_RANDOM.nextInt(TRACKING_ALPHABET.length())));
                }
                return code.toString();
        }

        private Map<String, Object> buildStatusUpdate(Order order) {
                // A distance-flagged order must broadcast that fact —
                // otherwise nothing watching /topic/order/{id} (including
                // an admin dashboard) can tell it apart from a normal
                // update. Map.of() can't hold a null
                // value, and distanceFlagReason is null on every non-flagged
                // order, so a mutable map is used here instead.
                Map<String, Object> update = new java.util.HashMap<>();
                update.put("type", "STATUS_UPDATE");
                update.put("orderId", order.getId());
                update.put("trackingCode", order.getTrackingCode());
                update.put("status", order.getStatus());
                update.put("updatedAt", LocalDateTime.now().toString());
                update.put("cancelReason",
                                order.getCancelReason() != null ? order.getCancelReason() : "");
                update.put("distanceFlagged",
                                Boolean.TRUE.equals(order.getIsDistanceFlagged()));
                update.put("distanceFlagReason",
                                order.getDistanceFlagReason() != null
                                                ? order.getDistanceFlagReason()
                                                : "");
                return update;
        }

        // Every new order goes through here, so a missing value must not
        // stop it (Map.of refuses nulls): it is sent as empty instead.
        private Map<String, Object> buildOrderNotification(Order order) {
                Map<String, Object> message = new java.util.LinkedHashMap<>();
                message.put("type", "NEW_ORDER");
                message.put("orderId", orEmpty(order.getId()));
                message.put("trackingCode", orEmpty(order.getTrackingCode()));
                message.put("totalPrice", orEmpty(order.getTotalPrice()));
                message.put("grandTotal", orEmpty(order.getGrandTotal()));
                message.put("deliveryFee", orEmpty(order.getDeliveryFee()));
                message.put("exchangeRate", orEmpty(order.getExchangeRate()));
                message.put("commissionIfAccepted", orEmpty(order.getCommissionAmount()));
                message.put("storeName", orEmpty(order.storeName()));
                message.put("pickupAddress", orEmpty(order.getPickupAddress()));
                message.put("deliveryAddress", orEmpty(order.getDeliveryAddress()));
                return message;
        }

        private static Object orEmpty(Object value) {
                return value != null ? value : "";
        }

        // The store cancelled. The customer is waiting and a driver may be on
        // the way, so neither should find out by looking at the app.
        private void tellOthersAboutCancellation(Order order) {
                tellRecipientAboutCancellation(order);
                String reason = order.getCancelReason() != null
                                ? " Reason: " + order.getCancelReason() : "";

                if (order.getCustomer() != null) {
                        Long customerId = order.getCustomer().getId();
                        String body = "Order " + order.getTrackingCode()
                                        + " will not be delivered." + reason;
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        customerId, "The store cancelled your order",
                                        body, pushData("order_status", order)));
                }
                if (order.getDriver() != null) {
                        String message = "Order " + order.getTrackingCode()
                                        + " was cancelled by the store. You don't need to pick it up.";
                        broadcast("/topic/driver/" + order.getDriver().getId(),
                                        Map.of("type", "ORDER_CANCELLED",
                                                        "orderId", order.getId(),
                                                        "message", message));
                        Long driverId = order.getDriver().getId();
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        driverId, "Order cancelled", message,
                                        Map.of("type", "driver_order_cancelled")));
                }
        }

        // The driver's app shows the new step, and they hear when to collect.
        private void tellDriverAboutStore(Order order) {
                Long driverId = order.getDriver().getId();
                broadcast("/topic/driver/" + driverId,
                                Map.of("type", "ORDER_UPDATE",
                                                "orderId", order.getId(),
                                                "status", order.getStatus()));
                if (order.getStatus() == Order.OrderStatus.READY_FOR_PICKUP) {
                        String message = "Order " + order.getTrackingCode()
                                        + " is ready at the store.";
                        afterCommit(() -> pushNotificationService.sendToUser(
                                        driverId, "Ready to collect", message,
                                        Map.of("type", "driver_order_ready")));
                }
        }

        // Tells the store there is something to prepare: live if its app is
        // open, by push notification otherwise.
        private void alertStore(Order order) {
                String contents = order.getItems() == null ? ""
                                : order.getItems().stream()
                                                .map(line -> line.quantity() + "x " + line.name())
                                                .collect(Collectors.joining(", "));
                Long merchantId = order.getMerchant().getId();

                broadcast("/topic/merchant/" + merchantId,
                                Map.of("type", "NEW_ORDER",
                                                "orderId", order.getId(),
                                                "trackingCode", order.getTrackingCode(),
                                                "contents", contents));
                afterCommit(() -> pushNotificationService.sendUrgentToUsers(
                                List.of(merchantId),
                                "New order: $" + order.getTotalPrice(),
                                contents,
                                Map.of("type", "store_order",
                                                "orderId", String.valueOf(order.getId()),
                                                "trackingCode", order.getTrackingCode()),
                                STORE_ALERT_EXPIRY));
        }

        // Apps reload as soon as they hear about a change, so they must not
        // hear about it before it is saved, or at all if saving fails.
        private void broadcast(String destination, Object payload) {
                afterCommit(() -> messagingTemplate.convertAndSend(destination, payload));
        }

        private static void afterCommit(Runnable action) {
                AfterCommit.run(action);
        }

        // The driver can take new orders again, and their chat is over.
        private void releaseDriver(Order order) {
                if (order.getDriver() != null) {
                        Long driverId = order.getDriver().getId();
                        afterCommit(() -> locationService.clearBusy(driverId));
                        broadcast(ChatService.topic(order.getId(), driverId), Map.of("type", "CLOSED"));
                }
        }

        // Gives back what a cancelled order was holding.
        private void releaseReservations(Order order) {
                pricingService.restoreStockForOrder(order.getId());
                pricingService.releaseOffer(order.getAppliedOfferId());
        }

        // With a free-delivery offer the store pays the fee, so a new fee
        // must not reappear on the customer's bill.
        private void applyDeliveryFee(Order order, BigDecimal newFee) {
                boolean storePaysDelivery = order.getAppliedOfferId() != null
                                && order.getGrandTotal().compareTo(
                                                order.getTotalPrice().add(order.getDeliveryFee())) < 0;
                BigDecimal deliveryDiscount = storePaysDelivery
                                ? newFee.min(order.getTotalPrice())
                                : BigDecimal.ZERO;

                order.setDeliveryFee(newFee);
                order.setGrandTotal(order.getTotalPrice()
                                .add(newFee)
                                .subtract(deliveryDiscount)
                                .setScale(2, RoundingMode.HALF_UP));
                if (storePaysDelivery) {
                        order.setDriverPaysMerchant(
                                        order.getTotalPrice().subtract(deliveryDiscount));
                }
        }

        // A closed or blocked store is hidden, but may still be in a cart.
        public static boolean isStoreAvailable(User store) {
                return !Boolean.FALSE.equals(store.getIsActive())
                                && !Boolean.TRUE.equals(store.getIsBlocked());
        }

        private User getAvailableStore(Long merchantId) {
                User store = getUser(merchantId);
                if (!isStoreAvailable(store)) {
                        throw new BusinessException("This store is no longer available");
                }
                return store;
        }

        private User getUser(Long userId) {
                return userRepository.findById(userId)
                                .orElseThrow(() -> new NotFoundException("User not found"));
        }
}