package com.faster.backend.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.PlacesRateLimitService;

// The app that is already on people's phones reads the answers of Google's
// older service, so the newer one must be told in the same words.
@ExtendWith(OutputCaptureExtension.class)
class PlacesProxyControllerTest {

    private static final String SEARCH = "https://places.googleapis.com/v1/places:autocomplete";
    private static final String KEY = "test-key";

    private final RestTemplate http = new RestTemplate();
    private final MockRestServiceServer google = MockRestServiceServer.createServer(http);
    private final PlacesProxyController places = new PlacesProxyController(
            http, mock(PlacesRateLimitService.class), mock(AuthenticatedUserResolver.class));

    @BeforeEach
    void setKey() {
        ReflectionTestUtils.setField(places, "placesApiKey", KEY);
    }

    @Test
    void aSearchAsksForLebanonAndKeepsTheKeyOutOfTheAddress() {
        google.expect(requestTo(SEARCH)).andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Goog-Api-Key", KEY))
                .andExpect(jsonPath("$.input").value("Rue 5 & 6 {b}"))
                .andExpect(jsonPath("$.includedRegionCodes[0]").value("lb"))
                .andExpect(jsonPath("$.languageCode").value("en"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertEquals(Map.of("predictions", List.of(), "status", "ZERO_RESULTS"),
                body(places.autocomplete("Rue 5 & 6 {b}", null, null)));
        google.verify();
    }

    @Test
    void foundPlacesHaveTheNamesTheAppReads() {
        google.expect(requestTo(SEARCH)).andRespond(withSuccess("""
                {"suggestions":[
                  {"placePrediction":{"place":"places/h1","placeId":"h1",
                    "text":{"text":"Hamra, Beirut, Lebanon","matches":[{"endOffset":5}]},
                    "structuredFormat":{"mainText":{"text":"Hamra"},
                      "secondaryText":{"text":"Beirut, Lebanon"}}}},
                  {"queryPrediction":{"text":{"text":"hamra cafes"}}},
                  {"placePrediction":{"placeId":"h2","text":{"text":"Hamra Street"}}}]}""",
                MediaType.APPLICATION_JSON));

        assertEquals(Map.of("status", "OK", "predictions", List.of(
                        Map.of("description", "Hamra, Beirut, Lebanon", "place_id", "h1",
                                "structured_formatting", Map.of("main_text", "Hamra",
                                        "secondary_text", "Beirut, Lebanon")),
                        Map.of("description", "Hamra Street", "place_id", "h2",
                                "structured_formatting", Map.of("main_text", "Hamra Street",
                                        "secondary_text", "")))),
                body(places.autocomplete("Hamra", null, null)));
    }

    @Test
    void aChosenPlaceHasItsPointAndAsksOnlyForTheCheapFields() {
        google.expect(requestTo("https://places.googleapis.com/v1/places/h1"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Goog-Api-Key", KEY))
                .andExpect(header("X-Goog-FieldMask", "location,formattedAddress"))
                .andRespond(withSuccess("""
                        {"formattedAddress":"Hamra, Beirut, Lebanon",
                         "location":{"latitude":33.8959,"longitude":35.4797}}""",
                        MediaType.APPLICATION_JSON));

        assertEquals(Map.of("status", "OK", "result", Map.of(
                        "formatted_address", "Hamra, Beirut, Lebanon",
                        "geometry", Map.of("location", Map.of("lat", 33.8959, "lng", 35.4797)))),
                body(places.details("h1", null)));
        google.verify();
    }

    @Test
    void aPlaceWithoutAPointIsNotGivenOne() {
        google.expect(requestTo("https://places.googleapis.com/v1/places/h1"))
                .andRespond(withSuccess("{\"formattedAddress\":\"Hamra\"}", MediaType.APPLICATION_JSON));

        assertEquals(Map.of("status", "NOT_FOUND"), body(places.details("h1", null)));
    }

    @Test
    void aPlaceIdCannotChangeWhichServiceIsAsked() {
        google.expect(requestTo("https://places.googleapis.com/v1/places/..%2Fa%3Fkey%3D1%26%7Bb%7D"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertEquals(HttpStatus.BAD_GATEWAY, places.details("../a?key=1&{b}", null).getStatusCode());
        google.verify();
    }

    @Test
    void theLogTellsWhyGoogleRefusedButNotTheKeyOrTheSearch(CapturedOutput log) {
        google.expect(requestTo(SEARCH)).andRespond(withStatus(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON).body("""
                        {"error":{"code":403,"message":"Consumer 'api_key:test-key' is blocked",
                          "status":"PERMISSION_DENIED","details":[
                          {"reason":"API_KEY_IP_ADDRESS_BLOCKED","domain":"googleapis.com"}]}}"""));

        assertEquals(HttpStatus.BAD_GATEWAY,
                places.autocomplete("My home street", null, null).getStatusCode());
        assertTrue(log.getAll().contains("403 API_KEY_IP_ADDRESS_BLOCKED"), log.getAll());
        assertFalse(log.getAll().contains(KEY));
        assertFalse(log.getAll().contains("My home street"));
    }

    @Test
    void withoutAKeyOrWithAShortTextGoogleIsNotAsked() {
        assertEquals(HttpStatus.OK, places.autocomplete("Ha", null, null).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                places.autocomplete("a".repeat(201), null, null).getStatusCode());
        ReflectionTestUtils.setField(places, "placesApiKey", "");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                places.autocomplete("Hamra", null, null).getStatusCode());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, places.details("h1", null).getStatusCode());
        google.verify();
    }

    private static Object body(ResponseEntity<?> answer) {
        assertEquals(HttpStatus.OK, answer.getStatusCode());
        return answer.getBody();
    }
}
