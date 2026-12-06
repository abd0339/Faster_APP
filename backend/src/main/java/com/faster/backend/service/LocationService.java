package com.faster.backend.service;

import org.springframework.beans.factory.annotation.Value;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class LocationService {

    private final RedisTemplate<String, Object> redisTemplate;

    // How long a driver stays available after their last GPS update. Phones
    // stop sending GPS soon after the screen locks, but the driver can still
    // be reached by push notification at their last known position.
    @Value("${app.driver.presence-minutes:60}")
    private long presenceMinutes = 60;

    // ─── Redis key patterns ───────────────────────────
    private static final String GEO_KEY_PACKAGE = "geo:drivers:PACKAGE";
    private static final String GEO_KEY_PEOPLE  = "geo:drivers:PEOPLE";
    private static final String GEO_KEY_HYBRID  = "geo:drivers:HYBRID";
    private static final String DRIVER_STATUS   = "driver:status:";
    private static final String DRIVER_MODE     = "driver:mode:";

    // ─── Typed GeoOperations helper ───────────────────
    // RedisTemplate<String, Object> cannot directly call
    // .search() — we cast opsForGeo() to the typed version
    @SuppressWarnings("unchecked")
    private GeoOperations<String, String> geoOps() {
        return (GeoOperations<String, String>)
            (GeoOperations<?, ?>) redisTemplate.opsForGeo();
    }

    // ─── Driver goes ONLINE ───────────────────────────
    // FIX: up to 5 sequential Redis round trips (3 geo adds for HYBRID
    // + 2 status/mode sets) collapsed into 1 round trip via
    // executePipelined -- calling the same typed opsFor*() inside the
    // callback is the documented Spring Data Redis idiom for this: the
    // callback's thread-bound connection is picked up automatically, so
    // nothing about how each command is built changes, only that they
    // batch onto the wire together.
    public void driverOnline(Long driverId,
                             double lat,
                             double lng,
                             String mode) {

        String memberId = driverId.toString();
        String upperMode = mode.toUpperCase();

        redisTemplate.executePipelined((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
            switch (upperMode) {
                case "PACKAGE" -> geoOps()
                    .add(GEO_KEY_PACKAGE,
                         new Point(lng, lat), memberId);
                case "PEOPLE" -> geoOps()
                    .add(GEO_KEY_PEOPLE,
                         new Point(lng, lat), memberId);
                case "HYBRID" -> {
                    geoOps().add(GEO_KEY_PACKAGE,
                                 new Point(lng, lat), memberId);
                    geoOps().add(GEO_KEY_PEOPLE,
                                 new Point(lng, lat), memberId);
                    geoOps().add(GEO_KEY_HYBRID,
                                 new Point(lng, lat), memberId);
                }
            }

            redisTemplate.opsForValue()
                .set(DRIVER_STATUS + driverId,
                     "ONLINE", presenceMinutes, TimeUnit.MINUTES);
            redisTemplate.opsForValue()
                .set(DRIVER_MODE + driverId,
                     upperMode, presenceMinutes, TimeUnit.MINUTES);
            return null;
        });
    }

    // ─── Update driver GPS (called every 5 seconds) ───
    // FIX: same pipelining as driverOnline above -- this runs once per
    // online driver every 5 seconds, so its up to 4 sequential round
    // trips (3 geo adds for HYBRID + 1 expire) were the highest-volume
    // case of this pattern in the app.
    //
    // Returns false when the driver has no live presence in Redis, so the
    // caller can decide whether to restore it (see DriverService).
    public boolean updateLocation(Long driverId,
                                  double lat,
                                  double lng) {

        String mode = getDriverMode(driverId);
        if (mode == null) return false;

        String memberId = driverId.toString();

        redisTemplate.executePipelined((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
            switch (mode) {
                case "PACKAGE" -> geoOps()
                    .add(GEO_KEY_PACKAGE,
                         new Point(lng, lat), memberId);
                case "PEOPLE" -> geoOps()
                    .add(GEO_KEY_PEOPLE,
                         new Point(lng, lat), memberId);
                case "HYBRID" -> {
                    geoOps().add(GEO_KEY_PACKAGE,
                                 new Point(lng, lat), memberId);
                    geoOps().add(GEO_KEY_PEOPLE,
                                 new Point(lng, lat), memberId);
                    geoOps().add(GEO_KEY_HYBRID,
                                 new Point(lng, lat), memberId);
                }
            }

            // Both keys must be renewed together: without the mode key
            // every later update is ignored and the driver drops out of
            // dispatch while their app still shows them online.
            redisTemplate.expire(
                DRIVER_STATUS + driverId, presenceMinutes, TimeUnit.MINUTES);
            redisTemplate.expire(
                DRIVER_MODE + driverId, presenceMinutes, TimeUnit.MINUTES);
            return null;
        });
        return true;
    }

    // ─── Driver goes OFFLINE ──────────────────────────
    public void driverOffline(Long driverId) {
        String memberId = driverId.toString();

        geoOps().remove(GEO_KEY_PACKAGE, memberId);
        geoOps().remove(GEO_KEY_PEOPLE,  memberId);
        geoOps().remove(GEO_KEY_HYBRID,  memberId);

        redisTemplate.delete(DRIVER_STATUS + driverId);
        redisTemplate.delete(DRIVER_MODE   + driverId);
    }

    // ─── Find nearest drivers for LOGISTICS order ─────
    public List<Long> findNearestPackageDrivers(
            double lat, double lng, double radiusKm) {
        return searchNearby(
            GEO_KEY_PACKAGE, lat, lng, radiusKm,
            RAW_CANDIDATE_LIMIT, RESULT_LIMIT);
    }

    // ─── Find nearest drivers for MOBILITY order ──────
    // The caller narrows these down by vehicle, so it sets the limit.
    public List<Long> findNearestPeopleDrivers(
            double lat, double lng, double radiusKm, int limit) {
        return searchNearby(
            GEO_KEY_PEOPLE, lat, lng, radiusKm, limit, limit);
    }

    // ─── Core GeoSearch logic (Spring Data Redis 3.x) ─
    //
    // FIX (review 2026-11-01): Redis GEO entries have no per-member
    // TTL — only DRIVER_STATUS (set in driverOnline/updateLocation)
    // expires after presenceMinutes of inactivity. A driver whose app
    // crashes or loses network without calling driverOffline leaves
    // a GPS entry that stays matchable here FOREVER, even though
    // isDriverOnline() correctly reports them offline. Dispatch would
    // keep assigning new orders to a driver who will never see them.
    // Fetching a wider raw candidate set (30, not just the final 10)
    // before filtering keeps real dispatch quality up even when
    // several of the nearest candidates turn out to be stale.
    private static final int RAW_CANDIDATE_LIMIT = 30;
    private static final int RESULT_LIMIT = 10;

    private List<Long> searchNearby(
            String geoKey,
            double lat, double lng,
            double radiusKm,
            int rawLimit, int resultLimit) {

        List<Long> driverIds = new ArrayList<>();

        try {
            GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                geoOps().search(
                    geoKey,
                    GeoReference.fromCoordinate(
                        new Point(lng, lat)),
                    new Distance(radiusKm, Metrics.KILOMETERS),
                    RedisGeoCommands.GeoSearchCommandArgs
                        .newGeoSearchArgs()
                        .includeDistance()
                        .sortAscending()
                        .limit(rawLimit)
                );

            if (results != null) {
                for (var result : results.getContent()) {
                    if (driverIds.size() >= resultLimit) break;

                    RedisGeoCommands.GeoLocation<String> location =
                        result.getContent();
                    if (location.getName() == null) continue;

                    Long driverId = Long.parseLong(location.getName());

                    // Stale geoset entry — the driver's status key
                    // expired (crash/disconnect without a clean
                    // goOffline), so this coordinate can't be trusted.
                    // Skip rather than dispatch to a driver who will
                    // never receive the order.
                    if (!isDriverOnline(driverId)) continue;

                    driverIds.add(driverId);
                }
            }

        } catch (Exception e) {
            log.error("GeoSearch error: {}", e.getMessage());
        }

        return driverIds;
    }

    // ─── Check if driver is online ────────────────────
    public boolean isDriverOnline(Long driverId) {
        return Boolean.TRUE.equals(
            redisTemplate.hasKey(DRIVER_STATUS + driverId));
    }

    // ─── Get driver current mode ──────────────────────
    public String getDriverMode(Long driverId) {
        Object mode = redisTemplate.opsForValue()
            .get(DRIVER_MODE + driverId);
        return mode != null ? mode.toString() : null;
    }
}