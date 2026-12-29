package com.faster.backend.dto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import com.faster.backend.service.OrderFeedbackService.Compliment;
import com.faster.backend.util.UtcTimestampSerializer;

import tools.jackson.databind.annotation.JsonSerialize;

/**
 * Everything around an order that its customer sees and that is not in the
 * order itself. phoneShared is null where there is nothing to decide.
 */
public record OrderOverview(
        DriverProfile driver,
        Instant arrivalFrom,
        Instant arrivalTo,
        Boolean phoneShared,
        boolean reviewStore,
        boolean reviewDriver) {

    public record DriverProfile(
            Long id,
            String fullName,
            String photoUrl,
            String vehicleType,
            String vehiclePlate,
            String phone,
            long finishedOrders,
            double averageRating,
            long ratingCount,
            @JsonSerialize(using = UtcTimestampSerializer.class) LocalDateTime since,
            List<Compliment> compliments) {
    }
}
