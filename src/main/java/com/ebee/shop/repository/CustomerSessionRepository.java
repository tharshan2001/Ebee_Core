package com.ebee.shop.repository;

import com.ebee.shop.entity.CustomerSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

public interface CustomerSessionRepository extends JpaRepository<CustomerSession, UUID> {

    Optional<CustomerSession> findByTokenHash(String tokenHash);

    @Modifying
    @Query("DELETE FROM CustomerSession s WHERE s.tokenHash = :tokenHash")
    void deleteByTokenHash(String tokenHash);

    @Modifying
    @Query("DELETE FROM CustomerSession s WHERE s.expiresAt < :now")
    void deleteExpired(LocalDateTime now);
}
