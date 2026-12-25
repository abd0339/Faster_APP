package com.faster.backend.controller;

import com.faster.backend.service.TripService;
import com.faster.backend.security.AuthenticatedUserResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class TripController {

    private final TripService tripService;
    private final AuthenticatedUserResolver authResolver;

    // The road still ahead of the driver, for the driver and the customer of
    // this order. No legs means: draw straight lines.
    @GetMapping("/api/orders/{orderId}/route")
    public Map<String, List<TripService.Leg>> getRoute(
            @PathVariable Long orderId, Authentication auth) {
        return Map.of("legs", tripService.legsAhead(
                orderId, authResolver.resolve(auth).getId()));
    }
}
