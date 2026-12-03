package com.ebee.assistant.dto;

import java.util.List;

/** @param generated true when {@code text} was worded by the model from the guide or page shown */
public record AssistantReply(
        Kind kind,
        String title,
        String text,
        boolean generated,
        List<String> steps,
        List<Row> rows,
        String note,
        Link link,
        List<AssistantSuggestion> suggestions) {

    public enum Kind {
        /** A page to open. */
        PAGE,
        /** A workflow explained as steps. */
        GUIDE,
        /** Figures read from Ebee just now. */
        DATA,
        /** Nothing matched. */
        UNKNOWN
    }

    /** One line of a live answer; {@code route} opens the record and may be null. */
    public record Row(String label, String detail, String value, String route) {
    }

    public record Link(String label, String route) {
    }
}
