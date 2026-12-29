package com.ebee.tax.repository;

import com.ebee.tax.entity.VatEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface VatEntryRepository extends JpaRepository<VatEntry, UUID> {

    /** One VAT payment at a time: the next one waits and then sees what is still due. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(7461002) AS text)", nativeQuery = true)
    String lockPayments();

    /** Rows: [direction, sourceType, Σ taxable, Σ tax] for the period (inclusive). */
    @Query("SELECT v.direction, v.sourceType, COALESCE(SUM(v.taxableAmount), 0), COALESCE(SUM(v.taxAmount), 0) "
            + "FROM VatEntry v WHERE v.entryDate >= :from AND v.entryDate <= :to "
            + "GROUP BY v.direction, v.sourceType")
    List<Object[]> summarize(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** VAT on sales less VAT on purchases up to a date, payments to the tax authority left out. */
    @Query("SELECT COALESCE(SUM(CASE WHEN v.direction = com.ebee.tax.entity.VatEntry.Direction.OUTPUT THEN v.taxAmount "
            + "ELSE -v.taxAmount END), 0) FROM VatEntry v "
            + "WHERE v.sourceType <> com.ebee.tax.entity.VatEntry.SourceType.REMITTANCE AND v.entryDate <= :asOf")
    java.math.BigDecimal sumOwed(@Param("asOf") LocalDate asOf);

    /** Paid to the tax authority up to a date. */
    @Query("SELECT COALESCE(-SUM(v.taxAmount), 0) FROM VatEntry v "
            + "WHERE v.sourceType = com.ebee.tax.entity.VatEntry.SourceType.REMITTANCE AND v.entryDate <= :asOf")
    java.math.BigDecimal sumPaid(@Param("asOf") LocalDate asOf);

    @Query("SELECT COALESCE(SUM(v.taxAmount), 0) FROM VatEntry v WHERE v.direction = :direction AND v.entryDate <= :asOf")
    java.math.BigDecimal sumTaxAsOf(@Param("direction") com.ebee.tax.entity.VatEntry.Direction direction,
                                    @Param("asOf") LocalDate asOf);
}
