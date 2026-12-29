package com.ebee.location.repository;

import com.ebee.location.entity.StockTransfer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StockTransferRepository extends JpaRepository<StockTransfer, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM StockTransfer t WHERE t.id = :id")
    Optional<StockTransfer> findByIdForUpdate(@Param("id") UUID id);

    List<StockTransfer> findAllByOrderByCreatedAtDesc();

    org.springframework.data.domain.Page<StockTransfer> findAllByOrderByCreatedAtDescIdAsc(org.springframework.data.domain.Pageable pageable);

    @org.springframework.data.jpa.repository.Query(value = "SELECT nextval('stock_transfer_number_seq')", nativeQuery = true)
    long nextTransferSequence();

    /** Cost of goods that had left one location and not reached the other at that moment. */
    @org.springframework.data.jpa.repository.Query("SELECT COALESCE(SUM(i.totalCost), 0) FROM StockTransferItem i JOIN i.transfer t "
            + "WHERE t.dispatchedAt < :before AND (t.receivedAt IS NULL OR t.receivedAt >= :before) "
            + "AND (t.cancelledAt IS NULL OR t.cancelledAt >= :before)")
    java.math.BigDecimal valueInTransitBefore(@org.springframework.data.repository.query.Param("before") java.time.LocalDateTime before);
}
