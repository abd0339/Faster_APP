package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
}
