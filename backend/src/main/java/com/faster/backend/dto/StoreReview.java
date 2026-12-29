package com.faster.backend.dto;

import java.time.LocalDateTime;

/**
 * What everybody can read about a store.
 *
 * @param author first name and the first letter of the last name
 * @param mine   written by the one who asks
 */
public record StoreReview(
        Long id, String author, Integer stars, String text, LocalDateTime createdAt, boolean mine) {
}
