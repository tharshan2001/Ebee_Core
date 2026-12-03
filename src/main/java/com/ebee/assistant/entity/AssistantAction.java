package com.ebee.assistant.entity;

import com.ebee.assistant.enums.ActionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/** Something prepared in chat. What gets done is read from here, never from what the browser sends later. */
@Entity
@Table(name = "assistant_actions")
public class AssistantAction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private UUID requestedBy;

    @Column(name = "action_type", nullable = false, updatable = false, length = 40)
    private String actionType;

    /** JSON: the collected values and the lines the person was shown. */
    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ActionStatus status = ActionStatus.PENDING;

    @Column(name = "result_label", length = 200)
    private String resultLabel;

    @Column(name = "result_route", length = 200)
    private String resultRoute;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private LocalDateTime expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    protected AssistantAction() {
    }

    public AssistantAction(UUID requestedBy, String actionType, String payload, LocalDateTime createdAt,
                           LocalDateTime expiresAt) {
        this.requestedBy = requestedBy;
        this.actionType = actionType;
        this.payload = payload;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRequestedBy() {
        return requestedBy;
    }

    public String getActionType() {
        return actionType;
    }

    public String getPayload() {
        return payload;
    }

    public ActionStatus getStatus() {
        return status;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }
}
