package com.faster.backend.controller;

import com.faster.backend.dto.MerchantLocationRequest;
import com.faster.backend.entity.User;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.MerchantLocationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/merchant/location")
@RequiredArgsConstructor
public class MerchantLocationController {

    private final MerchantLocationService locationService;
    private final AuthenticatedUserResolver authResolver;

    // ─── PUT /api/merchant/location ───────────────────
    // One-time (or whenever the store moves) map-pin set.
    // Used by PricingService as the pickup point for every
    // LOGISTICS order from this store, instead of the flat
    // minimum-fee fallback.
    @PutMapping
    public ResponseEntity<?> setLocation(
            @Valid @RequestBody MerchantLocationRequest req,
            Authentication auth) {

        Long merchantId = authResolver.resolveId(auth);
        User merchant = locationService.setLocation(
                merchantId, req.getLatitude(), req.getLongitude(), req.getAddress());

        return ResponseEntity.ok(place(merchant));
    }

    // ─── GET /api/merchant/location ───────────────────
    @GetMapping
    public ResponseEntity<?> getLocation(Authentication auth) {
        Long merchantId = authResolver.resolveId(auth);
        User merchant = locationService.getLocation(merchantId);

        return ResponseEntity.ok(place(merchant));
    }

    // A new store has no pin yet, and Map.of() refuses null values.
    private static Map<String, Object> place(User merchant) {
        Map<String, Object> place = new LinkedHashMap<>();
        place.put("storeLatitude", merchant.getStoreLatitude());
        place.put("storeLongitude", merchant.getStoreLongitude());
        place.put("storeAddress", merchant.getStoreAddress() != null
                ? merchant.getStoreAddress() : "");
        return place;
    }
}
