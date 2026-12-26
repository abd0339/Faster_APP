package com.faster.backend.service;

import com.faster.backend.entity.Category;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CategoryService {

    private final CategoryRepository categoryRepository;
    private final UserRepository userRepository;
    private final ItemRepository itemRepository;
    private final MenuCacheService menuCacheService;
    private final OfferRepository offerRepository;

    // ─── Create ───────────────────────────────────────
    @Transactional
    public Category createCategory(Long merchantId,
                                   String name,
                                   String icon,
                                   Integer displayOrder) {

        // Check duplicate — ACTIVE rows only
        if (categoryRepository
                .existsByNameAndMerchantIdAndIsActiveTrue(name, merchantId)) {
            throw new BusinessException(
                "Category '" + name + "' already exists");
        }

        // If a soft-deleted row with same name exists → reactivate it
        Category existing = categoryRepository
                .findByNameAndMerchantId(name, merchantId)
                .orElse(null);

        if (existing != null) {
            existing.setIsActive(true);
            existing.setIcon(icon != null ? icon : existing.getIcon());
            existing.setDisplayOrder(
                displayOrder != null ? displayOrder : existing.getDisplayOrder());
            Category saved = categoryRepository.save(existing);
            menuCacheService.evictMenuCache(merchantId);
            return saved;
        }

        // Brand new row
        User merchant = getMerchant(merchantId);
        Category category = Category.builder()
                .merchant(merchant)
                .name(name)
                .icon(icon)
                .displayOrder(displayOrder != null ? displayOrder : 0)
                .isActive(true)
                .build();

        Category saved = categoryRepository.save(category);
        menuCacheService.evictMenuCache(merchantId);
        return saved;
    }

    // ─── Get all active categories ────────────────────
    public List<Category> getCategories(Long merchantId) {
    return categoryRepository
        .findByMerchantIdOrderByDisplayOrderAsc(merchantId);
}

    // ─── Update (name + icon + isActive) ──────────────
    @Transactional
    public Category updateCategory(Long merchantId,
                                   Long categoryId,
                                   String name,
                                   String icon,
                                   Integer displayOrder,
                                   Boolean isActive) {

        Category category = categoryRepository
                .findByIdAndMerchantId(categoryId, merchantId)
                .orElseThrow(() -> new NotFoundException("Category not found"));

        if (name != null && !name.isBlank()) {
            // Check name clash only against OTHER active categories
            boolean nameClash = categoryRepository
                    .existsByNameAndMerchantIdAndIsActiveTrue(name, merchantId)
                    && !category.getName().equals(name);
            if (nameClash) {
                throw new BusinessException(
                    "Category '" + name + "' already exists");
            }
            category.setName(name);
        }
        if (icon != null) {
            category.setIcon(icon);
        }
        if (isActive != null) {
            category.setIsActive(isActive);
        }
        if (displayOrder != null) {
            category.setDisplayOrder(displayOrder);
        }

        Category saved = categoryRepository.save(category);
        menuCacheService.evictMenuCache(merchantId);
        return saved;
    }

    // ─── Hard delete ──────────────────────────────────
    @Transactional
    public void deleteCategory(Long merchantId, Long categoryId) {
        Category category = categoryRepository
                .findByIdAndMerchantId(categoryId, merchantId)
                .orElseThrow(() -> new NotFoundException("Category not found"));

        // FIX (review 2026-11-01): Item.category is a non-nullable FK
        // with no cascade configured, so deleting a category that
        // still has items used to hit the DB and throw an unhandled
        // DataIntegrityViolationException — a raw 500 instead of a
        // clear, actionable error.
        if (itemRepository.existsByCategoryId(categoryId)) {
            throw new BusinessException(
                    "Cannot delete a category that still has items. "
                    + "Move or delete its items first.");
        }

        ItemService.requireNoOffer(category.getName(),
                offerRepository.findTitlesWithCategory(categoryId));

        categoryRepository.delete(category);
        menuCacheService.evictMenuCache(merchantId);
    }

    // ─── Helper ───────────────────────────────────────
    private User getMerchant(Long merchantId) {
        return userRepository.findById(merchantId)
                .orElseThrow(() -> new NotFoundException("Merchant not found"));
    }
}