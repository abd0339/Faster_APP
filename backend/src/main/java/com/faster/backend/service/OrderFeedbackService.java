package com.faster.backend.service;

import com.faster.backend.dto.AdminFeedbackResponse;
import com.faster.backend.entity.DriverTag;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.OrderFeedback;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderFeedbackRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.Paging;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OrderFeedbackService {

    private final OrderFeedbackRepository feedbackRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;

    // ─────────────────────────────────────────────────
    // SUBMIT FEEDBACK
    // Only the order's own customer can submit, only once
    // per order, only after DELIVERED.
    // ─────────────────────────────────────────────────
    @Transactional
    public OrderFeedback submitFeedback(
            Long orderId,
            Long customerId,
            Boolean driverThumbsUp,
            String negativeNote,
            Integer driverStars,
            Integer merchantStars,
            String storeReview) {

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));

        if (order.getCustomer() == null
                || !order.getCustomer().getId().equals(customerId)) {
            throw new ForbiddenException(
                    "Not authorized to leave feedback for this order");
        }

        if (order.getStatus() != Order.OrderStatus.DELIVERED) {
            throw new BusinessException(
                    "Feedback can only be left after the order is delivered");
        }

        if (feedbackRepository.existsByOrderId(orderId)) {
            throw new BusinessException(
                    "Feedback has already been submitted for this order");
        }

        // Negative feedback requires an explanatory note —
        // this is the one hard rule, everything else is optional
        if (Boolean.FALSE.equals(driverThumbsUp)
                && (negativeNote == null || negativeNote.isBlank())) {
            throw new BusinessException(
                    "Please explain what went wrong so we can help");
        }

        if (driverStars != null && (driverStars < 1 || driverStars > 5)) {
            throw new BusinessException("Driver rating must be 1-5 stars");
        }
        if (merchantStars != null && (merchantStars < 1 || merchantStars > 5)) {
            throw new BusinessException("Merchant rating must be 1-5 stars");
        }

        OrderFeedback feedback = OrderFeedback.builder()
                .orderId(orderId)
                .customerId(customerId)
                .driverId(order.getDriver() != null
                        ? order.getDriver().getId() : null)
                .merchantId(order.getMerchant() != null
                        ? order.getMerchant().getId() : null)
                .driverThumbsUp(driverThumbsUp)
                .negativeNote(negativeNote)
                .driverStars(driverStars)
                .merchantStars(merchantStars)
                .storeReview(merchantStars != null && order.getMerchant() != null
                        ? StoreReviewService.checked(storeReview) : null)
                .resolved(false)
                .storeDone(true)
                .driverDone(true)
                .build();

        return feedbackRepository.save(feedback);
    }

    // ─────────────────────────────────────────────────
    // THE TWO STEPS AFTER A DELIVERY
    // First the store, then the driver. Without stars the step was
    // skipped, which is remembered so that nobody is asked twice.
    // ─────────────────────────────────────────────────
    @Transactional
    public void reviewStore(Long orderId, Long customerId, Integer stars, String text) {
        OrderFeedback feedback = stepOf(orderId, customerId);
        if (feedback.getMerchantId() == null) {
            throw new BusinessException("This order was not from a store");
        }
        if (stars != null) {
            if (feedback.getMerchantStars() != null) {
                throw new BusinessException("You have already reviewed the store for this order");
            }
            feedback.setMerchantStars(stars);
            feedback.setStoreReview(StoreReviewService.checked(text));
        }
        feedback.setStoreDone(true);
    }

    @Transactional
    public void reviewDriver(Long orderId, Long customerId, Integer stars,
            Set<DriverTag> tags, String note) {
        OrderFeedback feedback = stepOf(orderId, customerId);
        feedback.setDriverDone(true);
        if (stars == null) {
            return;
        }
        if (feedback.getDriverStars() != null) {
            throw new BusinessException("You have already reviewed the driver for this order");
        }
        String words = note == null || note.isBlank() ? null : note.strip();
        Set<DriverTag> chosen = tags == null ? Set.of() : tags;
        boolean happy = stars >= 4;
        if (chosen.stream().anyMatch(tag -> tag == null || tag.isCompliment() != happy)) {
            throw new BusinessException("These words do not go with this number of stars");
        }
        boolean unhappy = stars <= 2;
        if (unhappy && chosen.isEmpty() && words == null) {
            throw new BusinessException("Please tell us what went wrong so we can help");
        }
        feedback.setDriverStars(stars);
        feedback.setDriverThumbsUp(happy ? Boolean.TRUE : unhappy ? Boolean.FALSE : null);
        feedback.setNegativeNote(happy ? null : words);
        chosen.forEach(tag -> feedbackRepository.addTag(feedback.getId(), tag.name()));
    }

    private OrderFeedback stepOf(Long orderId, Long customerId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));
        if (order.getCustomer() == null || !order.getCustomer().getId().equals(customerId)) {
            throw new ForbiddenException("Not authorized to leave feedback for this order");
        }
        if (order.getStatus() != Order.OrderStatus.DELIVERED) {
            throw new BusinessException("Feedback can only be left after the order is delivered");
        }
        feedbackRepository.startFor(orderId, LocalDateTime.now());
        return feedbackRepository.findByOrderIdForUpdate(orderId);
    }

    /** What the customer said most often about this driver. */
    public List<Compliment> compliments(Long driverId) {
        return feedbackRepository.countDriverTags(driverId).stream()
                .map(row -> new Compliment(DriverTag.valueOf((String) row[0]), ((Number) row[1]).longValue()))
                .filter(compliment -> compliment.tag().isCompliment())
                .toList();
    }

    public record Compliment(DriverTag tag, long count) {
    }

    // ─────────────────────────────────────────────────
    // ADMIN — everything still open, then the newest
    // ─────────────────────────────────────────────────
    private List<OrderFeedback> getFeedbackToRead(Map<Long, Long> reports) {
        Map<Long, OrderFeedback> feedback = new LinkedHashMap<>();
        getUnresolvedNegativeFeedback().forEach(f -> feedback.put(f.getId(), f));
        feedbackRepository.findAllById(reports.keySet()).forEach(f -> feedback.put(f.getId(), f));
        feedbackRepository.findNewestAnswered(Paging.of(NEWEST))
                .forEach(f -> feedback.putIfAbsent(f.getId(), f));
        return List.copyOf(feedback.values());
    }

    private static final int NEWEST = 200;

    // ─────────────────────────────────────────────────
    // ADMIN — same list, with driver/merchant names resolved
    // FIX: the admin dashboard showed "Driver #7" / "Store #12" since
    // OrderFeedback only stores the raw denormalized IDs. One batched
    // findAllById for every distinct driver/merchant ID across the whole
    // list (not one lookup per row) avoids trading that gap for an N+1.
    // ─────────────────────────────────────────────────
    public List<AdminFeedbackResponse> getAllFeedbackForAdmin() {
        // Review id → how many people reported it
        Map<Long, Long> reports = feedbackRepository.countAllReports().stream()
                .collect(Collectors.toMap(row -> ((Number) row[0]).longValue(),
                        row -> ((Number) row[1]).longValue()));
        List<OrderFeedback> feedback = getFeedbackToRead(reports);

        Set<Long> userIds = new HashSet<>();
        for (OrderFeedback f : feedback) {
            if (f.getDriverId() != null) userIds.add(f.getDriverId());
            if (f.getMerchantId() != null) userIds.add(f.getMerchantId());
        }

        Map<Long, String> namesById = userRepository.findAllById(userIds)
                .stream()
                .collect(Collectors.toMap(User::getId, User::getFullName));

        Map<Long, List<String>> tags = feedback.isEmpty() ? Map.of()
                : feedbackRepository.findTags(feedback.stream().map(OrderFeedback::getId).toList())
                        .stream().collect(Collectors.groupingBy(row -> ((Number) row[0]).longValue(),
                                Collectors.mapping(row -> (String) row[1], Collectors.toList())));

        return feedback.stream()
                .map(f -> AdminFeedbackResponse.from(
                        f,
                        namesById.get(f.getDriverId()),
                        namesById.get(f.getMerchantId()),
                        reports.getOrDefault(f.getId(), 0L),
                        tags.getOrDefault(f.getId(), List.of())))
                .collect(Collectors.toList());
    }

    // ─────────────────────────────────────────────────
    // ADMIN — the queue that actually needs attention
    // ─────────────────────────────────────────────────
    public List<OrderFeedback> getUnresolvedNegativeFeedback() {
        return feedbackRepository
                .findByDriverThumbsUpFalseAndResolvedFalseOrderByCreatedAtAsc();
    }

    // ─────────────────────────────────────────────────
    // ADMIN — mark a negative feedback item resolved
    // ─────────────────────────────────────────────────
    @Transactional
    public OrderFeedback resolveFeedback(Long feedbackId, Long adminId) {
        OrderFeedback feedback = feedbackRepository.findById(feedbackId)
                .orElseThrow(() -> new NotFoundException("Feedback not found"));

        feedback.setResolved(true);
        feedback.setResolvedAt(LocalDateTime.now());
        feedback.setResolvedByAdminId(adminId);

        return feedbackRepository.save(feedback);
    }

    // ─────────────────────────────────────────────────
    // Driver's average rating — used on driver profile /
    // admin driver detail view
    // ─────────────────────────────────────────────────
    public Map<String, Object> getDriverRatingSummary(Long driverId) {
        Double avg = feedbackRepository.getDriverAverageRating(driverId);
        Long count = feedbackRepository.getDriverRatingCount(driverId);
        return Map.of(
                "averageRating", Math.round(avg * 10) / 10.0,
                "ratingCount", count);
    }

    // ─────────────────────────────────────────────────
    // Merchant's average rating
    // ─────────────────────────────────────────────────
    public Map<String, Object> getMerchantRatingSummary(Long merchantId) {
        Double avg = feedbackRepository.getMerchantAverageRating(merchantId);
        Long count = feedbackRepository.getMerchantRatingCount(merchantId);
        return Map.of(
                "averageRating", Math.round(avg * 10) / 10.0,
                "ratingCount", count);
    }
}