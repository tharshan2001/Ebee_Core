package com.ebee.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Mr. Buzz settings. Off unless switched on.
 *
 * @param enabled   shows the assistant to admins
 * @param retrieval how pages and guides are searched
 * @param answer    limits on the model that words the answer
 */
@ConfigurationProperties(prefix = "app.assistant")
public record AssistantProperties(
        boolean enabled,
        @DefaultValue Retrieval retrieval,
        @DefaultValue Answer answer) {

    /**
     * @param embeddingDir folder holding {@code model.onnx} and {@code tokenizer.json}; blank turns search off
     * @param minScore     cosine similarity below which nothing counts as a match
     */
    public record Retrieval(
            @DefaultValue("") String embeddingDir,
            @DefaultValue("0.35") double minScore) {
    }

    /**
     * @param timeout   longest to wait for the model before showing the guide on its own
     * @param perMinute model calls allowed a minute across all users; MyLLM allows 10 per key
     */
    public record Answer(
            @DefaultValue("12s") Duration timeout,
            @DefaultValue("8") int perMinute) {
    }
}
