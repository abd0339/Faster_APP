package com.faster.backend.dto;

import jakarta.validation.constraints.Size;

import lombok.Data;

/**
 * Body for POST /api/orders/{orderId}/feedback
 *
 * Every field is optional/nullable EXCEPT: if driverThumbsUp
 * is explicitly false, negativeNote becomes required (checked
 * in OrderFeedbackService, not here, since the requirement is
 * conditional). Sending an entirely empty body is valid and
 * matches the customer tapping "Skip" — nothing gets stored
 * in that case, see FeedbackController.
 */
@Data
public class OrderFeedbackRequest {

    // null = customer skipped the thumbs up/down entirely
    private Boolean driverThumbsUp;

    // Required only when driverThumbsUp == false
    @Size(max = 1000, message = "Note is too long (1000 characters max)")
    private String negativeNote;

    // 1-5, or null if the customer skipped this specific rating
    private Integer driverStars;

    // 1-5, or null if the customer skipped this specific rating
    private Integer merchantStars;

    // Public words about the store. Only together with its stars.
    @Size(max = 500, message = "Your review is too long (500 characters max)")
    private String storeReview;
}
