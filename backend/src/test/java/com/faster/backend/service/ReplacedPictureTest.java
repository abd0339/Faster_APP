package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.faster.backend.entity.Item;
import com.faster.backend.entity.Offer;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.UserRepository;

/** An old picture goes only once the new one is there. */
@ExtendWith(MockitoExtension.class)
class ReplacedPictureTest {

    private static final long STORE = 5L;
    private static final String OLD = "/uploads/items/old.jpg";

    @Mock private ItemRepository itemRepository;
    @Mock private OfferRepository offerRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private UserRepository userRepository;
    @Mock private FileStorageService files;
    @Mock private MenuCacheService menuCacheService;
    @Mock private PricingService pricingService;
    @InjectMocks private ItemService items;
    @InjectMocks private OfferService offers;

    private final Item item = Item.builder().id(1L).imageUrl(OLD).build();
    private final Offer offer = Offer.builder().id(2L).imageUrl(OLD).build();
    private final MockMultipartFile file = new MockMultipartFile("image", new byte[] { 1 });

    @BeforeEach
    void setUp() {
        lenient().when(itemRepository.findByIdAndMerchantId(1L, STORE)).thenReturn(Optional.of(item));
        lenient().when(offerRepository.findByIdAndMerchantId(2L, STORE)).thenReturn(Optional.of(offer));
    }

    @Test
    void aRefusedFileLeavesTheOldPicture() {
        when(files.saveImage(any(), anyString()))
                .thenThrow(new IllegalArgumentException("File content is not a valid image"));
        assertThrows(IllegalArgumentException.class, () -> items.uploadItemImage(STORE, 1L, file));
        assertThrows(IllegalArgumentException.class, () -> offers.uploadOfferImage(STORE, 2L, file));
        verify(files, never()).deleteImage(any());
        assertEquals(OLD, item.getImageUrl());
    }

    @Test
    void theOldPictureGoesAfterTheNewOneIsSaved() {
        when(files.saveImage(any(), eq("items"))).thenReturn("/uploads/items/new.jpg");
        when(files.saveImage(any(), eq("offers"))).thenReturn("/uploads/offers/new.jpg");
        items.uploadItemImage(STORE, 1L, file);
        offers.uploadOfferImage(STORE, 2L, file);

        var order = inOrder(files, itemRepository, offerRepository);
        order.verify(itemRepository).save(item);
        order.verify(files).deleteImage(OLD);
        order.verify(offerRepository).save(offer);
        order.verify(files).deleteImage(OLD);
    }

    // The database refuses to delete an item that is part of an order.
    @Test
    void anItemThatStaysKeepsItsPicture() {
        doThrow(new DataIntegrityViolationException("order_items")).when(itemRepository).delete(item);
        assertThrows(DataIntegrityViolationException.class, () -> items.deleteItem(STORE, 1L));
        verify(files, never()).deleteImage(any());
    }

    // The refusal comes only when the transaction ends.
    @Test
    void aDeletedPictureWaitsForTheCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            items.deleteItem(STORE, 1L);
            offers.deleteOffer(STORE, 2L);
            verify(files, never()).deleteImage(any());
            TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCommit());
            verify(files, org.mockito.Mockito.times(2)).deleteImage(OLD);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
