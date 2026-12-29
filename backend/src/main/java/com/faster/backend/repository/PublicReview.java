package com.faster.backend.repository;

import java.time.LocalDateTime;

public interface PublicReview {
    Long getId();

    Long getCustomerId();

    String getFullName();

    Integer getStars();

    String getText();

    LocalDateTime getCreatedAt();
}
