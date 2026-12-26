package com.faster.backend.dto;

import jakarta.validation.constraints.*;
import lombok.Data;
import java.math.BigDecimal;

@Data
public class ItemRequest {

    @NotBlank(message = "Item name is required")
    @Size(min = 2, max = 100,
          message = "Name must be between 2 and 100 characters")
    private String name;

    @Size(max = 1000, message = "Description is too long (1000 characters max)")
    private String description;

    @NotNull(message = "Price is required")
    @DecimalMin(value = "0.01",
                message = "Price must be greater than 0")
    @DecimalMax(value = "50000", message = "Price is too high")
    private BigDecimal price;

    @NotNull(message = "Category ID is required")
    private Long categoryId;

    // -1 = unlimited stock
    @jakarta.validation.constraints.Min(value = -1, message = "Stock cannot be negative")
    @jakarta.validation.constraints.Max(value = 100000, message = "Stock is too high")
    private Integer stockQuantity;

    // Minutes to prepare (default 15)
    @jakarta.validation.constraints.Min(value = 0, message = "Preparation time cannot be negative")
    @jakarta.validation.constraints.Max(value = 600, message = "Preparation time is too long")
    private Integer prepTimeMinutes;

    // Tax rate as decimal e.g. 0.11 = 11%
    @jakarta.validation.constraints.DecimalMin(value = "0", message = "Tax cannot be negative")
    @jakarta.validation.constraints.DecimalMax(value = "100", message = "Tax is too high")
    private BigDecimal taxRate;

    // Fixed service fee
    @jakarta.validation.constraints.DecimalMin(value = "0", message = "Service fee cannot be negative")
    @jakarta.validation.constraints.DecimalMax(value = "1000", message = "Service fee is too high")
    private BigDecimal serviceFee;

    private Integer displayOrder;
}