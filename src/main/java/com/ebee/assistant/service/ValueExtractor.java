package com.ebee.assistant.service;

import com.ebee.assistant.service.live.Identifiers;
import com.ebee.assistant.service.task.ChatTask;
import com.ebee.common.enums.District;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Picks up values already given in the opening message, so they are not asked for again. The model proposes;
 * a value is kept only if it appears word for word in what the user typed, because a small model invents.
 */
@Component
public class ValueExtractor {

    private static final Pattern JSON = Pattern.compile("(?s)\\{.*}");

    private final AnswerWriter answerWriter;
    private final ObjectMapper objectMapper;

    public ValueExtractor(AnswerWriter answerWriter, ObjectMapper objectMapper) {
        this.answerWriter = answerWriter;
        this.objectMapper = objectMapper;
    }

    public Map<String, String> extract(String message, List<ChatTask.Slot> slots) {
        Map<String, String> found = new LinkedHashMap<>();
        String shape = slots.stream().map(s -> "\"" + s.key() + "\": " + (s.numeric() ? "number" : "string") + " or null")
                .collect(Collectors.joining(", ", "{", "}"));
        answerWriter.complete("Copy details out of the message. Reply with only JSON like " + shape
                        + ". Use null for anything not written in the message. Never guess.", message)
                .map(JSON::matcher)
                .filter(Matcher::find)
                .ifPresent(json -> accept(json.group(), message, slots, found));
        // Numbers written with a unit or after "at", and phone numbers, are read exactly, whatever the model said.
        if (slots.stream().anyMatch(s -> s.key().equals("quantity"))) {
            Identifiers.quantity(message).ifPresent(q -> found.put("quantity", q.toPlainString()));
        }
        if (slots.stream().anyMatch(s -> s.key().equals("price"))) {
            Identifiers.unitPrice(message).ifPresent(p -> found.put("price", p.toPlainString()));
        }
        if (slots.stream().anyMatch(s -> s.key().equals("phone"))) {
            Identifiers.phone(message).ifPresent(p -> found.put("phone", p));
        }
        if (slots.stream().anyMatch(s -> s.key().equals("district"))) {
            // A short, fixed list: found by name rather than left to the model.
            Arrays.stream(District.values())
                    .map(District::getDisplayName)
                    .filter(name -> written(name, message))
                    .findFirst()
                    .ifPresent(name -> found.put("district", name));
        }
        return found;
    }

    private void accept(String json, String message, List<ChatTask.Slot> slots, Map<String, String> found) {
        try {
            JsonNode node = objectMapper.readTree(json);
            for (ChatTask.Slot slot : slots) {
                JsonNode value = node.get(slot.key());
                if (value != null && !value.isNull() && written(value.asText(), message)) {
                    found.put(slot.key(), value.asText().strip());
                }
            }
        } catch (java.io.IOException e) {
            // Not JSON: ask for everything instead.
        }
    }

    private static final Pattern UNIT_WORD = Pattern.compile(
            "(?i)^\\s*(kgs?|g|l|litres?|units?|pcs|pieces?|bags?|box(es)?|packs?|bottles?)\\s*$");

    static boolean written(String value, String message) {
        if (UNIT_WORD.matcher(value).matches()) {
            return false;
        }
        String wanted = value.strip().toLowerCase(Locale.ROOT);
        return !wanted.isEmpty() && Pattern.compile("(?<![a-z0-9.])" + Pattern.quote(wanted) + "(?![a-z0-9]|\\.\\d)")
                .matcher(message.toLowerCase(Locale.ROOT).replaceAll("(?<=\\d),(?=\\d{3})", "")).find();
    }
}
