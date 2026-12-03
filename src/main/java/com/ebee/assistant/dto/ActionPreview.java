package com.ebee.assistant.dto;

import com.ebee.assistant.enums.ActionStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Exactly what approving will do. {@code result} is set once it is done. */
public record ActionPreview(
        UUID id,
        ActionStatus status,
        String title,
        List<Line> lines,
        String note,
        String approveLabel,
        AssistantReply.Link result,
        LocalDateTime expiresAt) {

    public record Line(String label, String value) {
    }
}
