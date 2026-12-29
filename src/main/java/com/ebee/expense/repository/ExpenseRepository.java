package com.ebee.expense.repository;

import com.ebee.expense.entity.Expense;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Repository
public interface ExpenseRepository extends JpaRepository<Expense, UUID> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Expense e WHERE e.id = :id")
    java.util.Optional<Expense> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT e FROM Expense e LEFT JOIN FETCH e.createdBy LEFT JOIN FETCH e.driver d LEFT JOIN FETCH d.user LEFT JOIN FETCH e.approvedBy WHERE e.createdBy.id = :createdById ORDER BY e.createdAt DESC")
    List<Expense> findByCreatedByIdOrderByCreatedAtDesc(@Param("createdById") UUID createdById);

    @Query("SELECT e FROM Expense e LEFT JOIN FETCH e.createdBy LEFT JOIN FETCH e.driver d LEFT JOIN FETCH d.user LEFT JOIN FETCH e.approvedBy WHERE e.driver.id = :driverId ORDER BY e.createdAt DESC")
    List<Expense> findByDriverIdOrderByCreatedAtDesc(@Param("driverId") UUID driverId);

    @Query(value = "SELECT e FROM Expense e LEFT JOIN FETCH e.createdBy LEFT JOIN FETCH e.driver d LEFT JOIN FETCH d.user LEFT JOIN FETCH e.approvedBy ORDER BY e.createdAt DESC",
           countQuery = "SELECT COUNT(e) FROM Expense e")
    Page<Expense> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<Expense> findByStatusOrderByCreatedAtDesc(com.ebee.expense.enums.ExpenseStatus status, Pageable pageable);

    long countByStatus(ExpenseStatus status);

    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM Expense e WHERE e.status = 'PENDING'")
    BigDecimal sumPending();

    @Query(value = "SELECT e FROM Expense e LEFT JOIN FETCH e.createdBy u LEFT JOIN FETCH e.driver d "
            + "LEFT JOIN FETCH d.user LEFT JOIN FETCH e.approvedBy LEFT JOIN FETCH e.order o LEFT JOIN FETCH o.customer c "
            + "WHERE (:anyStatus = true OR e.status = :status) AND (:anyCategory = true OR e.category = :category) "
            + "AND (:anyCreator = true OR u.id = :creator) "
            + "AND (LOWER(e.description) LIKE :q OR LOWER(CONCAT(u.firstName, ' ', u.lastName)) LIKE :q "
            + "OR LOWER(CONCAT(c.firstName, ' ', COALESCE(c.lastName, ''))) LIKE :q)",
           countQuery = "SELECT COUNT(e) FROM Expense e LEFT JOIN e.createdBy u LEFT JOIN e.order o LEFT JOIN o.customer c "
            + "WHERE (:anyStatus = true OR e.status = :status) AND (:anyCategory = true OR e.category = :category) "
            + "AND (:anyCreator = true OR u.id = :creator) "
            + "AND (LOWER(e.description) LIKE :q OR LOWER(CONCAT(u.firstName, ' ', u.lastName)) LIKE :q "
            + "OR LOWER(CONCAT(c.firstName, ' ', COALESCE(c.lastName, ''))) LIKE :q)")
    Page<Expense> search(@Param("anyStatus") boolean anyStatus, @Param("status") ExpenseStatus status,
                         @Param("anyCategory") boolean anyCategory, @Param("category") ExpenseCategory category,
                         @Param("anyCreator") boolean anyCreator, @Param("creator") UUID creator,
                         @Param("q") String q, Pageable pageable);

    @Query("SELECT COALESCE(SUM(e.amount), 0) + COALESCE((SELECT SUM(pc.amount) FROM ProfitCorrection pc WHERE pc.kind = com.ebee.accounting.entity.ProfitCorrection.Kind.EXPENSE AND CAST(pc.bookedAt AS LocalDate) >= :start AND CAST(pc.bookedAt AS LocalDate) <= :end), 0) FROM Expense e WHERE e.status = 'APPROVED' AND e.dateIncurred >= :start AND e.dateIncurred <= :end")
    BigDecimal sumApprovedByDateRange(@Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query("SELECT e.category, COALESCE(SUM(e.amount), 0) FROM Expense e WHERE e.status = 'APPROVED' AND e.dateIncurred >= :start AND e.dateIncurred <= :end GROUP BY e.category")
    List<Object[]> sumApprovedByCategory(@Param("start") LocalDate start, @Param("end") LocalDate end);

    /** Rows: [category name, amount] of the closed-month corrections booked in the period. */
    @Query("SELECT pc.category, SUM(pc.amount) FROM ProfitCorrection pc WHERE pc.kind = com.ebee.accounting.entity.ProfitCorrection.Kind.EXPENSE "
            + "AND CAST(pc.bookedAt AS LocalDate) >= :start AND CAST(pc.bookedAt AS LocalDate) <= :end GROUP BY pc.category")
    List<Object[]> sumCorrectionsByCategory(@Param("start") LocalDate start, @Param("end") LocalDate end);

    /** Rows: [category, amount], adding up to {@link #sumApprovedByDateRange}. */
    default List<Object[]> sumApprovedGroupByCategory(LocalDate start, LocalDate end) {
        java.util.Map<ExpenseCategory, BigDecimal> sums = new java.util.TreeMap<>();
        sumApprovedByCategory(start, end).forEach(r -> sums.merge((ExpenseCategory) r[0], (BigDecimal) r[1], BigDecimal::add));
        sumCorrectionsByCategory(start, end)
                .forEach(r -> sums.merge(ExpenseCategory.valueOf((String) r[0]), (BigDecimal) r[1], BigDecimal::add));
        sums.values().removeIf(v -> v.signum() == 0);
        return sums.entrySet().stream().map(e -> new Object[]{e.getKey(), e.getValue()}).toList();
    }

    /** The discounts given on an order, without the entries that take them back. */
    @Query("SELECT e FROM Expense e LEFT JOIN FETCH e.createdBy LEFT JOIN FETCH e.approvedBy WHERE e.order.id = :orderId "
            + "AND e.category = com.ebee.expense.enums.ExpenseCategory.DISCOUNT AND e.correctsId IS NULL ORDER BY e.createdAt")
    List<Expense> findDiscountsByOrderId(@Param("orderId") UUID orderId);

    /** Zero or negative: how much of a discount has been taken back. */
    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM Expense e WHERE e.correctsId = :discountId")
    BigDecimal sumCorrections(@Param("discountId") UUID discountId);

    @Query("SELECT e.correctsId, SUM(e.amount) FROM Expense e WHERE e.correctsId IN :discountIds GROUP BY e.correctsId")
    List<Object[]> sumCorrectionsByDiscount(@Param("discountIds") java.util.Collection<UUID> discountIds);

    List<Expense> findByTripId(UUID tripId);

    long countByTripId(UUID tripId);

    @Query(value = "SELECT e FROM Expense e LEFT JOIN FETCH e.createdBy LEFT JOIN FETCH e.driver d LEFT JOIN FETCH d.user LEFT JOIN FETCH e.approvedBy LEFT JOIN FETCH e.trip WHERE e.trip.id = :tripId")
    List<Expense> findByTripIdWithRelations(@Param("tripId") UUID tripId);
}
