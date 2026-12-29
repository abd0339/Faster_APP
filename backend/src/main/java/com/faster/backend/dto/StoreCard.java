package com.faster.backend.dto;

import lombok.Builder;

/**
 * A store in the list of the customer app.
 *
 * @param coverUrl      its cover, or a picture of its menu
 * @param rating        average of the stars, null while nobody rated it
 * @param minutesFrom   estimate from the order to the door
 * @param freeDelivery  for every order from this store
 * @param offerLabel    its best offer in a few words, null without one
 * @param tooFar        does not deliver to the place the customer is at
 */
@Builder
public record StoreCard(
        Long id,
        String name,
        String photoUrl,
        String coverUrl,
        String description,
        boolean isOpen,
        Double rating,
        long ratingCount,
        int minutesFrom,
        int minutesTo,
        boolean isNew,
        boolean freeDelivery,
        String offerLabel,
        int offerCount,
        boolean tooFar) {
}
