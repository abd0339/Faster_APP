package com.faster.backend.service;

import com.faster.backend.dto.StoreReview;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.OrderFeedback;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderFeedbackRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.AfterCommit;
import com.faster.backend.util.Paging;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Written reviews of a store. Only for customers who got an order from it,
 * once per order. Everybody can report one; an admin decides.
 */
@Service
@RequiredArgsConstructor
public class StoreReviewService {

    public static final int PAGE = 20;

    // So many people reported it: hidden until an admin has looked.
    private static final int REPORTS_TO_HIDE = 3;

    // Advertising and traps for other customers.
    private static final Pattern LINK = Pattern.compile(
            "(?i)https?:|www\\.|\\b[\\w-]+\\.(com|net|org|me|link|info|shop|app|lb)\\b");

    private final OrderFeedbackRepository feedbackRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final AdminAlerts adminAlerts;

    @Transactional(readOnly = true)
    public List<StoreReview> newest(Long storeId, long before, int limit, Long readerId) {
        return feedbackRepository.findPublicReviews(storeId, before, Paging.of(limit)).stream()
                .map(row -> new StoreReview(row.getId(), author(row.getFullName()), row.getStars(),
                        row.getText(), row.getCreatedAt(), row.getCustomerId().equals(readerId)))
                .toList();
    }

    /** How many customers gave 5, 4, 3, 2 and 1 stars. */
    @Transactional(readOnly = true)
    public List<Long> starCounts(Long storeId) {
        Long[] counts = {0L, 0L, 0L, 0L, 0L};
        for (Object[] row : feedbackRepository.countStoreStars(storeId)) {
            counts[5 - ((Number) row[0]).intValue()] = ((Number) row[1]).longValue();
        }
        return List.of(counts);
    }

    @Transactional(readOnly = true)
    public boolean canReview(Long storeId, Long customerId) {
        return orderToReview(storeId, customerId).isPresent();
    }

    @Transactional
    public void write(Long storeId, Long customerId, int stars, String text) {
        // Two taps at once would both find the same order.
        userRepository.findByIdForUpdate(customerId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        Order order = orderToReview(storeId, customerId).orElseThrow(() -> new BusinessException(
                "You can review a store once for every order it delivered to you"));

        OrderFeedback feedback = feedbackRepository.findByOrderId(order.getId())
                .orElseGet(() -> OrderFeedback.builder()
                        .orderId(order.getId())
                        .customerId(customerId)
                        .driverId(order.getDriver() != null ? order.getDriver().getId() : null)
                        .merchantId(storeId)
                        .resolved(false)
                        .build());
        feedback.setMerchantStars(stars);
        feedback.setStoreReview(checked(text));
        feedback.setStoreDone(true);
        feedbackRepository.save(feedback);
    }

    /** Takes the words away; the stars stay. */
    @Transactional
    public void removeOwn(Long reviewId, Long customerId) {
        OrderFeedback feedback = feedbackRepository.findByIdForUpdate(reviewId)
                .filter(review -> review.getCustomerId().equals(customerId))
                .orElseThrow(() -> new NotFoundException("Review not found"));
        feedback.setStoreReview(null);
        feedbackRepository.save(feedback);
        // Nothing is left for an admin to decide.
        feedbackRepository.deleteReports(reviewId);
    }

    @Transactional
    public void report(Long reviewId, Long userId) {
        // One report after the other, or two at once would not count each other.
        OrderFeedback feedback = feedbackRepository.findByIdForUpdate(reviewId)
                .filter(review -> review.getStoreReview() != null)
                .orElseThrow(() -> new NotFoundException("Review not found"));
        if (feedbackRepository.addReport(reviewId, userId) == 0) {
            return; // reported it before
        }
        long reports = feedbackRepository.countReports(reviewId);
        boolean hide = reports >= REPORTS_TO_HIDE && !Boolean.TRUE.equals(feedback.getReviewHidden());
        if (hide) {
            feedback.setReviewHidden(true);
            feedbackRepository.save(feedback);
        }
        if (reports == 1 || hide) {
            AfterCommit.run(() -> adminAlerts.send("A review was reported",
                    "Review " + reviewId + " was reported " + reports + " time(s)"
                            + (hide ? " and is hidden now" : "")
                            + ". Please look at it in the Feedback tab."));
        }
    }

    /** An admin decided; the reports are answered with it. */
    @Transactional
    public void setHidden(Long reviewId, boolean hidden) {
        OrderFeedback feedback = feedbackRepository.findById(reviewId)
                .orElseThrow(() -> new NotFoundException("Review not found"));
        feedback.setReviewHidden(hidden);
        feedbackRepository.save(feedback);
        feedbackRepository.deleteReports(reviewId);
    }

    private Optional<Order> orderToReview(Long storeId, Long customerId) {
        return orderRepository.findToReview(storeId, customerId, Paging.of(1)).stream().findFirst();
    }

    /** The text to save, or null without one. */
    static String checked(String text) {
        if (text == null) {
            return null;
        }
        String clean = text.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ")
                .replaceAll("\\n{3,}", "\n\n").strip();
        if (LINK.matcher(clean).find()) {
            throw new BusinessException("Please write your review without links");
        }
        return clean.isEmpty() ? null : clean;
    }

    static String author(String fullName) {
        String[] names = fullName == null ? new String[0] : fullName.strip().split("\\s+");
        if (names.length == 0 || names[0].isEmpty()) {
            return "Customer";
        }
        String last = names[names.length - 1];
        return names.length == 1 ? names[0]
                : names[0] + " " + last.substring(0, last.offsetByCodePoints(0, 1)) + ".";
    }
}
