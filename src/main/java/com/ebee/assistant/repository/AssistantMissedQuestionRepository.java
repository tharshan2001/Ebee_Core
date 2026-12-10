package com.ebee.assistant.repository;

import com.ebee.assistant.entity.AssistantMissedQuestion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AssistantMissedQuestionRepository extends JpaRepository<AssistantMissedQuestion, UUID> {
}
