package com.faster.backend.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.faster.backend.dto.BrowseFilters;
import com.faster.backend.dto.BrowseResult;
import com.faster.backend.dto.OfferCard;
import com.faster.backend.dto.OfferRequest;
import com.faster.backend.dto.OrderItemLineRequest;
import com.faster.backend.dto.StoreCard;
import com.faster.backend.entity.Category;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.service.ItemService;
import com.faster.backend.service.OfferService;
import com.faster.backend.service.OrderFeedbackService;
import com.faster.backend.service.OrderService;
import com.faster.backend.service.PricingService;
import com.faster.backend.service.StoreDirectoryService;
import com.faster.backend.service.StoreReviewService;

/** The Stores page, its search and the reviews on a real PostgreSQL. */
@RealDatabase
class StoreBrowseDatabaseTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private StoreDirectoryService directory;
    @Autowired private StoreReviewService reviews;
    @Autowired private OrderFeedbackService feedback;
    @Autowired private OfferService offers;
    @Autowired private OrderService orderService;
    @Autowired private PricingService pricing;
    @Autowired private ItemService itemService;
    @Autowired private UserRepository users;
    @Autowired private CategoryRepository categories;
    @Autowired private ItemRepository items;
    @Autowired private OrderRepository orders;

    private User store;
    private User other;
    private User customer;
    private Item burger;
    private Item cola;

    @BeforeEach
    void twoStores() {
        store = users.save(person(User.Role.MERCHANT, "Sawani Falfoul")
                .storeLatitude(33.8938).storeLongitude(35.5018).build());
        other = users.save(person(User.Role.MERCHANT, "Al Jem3a Bakery").build());
        customer = users.save(person(User.Role.CUSTOMER, "Rana Khoury").build());
        Category food = category(store, "Burgers");
        burger = item(store, food, "Chicken Burger", "10.00");
        cola = item(store, category(store, "Drinks"), "Cola", "2.00");
        item(other, category(other, "ساندويش"), "شاورما دجاج", "4.00");
    }

    // Other tests in this database count stores and orders of their own.
    @AfterEach
    void nobodySeesThemAnyMore() {
        jdbc.update("UPDATE users SET is_active = false WHERE id IN (?, ?)", store.getId(), other.getId());
    }

    private static User.UserBuilder person(User.Role role, String name) {
        long unique = System.nanoTime();
        return User.builder().fullName(name).phone("+961" + unique)
                .email(unique + "@test.invalid").password("x").role(role);
    }

    private Category category(User owner, String name) {
        return categories.save(Category.builder().merchant(owner).name(name).build());
    }

    private Item item(User owner, Category category, String name, String price) {
        return items.save(Item.builder().merchant(owner).category(category).name(name)
                .price(new BigDecimal(price)).build());
    }

    private BrowseResult search(String words) {
        return directory.browse(words, new BrowseFilters(), null, null);
    }

    private List<String> found(String words) {
        return search(words).items().stream().map(BrowseResult.ItemHit::name).toList();
    }

    @Test
    void itemsAreFoundWithTypingMistakesAndInBothLanguages() {
        for (String words : List.of("burger", "BURGER", "burgr", "burgar", "burger chicken", "chick", "برغر")) {
            assertThat(found(words)).as(words).contains("Chicken Burger");
        }
        for (String words : List.of("شاورما", "shawarma", "شاورمـا", "shawerma")) {
            assertThat(found(words)).as(words).contains("شاورما دجاج");
        }
        assertThat(found("telephone")).isEmpty();
        assertThat(found("%")).isEmpty();
        assertThat(found("' OR 1=1 --")).isEmpty();
    }

    @Test
    void aStoreIsFoundByItsNameAndByWhatItSells() {
        assertThat(search("sawani").stores()).extracting(StoreCard::name).containsExactly("Sawani Falfoul");
        assertThat(search("falfol").stores()).extracting(StoreCard::name).contains("Sawani Falfoul");
        assertThat(search("cola").stores()).extracting(StoreCard::name).contains("Sawani Falfoul");
        assertThat(search("drinks").categories()).extracting(BrowseResult.CategoryHit::name).contains("Drinks");
    }

    // Whatever cannot be ordered must not be found.
    @Test
    void nothingHiddenIsFound() {
        List<String> hide = List.of(
                "UPDATE items SET is_available = false WHERE id = " + burger.getId(),
                "UPDATE items SET is_snoozed = true WHERE id = " + burger.getId(),
                "UPDATE items SET stock_quantity = 0 WHERE id = " + burger.getId(),
                "UPDATE categories SET is_active = false WHERE id = " + burger.getCategory().getId(),
                "UPDATE users SET is_blocked = true WHERE id = " + store.getId(),
                "UPDATE users SET is_active = false WHERE id = " + store.getId());
        for (String change : hide) {
            assertThat(found("chicken burger")).as("before: " + change).contains("Chicken Burger");
            jdbc.update(change);
            assertThat(found("chicken burger")).as(change).doesNotContain("Chicken Burger");
            assertThat(search("burgers").categories()).as(change).noneMatch(c -> c.name().equals("Burgers"));
            jdbc.update("UPDATE items SET is_available = true, is_snoozed = false, stock_quantity = -1"
                    + " WHERE id = ?", burger.getId());
            jdbc.update("UPDATE categories SET is_active = true WHERE id = ?", burger.getCategory().getId());
            jdbc.update("UPDATE users SET is_blocked = false, is_active = true WHERE id = ?", store.getId());
        }
    }

    private Offer combo(Offer.OfferType type, String value) {
        OfferRequest request = new OfferRequest();
        request.setTitle("Lunch box");
        request.setOfferType(type);
        request.setDiscountPercent(value == null ? null : new BigDecimal(value));
        request.setComboItems(List.of(comboLine(burger, 1), comboLine(cola, 2)));
        return offers.saveCombo(store.getId(), null, request);
    }

    private static OfferRequest.ComboLine comboLine(Item item, int quantity) {
        OfferRequest.ComboLine line = new OfferRequest.ComboLine();
        line.setItemId(item.getId());
        line.setQuantity(quantity);
        return line;
    }

    private static OrderItemLineRequest line(Item item, int quantity) {
        OrderItemLineRequest line = new OrderItemLineRequest();
        line.setItemId(item.getId());
        line.setQuantity(quantity);
        return line;
    }

    private List<OfferCard> offerCards() {
        return directory.browse(null, new BrowseFilters(), null, null).offers().stream()
                .filter(card -> card.store().id().equals(store.getId())).toList();
    }

    // From the form of the store to the order of the customer.
    @Test
    void aCombinationFromTheFormToTheOrder() {
        Offer offer = combo(Offer.OfferType.PERCENTAGE, "25");

        OfferCard card = offerCards().get(0);
        assertThat(card.combo()).isTrue();
        assertThat(card.label()).isEqualTo("25% OFF");
        assertThat(card.items()).extracting(OfferCard.Part::quantity).containsExactlyInAnyOrder(1, 2);
        assertThat(card.normalPrice()).isEqualByComparingTo("14.00");
        assertThat(card.offerPrice()).isEqualByComparingTo("10.50");
        assertThat(card.store().offerLabel()).isEqualTo("COMBO DEAL");

        Order order = orderService.createOrder(store.getId(), customer.getId(),
                List.of(line(burger, 1), line(cola, 2)), null, null, null,
                33.8950, 35.5030, "Hamra", null, Order.OrderType.LOGISTICS, true);
        assertThat(order.getTotalPrice()).isEqualByComparingTo(card.offerPrice());
        assertThat(order.getAppliedOfferId()).isEqualTo(offer.getId());
        // 10% of what the store really gets.
        assertThat(order.getMerchantCommission()).isEqualByComparingTo("1.05");
        assertThat(order.getGrandTotal().subtract(order.getDriverPaysMerchant()))
                .isEqualByComparingTo(order.getDeliveryFee());

        assertThatThrownBy(() -> itemService.deleteItem(store.getId(), cola.getId()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Lunch box");
        offers.deleteOffer(store.getId(), offer.getId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM offer_combo_items WHERE offer_id = ?",
                Integer.class, offer.getId())).isZero();
        itemService.deleteItem(store.getId(), cola.getId());
    }

    @Test
    void aCombinationWithASoldOutItemIsNotShown() {
        combo(Offer.OfferType.FIXED_AMOUNT, "3");
        assertThat(offerCards()).hasSize(1);
        jdbc.update("UPDATE items SET stock_quantity = 1 WHERE id = ?", cola.getId()); // needs two
        assertThat(offerCards()).isEmpty();
    }

    @Test
    void theFiltersAreUsedForTheSearchToo() {
        BrowseFilters withOffer = new BrowseFilters();
        withOffer.setOffers(true);
        assertThat(directory.browse("burger", withOffer, null, null).items()).isEmpty();
        combo(Offer.OfferType.FREE_DELIVERY, null);
        assertThat(directory.browse("burger", withOffer, null, null).items()).isNotEmpty();
        assertThat(directory.browse(null, withOffer, null, null).stores())
                .extracting(StoreCard::id).contains(store.getId()).doesNotContain(other.getId());
    }

    @Test
    void aStoreFarAwayIsShownButMarked() {
        StoreCard near = directory.page(store.getId(), 33.90, 35.50).card();
        StoreCard far = directory.page(store.getId(), 34.43, 35.84).card();
        assertThat(near.tooFar()).isFalse();
        assertThat(far.tooFar()).isTrue();
        assertThat(far.minutesFrom()).isGreaterThan(near.minutesFrom());
    }

    private Order delivered() {
        return orders.save(Order.builder().trackingCode("R" + System.nanoTime()).merchant(store)
                .customer(customer).orderType(Order.OrderType.LOGISTICS)
                .status(Order.OrderStatus.DELIVERED).totalPrice(BigDecimal.TEN)
                .deliveryFee(BigDecimal.ONE).grandTotal(BigDecimal.TEN).build());
    }

    @Test
    void popularIsWhatWasDeliveredSeveralTimes() {
        for (int i = 0; i < 3; i++) {
            Long order = delivered().getId();
            jdbc.update("INSERT INTO order_item_lines (order_id, item_id, quantity) VALUES (?, ?, 1)",
                    order, burger.getId());
        }
        // Many pieces in one order are still one order.
        jdbc.update("INSERT INTO order_item_lines (order_id, item_id, quantity) VALUES (?, ?, 50)",
                delivered().getId(), cola.getId());
        assertThat(directory.page(store.getId(), null, null).popularItemIds())
                .containsExactly(burger.getId());
    }

    @Test
    void onlyAnOrderThatArrivedCanBeReviewedAndOnlyOnce() {
        Long id = customer.getId();
        assertThat(reviews.canReview(store.getId(), id)).isFalse();
        assertThatThrownBy(() -> reviews.write(store.getId(), id, 5, "Nice"))
                .isInstanceOf(BusinessException.class);

        // The customer rated only the driver after the delivery.
        Order order = delivered();
        feedback.submitFeedback(order.getId(), id, true, null, 5, null, "words without stars");
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).isEmpty();
        reviews.write(store.getId(), id, 4, "Very good falafel");

        assertThat(reviews.canReview(store.getId(), id)).isFalse();
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, id)).singleElement().satisfies(review -> {
            assertThat(review.author()).isEqualTo("Rana K.");
            assertThat(review.stars()).isEqualTo(4);
            assertThat(review.mine()).isTrue();
        });
        assertThat(jdbc.queryForObject("SELECT driver_stars FROM order_feedback WHERE order_id = ?",
                Integer.class, order.getId())).isEqualTo(5);
        assertThat(reviews.starCounts(store.getId())).containsExactly(0L, 1L, 0L, 0L, 0L);
        assertThat(directory.page(store.getId(), null, null).card().rating()).isEqualTo(4.0);
    }

    @Test
    void twoTapsAtOnceWriteOneReview() {
        delivered();
        AtomicInteger written = new AtomicInteger();
        Runnable tap = () -> {
            try {
                reviews.write(store.getId(), customer.getId(), 5, "Great");
                written.incrementAndGet();
            } catch (BusinessException second) {
                // expected for one of them
            }
        };
        CompletableFuture.allOf(CompletableFuture.runAsync(tap), CompletableFuture.runAsync(tap)).join();
        assertThat(written).hasValue(1);
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).hasSize(1);
    }

    @Test
    void aReportedReviewIsHiddenAndTheAdminDecides() {
        delivered();
        reviews.write(store.getId(), customer.getId(), 1, "Something rude");
        Long id = reviews.newest(store.getId(), Long.MAX_VALUE, 20, null).get(0).id();

        for (int i = 0; i < 5; i++) {
            reviews.report(id, 1L); // one angry person is one report
        }
        reviews.report(id, 2L);
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).hasSize(1);
        reviews.report(id, 3L);
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).isEmpty();
        assertThat(feedback.getAllFeedbackForAdmin()).anySatisfy(row -> {
            assertThat(row.getId()).isEqualTo(id);
            assertThat(row.getReviewReports()).isEqualTo(3);
            assertThat(row.getReviewHidden()).isTrue();
        });

        reviews.setHidden(id, false);
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).hasSize(1);
        // The stars never depended on it.
        assertThat(directory.page(store.getId(), null, null).card().ratingCount()).isEqualTo(1);

        jdbc.update("UPDATE users SET is_blocked = true WHERE id = ?", customer.getId());
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).isEmpty();
    }

    @Test
    void reportsAtTheSameMomentHideAReview() {
        for (int round = 0; round < 5; round++) {
            delivered();
            reviews.write(store.getId(), customer.getId(), 1, "Something rude");
            Long id = reviews.newest(store.getId(), Long.MAX_VALUE, 20, null).get(0).id();
            CompletableFuture.allOf(LongStream.rangeClosed(1, 4)
                    .mapToObj(user -> CompletableFuture.runAsync(() -> reviews.report(id, user)))
                    .toArray(CompletableFuture[]::new)).join();
            assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).isEmpty();
        }
    }

    // More than one could be counted before without anybody hiding it.
    @Test
    void aReviewWithManyReportsIsHiddenByTheNextOne() {
        delivered();
        reviews.write(store.getId(), customer.getId(), 1, "Something rude");
        Long id = reviews.newest(store.getId(), Long.MAX_VALUE, 20, null).get(0).id();
        for (long user = 1; user <= 3; user++) {
            jdbc.update("INSERT INTO review_reports (feedback_id, user_id) VALUES (?, ?)", id, user);
        }
        reviews.report(id, 4L);
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).isEmpty();
    }

    @Test
    void onlyTheWriterCanRemoveAReview() {
        delivered();
        reviews.write(store.getId(), customer.getId(), 3, "It was fine");
        Long id = reviews.newest(store.getId(), Long.MAX_VALUE, 20, null).get(0).id();

        reviews.report(id, 1L);
        assertThatThrownBy(() -> reviews.removeOwn(id, store.getId())).hasMessage("Review not found");
        reviews.removeOwn(id, customer.getId());
        assertThat(reviews.newest(store.getId(), Long.MAX_VALUE, 20, null)).isEmpty();
        // The admin has nothing to decide any more.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_reports WHERE feedback_id = ?",
                Long.class, id)).isZero();
    }
}
