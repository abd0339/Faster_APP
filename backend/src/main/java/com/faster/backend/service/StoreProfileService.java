package com.faster.backend.service;

import com.faster.backend.entity.User;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** The cover picture and the short text on the page of a store. */
@Service
@RequiredArgsConstructor
public class StoreProfileService {

    private final UserRepository userRepository;
    private final FileStorageService fileStorageService;

    @Transactional
    public User setDescription(Long storeId, String description) {
        User store = find(storeId);
        store.setStoreDescription(description == null || description.isBlank()
                ? null : description.strip());
        return userRepository.save(store);
    }

    @Transactional
    public User uploadCover(Long storeId, MultipartFile file) {
        User store = find(storeId);
        return replaceCover(store, fileStorageService.saveImage(file, "covers"));
    }

    /** Also used by the admin to take down an unsuitable picture. */
    @Transactional
    public User removeCover(Long storeId) {
        return replaceCover(find(storeId), null);
    }

    private User replaceCover(User store, String url) {
        String old = store.getStoreCoverUrl();
        store.setStoreCoverUrl(url);
        if (old != null) {
            AfterCommit.run(() -> fileStorageService.deleteImage(old));
        }
        return userRepository.save(store);
    }

    private User find(Long storeId) {
        // Locked, so two uploads at once cannot lose track of a file.
        return userRepository.findByIdForUpdate(storeId)
                .filter(user -> user.getRole() == User.Role.MERCHANT)
                .orElseThrow(() -> new NotFoundException("Store not found"));
    }
}
