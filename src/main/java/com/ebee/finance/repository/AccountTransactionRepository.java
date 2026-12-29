package com.ebee.finance.repository;

import com.ebee.finance.entity.AccountTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface AccountTransactionRepository extends JpaRepository<AccountTransaction, UUID> {

    @Query("SELECT COALESCE(SUM(CASE WHEN t.direction = com.ebee.finance.entity.AccountTransaction.Direction.IN "
            + "THEN t.amount ELSE -t.amount END), 0) FROM AccountTransaction t "
            + "WHERE t.account.id = :accountId AND t.txnDate <= :asOf")
    BigDecimal balanceAsOf(@Param("accountId") UUID accountId, @Param("asOf") LocalDate asOf);

    /** Rows: [accountId, balance] as of the date. */
    @Query("SELECT t.account.id, COALESCE(SUM(CASE WHEN t.direction = com.ebee.finance.entity.AccountTransaction.Direction.IN "
            + "THEN t.amount ELSE -t.amount END), 0) FROM AccountTransaction t "
            + "WHERE t.txnDate <= :asOf GROUP BY t.account.id")
    List<Object[]> balancesAsOf(@Param("asOf") LocalDate asOf);

    @Query("SELECT t FROM AccountTransaction t WHERE t.account.id = :accountId "
            + "AND t.txnDate >= :from AND t.txnDate <= :to ORDER BY t.txnDate, t.createdAt")
    List<AccountTransaction> statement(@Param("accountId") UUID accountId,
                                       @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** One page of the statement, oldest first. Rows: [transaction, Σ movement in the period up to and including it]. */
    @Query(value = "SELECT t, SUM(CASE WHEN t.direction = com.ebee.finance.entity.AccountTransaction.Direction.IN "
            + "THEN t.amount ELSE -t.amount END) OVER (ORDER BY t.txnDate, t.createdAt, t.id) FROM AccountTransaction t "
            + "WHERE t.account.id = :accountId AND t.txnDate >= :from AND t.txnDate <= :to ORDER BY t.txnDate, t.createdAt, t.id",
           countQuery = "SELECT COUNT(t) FROM AccountTransaction t WHERE t.account.id = :accountId "
            + "AND t.txnDate >= :from AND t.txnDate <= :to")
    org.springframework.data.domain.Page<Object[]> statementPage(@Param("accountId") UUID accountId, @Param("from") LocalDate from,
                                                                 @Param("to") LocalDate to,
                                                                 org.springframework.data.domain.Pageable pageable);

    /** Rows: [type, direction, Σ amount] for the period, excluding internal moves. */
    @Query("SELECT t.type, t.direction, COALESCE(SUM(t.amount), 0) FROM AccountTransaction t "
            + "WHERE t.txnDate >= :from AND t.txnDate <= :to "
            + "AND t.type NOT IN (com.ebee.finance.entity.AccountTransaction.Type.TRANSFER, "
            + "com.ebee.finance.entity.AccountTransaction.Type.CHEQUE_DEPOSIT) "
            + "GROUP BY t.type, t.direction")
    List<Object[]> flowsByType(@Param("from") LocalDate from, @Param("to") LocalDate to);

    boolean existsByAccountId(UUID accountId);

    List<AccountTransaction> findByReferenceTypeAndReferenceIdAndDirection(String referenceType, UUID referenceId,
                                                                           AccountTransaction.Direction direction);

    /** Money received through an order's payments, newest first. */
    @Query("SELECT t FROM AccountTransaction t WHERE t.referenceType = 'PAYMENT' "
            + "AND t.direction = com.ebee.finance.entity.AccountTransaction.Direction.IN "
            + "AND t.referenceId IN (SELECT p.id FROM com.ebee.order.entity.Payment p WHERE p.orderId = :orderId AND p.bouncedOn IS NULL) "
            + "ORDER BY t.createdAt DESC")
    List<AccountTransaction> receiptsForOrder(@Param("orderId") UUID orderId);

    /** Moves out of a cheques-in-hand account since a cheque was put there, oldest first. */
    @Query("SELECT t FROM AccountTransaction t WHERE t.account.id = :accountId "
            + "AND t.direction = com.ebee.finance.entity.AccountTransaction.Direction.OUT AND t.transferGroup IS NOT NULL "
            + "AND t.createdAt >= :since ORDER BY t.createdAt")
    List<AccountTransaction> depositsSince(@Param("accountId") UUID accountId, @Param("since") java.time.LocalDateTime since);

    List<AccountTransaction> findByTransferGroupAndDirection(UUID transferGroup, AccountTransaction.Direction direction);

    /** Opening-balance rows of one account (normally zero or one). */
    List<AccountTransaction> findByAccount_IdAndType(UUID accountId, AccountTransaction.Type type);

    /** Opening money and owner deposits, less owner withdrawals. */
    @Query("SELECT COALESCE(SUM(CASE WHEN t.direction = com.ebee.finance.entity.AccountTransaction.Direction.IN "
            + "THEN t.amount ELSE -t.amount END), 0) FROM AccountTransaction t WHERE t.txnDate <= :asOf AND t.type IN ("
            + "com.ebee.finance.entity.AccountTransaction.Type.OPENING, "
            + "com.ebee.finance.entity.AccountTransaction.Type.OWNER_DEPOSIT, "
            + "com.ebee.finance.entity.AccountTransaction.Type.OWNER_WITHDRAWAL, "
            + "com.ebee.finance.entity.AccountTransaction.Type.ADJUSTMENT)")
    BigDecimal sumOwnerMoney(@Param("asOf") LocalDate asOf);
}
