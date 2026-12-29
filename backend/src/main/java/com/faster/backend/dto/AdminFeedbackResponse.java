package com.faster.backend.dto;

import com.faster.backend.entity.OrderFeedback;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

// Same fields as OrderFeedback, plus driverName/merchantName -- the
// entity only stores driverId/merchantId (denormalized straight off the
// order, deliberately with no @ManyToOne, so admin/driver queries never
// need to join through Order). The admin dashboard was showing "Driver
// #7" / "Store #12" instead of an actual name because nothing upstream
// ever resolved those IDs; OrderFeedbackService.getAllFeedbackForAdmin
// batches that resolution in one query instead of one lookup per row.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminFeedbackResponse {

    private Long id;
    private Long orderId;
    private Long customerId;
    private Long driverId;
    private String driverName;
    private Long merchantId;
    private String merchantName;
    private Boolean driverThumbsUp;
    private String negativeNote;
    private List<String> driverTags;
    private Integer driverStars;
    private Integer merchantStars;
    private String storeReview;
    private Boolean reviewHidden;
    private Long reviewReports;
    private Boolean resolved;
    private LocalDateTime resolvedAt;
    private LocalDateTime createdAt;

    public static AdminFeedbackResponse from(
            OrderFeedback f, String driverName, String merchantName, long reviewReports,
            List<String> driverTags) {
        return AdminFeedbackResponse.builder()
                .id(f.getId())
                .orderId(f.getOrderId())
                .customerId(f.getCustomerId())
                .driverId(f.getDriverId())
                .driverName(driverName)
                .merchantId(f.getMerchantId())
                .merchantName(merchantName)
                .driverThumbsUp(f.getDriverThumbsUp())
                .negativeNote(f.getNegativeNote())
                .driverTags(driverTags)
                .driverStars(f.getDriverStars())
                .merchantStars(f.getMerchantStars())
                .storeReview(f.getStoreReview())
                .reviewHidden(f.getReviewHidden())
                .reviewReports(reviewReports)
                .resolved(f.getResolved())
                .resolvedAt(f.getResolvedAt())
                .createdAt(f.getCreatedAt())
                .build();
    }
}
