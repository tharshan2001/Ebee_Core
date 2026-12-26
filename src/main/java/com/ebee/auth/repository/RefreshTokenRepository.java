package com.ebee.auth.repository;

import com.ebee.auth.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHashAndUserIdAndExpiresAtAfter(String tokenHash, UUID userId, LocalDateTime now);

    /** Whether the session is still signed in: signing out and changing the password delete its rows. */
    boolean existsBySessionIdAndExpiresAtAfter(UUID sessionId, LocalDateTime now);

    /** Makes renewing a session and ending it take turns, so a renewal can't outlive a password change. */
    @Query(value = "SELECT CAST(id AS varchar) FROM users WHERE id = :userId FOR NO KEY UPDATE", nativeQuery = true)
    String lockUser(@Param("userId") UUID userId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM RefreshToken t WHERE t.userId = :userId AND t.sessionId = :sessionId")
    int deleteSession(@Param("userId") UUID userId, @Param("sessionId") UUID sessionId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM RefreshToken t WHERE t.userId = :userId")
    int deleteAllOfUser(@Param("userId") UUID userId);

    @Modifying
    @Query("DELETE FROM RefreshToken t WHERE t.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
