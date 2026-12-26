package com.faster.backend.service;

import com.faster.backend.config.DispatchProperties;
import com.faster.backend.entity.RideVehicle;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * Offers a new order to nearby drivers in timed waves (by default 3 km to 5
 * drivers, then 8 km to 5 more, then 15 km to 8 more), then tells the
 * customer if nobody has taken it.
 *
 * <p>Matching reads Redis only (see {@link LocationService#findCandidates}):
 * no database query between the order being saved and the offers going out.
 * Waves are scheduled on a TaskScheduler, never by sleeping a thread.
 *
 * <p>Who wins is still decided by the database: OrderRepository.assignDriver
 * moves the order out of PENDING with a conditional UPDATE, so of several
 * drivers accepting at the same moment exactly one succeeds. This service
 * then tells the others the order is taken.
 *
 * <p>Thread safety: waves for different orders run in parallel on the
 * scheduler. Per order, state lives in Redis (atomic commands), so a wave and
 * an accept racing each other at worst send one extra offer, which the
 * database then refuses.
 */
@Slf4j
@Service
public class DispatchService {

    static final String ACTIVE_PREFIX = "dispatch:active:";
    static final String NOTIFIED_PREFIX = "dispatch:notified:";
    // Drivers compared by driving time for each one who gets the offer.
    private static final int COMPARED_PER_OFFER = 2;
    private static final Duration STATE_TTL = Duration.ofHours(2);

    /** One order to place, with everything the waves need already worked out. */
    public record Offer(
            long orderId,
            LocationService.Pool pool,
            RideVehicle vehicle,
            double lat,
            double lng,
            Map<String, Object> message,
            String pushTitle,
            String pushBody) {
    }

    private final LocationService locationService;
    private final StringRedisTemplate redis;
    private final SimpMessagingTemplate messagingTemplate;
    private final PushNotificationService pushNotificationService;
    private final TaskScheduler scheduler;
    private final DispatchProperties properties;
    private final RoutingService routingService;

    public DispatchService(LocationService locationService, StringRedisTemplate redis,
            SimpMessagingTemplate messagingTemplate,
            PushNotificationService pushNotificationService,
            @Qualifier("dispatchScheduler") TaskScheduler scheduler,
            DispatchProperties properties,
            RoutingService routingService) {
        this.locationService = locationService;
        this.redis = redis;
        this.messagingTemplate = messagingTemplate;
        this.pushNotificationService = pushNotificationService;
        this.scheduler = scheduler;
        this.properties = properties;
        this.routingService = routingService;
    }

    /** Starts the waves. Call after the order has been committed. */
    public void start(Offer offer) {
        // Expires soon after the give-up: if the server restarts, the waves are
        // lost and the order must become free to be offered again.
        redis.opsForValue().set(ACTIVE_PREFIX + offer.orderId(), "1", activeTtl());
        Instant started = Instant.now();
        List<DispatchProperties.Wave> waves = properties.getWaves();
        for (int i = 0; i < waves.size(); i++) {
            DispatchProperties.Wave wave = waves.get(i);
            scheduler.schedule(() -> runWave(offer, wave),
                    started.plusSeconds(wave.getAtSeconds()));
        }
        scheduler.schedule(() -> giveUp(offer),
                started.plusSeconds(properties.getGiveUpAfterSeconds()));
    }

    /** A driver left the order: everybody else nearby is asked again. */
    public void searchAgain(Offer offer, long exceptDriver) {
        String notifiedKey = NOTIFIED_PREFIX + offer.orderId();
        redis.opsForSet().add(notifiedKey, Long.toString(exceptDriver));
        redis.expire(notifiedKey, STATE_TTL);
        start(offer);
    }

    /**
     * Offers a still-waiting order again, to nearby drivers who have not had
     * it yet (they came online after the waves ran). Does nothing while the
     * waves are running.
     *
     * <p>Drivers who came online a moment ago are left for the next run: their
     * app may not be listening yet, and an order is offered to them only once.
     *
     * @param skip         drivers who must not get this one
     * @param stillWaiting asks the database whether the order is still open
     * @return the drivers it was offered to
     */
    public List<Long> reoffer(Offer offer, Set<Long> skip, BooleanSupplier stillWaiting) {
        String activeKey = ACTIVE_PREFIX + offer.orderId();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(activeKey, "1", activeTtl()))) {
            return List.of();
        }
        try {
            // Asked after marking it active, so an accept is never missed: an
            // earlier one shows here, a later one removes the mark and the
            // wave withdraws its offers.
            if (!stillWaiting.getAsBoolean()) {
                return List.of();
            }
            List<DispatchProperties.Wave> waves = properties.getWaves();
            Instant settled = Instant.now().minusSeconds(properties.getReofferSettleSeconds());
            return runWave(offer, waves.get(waves.size() - 1),
                    c -> !skip.contains(c.driverId()) && !c.onlineSince().isAfter(settled));
        } finally {
            redis.delete(activeKey);
        }
    }

    /** A driver won the order: the others are told it is gone. */
    public void taken(long orderId, long driverId) {
        locationService.markBusy(driverId, orderId);
        withdraw(orderId, driverId, "ORDER_TAKEN", "Another driver took this order.");
    }

    /** The order was cancelled before anyone took it. */
    public void stop(long orderId) {
        withdraw(orderId, null, "OFFER_WITHDRAWN", "This order is no longer available.");
    }

    // ─── One wave ─────────────────────────────────────
    void runWave(Offer offer, DispatchProperties.Wave wave) {
        runWave(offer, wave, c -> true);
    }

    private List<Long> runWave(Offer offer, DispatchProperties.Wave wave,
            Predicate<LocationService.Candidate> allowed) {
        try {
            if (!isActive(offer.orderId())) {
                return List.of();
            }
            Set<String> alreadyOffered = redis.opsForSet()
                    .members(NOTIFIED_PREFIX + offer.orderId());
            List<LocationService.Candidate> eligible = locationService
                    .findCandidates(offer.pool(), offer.lat(), offer.lng(),
                            wave.getRadiusKm(), properties.getCandidateLimit(),
                            COMPARED_PER_OFFER * wave.getDrivers(),
                            allowed.and(c -> alreadyOffered == null
                                            || !alreadyOffered.contains(Long.toString(c.driverId())))
                                    .and(c -> c.debt().compareTo(properties.getMaxDriverDebt()) <= 0)
                                    .and(c -> offer.vehicle() == null
                                            || offer.vehicle().isServedBy(c.vehicleType())));
            List<Long> chosen = soonestByRoad(eligible, wave.getDrivers(), offer).stream()
                    .map(LocationService.Candidate::driverId)
                    .toList();
            if (chosen.isEmpty()) {
                return List.of();
            }

            String notifiedKey = NOTIFIED_PREFIX + offer.orderId();
            redis.opsForSet().add(notifiedKey,
                    chosen.stream().map(String::valueOf).toArray(String[]::new));
            redis.expire(notifiedKey, STATE_TTL);

            chosen.forEach(driverId -> messagingTemplate.convertAndSend(
                    "/topic/driver/" + driverId, (Object) offer.message()));
            // Taken or cancelled while this wave was being sent: the
            // withdrawal may have missed these drivers, so tell them here.
            if (!isActive(offer.orderId())) {
                chosen.forEach(driverId -> messagingTemplate.convertAndSend(
                        "/topic/driver/" + driverId,
                        (Object) Map.of("type", "OFFER_WITHDRAWN", "orderId", offer.orderId(),
                                "message", "This order is no longer available.")));
                return List.of();
            }
            Map<String, String> data = new HashMap<>();
            offer.message().forEach((key, value) -> data.put(key, String.valueOf(value)));
            data.put("type", "new_order");
            pushNotificationService.sendUrgentToUsers(chosen, offer.pushTitle(),
                    offer.pushBody(), data,
                    Duration.ofSeconds(properties.getOfferExpirySeconds()));
            log.info("📡 Order {}: offered to {} driver(s) within {} km",
                    offer.orderId(), chosen.size(), wave.getRadiusKm());
            return chosen;
        } catch (RuntimeException e) {
            log.error("Dispatch wave failed for order {}: {}", offer.orderId(), e.getMessage());
            return List.of();
        }
    }

    /**
     * The drivers who can be at the pickup first. The nearest on the map may
     * be on the wrong side of a highway or a valley, so when there are more
     * drivers than offers, twice as many are compared by driving time. Without
     * road data the nearest are taken.
     */
    private List<LocationService.Candidate> soonestByRoad(
            List<LocationService.Candidate> nearestFirst, int wanted, Offer offer) {
        if (nearestFirst.size() <= wanted) {
            return nearestFirst;
        }
        List<LocationService.Candidate> compared = nearestFirst
                .subList(0, Math.min(nearestFirst.size(), COMPARED_PER_OFFER * wanted));
        List<Double> seconds = routingService.secondsTo(
                new RoutingService.Place(offer.lat(), offer.lng()),
                compared.stream()
                        .map(c -> new RoutingService.Place(c.lat(), c.lng()))
                        .toList())
                .orElse(null);
        if (seconds == null) {
            return nearestFirst.subList(0, wanted);
        }
        return IntStream.range(0, compared.size()).boxed()
                .sorted(Comparator.comparing(seconds::get))
                .limit(wanted)
                .map(compared::get)
                .toList();
    }

    // ─── Nobody took it in time ───────────────────────
    // The order stays open for a while (see UntakenOrders): drivers who come
    // online still get it, and the customer can cancel it.
    void giveUp(Offer offer) {
        try {
            if (Boolean.TRUE.equals(redis.delete(ACTIVE_PREFIX + offer.orderId()))) {
                messagingTemplate.convertAndSend("/topic/order/" + offer.orderId(), (Object) Map.of(
                        "type", "NO_DRIVERS_AVAILABLE",
                        "orderId", offer.orderId(),
                        "message", "No driver has accepted yet. We keep looking for up to "
                                + properties.getCloseAfterMinutes() + " minutes."));
                log.info("⌛ Order {}: no driver accepted in time", offer.orderId());
            }
        } catch (RuntimeException e) {
            log.error("Dispatch give-up failed for order {}: {}", offer.orderId(), e.getMessage());
        }
    }

    private void withdraw(long orderId, Long except, String type, String message) {
        redis.delete(ACTIVE_PREFIX + orderId);
        Set<String> offered = redis.opsForSet().members(NOTIFIED_PREFIX + orderId);
        redis.delete(NOTIFIED_PREFIX + orderId);
        if (offered == null) {
            return;
        }
        for (String driverId : offered) {
            if (except != null && driverId.equals(except.toString())) {
                continue;
            }
            messagingTemplate.convertAndSend("/topic/driver/" + driverId,
                    (Object) Map.of("type", type, "orderId", orderId, "message", message));
        }
    }

    private Duration activeTtl() {
        return Duration.ofSeconds(properties.getGiveUpAfterSeconds() + 60);
    }

    private boolean isActive(long orderId) {
        return Boolean.TRUE.equals(redis.hasKey(ACTIVE_PREFIX + orderId));
    }
}
