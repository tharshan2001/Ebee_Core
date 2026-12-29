package com.ebee.driver.repository;

import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface DriverRepository extends JpaRepository<Driver, UUID> {
    Optional<Driver> findByUserId(UUID userId);

    boolean existsByUserId(UUID userId);

    /** Holds the driver until the transaction ends, so two trips can't both be started for them. */
    @Query(value = "SELECT id FROM drivers WHERE id = :id FOR NO KEY UPDATE", nativeQuery = true)
    UUID lock(@Param("id") UUID id);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE Driver d SET d.fcmToken = NULL WHERE d.user.id = :userId")
    void clearFcmTokenOfUser(@Param("userId") UUID userId);

    @Query("SELECT d FROM Driver d LEFT JOIN FETCH d.user WHERE d.availability = :availability")
    List<Driver> findByAvailability(@Param("availability") DriverAvailability availability);

    @Query(value = "SELECT d FROM Driver d LEFT JOIN FETCH d.user WHERE d.availability = :availability",
           countQuery = "SELECT COUNT(d) FROM Driver d WHERE d.availability = :availability")
    Page<Driver> findByAvailability(@Param("availability") DriverAvailability availability, Pageable pageable);

    @Query(value = "SELECT d FROM Driver d LEFT JOIN FETCH d.user",
           countQuery = "SELECT COUNT(d) FROM Driver d")
    Page<Driver> findAll(Pageable pageable);

    String LIST_FILTER = "d.availability IN :availabilities AND (LOWER(CONCAT(u.firstName, ' ', u.lastName)) LIKE :q "
            + "OR LOWER(u.email) LIKE :q OR u.phoneNumber LIKE :q OR LOWER(d.licenseNumber) LIKE :q)";

    /** The driver list. {@code q} is a lower-case LIKE pattern. */
    @Query(value = "SELECT d FROM Driver d LEFT JOIN FETCH d.user u WHERE " + LIST_FILTER,
           countQuery = "SELECT COUNT(d) FROM Driver d LEFT JOIN d.user u WHERE " + LIST_FILTER)
    Page<Driver> search(@Param("availabilities") java.util.Collection<DriverAvailability> availabilities,
                        @Param("q") String q, Pageable pageable);

    /** Rows: [availability, drivers]. */
    @Query("SELECT d.availability, COUNT(d) FROM Driver d GROUP BY d.availability")
    List<Object[]> countByAvailability();
}
