package com.ebee.assistant.service;

import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.TaskState;
import com.ebee.assistant.service.task.ChatTask;
import com.ebee.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Collects a task's values over several messages, takes corrections, and ends in a preview to approve. */
@Service
public class TaskConversation {

    private static final Pattern CANCEL =
            Pattern.compile("^\\s*(cancel|stop|never ?mind|forget it|quit|exit|no thanks)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SKIP =
            Pattern.compile("^\\s*(skip|none|no|don'?t know|not sure)\\s*\\.?\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHANGE =
            Pattern.compile("\\b(change|make|set|actually|instead|correct|wrong|update)\\b", Pattern.CASE_INSENSITIVE);

    /** "Continue from there", with whatever was said after it. */
    private static final Pattern RESUME = Pattern.compile(
            "^\\s*(?:(?:ok(?:ay)?|yes|now|please|let'?s)\\b[\\s,]*)*(?:continue|resume|carry on|keep going|go on)\\b"
                    + "(?:\\s+(?:from there|from where we (?:left off|stopped)|where we (?:left off|stopped)|"
                    + "(?:with )?(?:it|that|the task)|please)\\b)*[\\s,.:;-]*(?:and\\b\\s*)?(.*)$",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private final Map<String, ChatTask> tasks;
    private final ValueExtractor extractor;
    private final ActionService actions;

    public TaskConversation(List<ChatTask> tasks, ValueExtractor extractor, ActionService actions,
                            AssistantCatalog catalog) {
        this.tasks = tasks.stream().collect(Collectors.toMap(ChatTask::type, Function.identity()));
        this.extractor = extractor;
        this.actions = actions;
        catalog.all().stream()
                .filter(e -> e.type() == com.ebee.assistant.model.CatalogEntry.Type.ACTION && !this.tasks.containsKey(e.id()))
                .findAny()
                .ifPresent(e -> {
                    throw new IllegalStateException("No task implements " + e.id());
                });
    }

    /** Begins a task, keeping whatever the opening message already said. */
    public AssistantReply start(String type, String message) {
        ChatTask task = task(type);
        Map<String, String> values = new HashMap<>();
        Map<String, String> said = new LinkedHashMap<>(extractor.extract(message, task.slots()));
        said.putAll(task.spot(message));
        said.forEach((key, value) -> {
            try {
                values.putAll(task.read(key, value, values));
            } catch (IllegalArgumentException | ResourceNotFoundException e) {
                // A guess from the opening message that doesn't fit: ask for it properly instead.
            }
        });
        return next(task, values, null, "Sure.");
    }

    public static boolean cancels(String message) {
        return CANCEL.matcher(message).find();
    }

    /** Drops the preview but hands the values back, so a change of mind can be changed again. */
    public AssistantReply cancel(TaskState state) {
        actions.discard(state.actionId());
        return reply("Okay, cancelled. Nothing was changed. Say \"continue\" if you want to pick it up again.",
                new TaskState(state.type(), state.values(), state.asking(), null, true));
    }

    /** What followed "continue", empty if nothing did; no value when the message does not ask to continue. */
    public static Optional<String> resumes(String message) {
        Matcher said = RESUME.matcher(message);
        return said.matches() ? Optional.of(said.group(1).strip()) : Optional.empty();
    }

    /** Picks a cancelled task up where it stopped, taking any value that was named along with the request. */
    public AssistantReply resume(TaskState state, String rest) {
        ChatTask task = task(state.type());
        Map<String, String> values = new HashMap<>(state.values() == null ? Map.of() : state.values());
        try {
            Map<ChatTask.Slot, String> said = corrections(task.slots(), rest, state.asking());
            said.forEach((slot, value) -> values.putAll(task.read(slot.key(), value, values)));
            if (said.isEmpty() && state.asking() != null) {
                ChatTask.Slot asked = slot(task, state.asking());
                // Only a value given by name: other words after "continue" are not an answer.
                Optional<String> named = named(asked, rest);
                named.ifPresent(value -> values.putAll(task.read(asked.key(), value, values)));
            }
        } catch (IllegalArgumentException | ResourceNotFoundException e) {
            return reply(e.getMessage(), new TaskState(state.type(), values, state.asking(), null));
        }
        return next(task, values, null, "Picking up where we stopped.");
    }

    /** The value in "city is Mannar", when the city is what was asked for. */
    private static Optional<String> named(ChatTask.Slot slot, String message) {
        return slot.aliases().stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(alias -> Pattern.compile("^\\s*(?:(?:the|their)\\s+)?" + Pattern.quote(alias)
                        + "\\s*(?:is\\b|=|:)\\s*(.+?)[.!]*\\s*$", Pattern.CASE_INSENSITIVE).matcher(message))
                .filter(Matcher::matches)
                .map(said -> said.group(1))
                .findFirst();
    }

    /** Applies a message to the task in progress: a correction, or the answer to what was asked. */
    public AssistantReply carryOn(TaskState state, String message) {
        ChatTask task = task(state.type());
        Map<String, String> values = new HashMap<>(state.values() == null ? Map.of() : state.values());
        Map<ChatTask.Slot, String> changes = corrections(task.slots(), message, state.asking());
        try {
            if (!changes.isEmpty()) {
                changes.forEach((slot, value) -> values.putAll(task.read(slot.key(), value, values)));
            } else if (state.asking() != null) {
                ChatTask.Slot slot = slot(task, state.asking());
                if (slot.optional() && SKIP.matcher(message).matches()) {
                    values.put(slot.key(), "");
                } else {
                    values.putAll(task.read(slot.key(), named(slot, message).orElse(message), values));
                }
            } else {
                return reply("To change something, say for example \"change the price to 500\". Or use the buttons, "
                        + "or say \"cancel\".", state);
            }
        } catch (IllegalArgumentException | ResourceNotFoundException e) {
            return reply(e.getMessage(), state);
        }
        return next(task, values, state.actionId(), changes.isEmpty() ? null : "Updated.");
    }

    /** Values the message names explicitly, such as "actually make the price 480" or "category is spices". */
    private Map<ChatTask.Slot, String> corrections(List<ChatTask.Slot> slots, String message, String asking) {
        Map<ChatTask.Slot, String> changes = new LinkedHashMap<>();
        Map<String, Integer> saidAt = new HashMap<>();
        Map<String, ChatTask.Slot> owner = new HashMap<>();
        for (ChatTask.Slot slot : slots) {
            if (slot.key().equals(asking)) {
                continue;
            }
            // Longest first, so "cost price" is read as one name and not as "cost" followed by "price".
            for (String alias : slot.aliases().stream().sorted(Comparator.comparingInt(String::length).reversed()).toList()) {
                Matcher said = Pattern.compile("\\b" + Pattern.quote(alias) + "\\b\\s*(?:to|is|=|:|should be|of)?\\s*(.+)$",
                        Pattern.CASE_INSENSITIVE).matcher(message.strip());
                boolean explicit = CHANGE.matcher(message).find() || message.matches("(?i).*\\b" + Pattern.quote(alias)
                        + "\\b\\s*(to|is|=|:|should be)\\s.*");
                if (!explicit || !said.find()) {
                    continue;
                }
                String value = said.group(1).replaceAll("[.!]+$", "");
                // The same words can name two slots ("contact name", "cost price"): the fuller name wins.
                Integer earlier = saidAt.get(value);
                if (earlier == null || said.start() < earlier) {
                    if (earlier != null) {
                        changes.remove(owner.get(value));
                    }
                    saidAt.put(value, said.start());
                    owner.put(value, slot);
                    changes.put(slot, value);
                }
                break;
            }
        }
        return changes;
    }

    private AssistantReply next(ChatTask task, Map<String, String> values, java.util.UUID replaced, String lead) {
        Optional<ChatTask.Slot> missing = task.slots().stream().filter(s -> !values.containsKey(s.key())).findFirst();
        String opening = lead == null ? "" : lead + " ";
        actions.discard(replaced);
        if (missing.isPresent()) {
            return reply(opening + missing.get().question(), new TaskState(task.type(), values, missing.get().key(), null));
        }
        try {
            ActionPreview preview = actions.prepare(task, values);
            return new AssistantReply(AssistantReply.Kind.TASK, null,
                    opening + "Here is what I'll do. Check it, then approve.", false, List.of(), List.of(), null, null,
                    new TaskState(task.type(), values, null, preview.id()), preview, List.of(), null, null);
        } catch (IllegalArgumentException | ResourceNotFoundException e) {
            return reply(e.getMessage() + " Tell me what to change, or say \"cancel\".",
                    new TaskState(task.type(), values, null, null));
        }
    }

    /** The question still open, to repeat after answering something else. */
    public String reminder(TaskState state) {
        ChatTask task = task(state.type());
        return state.asking() == null
                ? "Your preview above is still waiting."
                : "Back to your task: " + slot(task, state.asking()).question();
    }

    private static AssistantReply reply(String text, TaskState state) {
        return AssistantReply.say(AssistantReply.Kind.TASK, text, false, null, state);
    }

    private ChatTask task(String type) {
        ChatTask task = tasks.get(type);
        if (task == null) {
            throw new IllegalArgumentException("I can't do that task.");
        }
        return task;
    }

    private static ChatTask.Slot slot(ChatTask task, String key) {
        return task.slots().stream().filter(s -> s.key().equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("I lost track of that task. Say \"cancel\" and start again."));
    }
}
