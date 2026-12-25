package com.faster.backend.dto;

import com.faster.backend.entity.Offer;
import jakarta.validation.constraints.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class OfferRequest {

    @NotBlank(message = "Offer title is required")
    @Size(min = 3, max = 100,
          message = "Title must be between 3 and 100 characters")
    private String title;

    @Size(max = 1000, message = "Description is too long (1000 characters max)")
    private String description;

    private BigDecimal discountPercent;

    private Offer.OfferType offerType;

    // No @JsonFormat — handled globally by JavaTimeModule
    private LocalDateTime startDate;
    private LocalDateTime endDate;

    private Integer usageLimit;

    private List<Long> categoryIds;
    private List<Long> itemIds;

    // Older app versions do not send it.
    private Offer.Scope scope;
}