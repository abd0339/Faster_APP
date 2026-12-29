package com.faster.backend.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** No stars: the customer skipped it. */
public record StoreReviewStepRequest(
        @Min(value = 1, message = "Choose 1 to 5 stars")
        @Max(value = 5, message = "Choose 1 to 5 stars")
        Integer stars,
        @Size(max = 500, message = "Your review is too long (500 characters max)")
        String text) {
}
