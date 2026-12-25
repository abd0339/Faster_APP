package com.faster.backend.service;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changes the name on an account. For a store this is the store name
 * customers see.
 *
 * A driver's name is checked against their ID documents, so once the
 * documents are sent (SUBMITTED or APPROVED) only an admin can change it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NameService {

    public static final int MIN_LENGTH = 3;
    public static final int MAX_LENGTH = 50;

    private final UserRepository userRepository;

    @Transactional
    public User changeOwnName(Long userId, String newName) {
        User user = find(userId);
        if (user.getRole() == User.Role.DRIVER
                && (user.getVerificationStatus() == User.DriverVerificationStatus.SUBMITTED
                    || user.getVerificationStatus() == User.DriverVerificationStatus.APPROVED)) {
            throw new BusinessException(
                    "Your name must match your ID documents. To change it, please contact support.");
        }
        return apply(user, newName, "user");
    }

    @Transactional
    public User changeNameByAdmin(Long userId, String newName) {
        return apply(find(userId), newName, "admin");
    }

    /** Trims, joins repeated spaces, and checks the length and characters. */
    static String clean(String raw) {
        if (raw == null) {
            throw new BusinessException("Name is required");
        }
        String name = raw.strip().replaceAll("\\s+", " ");
        if (name.codePoints().anyMatch(Character::isISOControl)) {
            throw new BusinessException("Name contains characters that are not allowed");
        }
        int length = name.codePointCount(0, name.length());
        if (length < MIN_LENGTH || length > MAX_LENGTH) {
            throw new BusinessException(
                    "Name must be between " + MIN_LENGTH + " and " + MAX_LENGTH + " characters");
        }
        return name;
    }

    private User apply(User user, String newName, String by) {
        String name = clean(newName);
        if (!name.equals(user.getFullName())) {
            user.setFullName(name);
            userRepository.save(user);
            log.info("Name of user {} changed by {}", user.getId(), by);
        }
        return user;
    }

    private User find(Long userId) {
        // Locked, like every other change to a user that must not race.
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }
}
