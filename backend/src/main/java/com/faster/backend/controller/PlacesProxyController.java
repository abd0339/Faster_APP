package com.faster.backend.controller;

import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.PlacesRateLimitService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.RequestEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PlacesProxyController .
 *
 * The Google Places API key used to be shipped inside the Flutter
 * bundle (read from dotenv at runtime and passed into the search
 * widget). Anything in a web bundle is public: the key was readable
 * by anyone who opened DevTools, and usable to run up charges on
 * this project's Google billing account.
 *
 * Now Flutter calls THIS endpoint, and the server calls Google with
 * the key held server-side. The key never leaves the server, so it
 * cannot be extracted from the app at all.
 *
 * Authenticated on purpose: only signed-in users can search
 * addresses, so a scraper can't burn quota anonymously. In Google
 * Cloud the key is limited to this server's IP address and to
 * "Places API (New)".
 *
 * The answers keep the names of Google's older Places API, because
 * the apps that are already installed read them.
 */
@Slf4j
@RestController
@RequestMapping("/api/places")
@RequiredArgsConstructor
public class PlacesProxyController {

    private final RestTemplate restTemplate;
    private final PlacesRateLimitService placesRateLimitService;
    private final AuthenticatedUserResolver authResolver;

    @Value("${google.places.api-key:}")
    private String placesApiKey;

    private static final String AUTOCOMPLETE_URL =
            "https://places.googleapis.com/v1/places:autocomplete";
    private static final String DETAILS_URL =
            "https://places.googleapis.com/v1/places/{id}";
    // Only what the app uses: more fields put a call in a dearer price group.
    private static final String DETAILS_FIELDS = "location,formattedAddress";
    private static final String KEY_HEADER = "X-Goog-Api-Key";
    private static final Pattern REASON = Pattern.compile("\"reason\"\\s*:\\s*\"([A-Z_]+)\"");

    // §2.3 fix — below this, Google returns nothing useful anyway
    // and every call is billable; above this, it's not a real
    // address search anymore. Below MIN returns a Google-shaped
    // ZERO_RESULTS response so the existing Flutter parsing needs
    // no special case.
    private static final int MIN_INPUT_LENGTH = 3;
    private static final int MAX_INPUT_LENGTH = 200;

    // ─────────────────────────────────────────────────
    // GET /api/places/autocomplete?input=...
    // ─────────────────────────────────────────────────
    @GetMapping("/autocomplete")
    public ResponseEntity<?> autocomplete(
            @RequestParam String input,
            @RequestParam(required = false) String language,
            Authentication auth) {

        Optional<ResponseEntity<?>> rejected = checkRateLimitAndApiKey(
                auth, "Address search is temporarily unavailable");
        if (rejected.isPresent()) {
            return rejected.get();
        }

        if (input == null || input.trim().length() < MIN_INPUT_LENGTH) {
            // Google-shaped response — no special case needed on
            // the Flutter side, and no billable call made.
            return ResponseEntity.ok(Map.of(
                    "predictions", List.of(),
                    "status", "ZERO_RESULTS"));
        }

        if (input.length() > MAX_INPUT_LENGTH) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "error",
                    "message", "Search text is too long"));
        }

        return askGoogle(RequestEntity.post(URI.create(AUTOCOMPLETE_URL))
                        .header(KEY_HEADER, placesApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of(
                                "input", input,
                                "includedRegionCodes", List.of("lb"),
                                "languageCode", language != null ? language : "en")),
                PlacesProxyController::predictions,
                "Address search failed. Please try again.");
    }

    // ─────────────────────────────────────────────────
    // GET /api/places/details?placeId=...
    // ─────────────────────────────────────────────────
    @GetMapping("/details")
    public ResponseEntity<?> details(
            @RequestParam String placeId,
            Authentication auth) {

        Optional<ResponseEntity<?>> rejected = checkRateLimitAndApiKey(
                auth, "Address lookup is temporarily unavailable");
        if (rejected.isPresent()) {
            return rejected.get();
        }

        // encode() first, so nothing in the id can lead to another address.
        URI uri = UriComponentsBuilder.fromUriString(DETAILS_URL)
                .encode().buildAndExpand(placeId).toUri();
        return askGoogle(RequestEntity.get(uri)
                        .header(KEY_HEADER, placesApiKey)
                        .header("X-Goog-FieldMask", DETAILS_FIELDS)
                        .build(),
                PlacesProxyController::place,
                "Address lookup failed. Please try again.");
    }

    // FIX: autocomplete and details each independently repeated this
    // same boilerplate (rate-limit check, API-key-configured check, the
    // actual Google call, and the try/catch mapping any failure to a
    // clean 502) — a change to any of those (e.g. the rate-limit call,
    // or the unavailable/failed status-code policy) had to be applied
    // to both by hand. Split into two shared steps rather than one,
    // since autocomplete's own input-length checks must still run
    // between them (after the rate-limit/API-key check, before the
    // actual call) exactly as they did before this was deduplicated.
    private Optional<ResponseEntity<?>> checkRateLimitAndApiKey(
            Authentication auth, String unavailableMessage) {

        placesRateLimitService.checkAndRecord(authResolver.resolveIdOrNull(auth));

        if (placesApiKey.isBlank()) {
            log.error("google.places.api-key is not configured — "
                    + "address search will not work");
            return Optional.of(ResponseEntity.status(503).body(Map.of(
                    "status", "error",
                    "message", unavailableMessage)));
        }
        return Optional.empty();
    }

    private ResponseEntity<?> askGoogle(RequestEntity<?> question,
            Function<JsonNode, Map<String, Object>> toOldNames, String failureMessage) {
        try {
            JsonNode answer = restTemplate.exchange(question, JsonNode.class).getBody();
            return ResponseEntity.ok(toOldNames.apply(answer));
        } catch (Exception e) {
            // Without the message: it can hold the key and people's places.
            log.error("Places call failed: {}", e instanceof RestClientResponseException refused
                    ? refused.getStatusCode().value() + " " + reason(refused)
                    : e.getClass().getSimpleName());
            return ResponseEntity.status(502).body(Map.of(
                    "status", "error",
                    "message", failureMessage));
        }
    }

    // For example API_KEY_IP_ADDRESS_BLOCKED or SERVICE_DISABLED.
    private static String reason(RestClientResponseException refused) {
        Matcher reason = REASON.matcher(refused.getResponseBodyAsString());
        return reason.find() ? reason.group(1) : "without a reason";
    }

    private static Map<String, Object> predictions(JsonNode answer) {
        List<Map<String, Object>> found = new ArrayList<>();
        for (JsonNode suggestion : answer.path("suggestions")) {
            JsonNode place = suggestion.path("placePrediction");
            String id = place.path("placeId").asString("");
            if (id.isEmpty()) {
                continue;
            }
            String text = place.path("text").path("text").asString("");
            JsonNode parts = place.path("structuredFormat");
            found.add(Map.of(
                    "description", text,
                    "place_id", id,
                    "structured_formatting", Map.of(
                            "main_text", parts.path("mainText").path("text").asString(text),
                            "secondary_text", parts.path("secondaryText").path("text").asString(""))));
        }
        return Map.of("predictions", found, "status", found.isEmpty() ? "ZERO_RESULTS" : "OK");
    }

    private static Map<String, Object> place(JsonNode answer) {
        JsonNode lat = answer.path("location").path("latitude");
        JsonNode lng = answer.path("location").path("longitude");
        if (!lat.isNumber() || !lng.isNumber()) {
            return Map.of("status", "NOT_FOUND");
        }
        return Map.of("status", "OK", "result", Map.of(
                "formatted_address", answer.path("formattedAddress").asString(""),
                "geometry", Map.of("location",
                        Map.of("lat", lat.asDouble(), "lng", lng.asDouble()))));
    }
}
