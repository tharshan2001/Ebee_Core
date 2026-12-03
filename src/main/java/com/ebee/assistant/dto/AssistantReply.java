package com.ebee.assistant.dto;

import java.util.List;

/** @param generated true when {@code text} was worded by the model from the guide or page shown */
public record AssistantReply(
        Kind kind,
        String title,
        String text,
        boolean generated,
        List<String> steps,
        String note,
        Link link,
        List<AssistantSuggestion> suggestions) {

    public enum Kind {
        /** A page to open. */
        PAGE,
        /** A workflow explained as steps. */
        GUIDE,
        /** Nothing matched. */
        UNKNOWN
    }

    public record Link(String label, String route) {
    }
}
