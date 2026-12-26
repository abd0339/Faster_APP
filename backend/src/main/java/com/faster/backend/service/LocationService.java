package com.faster.backend.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Where online drivers are, kept only in Redis so that matching an order to
 * drivers never touches the database.
 *
 * <ul>
 * <li>{@code drivers:geo:PACKAGE} / {@code drivers:geo:PEOPLE}: geo sets of
 * online drivers (a HYBRID driver is in both).
 * <li>{@code driver:state:{id}}: hash with mode, vehicle, debt, since, lat,
 * lng and updatedAt. It expires {@code dispatch.presence-seconds} after the last GPS
 * update, which is what "online" means.
 * <li>{@code driver:busy:{id}}: the order a driver is working on. Busy
 * drivers get no new offers.
 * <li>{@code driver:live:{id}}: the order a driver is carrying. Only while it
 * exists are their GPS updates passed on to that order's customer.
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LocationService {

    public enum Pool { PACKAGE, PEOPLE }

    /** Where a driver was, and when they said so. */
    public record Position(double lat, double lng, Instant at) {
    }

    /** A driver near a pickup, with what matching needs to know. */
    public record Candidate(long driverId, double distanceKm, double lat, double lng,
            String vehicleType, BigDecimal debt, Instant onlineSince) {
    }

    static final String GEO_PREFIX = "drivers:geo:";
    static final String STATE_PREFIX = "driver:state:";
    static final String BUSY_PREFIX = "driver:busy:";
    static final String LIVE_PREFIX = "driver:live:";
    private static final Duration BUSY_TTL = Duration.ofHours(12);

    // Changes the debt only while the driver is online: a plain HSET on an
    // expired hash would bring it back with no expiry, online forever.
    private static final DefaultRedisScript<Long> SET_DEBT_IF_ONLINE =
            new DefaultRedisScript<>(
                    "if redis.call('EXISTS', KEYS[1]) == 1 then "
                            + "redis.call('HSET', KEYS[1], 'debt', ARGV[1]) return 1 "
                            + "end return 0",
                    Long.class);

    private final StringRedisTemplate redis;

    // Long enough for a phone that just locked its screen (the app sends GPS
    // at least once a minute while open), short enough that offers go to
    // drivers who are really around.
    @Value("${dispatch.presence-seconds:120}")
    private long presenceSeconds = 120;

    // ─── Driver goes online ───────────────────────────
    public void driverOnline(Long driverId, double lat, double lng, String mode,
            String vehicleType, BigDecimal debt) {
        String upperMode = mode.toUpperCase();
        List<Pool> pools = poolsFor(upperMode);
        String member = driverId.toString();
        Map<String, String> state = new HashMap<>();
        state.put("mode", upperMode);
        state.put("vehicle", vehicleType == null ? "" : vehicleType.trim().toUpperCase());
        state.put("debt", (debt == null ? BigDecimal.ZERO : debt).toPlainString());
        state.put("since", Long.toString(System.currentTimeMillis()));
        putPosition(state, lat, lng);

        pipeline(ops -> {
            for (Pool pool : Pool.values()) {
                if (pools.contains(pool)) {
                    ops.opsForGeo().add(GEO_PREFIX + pool, new Point(lng, lat), member);
                } else {
                    ops.opsForGeo().remove(GEO_PREFIX + pool, member);
                }
            }
            ops.opsForHash().putAll(STATE_PREFIX + member, state);
            ops.expire(STATE_PREFIX + member, Duration.ofSeconds(presenceSeconds));
        });
    }

    // ─── GPS update ───────────────────────────────────
    // False when the driver is not online (presence expired, Redis
    // restarted): DriverService then restores them from the database.
    public boolean updateLocation(Long driverId, double lat, double lng) {
        String member = driverId.toString();
        Object mode = redis.opsForHash().get(STATE_PREFIX + member, "mode");
        if (mode == null) {
            return false;
        }
        List<Pool> pools = poolsFor(mode.toString());
        Map<String, String> position = new HashMap<>();
        putPosition(position, lat, lng);

        pipeline(ops -> {
            for (Pool pool : pools) {
                ops.opsForGeo().add(GEO_PREFIX + pool, new Point(lng, lat), member);
            }
            ops.opsForHash().putAll(STATE_PREFIX + member, position);
            ops.expire(STATE_PREFIX + member, Duration.ofSeconds(presenceSeconds));
        });
        return true;
    }

    // ─── Driver goes offline ──────────────────────────
    public void driverOffline(Long driverId) {
        String member = driverId.toString();
        pipeline(ops -> {
            for (Pool pool : Pool.values()) {
                ops.opsForGeo().remove(GEO_PREFIX + pool, member);
            }
            ops.delete(STATE_PREFIX + member);
        });
    }

    public boolean isDriverOnline(Long driverId) {
        return Boolean.TRUE.equals(redis.hasKey(STATE_PREFIX + driverId));
    }

    public String getDriverMode(Long driverId) {
        Object mode = redis.opsForHash().get(STATE_PREFIX + driverId, "mode");
        return mode != null ? mode.toString() : null;
    }

    /** Keeps the debt used for matching in step with the ledger. */
    public void updateDebt(Long driverId, BigDecimal debt) {
        redis.execute(SET_DEBT_IF_ONLINE, List.of(STATE_PREFIX + driverId),
                (debt == null ? BigDecimal.ZERO : debt).toPlainString());
    }

    public void markBusy(Long driverId, Long orderId) {
        redis.opsForValue().set(BUSY_PREFIX + driverId, orderId.toString(), BUSY_TTL);
    }

    /** The order is over: the driver is free, and no longer on its map. */
    public void clearBusy(Long driverId) {
        redis.delete(List.of(BUSY_PREFIX + driverId, LIVE_PREFIX + driverId));
    }

    // ─── Live map ─────────────────────────────────────
    public void startLive(Long driverId, Long orderId) {
        redis.opsForValue().set(LIVE_PREFIX + driverId, orderId.toString(), BUSY_TTL);
    }

    /** The order whose customer may see this driver now, or null. */
    public Long liveOrder(Long driverId) {
        return parseId(redis.opsForValue().get(LIVE_PREFIX + driverId));
    }

    /** Empty when the driver has not been heard from for a while. */
    public Optional<Position> lastPosition(Long driverId) {
        List<Object> state = redis.opsForHash().multiGet(
                STATE_PREFIX + driverId, List.of("lat", "lng", "updatedAt"));
        if (state.contains(null)) {
            return Optional.empty();
        }
        return Optional.of(new Position(
                Double.parseDouble(state.get(0).toString()),
                Double.parseDouble(state.get(1).toString()),
                Instant.ofEpochSecond(Long.parseLong(state.get(2).toString()))));
    }

    // ─── Nearby drivers ───────────────────────────────
    // The nearest suitable drivers, nearest first. Busy and unsuitable ones are
    // left out while searching: with a fixed number read first, 25 busy drivers
    // around a shop hid the free one behind them. Read in steps that get four
    // times bigger, until enough are found or nobody is left in the radius.
    // Usually the first step is enough: two round trips to Redis.
    public List<Candidate> findCandidates(Pool pool, double lat, double lng,
            double radiusKm, int firstStep, int wanted, Predicate<Candidate> suitable) {
        List<Candidate> candidates = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int limit = firstStep;; limit *= 4) {
            List<GeoResult<RedisGeoCommands.GeoLocation<String>>> found =
                    nearest(pool, lat, lng, radiusKm, limit);
            List<GeoResult<RedisGeoCommands.GeoLocation<String>>> unseen = found.stream()
                    .filter(result -> seen.add(result.getContent().getName()))
                    .toList();
            freeDrivers(unseen).stream().filter(suitable).forEach(candidates::add);
            if (candidates.size() >= wanted || found.size() < limit) {
                return candidates;
            }
        }
    }

    // One GEOSEARCH, O(log N + M) for N drivers in the set and M inside the
    // radius.
    private List<GeoResult<RedisGeoCommands.GeoLocation<String>>> nearest(
            Pool pool, double lat, double lng, double radiusKm, int limit) {
        try {
            GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().search(
                    GEO_PREFIX + pool,
                    GeoReference.fromCoordinate(new Point(lng, lat)),
                    new Distance(radiusKm, Metrics.KILOMETERS),
                    RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                            .includeDistance()
                            .includeCoordinates()
                            .sortAscending()
                            .limit(limit));
            return results == null ? List.of() : results.getContent();
        } catch (DataAccessException e) {
            log.error("Driver search failed: {}", e.getMessage());
            return List.of();
        }
    }

    // One pipelined round trip for all state hashes and busy flags. Drivers
    // whose state hash has expired are removed from the geo sets on the way.
    private List<Candidate> freeDrivers(List<GeoResult<RedisGeoCommands.GeoLocation<String>>> found) {
        if (found.isEmpty()) {
            return List.of();
        }

        List<String> members = new ArrayList<>();
        List<Double> distances = new ArrayList<>();
        List<Point> points = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> result : found) {
            members.add(result.getContent().getName());
            distances.add(result.getDistance() == null ? 0 : result.getDistance().getValue());
            points.add(result.getContent().getPoint());
        }

        List<Object> lookups = redis.executePipelined(new SessionCallback<Object>() {
            @Override
            @SuppressWarnings({"unchecked", "rawtypes"})
            public Object execute(RedisOperations operations) throws DataAccessException {
                RedisOperations<String, String> ops = operations;
                for (String member : members) {
                    ops.opsForHash().multiGet(STATE_PREFIX + member, List.of("vehicle", "debt", "since"));
                    ops.hasKey(BUSY_PREFIX + member);
                }
                return null;
            }
        });

        List<Candidate> candidates = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        for (int i = 0; i < members.size(); i++) {
            String member = members.get(i);
            List<?> state = (List<?>) lookups.get(2 * i);
            boolean busy = Boolean.TRUE.equals(lookups.get(2 * i + 1));
            Long driverId = parseId(member);
            if (driverId == null || state == null || state.get(0) == null) {
                stale.add(member);
                continue;
            }
            if (busy) {
                continue;
            }
            candidates.add(new Candidate(driverId, distances.get(i),
                    points.get(i).getY(), points.get(i).getX(),
                    state.get(0).toString(), parseDebt(state.get(1)),
                    parseTime(state.get(2))));
        }
        if (!stale.isEmpty()) {
            pipeline(ops -> {
                for (Pool each : Pool.values()) {
                    ops.opsForGeo().remove(GEO_PREFIX + each, stale.toArray(new String[0]));
                }
            });
        }
        return candidates;
    }

    // ─── Helpers ──────────────────────────────────────
    private static List<Pool> poolsFor(String mode) {
        return switch (mode.toUpperCase()) {
            case "PACKAGE" -> List.of(Pool.PACKAGE);
            case "PEOPLE" -> List.of(Pool.PEOPLE);
            case "HYBRID" -> List.of(Pool.PACKAGE, Pool.PEOPLE);
            default -> List.of();
        };
    }

    private static void putPosition(Map<String, String> state, double lat, double lng) {
        state.put("lat", Double.toString(lat));
        state.put("lng", Double.toString(lng));
        state.put("updatedAt", Long.toString(Instant.now().getEpochSecond()));
    }

    private static Long parseId(String member) {
        try {
            return member == null ? null : Long.parseLong(member);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal parseDebt(Object value) {
        try {
            return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString());
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    // Unknown (a driver already online before a deploy) counts as long ago.
    private static Instant parseTime(Object millis) {
        try {
            return millis == null ? Instant.EPOCH
                    : Instant.ofEpochMilli(Long.parseLong(millis.toString()));
        } catch (NumberFormatException e) {
            return Instant.EPOCH;
        }
    }

    private interface Commands {
        void run(RedisOperations<String, String> ops);
    }

    // Sends all the commands in one round trip.
    private void pipeline(Commands commands) {
        redis.executePipelined(new SessionCallback<Object>() {
            @Override
            @SuppressWarnings({"unchecked", "rawtypes"})
            public Object execute(RedisOperations operations) throws DataAccessException {
                commands.run(operations);
                return null;
            }
        });
    }
}
