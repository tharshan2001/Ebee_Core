package com.ebee.assistant.dto;

import jakarta.validation.constraints.Size;

/** Either a typed question or the id of a suggestion that was clicked. */
public record AssistantAskRequest(
        @Size(max = 300, message = "Keep your question under 300 characters")
        String text,

        @Size(max = 80, message = "Unknown suggestion")
        String id) {
}
