package com.faster.backend.dto;

import com.faster.backend.entity.Offer;
import jakarta.validation.Valid;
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

    // Only for a combination.
    @Valid
    @Size(max = 20, message = "A combination can have at most 20 different items")
    private List<ComboLine> comboItems;

    @Data
    public static class ComboLine {
        @NotNull(message = "Choose the items of the combination")
        private Long itemId;

        @NotNull(message = "Choose how many pieces")
        @Min(value = 1, message = "Choose at least 1 piece")
        @Max(value = 20, message = "At most 20 pieces of one item")
        private Integer quantity;
    }
}