package com.ebee.combo.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "combos")
@Getter
@Setter
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Combo {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @EqualsAndHashCode.Include
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "item_code", length = 50)
    private String itemCode;

    /** Fixed price of the combo; null = the sum of its products' prices. */
    @Column(name = "selling_price", precision = 10, scale = 2)
    private BigDecimal sellingPrice;

    /** The margin over cost the selling price was set from (informational). */
    @Column(name = "profit_percent", precision = 7, scale = 2)
    private BigDecimal profitPercent;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private Boolean isActive = true;

    @Version
    @Column(nullable = false)
    @Builder.Default
    private Integer version = 0;

    @OneToMany(mappedBy = "combo", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 30)
    @Builder.Default
    private List<ComboItem> items = new ArrayList<>();

    @OneToOne(mappedBy = "combo", cascade = CascadeType.ALL, orphanRemoval = true)
    private ComboRule rule;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Transient
    public BigDecimal calculateComboPrice() {
        if (sellingPrice != null) {
            return sellingPrice.setScale(2, RoundingMode.HALF_UP);
        }
        if (items == null || items.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return items.stream()
                .filter(ci -> ci.getProduct() != null)
                .map(ci -> ci.getProduct().getPrice().multiply(ci.getQuantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /** What the products in it cost us: Σ cost price × quantity. */
    @Transient
    public BigDecimal calculateCostTotal() {
        if (items == null) {
            return BigDecimal.ZERO;
        }
        return items.stream()
                .filter(ci -> ci.getProduct() != null && ci.getProduct().getCostPrice() != null)
                .map(ci -> ci.getProduct().getCostPrice().multiply(ci.getQuantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }
}
