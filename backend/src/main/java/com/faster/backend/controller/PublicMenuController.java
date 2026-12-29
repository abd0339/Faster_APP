package com.faster.backend.controller;

import com.faster.backend.dto.BrowseFilters;
import com.faster.backend.dto.BrowseResult;
import com.faster.backend.dto.PublicMenuDTO;
import com.faster.backend.dto.StoreReview;
import com.faster.backend.entity.StoreSchedule;
import com.faster.backend.entity.User;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.MenuCacheService;
import com.faster.backend.service.OfferService;
import com.faster.backend.service.OrderService;
import com.faster.backend.service.StoreDirectoryService;
import com.faster.backend.service.StoreReviewService;
import com.faster.backend.service.StoreScheduleService;
import com.faster.backend.util.BusinessDay;
import com.faster.backend.util.Paging;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// ─── PUBLIC — No JWT needed ───────────────────────────
// This is what customers see when they open a store
@RestController
@RequestMapping("/api/store")
@RequiredArgsConstructor
public class PublicMenuController {

        private final MenuCacheService menuCacheService;
        private final StoreScheduleService scheduleService;
        private final OfferService offerService;
        private final UserRepository userRepository;
        private final StoreDirectoryService directoryService;
        private final StoreReviewService reviewService;
        private final AuthenticatedUserResolver authResolver;

        // ─── GET /api/store/all ───────────────────────────
        // PUBLIC — Returns all active merchants for customer browse
        @GetMapping("/all")
        public ResponseEntity<?> getAllMerchants() {

                List<User> activeMerchants = userRepository
                                .findByRoleAndIsActiveTrue(User.Role.MERCHANT)
                                .stream()
                                .filter(m -> !Boolean.TRUE.equals(m.getIsBlocked()))
                                .toList();

                // One batched schedule query for every merchant here,
                // instead of 2 queries per merchant via isStoreOpenNow().
                Map<Long, Boolean> openStatus = scheduleService
                                .isStoreOpenNowBatch(
                                                activeMerchants.stream()
                                                                .map(User::getId)
                                                                .toList());

                // Return only safe public fields
                List<Map<String, Object>> result = activeMerchants.stream()
                                .map(m -> {
                                        Map<String, Object> data = new java.util.HashMap<>();
                                        data.put("id", m.getId());
                                        data.put("fullName", m.getFullName());
                                        data.put("photoUrl", m.getPhotoUrl());
                                        data.put("isOpen",
                                                        openStatus.getOrDefault(
                                                                        m.getId(), false));
                                        return data;
                                })
                                .toList();

                return ResponseEntity.ok(result);
        }

        // ─── GET /api/store/{merchantId}/menu ─────────────
        // Returns full cached menu for a merchant
        @GetMapping("/{merchantId}/menu")
        public ResponseEntity<?> getMenu(
                        @PathVariable Long merchantId) {

                requireVisible(merchantId);

                List<PublicMenuDTO.CategoryDTO> menu = menuCacheService
                                .getFullMenu(merchantId);

                Optional<String> closedMessage = scheduleService
                                .closedMessage(merchantId);

                return ResponseEntity.ok(Map.of(
                                "isOpen", closedMessage.isEmpty(),
                                "menu", menu,
                                "message", closedMessage.orElse("Store is open")));
        }

        // ─── GET /api/store/{merchantId}/status ───────────
        @GetMapping("/{merchantId}/status")
        public ResponseEntity<?> getStoreStatus(
                        @PathVariable Long merchantId) {

                Optional<String> closedMessage = scheduleService
                                .closedMessage(merchantId);

                return ResponseEntity.ok(Map.of(
                                "merchantId", merchantId,
                                "isOpen", closedMessage.isEmpty(),
                                "message", closedMessage.orElse("Store is open")));
        }

        // ─── GET /api/store/{merchantId}/offers ───────────
        @GetMapping("/{merchantId}/offers")
        public ResponseEntity<?> getLiveOffers(
                        @PathVariable Long merchantId) {

                return ResponseEntity.ok(
                                offerService.getLiveOffers(merchantId));
        }

        // ─── GET /api/store/browse ────────────────────────
        // The Stores page of the app: offers and stores, or what fits the
        // search in q. lat/lng: about where the customer is, optional.
        @GetMapping("/browse")
        public BrowseResult browse(
                        @RequestParam(required = false) String q,
                        BrowseFilters filters,
                        @RequestParam(required = false) Double lat,
                        @RequestParam(required = false) Double lng) {
                return directoryService.browse(q, filters, finite(lat), finite(lng));
        }

        // ─── GET /api/store/{merchantId}/details ──────────
        // Everything on the page of a store except its menu.
        @GetMapping("/{merchantId}/details")
        public Map<String, Object> getDetails(
                        @PathVariable Long merchantId,
                        @RequestParam(required = false) Double lat,
                        @RequestParam(required = false) Double lng,
                        Authentication auth) {

                StoreDirectoryService.StorePage page =
                                directoryService.page(merchantId, finite(lat), finite(lng));
                if (page == null) {
                        throw new NotFoundException("Store not found");
                }
                List<StoreSchedule> week = scheduleService.getSchedule(merchantId);

                Map<String, Object> details = new HashMap<>();
                details.put("store", page.card());
                details.put("offers", page.offers());
                details.put("popularItemIds", page.popularItemIds());
                details.put("address", page.store().getStoreAddress());
                details.put("latitude", page.store().getStoreLatitude());
                details.put("longitude", page.store().getStoreLongitude());
                details.put("openingText", StoreScheduleService.openingText(
                                week, ZonedDateTime.now(BusinessDay.ZONE)));
                details.put("hours", week);
                details.put("stars", reviewService.starCounts(merchantId));
                details.put("reviews", reviewService.newest(
                                merchantId, Long.MAX_VALUE, FIRST_REVIEWS, authResolver.resolveIdOrNull(auth)));
                return details;
        }

        private static final int FIRST_REVIEWS = 3;

        // ─── GET /api/store/{merchantId}/reviews ──────────
        // Newest first; before = the id of the last one the app has.
        @GetMapping("/{merchantId}/reviews")
        public List<StoreReview> getReviews(
                        @PathVariable Long merchantId,
                        @RequestParam(defaultValue = Paging.FROM_THE_NEWEST) long before,
                        Authentication auth) {
                requireVisible(merchantId);
                return reviewService.newest(merchantId, before, StoreReviewService.PAGE,
                                authResolver.resolveIdOrNull(auth));
        }

        private void requireVisible(Long merchantId) {
                userRepository.findById(merchantId)
                                .filter(OrderService::isStoreAvailable)
                                .orElseThrow(() -> new NotFoundException(
                                                "Store not found"));
        }

        // "1e400" is a valid number for JSON and URLs, but not a place.
        private static Double finite(Double value) {
                return value != null && Double.isFinite(value) ? value : null;
        }
}
