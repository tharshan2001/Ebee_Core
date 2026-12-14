package com.ebee.shop.repository;

import com.ebee.shop.entity.CustomerSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;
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

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE CustomerSession s SET s.fcmToken = null WHERE s.fcmToken = :token")
    void clearPushToken(String token);

    @Query("SELECT DISTINCT s.fcmToken FROM CustomerSession s "
            + "WHERE s.phone = :phone AND s.fcmToken IS NOT NULL AND s.expiresAt > :now")
    List<String> findPushTokens(String phone, LocalDateTime now);
}
