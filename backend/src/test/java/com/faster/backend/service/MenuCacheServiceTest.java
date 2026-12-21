package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.faster.backend.entity.Category;
import com.faster.backend.entity.Item;
import com.faster.backend.repository.CategoryRepository;

@ExtendWith(MockitoExtension.class)
class MenuCacheServiceTest {

    @Mock private CategoryRepository categoryRepository;
    @InjectMocks private MenuCacheService service;

    private Item item(long id, String name, int order, boolean available, boolean snoozed) {
        return Item.builder().id(id).name(name).price(BigDecimal.ONE).displayOrder(order)
                .isAvailable(available).isSnoozed(snoozed).build();
    }

    @Test
    void theMenuShowsOnlyActiveCategoriesAndItemsThatCanBeOrdered() {
        Category bread = Category.builder().id(1L).name("Bread").isActive(true).displayOrder(0)
                .items(List.of(item(1, "Second", 2, true, false), item(2, "First", 1, true, false),
                        item(3, "Sold out", 0, false, false), item(4, "Snoozed", 0, true, true)))
                .build();
        Category hidden = Category.builder().id(2L).name("Hidden").isActive(false).items(List.of()).build();
        when(categoryRepository.findFullMenuByMerchantId(10L)).thenReturn(List.of(bread, hidden));

        var menu = service.getFullMenu(10L);

        assertEquals(1, menu.size());
        assertEquals(List.of("First", "Second"),
                menu.get(0).getItems().stream().map(i -> i.getName()).toList());
    }
}
