package com.ebee.purchase.repository;

import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.enums.PurchaseOrderStatus;
import com.ebee.purchase.enums.PurchasePaymentStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {

    @Query("SELECT po FROM PurchaseOrder po LEFT JOIN FETCH po.supplier LEFT JOIN FETCH po.items i LEFT JOIN FETCH i.product WHERE po.id = :id")
    Optional<PurchaseOrder> findByIdWithItems(@Param("id") UUID id);

    /**
     * The order as it is once nobody else is changing it. The rows are locked before the order is
     * read: a lock taken by the reading query itself handed back the figures from before the wait,
     * so two payments at the same moment were both booked.
     */
    default Optional<PurchaseOrder> findByIdWithItemsLocked(UUID id) {
        lockSupplierOf(id);
        lock(id);
        return findByIdWithSupplier(id);
    }

    /** The supplier comes first, as in a payment to the supplier, so the two never wait for each other. */
    @Query(value = "SELECT s.id FROM suppliers s WHERE s.id = (SELECT supplier_id FROM purchase_orders WHERE id = :id) "
            + "FOR NO KEY UPDATE", nativeQuery = true)
    UUID lockSupplierOf(@Param("id") UUID id);

    @Query(value = "SELECT id FROM purchase_orders WHERE id = :id FOR UPDATE", nativeQuery = true)
    UUID lock(@Param("id") UUID id);

    @Query("SELECT po FROM PurchaseOrder po LEFT JOIN FETCH po.supplier WHERE po.id = :id")
    Optional<PurchaseOrder> findByIdWithSupplier(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT po FROM PurchaseOrder po LEFT JOIN FETCH po.supplier WHERE po.id = :id")
    Optional<PurchaseOrder> findByIdWithAttachments(@Param("id") UUID id);

    @Query("SELECT DISTINCT po FROM PurchaseOrder po LEFT JOIN FETCH po.supplier LEFT JOIN FETCH po.createdBy WHERE po.supplier.id = :supplierId")
    Page<PurchaseOrder> findBySupplierId(@Param("supplierId") UUID supplierId, Pageable pageable);

    /** Any part of the number or of the supplier's name, small or capital letters. */
    @Query("SELECT DISTINCT po FROM PurchaseOrder po LEFT JOIN FETCH po.supplier s LEFT JOIN FETCH po.createdBy "
            + "WHERE LOCATE(LOWER(:text), LOWER(po.poNumber)) > 0 OR LOCATE(LOWER(:text), LOWER(s.name)) > 0")
    Page<PurchaseOrder> search(@Param("text") String text, Pageable pageable);

    @Query("SELECT DISTINCT po FROM PurchaseOrder po LEFT JOIN FETCH po.supplier LEFT JOIN FETCH po.createdBy WHERE po.status = :status")
    Page<PurchaseOrder> findByStatus(@Param("status") PurchaseOrderStatus status, Pageable pageable);

    @Query("SELECT DISTINCT po FROM PurchaseOrder po LEFT JOIN FETCH po.supplier LEFT JOIN FETCH po.createdBy")
    Page<PurchaseOrder> findAllWithDetails(Pageable pageable);

    long countByPoNumberStartingWith(String prefix);

    Optional<PurchaseOrder> findByPoNumber(String poNumber);

    @Query("SELECT po FROM PurchaseOrder po LEFT JOIN FETCH po.supplier LEFT JOIN FETCH po.createdBy " +
            "WHERE po.supplier.id = :supplierId AND po.paymentStatus IN :statuses ORDER BY po.receivedAt ASC")
    List<PurchaseOrder> findBySupplierIdAndPaymentStatusInOrderByReceivedAtAsc(
            @Param("supplierId") UUID supplierId, @Param("statuses") List<PurchasePaymentStatus> statuses);
}
