package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.faster.backend.dto.CartPrice;
import com.faster.backend.dto.OrderItemLineRequest;
import com.faster.backend.entity.Category;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.Offer.OfferType;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.OfferRepository;

@ExtendWith(MockitoExtension.class)
class PricingServiceOfferTest {

    @Mock
    private ItemRepository itemRepository;
    @Mock
    private OfferRepository offerRepository;

    private PricingService pricing;

    private static final BigDecimal FEE = new BigDecimal("3.00");
    private final Category food = Category.builder().id(1L).build();
    private final Item burger = item(1L, "10.00", food);
    private final Item cola = item(2L, "2.00", Category.builder().id(2L).build());

    @BeforeEach
    void setUp() {
        pricing = new PricingService(itemRepository, null, null, null, null, offerRepository);
        for (Item item : List.of(burger, cola)) {
            lenient().when(itemRepository.findByIdAndMerchantId(item.getId(), 7L))
                    .thenReturn(Optional.of(item));
        }
    }

    private static Item item(Long id, String price, Category category) {
        return Item.builder().id(id).name("Item " + id).price(new BigDecimal(price))
                .category(category).build();
    }

    private static Offer.OfferBuilder offer(OfferType type, String value) {
        return Offer.builder().id(9L).title("Deal").offerType(type)
                .discountPercent(value == null ? null : new BigDecimal(value));
    }

    private static OrderItemLineRequest line(Item item, int quantity) {
        OrderItemLineRequest line = new OrderItemLineRequest();
        line.setItemId(item.getId());
        line.setQuantity(quantity);
        return line;
    }

    /** Two burgers and a cola: $22.00 of items plus a $3.00 fee. */
    private CartPrice price(Offer... live) {
        when(offerRepository.findLiveOffers(eq(7L), any())).thenReturn(List.of(live));
        return pricing.priceCart(7L, List.of(line(burger, 2), line(cola, 1)), FEE);
    }

    private static void assertPrice(CartPrice price, String items, String total, String payStore) {
        assertEquals(new BigDecimal(items), price.itemsTotal());
        assertEquals(new BigDecimal(total), price.grandTotal());
        assertEquals(new BigDecimal(payStore), price.driverPaysMerchant());
        // Whatever the offer, the driver keeps exactly the delivery fee.
        assertEquals(0, FEE.compareTo(price.grandTotal().subtract(price.driverPaysMerchant())));
    }

    @Test
    void withoutOffersTheCustomerPaysItemsPlusDelivery() {
        CartPrice price = price();
        assertPrice(price, "22.00", "25.00", "22.00");
        assertNull(price.offer());
    }

    @Test
    void percentageAppliesToTheWholeStoreByDefault() {
        assertPrice(price(offer(OfferType.PERCENTAGE, "20").build()), "17.60", "20.60", "17.60");
    }

    @Test
    void offerAppliesOnlyToItsItemsOrCategories() {
        assertPrice(price(offer(OfferType.PERCENTAGE, "50").appliedToItems(List.of(cola)).build()),
                "21.00", "24.00", "21.00");
        assertPrice(price(offer(OfferType.PERCENTAGE, "50").appliedToCategories(List.of(food)).build()),
                "12.00", "15.00", "12.00");
    }

    @Test
    void fixedAmountNeverExceedsTheItemsItCovers() {
        assertPrice(price(offer(OfferType.FIXED_AMOUNT, "5").build()), "17.00", "20.00", "17.00");
        assertPrice(price(offer(OfferType.FIXED_AMOUNT, "5").appliedToItems(List.of(cola)).build()),
                "20.00", "23.00", "20.00");
    }

    @Test
    void freeDeliveryIsPaidByTheStoreNotTheDriver() {
        assertPrice(price(offer(OfferType.FREE_DELIVERY, null).build()), "22.00", "22.00", "19.00");
    }

    @Test
    void freeDeliveryCannotCostTheStoreMoreThanTheSale() {
        when(offerRepository.findLiveOffers(eq(7L), any()))
                .thenReturn(List.of(offer(OfferType.FREE_DELIVERY, null).build()));
        assertPrice(pricing.priceCart(7L, List.of(line(cola, 1)), FEE), "2.00", "3.00", "0.00");
    }

    @Test
    void onlyTheBestOfferIsApplied() {
        Offer best = offer(OfferType.PERCENTAGE, "30").id(11L).build();
        CartPrice price = price(offer(OfferType.FIXED_AMOUNT, "5").build(), best,
                offer(OfferType.FREE_DELIVERY, null).build());
        assertPrice(price, "15.40", "18.40", "15.40");
        assertEquals(best, price.offer());
    }

    @Test
    void anOfferThatJustRanOutFailsTheOrder() {
        when(offerRepository.claimUse(9L)).thenReturn(0);
        assertThrows(BusinessException.class,
                () -> pricing.claimOffer(offer(OfferType.PERCENTAGE, "20").build()));
    }

    // More than the database can store ended in an error 500.
    @Test
    void aCartHasAHighestTotal() {
        Item machine = item(3L, "25000.00", food);
        when(itemRepository.findByIdAndMerchantId(3L, 7L)).thenReturn(Optional.of(machine));

        assertEquals(new BigDecimal("50000.00"),
                pricing.priceCart(7L, List.of(line(machine, 2)), FEE).itemsTotal());
        BusinessException refused = assertThrows(BusinessException.class,
                () -> pricing.priceCart(7L, List.of(line(machine, 2), line(cola, 1)), FEE));
        assertEquals("One order can be at most $50000. Please make it smaller.", refused.getMessage());
    }
}
