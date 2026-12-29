package com.faster.backend.service;

import com.faster.backend.entity.DriverDocumentType;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.repository.DeviceTokenRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.LedgerRepository;
import com.faster.backend.repository.MessageLogRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.OrderFeedbackRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.OtpVerificationRepository;
import com.faster.backend.repository.StoreScheduleRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.LiveSessions;
import com.faster.backend.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Lets users delete their own account. What is kept must match section 14 of
 * the Terms and section 5 of the Privacy Policy (frontend/web).
 *
 * <ul>
 * <li>Nothing ever ordered, driven or sold: everything is deleted.
 * <li>Customers with orders: their name, phone and email are erased; the
 * orders stay for the accounts.
 * <li>Drivers and stores with orders: the account is closed but stays
 * identifiable, because the commission records are about them.
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountService {

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final LedgerRepository ledgerRepository;
    private final DeviceTokenRepository deviceTokenRepository;
    private final OtpVerificationRepository otpRepository;
    private final MessageLogRepository messageLogRepository;
    private final OfferRepository offerRepository;
    private final ItemRepository itemRepository;
    private final CategoryRepository categoryRepository;
    private final StoreScheduleRepository scheduleRepository;
    private final OrderFeedbackRepository feedbackRepository;
    private final DriverService driverService;
    private final MenuCacheService menuCacheService;
    private final FileStorageService fileStorageService;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final LiveSessions liveSessions;

    @Transactional
    public void deleteAccount(Long userId, String password) {
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        if (user.getRole() == User.Role.ADMIN) {
            throw new BusinessException("Admin accounts cannot be deleted here");
        }
        if (!passwordEncoder.matches(password, user.getPassword())) {
            throw new BusinessException("Incorrect password. Please try again");
        }
        requireNothingPending(user);

        // Taken now: a customer's address is erased below.
        String signedIn = user.getEmail();
        afterCommit(() -> liveSessions.closeAll(signedIn));

        // Taken now: a customer's address is erased below.
        if (Boolean.TRUE.equals(user.getIsEmailVerified())) {
            String to = user.getEmail();
            String name = user.getFullName();
            AfterCommit.run(() -> emailService.sendAccountDeleted(to, name));
        }

        if (user.getRole() == User.Role.DRIVER) {
            driverService.removeFromDispatch(user);
        }
        deviceTokenRepository.deleteByUserId(userId);
        otpRepository.deleteAllByUserId(userId);
        messageLogRepository.deleteByRecipientPhone(user.getPhone());
        feedbackRepository.eraseReviewsOf(userId);
        feedbackRepository.deleteReportsOf(userId);

        boolean hasHistory = orderRepository.existsForUser(userId)
                || ledgerRepository.existsByUserId(userId);
        if (!hasHistory || user.getRole() == User.Role.CUSTOMER) {
            orderRepository.eraseContactPhone(user.getPhone());
        }
        if (!hasHistory) {
            deleteEverything(user);
        } else {
            String photo = user.getPhotoUrl();
            if (photo != null) {
                user.setPhotoUrl(null);
                afterCommit(() -> fileStorageService.deleteImage(photo));
            }
            String cover = user.getStoreCoverUrl();
            if (cover != null) {
                user.setStoreCoverUrl(null);
                afterCommit(() -> fileStorageService.deleteImage(cover));
            }
            if (user.getRole() == User.Role.CUSTOMER) {
                user.setFullName("Deleted user");
                user.setPhone("deleted-" + userId);
                user.setEmail("deleted-" + userId + "@deleted.invalid");
            }
            user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
            user.setPasswordChangedAt(LocalDateTime.now());
            user.setIsActive(false);
            userRepository.save(user);
        }
        log.info("Account {} ({}) deleted by its owner, history kept: {}",
                userId, user.getRole(), hasHistory);
    }

    private void requireNothingPending(User user) {
        if (orderRepository.existsUnfinishedForUser(user.getId())) {
            throw new BusinessException(
                    "You still have an order in progress or under review. "
                            + "You can delete your account once it is finished.");
        }
        if (user.getRole() == User.Role.MERCHANT
                && !orderRepository.findUnbilledDeliveries(
                        user.getId(), LocalDateTime.now()).isEmpty()) {
            throw new BusinessException(
                    "Your latest sales are billed at midnight. "
                            + "Please settle them tomorrow, then delete your account.");
        }

        BigDecimal balance = user.getRole() == User.Role.MERCHANT
                ? ledgerRepository.getLatestBalance(user.getId())
                : user.getDebtAmount();
        if (balance != null && balance.signum() > 0) {
            throw new BusinessException("Please settle your balance of $" + balance
                    + " first, then delete your account.");
        }
        if (balance != null && balance.signum() < 0) {
            throw new BusinessException("We still owe you $" + balance.negate()
                    + ". Please contact support before deleting your account.");
        }
    }

    private void deleteEverything(User user) {
        Long userId = user.getId();
        List<String> publicImages = new ArrayList<>();
        publicImages.add(user.getPhotoUrl());
        publicImages.add(user.getStoreCoverUrl());

        List<Offer> offers = offerRepository.findByMerchantIdOrderByCreatedAtDesc(userId);
        offers.forEach(offer -> publicImages.add(offer.getImageUrl()));
        offerRepository.deleteAll(offers);
        offerRepository.flush();

        List<Item> items = itemRepository.findByMerchantIdOrderByDisplayOrderAsc(userId);
        items.forEach(item -> publicImages.add(item.getImageUrl()));
        itemRepository.deleteAll(items);
        itemRepository.flush();

        categoryRepository.deleteAll(
                categoryRepository.findByMerchantIdOrderByDisplayOrderAsc(userId));
        scheduleRepository.deleteAll(
                scheduleRepository.findByMerchantIdOrderByDayOfWeekAsc(userId));

        List<String> documents = new ArrayList<>();
        for (DriverDocumentType type : DriverDocumentType.values()) {
            documents.add(type.get(user));
        }
        userRepository.delete(user);
        userRepository.flush();

        menuCacheService.evictMenuCache(userId);
        afterCommit(() -> {
            publicImages.stream().filter(Objects::nonNull)
                    .forEach(fileStorageService::deleteImage);
            documents.stream().filter(Objects::nonNull)
                    .forEach(fileStorageService::deletePrivateImage);
        });
    }

    // Files cannot be rolled back, so they go last.
    private static void afterCommit(Runnable action) {
        AfterCommit.run(action);
    }
}
