package com.faster.backend.service;

import com.faster.backend.entity.Offer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;

/** An offer in a few words, for the corner of a picture. */
final class OfferLabels {

    private OfferLabels() {
    }

    static String of(Offer offer) {
        return switch (offer.getOfferType()) {
            case FREE_DELIVERY -> "FREE DELIVERY";
            case FIXED_AMOUNT -> "$" + dollars(offer.getDiscountPercent()) + " OFF";
            case PERCENTAGE -> number(offer.getDiscountPercent()) + "% OFF";
            case BUY_X_GET_Y -> "OFFER";
        };
    }

    // "Up to" when it is not for everything: the customer should not expect
    // it on the whole menu.
    static String ofStore(List<Offer> offers) {
        for (Offer.OfferType type : List.of(Offer.OfferType.PERCENTAGE, Offer.OfferType.FIXED_AMOUNT)) {
            Offer best = offers.stream()
                    .filter(offer -> !offer.isCombo() && offer.getOfferType() == type
                            && offer.getDiscountPercent() != null)
                    .max(Comparator.comparing(Offer::getDiscountPercent)
                            .thenComparing(OfferLabels::isForAll))
                    .orElse(null);
            if (best != null) {
                return isForAll(best) ? of(best) : "UP TO " + of(best);
            }
        }
        if (offers.stream().anyMatch(Offer::isCombo)) {
            return "COMBO DEAL";
        }
        return offers.isEmpty() ? null : "FREE DELIVERY";
    }

    private static boolean isForAll(Offer offer) {
        return offer.getAppliedToItems().isEmpty() && offer.getAppliedToCategories().isEmpty();
    }

    // $5 and $2.50, not $2.5.
    private static String dollars(BigDecimal value) {
        String text = number(value);
        return text.contains(".") ? value.setScale(2, RoundingMode.HALF_UP).toPlainString() : text;
    }

    private static String number(BigDecimal value) {
        return value == null ? "0" : value.stripTrailingZeros().toPlainString();
    }
}
