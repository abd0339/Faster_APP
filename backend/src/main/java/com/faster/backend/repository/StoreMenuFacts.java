package com.faster.backend.repository;

/** What the store list needs to know about a menu, without loading it. */
public interface StoreMenuFacts {
    Long getMerchantId();

    Integer getPrepMinutes();

    String getImageUrl();
}
