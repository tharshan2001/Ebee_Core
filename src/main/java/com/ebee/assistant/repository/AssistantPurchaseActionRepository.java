package com.ebee.assistant.repository;

import com.ebee.assistant.entity.AssistantPurchaseAction;
import com.ebee.assistant.enums.ActionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

public interface AssistantPurchaseActionRepository extends JpaRepository<AssistantPurchaseAction, UUID> {

    /** Takes a waiting, unexpired action of this user. One database update, so only one caller can win. */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("""
            update AssistantPurchaseAction a set a.status = :to, a.decidedAt = :now
             where a.id = :id and a.requestedBy = :userId and a.expiresAt > :now
               and a.status = com.ebee.assistant.enums.ActionStatus.PENDING""")
    int claim(@Param("id") UUID id, @Param("userId") UUID userId, @Param("to") ActionStatus to,
              @Param("now") LocalDateTime now);

    /** Records how a claimed action ended: executed with its order, or back to waiting. */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("""
            update AssistantPurchaseAction a set a.status = :to, a.purchaseOrderId = :orderId
             where a.id = :id and a.status = com.ebee.assistant.enums.ActionStatus.EXECUTING""")
    int finish(@Param("id") UUID id, @Param("to") ActionStatus to, @Param("orderId") UUID orderId);
}
