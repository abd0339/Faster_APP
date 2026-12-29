package com.faster.backend.controller;

import com.faster.backend.entity.User;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.StoreProfileService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashMap;
import java.util.Map;

/** The store's own page: its cover picture and a short text. */
@RestController
@RequestMapping("/api/merchant/store")
@RequiredArgsConstructor
public class MerchantStoreController {

    private final StoreProfileService profileService;
    private final AuthenticatedUserResolver authResolver;

    @GetMapping
    public Map<String, Object> get(Authentication auth) {
        return page(authResolver.resolve(auth));
    }

    @PutMapping
    public Map<String, Object> update(@Valid @RequestBody StorePageRequest request, Authentication auth) {
        return page(profileService.setDescription(
                authResolver.resolveId(auth), request.getDescription()));
    }

    @PostMapping("/cover")
    public Map<String, Object> uploadCover(@RequestParam("image") MultipartFile image, Authentication auth) {
        return page(profileService.uploadCover(authResolver.resolveId(auth), image));
    }

    @DeleteMapping("/cover")
    public Map<String, Object> removeCover(Authentication auth) {
        return page(profileService.removeCover(authResolver.resolveId(auth)));
    }

    private static Map<String, Object> page(User store) {
        Map<String, Object> page = new HashMap<>();
        page.put("coverUrl", store.getStoreCoverUrl());
        page.put("description", store.getStoreDescription());
        return page;
    }

    @Data
    public static class StorePageRequest {
        @Size(max = 300, message = "The text is too long (300 characters max)")
        private String description;
    }
}
