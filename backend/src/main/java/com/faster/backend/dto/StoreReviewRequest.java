package com.faster.backend.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class StoreReviewRequest {

    @NotNull(message = "Choose 1 to 5 stars")
    @Min(value = 1, message = "Choose 1 to 5 stars")
    @Max(value = 5, message = "Choose 1 to 5 stars")
    private Integer stars;

    @Size(max = 500, message = "Your review is too long (500 characters max)")
    private String text;
}
