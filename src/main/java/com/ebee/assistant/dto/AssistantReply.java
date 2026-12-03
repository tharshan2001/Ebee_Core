package com.ebee.assistant.dto;

import java.math.BigDecimal;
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
        List<AssistantSuggestion> suggestions,
        Prefill prefill) {

    public enum Kind {
        /** A page to open. */
        PAGE,
        /** A workflow explained as steps. */
        GUIDE,
        /** Figures read from Ebee just now. */
        DATA,
        /** A purchase form to fill in, preview and approve. */
        PURCHASE,
        /** Nothing matched. */
        UNKNOWN
    }

    /** One line of a live answer; {@code route} opens the record and may be null. */
    public record Row(String label, String detail, String value, String route) {
    }

    /** Values read from the question to start a form with; any may be null. */
    public record Prefill(BigDecimal quantity, BigDecimal unitPrice) {
    }

    public record Link(String label, String route) {
    }
}
