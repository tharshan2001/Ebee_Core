package com.ebee.customer.repository;

import com.ebee.customer.entity.Customer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    Optional<Customer> findByPhoneNumber(String phoneNumber);

    Optional<Customer> findByCustomerCode(String customerCode);

    Optional<Customer> findByBookNo(String bookNo);

    boolean existsByPhoneNumber(String phoneNumber);

    boolean existsByBookNo(String bookNo);

    @Modifying
    @Query("UPDATE Customer c SET c.totalOrders = c.totalOrders + 1 WHERE c.id = :id")
    int incrementTotalOrders(@Param("id") UUID id);

    @Modifying
    @Query("UPDATE Customer c SET c.totalOrders = c.totalOrders - 1 WHERE c.id = :id")
    int decrementTotalOrders(@Param("id") UUID id);

    @Query("SELECT COUNT(c) FROM Customer c WHERE c.createdAt >= :start AND c.createdAt < :end")
    Long countNewCustomersSince(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    @Query("SELECT COALESCE(c.address.district, 'Unknown'), COUNT(c) FROM Customer c GROUP BY c.address.district ORDER BY COUNT(c) DESC")
    List<Object[]> findCustomerDistrictDistribution();

    @Query(value = "SELECT c FROM Customer c LEFT JOIN FETCH c.address",
           countQuery = "SELECT COUNT(c) FROM Customer c")
    Page<Customer> findAll(Pageable pageable);

    @Query("SELECT c FROM Customer c LEFT JOIN FETCH c.address WHERE LOWER(c.phoneNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.phoneNumber2) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.firstName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.lastName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(CONCAT(c.firstName, ' ', c.lastName)) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.email) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.customerCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.bookNo) LIKE LOWER(CONCAT('%', :search, '%'))")
    Page<Customer> findBySearchTerm(@Param("search") String search, Pageable pageable);

    @Query("SELECT c FROM Customer c LEFT JOIN FETCH c.address WHERE LOWER(c.phoneNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.phoneNumber2) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.firstName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.lastName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(CONCAT(c.firstName, ' ', c.lastName)) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.email) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.customerCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.bookNo) LIKE LOWER(CONCAT('%', :search, '%'))")
    List<Customer> findBySearchTerm(@Param("search") String search);

    List<Customer> findByOutstandingBalanceGreaterThan(BigDecimal balance, Sort sort);

    @Query("SELECT COUNT(c) FROM Customer c WHERE c.totalOrders > 0")
    Long countActive();

    @Query("SELECT c FROM Customer c WHERE c.outstandingBalance > 0 ORDER BY c.outstandingBalance DESC")
    List<Customer> findAllWithOutstandingBalance();

    // Customer money screens. {@code q} is a lower-case LIKE pattern ("%" matches everyone).
    @Query(value = "SELECT c FROM Customer c WHERE (:dues = false OR c.outstandingBalance > 0) "
            + "AND (:advance = false OR c.advanceBalance > 0) "
            + "AND (LOWER(CONCAT(c.firstName, ' ', c.lastName)) LIKE :q OR c.phoneNumber LIKE :q OR c.phoneNumber2 LIKE :q)",
           countQuery = "SELECT COUNT(c) FROM Customer c WHERE (:dues = false OR c.outstandingBalance > 0) "
            + "AND (:advance = false OR c.advanceBalance > 0) "
            + "AND (LOWER(CONCAT(c.firstName, ' ', c.lastName)) LIKE :q OR c.phoneNumber LIKE :q OR c.phoneNumber2 LIKE :q)")
    Page<Customer> findBalances(@Param("dues") boolean dues, @Param("advance") boolean advance, @Param("q") String q,
                                Pageable pageable);

    /** One row: [count, total outstanding, total advance]. */
    @Query("SELECT COUNT(c), COALESCE(SUM(c.outstandingBalance), 0), COALESCE(SUM(c.advanceBalance), 0) FROM Customer c "
            + "WHERE (:dues = false OR c.outstandingBalance > 0) AND (:advance = false OR c.advanceBalance > 0)")
    List<Object[]> balanceTotals(@Param("dues") boolean dues, @Param("advance") boolean advance);

    // ── what an agent may see: customers they created or were assigned ──

    String VISIBLE_TO_AGENT = "(c.createdByUserId = :userId)";
    String MATCHES_SEARCH = "(LOWER(c.phoneNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.phoneNumber2) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "OR LOWER(c.firstName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.lastName) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "OR LOWER(CONCAT(c.firstName, ' ', c.lastName)) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "OR LOWER(c.email) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(c.customerCode) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "OR LOWER(c.bookNo) LIKE LOWER(CONCAT('%', :search, '%')))";

    @Query("SELECT COUNT(c) > 0 FROM Customer c WHERE c.id = :id AND " + VISIBLE_TO_AGENT)
    boolean isVisibleToAgent(@Param("id") UUID id, @Param("userId") UUID userId);

    @Query(value = "SELECT c FROM Customer c LEFT JOIN FETCH c.address WHERE " + VISIBLE_TO_AGENT,
           countQuery = "SELECT COUNT(c) FROM Customer c WHERE " + VISIBLE_TO_AGENT)
    Page<Customer> findVisibleToAgent(@Param("userId") UUID userId, Pageable pageable);

    @Query(value = "SELECT c FROM Customer c LEFT JOIN FETCH c.address WHERE " + VISIBLE_TO_AGENT + " AND " + MATCHES_SEARCH,
           countQuery = "SELECT COUNT(c) FROM Customer c WHERE " + VISIBLE_TO_AGENT + " AND " + MATCHES_SEARCH)
    Page<Customer> searchVisibleToAgent(@Param("search") String search, @Param("userId") UUID userId, Pageable pageable);

    @Query("SELECT c FROM Customer c LEFT JOIN FETCH c.address WHERE " + VISIBLE_TO_AGENT + " AND " + MATCHES_SEARCH)
    List<Customer> searchVisibleToAgent(@Param("search") String search, @Param("userId") UUID userId);

    /**
     * Makes other payments of this customer wait: first the orders still owed on, then the customer,
     * the same way round as a payment on one order. Call them before the customer is read.
     */
    @Query(value = "SELECT id FROM orders WHERE customer_id = :id AND payment_status IN ('UNPAID', 'PARTIALLY_PAID') "
            + "ORDER BY id FOR UPDATE", nativeQuery = true)
    List<UUID> lockUnpaidOrders(@Param("id") UUID id);

    /**
     * Locks the customer's row and returns the advance balance as it is in the database right now.
     * Two orders of one customer each lock their own order row, so without this both could read the
     * same advance and spend it twice.
     */
    @Query(value = "SELECT advance_balance FROM customers WHERE id = :id FOR UPDATE", nativeQuery = true)
    java.math.BigDecimal lockAdvanceBalance(@Param("id") java.util.UUID id);

    long countByCreatedByUserId(UUID userId);
}
