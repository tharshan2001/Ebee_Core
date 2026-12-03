package com.ebee.assistant.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;
import java.util.UUID;

/**
 * A task being filled in over several messages. It travels with the browser, so nothing in it is trusted:
 * every value is checked again before a preview and again before anything is done.
 *
 * @param asking   key of the value just asked for; null when a preview is showing
 * @param actionId the preview now waiting, replaced if a value is changed
 * @param paused   cancelled: nothing is waiting, but the values are kept in case the person says to continue
 */
public record TaskState(
        @NotBlank @Size(max = 40) String type,
        @Size(max = 20) Map<String, @Size(max = 600) String> values,
        @Size(max = 40) String asking,
        UUID actionId,
        boolean paused) {

    public TaskState(String type, Map<String, String> values, String asking, UUID actionId) {
        this(type, values, asking, actionId, false);
    }
}
