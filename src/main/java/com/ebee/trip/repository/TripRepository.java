package com.ebee.trip.repository;

import com.ebee.trip.entity.Trip;
import com.ebee.trip.enums.TripStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TripRepository extends JpaRepository<Trip, UUID> {

    boolean existsByNameAndStatusIn(String name, List<TripStatus> statuses);

    boolean existsByNameAndStatusInAndIdNot(String name, List<TripStatus> statuses, UUID id);

    List<Trip> findByDriverIdAndStatusIn(UUID driverId, List<TripStatus> statuses);

    @Query("SELECT t FROM Trip t WHERE t.driver.id = :driverId AND t.status = :status")
    Optional<Trip> findByDriverIdAndStatus(@Param("driverId") UUID driverId, @Param("status") TripStatus status);

    Optional<Trip> findById(UUID id);

    /**
     * Holds the trip until the transaction ends. Call it before reading the trip, so two people changing
     * one trip (adding an order while it is cancelled, confirmed or started) go one after the other.
     */
    @Query(value = "SELECT id FROM delivery_trips WHERE id = :id FOR NO KEY UPDATE", nativeQuery = true)
    UUID lock(@Param("id") UUID id);

    /** Trips on the road on any day of the period, so one over a month's end is in both months. */
    @Query("SELECT t FROM Trip t WHERE (:status IS NULL OR t.status = :status) " +
            "AND (:driverId IS NULL OR t.driver.id = :driverId) " +
            "AND t.endDate >= COALESCE(:dateFrom, CAST('0001-01-01' AS date)) " +
            "AND t.startDate <= COALESCE(:dateTo, CAST('9999-12-31' AS date)) " +
            "ORDER BY t.startDate, t.createdAt, t.id")
    List<Trip> search(@Param("status") TripStatus status,
                      @Param("driverId") UUID driverId,
                      @Param("dateFrom") LocalDate dateFrom,
                      @Param("dateTo") LocalDate dateTo);

    @Query("SELECT t FROM Trip t WHERE (:status IS NULL OR t.status = :status) " +
            "AND (:driverId IS NULL OR t.driver.id = :driverId) " +
            "AND t.endDate >= COALESCE(:dateFrom, CAST('0001-01-01' AS date)) " +
            "AND t.startDate <= COALESCE(:dateTo, CAST('9999-12-31' AS date))")
    Page<Trip> search(@Param("status") TripStatus status,
                      @Param("driverId") UUID driverId,
                      @Param("dateFrom") LocalDate dateFrom,
                      @Param("dateTo") LocalDate dateTo,
                      Pageable pageable);

    /** {@link #search} plus a lower-case LIKE pattern on the trip or driver name ("%" matches all). */
    @Query(value = "SELECT t FROM Trip t LEFT JOIN t.driver d LEFT JOIN d.user u WHERE (:status IS NULL OR t.status = :status) "
            + "AND (:driverId IS NULL OR d.id = :driverId) "
            + "AND t.endDate >= COALESCE(:dateFrom, CAST('0001-01-01' AS date)) "
            + "AND t.startDate <= COALESCE(:dateTo, CAST('9999-12-31' AS date)) "
            + "AND (LOWER(t.name) LIKE :q OR LOWER(CONCAT(COALESCE(u.firstName, ''), ' ', COALESCE(u.lastName, ''))) LIKE :q)",
           countQuery = "SELECT COUNT(t) FROM Trip t LEFT JOIN t.driver d LEFT JOIN d.user u WHERE (:status IS NULL OR t.status = :status) "
            + "AND (:driverId IS NULL OR d.id = :driverId) "
            + "AND t.endDate >= COALESCE(:dateFrom, CAST('0001-01-01' AS date)) "
            + "AND t.startDate <= COALESCE(:dateTo, CAST('9999-12-31' AS date)) "
            + "AND (LOWER(t.name) LIKE :q OR LOWER(CONCAT(COALESCE(u.firstName, ''), ' ', COALESCE(u.lastName, ''))) LIKE :q)")
    Page<Trip> searchByText(@Param("status") TripStatus status,
                            @Param("driverId") UUID driverId,
                            @Param("dateFrom") LocalDate dateFrom,
                            @Param("dateTo") LocalDate dateTo,
                            @Param("q") String q,
                            Pageable pageable);

    /** Rows of [status, number of trips], filtered the same way as {@link #searchByText}. */
    @Query("SELECT t.status, COUNT(t) FROM Trip t LEFT JOIN t.driver d LEFT JOIN d.user u "
            + "WHERE (:driverId IS NULL OR d.id = :driverId) "
            + "AND t.endDate >= COALESCE(:dateFrom, CAST('0001-01-01' AS date)) "
            + "AND t.startDate <= COALESCE(:dateTo, CAST('9999-12-31' AS date)) "
            + "AND (LOWER(t.name) LIKE :q OR LOWER(CONCAT(COALESCE(u.firstName, ''), ' ', COALESCE(u.lastName, ''))) LIKE :q) "
            + "GROUP BY t.status")
    List<Object[]> countByStatus(@Param("driverId") UUID driverId,
                                 @Param("dateFrom") LocalDate dateFrom,
                                 @Param("dateTo") LocalDate dateTo,
                                 @Param("q") String q);
}
