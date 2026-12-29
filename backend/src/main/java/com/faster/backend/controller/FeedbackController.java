package com.faster.backend.controller;

import com.faster.backend.dto.DriverReviewRequest;
import com.faster.backend.dto.OrderFeedbackRequest;
import com.faster.backend.dto.StoreReviewStepRequest;
import com.faster.backend.entity.OrderFeedback;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.OrderFeedbackService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class FeedbackController {

    private final OrderFeedbackService feedbackService;
    private final AuthenticatedUserResolver authResolver;

    // ─────────────────────────────────────────────────
    // POST /api/orders/{orderId}/feedback
    // Customer submits feedback right after delivery is
    // confirmed. Every field is optional — sending an empty
    // body is exactly what happens when the customer taps
    // "Skip" (Flutter just doesn't call this endpoint at all
    // in that case — see the tracking screen).
    // ─────────────────────────────────────────────────
    @PostMapping("/api/orders/{orderId}/feedback")
    public ResponseEntity<?> submitFeedback(
            @PathVariable Long orderId,
            @jakarta.validation.Valid @RequestBody OrderFeedbackRequest req,
            Authentication auth) {

        Long customerId = authResolver.resolveId(auth);

        OrderFeedback feedback = feedbackService.submitFeedback(
                orderId,
                customerId,
                req.getDriverThumbsUp(),
                req.getNegativeNote(),
                req.getDriverStars(),
                req.getMerchantStars(),
                req.getStoreReview());

        return ResponseEntity.ok(Map.of(
                "message", "Thank you for your feedback!",
                "feedbackId", feedback.getId()));
    }

    // ─────────────────────────────────────────────────
    // POST /api/orders/{orderId}/reviews/store and .../driver
    // The two steps after a delivery. No stars = skipped.
    // ─────────────────────────────────────────────────
    @PostMapping("/api/orders/{orderId}/reviews/store")
    public Map<String, Object> reviewStore(@PathVariable Long orderId,
            @jakarta.validation.Valid @RequestBody StoreReviewStepRequest request, Authentication auth) {
        feedbackService.reviewStore(orderId, authResolver.resolveId(auth),
                request.stars(), request.text());
        return Map.of("message", "Thank you for your review!");
    }

    @PostMapping("/api/orders/{orderId}/reviews/driver")
    public Map<String, Object> reviewDriver(@PathVariable Long orderId,
            @jakarta.validation.Valid @RequestBody DriverReviewRequest request, Authentication auth) {
        feedbackService.reviewDriver(orderId, authResolver.resolveId(auth),
                request.stars(), request.tags(), request.note());
        return Map.of("message", "Thank you for your review!");
    }

    // ─────────────────────────────────────────────────
    // GET /api/driver/rating — driver views their own
    // average rating (already-authenticated driver)
    // ─────────────────────────────────────────────────
    @GetMapping("/api/driver/rating")
    public ResponseEntity<?> getOwnDriverRating(Authentication auth) {
        Long driverId = authResolver.resolveId(auth);
        return ResponseEntity.ok(
                feedbackService.getDriverRatingSummary(driverId));
    }
}