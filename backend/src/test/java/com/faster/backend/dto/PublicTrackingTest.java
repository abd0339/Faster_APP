package com.faster.backend.dto;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PublicTrackingTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 26, 12, 0);
    private static final Set<String> FOR_EVERYONE = Set.of(
            "trackingCode", "status", "orderType", "hasStore", "deliveryArea", "locationShared");

    private static Order order(Order.OrderStatus status, LocalDateTime updatedAt) {
        return Order.builder().id(5L).trackingCode("FST-ABC").status(status).updatedAt(updatedAt)
                .pickupAddress("Shop, Verdun, Beirut, Lebanon")
                .deliveryAddress("Building 5 floor 3, Hamra, Beirut, Lebanon")
                .deliveryLat(33.89).deliveryLng(35.48)
                .deliveryFee(new BigDecimal("2.00")).grandTotal(new BigDecimal("12.00"))
                .driver(User.builder().id(9L).fullName("Ali Hassan Khoury").phone("+96170000000")
                        .vehicleType("MOTO").vehiclePlate("B 1234").build())
                .build();
    }

    private static Map<?, ?> shown(Order order, boolean recipient) {
        return new ObjectMapper().convertValue(PublicTracking.of(order, recipient, NOW), Map.class);
    }

    @Test
    void theCodeAloneGivesOnlyTheStatusAndTheTown() {
        Map<?, ?> shown = shown(order(Order.OrderStatus.PICKED_UP, NOW), false);
        assertEquals(FOR_EVERYONE, shown.keySet());
        assertEquals("Beirut", shown.get("deliveryArea"));
        assertEquals(false, shown.get("hasStore"));
    }

    @Test
    void theRecipientSeesTheMoneyAndTheDriversFirstName() {
        Map<?, ?> shown = shown(order(Order.OrderStatus.PICKED_UP, NOW), true);
        assertEquals("Ali", shown.get("driverName"));
        assertEquals("B 1234", shown.get("driverVehiclePlate"));
        assertEquals(new BigDecimal("12.00"), shown.get("grandTotal"));
        for (String secret : new String[] {"Hassan", "Building", "Verdun", "33.89", "+961"}) {
            assertEquals(-1, shown.toString().indexOf(secret), secret);
        }
    }

    @Test
    void theDetailsEndSomeHoursAfterTheOrder() {
        for (Order.OrderStatus end : new Order.OrderStatus[] {
                Order.OrderStatus.DELIVERED, Order.OrderStatus.CANCELLED}) {
            assertEquals(new BigDecimal("12.00"),
                    shown(order(end, NOW.minusHours(5)), true).get("grandTotal"));
            assertEquals(FOR_EVERYONE, shown(order(end, NOW.minusHours(7)), true).keySet());
        }
        // Still on the way after a long time: still shown.
        assertEquals("Ali", shown(order(Order.OrderStatus.PICKED_UP, NOW.minusHours(9)), true)
                .get("driverName"));
    }

    @Test
    void onlyTheTownOfAMapAddressIsShown() {
        assertEquals("Beirut", PublicTracking.town(
                "12, Hamra Street, Ras Beirut, Beirut, Beirut Governorate, 1103, Lebanon"));
        assertEquals("Jbeil", PublicTracking.town("Byblos Castle, Jbeil, Lebanon"));
        assertNull(PublicTracking.town("Byblos Castle, Lebanon"));
        assertNull(PublicTracking.town("3rd floor, next to Rana"));
        assertNull(PublicTracking.town(null));
    }
}
