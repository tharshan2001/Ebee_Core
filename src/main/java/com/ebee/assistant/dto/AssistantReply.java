package com.ebee.assistant.dto;

import java.util.List;

/**
 * One message from Mr. Buzz.
 *
 * @param generated true when the model wrote {@code text}
 * @param task      the task now in progress, to send back with the next message; null when there is none
 * @param action    something waiting for approval
 * @param choices   what the message might have meant, when Mr. Buzz is asking; empty otherwise
 */
public record AssistantReply(
        Kind kind,
        String title,
        String text,
        boolean generated,
        List<String> steps,
        List<Row> rows,
        String note,
        Link link,
        TaskState task,
        ActionPreview action,
        List<Choice> choices) {

    public enum Kind {
        /** A page to open. */
        PAGE,
        /** A workflow explained as steps. */
        GUIDE,
        /** Figures read from Ebee just now. */
        DATA,
        /** A question about a task, or a note about it. */
        TASK,
        /** The model talking, not from Ebee's own knowledge. */
        CHAT,
        /** Not sure what was meant: here are the likely ones. */
        CHOICES,
        /** Nothing to say. */
        UNKNOWN
    }

    /** One line of a live answer; {@code route} opens the record and may be null. */
    public record Row(String label, String detail, String value, String route) {
    }

    public record Link(String label, String route) {
    }

    /** @param id sent back, with the same message, as the person's choice */
    public record Choice(String id, String label) {
    }

    public static AssistantReply ask(String text, List<Choice> choices) {
        return new AssistantReply(Kind.CHOICES, null, text, false, List.of(), List.of(), null, null, null, null, choices);
    }

    public static AssistantReply say(Kind kind, String text, boolean generated, String note, TaskState task) {
        return new AssistantReply(kind, null, text, generated, List.of(), List.of(), note, null, task, null, List.of());
    }

    public AssistantReply withTask(TaskState next, String followUp) {
        return new AssistantReply(kind, title, text, generated, steps, rows,
                followUp == null ? note : note == null ? followUp : note + " " + followUp, link, next, action, choices);
    }
}
