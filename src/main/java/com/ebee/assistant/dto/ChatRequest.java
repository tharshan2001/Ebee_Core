package com.ebee.assistant.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * @param task    the task in progress, exactly as the last reply returned it; null when just talking
 * @param history earlier lines, oldest first: what the user typed and what the model said in free talk. Never
 *                live figures.
 * @param choice  the id picked from the choices last offered for {@code message}, or {@code chat}; null otherwise
 */
public record ChatRequest(
        @NotBlank(message = "Type a message first.")
        @Size(max = 1000, message = "Keep your message under 1000 characters")
        String message,

        @Valid
        TaskState task,

        @Size(max = 12, message = "Too much earlier conversation was sent")
        List<@Valid @NotNull ChatTurn> history,

        @Size(max = 60)
        String choice) {

    public ChatRequest {
        history = history == null ? List.of() : history;
    }

    public ChatRequest(String message, TaskState task) {
        this(message, task, List.of(), null);
    }

    public ChatRequest(String message, TaskState task, List<ChatTurn> history) {
        this(message, task, history, null);
    }
}
