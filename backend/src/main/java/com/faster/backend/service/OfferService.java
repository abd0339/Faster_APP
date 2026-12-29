package com.faster.backend.service;

import com.faster.backend.dto.OfferRequest;
import com.faster.backend.entity.Category;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.AfterCommit;
import com.faster.backend.util.BusinessDay;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class OfferService {

    private final OfferRepository offerRepository;
    private final UserRepository userRepository;
    private final CategoryRepository categoryRepository;
    private final ItemRepository itemRepository;
    private final FileStorageService fileStorageService;

    // ─── Create ───────────────────────────────────────
    @Transactional
    public Offer createOffer(Long merchantId,
                             String title,
                             String description,
                             BigDecimal discountPercent,
                             Offer.OfferType offerType,
                             LocalDateTime startDate,
                             LocalDateTime endDate,
                             Integer usageLimit,
                             List<Long> categoryIds,
                             List<Long> itemIds,
                             Offer.Scope scope) {

        requireChoice(scope, categoryIds, itemIds);
        requireLimits(startDate, endDate, usageLimit);

        validateDiscount(offerType, discountPercent);

        User merchant = userRepository.findById(merchantId)
                .orElseThrow(() ->
                    new NotFoundException("Merchant not found"));

        Offer offer = Offer.builder()
                .merchant(merchant)
                .title(title)
                .description(description)
                .discountPercent(discountPercent)
                .offerType(offerType != null
                    ? offerType : Offer.OfferType.PERCENTAGE)
                .startDate(startDate)
                .endDate(endDate)
                .usageLimit(usageLimit)
                .isActive(true)
                .build();

        // ─── Link categories ──────────────────────────
        if (categoryIds != null && !categoryIds.isEmpty()) {
            offer.setAppliedToCategories(resolveOwnedCategories(merchantId, categoryIds));
        }

        // ─── Link specific items ──────────────────────
        if (itemIds != null && !itemIds.isEmpty()) {
            offer.setAppliedToItems(resolveOwnedItems(merchantId, itemIds));
        }

        return offerRepository.save(offer);
    }

    // Empty lists mean the whole store, so a store that asked for certain items
    // and ticked none would give the discount on everything.
    private void requireChoice(Offer.Scope scope, List<Long> categoryIds, List<Long> itemIds) {
        if (scope == Offer.Scope.CATEGORIES && (categoryIds == null || categoryIds.isEmpty())) {
            throw new BusinessException("Choose at least one category for this offer");
        }
        if (scope == Offer.Scope.ITEMS && (itemIds == null || itemIds.isEmpty())) {
            throw new BusinessException("Choose at least one item for this offer");
        }
    }

    // Such an offer is saved but never works, and the store does not know why.
    private void requireLimits(LocalDateTime start, LocalDateTime end, Integer usageLimit) {
        if (start != null && end != null && !end.isAfter(start)) {
            throw new BusinessException("The offer must end after it starts");
        }
        if (usageLimit != null && usageLimit < 1) {
            throw new BusinessException("The usage limit must be at least 1");
        }
    }

    // Offers change what customers pay, so only accept ones that can be
    // calculated. Buy-X-get-Y has no quantities to calculate with.
    private void validateDiscount(Offer.OfferType type, BigDecimal discount) {
        if (type == Offer.OfferType.FREE_DELIVERY) {
            return;
        }
        if (type == Offer.OfferType.BUY_X_GET_Y) {
            throw new BusinessException("Buy X Get Y offers are not supported yet");
        }
        BigDecimal max = type == Offer.OfferType.FIXED_AMOUNT
                ? new BigDecimal("999.99")
                : new BigDecimal("100");
        if (discount == null
                || discount.compareTo(new BigDecimal("0.01")) < 0
                || discount.compareTo(max) > 0) {
            throw new BusinessException(
                    "Discount must be between 0.01 and " + max.toPlainString());
        }
    }

    // ─── Ownership-scoped bulk lookups ────────────────
    // M3-style fix: findAllById(ids) has no merchant filter at all,
    // so a merchant could link another merchant's categories/items
    // to their own offer just by guessing/incrementing IDs. These
    // resolve through the merchant-scoped repository methods instead,
    // and reject the whole request (not just silently drop the bad
    // ones) if any requested id doesn't actually belong to this
    // merchant — a merchant silently getting fewer links than they
    // asked for, with no error, is its own kind of confusing bug.
    private List<Category> resolveOwnedCategories(Long merchantId, List<Long> categoryIds) {
        List<Category> found = categoryRepository.findByIdInAndMerchantId(categoryIds, merchantId);
        if (found.size() != new HashSet<>(categoryIds).size()) {
            throw new BusinessException(
                    "One or more categories were not found in your store");
        }
        return found;
    }

    private List<Item> resolveOwnedItems(Long merchantId, List<Long> itemIds) {
        List<Item> found = itemRepository.findByIdInAndMerchantId(itemIds, merchantId);
        if (found.size() != new HashSet<>(itemIds).size()) {
            throw new BusinessException(
                    "One or more items were not found in your store");
        }
        return found;
    }

    // ─── Update ───────────────────────────────────────
    @Transactional
    public Offer updateOffer(Long merchantId,
                             Long offerId,
                             String title,
                             String description,
                             BigDecimal discountPercent,
                             Offer.OfferType offerType,
                             LocalDateTime startDate,
                             LocalDateTime endDate,
                             Integer usageLimit,
                             List<Long> categoryIds,
                             List<Long> itemIds,
                             Offer.Scope scope) {

        requireChoice(scope, categoryIds, itemIds);
        requireLimits(startDate, endDate, usageLimit);

        Offer offer = offerRepository
                .findByIdAndMerchantId(offerId, merchantId)
                .orElseThrow(() ->
                    new NotFoundException("Offer not found"));

        validateDiscount(
                offerType != null ? offerType : offer.getOfferType(),
                discountPercent != null ? discountPercent : offer.getDiscountPercent());

        if (title != null && !title.isBlank()) {
            offer.setTitle(title);
        }
        if (description != null) {
            offer.setDescription(description);
        }
        if (discountPercent != null) {
            offer.setDiscountPercent(discountPercent);
        }
        if (offerType != null) {
            offer.setOfferType(offerType);
        }
        // The form sends these three every time: without a value it is cleared.
        offer.setStartDate(startDate);
        offer.setEndDate(endDate);
        offer.setUsageLimit(usageLimit);

        // ─── Update categories ────────────────────────
        if (categoryIds != null) {
            offer.setAppliedToCategories(
                categoryIds.isEmpty()
                    ? new ArrayList<>()
                    : resolveOwnedCategories(merchantId, categoryIds));
        }

        // ─── Update items ─────────────────────────────
        if (itemIds != null) {
            offer.setAppliedToItems(
                itemIds.isEmpty()
                    ? new ArrayList<>()
                    : resolveOwnedItems(merchantId, itemIds));
        }

        return offerRepository.save(offer);
    }

    // ─── Combination: create, or change one ───────────
    @Transactional
    public Offer saveCombo(Long merchantId, Long offerId, OfferRequest request) {
        requireLimits(request.getStartDate(), request.getEndDate(), request.getUsageLimit());
        validateDiscount(request.getOfferType(), request.getDiscountPercent());

        Offer offer;
        if (offerId == null) {
            offer = Offer.builder()
                    .merchant(userRepository.findById(merchantId)
                            .orElseThrow(() -> new NotFoundException("Merchant not found")))
                    .isActive(true)
                    .build();
        } else {
            offer = offerRepository.findByIdAndMerchantId(offerId, merchantId)
                    .orElseThrow(() -> new NotFoundException("Offer not found"));
            if (!offer.isCombo()) {
                throw new BusinessException(
                        "This offer is not a combination. Please create a new one.");
            }
        }

        // An app from before combinations sends none: the items stay.
        if (offerId == null || request.getComboItems() != null) {
            setComboItems(merchantId, offer, request.getComboItems());
        }
        offer.setTitle(request.getTitle());
        offer.setDescription(request.getDescription());
        offer.setOfferType(request.getOfferType() != null
                ? request.getOfferType() : Offer.OfferType.PERCENTAGE);
        offer.setDiscountPercent(offer.getOfferType() == Offer.OfferType.FREE_DELIVERY
                ? null : request.getDiscountPercent());
        offer.setStartDate(request.getStartDate());
        offer.setEndDate(request.getEndDate());
        offer.setUsageLimit(request.getUsageLimit());

        if (offer.getOfferType() == Offer.OfferType.FIXED_AMOUNT
                && offer.getDiscountPercent().compareTo(PricingService.comboPrice(offer)) >= 0) {
            throw new BusinessException("The discount must be lower than the price of the combination ($"
                    + PricingService.comboPrice(offer) + ")");
        }
        return offerRepository.save(offer);
    }

    private void setComboItems(Long merchantId, Offer offer, List<OfferRequest.ComboLine> lines) {
        Map<Long, Integer> quantities = new HashMap<>();
        if (lines != null) {
            lines.forEach(line -> quantities.merge(line.getItemId(), line.getQuantity(), Integer::sum));
        }
        if (quantities.values().stream().mapToInt(Integer::intValue).sum() < 2) {
            throw new BusinessException("Choose at least two pieces for this combination");
        }
        offer.setAppliedToItems(resolveOwnedItems(merchantId, List.copyOf(quantities.keySet())));
        offer.setAppliedToCategories(new ArrayList<>());
        offer.setComboQuantities(quantities);
    }

    public boolean isCombo(Long merchantId, Long offerId) {
        return offerRepository.findByIdAndMerchantId(offerId, merchantId)
                .map(Offer::isCombo).orElse(false);
    }

    // ─── Upload image ─────────────────────────────────
    @Transactional
    public Offer uploadOfferImage(Long merchantId,
                                  Long offerId,
                                  MultipartFile image) {
        Offer offer = offerRepository
                .findByIdAndMerchantId(offerId, merchantId)
                .orElseThrow(() ->
                    new NotFoundException("Offer not found"));

        String old = offer.getImageUrl();
        offer.setImageUrl(fileStorageService.saveImage(image, "offers"));

        Offer saved = offerRepository.save(offer);
        AfterCommit.run(() -> fileStorageService.deleteImage(old));
        return saved;
    }

    // ─── Get live offers ──────────────────────────────
    public List<Offer> getLiveOffers(Long merchantId) {
        return offerRepository.findLiveOffers(
            merchantId, BusinessDay.now());
    }

    // ─── Get all offers ───────────────────────────────
    public List<Offer> getAllOffers(Long merchantId) {
        return offerRepository
            .findByMerchantIdOrderByCreatedAtDesc(merchantId);
    }

    // ─── Toggle ───────────────────────────────────────
    @Transactional
    public Offer toggleOffer(Long merchantId, Long offerId) {
        Offer offer = offerRepository
                .findByIdAndMerchantId(offerId, merchantId)
                .orElseThrow(() ->
                    new NotFoundException("Offer not found"));
        offer.setIsActive(!offer.getIsActive());
        return offerRepository.save(offer);
    }

    // ─── Delete ───────────────────────────────────────
    @Transactional
    public void deleteOffer(Long merchantId, Long offerId) {
        Offer offer = offerRepository
                .findByIdAndMerchantId(offerId, merchantId)
                .orElseThrow(() ->
                    new NotFoundException("Offer not found"));
        String image = offer.getImageUrl();
        offerRepository.delete(offer);
        AfterCommit.run(() -> fileStorageService.deleteImage(image));
    }

    // ─── Auto-expire every hour ───────────────────────
    @Scheduled(fixedRate = 3600000)
    @Transactional
    public void autoExpireOffers() {
        int count = offerRepository
            .expireOldOffers(BusinessDay.now());
        if (count > 0) {
            log.info("Auto-expired {} offers", count);
        }
    }
}