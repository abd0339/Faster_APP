package com.faster.backend.dto;

import com.faster.backend.entity.Offer;
import lombok.Builder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * An offer with everything a customer wants to know before opening the store.
 *
 * @param items         the items of a combination or of an offer for certain
 *                      items; empty for the whole store
 * @param categories    the names of the categories the offer is for
 * @param normalPrice   of a combination, without the offer
 * @param offerPrice    of a combination, with the offer
 */
@Builder
public record OfferCard(
        Long id,
        String title,
        String description,
        String imageUrl,
        Offer.OfferType offerType,
        BigDecimal discountPercent,
        String label,
        boolean combo,
        List<Part> items,
        List<String> categories,
        BigDecimal normalPrice,
        BigDecimal offerPrice,
        LocalDateTime endDate,
        int prepMinutes,
        StoreCard store) {

    /** @param offerPrice of one piece, null when it has no price of its own */
    public record Part(Long id, String name, int quantity, BigDecimal price,
                       BigDecimal offerPrice, String imageUrl) {
    }
}
