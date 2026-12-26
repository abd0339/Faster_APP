package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.faster.backend.dto.AdminFeedbackResponse;
import com.faster.backend.entity.OrderFeedback;
import com.faster.backend.entity.User;
import com.faster.backend.repository.OrderFeedbackRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

/**
 * OrderFeedbackService.getAllFeedbackForAdmin -- the admin dashboard was
 * showing "Driver #7" / "Store #12" since OrderFeedback only stores raw
 * denormalized IDs with no @ManyToOne. This resolves driver/merchant
 * names in one batched query instead of one lookup per row.
 */
@ExtendWith(MockitoExtension.class)
class OrderFeedbackServiceAdminResponseTest {

    @Mock
    private OrderFeedbackRepository feedbackRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private UserRepository userRepository;

    private OrderFeedbackService feedbackService;

    private static final long DRIVER_ID = 7L;
    private static final long MERCHANT_ID = 12L;

    @BeforeEach
    void setUp() {
        feedbackService = new OrderFeedbackService(
                feedbackRepository, orderRepository, userRepository);
    }

    @Test
    void getAllFeedbackForAdmin_resolvesDriverAndMerchantNames() {
        OrderFeedback feedback = OrderFeedback.builder()
                .id(1L)
                .orderId(50L)
                .customerId(99L)
                .driverId(DRIVER_ID)
                .merchantId(MERCHANT_ID)
                .driverThumbsUp(false)
                .negativeNote("Never arrived")
                .resolved(false)
                .build();

        when(feedbackRepository.findAllByOrderByIdDesc(org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(feedback));

        User driver = User.builder().id(DRIVER_ID).fullName("Samir Khoury").build();
        User merchant = User.builder().id(MERCHANT_ID).fullName("Beirut Bites").build();
        // findAllById is called with a Set, whose iteration order isn't
        // fixed -- match on content, not a specific List/Set instance.
        when(userRepository.findAllById(org.mockito.ArgumentMatchers.argThat(
                ids -> {
                    var seen = new java.util.HashSet<Long>();
                    ids.forEach(id -> seen.add((Long) id));
                    return seen.equals(java.util.Set.of(DRIVER_ID, MERCHANT_ID));
                })))
                .thenReturn(List.of(driver, merchant));

        List<AdminFeedbackResponse> result = feedbackService.getAllFeedbackForAdmin();

        assertEquals(1, result.size());
        AdminFeedbackResponse response = result.get(0);
        assertEquals("Samir Khoury", response.getDriverName());
        assertEquals("Beirut Bites", response.getMerchantName());
        assertEquals(DRIVER_ID, response.getDriverId());
        assertEquals(MERCHANT_ID, response.getMerchantId());
    }

    @Test
    void getAllFeedbackForAdmin_leavesNamesNullWhenIdsAreNull() {
        OrderFeedback feedback = OrderFeedback.builder()
                .id(2L)
                .orderId(51L)
                .customerId(98L)
                .driverThumbsUp(true)
                .resolved(false)
                .build();

        when(feedbackRepository.findAllByOrderByIdDesc(org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(feedback));
        when(userRepository.findAllById(org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of());

        List<AdminFeedbackResponse> result = feedbackService.getAllFeedbackForAdmin();

        assertEquals(1, result.size());
        assertNull(result.get(0).getDriverName());
        assertNull(result.get(0).getMerchantName());
    }

    // An old complaint must not fall off the end of the list.
    @Test
    void openComplaintsComeEvenWhenTheyAreOld() {
        OrderFeedback old = OrderFeedback.builder().id(3L).driverThumbsUp(false).resolved(false).build();
        OrderFeedback recent = OrderFeedback.builder().id(900L).driverThumbsUp(true).build();
        when(feedbackRepository.findByDriverThumbsUpFalseAndResolvedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(old));
        when(feedbackRepository.findAllByOrderByIdDesc(org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(recent, old));

        assertEquals(List.of(3L, 900L), feedbackService.getAllFeedbackForAdmin().stream()
                .map(AdminFeedbackResponse::getId).toList());
    }
}
