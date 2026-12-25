package com.faster.backend.controller;

import com.faster.backend.dto.PublicMenuDTO;
import com.faster.backend.entity.User;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.service.MenuCacheService;
import com.faster.backend.service.OfferService;
import com.faster.backend.service.OrderService;
import com.faster.backend.service.StoreScheduleService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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
                                        data.put("phone", m.getPhone());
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

                userRepository.findById(merchantId)
                                .filter(OrderService::isStoreAvailable)
                                .orElseThrow(() -> new NotFoundException(
                                                "Store not found"));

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
}