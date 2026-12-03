package com.ebee.assistant.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param task the task in progress, exactly as the last reply returned it; null when just talking */
public record ChatRequest(
        @NotBlank(message = "Type a message first.")
        @Size(max = 500, message = "Keep your message under 500 characters")
        String message,

        @Valid
        TaskState task) {
}
