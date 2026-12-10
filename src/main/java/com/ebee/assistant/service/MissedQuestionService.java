package com.ebee.assistant.service;

import com.ebee.assistant.dto.MissedQuestionRequest;
import com.ebee.assistant.entity.AssistantMissedQuestion;
import com.ebee.assistant.repository.AssistantMissedQuestionRepository;
import org.springframework.stereotype.Service;

/** Keeps the questions people said were answered with the wrong thing. */
@Service
public class MissedQuestionService {

    private final AssistantMissedQuestionRepository repository;

    public MissedQuestionService(AssistantMissedQuestionRepository repository) {
        this.repository = repository;
    }

    public void record(MissedQuestionRequest request) {
        repository.save(new AssistantMissedQuestion(request.question().strip(), request.kind(), request.shown()));
    }
}
