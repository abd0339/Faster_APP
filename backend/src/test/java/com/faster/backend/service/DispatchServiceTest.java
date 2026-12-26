package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.TaskScheduler;

import com.faster.backend.config.DispatchProperties;
import com.faster.backend.entity.RideVehicle;
import com.faster.backend.service.LocationService.Candidate;
import com.faster.backend.service.LocationService.Pool;

/** Waves, filters and the end of an offer, with Redis faked in memory. */
class DispatchServiceTest {

    private final LocationService locations = mock(LocationService.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final SetOperations<String, String> sets = mock(SetOperations.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private final PushNotificationService push = mock(PushNotificationService.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final RoutingService routing = mock(RoutingService.class);
    private final DispatchProperties properties = new DispatchProperties();
    private final List<Runnable> scheduled = new ArrayList<>();
    private final Set<String> offered = new HashSet<>();
    private boolean active;

    private DispatchService dispatch;

    @BeforeEach
    void setUp() {
        dispatch = new DispatchService(locations, redis, messaging, push, scheduler, properties, routing);
        when(redis.opsForSet()).thenReturn(sets);
        when(redis.opsForValue()).thenReturn(values);
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(inv -> {
            scheduled.add(inv.getArgument(0));
            return null;
        });
        lenient().doAnswer(inv -> { active = true; return null; })
                .when(values).set(eq("dispatch:active:9"), eq("1"), any(java.time.Duration.class));
        lenient().when(values.setIfAbsent(eq("dispatch:active:9"), eq("1"), any(java.time.Duration.class)))
                .thenAnswer(inv -> {
                    boolean free = !active;
                    active = true;
                    return free;
                });
        lenient().when(redis.hasKey("dispatch:active:9")).thenAnswer(inv -> active);
        lenient().when(redis.delete("dispatch:active:9")).thenAnswer(inv -> {
            boolean was = active;
            active = false;
            return was;
        });
        lenient().when(sets.members("dispatch:notified:9")).thenAnswer(inv -> new HashSet<>(offered));
        lenient().when(sets.add(eq("dispatch:notified:9"), any(String[].class))).thenAnswer(inv -> {
            Object[] args = inv.getArguments();
            for (int i = 1; i < args.length; i++) {
                offered.add(args[i].toString());
            }
            return 1L;
        });
    }

    private DispatchService.Offer ride(RideVehicle vehicle) {
        return new DispatchService.Offer(9L, Pool.PEOPLE, vehicle, 33.9, 35.5,
                Map.of("type", "NEW_ORDER", "orderId", 9L), "New ride request", "Pickup");
    }

    private static Candidate driver(long id, double km, String vehicle, String debt) {
        return new Candidate(id, km, 33.9 + km / 111, 35.5, vehicle, new BigDecimal(debt), Instant.EPOCH);
    }

    private void nearby(double radiusKm, Candidate... drivers) {
        when(locations.findCandidates(eq(Pool.PEOPLE), anyDouble(), anyDouble(), eq(radiusKm),
                anyInt(), anyInt(), any())).thenAnswer(suitable(drivers));
    }

    // Like the real search: only drivers who pass the given condition.
    private static org.mockito.stubbing.Answer<List<Candidate>> suitable(Candidate... drivers) {
        return search -> {
            java.util.function.Predicate<Candidate> condition = search.getArgument(6);
            return java.util.Arrays.stream(drivers).filter(condition).toList();
        };
    }

    @SuppressWarnings("unchecked")
    private List<Long> offeredInWave() {
        ArgumentCaptor<List<Long>> to = ArgumentCaptor.forClass(List.class);
        verify(push, org.mockito.Mockito.atLeastOnce())
                .sendUrgentToUsers(to.capture(), any(), any(), any(), any());
        return to.getValue();
    }

    @Test
    void threeWavesAndAGiveUpAreScheduledWithoutSleeping() {
        dispatch.start(ride(RideVehicle.CAR));
        assertEquals(4, scheduled.size());
    }

    @Test
    void theFirstWaveGoesToTheFiveClosestDriversWhoQualify() {
        nearby(3, driver(1, 0.2, "CAR", "0"), driver(2, 0.4, "MOTO", "0"),
                driver(3, 0.5, "VAN", "0"), driver(4, 0.9, "CAR", "25"),
                driver(5, 1.0, "CAR", "20"), driver(6, 1.1, "CAR", "0"),
                driver(7, 1.2, "CAR", "0"), driver(8, 1.3, "CAR", "0"));

        dispatch.start(ride(RideVehicle.CAR));
        scheduled.get(0).run();

        // 2 has the wrong vehicle, 4 owes more than $20; a van serves a car ride.
        assertEquals(List.of(1L, 3L, 5L, 6L, 7L), offeredInWave());
        verify(messaging).convertAndSend(eq("/topic/driver/1"), any(Object.class));
        verify(messaging, never()).convertAndSend(eq("/topic/driver/2"), any(Object.class));
    }

    @Test
    void laterWavesReachFurtherAndNeverRepeatADriver() {
        nearby(3, driver(1, 0.2, "CAR", "0"));
        nearby(8, driver(1, 0.2, "CAR", "0"), driver(2, 5.0, "CAR", "0"));

        dispatch.start(ride(RideVehicle.CAR));
        scheduled.get(0).run();
        scheduled.get(1).run();

        assertEquals(List.of(2L), offeredInWave());
        assertEquals(Set.of("1", "2"), offered);
    }

    @Test
    void wavesStopOnceTheOrderIsTaken() {
        nearby(3, driver(1, 0.2, "CAR", "0"), driver(2, 0.3, "CAR", "0"));
        dispatch.start(ride(RideVehicle.CAR));
        scheduled.get(0).run();

        dispatch.taken(9L, 1L);
        scheduled.get(1).run();
        scheduled.get(3).run();

        verify(locations).markBusy(1L, 9L);
        verify(messaging).convertAndSend(eq("/topic/driver/2"),
                eq((Object) Map.of("type", "ORDER_TAKEN", "orderId", 9L,
                        "message", "Another driver took this order.")));
        verify(locations, never()).findCandidates(any(), anyDouble(), anyDouble(), eq(8.0),
                anyInt(), anyInt(), any());
        verify(messaging, never()).convertAndSend(eq("/topic/order/9"), any(Object.class));
    }

    @Test
    void driversReachedJustAsTheOrderWasTakenAreToldItIsGone() {
        nearby(3, driver(1, 0.2, "CAR", "0"));
        dispatch.start(ride(RideVehicle.CAR));
        // The order is taken while this wave is sending its offers.
        org.mockito.Mockito.doAnswer(inv -> { active = false; return null; })
                .when(messaging).convertAndSend(eq("/topic/driver/1"), eq((Object) ride(RideVehicle.CAR).message()));

        scheduled.get(0).run();

        verify(messaging).convertAndSend(eq("/topic/driver/1"),
                eq((Object) Map.of("type", "OFFER_WITHDRAWN", "orderId", 9L,
                        "message", "This order is no longer available.")));
        verify(push, never()).sendUrgentToUsers(any(), any(), any(), any(), any());
    }

    @Test
    void theCustomerIsToldWhenNobodyTookIt() {
        nearby(3);
        dispatch.start(ride(RideVehicle.CAR));
        scheduled.get(3).run();

        ArgumentCaptor<Object> message = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq("/topic/order/9"), message.capture());
        assertEquals("NO_DRIVERS_AVAILABLE", ((Map<?, ?>) message.getValue()).get("type"));
    }

    @Test
    void aDeliveryIgnoresVehicles() {
        when(locations.findCandidates(eq(Pool.PACKAGE), anyDouble(), anyDouble(), eq(3.0),
                anyInt(), anyInt(), any())).thenAnswer(suitable(driver(1, 0.2, "", "0"), driver(2, 0.3, "MOTO", "0")));
        dispatch.start(new DispatchService.Offer(9L, Pool.PACKAGE, null, 33.9, 35.5,
                Map.of("type", "NEW_ORDER"), "New delivery order", "Pickup"));
        scheduled.get(0).run();

        assertEquals(List.of(1L, 2L), offeredInWave());
    }

    @Test
    void aDriverWhoComesOnlineLaterIsOfferedTheWaitingOrder() {
        nearby(15, driver(7, 2.0, "CAR", "0"));

        dispatch.reoffer(ride(RideVehicle.CAR), Set.of(), () -> true);

        assertEquals(List.of(7L), offeredInWave());
        verify(messaging).convertAndSend(eq("/topic/driver/7"), eq((Object) ride(RideVehicle.CAR).message()));
        org.junit.jupiter.api.Assertions.assertFalse(active, "the re-offer must not leave the order marked active");
    }

    @Test
    void aDriverWhoAlreadyHadTheOfferIsNotOfferedItAgain() {
        offered.add("7");
        nearby(15, driver(7, 2.0, "CAR", "0"));

        dispatch.reoffer(ride(RideVehicle.CAR), Set.of(), () -> true);

        verify(push, never()).sendUrgentToUsers(any(), any(), any(), any(), any());
    }

    @Test
    void theDriverWhoLeftIsNotAskedAgain() {
        nearby(3, driver(7, 1.0, "CAR", "0"), driver(8, 2.0, "CAR", "0"));

        dispatch.searchAgain(ride(RideVehicle.CAR), 7L);
        scheduled.get(0).run();

        assertEquals(List.of(8L), offeredInWave());
    }

    @Test
    void aWaitingOrderIsNotReofferedWhileItsWavesAreRunning() {
        active = true;

        dispatch.reoffer(ride(RideVehicle.CAR), Set.of(), () -> true);

        verify(locations, never()).findCandidates(any(), anyDouble(), anyDouble(), anyDouble(),
                anyInt(), anyInt(), any());
    }

    @Test
    void anOrderTakenInTheMeantimeIsNotReoffered() {
        nearby(15, driver(7, 2.0, "CAR", "0"));

        assertEquals(List.of(), dispatch.reoffer(ride(RideVehicle.CAR), Set.of(), () -> false));

        verify(push, never()).sendUrgentToUsers(any(), any(), any(), any(), any());
        org.junit.jupiter.api.Assertions.assertFalse(active);
    }

    @Test
    void aDriverServedInThisRunIsLeftForTheNextOne() {
        nearby(15, driver(7, 2.0, "CAR", "0"), driver(8, 3.0, "CAR", "0"));

        assertEquals(List.of(8L), dispatch.reoffer(ride(RideVehicle.CAR), Set.of(7L), () -> true));
        assertEquals(Set.of("8"), offered);
    }

    @Test
    void withMoreDriversThanOffersTheFirstOnesThereByRoadGetIt() {
        // Driver 1 is the nearest on the map but on the other side of a valley,
        // and there is no road at all from driver 2.
        nearby(3, driver(1, 0.2, "CAR", "0"), driver(2, 0.4, "CAR", "0"),
                driver(3, 0.6, "CAR", "0"), driver(4, 0.8, "CAR", "0"),
                driver(5, 1.0, "CAR", "0"), driver(6, 1.2, "CAR", "0"),
                driver(7, 1.4, "CAR", "0"));
        when(routing.secondsTo(any(), any())).thenReturn(Optional.of(List.of(
                900.0, Double.POSITIVE_INFINITY, 120.0, 130.0, 140.0, 150.0, 160.0)));

        active = true;
        dispatch.runWave(ride(RideVehicle.CAR), new DispatchProperties.Wave(3, 5, 0));

        assertEquals(Set.of("3", "4", "5", "6", "7"), offered);
    }

    @Test
    void withoutRoadDataTheNearestDriversGetIt() {
        nearby(3, driver(1, 0.2, "CAR", "0"), driver(2, 0.4, "CAR", "0"),
                driver(3, 0.6, "CAR", "0"));
        when(routing.secondsTo(any(), any())).thenReturn(Optional.empty());

        active = true;
        dispatch.runWave(ride(RideVehicle.CAR), new DispatchProperties.Wave(3, 2, 0));

        assertEquals(Set.of("1", "2"), offered);
    }

    @Test
    void aDriverWhoCameOnlineThisMomentWaitsUntilTheirAppIsListening() {
        nearby(15, new Candidate(7, 2.0, 33.9, 35.5, "CAR", BigDecimal.ZERO, Instant.now().minusSeconds(3)));
        assertEquals(List.of(), dispatch.reoffer(ride(RideVehicle.CAR), Set.of(), () -> true));
        assertEquals(Set.of(), offered);

        nearby(15, new Candidate(7, 2.0, 33.9, 35.5, "CAR", BigDecimal.ZERO, Instant.now().minusSeconds(11)));
        assertEquals(List.of(7L), dispatch.reoffer(ride(RideVehicle.CAR), Set.of(), () -> true));
    }

    @Test
    void theActiveMarkIsGoneSoonAfterTheGiveUpEvenIfTheServerRestarted() {
        dispatch.start(ride(RideVehicle.CAR));
        verify(values).set("dispatch:active:9", "1", java.time.Duration.ofSeconds(95));
    }
}
