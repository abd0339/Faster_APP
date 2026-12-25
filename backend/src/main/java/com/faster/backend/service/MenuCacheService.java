package com.faster.backend.service;

import com.faster.backend.dto.PublicMenuDTO;
import com.faster.backend.entity.Category;
import com.faster.backend.entity.Item;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

@Slf4j
@Service
@RequiredArgsConstructor
public class MenuCacheService {

    // Holds the finished public menu (DTOs), not entities: entities hide
    // their items from JSON and came back from Redis as plain maps, so a
    // cached menu failed to load. RedisConfig gives this cache its own
    // typed serializer.
    public static final String CACHE = "storeMenu";

    private final CategoryRepository categoryRepository;
    private final CacheManager cacheManager;

    // ─── Get full public menu (cached 5 min in Redis) ─
    // Cache key: "storeMenu::123" (merchantId)
    @Cacheable(value = CACHE, key = "#merchantId")
    public List<PublicMenuDTO.CategoryDTO> getFullMenu(Long merchantId) {
        return categoryRepository.findFullMenuByMerchantId(merchantId).stream()
                .filter(cat -> Boolean.TRUE.equals(cat.getIsActive()))
                .map(MenuCacheService::toDto)
                .toList();
    }

    private static PublicMenuDTO.CategoryDTO toDto(Category cat) {
        List<PublicMenuDTO.ItemDTO> items = cat.getItems() == null
                ? List.of()
                : cat.getItems().stream()
                        .filter(item -> Boolean.TRUE.equals(item.getIsAvailable())
                                && !Boolean.TRUE.equals(item.getIsSnoozed()))
                        .sorted(Comparator.comparingInt(item ->
                                item.getDisplayOrder() != null ? item.getDisplayOrder() : 0))
                        .map(MenuCacheService::toDto)
                        .toList();
        return PublicMenuDTO.CategoryDTO.builder()
                .id(cat.getId())
                .name(cat.getName())
                .icon(cat.getIcon())
                .displayOrder(cat.getDisplayOrder())
                .items(items)
                .build();
    }

    private static PublicMenuDTO.ItemDTO toDto(Item item) {
        return PublicMenuDTO.ItemDTO.builder()
                .id(item.getId())
                .name(item.getName())
                .description(item.getDescription())
                .price(item.getPrice())
                .imageUrl(item.getImageUrl())
                .isAvailable(item.getIsAvailable())
                .isSnoozed(item.getIsSnoozed())
                .prepTimeMinutes(item.getPrepTimeMinutes())
                .stockQuantity(item.getStockQuantity())
                .displayOrder(item.getDisplayOrder())
                .build();
    }

    // ─── Evict cache when menu changes ───────────────
    // After the commit: done earlier, a request in between could put the
    // old menu straight back for 5 minutes. The change is already saved by
    // then, so a Redis failure is only logged (entries expire in 5 minutes).
    public void evictMenuCache(Long merchantId) {
        AfterCommit.run(() -> onCache(cache -> cache.evict(merchantId)));
    }

    // ─── Clear ALL menu caches (admin use) ───────────
    public void clearAllMenuCaches() {
        AfterCommit.run(() -> onCache(Cache::clear));
    }

    private void onCache(Consumer<Cache> action) {
        try {
            Cache cache = cacheManager.getCache(CACHE);
            if (cache != null) {
                action.accept(cache);
            }
        } catch (RuntimeException e) {
            log.error("Menu cache not cleared; an old menu may show for up to 5 minutes: {}",
                    e.getMessage());
        }
    }
}
