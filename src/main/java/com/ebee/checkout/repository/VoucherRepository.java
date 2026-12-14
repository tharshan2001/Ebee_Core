package com.ebee.checkout.repository;

import com.ebee.checkout.entity.Voucher;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VoucherRepository extends JpaRepository<Voucher, UUID> {

    Optional<Voucher> findByCode(String code);

    /** Held until the order commits, so the last use cannot be taken twice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM Voucher v WHERE v.code = :code")
    Optional<Voucher> lockByCode(@Param("code") String code);

    List<Voucher> findAllByOrderByCreatedAtDesc();

    /** A cancelled order gives the use back. */
    @Query(value = "SELECT COUNT(*) FROM orders WHERE voucher_code = :code AND status <> 'CANCELLED'",
            nativeQuery = true)
    long uses(@Param("code") String code);

    @Query(value = "SELECT COUNT(*) FROM orders o JOIN customers c ON c.id = o.customer_id "
            + "WHERE o.voucher_code = :code AND o.status <> 'CANCELLED' AND c.phone_number = :phone",
            nativeQuery = true)
    long usesBy(@Param("code") String code, @Param("phone") String phone);
}
