package com.faster.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Ways along real roads, from our own OSRM server (see infra/osrm).
 *
 * <p>Always optional: with no server configured, or while it is down, the
 * answers are empty and callers fall back to straight lines. Orders must never
 * wait for it, so the timeouts are short and a failure pauses all calls for a
 * moment.
 */
@Slf4j
@Service
public class RoutingService {

    public record Place(double lat, double lng) {
    }

    /** {@code points} is an encoded polyline with 5 decimals. */
    public record Way(String points, long meters, long seconds) {
    }

    // A place further than this from any road (another country, the sea) has
    // no way to it, rather than a wrong one from the nearest road.
    private static final int MAX_METERS_TO_ROAD = 1000;
    private static final Duration PAUSE = Duration.ofSeconds(30);

    private final RestTemplate http;
    private final String url;
    private final double timeFactor;
    private volatile long pausedUntil;

    public RoutingService(RestTemplateBuilder builder,
            @Value("${routing.url:}") String url,
            @Value("${routing.time-factor:1.3}") double timeFactor) {
        this.http = builder
                .setConnectTimeout(Duration.ofMillis(500))
                .setReadTimeout(Duration.ofSeconds(2))
                .build();
        this.url = url.trim();
        this.timeFactor = timeFactor;
    }

    /** The fastest way by car. */
    public Optional<Way> way(Place from, Place to) {
        return ask("/route/v1/driving/" + path(List.of(from, to))
                + "?overview=full&geometries=polyline&radiuses="
                + MAX_METERS_TO_ROAD + ";" + MAX_METERS_TO_ROAD)
                .map(answer -> answer.path("routes").path(0))
                .filter(route -> route.path("geometry").isTextual())
                .map(route -> new Way(route.get("geometry").asText(),
                        Math.round(route.path("distance").asDouble()),
                        Math.round(route.path("duration").asDouble() * timeFactor)));
    }

    /**
     * Driving seconds from each place to {@code to}, in the same order.
     * Infinite where there is no way.
     */
    public Optional<List<Double>> secondsTo(Place to, List<Place> from) {
        List<Place> all = new ArrayList<>(from);
        all.add(to);
        String sources = IntStream.range(0, from.size())
                .mapToObj(Integer::toString).collect(Collectors.joining(";"));
        return ask("/table/v1/driving/" + path(all) + "?annotations=duration&sources="
                + sources + "&destinations=" + from.size())
                .map(answer -> answer.path("durations"))
                .filter(rows -> rows.size() == from.size())
                .map(rows -> {
                    List<Double> seconds = new ArrayList<>();
                    rows.forEach(row -> seconds.add(row.path(0).isNumber()
                            ? row.path(0).asDouble() * timeFactor
                            : Double.POSITIVE_INFINITY));
                    return seconds;
                });
    }

    private Optional<JsonNode> ask(String request) {
        if (url.isEmpty() || System.currentTimeMillis() < pausedUntil) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(
                    http.getForObject(URI.create(url + request), JsonNode.class));
        } catch (HttpClientErrorException e) {
            return Optional.empty(); // it works, but there is no such way
        } catch (RestClientException e) {
            pausedUntil = System.currentTimeMillis() + PAUSE.toMillis();
            // Without the message: it holds the address, with people's places.
            log.warn("Road routing is not answering ({}); straight lines for {} s",
                    e.getClass().getSimpleName(), PAUSE.toSeconds());
            return Optional.empty();
        }
    }

    private static String path(List<Place> places) {
        return places.stream()
                .map(p -> String.format(Locale.ROOT, "%.6f,%.6f", p.lng(), p.lat()))
                .collect(Collectors.joining(";"));
    }
}
