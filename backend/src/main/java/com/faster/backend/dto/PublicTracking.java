package com.faster.backend.dto;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * What the public tracking page may show. The tracking code alone gives only
 * the status and the town. The link of the recipient's own message (with its
 * key) adds what they need at the door: how much to pay and who is coming.
 * Those details end some hours after the order did.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PublicTracking(
        String trackingCode,
        Order.OrderStatus status,
        Order.OrderType orderType,
        boolean hasStore,
        String deliveryArea,
        boolean locationShared,
        String cancelReason,
        BigDecimal deliveryFee,
        BigDecimal grandTotal,
        BigDecimal exchangeRate,
        String driverName,
        String driverPhoto,
        String driverVehicleType,
        String driverVehiclePlate) {

    static final Duration DETAILS_AFTER_END = Duration.ofHours(6);

    public static PublicTracking of(Order order, boolean recipient, LocalDateTime now) {
        boolean details = recipient && !endedLongAgo(order, now);
        User driver = details ? order.getDriver() : null;
        return new PublicTracking(
                order.getTrackingCode(),
                order.getStatus(),
                order.getOrderType(),
                order.hasStore(),
                town(order.getDeliveryAddress()),
                order.getDeliveryLat() != null,
                details ? order.getCancelReason() : null,
                details ? order.getDeliveryFee() : null,
                details ? order.getGrandTotal() : null,
                details ? order.getExchangeRate() : null,
                driver == null ? null : firstName(driver.getFullName()),
                driver == null ? null : driver.getPhotoUrl(),
                driver == null ? null : driver.getVehicleType(),
                driver == null ? null : driver.getVehiclePlate());
    }

    private static boolean endedLongAgo(Order order, LocalDateTime now) {
        boolean ended = order.getStatus() == Order.OrderStatus.DELIVERED
                || order.getStatus() == Order.OrderStatus.CANCELLED;
        return ended && (order.getUpdatedAt() == null
                || order.getUpdatedAt().isBefore(now.minus(DETAILS_AFTER_END)));
    }

    private static String firstName(String fullName) {
        return fullName == null ? null : fullName.trim().split("\\s+")[0];
    }

    /**
     * "Hamra Street 5, Beirut, Beirut Governorate, 1103, Lebanon" gives
     * "Beirut". Only for addresses of the map, which end with the country:
     * what someone typed could be a floor or a name, so it is left out.
     */
    static String town(String address) {
        if (address == null) {
            return null;
        }
        String[] parts = address.trim().split("\\s*[,\u060C]\\s*");
        int last = parts.length - 1;
        if (!parts[last].matches("(?i)lebanon|liban|\u0644\u0628\u0646\u0627\u0646")) {
            return null;
        }
        while (--last > 0) {
            if (!parts[last].matches("(?i)[\\d\\s-]+|.*(governorate|district|\u0645\u062D\u0627\u0641\u0638\u0629|\u0642\u0636\u0627\u0621).*")) {
                return parts[last];
            }
        }
        return null;
    }
}
