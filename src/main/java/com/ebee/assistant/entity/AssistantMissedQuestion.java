package com.ebee.assistant.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

/** A question whose answer was not what the person meant. */
@Entity
@Table(name = "assistant_missed_questions")
public class AssistantMissedQuestion {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 1000)
    private String question;

    @Column(name = "shown_kind", nullable = false, length = 20)
    private String shownKind;

    @Column(name = "shown_title", length = 200)
    private String shownTitle;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected AssistantMissedQuestion() {
    }

    public AssistantMissedQuestion(String question, String shownKind, String shownTitle) {
        this.question = question;
        this.shownKind = shownKind;
        this.shownTitle = shownTitle;
    }

    public UUID getId() { return id; }
    public String getQuestion() { return question; }
    public String getShownKind() { return shownKind; }
    public String getShownTitle() { return shownTitle; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
