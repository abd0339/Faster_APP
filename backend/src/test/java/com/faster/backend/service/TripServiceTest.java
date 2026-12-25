package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.Order.OrderStatus;
import com.faster.backend.entity.User;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.service.RoutingService.Place;
import com.faster.backend.service.RoutingService.Way;
import com.faster.backend.service.TripService.Leg;
import com.faster.backend.service.TripService.Stop;

class TripServiceTest {

    private static final long DRIVER = 5, CUSTOMER = 2, STORE = 3;
    private static final Place HERE = new Place(33.90, 35.50);
    private static final Place PICKUP = new Place(33.91, 35.51);
    private static final Place DROPOFF = new Place(33.92, 35.52);

    private final OrderRepository orders = mock(OrderRepository.class);
    private final LocationService locations = mock(LocationService.class);
    private final RoutingService routing = mock(RoutingService.class);
    private final TripService trips = new TripService(orders, locations, routing);
    private final Order order = Order.builder().id(9L)
            .merchant(User.builder().id(STORE).build())
            .driver(User.builder().id(DRIVER).build())
            .customer(User.builder().id(CUSTOMER).build())
            .pickupLat(PICKUP.lat()).pickupLng(PICKUP.lng())
            .deliveryLat(DROPOFF.lat()).deliveryLng(DROPOFF.lng())
            .build();

    @BeforeEach
    void setUp() {
        when(orders.findById(9L)).thenReturn(Optional.of(order));
        when(locations.lastPosition(DRIVER)).thenReturn(Optional.of(
                new LocationService.Position(HERE.lat(), HERE.lng(), Instant.now())));
        when(routing.way(any(), any())).thenReturn(Optional.empty());
        when(routing.way(HERE, PICKUP)).thenReturn(Optional.of(new Way("a", 1, 10)));
        when(routing.way(PICKUP, DROPOFF)).thenReturn(Optional.of(new Way("b", 2, 20)));
        when(routing.way(HERE, DROPOFF)).thenReturn(Optional.of(new Way("c", 3, 30)));
    }

    @Test
    void theDriverSeesTheWayToTheStoreAndThenToTheCustomer() {
        order.setStatus(OrderStatus.PREPARING);
        assertEquals(List.of(new Leg(Stop.PICKUP, "a", 1, 10), new Leg(Stop.DROPOFF, "b", 2, 20)),
                trips.legsAhead(9L, DRIVER));

        order.setStatus(OrderStatus.PICKED_UP);
        assertEquals(List.of(new Leg(Stop.DROPOFF, "c", 3, 30)), trips.legsAhead(9L, DRIVER));
    }

    @Test
    void theCustomerSeesNothingBeforeThePickupAndNothingAfterTheDelivery() {
        for (OrderStatus status : List.of(OrderStatus.ACCEPTED, OrderStatus.READY_FOR_PICKUP,
                OrderStatus.DELIVERED, OrderStatus.CANCELLED)) {
            order.setStatus(status);
            assertEquals(List.of(), trips.legsAhead(9L, CUSTOMER));
        }
        verifyNoInteractions(locations, routing);

        order.setStatus(OrderStatus.PICKED_UP);
        assertEquals(List.of(new Leg(Stop.DROPOFF, "c", 3, 30)), trips.legsAhead(9L, CUSTOMER));
    }

    @Test
    void nobodyElseMayAsk() {
        order.setStatus(OrderStatus.PICKED_UP);
        assertThrows(ForbiddenException.class, () -> trips.legsAhead(9L, STORE));
        assertThrows(ForbiddenException.class, () -> trips.legsAhead(9L, 77L));
        verifyNoInteractions(locations, routing);
    }

    @Test
    void anUnknownPlaceOnlyLosesItsOwnLeg() {
        order.setStatus(OrderStatus.ACCEPTED);
        order.setDeliveryLat(null); // a phone order: only a landmark
        assertEquals(List.of(new Leg(Stop.PICKUP, "a", 1, 10)), trips.legsAhead(9L, DRIVER));

        order.setDeliveryLat(DROPOFF.lat());
        when(locations.lastPosition(DRIVER)).thenReturn(Optional.empty());
        assertEquals(List.of(new Leg(Stop.DROPOFF, "b", 2, 20)), trips.legsAhead(9L, DRIVER));
    }
}
