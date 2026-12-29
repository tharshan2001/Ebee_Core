package com.ebee.commission.repository;

import com.ebee.commission.entity.Commission;
import com.ebee.commission.enums.CommissionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CommissionRepository extends JpaRepository<Commission, UUID> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Commission c WHERE c.id = :id")
    Optional<Commission> findByIdForUpdate(@Param("id") UUID id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Commission c WHERE c.order.id = :orderId")
    Optional<Commission> findByOrderIdForUpdate(@Param("orderId") UUID orderId);

    List<Commission> findByAgentId(UUID agentId);
    List<Commission> findByStatus(CommissionStatus status);
    List<Commission> findByOrderId(UUID orderId);
    Optional<Commission> findCommissionByOrderId(UUID orderId);
    List<Commission> findByAgentIdAndStatus(UUID agentId, CommissionStatus status);
    boolean existsByOrderId(UUID orderId);

    @Query("SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user")
    List<Commission> findAllWithDetails();

    @Query(value = "SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user",
           countQuery = "SELECT COUNT(c) FROM Commission c")
    Page<Commission> findAllWithDetails(Pageable pageable);

    @Query(value = "SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user WHERE c.status = :status",
           countQuery = "SELECT COUNT(c) FROM Commission c WHERE c.status = :status")
    Page<Commission> findByStatusWithDetails(@Param("status") CommissionStatus status, Pageable pageable);

    /** Rows: [status, commissions, Σ amount], over every agent. */
    @Query("SELECT c.status, COUNT(c), COALESCE(SUM(c.commissionAmount), 0) FROM Commission c GROUP BY c.status")
    List<Object[]> totalsByStatus();

    /** The same for one agent. */
    @Query("SELECT c.status, COUNT(c), COALESCE(SUM(c.commissionAmount), 0) FROM Commission c WHERE c.agent.id = :agentId GROUP BY c.status")
    List<Object[]> totalsByStatusOfAgent(@Param("agentId") UUID agentId);

    @Query("SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user WHERE c.status = :status")
    List<Commission> findByStatusWithDetails(@Param("status") CommissionStatus status);

    @Query("SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user WHERE c.agent.id = :agentId ORDER BY c.calculatedAt DESC, c.id")
    List<Commission> findByAgentIdWithDetails(@Param("agentId") UUID agentId);

    @Query(value = "SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user WHERE a.id = :agentId",
           countQuery = "SELECT COUNT(c) FROM Commission c WHERE c.agent.id = :agentId")
    Page<Commission> findByAgentIdWithDetails(@Param("agentId") UUID agentId, Pageable pageable);

    @Query("SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user WHERE c.id = :id")
    Optional<Commission> findByIdWithDetails(@Param("id") UUID id);

    @Query("SELECT COALESCE(SUM(c.commissionAmount), 0) FROM Commission c WHERE c.agent.id = :agentId AND c.status NOT IN ('CANCELLED', 'REJECTED')")
    BigDecimal sumCommissionAmountByAgentId(@Param("agentId") UUID agentId);

    @Query("SELECT c.agent.id, COALESCE(SUM(c.commissionAmount), 0) FROM Commission c WHERE c.agent.id IN :agentIds AND c.status NOT IN ('CANCELLED', 'REJECTED') GROUP BY c.agent.id")
    List<Object[]> sumCommissionAmountByAgentIds(@Param("agentIds") List<UUID> agentIds);

    @Query("SELECT COALESCE(SUM(c.commissionAmount), 0) FROM Commission c WHERE c.agent.id = :agentId AND c.status NOT IN ('CANCELLED', 'REJECTED') AND c.createdAt >= :start AND c.createdAt < :end")
    BigDecimal sumCommissionAmountByAgentIdAndDateRange(@Param("agentId") UUID agentId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COALESCE(SUM(c.orderAmount), 0) FROM Commission c WHERE c.agent.id = :agentId AND c.status NOT IN ('CANCELLED', 'REJECTED')")
    BigDecimal sumSalesByAgentId(@Param("agentId") UUID agentId);

    @Query("SELECT COALESCE(SUM(c.commissionAmount), 0) FROM Commission c WHERE c.status NOT IN ('CANCELLED', 'REJECTED')")
    BigDecimal sumAllCommissionLocked();

    /** What commissions cost in the period, with later reductions booked when they happened (see ProfitCorrectionService). */
    @Query("SELECT COALESCE(SUM(c.commissionAmount), 0) + COALESCE((SELECT SUM(pc.amount) FROM ProfitCorrection pc WHERE pc.kind = com.ebee.accounting.entity.ProfitCorrection.Kind.COMMISSION AND pc.bookedAt >= :start AND pc.bookedAt < :end), 0) FROM Commission c WHERE c.status NOT IN ('CANCELLED', 'REJECTED') AND c.createdAt >= :start AND c.createdAt < :end")
    BigDecimal sumCommissionLockedByDateRange(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT c.agent.id, COALESCE(SUM(c.commissionAmount), 0) FROM Commission c WHERE c.agent.id IN :agentIds AND c.status NOT IN ('CANCELLED', 'REJECTED') AND c.createdAt >= :start AND c.createdAt < :end GROUP BY c.agent.id")
    List<Object[]> sumCommissionByAgentIds(@Param("agentIds") List<UUID> agentIds, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT c.agent.id, " +
           "COALESCE(SUM(c.commissionAmount), 0), " +
           "COALESCE(SUM(CASE WHEN c.status = 'PAID' THEN c.commissionAmount ELSE 0 END), 0), " +
           "COALESCE(SUM(CASE WHEN c.status IN ('PROCESSING', 'APPROVED') THEN c.commissionAmount ELSE 0 END), 0) " +
           "FROM Commission c " +
           "WHERE c.agent.id IN :agentIds AND c.status NOT IN ('CANCELLED', 'REJECTED') " +
           "GROUP BY c.agent.id")
    List<Object[]> findCommissionSummaryByAgentIds(@Param("agentIds") List<UUID> agentIds);

    @Query("SELECT c.agent.id, COALESCE(SUM(c.orderAmount), 0) FROM Commission c WHERE c.agent.id IN :agentIds AND c.status NOT IN ('CANCELLED', 'REJECTED') GROUP BY c.agent.id")
    List<Object[]> sumSalesByAgentIds(@Param("agentIds") List<UUID> agentIds);

    @Query("SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user WHERE c.agent.id = :agentId AND c.status = :status")
    List<Commission> findByAgentIdAndStatusWithDetails(@Param("agentId") UUID agentId, @Param("status") CommissionStatus status);

    @Query("SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user WHERE c.status = 'APPROVED' AND c.approvedAt IS NOT NULL AND c.approvedAt <= :threshold")
    List<Commission> findApprovedCommissionsOlderThan(@Param("threshold") LocalDateTime threshold);

    @Query("SELECT c FROM Commission c WHERE c.config.id = :configId AND c.status IN :statuses")
    List<Commission> findByConfigIdAndStatusIn(
            @Param("configId") UUID configId,
            @Param("statuses") List<CommissionStatus> statuses);

    @Query("SELECT COALESCE(SUM(c.commissionAmount), 0) FROM Commission c WHERE c.status = :status")
    BigDecimal sumCommissionAmountByStatus(@Param("status") CommissionStatus status);

    /** For each of these agents: what is ready to pay, and what the agent owes us, which comes off it first. */
    @Query("SELECT a.id, SUM(c.commissionAmount), a.clawbackBalance FROM Commission c JOIN c.agent a "
            + "WHERE c.status = com.ebee.commission.enums.CommissionStatus.PROCESSING GROUP BY a.id, a.clawbackBalance")
    List<Object[]> readyToPayByAgent();

    @Query("SELECT COUNT(DISTINCT c.agent.id) FROM Commission c WHERE c.status = :status")
    long countAgentsByStatus(@Param("status") CommissionStatus status);

    @Query("SELECT COALESCE(SUM(c.commissionAmount), 0) FROM Commission c WHERE c.agent.id = :agentId AND c.status = :status")
    BigDecimal sumCommissionAmountByAgentIdAndStatus(@Param("agentId") UUID agentId, @Param("status") CommissionStatus status);

    /** PAID commissions for these agents that are not on any payout statement yet. */
    @Query("SELECT c FROM Commission c JOIN FETCH c.agent a JOIN FETCH a.user JOIN FETCH c.order "
            + "WHERE c.status = com.ebee.commission.enums.CommissionStatus.PAID AND a.id IN :agentIds "
            + "AND c.id NOT IN (SELECT cid FROM Payout p JOIN p.commissionIds cid)")
    List<Commission> findPaidNotInPayoutForAgents(@Param("agentIds") java.util.Collection<UUID> agentIds);
}
