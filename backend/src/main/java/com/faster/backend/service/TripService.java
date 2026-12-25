package com.faster.backend.service;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.service.RoutingService.Place;
import com.faster.backend.service.RoutingService.Way;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** The road ahead on one order, for the maps of its driver and its customer. */
@Service
@RequiredArgsConstructor
public class TripService {

    public enum Stop { PICKUP, DROPOFF }

    public record Leg(Stop to, String points, long meters, long seconds) {
    }

    private final OrderRepository orderRepository;
    private final LocationService locationService;
    private final RoutingService routingService;

    /**
     * The driver sees the way to the pickup and from there to the customer.
     * The customer sees the way to them, and only once the driver carries the
     * order: before that, where the driver is stays private.
     *
     * @return the legs still ahead; empty when there is nothing to show
     */
    public List<Leg> legsAhead(Long orderId, Long userId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));
        boolean isDriver = isUser(order.getDriver(), userId);
        if (!isDriver && !isUser(order.getCustomer(), userId)) {
            throw new ForbiddenException("Access denied");
        }

        boolean pickedUp = order.getStatus() == Order.OrderStatus.PICKED_UP;
        boolean toPickup = isDriver && switch (order.getStatus()) {
            case ACCEPTED, PREPARING, READY_FOR_PICKUP -> true;
            default -> false;
        };
        if (order.getDriver() == null || !pickedUp && !toPickup) {
            return List.of();
        }

        Place driver = locationService.lastPosition(order.getDriver().getId())
                .map(p -> new Place(p.lat(), p.lng())).orElse(null);
        Place pickup = place(order.getPickupLat(), order.getPickupLng());
        Place dropoff = place(order.getDeliveryLat(), order.getDeliveryLng());
        List<Leg> legs = new ArrayList<>();
        if (toPickup) {
            addLeg(legs, driver, pickup, Stop.PICKUP);
        }
        addLeg(legs, toPickup ? pickup : driver, dropoff, Stop.DROPOFF);
        return legs;
    }

    private void addLeg(List<Leg> legs, Place from, Place to, Stop stop) {
        if (from == null || to == null) {
            return;
        }
        routingService.way(from, to).ifPresent((Way way) -> legs.add(
                new Leg(stop, way.points(), way.meters(), way.seconds())));
    }

    private static boolean isUser(User user, Long id) {
        return user != null && user.getId().equals(id);
    }

    private static Place place(Double lat, Double lng) {
        return lat == null || lng == null ? null : new Place(lat, lng);
    }
}
