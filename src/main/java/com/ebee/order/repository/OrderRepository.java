package com.ebee.order.repository;

import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.trip.enums.TripStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.ebee.sales.projection.AgentSalesProjection;
import com.ebee.sales.projection.CategorySalesProjection;
import com.ebee.sales.projection.ProductSalesProjection;
import com.ebee.sales.projection.SalesSummaryProjection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OrderRepository extends JpaRepository<Order, UUID> {

    /*
     * Which orders count as sales. One returned item by item stays in: its total is already net of the
     * returns, which the queries add back to the month of sale and take off the month they happened.
     */
    String O_SOLD = "o.status NOT IN ('CANCELLED', 'RETURN_EXCHANGE') "
            + "AND (o.status <> 'RETURNED' OR o.id IN (SELECT x.orderId FROM OrderReturn x))";
    String O2_SOLD = "o2.status NOT IN ('CANCELLED', 'RETURN_EXCHANGE') "
            + "AND (o2.status <> 'RETURNED' OR o2.id IN (SELECT x.orderId FROM OrderReturn x))";
    String O3_SOLD = "o3.status NOT IN ('CANCELLED', 'RETURN_EXCHANGE') "
            + "AND (o3.status <> 'RETURNED' OR o3.id IN (SELECT x.orderId FROM OrderReturn x))";

    /** Native rows of (booked_at, order_source, customer_id, amount, orders): each sale, each return, each closed-month correction. */
    String SALE_ENTRIES = "(SELECT o.created_at AS booked_at, o.order_source, o.customer_id, o.total_amount - o.tax_total "
            + "+ COALESCE((SELECT SUM(a.net_amount) FROM order_returns a WHERE a.order_id = o.id), 0) AS amount, 1 AS orders "
            + "FROM orders o WHERE o.status NOT IN ('CANCELLED', 'RETURN_EXCHANGE') "
            + "AND (o.status <> 'RETURNED' OR EXISTS (SELECT 1 FROM order_returns x WHERE x.order_id = o.id)) "
            + "AND o.created_at >= :start AND o.created_at < :end "
            + "UNION ALL SELECT r.created_at, o.order_source, o.customer_id, -r.net_amount, 0 "
            + "FROM order_returns r JOIN orders o ON o.id = r.order_id "
            + "WHERE o.status NOT IN ('CANCELLED', 'RETURN_EXCHANGE') AND r.created_at >= :start AND r.created_at < :end "
            + "UNION ALL SELECT pc.booked_at, o.order_source, o.customer_id, pc.amount, 0 "
            + "FROM profit_corrections pc JOIN orders o ON o.id = pc.order_id "
            + "WHERE pc.kind = 'REVENUE' AND pc.booked_at >= :start AND pc.booked_at < :end) e";

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy LEFT JOIN FETCH o.trip LEFT JOIN FETCH o.items i LEFT JOIN FETCH i.product WHERE o.id = :id")
    Optional<Order> findByIdWithDetails(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer c LEFT JOIN FETCH c.address LEFT JOIN FETCH o.createdBy WHERE o.id = :id")
    Optional<Order> findByIdForUpdateWithDetails(@Param("id") UUID id);

    /** Makes other money changes on the order wait. Call it before the order is read, or it is read stale. */
    @Query(value = "SELECT id FROM orders WHERE id = :id FOR UPDATE", nativeQuery = true)
    UUID lock(@Param("id") UUID id);

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy LEFT JOIN FETCH o.items i LEFT JOIN FETCH i.product WHERE o.orderNumber = :orderNumber")
    Optional<Order> findByOrderNumberWithDetails(@Param("orderNumber") String orderNumber);

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy LEFT JOIN FETCH o.items i LEFT JOIN FETCH i.product WHERE a.id = :agentId")
    List<Order> findByAgentIdWithDetails(@Param("agentId") UUID agentId);

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy LEFT JOIN FETCH o.items i LEFT JOIN FETCH i.product WHERE o.customer.id = :customerId")
    List<Order> findByCustomerIdWithDetails(@Param("customerId") UUID customerId);

    @Query("SELECT DISTINCT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy LEFT JOIN FETCH o.items i LEFT JOIN FETCH i.product")
    List<Order> findAllWithDetails();

    @Query("SELECT DISTINCT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy")
    Page<Order> findAllWithDetails(Pageable pageable);

    @Query("SELECT DISTINCT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy WHERE o.status = :status")
    Page<Order> findByStatusWithDetails(@Param("status") com.ebee.order.enums.OrderStatus status, Pageable pageable);

    /**
     * The office's order list. {@code q} is a lower-case LIKE pattern matched against the order number, the
     * customer's name and phone numbers, and the agent's name ("%" for every order).
     */
    @Query(value = "SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user u LEFT JOIN FETCH o.customer c LEFT JOIN FETCH o.createdBy WHERE " + LIST_FILTER,
            countQuery = "SELECT COUNT(o) FROM Order o LEFT JOIN o.agent a LEFT JOIN a.user u LEFT JOIN o.customer c WHERE " + LIST_FILTER)
    Page<Order> searchWithDetails(@Param("statuses") java.util.Collection<com.ebee.order.enums.OrderStatus> statuses,
                                  @Param("from") LocalDateTime from, @Param("q") String q, Pageable pageable);

    String LIST_FILTER = "o.status IN :statuses AND o.createdAt >= :from "
            + "AND (LOWER(o.orderNumber) LIKE :q ESCAPE '!' "
            + "OR LOWER(CONCAT(c.firstName, ' ', c.lastName)) LIKE :q ESCAPE '!' "
            + "OR c.phoneNumber LIKE :q ESCAPE '!' OR c.phoneNumber2 LIKE :q ESCAPE '!' "
            + "OR LOWER(CONCAT(u.firstName, ' ', u.lastName)) LIKE :q ESCAPE '!')";

    @Query("SELECT DISTINCT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy WHERE o.customer.id = :customerId")
    Page<Order> findByCustomerIdWithDetails(@Param("customerId") UUID customerId, Pageable pageable);

    /** The same list for one agent's own orders. */
    @Query(value = "SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user u LEFT JOIN FETCH o.customer c LEFT JOIN FETCH o.createdBy WHERE a.id = :agentId AND " + LIST_FILTER,
            countQuery = "SELECT COUNT(o) FROM Order o LEFT JOIN o.agent a LEFT JOIN a.user u LEFT JOIN o.customer c WHERE a.id = :agentId AND " + LIST_FILTER)
    Page<Order> searchOfAgent(@Param("agentId") UUID agentId, @Param("statuses") java.util.Collection<com.ebee.order.enums.OrderStatus> statuses,
                              @Param("from") LocalDateTime from, @Param("q") String q, Pageable pageable);

    String CUSTOMER_LIST_FILTER = "o.customer.id = :customerId AND o.status IN :statuses "
            + "AND (LOWER(o.orderNumber) LIKE :q ESCAPE '!' OR CAST(o.totalAmount AS string) LIKE :q ESCAPE '!')";

    /** One customer's orders, for the office. {@code q} is matched against the order number and the total. */
    @Query(value = "SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user u LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy WHERE " + CUSTOMER_LIST_FILTER,
            countQuery = "SELECT COUNT(o) FROM Order o WHERE " + CUSTOMER_LIST_FILTER)
    Page<Order> searchOfCustomer(@Param("customerId") UUID customerId, @Param("statuses") java.util.Collection<com.ebee.order.enums.OrderStatus> statuses,
                                 @Param("q") String q, Pageable pageable);

    /** The same, limited to the sales of one agent. */
    @Query(value = "SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user u LEFT JOIN FETCH o.customer LEFT JOIN FETCH o.createdBy WHERE u.id = :agentUserId AND " + CUSTOMER_LIST_FILTER,
            countQuery = "SELECT COUNT(o) FROM Order o LEFT JOIN o.agent a LEFT JOIN a.user u WHERE u.id = :agentUserId AND " + CUSTOMER_LIST_FILTER)
    Page<Order> searchOfCustomerByAgent(@Param("customerId") UUID customerId, @Param("agentUserId") UUID agentUserId,
                                        @Param("statuses") java.util.Collection<com.ebee.order.enums.OrderStatus> statuses,
                                        @Param("q") String q, Pageable pageable);

    /**
     * Orders a customer-level payment can be applied to, oldest first. LEFT JOIN on product so
     * combo-only orders are included (combo lines have no product); cancelled/returned orders and
     * orders with nothing left to pay are skipped.
     */
    @Query("SELECT DISTINCT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.createdBy "
            + "LEFT JOIN FETCH o.items i LEFT JOIN FETCH i.product "
            + "WHERE o.customer.id = :customerId AND o.paymentStatus IN :statuses "
            + "AND o.status NOT IN (com.ebee.order.enums.OrderStatus.CANCELLED, com.ebee.order.enums.OrderStatus.RETURNED) "
            + "AND o.outstandingBalance > 0 ORDER BY o.createdAt ASC")
    List<Order> findByCustomerIdAndPaymentStatusInWithDetails(@Param("customerId") UUID customerId, @Param("statuses") List<PaymentStatus> statuses);

    Optional<Order> findByOrderNumber(String orderNumber);

    List<Order> findByAgentId(UUID agentId);

    List<Order> findByCreatedById(UUID userId);

    List<Order> findByStatus(com.ebee.order.enums.OrderStatus status);

    boolean existsByOrderNumber(String orderNumber);

    /** Held until the transaction ends; see OrderNumberService. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtext(:key)) AS text)", nativeQuery = true)
    String lockNumbering(@Param("key") String key);

    /** The longest number wins, so 1000 follows 999. */
    @Query(value = "SELECT order_number FROM orders WHERE order_number LIKE :pattern "
            + "ORDER BY LENGTH(order_number) DESC, order_number DESC LIMIT 1", nativeQuery = true)
    String findMaxOrderNumberByPattern(@Param("pattern") String pattern);

    /**
     * Net revenue (VAT excluded — VAT collected is owed to the government, not income). Item returns are taken off in the month they happen: an order's total is already net of its returns,
     * so the returns of orders sold in the period are added back and the returns made in the period are
     * subtracted. A closed month does not change when a later return arrives.
     */
    @Query("SELECT COALESCE(SUM(o.totalAmount - o.taxTotal), 0)"
            + " + COALESCE((SELECT SUM(r.netAmount) FROM OrderReturn r WHERE r.orderId IN (SELECT o2.id FROM Order o2 WHERE " + O2_SOLD + " AND o2.createdAt >= :start AND o2.createdAt < :end)), 0)"
            + " - COALESCE((SELECT SUM(r2.netAmount) FROM OrderReturn r2 WHERE r2.createdAt >= :start AND r2.createdAt < :end AND r2.orderId IN (SELECT o3.id FROM Order o3 WHERE " + O3_SOLD + ")), 0)"
            + " + COALESCE((SELECT SUM(pc.amount) FROM ProfitCorrection pc WHERE pc.kind = com.ebee.accounting.entity.ProfitCorrection.Kind.REVENUE AND pc.bookedAt >= :start AND pc.bookedAt < :end), 0)"
            + " FROM Order o WHERE " + O_SOLD + " AND o.createdAt >= :start AND o.createdAt < :end")
    BigDecimal sumRevenueByDateRange(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /**
     * Money received in the period less money refunded and cheques bounced in it, each by the date it was recorded, whatever has
     * happened to the order since: a cancelled order's money is either refunded (taken off here) or still held
     * as the customer's advance. Spending an advance records a payment but is not new money, so it is taken off
     * again. A bill discount is not money either. Refunds are read from the customer ledger, which has one even with no money account set up.
     */
    @Query("SELECT COALESCE(SUM(p.amount), 0)"
            + " - COALESCE((SELECT SUM(l.debit) FROM CustomerLedger l WHERE l.transactionType IN ('REFUND', 'BOUNCED_CHEQUE') AND l.createdAt >= :start AND l.createdAt < :end), 0)"
            // Advance use is stored as a negative amount.
            + " + COALESCE((SELECT SUM(a.amount) FROM CustomerAdvanceTransaction a WHERE a.transactionType = com.ebee.customer.enums.AdvanceTransactionType.ADVANCE_USED AND a.order IS NOT NULL AND a.createdAt >= :start AND a.createdAt < :end), 0)"
            + " + COALESCE((SELECT SUM(b.amount) FROM CustomerAdvanceTransaction b WHERE b.referenceType = com.ebee.customer.enums.AdvanceReferenceType.PAID_AHEAD AND b.createdAt >= :start AND b.createdAt < :end), 0)"
            + " FROM Payment p WHERE p.paymentMethod <> com.ebee.order.enums.PaymentMethod.DISCOUNT AND p.createdAt >= :start AND p.createdAt < :end")
    BigDecimal sumCollectedRevenueByDateRange(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COALESCE(SUM(o.outstandingBalance), 0) FROM Order o WHERE o.paymentStatus IN ('UNPAID', 'PARTIALLY_PAID') AND o.createdAt >= :start AND o.createdAt < :end")
    BigDecimal sumOutstandingByDateRange(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COALESCE(SUM(o.outstandingBalance), 0) FROM Order o WHERE o.customer.id = :customerId AND o.paymentStatus IN ('UNPAID', 'PARTIALLY_PAID')")
    BigDecimal sumOutstandingByCustomerId(@Param("customerId") UUID customerId);

    /** Sold orders per customer, for the given customers: {customer id, count}. */
    @Query("SELECT o.customer.id, COUNT(o) FROM Order o WHERE " + O_SOLD
            + " AND o.customer.id IN :ids GROUP BY o.customer.id")
    List<Object[]> countSoldOrdersByCustomerIds(@Param("ids") java.util.Collection<java.util.UUID> ids);

    /** Customers with at least one sold order, ever. */
    @Query("SELECT COUNT(DISTINCT o.customer.id) FROM Order o WHERE " + O_SOLD + " AND o.customer IS NOT NULL")
    long countCustomersWithSoldOrders();

    /** The same, among the customers an agent may see. */
    @Query("SELECT COUNT(DISTINCT c.id) FROM Order o JOIN o.customer c WHERE " + O_SOLD + " AND c.createdByUserId = :userId")
    long countCustomersWithSoldOrdersOfAgent(@Param("userId") UUID userId);

    /** Customers with at least one sold order in the period (walk-in orders have no customer). */
    @Query("SELECT COUNT(DISTINCT o.customer.id) FROM Order o WHERE " + O_SOLD
            + " AND o.customer IS NOT NULL AND o.createdAt >= :start AND o.createdAt < :end")
    Long countOrderingCustomers(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** Customers with more than one sold order in the period. */
    @Query("SELECT o.customer.id FROM Order o WHERE " + O_SOLD
            + " AND o.customer IS NOT NULL AND o.createdAt >= :start AND o.createdAt < :end"
            + " GROUP BY o.customer.id HAVING COUNT(o) > 1")
    List<java.util.UUID> findRepeatCustomerIds(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COUNT(o) FROM Order o WHERE " + O_SOLD + " AND o.createdAt >= :start AND o.createdAt < :end")
    Long countOrdersByDateRange(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT a.id AS agentId, a.agentCode AS agentCode, a.user.firstName AS firstName, a.user.lastName AS lastName, COUNT(o) AS totalOrders, COALESCE(SUM(o.totalAmount), 0) AS totalRevenue FROM Order o LEFT JOIN o.agent a LEFT JOIN a.user WHERE o.status NOT IN ('CANCELLED', 'RETURNED', 'RETURN_EXCHANGE') AND o.createdAt >= :start AND o.createdAt < :end GROUP BY a.id, a.agentCode, a.user.firstName, a.user.lastName")
    List<AgentSalesProjection> findSalesByAgent(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COALESCE(SUM(o.totalAmount), 0) AS totalRevenue, COUNT(o) AS totalOrders FROM Order o WHERE o.agent.id = :agentId AND o.status NOT IN ('CANCELLED', 'RETURNED', 'RETURN_EXCHANGE') AND o.createdAt >= :start AND o.createdAt < :end")
    List<SalesSummaryProjection> findSalesSummaryByAgent(@Param("agentId") UUID agentId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** Count and net value (VAT excluded, returns in their own month) per day, week, month or year. */
    @Query(value = "SELECT DATE_TRUNC(CAST(:unit AS text), e.booked_at) AS period, SUM(e.orders), SUM(e.amount) FROM "
            + SALE_ENTRIES + " GROUP BY 1 ORDER BY 1", nativeQuery = true)
    List<Object[]> findTrend(@Param("unit") String unit, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.createdAt >= :start AND o.createdAt < :end")
    Long countOrdersByDateRangeAllStatuses(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.status = 'DELIVERED' AND o.deliveredAt >= :start AND o.deliveredAt < :end")
    Long countDeliveredByDateRange(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT o.status, COUNT(o), COALESCE(SUM(o.totalAmount), 0) FROM Order o WHERE o.createdAt >= :start AND o.createdAt < :end GROUP BY o.status")
    List<Object[]> findOrderStatusDistribution(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** Orders placed per day, split by the status they are in now. */
    @Query(value = "SELECT CAST(o.created_at AS date), o.status, COUNT(*) FROM orders o "
            + "WHERE o.created_at >= :start AND o.created_at < :end GROUP BY 1, 2 ORDER BY 1", nativeQuery = true)
    List<Object[]> findDailyStatusCounts(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query(value = "SELECT e.order_source, SUM(e.orders), SUM(e.amount) FROM " + SALE_ENTRIES
            + " GROUP BY e.order_source", nativeQuery = true)
    List<Object[]> findSalesBySource(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query(value = "SELECT c.id, CONCAT(c.first_name, ' ', c.last_name), c.phone_number, SUM(e.orders), SUM(e.amount) FROM "
            + SALE_ENTRIES + " JOIN customers c ON c.id = e.customer_id "
            + "GROUP BY c.id, c.first_name, c.last_name, c.phone_number HAVING SUM(e.orders) > 0 ORDER BY SUM(e.amount) DESC",
            nativeQuery = true)
    List<Object[]> findTopCustomersByRevenue(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query(value = "SELECT AVG(EXTRACT(EPOCH FROM (o.delivered_at - o.created_at)) / 3600), MIN(EXTRACT(EPOCH FROM (o.delivered_at - o.created_at)) / 3600), MAX(EXTRACT(EPOCH FROM (o.delivered_at - o.created_at)) / 3600), COUNT(o) FROM orders o WHERE o.status = 'DELIVERED' AND o.delivered_at >= :start AND o.delivered_at < :end", nativeQuery = true)
    List<Object[]> findAvgDeliveryTime(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.createdAt >= :start AND o.createdAt < :end")
    Long countTotalOrdersByDateRange(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    List<Order> findByTripId(UUID tripId);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.trip.id = :tripId")
    long countByTripId(@Param("tripId") UUID tripId);

    @Query("SELECT o FROM Order o WHERE o.trip IS NULL AND o.status = :status")
    List<Order> findByTripIsNullAndStatus(@Param("status") com.ebee.order.enums.OrderStatus status);

    @Query("SELECT o FROM Order o WHERE o.trip IS NULL AND o.deliveryStatus = :deliveryStatus")
    List<Order> findByTripIsNullAndDeliveryStatus(@Param("deliveryStatus") DeliveryStatus deliveryStatus);

    @Query("SELECT o FROM Order o WHERE o.trip IS NULL")
    List<Order> findByTripIsNull();

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer c LEFT JOIN FETCH c.address LEFT JOIN FETCH o.deliveryAssignedTo LEFT JOIN FETCH o.trip WHERE o.trip IS NULL AND o.deliveryAssignedTo IS NULL AND o.status IN ('SHIPPED', 'FAILED')")
    List<Order> findUnassignedOrders();

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.agent a LEFT JOIN FETCH a.user LEFT JOIN FETCH o.customer c LEFT JOIN FETCH c.address LEFT JOIN FETCH o.deliveryAssignedTo LEFT JOIN FETCH o.trip WHERE o.trip IS NULL AND o.deliveryAssignedTo IS NULL AND o.status IN ('SHIPPED', 'FAILED')")
    Page<Order> findUnassignedOrdersPaged(Pageable pageable);

    @Query("SELECT o.trip.status FROM Order o WHERE o.id = :orderId")
    TripStatus findTripStatusByOrderId(@Param("orderId") UUID orderId);

    /** Rows: [customerId, sum of outstandingBalance]. Used by ledger reconciliation. */
    @Query("SELECT o.customer.id, COALESCE(SUM(o.outstandingBalance), 0) FROM Order o WHERE o.customer IS NOT NULL GROUP BY o.customer.id")
    List<Object[]> sumOutstandingByCustomer();

    /** Whether the product ever reached this customer: it is what lets them rate it. */
    @org.springframework.data.jpa.repository.Query("SELECT COUNT(i) > 0 FROM OrderItem i WHERE i.order.customer.id = :customerId "
            + "AND i.product.id = :productId AND i.order.status = com.ebee.order.enums.OrderStatus.DELIVERED")
    boolean customerReceived(@org.springframework.data.repository.query.Param("customerId") java.util.UUID customerId,
                             @org.springframework.data.repository.query.Param("productId") java.util.UUID productId);
}
