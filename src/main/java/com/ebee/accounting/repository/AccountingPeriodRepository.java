package com.ebee.accounting.repository;

import com.ebee.accounting.entity.AccountingPeriod;
import com.ebee.accounting.enums.PeriodStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AccountingPeriodRepository extends JpaRepository<AccountingPeriod, UUID> {

    /** Close / reopen / archive take this so they wait for in-flight postings and block new ones. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM AccountingPeriod p WHERE p.id = :id")
    Optional<AccountingPeriod> findByIdForUpdate(@Param("id") UUID id);

    /** Postings share this lock (many at once), so a close cannot slip in between the check and the write. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_READ)
    @Query("SELECT p FROM AccountingPeriod p WHERE p.id = :id")
    Optional<AccountingPeriod> findByIdForShare(@Param("id") UUID id);

    /** Serialises creation of a missing fiscal year / period until the transaction ends. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(7461001) AS text)", nativeQuery = true)
    String lockPeriodCreation();

    Optional<AccountingPeriod> findByMonthAndYear(Integer month, Integer year);

    /** With OPEN: the latest month that has been closed or archived. */
    Optional<AccountingPeriod> findFirstByStatusNotOrderByEndDateDesc(PeriodStatus status);

    List<AccountingPeriod> findByYear(Integer year);

    List<AccountingPeriod> findByStatus(PeriodStatus status);

    @Query("SELECT p FROM AccountingPeriod p WHERE p.year = :year ORDER BY p.month")
    List<AccountingPeriod> findByYearOrderByMonth(@Param("year") Integer year);

    @Query("SELECT p FROM AccountingPeriod p WHERE p.fiscalYear.id = :fiscalYearId ORDER BY p.month")
    List<AccountingPeriod> findByFiscalYearIdOrderByMonth(@Param("fiscalYearId") UUID fiscalYearId);

    @Query("SELECT p FROM AccountingPeriod p WHERE p.status = 'OPEN' ORDER BY p.year DESC, p.month DESC")
    List<AccountingPeriod> findOpenPeriods();

    @Query("SELECT p FROM AccountingPeriod p WHERE p.year = :year AND p.month = :month")
    Optional<AccountingPeriod> findByYearAndMonth(@Param("year") Integer year, @Param("month") Integer month);

    java.util.Optional<AccountingPeriod> findFirstByOrderByStartDateAsc();
}
