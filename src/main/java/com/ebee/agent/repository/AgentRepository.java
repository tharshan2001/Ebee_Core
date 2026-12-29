package com.ebee.agent.repository;

import com.ebee.agent.entity.Agent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AgentRepository extends JpaRepository<Agent, UUID> {

    /** For changes to the running totals, so two of them queue instead of overwriting each other. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Agent a WHERE a.id = :id")
    Optional<Agent> findByIdForUpdate(@Param("id") UUID id);

    /** Locks the agents' rows (in id order, so two batches cannot deadlock) until the transaction ends. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT a FROM Agent a WHERE a.id IN :ids ORDER BY a.id")
    java.util.List<Agent> findAllByIdForUpdate(@org.springframework.data.repository.query.Param("ids") java.util.Collection<UUID> ids);

    @Query("SELECT a FROM Agent a LEFT JOIN FETCH a.user WHERE a.user.id = :userId")
    Optional<Agent> findByUserId(@Param("userId") UUID userId);

    boolean existsByUserId(UUID userId);

    boolean existsByAgentCode(String agentCode);

    @Query("SELECT a FROM Agent a LEFT JOIN FETCH a.user WHERE a.agentCode = :agentCode")
    Optional<Agent> findByAgentCode(@Param("agentCode") String agentCode);

    @Query("SELECT a FROM Agent a LEFT JOIN FETCH a.user")
    List<Agent> findAllWithUser();

    @Query("SELECT a FROM Agent a LEFT JOIN FETCH a.user WHERE a.id = :id")
    Optional<Agent> findByIdWithUser(@Param("id") UUID id);

    @Query("SELECT a FROM Agent a LEFT JOIN FETCH a.user WHERE a.id IN :ids")
    List<Agent> findAllByIdWithUser(@Param("ids") List<UUID> ids);

    @Query("SELECT MAX(a.agentCode) FROM Agent a WHERE a.agentCode LIKE :pattern")
    String findMaxAgentCodeByPattern(@Param("pattern") String pattern);

    @Query("SELECT COUNT(a) FROM Agent a WHERE a.createdAt >= :start AND a.createdAt < :end")
    Long countNewAgentsSince(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    @Query("SELECT COALESCE(a.district, 'Unknown'), COUNT(a), SUM(CASE WHEN a.isActive = true THEN 1 ELSE 0 END) FROM Agent a GROUP BY a.district ORDER BY COUNT(a) DESC")
    List<Object[]> findAgentDistrictDistribution();

    @Query("SELECT a FROM Agent a LEFT JOIN FETCH a.user")
    Page<Agent> findAllWithUser(Pageable pageable);

    @Query("SELECT a FROM Agent a LEFT JOIN FETCH a.user WHERE LOWER(a.agentCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(a.user.firstName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(a.user.lastName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(a.user.phoneNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(a.nicNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(CAST(a.district AS string)) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(CONCAT(a.user.firstName, ' ', a.user.lastName)) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(a.user.email) LIKE LOWER(CONCAT('%', :search, '%'))")
    List<Agent> findBySearchTerm(@Param("search") String search);

    String LIST_FILTER = "a.isActive IN :active AND (LOWER(a.agentCode) LIKE :q "
            + "OR LOWER(CONCAT(u.firstName, ' ', u.lastName)) LIKE :q OR LOWER(u.phoneNumber) LIKE :q OR LOWER(u.email) LIKE :q "
            + "OR LOWER(a.nicNumber) LIKE :q OR LOWER(CAST(a.district AS string)) LIKE :q)";

    /** Agents in one of the given states. {@code q} is a lower-case LIKE pattern. */
    @Query(value = "SELECT a FROM Agent a LEFT JOIN FETCH a.user u WHERE " + LIST_FILTER,
           countQuery = "SELECT COUNT(a) FROM Agent a LEFT JOIN a.user u WHERE " + LIST_FILTER)
    Page<Agent> search(@Param("active") java.util.Collection<Boolean> active, @Param("q") String q, Pageable pageable);

    @Query("SELECT COUNT(a) FROM Agent a WHERE a.isActive = true")
    Long countActive();

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("UPDATE Agent a SET a.fcmToken = :token WHERE a.id = :agentId")
    void setFcmToken(@org.springframework.data.repository.query.Param("agentId") java.util.UUID agentId,
                     @org.springframework.data.repository.query.Param("token") String token);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("UPDATE Agent a SET a.fcmToken = NULL WHERE a.fcmToken = :token")
    void clearFcmToken(@org.springframework.data.repository.query.Param("token") String token);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("UPDATE Agent a SET a.fcmToken = NULL WHERE a.user.id = :userId")
    void clearFcmTokenOfUser(@org.springframework.data.repository.query.Param("userId") java.util.UUID userId);
}
