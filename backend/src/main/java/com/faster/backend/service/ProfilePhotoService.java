package com.faster.backend.service;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * The public profile picture of a store or a driver, shown to customers.
 * It is separate from a driver's private verification photo.
 */
@Service
@RequiredArgsConstructor
public class ProfilePhotoService {

    private final UserRepository userRepository;
    private final FileStorageService fileStorageService;

    @Transactional
    public User upload(Long userId, MultipartFile file) {
        User user = find(userId);
        if (user.getRole() != User.Role.MERCHANT && user.getRole() != User.Role.DRIVER) {
            throw new BusinessException("Only stores and drivers have a profile picture");
        }
        return replace(user, fileStorageService.saveImage(file, "profiles"));
    }

    /** Also used by the admin to take down an unsuitable picture. */
    @Transactional
    public User remove(Long userId) {
        return replace(find(userId), null);
    }

    private User replace(User user, String photoUrl) {
        String old = user.getPhotoUrl();
        user.setPhotoUrl(photoUrl);
        userRepository.save(user);
        // Files cannot be rolled back, so the old one goes only after commit.
        if (old != null) {
            AfterCommit.run(() -> fileStorageService.deleteImage(old));
        }
        return user;
    }

    private User find(Long userId) {
        // Locked, so two uploads at once cannot lose track of a file.
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }
}
