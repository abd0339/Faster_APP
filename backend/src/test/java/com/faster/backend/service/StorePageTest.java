package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.faster.backend.dto.BrowseFilters;
import com.faster.backend.dto.StoreCard;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.Offer.OfferType;
import com.faster.backend.entity.StoreSchedule;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.util.BusinessDay;

/** The small rules behind the Stores page. */
class StorePageTest {

    private static final Item ITEM = Item.builder().id(1L).name("Pie").price(BigDecimal.TEN).build();

    private static Offer offer(OfferType type, String value, boolean wholeStore) {
        return Offer.builder().offerType(type)
                .discountPercent(value == null ? null : new BigDecimal(value))
                .appliedToItems(wholeStore ? List.of() : List.of(ITEM)).build();
    }

    @Test
    void theBadgeDoesNotPromiseTooMuch() {
        Offer all20 = offer(OfferType.PERCENTAGE, "20.00", true);
        Offer some50 = offer(OfferType.PERCENTAGE, "50", false);
        Offer combo = Offer.builder().offerType(OfferType.PERCENTAGE).discountPercent(new BigDecimal("70"))
                .appliedToItems(List.of(ITEM)).comboQuantities(Map.of(1L, 2)).build();

        assertThat(OfferLabels.ofStore(List.of(all20))).isEqualTo("20% OFF");
        assertThat(OfferLabels.ofStore(List.of(all20, some50))).isEqualTo("UP TO 50% OFF");
        assertThat(OfferLabels.ofStore(List.of(combo))).isEqualTo("COMBO DEAL");
        assertThat(OfferLabels.ofStore(List.of(combo, all20))).isEqualTo("20% OFF");
        assertThat(OfferLabels.ofStore(List.of(offer(OfferType.FIXED_AMOUNT, "2.50", true))))
                .isEqualTo("$2.50 OFF");
        assertThat(OfferLabels.ofStore(List.of(offer(OfferType.FREE_DELIVERY, null, true))))
                .isEqualTo("FREE DELIVERY");
        assertThat(OfferLabels.ofStore(List.of())).isNull();
    }

    @Test
    void theTimeIsPreparationPlusTheRoad() {
        assertThat(StoreDirectoryService.minutes(15, null)).isEqualTo(20);
        assertThat(StoreDirectoryService.minutes(15, 0.5)).isEqualTo(15);
        assertThat(StoreDirectoryService.minutes(15, 5.0)).isEqualTo(35);
        assertThat(StoreDirectoryService.minutes(0, 0.0)).isEqualTo(10);
        assertThat(StoreDirectoryService.minutes(null, null)).isEqualTo(20);
    }

    private static StoreCard store(Double rating, long ratings, int minutesTo) {
        return StoreCard.builder().id(1L).rating(rating).ratingCount(ratings)
                .minutesTo(minutesTo).build();
    }

    @Test
    void theFilters() {
        BrowseFilters top = new BrowseFilters();
        top.setTopRated(true);
        assertThat(top.match(store(4.5, 3, 40))).isTrue();
        assertThat(top.match(store(4.4, 90, 40))).isFalse();
        assertThat(top.match(store(5.0, 2, 40))).isFalse();
        assertThat(top.match(store(null, 0, 40))).isFalse();

        BrowseFilters fast = new BrowseFilters();
        fast.setUnder30(true);
        assertThat(fast.match(store(null, 0, 30))).isTrue();
        assertThat(fast.match(store(null, 0, 35))).isFalse();

        assertThat(new BrowseFilters().match(store(null, 0, 90))).isTrue();
    }

    private static StoreSchedule day(StoreSchedule.DayOfWeek day, int open, int close) {
        return StoreSchedule.builder().dayOfWeek(day)
                .openTime(LocalTime.of(open, 0)).closeTime(LocalTime.of(close, 0)).build();
    }

    @Test
    void untilWhenTheStoreIsOpen() {
        List<StoreSchedule> week = List.of(
                day(StoreSchedule.DayOfWeek.MONDAY, 18, 2), day(StoreSchedule.DayOfWeek.TUESDAY, 9, 17));
        ZonedDateTime tuesday = ZonedDateTime.of(2027, 1, 5, 1, 0, 0, 0, BusinessDay.ZONE);

        assertThat(StoreScheduleService.openingText(week, tuesday)).isEqualTo("Open until 02:00");
        assertThat(StoreScheduleService.openingText(week, tuesday.withHour(10))).isEqualTo("Open until 17:00");
        assertThat(StoreScheduleService.openingText(week, tuesday.withHour(5))).startsWith("This store is closed");
        assertThat(StoreScheduleService.openingText(List.of(), tuesday)).isEqualTo("Open");
    }

    @Test
    void aReviewShowsNoFullNameAndNoLinks() {
        assertThat(StoreReviewService.author("Rana Al Khoury")).isEqualTo("Rana K.");
        assertThat(StoreReviewService.author("  Rana ")).isEqualTo("Rana");
        assertThat(StoreReviewService.author("رنا خوري")).isEqualTo("رنا خ.");
        assertThat(StoreReviewService.author(" ")).isEqualTo("Customer");

        assertThat(StoreReviewService.checked("  Very good.\nThank you! ")).isEqualTo("Very good.\nThank you!");
        assertThat(StoreReviewService.checked("Good.Food was hot, 10.5/10")).isNotNull();
        assertThat(StoreReviewService.checked("   ")).isNull();
        assertThat(StoreReviewService.checked(null)).isNull();
        for (String advert : List.of("see https://x.y", "go to WWW.shop", "cheaper at food.com now")) {
            assertThatThrownBy(() -> StoreReviewService.checked(advert)).isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void theSearchIsOnlyWords() {
        assertThat(StoreSearchService.clean("  Chicken%_ 'Burger'; --\n")).isEqualTo("chicken burger");
        assertThat(StoreSearchService.clean("شاورما 🍔")).isEqualTo("شاورما");
        assertThat(StoreSearchService.clean("x".repeat(500))).hasSize(64);
        assertThat(StoreSearchService.clean(null)).isEmpty();
        assertThat(StoreSearchService.spellings("شاورما")).contains("shawarma");
        assertThat(StoreSearchService.spellings("منقوشة")).contains("manoushe");
        assertThat(StoreSearchService.spellings("tv")).containsExactly("tv");
    }
}
