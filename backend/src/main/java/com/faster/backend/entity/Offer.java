package com.faster.backend.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Entity
@Table(name = "offers", indexes = {
    @Index(name = "idx_offer_merchant", columnList = "merchant_id")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
// Saves only what changed: an edit must not write back old numbers over the
// uses that orders counted in the meantime.
@DynamicUpdate
public class Offer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ─── Which merchant ──────────────────────────────
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "merchant_id", nullable = false)
    @JsonIgnore
    private User merchant;

    // ─── Offer details ───────────────────────────────
    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    private String imageUrl;

    @Column(precision = 5, scale = 2)
    private BigDecimal discountPercent;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    private OfferType offerType = OfferType.PERCENTAGE;

    // ─── Scope: applies to which categories ──────────
    // Empty list = applies to ALL items in the store
    @ManyToMany(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @JoinTable(
        name = "offer_categories",
        joinColumns = @JoinColumn(name = "offer_id"),
        inverseJoinColumns = @JoinColumn(name = "category_id")
    )
    @JsonIgnoreProperties({"items", "merchant",
        "hibernateLazyInitializer", "handler"})
    @Builder.Default
    private List<Category> appliedToCategories = new ArrayList<>();

    // ─── Scope: applies to which specific items ───────
    // Empty list = not item-specific
    // FIX: EAGER alone still issued one SELECT per offer per
    // collection (2N+1 for a list of N offers) -- SUBSELECT makes
    // Hibernate fetch every offer's rows for this collection in one
    // extra query (keyed off the same WHERE the owning query used),
    // so loading N offers is always 3 queries total, not 2N+1.
    @ManyToMany(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @JoinTable(
        name = "offer_items",
        joinColumns = @JoinColumn(name = "offer_id"),
        inverseJoinColumns = @JoinColumn(name = "item_id")
    )
    @JsonIgnoreProperties({"category", "merchant",
        "hibernateLazyInitializer", "handler"})
    @Builder.Default
    private List<Item> appliedToItems = new ArrayList<>();

    // ─── Combination: item id → how many of it ───────
    // Empty = a normal offer. The items of a combination are in
    // appliedToItems too, so an item in it cannot be deleted.
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "offer_combo_items",
        joinColumns = @JoinColumn(name = "offer_id"))
    @MapKeyColumn(name = "item_id")
    @Column(name = "quantity", nullable = false)
    @JsonIgnore
    @Builder.Default
    private Map<Long, Integer> comboQuantities = new HashMap<>();

    // ─── Validity window ─────────────────────────────
    private LocalDateTime startDate;
    private LocalDateTime endDate;

    @Builder.Default
    private Boolean isActive = true;

    @Builder.Default
    private Integer usageCount = 0;

    private Integer usageLimit;

    @Column(updatable = false)
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    @JsonProperty("combo")
    public boolean isCombo() {
        return !comboQuantities.isEmpty();
    }

    public List<ComboItem> getComboItems() {
        return appliedToItems.stream()
                .filter(item -> comboQuantities.containsKey(item.getId()))
                .map(item -> new ComboItem(item.getId(), item.getName(),
                        comboQuantities.get(item.getId()), item.unitPrice(), item.getImageUrl()))
                .toList();
    }

    public record ComboItem(Long id, String name, int quantity, BigDecimal price, String imageUrl) {
    }

    public enum OfferType {
        PERCENTAGE,
        FIXED_AMOUNT,
        BUY_X_GET_Y,
        FREE_DELIVERY
    }

    // What the store chose in the form. Not stored: it only tells "whole
    // store" apart from "items, but none ticked".
    public enum Scope {
        STORE,
        CATEGORIES,
        ITEMS,
        COMBO
    }
}