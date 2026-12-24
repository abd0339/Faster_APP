package com.faster.backend.dto;

import com.faster.backend.entity.Order;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class OrderStatusRequest {

    @NotNull(message = "Status is required")
    private Order.OrderStatus status;

    // Required only when status = DISPUTED
    @Size(max = 1000, message = "Reason is too long (1000 characters max)")
    private String disputeReason;

    // Optional, for status = CANCELLED: shown to the customer
    @Size(max = 255, message = "Reason is too long")
    private String cancelReason;
}