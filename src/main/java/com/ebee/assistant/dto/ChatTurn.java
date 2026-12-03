package com.ebee.assistant.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** One earlier line of the conversation, as the panel remembers it. */
public record ChatTurn(
        @NotNull Speaker speaker,
        @NotNull @Size(max = 2000) String text) {

    public enum Speaker {
        USER,
        ASSISTANT
    }
}
