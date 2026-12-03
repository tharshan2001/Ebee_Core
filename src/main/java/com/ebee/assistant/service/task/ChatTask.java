package com.ebee.assistant.service.task;

import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.dto.AssistantReply;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Something Mr. Buzz can do after collecting a few values in conversation. The code asks, checks and acts;
 * a model is never trusted to do any of those.
 */
public interface ChatTask {

    /** The id of its entry in {@code assistant/actions.json}. */
    String type();

    List<Slot> slots();

    /** Values read exactly from the opening message; these win over anything the model suggested. */
    default Map<String, String> spot(String message) {
        return Map.of();
    }

    /**
     * Reads an answer for one slot.
     *
     * @return the values to store
     * @throws IllegalArgumentException with what to tell the user when the answer will not do
     */
    Map<String, String> read(String key, String answer, Map<String, String> values);

    /** Checks every value and describes what would be done. Throws {@link IllegalArgumentException} if it cannot. */
    Summary check(Map<String, String> values);

    /** Does it. Only ever called after the person approved this exact summary. */
    AssistantReply.Link execute(Map<String, String> values, UUID userId);

    /**
     * @param key      what the value is stored under
     * @param label    shown in questions and used to spot corrections
     * @param aliases  other words people use for it
     * @param numeric  whether the answer is a number
     * @param optional may be skipped
     */
    record Slot(String key, String label, String question, List<String> aliases, boolean numeric, boolean optional) {
    }

    record Summary(String title, List<ActionPreview.Line> lines, String note, String approveLabel) {
    }
}
