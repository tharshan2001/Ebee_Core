package com.ebee.assistant.repository;

import com.ebee.assistant.entity.AssistantAction;
import com.ebee.assistant.enums.ActionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

public interface AssistantActionRepository extends JpaRepository<AssistantAction, UUID> {

    /** Takes a waiting, unexpired action of this user. One database update, so only one caller can win. */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("""
            update AssistantAction a set a.status = :to, a.decidedAt = :now
             where a.id = :id and a.requestedBy = :userId and a.expiresAt > :now
               and a.status = com.ebee.assistant.enums.ActionStatus.PENDING""")
    int claim(@Param("id") UUID id, @Param("userId") UUID userId, @Param("to") ActionStatus to,
              @Param("now") LocalDateTime now);

    /** Records how a claimed action ended: executed with its result, or back to waiting. */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("""
            update AssistantAction a set a.status = :to, a.resultLabel = :label, a.resultRoute = :route
             where a.id = :id and a.status = com.ebee.assistant.enums.ActionStatus.EXECUTING""")
    int finish(@Param("id") UUID id, @Param("to") ActionStatus to, @Param("label") String label,
               @Param("route") String route);
}
