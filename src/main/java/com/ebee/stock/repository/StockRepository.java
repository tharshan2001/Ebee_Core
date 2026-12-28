package com.ebee.stock.repository;

import com.ebee.stock.entity.Stock;
import com.ebee.stock.enums.StockMovementType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface StockRepository extends JpaRepository<Stock, UUID> {

    @EntityGraph(attributePaths = {"createdBy", "inventory.product"})
    Page<Stock> findByInventoryIdOrderByCreatedAtDesc(UUID inventoryId, Pageable pageable);

    @EntityGraph(attributePaths = {"createdBy", "inventory.product"})
    List<Stock> findByInventoryIdAndMovementTypeOrderByCreatedAtDesc(UUID inventoryId, com.ebee.stock.enums.StockMovementType movementType);

    boolean existsByInventoryId(java.util.UUID inventoryId);

    /**
     * Cost of stock that came in less stock that left, from {@code since} on. A movement with no recorded
     * cost (from before costs were kept) counts at the product's average cost.
     */
    @Query("SELECT COALESCE("
            + "SUM(CASE WHEN s.quantityChange < 0 THEN -1 ELSE 1 END * COALESCE(s.costValue, "
            + "ABS(s.quantityChange) * COALESCE(NULLIF(i.averageCost, 0), p.costPrice, 0))), 0) "
            + "FROM Stock s JOIN s.inventory i JOIN i.product p WHERE s.quantityChange <> 0 AND s.createdAt >= :since")
    BigDecimal valueMovedSince(@Param("since") LocalDateTime since);

    /** The same, over all time, for some kinds of movement. */
    @Query("SELECT COALESCE("
            + "SUM(CASE WHEN s.quantityChange < 0 THEN -1 ELSE 1 END * COALESCE(s.costValue, "
            + "ABS(s.quantityChange) * COALESCE(NULLIF(i.averageCost, 0), p.costPrice, 0))), 0) "
            + "FROM Stock s JOIN s.inventory i JOIN i.product p WHERE s.quantityChange <> 0 AND s.movementType IN :types")
    BigDecimal valueMoved(@Param("types") Collection<StockMovementType> types);

    @Query("SELECT COUNT(s) > 0 FROM Stock s WHERE s.createdAt >= :since AND s.quantityChange <> 0 AND s.costValue IS NULL")
    boolean existsUncostedSince(@Param("since") LocalDateTime since);
}
