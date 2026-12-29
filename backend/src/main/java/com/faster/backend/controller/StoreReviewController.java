package com.faster.backend.controller;

import com.faster.backend.dto.StoreReviewRequest;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.StoreReviewService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** For signed-in users. Reading reviews is public: PublicMenuController. */
@RestController
@RequestMapping("/api/store-reviews")
@RequiredArgsConstructor
public class StoreReviewController {

    private final StoreReviewService reviewService;
    private final AuthenticatedUserResolver authResolver;

    @GetMapping("/store/{storeId}/allowed")
    public Map<String, Object> allowed(@PathVariable Long storeId, Authentication auth) {
        return Map.of("canReview",
                reviewService.canReview(storeId, authResolver.resolveId(auth)));
    }

    @PostMapping("/store/{storeId}")
    public Map<String, Object> write(@PathVariable Long storeId,
            @Valid @RequestBody StoreReviewRequest request, Authentication auth) {
        reviewService.write(storeId, authResolver.resolveId(auth),
                request.getStars(), request.getText());
        return Map.of("message", "Thank you for your review!");
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> removeOwn(@PathVariable Long id, Authentication auth) {
        reviewService.removeOwn(id, authResolver.resolveId(auth));
        return Map.of("message", "Your review was removed");
    }

    @PostMapping("/{id}/report")
    public Map<String, Object> report(@PathVariable Long id, Authentication auth) {
        reviewService.report(id, authResolver.resolveId(auth));
        return Map.of("message", "Thank you. We will look at this review.");
    }
}
