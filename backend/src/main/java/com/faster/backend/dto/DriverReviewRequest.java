package com.faster.backend.dto;

import java.util.Set;

import com.faster.backend.entity.DriverTag;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** No stars: the customer skipped it. */
public record DriverReviewRequest(
        @Min(value = 1, message = "Choose 1 to 5 stars")
        @Max(value = 5, message = "Choose 1 to 5 stars")
        Integer stars,
        Set<DriverTag> tags,
        @Size(max = 1000, message = "Your note is too long (1000 characters max)")
        String note) {
}
