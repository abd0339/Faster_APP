package com.faster.backend.dto;

import com.faster.backend.entity.Offer;

import java.math.BigDecimal;

/**
 * Price of a store cart with the best live offer applied.
 *
 * @param subtotal         items before any offer
 * @param itemsDiscount    taken off the items by the offer
 * @param deliveryFee      what the driver earns, offer or not
 * @param deliveryDiscount part of the fee the store pays for the customer
 * @param offer            the applied offer, or null
 */
public record CartPrice(
        BigDecimal subtotal,
        BigDecimal itemsDiscount,
        BigDecimal deliveryFee,
        BigDecimal deliveryDiscount,
        Offer offer) {

    /** The store's sale: what its commission is based on. */
    public BigDecimal itemsTotal() {
        return subtotal.subtract(itemsDiscount);
    }

    /** Cash the customer hands to the driver. */
    public BigDecimal grandTotal() {
        return itemsTotal().add(deliveryFee).subtract(deliveryDiscount);
    }

    /** Cash the driver hands to the store; the rest is their fee. */
    public BigDecimal driverPaysMerchant() {
        return itemsTotal().subtract(deliveryDiscount);
    }

    public BigDecimal discount() {
        return itemsDiscount.add(deliveryDiscount);
    }
}
