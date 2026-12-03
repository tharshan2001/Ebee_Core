package com.ebee.assistant.service.live;

import com.ebee.assistant.dto.AssistantReply;

import java.util.List;

/**
 * A question answered from live Ebee data. Read only: an implementation calls existing services and words
 * the result itself. The model never sees these figures.
 */
public interface LiveAnswer {

    /** The id of its entry in {@code assistant/answers.json}. */
    String id();

    /** @param question what was typed, for reading a period or number out of it; empty for a clicked suggestion */
    Result answer(String question);

    record Result(String summary, List<AssistantReply.Row> rows) {

        static Result of(String summary) {
            return new Result(summary, List.of());
        }
    }
}
