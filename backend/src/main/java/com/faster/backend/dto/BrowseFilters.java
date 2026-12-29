package com.faster.backend.dto;

import lombok.Data;

/** The buttons under the search field. Off when not sent. */
@Data
public class BrowseFilters {
    private boolean offers;
    private boolean freeDelivery;
    private boolean topRated;
    private boolean newStores;
    private boolean under30;

    public boolean match(StoreCard store) {
        return (!offers || store.offerCount() > 0)
                && (!freeDelivery || store.freeDelivery())
                && (!topRated || store.rating() != null && store.rating() >= 4.5
                        && store.ratingCount() >= MIN_RATINGS)
                && (!newStores || store.isNew())
                && (!under30 || store.minutesTo() <= 30);
    }

    // One happy friend does not make a store "top rated".
    private static final int MIN_RATINGS = 3;
}
