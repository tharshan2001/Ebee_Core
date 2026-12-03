package com.ebee.assistant.dto;

import java.util.List;

public record AssistantReply(
        Kind kind,
        String title,
        String text,
        List<String> steps,
        String note,
        Link link,
        List<AssistantSuggestion> suggestions) {

    public enum Kind {
        /** A page to open. */
        PAGE,
        /** A workflow explained as steps. */
        GUIDE,
        /** Not sure what was meant: pick one. */
        CHOICES,
        /** Nothing matched. */
        UNKNOWN
    }

    public record Link(String label, String route) {
    }
}
