package com.faster.backend.service;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.client.MockServerRestTemplateCustomizer;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;

import com.faster.backend.service.RoutingService.Place;
import com.faster.backend.service.RoutingService.Way;

class RoutingServiceTest {

    private static final Place STORE = new Place(33.898, 35.569);
    private static final Place HOME = new Place(33.8886, 35.523);

    private final MockServerRestTemplateCustomizer customizer =
            new MockServerRestTemplateCustomizer();
    private final RoutingService routing = new RoutingService(
            new RestTemplateBuilder(customizer), "http://osrm:5000", 1.5);
    private final MockRestServiceServer osrm = customizer.getServer();

    @Test
    void aWayHasItsShapeLengthAndTimeWithTraffic() {
        // Longitude first, as OSRM wants it.
        osrm.expect(once(), requestTo(containsString(
                "/route/v1/driving/35.569000,33.898000;35.523000,33.888600?")))
                .andRespond(withSuccess("""
                        {"code":"Ok","routes":[{"geometry":"abc","distance":5120.4,"duration":400}]}""",
                        MediaType.APPLICATION_JSON));

        assertEquals(Optional.of(new Way("abc", 5120, 600)), routing.way(STORE, HOME));
    }

    @Test
    void drivingTimesKeepTheOrderAndMarkPlacesWithNoRoad() {
        osrm.expect(once(), requestTo(containsString("sources=0;1&destinations=2")))
                .andRespond(withSuccess("{\"code\":\"Ok\",\"durations\":[[100],[null]]}",
                        MediaType.APPLICATION_JSON));

        assertEquals(Optional.of(List.of(150.0, Double.POSITIVE_INFINITY)),
                routing.secondsTo(HOME, List.of(STORE, STORE)));
    }

    @Test
    void aPlaceWithNoRoadDoesNotStopTheNextQuestion() {
        osrm.expect(once(), requestTo(containsString("/route/")))
                .andRespond(withBadRequest().body("{\"code\":\"NoSegment\"}"));
        osrm.expect(once(), requestTo(containsString("/route/")))
                .andRespond(withSuccess("{\"routes\":[{\"geometry\":\"x\"}]}",
                        MediaType.APPLICATION_JSON));

        assertEquals(Optional.empty(), routing.way(STORE, HOME));
        assertEquals(Optional.of(new Way("x", 0, 0)), routing.way(STORE, HOME));
    }

    @Test
    void whileTheServerIsDownItIsNotAskedAgain() {
        osrm.expect(once(), requestTo(containsString("/route/"))).andRespond(withServerError());

        assertEquals(Optional.empty(), routing.way(STORE, HOME));
        assertEquals(Optional.empty(), routing.way(STORE, HOME));
        osrm.verify();
    }

    @Test
    void withoutAServerThereAreNoRoadRoutes() {
        RoutingService off = new RoutingService(new RestTemplateBuilder(), " ", 1.3);
        assertEquals(Optional.empty(), off.way(STORE, HOME));
    }
}
