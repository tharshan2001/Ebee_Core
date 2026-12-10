package com.ebee.assistant.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** What was asked and what Mr. Buzz showed for it. */
public record MissedQuestionRequest(
        @NotBlank @Size(max = 1000) String question,
        @NotBlank @Size(max = 20) String kind,
        @Size(max = 200) String shown) {
}
