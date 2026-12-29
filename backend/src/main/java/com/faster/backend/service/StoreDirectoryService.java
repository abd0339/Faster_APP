package com.faster.backend.service;

import com.faster.backend.dto.BrowseFilters;
import com.faster.backend.dto.BrowseResult;
import com.faster.backend.dto.OfferCard;
import com.faster.backend.dto.StoreCard;
import com.faster.backend.entity.Category;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.User;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.OrderFeedbackRepository;
import com.faster.backend.repository.StoreMenuFacts;
import com.faster.backend.repository.StoreRating;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.BusinessDay;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The stores and offers customers can see, and nothing else: closed accounts,
 * switched-off categories and items that cannot be ordered are left out here,
 * whatever the app asks for.
 */
@Service
@RequiredArgsConstructor
public class StoreDirectoryService {

    private static final int MAX_OFFERS = 30;
    private static final int MAX_OFFER_ITEMS = 12;
    private static final int MAX_POPULAR = 6;
    private static final int POPULAR_ORDERS = 3;
    private static final int POPULAR_DAYS = 90;
    private static final int NEW_FOR_DAYS = 30;
    private static final int USUAL_PREPARATION = 15;

    // The road to the customer: 20 km/h in town, and roads are not straight.
    private static final double MINUTES_PER_KM = 4;
    private static final int COLLECT_MINUTES = 5;
    private static final int USUAL_ROAD = 10;

    // The app sends the place rounded to about 1 km.
    private static final double ROUNDING_KM = 1;

    private final UserRepository userRepository;
    private final ItemRepository itemRepository;
    private final OfferRepository offerRepository;
    private final OrderFeedbackRepository feedbackRepository;
    private final StoreScheduleService scheduleService;
    private final StoreSearchService searchService;

    @Value("${delivery.max-distance-km:6.0}")
    private double maxDeliveryKm;

    @Transactional(readOnly = true)
    public BrowseResult browse(String query, BrowseFilters filters, Double lat, Double lng) {
        List<Offer> liveOffers = offerRepository.findAllLiveOffers(BusinessDay.now()).stream()
                .filter(StoreDirectoryService::canBeOrdered)
                .toList();
        Map<Long, StoreCard> stores = stores(liveOffers, lat, lng).stream()
                .filter(filters::match)
                .collect(Collectors.toMap(StoreCard::id, Function.identity(), (a, b) -> a,
                        java.util.LinkedHashMap::new));

        String words = StoreSearchService.clean(query);
        if (words.length() < StoreSearchService.MIN_LENGTH) {
            return new BrowseResult(offers(liveOffers, stores, MAX_OFFER_ITEMS), List.of(),
                    List.copyOf(stores.values()), List.of());
        }
        StoreSearchService.Hits hits = searchService.search(words, List.copyOf(stores.keySet()));
        return new BrowseResult(
                List.of(),
                hits.categories(),
                hits.storeIds().stream().map(stores::get).filter(Objects::nonNull).toList(),
                hits.items().stream().map(item -> {
                    StoreCard store = stores.get(item.storeId());
                    return new BrowseResult.ItemHit(item.id(), item.name(), item.price(),
                            item.imageUrl(), store.id(), store.name(), store.isOpen());
                }).toList());
    }

    /** One store and its offers, for its own page. Null when it is not public. */
    @Transactional(readOnly = true)
    public StorePage page(Long storeId, Double lat, Double lng) {
        User store = userRepository.findById(storeId)
                .filter(OrderService::isStoreAvailable)
                .orElse(null);
        if (store == null) {
            return null;
        }
        List<Offer> offers = offerRepository.findLiveOffers(storeId, BusinessDay.now()).stream()
                .filter(StoreDirectoryService::canBeOrdered)
                .toList();
        StoreCard card = cards(List.of(store), offers, lat, lng).get(0);
        return new StorePage(store, card,
                offers(offers, Map.of(storeId, card), Integer.MAX_VALUE),
                itemRepository.findPopular(storeId, LocalDateTime.now().minusDays(POPULAR_DAYS),
                        POPULAR_ORDERS, MAX_POPULAR));
    }

    public record StorePage(User store, StoreCard card, List<OfferCard> offers, List<Long> popularItemIds) {
    }

    private List<StoreCard> stores(List<Offer> liveOffers, Double lat, Double lng) {
        List<User> visible = userRepository.findByRoleAndIsActiveTrue(User.Role.MERCHANT).stream()
                .filter(OrderService::isStoreAvailable)
                .toList();
        return cards(visible, liveOffers, lat, lng).stream()
                .sorted(Comparator.comparing(StoreCard::isOpen).reversed()
                        .thenComparing(StoreCard::tooFar)
                        .thenComparing(StoreCard::rating,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(StoreCard::id))
                .toList();
    }

    private List<StoreCard> cards(List<User> stores, List<Offer> liveOffers, Double lat, Double lng) {
        if (stores.isEmpty()) {
            return List.of();
        }
        List<Long> ids = stores.stream().map(User::getId).toList();
        Map<Long, Boolean> open = scheduleService.isStoreOpenNowBatch(ids);
        Map<Long, StoreMenuFacts> menus = itemRepository.findMenuFacts(ids).stream()
                .collect(Collectors.toMap(StoreMenuFacts::getMerchantId, Function.identity()));
        Map<Long, StoreRating> ratings = feedbackRepository.findStoreRatings(ids).stream()
                .collect(Collectors.toMap(StoreRating::getMerchantId, Function.identity()));
        Map<Long, List<Offer>> offers = new HashMap<>(liveOffers.stream()
                .collect(Collectors.groupingBy(offer -> offer.getMerchant().getId())));

        return stores.stream().map(store -> {
            StoreMenuFacts menu = menus.get(store.getId());
            StoreRating rating = ratings.get(store.getId());
            List<Offer> own = offers.getOrDefault(store.getId(), List.of());
            Double km = distance(store, lat, lng);
            int minutes = minutes(menu == null ? USUAL_PREPARATION : menu.getPrepMinutes(), km);
            return StoreCard.builder()
                    .id(store.getId())
                    .name(store.getFullName())
                    .photoUrl(store.getPhotoUrl())
                    .coverUrl(store.getStoreCoverUrl() != null ? store.getStoreCoverUrl()
                            : menu == null ? null : menu.getImageUrl())
                    .description(store.getStoreDescription())
                    .isOpen(open.getOrDefault(store.getId(), false))
                    .rating(rating == null ? null : Math.round(rating.getAverage() * 10) / 10.0)
                    .ratingCount(rating == null ? 0 : rating.getCount())
                    .minutesFrom(minutes)
                    .minutesTo(minutes + 10)
                    .isNew(store.getCreatedAt() != null && store.getCreatedAt()
                            .isAfter(LocalDateTime.now().minusDays(NEW_FOR_DAYS)))
                    .freeDelivery(own.stream().anyMatch(StoreDirectoryService::isFreeDeliveryForAll))
                    .offerLabel(OfferLabels.ofStore(own))
                    .offerCount(own.size())
                    .tooFar(km != null && km > maxDeliveryKm + ROUNDING_KM)
                    .build();
        }).toList();
    }

    private List<OfferCard> offers(List<Offer> offers, Map<Long, StoreCard> stores, int maxItems) {
        return offers.stream()
                .filter(offer -> stores.containsKey(offer.getMerchant().getId()))
                .map(offer -> card(offer, stores.get(offer.getMerchant().getId()), maxItems))
                .sorted(Comparator.comparing((OfferCard offer) -> offer.store().isOpen()).reversed()
                        .thenComparing(offer -> offer.store().tooFar()))
                .limit(MAX_OFFERS)
                .toList();
    }

    private static OfferCard card(Offer offer, StoreCard store, int maxItems) {
        BigDecimal normalPrice = offer.isCombo() ? PricingService.comboPrice(offer) : null;
        BigDecimal saved = offer.isCombo() ? PricingService.comboDiscount(offer) : null;
        List<Item> items = offer.getAppliedToItems().stream().filter(Item::isSellable).toList();
        String image = offer.getImageUrl() != null ? offer.getImageUrl()
                : items.stream().map(Item::getImageUrl).filter(Objects::nonNull)
                        .findFirst().orElse(store.coverUrl());
        return OfferCard.builder()
                .id(offer.getId())
                .title(offer.getTitle())
                .description(offer.getDescription())
                .imageUrl(image)
                .offerType(offer.getOfferType())
                .discountPercent(offer.getDiscountPercent())
                .label(OfferLabels.of(offer))
                .combo(offer.isCombo())
                .items(items.stream().limit(offer.isCombo() ? items.size() : maxItems)
                        .map(item -> part(offer, item)).toList())
                .categories(offer.getAppliedToCategories().stream()
                        .filter(category -> !Boolean.FALSE.equals(category.getIsActive()))
                        .map(Category::getName).toList())
                .normalPrice(normalPrice)
                .offerPrice(normalPrice == null ? null : normalPrice.subtract(saved))
                .endDate(offer.getEndDate())
                .prepMinutes(items.stream().map(Item::getPrepTimeMinutes)
                        .filter(Objects::nonNull).max(Integer::compare).orElse(USUAL_PREPARATION))
                .store(store)
                .build();
    }

    private static OfferCard.Part part(Offer offer, Item item) {
        BigDecimal price = item.unitPrice();
        BigDecimal offerPrice = !offer.isCombo() && offer.getOfferType() == Offer.OfferType.PERCENTAGE
                && offer.getDiscountPercent() != null
                ? price.subtract(PricingService.percentOf(price, offer.getDiscountPercent()))
                : null;
        return new OfferCard.Part(item.getId(), item.getName(),
                offer.getComboQuantities().getOrDefault(item.getId(), 1),
                price, offerPrice, item.getImageUrl());
    }

    // A combination needs all of its items; an offer for certain items or
    // categories at least one that can be ordered.
    private static boolean canBeOrdered(Offer offer) {
        if (offer.isCombo()) {
            return offer.getAppliedToItems().stream().allMatch(item -> item.isSellable()
                    && (item.getStockQuantity() == null || item.getStockQuantity() < 0
                            || item.getStockQuantity() >= offer.getComboQuantities()
                                    .getOrDefault(item.getId(), 1)));
        }
        if (offer.getAppliedToItems().isEmpty() && offer.getAppliedToCategories().isEmpty()) {
            return true;
        }
        return offer.getAppliedToItems().stream().anyMatch(Item::isSellable)
                || offer.getAppliedToCategories().stream()
                        .anyMatch(category -> !Boolean.FALSE.equals(category.getIsActive()));
    }

    private static boolean isFreeDeliveryForAll(Offer offer) {
        return offer.getOfferType() == Offer.OfferType.FREE_DELIVERY
                && offer.getAppliedToItems().isEmpty()
                && offer.getAppliedToCategories().isEmpty();
    }

    private static Double distance(User store, Double lat, Double lng) {
        if (lat == null || lng == null
                || store.getStoreLatitude() == null || store.getStoreLongitude() == null) {
            return null;
        }
        return PricingService.haversineKm(
                store.getStoreLatitude(), store.getStoreLongitude(), lat, lng);
    }

    // The lower end of the estimate, in steps of 5 minutes.
    static int minutes(Integer preparation, Double km) {
        double road = km == null ? USUAL_ROAD : COLLECT_MINUTES + km * MINUTES_PER_KM;
        double total = (preparation == null ? USUAL_PREPARATION : preparation) + road;
        return Math.max(10, (int) Math.floor((total - 5) / 5) * 5);
    }
}
