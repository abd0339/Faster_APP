package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.faster.backend.dto.OfferRequest;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class OfferServiceTest {

    private static final long STORE = 5L;

    @Mock
    private OfferRepository offerRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private ItemRepository itemRepository;
    @Mock
    private FileStorageService fileStorageService;

    @InjectMocks
    private OfferService service;

    @BeforeEach
    void setUp() {
        lenient().when(userRepository.findById(STORE)).thenReturn(Optional.of(new User()));
        lenient().when(offerRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private Offer create(Offer.Scope scope, List<Long> categories, List<Long> items) {
        return service.createOffer(STORE, "Cake week", null, new BigDecimal("50"),
                Offer.OfferType.PERCENTAGE, null, null, null, categories, items, scope);
    }

    // Half price for the whole store because nothing was ticked.
    @Test
    void anOfferForSpecificItemsNeedsAnItem() {
        assertThatThrownBy(() -> create(Offer.Scope.ITEMS, List.of(), List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Choose at least one item for this offer");
        verify(offerRepository, never()).save(any());
    }

    @Test
    void anOfferByCategoryNeedsACategory() {
        assertThatThrownBy(() -> create(Offer.Scope.CATEGORIES, null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Choose at least one category for this offer");
    }

    @Test
    void anEditCannotTurnAnItemOfferIntoAStoreOffer() {
        Offer offer = Offer.builder().offerType(Offer.OfferType.PERCENTAGE)
                .discountPercent(new BigDecimal("50")).build();
        lenient().when(offerRepository.findByIdAndMerchantId(9L, STORE))
                .thenReturn(Optional.of(offer));

        assertThatThrownBy(() -> service.updateOffer(STORE, 9L, null, null, null, null,
                null, null, null, List.of(), List.of(), Offer.Scope.ITEMS))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void theWholeStoreIsAllowedWhenItIsChosen() {
        assertThat(create(Offer.Scope.STORE, List.of(), List.of()).getAppliedToItems())
                .isNullOrEmpty();
    }

    @Test
    void chosenItemsAreLinked() {
        Item cake = new Item();
        lenient().when(itemRepository.findByIdInAndMerchantId(List.of(3L), STORE))
                .thenReturn(List.of(cake));

        assertThat(create(Offer.Scope.ITEMS, List.of(), List.of(3L)).getAppliedToItems())
                .containsExactly(cake);
    }

    private Offer create(LocalDateTime start, LocalDateTime end, Integer usageLimit) {
        return service.createOffer(STORE, "Cake week", null, new BigDecimal("50"),
                Offer.OfferType.PERCENTAGE, start, end, usageLimit, null, null, Offer.Scope.STORE);
    }

    @Test
    void anOfferEndsAfterItStarts() {
        LocalDateTime monday = LocalDateTime.of(2027, 1, 4, 0, 0);
        assertThat(create(monday, monday.plusDays(1), null).getEndDate()).isNotNull();
        assertThat(create(null, monday, null).getEndDate()).isNotNull();
        for (LocalDateTime end : List.of(monday, monday.minusDays(1))) {
            assertThatThrownBy(() -> create(monday, end, null))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("The offer must end after it starts");
        }
    }

    @Test
    void anOfferCanBeUsedAtLeastOnce() {
        assertThat(create(null, null, 1).getUsageLimit()).isEqualTo(1);
        for (Integer limit : List.of(0, -5)) {
            assertThatThrownBy(() -> create(null, null, limit))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("The usage limit must be at least 1");
        }
    }

    @Test
    void anEditKeepsTheSameLimits() {
        LocalDateTime monday = LocalDateTime.of(2027, 1, 4, 0, 0);

        assertThatThrownBy(() -> service.updateOffer(STORE, 9L, null, null, null, null,
                monday, monday.minusDays(1), null, null, null, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.updateOffer(STORE, 9L, null, null, null, null,
                null, null, 0, null, null, null))
                .isInstanceOf(BusinessException.class);
    }

    // "Offer updated!", but the old limit stayed.
    @Test
    void anEmptyLimitRemovesTheOldOne() {
        Offer offer = Offer.builder().id(9L).offerType(Offer.OfferType.PERCENTAGE)
                .discountPercent(new BigDecimal("50")).usageLimit(20).build();
        when(offerRepository.findByIdAndMerchantId(9L, STORE)).thenReturn(Optional.of(offer));

        assertThat(service.updateOffer(STORE, 9L, "Cake week", null, null, null,
                null, null, null, null, null, null).getUsageLimit()).isNull();
    }

    private static OfferRequest combo(Offer.OfferType type, String value, int... idsAndQuantities) {
        OfferRequest request = new OfferRequest();
        request.setTitle("Family box");
        request.setOfferType(type);
        request.setDiscountPercent(value == null ? null : new BigDecimal(value));
        request.setScope(Offer.Scope.COMBO);
        List<OfferRequest.ComboLine> lines = new ArrayList<>();
        for (int i = 0; i < idsAndQuantities.length; i += 2) {
            OfferRequest.ComboLine line = new OfferRequest.ComboLine();
            line.setItemId((long) idsAndQuantities[i]);
            line.setQuantity(idsAndQuantities[i + 1]);
            lines.add(line);
        }
        request.setComboItems(lines);
        return request;
    }

    /** A burger for $10 and a cola for $2. */
    private void menu() {
        Item burger = Item.builder().id(1L).name("Burger").price(new BigDecimal("10")).build();
        Item cola = Item.builder().id(2L).name("Cola").price(new BigDecimal("2")).build();
        lenient().when(itemRepository.findByIdInAndMerchantId(any(), eq(STORE)))
                .thenAnswer(call -> Stream.of(burger, cola)
                        .filter(item -> call.<List<Long>>getArgument(0).contains(item.getId())).toList());
    }

    @Test
    void aCombinationKeepsItsItemsAndNumbers() {
        menu();
        Offer saved = service.saveCombo(STORE, null, combo(Offer.OfferType.PERCENTAGE, "20", 1, 1, 2, 3));

        assertThat(saved.isCombo()).isTrue();
        assertThat(saved.getComboQuantities()).isEqualTo(Map.of(1L, 1, 2L, 3));
        // In the normal list too: that is what stops the store deleting an item of it.
        assertThat(saved.getAppliedToItems()).hasSize(2);
        assertThat(PricingService.comboPrice(saved)).isEqualByComparingTo("16");
    }

    @Test
    void aCombinationNeedsTwoPieces() {
        menu();
        for (OfferRequest tooFew : List.of(combo(Offer.OfferType.PERCENTAGE, "20"),
                combo(Offer.OfferType.PERCENTAGE, "20", 1, 1))) {
            assertThatThrownBy(() -> service.saveCombo(STORE, null, tooFew))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("Choose at least two pieces for this combination");
        }
        assertThat(service.saveCombo(STORE, null, combo(Offer.OfferType.PERCENTAGE, "20", 1, 2))
                .isCombo()).isTrue();
    }

    @Test
    void aCombinationCannotHaveItemsOfAnotherStore() {
        menu();
        assertThatThrownBy(() -> service.saveCombo(STORE, null,
                combo(Offer.OfferType.PERCENTAGE, "20", 1, 1, 99, 1)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("One or more items were not found in your store");
        verify(offerRepository, never()).save(any());
    }

    @Test
    void aCombinationIsNeverFree() {
        menu();
        assertThatThrownBy(() -> service.saveCombo(STORE, null,
                combo(Offer.OfferType.FIXED_AMOUNT, "12", 1, 1, 2, 1)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("$12.00");
        assertThat(service.saveCombo(STORE, null,
                combo(Offer.OfferType.FIXED_AMOUNT, "11.99", 1, 1, 2, 1)).isCombo()).isTrue();
    }

    // The app that is in the stores now knows nothing about combinations. If
    // its edit emptied the list, the offer would count for the whole store.
    @Test
    void anOldAppCannotBreakACombination() {
        menu();
        Offer saved = service.saveCombo(STORE, null, combo(Offer.OfferType.PERCENTAGE, "20", 1, 1, 2, 1));
        when(offerRepository.findByIdAndMerchantId(9L, STORE)).thenReturn(Optional.of(saved));

        OfferRequest fromOldApp = combo(Offer.OfferType.PERCENTAGE, "25");
        fromOldApp.setComboItems(null);
        fromOldApp.setScope(Offer.Scope.STORE);
        assertThat(service.isCombo(STORE, 9L)).isTrue();
        service.saveCombo(STORE, 9L, fromOldApp);

        assertThat(saved.getComboQuantities()).isEqualTo(Map.of(1L, 1, 2L, 1));
        assertThat(saved.getAppliedToItems()).hasSize(2);
        assertThat(saved.getDiscountPercent()).isEqualByComparingTo("25");
    }

    @Test
    void aNormalOfferStaysANormalOffer() {
        menu();
        when(offerRepository.findByIdAndMerchantId(9L, STORE))
                .thenReturn(Optional.of(Offer.builder().offerType(Offer.OfferType.PERCENTAGE).build()));
        assertThatThrownBy(() -> service.saveCombo(STORE, 9L,
                combo(Offer.OfferType.PERCENTAGE, "20", 1, 1, 2, 1)))
                .isInstanceOf(BusinessException.class);
    }
}
