package com.faster.backend.dto;

import java.math.BigDecimal;
import java.util.List;

/** What the Stores page shows: everything, or what fits the search. */
public record BrowseResult(
        List<OfferCard> offers,
        List<CategoryHit> categories,
        List<StoreCard> stores,
        List<ItemHit> items) {

    public record CategoryHit(String name, String icon, long storeCount) {
    }

    public record ItemHit(Long id, String name, BigDecimal price, String imageUrl,
                          Long storeId, String storeName, boolean storeIsOpen) {
    }
}
