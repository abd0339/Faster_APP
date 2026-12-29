package com.faster.backend.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.faster.backend.dto.OrderDriver;
import com.faster.backend.dto.OrderOverview;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.Order.OrderStatus;
import com.faster.backend.entity.OrderFeedback;
import com.faster.backend.entity.User;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderFeedbackRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.service.RoutingService.Place;
import com.faster.backend.service.RoutingService.Way;

import lombok.RequiredArgsConstructor;

/** The driver's profile, the time of arrival and the open reviews of an order. */
@Service
@RequiredArgsConstructor
public class OrderOverviewService {

    private static final long STEP_SECONDS = Duration.ofMinutes(5).toSeconds();

    private final OrderRepository orderRepository;
    private final OrderFeedbackRepository feedbackRepository;
    private final OrderFeedbackService feedbackService;
    private final LocationService locationService;
    private final RoutingService routingService;

    public OrderOverview of(Long orderId, User user) {
        Order order = orderRepository.findByIdWithDriver(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));
        if (!order.isFor(user)) {
            throw new ForbiddenException("Access denied");
        }
        boolean placedIt = order.getCustomer() != null;
        boolean canReview = placedIt && order.getStatus() == OrderStatus.DELIVERED;
        OrderFeedback feedback = canReview
                ? feedbackRepository.findByOrderId(orderId).orElse(null) : null;

        // Two windows of five minutes: a promise to the minute would be wrong
        // most of the time.
        Instant from = secondsToArrival(order, LocalDateTime.now())
                .map(seconds -> Instant.ofEpochSecond(
                        (Instant.now().getEpochSecond() + seconds) / STEP_SECONDS * STEP_SECONDS))
                .orElse(null);
        return new OrderOverview(
                order.getDriver() == null ? null : profile(order),
                from,
                from == null ? null : from.plusSeconds(2 * STEP_SECONDS),
                placedIt && (order.getStatus() == OrderStatus.PENDING || order.carried())
                        ? order.getPhoneShared() : null,
                canReview && order.hasStore()
                        && (feedback == null || !feedback.getStoreDone()),
                canReview && order.getDriver() != null
                        && (feedback == null || !feedback.getDriverDone()));
    }

    private OrderOverview.DriverProfile profile(Order order) {
        OrderDriver driver = OrderDriver.of(order);
        Long id = driver.id();
        return new OrderOverview.DriverProfile(id, driver.fullName(), driver.photoUrl(),
                driver.vehicleType(), driver.vehiclePlate(), driver.phone(),
                orderRepository.countByDriverIdAndStatus(id, OrderStatus.DELIVERED),
                Math.round(feedbackRepository.getDriverAverageRating(id) * 10) / 10.0,
                feedbackRepository.getDriverRatingCount(id),
                order.getDriver().getCreatedAt(),
                feedbackService.compliments(id));
    }

    /**
     * Until the driver is at the customer's door; for a ride that has not
     * begun, until they are at the pickup. Empty when the way is not known.
     */
    private Optional<Long> secondsToArrival(Order order, LocalDateTime now) {
        if (!order.carried()) {
            return Optional.empty();
        }
        Place driver = locationService.lastPosition(order.getDriver().getId())
                .map(p -> new Place(p.lat(), p.lng())).orElse(null);
        Place pickup = place(order.getPickupLat(), order.getPickupLng());
        Place dropoff = place(order.getDeliveryLat(), order.getDeliveryLng());

        if (order.getStatus() == OrderStatus.PICKED_UP) {
            return seconds(driver, dropoff);
        }
        Optional<Long> toPickup = seconds(driver, pickup);
        if (order.getOrderType() == Order.OrderType.MOBILITY) {
            return toPickup;
        }
        return toPickup.flatMap(way -> seconds(pickup, dropoff)
                .map(last -> Math.max(way, secondsToPrepare(order, now)) + last));
    }

    private static long secondsToPrepare(Order order, LocalDateTime now) {
        if (!order.hasStore() || order.getStatus() == OrderStatus.READY_FOR_PICKUP
                || order.getEstimatedPrepMinutes() == null) {
            return 0;
        }
        LocalDateTime start = order.getStoreStartedAt() != null ? order.getStoreStartedAt() : now;
        return Math.max(0, Duration.between(now,
                start.plusMinutes(order.getEstimatedPrepMinutes())).toSeconds());
    }

    private Optional<Long> seconds(Place from, Place to) {
        return from == null || to == null ? Optional.empty()
                : routingService.way(from, to).map(Way::seconds);
    }

    private static Place place(Double lat, Double lng) {
        return lat == null || lng == null ? null : new Place(lat, lng);
    }
}
