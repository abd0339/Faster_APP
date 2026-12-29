package com.faster.backend.service;

import com.faster.backend.dto.CartPrice;
import com.faster.backend.dto.OrderItemLineRequest;
import com.faster.backend.dto.OrderLine;
import com.faster.backend.entity.ExchangeRate;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.ItemAddon;
import com.faster.backend.entity.ModifierOption;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.OrderItemLine;
import com.faster.backend.entity.RideVehicle;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.ExchangeRateRepository;
import com.faster.backend.repository.ItemAddonRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.ModifierOptionRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.OrderItemLineRepository;
import com.faster.backend.util.BusinessDay;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * CLOSES AUDIT ITEM C2 (Critical) — Server-side pricing.
 *
 * Previously: totalPrice and deliveryFee/rideFee came straight from the
 * client (Flutter app) and were trusted as-is. A customer could POST
 * {"totalPrice": 0.01} and the platform's 10%/20% commission would be
 * calculated on a fake number.
 *
 * Now: this service is the ONLY place that computes money. It re-derives
 * item totals from the merchant's own catalog (never the client's number)
 * and derives delivery/ride fees from real pickup→delivery distance.
 * Any client-sent price fields are ignored entirely — see OrderRequest.
 */
@Service
@RequiredArgsConstructor
public class PricingService {

    // ─── BigDecimal scale/exponent DoS guard ──────────
    // BigDecimal.setScale (and most BigDecimal arithmetic that must
    // realign the decimal point) on a value with an extreme scale is
    // computationally dangerous: internally it has to construct a
    // BigInteger with roughly |scale| digits. A client sending
    // {"totalPrice": 1e10000000} — an 11-character JSON token, NOT
    // caught by Jackson's own default max-number-LENGTH guard, since
    // the token itself is short even though the resulting scale is
    // enormous — measured at ~8.8 SECONDS for a single setScale(2,...)
    // call in this exact codebase. BigDecimal.scale() is a plain
    // stored field: reading it is always O(1) regardless of
    // magnitude, so checking it BEFORE any setScale/arithmetic call
    // is the correct, cheap place to reject a dangerous value.
    //
    // NOTE: compareTo() against a small-magnitude reference constant
    // (e.g. BigDecimal.ZERO, or the o2o/direct-delivery bound checks
    // below) is SEPARATELY safe even for a huge-scale value — verified
    // empirically (0ms for the same "1e10000000" against a small
    // constant) — because BigDecimal.compareTo short-circuits via an
    // internal "adjusted exponent" estimate when the two values'
    // magnitudes are clearly different, without ever needing to
    // align scales. So this guard is specifically required before
    // setScale, not before a compareTo-based bounds check.
    private static final int MAX_ABS_SCALE = 100;

    // The same as the most a parcel can be worth; the database holds more.
    private static final BigDecimal MAX_CART_TOTAL = new BigDecimal("50000");

    public void rejectIfScaleIsDangerous(BigDecimal value) {
        if (value != null && Math.abs(value.scale()) > MAX_ABS_SCALE) {
            throw new BusinessException(
                    "Amount has an invalid number of digits");
        }
    }

    private final ItemRepository itemRepository;
    private final ModifierOptionRepository modifierOptionRepository;
    private final ItemAddonRepository addonRepository;
    private final OrderItemLineRepository orderItemLineRepository;
    private final MenuCacheService menuCacheService;
    private final OfferRepository offerRepository;
    private final ExchangeRateRepository exchangeRateRepository;

    // FIX: these two rates used to be independently declared as
    // separate constants in both OrderService (feeding the estimate
    // stored on the Order at creation time) and LedgerService (feeding
    // the actual debit posted on delivery/settlement) — two numbers
    // that merely started out equal, with nothing forcing them to stay
    // that way if one file's constant were ever edited without the
    // other. PricingService already owns every other fee rate as a
    // @Value-injected field; these belong here too, read by both.
    @Value("${pricing.commission.driver-rate:0.20}")
    private BigDecimal driverCommissionRate;

    @Value("${pricing.commission.merchant-rate:0.10}")
    private BigDecimal merchantCommissionRate;

    public BigDecimal calculateDriverCommission(BigDecimal deliveryFee) {
        return deliveryFee
                .multiply(driverCommissionRate)
                .setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal calculateMerchantCommission(BigDecimal saleAmount) {
        return saleAmount
                .multiply(merchantCommissionRate)
                .setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal getDriverCommissionRate() {
        return driverCommissionRate;
    }

    public BigDecimal getMerchantCommissionRate() {
        return merchantCommissionRate;
    }

    // ─── Delivery fee (LOGISTICS) — distance-based ───
    @Value("${pricing.delivery.base-fee:1.00}")
    private BigDecimal deliveryBaseFee;

    @Value("${pricing.delivery.rate-per-km:0.50}")
    private BigDecimal deliveryRatePerKm;

    @Value("${pricing.delivery.min-fee:1.50}")
    private BigDecimal deliveryMinFee;

    // ─── O2O manual price guardrails (M3 fix) ────────
    // O2O keeps manual price entry (phone orders can include
    // off-catalog items — see Order.isPriceFlagged), but these
    // bound it: hard-reject obvious typos/fraud, soft-flag
    // anything merely low for admin review.
    @Value("${pricing.o2o.min-price:1.00}")
    private BigDecimal o2oMinPrice;

    @Value("${pricing.o2o.max-price:1000.00}")
    private BigDecimal o2oMaxPrice;

    @Value("${pricing.o2o.review-threshold:5.00}")
    private BigDecimal o2oReviewThreshold;

    // ─── Direct Delivery item-value guardrail ─────────
    // itemValue is the customer's OWN declared package value (see
    // OrderService.createDirectDeliveryOrder) — legitimately
    // customer-set, unlike O2O's merchant-set totalPrice, so the
    // $1000 O2O ceiling doesn't apply here. But it was completely
    // unbounded server-side: Order.totalPrice/grandTotal are both
    // NUMERIC(10,2) columns (max 99,999,999.99), and a value near or
    // above that throws a raw DataIntegrityViolationException once
    // persisted — caught only generically by GlobalExceptionHandler,
    // leaking SQL/constraint text to the client. Bounded well under
    // the column's real max so grandTotal (itemValue + deliveryFee)
    // can never overflow either.
    @Value("${pricing.direct-delivery.max-item-value:50000.00}")
    private BigDecimal directDeliveryMaxItemValue;

    // ─── Max delivery distance (input-hardening) ─────
    // Hard cap on pickup→delivery straight-line distance; orders/location
    // updates beyond this are rejected by OrderService (Tasks 5 and 6),
    // not by this service — this method only answers the yes/no question.
    @Value("${delivery.max-distance-km:6.0}")
    private double maxDeliveryDistanceKm;

    // Rides go further than deliveries, but not across the country.
    @Value("${ride.max-distance-km:50.0}")
    private double maxRideDistanceKm;

    // ─── Ride fee (MOBILITY) — distance-based ────────
    @Value("${pricing.ride.base-fee:1.50}")
    private BigDecimal rideBaseFee;

    @Value("${pricing.ride.rate-per-km:0.60}")
    private BigDecimal rideRatePerKm;

    @Value("${pricing.ride.min-fee:2.00}")
    private BigDecimal rideMinFee;

    // Minimum fare per vehicle; longer trips cost more by distance.
    @Value("${pricing.ride.min-fee.moto:2.50}")
    private BigDecimal rideMinFeeMoto;

    @Value("${pricing.ride.min-fee.car:5.00}")
    private BigDecimal rideMinFeeCar;

    @Value("${pricing.ride.min-fee.toktok:3.00}")
    private BigDecimal rideMinFeeToktok;

    // Earth radius in km, for haversine
    private static final double EARTH_RADIUS_KM = 6371.0;

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    // ─────────────────────────────────────────────────
    // ITEM PRICING — the C2 fix
    // Recomputes the order total from the merchant's own
    // catalog. Client-sent prices are never trusted.
    // ─────────────────────────────────────────────────
    private List<PricedLine> priceLines(
            Long merchantId,
            List<OrderItemLineRequest> lines) {

        if (lines == null || lines.isEmpty()) {
            throw new BusinessException(
                    "Order must contain at least one item");
        }

        List<PricedLine> priced = new ArrayList<>();

        for (OrderItemLineRequest line : lines) {

            if (line.getQuantity() == null || line.getQuantity() < 1) {
                throw new BusinessException(
                        "Quantity must be at least 1 for item "
                        + line.getItemId());
            }

            // Look up the item AND verify it belongs to this merchant.
            // Prevents cross-store price mixing / spoofed item IDs.
            Item item = itemRepository
                    .findByIdAndMerchantId(line.getItemId(), merchantId)
                    .orElseThrow(() -> new BusinessException(
                            "Item " + line.getItemId()
                            + " was not found in this store"));

            if (Boolean.FALSE.equals(item.getIsAvailable())
                    || Boolean.TRUE.equals(item.getIsSnoozed())) {
                throw new BusinessException(
                        "\"" + item.getName()
                        + "\" is currently unavailable");
            }

            if (item.getStockQuantity() != null
                    && item.getStockQuantity() != -1
                    && item.getStockQuantity() < line.getQuantity()) {
                throw new BusinessException(
                        "\"" + item.getName()
                        + "\" does not have enough stock");
            }

            // Item price with its service fee (server-side, never client-side)
            BigDecimal lineUnitPrice = item.unitPrice();

            // Add selected modifier options (e.g. "Large +$1.00")
            // — each verified to belong to THIS merchant
            if (line.getModifierOptionIds() != null) {
                for (Long optionId : line.getModifierOptionIds()) {
                    ModifierOption option = modifierOptionRepository
                            .findByIdAndMerchantId(optionId, merchantId)
                            .orElseThrow(() -> new BusinessException(
                                    "Invalid modifier option " + optionId));
                    lineUnitPrice = lineUnitPrice.add(
                            option.getExtraPrice() != null
                                    ? option.getExtraPrice()
                                    : BigDecimal.ZERO);
                }
            }

            // Add selected addons (e.g. "Extra Cheese +$0.50")
            if (line.getAddonIds() != null) {
                for (Long addonId : line.getAddonIds()) {
                    ItemAddon addon = addonRepository
                            .findByIdAndMerchantId(addonId, merchantId)
                            .orElseThrow(() -> new BusinessException(
                                    "Invalid addon " + addonId));
                    lineUnitPrice = lineUnitPrice.add(
                            addon.getExtraPrice() != null
                                    ? addon.getExtraPrice()
                                    : BigDecimal.ZERO);
                }
            }

            BigDecimal lineTotal = lineUnitPrice
                    .multiply(BigDecimal.valueOf(line.getQuantity()));

            priced.add(new PricedLine(item, line.getQuantity(), lineTotal));
        }

        return priced;
    }

    private record PricedLine(Item item, int quantity, BigDecimal total) {
    }

    // ─────────────────────────────────────────────────
    // CART PRICE — items, delivery and the best live offer
    // One offer per order: the one that saves the customer most. Used for
    // both the quote and the order, so they cannot disagree.
    // ─────────────────────────────────────────────────
    public CartPrice priceCart(
            Long merchantId,
            List<OrderItemLineRequest> lines,
            BigDecimal deliveryFee) {

        List<PricedLine> priced = priceLines(merchantId, lines);
        BigDecimal subtotal = sum(priced);
        if (subtotal.compareTo(MAX_CART_TOTAL) > 0) {
            throw new BusinessException("One order can be at most $"
                    + MAX_CART_TOTAL.toPlainString() + ". Please make it smaller.");
        }

        CartPrice best = new CartPrice(
                subtotal, BigDecimal.ZERO, deliveryFee, BigDecimal.ZERO, null);
        for (Offer offer : offerRepository.findLiveOffers(merchantId, BusinessDay.now())) {
            CartPrice candidate = applyOffer(offer, priced, subtotal, deliveryFee);
            if (candidate.discount().compareTo(best.discount()) > 0) {
                best = candidate;
            }
        }
        return best;
    }

    private CartPrice applyOffer(Offer offer, List<PricedLine> priced,
            BigDecimal subtotal, BigDecimal deliveryFee) {

        if (offer.isCombo()) {
            return applyCombo(offer, priced, subtotal, deliveryFee);
        }

        BigDecimal eligible = sum(priced.stream()
                .filter(line -> covers(offer, line.item()))
                .toList());
        BigDecimal value = offer.getDiscountPercent() != null
                ? offer.getDiscountPercent().max(BigDecimal.ZERO)
                : BigDecimal.ZERO;
        BigDecimal itemsDiscount = BigDecimal.ZERO;
        BigDecimal deliveryDiscount = BigDecimal.ZERO;

        switch (offer.getOfferType()) {
            case PERCENTAGE -> itemsDiscount = percentOf(eligible, value);
            case FIXED_AMOUNT -> itemsDiscount = value.min(eligible);
            // The store pays the driver's fee out of its sale, so it can
            // never cover more than the sale is worth.
            case FREE_DELIVERY -> deliveryDiscount = eligible.signum() > 0
                    ? deliveryFee.min(subtotal)
                    : BigDecimal.ZERO;
            case BUY_X_GET_Y -> {
                // Has no quantities to calculate with.
            }
        }
        return new CartPrice(
                subtotal, itemsDiscount, deliveryFee, deliveryDiscount, offer);
    }

    // Counts once for every complete set in the cart. Extras and pieces that
    // are left over keep their normal price.
    private CartPrice applyCombo(Offer offer, List<PricedLine> priced,
            BigDecimal subtotal, BigDecimal deliveryFee) {

        Map<Long, Integer> inCart = priced.stream().collect(Collectors.groupingBy(
                line -> line.item().getId(), Collectors.summingInt(PricedLine::quantity)));
        int sets = offer.getComboQuantities().entrySet().stream()
                .mapToInt(part -> inCart.getOrDefault(part.getKey(), 0) / part.getValue())
                .min().orElse(0);
        BigDecimal deliveryDiscount = sets > 0 && offer.getOfferType() == Offer.OfferType.FREE_DELIVERY
                ? deliveryFee.min(subtotal)
                : BigDecimal.ZERO;
        BigDecimal itemsDiscount = comboDiscount(offer)
                .multiply(BigDecimal.valueOf(sets))
                .min(subtotal);
        return new CartPrice(subtotal, itemsDiscount, deliveryFee, deliveryDiscount, offer);
    }

    /** The USD/LBP rate of now. An order must not fail without one. */
    public BigDecimal lbpRate() {
        return exchangeRateRepository.findById(1L).map(ExchangeRate::getUsdToLbpRate).orElse(null);
    }

    /** How long the store needs: as long as the slowest item. */
    public int prepMinutes(List<OrderItemLineRequest> lines) {
        return itemRepository.findAllById(lines.stream().map(OrderItemLineRequest::getItemId).toList())
                .stream().map(Item::getPrepTimeMinutes).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(DEFAULT_PREP_MINUTES);
    }

    private static final int DEFAULT_PREP_MINUTES = 15;

    /** What one set of a combination costs without the offer. */
    public static BigDecimal comboPrice(Offer combo) {
        return combo.getComboItems().stream()
                .map(part -> part.price().multiply(BigDecimal.valueOf(part.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /** What the customer saves on the items of one set. */
    public static BigDecimal comboDiscount(Offer combo) {
        BigDecimal price = comboPrice(combo);
        BigDecimal value = combo.getDiscountPercent() != null
                ? combo.getDiscountPercent().max(BigDecimal.ZERO)
                : BigDecimal.ZERO;
        return switch (combo.getOfferType()) {
            case PERCENTAGE -> percentOf(price, value);
            case FIXED_AMOUNT -> value.min(price);
            case FREE_DELIVERY, BUY_X_GET_Y -> BigDecimal.ZERO;
        };
    }

    public static BigDecimal percentOf(BigDecimal amount, BigDecimal percent) {
        return amount.multiply(percent.min(ONE_HUNDRED)).divide(ONE_HUNDRED, 2, RoundingMode.HALF_UP);
    }

    // No items and no categories selected means the whole store.
    private boolean covers(Offer offer, Item item) {
        if (offer.getAppliedToItems().isEmpty()
                && offer.getAppliedToCategories().isEmpty()) {
            return true;
        }
        boolean itemMatches = offer.getAppliedToItems().stream()
                .anyMatch(i -> i.getId().equals(item.getId()));
        boolean categoryMatches = item.getCategory() != null
                && offer.getAppliedToCategories().stream()
                        .anyMatch(c -> c.getId().equals(item.getCategory().getId()));
        return itemMatches || categoryMatches;
    }

    private BigDecimal sum(List<PricedLine> lines) {
        return lines.stream()
                .map(PricedLine::total)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    public void claimOffer(Offer offer) {
        if (offer != null && offerRepository.claimUse(offer.getId()) == 0) {
            throw new BusinessException(
                    "The offer \"" + offer.getTitle() + "\" has just ended. "
                    + "Please review the new price.");
        }
    }

    public void releaseOffer(Long offerId) {
        if (offerId != null) {
            offerRepository.releaseUse(offerId);
        }
    }

    // ─────────────────────────────────────────────────
    // Decrement stock for each ordered line.
    // Call ONLY after priceCart() has validated
    // availability, and only once per successfully created order.
    // Skips items with unlimited stock (-1).
    //
    // Each line is also recorded as an OrderItemLine — without that
    // record, a later cancellation/dispute-resolution has no way to
    // know what this order actually contained, so the stock taken
    // here could never be given back (see restoreStockForOrder).
    // ─────────────────────────────────────────────────
    public void decrementStockForOrder(Long orderId, List<OrderItemLineRequest> lines) {
        if (lines == null) return;
        // FIX: this used to call itemRepository.decrementStock directly,
        // bypassing ItemService's cache-evicting wrapper entirely (which
        // nothing else called either — see ItemService.decrementStock's
        // own doc). Without eviction here, the public menu kept serving a
        // stale pre-order stock count for up to the cache's 5-minute TTL.
        java.util.Set<Long> merchantIdsToEvict = new java.util.HashSet<>();
        // Always in the same order, so two carts with the same items cannot
        // deadlock on each other's rows.
        List<OrderItemLineRequest> ordered = lines.stream()
                .sorted(Comparator.comparing(OrderItemLineRequest::getItemId))
                .toList();
        for (OrderItemLineRequest line : ordered) {
            Item item = itemRepository.findById(line.getItemId())
                    .orElse(null);
            if (item == null) continue;
            if (item.getStockQuantity() != null
                    && item.getStockQuantity() != -1) {
                // 0 rows: someone else bought it after the availability
                // check. Throwing rolls the whole order back.
                if (itemRepository.decrementStock(
                        line.getItemId(), line.getQuantity()) == 0) {
                    throw new BusinessException(
                            "\"" + item.getName()
                            + "\" does not have enough stock");
                }
                if (item.getMerchant() != null) {
                    merchantIdsToEvict.add(item.getMerchant().getId());
                }
            }
            orderItemLineRepository.save(OrderItemLine.builder()
                    .orderId(orderId)
                    .itemId(line.getItemId())
                    .itemName(item.getName())
                    .quantity(line.getQuantity())
                    .build());
        }
        merchantIdsToEvict.forEach(menuCacheService::evictMenuCache);
    }

    // ─── Fill in what each order contains ─────────────
    public List<Order> attachItems(List<Order> orders) {
        if (orders.isEmpty()) {
            return orders;
        }
        Map<Long, List<OrderLine>> byOrder = orderItemLineRepository
                .findByOrderIdInOrderById(orders.stream().map(Order::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(OrderItemLine::getOrderId,
                        Collectors.mapping(line -> new OrderLine(
                                line.getItemName() != null
                                        ? line.getItemName()
                                        : "Item #" + line.getItemId(),
                                line.getQuantity()), Collectors.toList())));
        orders.forEach(order -> order.setItems(byOrder.get(order.getId())));
        return orders;
    }

    // ─────────────────────────────────────────────────
    // Restores stock for every line decrementStockForOrder recorded
    // for this order — the reverse operation, called when an order
    // that already decremented stock is cancelled or its dispute is
    // resolved as voided. Mirrors decrementStockForOrder's own
    // unlimited-stock (-1) skip so a restore can never push a
    // genuinely-unlimited item's stockQuantity off of -1.
    // ─────────────────────────────────────────────────
    public void restoreStockForOrder(Long orderId) {
        List<OrderItemLine> lines = orderItemLineRepository.findByOrderId(orderId);
        java.util.Set<Long> merchantIdsToEvict = new java.util.HashSet<>();
        for (OrderItemLine line : lines) {
            Item item = itemRepository.findById(line.getItemId())
                    .orElse(null);
            if (item == null) continue;
            if (item.getStockQuantity() != null
                    && item.getStockQuantity() != -1) {
                itemRepository.incrementStock(
                        line.getItemId(), line.getQuantity());
                if (item.getMerchant() != null) {
                    merchantIdsToEvict.add(item.getMerchant().getId());
                }
            }
        }
        merchantIdsToEvict.forEach(menuCacheService::evictMenuCache);
    }

    // ─────────────────────────────────────────────────
    // O2O MANUAL PRICE CHECK (M3 fix)
    // Hard-rejects values that can only be a typo or an
    // attempt to dodge commission (e.g. $0.01). Returns a
    // non-null reason string when the price is merely LOW
    // enough to deserve a human look, without blocking the
    // order — callers should flag it (Order.isPriceFlagged)
    // rather than reject it. Returns null when the price
    // needs no review.
    // ─────────────────────────────────────────────────
    public String validateO2OPrice(BigDecimal totalPrice) {

        // FIX: compareTo below is safe regardless of scale, but a
        // rejection message concatenates totalPrice directly — that
        // calls BigDecimal.toString(), which (unlike compareTo) DOES
        // have to format every digit of the scale, so a huge-scale
        // value is expensive there too. This used to be safe only
        // because every caller happened to already call
        // rejectIfScaleIsDangerous first; guarding here too means this
        // method defends itself regardless of what a caller does.
        rejectIfScaleIsDangerous(totalPrice);

        if (totalPrice.compareTo(o2oMinPrice) < 0) {
            throw new BusinessException(
                    "Order price must be at least $" + o2oMinPrice);
        }

        if (totalPrice.compareTo(o2oMaxPrice) > 0) {
            throw new BusinessException(
                    "Order price of $" + totalPrice
                    + " looks like a mistake (over $" + o2oMaxPrice
                    + "). Double-check the amount.");
        }

        if (totalPrice.compareTo(o2oReviewThreshold) < 0) {
            return "O2O price $" + totalPrice
                    + " is below the $" + o2oReviewThreshold
                    + " review threshold";
        }

        return null;
    }

    // ─────────────────────────────────────────────────
    // DIRECT DELIVERY ITEM-VALUE CHECK
    // Hard-rejects a declared package value that's absurdly large —
    // not a typo-guard like O2O's $1 minimum (a customer's own
    // package can legitimately be worth very little), just an upper
    // bound well under what Order.totalPrice/grandTotal's
    // NUMERIC(10,2) columns can actually hold, so a huge value never
    // reaches persistence and overflows them.
    // ─────────────────────────────────────────────────
    public void validateDirectDeliveryItemValue(BigDecimal itemValue) {
        // See validateO2OPrice's identical guard above for why this
        // method must not rely on the caller having already checked.
        rejectIfScaleIsDangerous(itemValue);

        if (itemValue.compareTo(directDeliveryMaxItemValue) > 0) {
            throw new BusinessException(
                    "Declared item value of $" + itemValue
                    + " looks like a mistake (max $"
                    + directDeliveryMaxItemValue
                    + "). Double-check the amount.");
        }
    }

    // ─────────────────────────────────────────────────
    // DELIVERY FEE (LOGISTICS) — distance-based
    // base fee + (rate per km × distance), floored at min fee.
    //
    // Falls back to the minimum fee if coordinates are missing
    // (e.g. O2O "phone bridge" flow where the offline customer
    // hasn't shared their location yet at order-creation time —
    // the fee should be finalized once the tracking link captures
    // real coordinates; this is a known, intentional fallback,
    // not a silent gap).
    // ─────────────────────────────────────────────────
    public BigDecimal calculateDeliveryFee(
            Double pickupLat, Double pickupLng,
            Double deliveryLat, Double deliveryLng) {
        return calculateDistanceFee(
                pickupLat, pickupLng, deliveryLat, deliveryLng,
                deliveryBaseFee, deliveryRatePerKm, deliveryMinFee);
    }

    // ─────────────────────────────────────────────────
    // RIDE FEE (MOBILITY) — same distance-based approach,
    // separate configurable rate from delivery.
    // ─────────────────────────────────────────────────
    public BigDecimal calculateRideFee(
            RideVehicle vehicle,
            Double pickupLat, Double pickupLng,
            Double deliveryLat, Double deliveryLng) {
        if (pickupLat != null && pickupLng != null && deliveryLat != null && deliveryLng != null
                && haversineKm(pickupLat, pickupLng, deliveryLat, deliveryLng) > maxRideDistanceKm) {
            throw new BusinessException("The longest ride is " + Math.round(maxRideDistanceKm)
                    + " km. Please choose a closer destination.");
        }
        return calculateDistanceFee(
                pickupLat, pickupLng, deliveryLat, deliveryLng,
                rideBaseFee, rideRatePerKm, rideMinFeeFor(vehicle));
    }

    // Older app versions do not send a vehicle.
    private BigDecimal rideMinFeeFor(RideVehicle vehicle) {
        if (vehicle == null) {
            return rideMinFee;
        }
        return switch (vehicle) {
            case MOTO -> rideMinFeeMoto;
            case CAR -> rideMinFeeCar;
            case TOKTOK -> rideMinFeeToktok;
        };
    }

    // ─────────────────────────────────────────────────
    // MAX DELIVERY DISTANCE CHECK (input-hardening)
    // Answers "is this pickup→delivery pair too far apart to serve?"
    // so OrderService can reject it at order-creation and
    // location-update time (configurable cap, default 6km).
    //
    // Can't evaluate distance without all 4 coordinates — treated as
    // "not exceeding" rather than throwing, matching this class's
    // existing missing-coords philosophy (see calculateDistanceFee).
    // ─────────────────────────────────────────────────
    public boolean exceedsMaxDeliveryDistance(
            Double pickupLat, Double pickupLng,
            Double deliveryLat, Double deliveryLng) {

        if (pickupLat == null || pickupLng == null
                || deliveryLat == null || deliveryLng == null) {
            return false;
        }

        double distanceKm = haversineKm(
                pickupLat, pickupLng, deliveryLat, deliveryLng);

        // a coordinate that overflows a double
        // to +/-Infinity (e.g. a client sending "1e400" for a lat/lng —
        // syntactically a valid JSON number, which Jackson parses straight
        // into a Double field as Double.POSITIVE_INFINITY) makes the
        // haversine formula compute NaN (Math.sin/cos of an infinite
        // radian value is NaN by spec). `NaN > maxDeliveryDistanceKm` is
        // FALSE — NaN compares false to everything — so without this
        // guard the method silently reported "not exceeding the cap" for
        // exactly the malformed input the cap exists to catch. Fail safe:
        // treat an unanswerable (non-finite) distance as exceeding it.
        if (!Double.isFinite(distanceKm)) {
            return true;
        }

        return distanceKm > maxDeliveryDistanceKm;
    }

    // ─────────────────────────────────────────────────
    // Shared distance-fee calculation: calculateDeliveryFee and
    // calculateRideFee used to be two structurally identical methods
    // differing only
    // by which (baseFee, ratePerKm, minFee) triple they used — a bug
    // fix to the clamping/rounding logic had to land in both, and a
    // future fee tier would naturally have been a third copy. Base
    // fee + rate*distance, floored at minFee, rounded HALF_UP to 2dp;
    // falls back to minFee alone if either coordinate pair is missing
    // (see the class-level comment on calculateDeliveryFee above for
    // why that's an intentional fallback, not a silent gap).
    // ─────────────────────────────────────────────────
    private BigDecimal calculateDistanceFee(
            Double pickupLat, Double pickupLng,
            Double deliveryLat, Double deliveryLng,
            BigDecimal baseFee, BigDecimal ratePerKm, BigDecimal minFee) {

        if (pickupLat == null || pickupLng == null
                || deliveryLat == null || deliveryLng == null) {
            return minFee.setScale(2, RoundingMode.HALF_UP);
        }

        double distanceKm = haversineKm(
                pickupLat, pickupLng, deliveryLat, deliveryLng);

        // Same non-finite-distance case as exceedsMaxDeliveryDistance
        // above (see its comment) — without
        // this guard, BigDecimal.valueOf(NaN/Infinity) a few lines below
        // throws a raw NumberFormatException ("For input string: \"NaN\"")
        // that leaks internal detail instead of a clean, intentional
        // message. Fail fast with exactly that, before any BigDecimal
        // math runs.
        if (!Double.isFinite(distanceKm)) {
            throw new BusinessException(
                    "Invalid pickup or delivery coordinates");
        }

        BigDecimal fee = baseFee.add(
                ratePerKm.multiply(BigDecimal.valueOf(distanceKm)));

        if (fee.compareTo(minFee) < 0) {
            fee = minFee;
        }

        return fee.setScale(2, RoundingMode.HALF_UP);
    }

    // ─────────────────────────────────────────────────
    // Haversine great-circle distance in kilometers.
    // Standard formula — no external dependency needed.
    // ─────────────────────────────────────────────────
    static double haversineKm(
            double lat1, double lng1,
            double lat2, double lng2) {

        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);

        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);

        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));

        return EARTH_RADIUS_KM * c;
    }
}