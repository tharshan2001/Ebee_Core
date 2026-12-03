package com.ebee.assistant.service.live;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads exact values out of a question. A model is not trusted to copy a number correctly. */
public final class Identifiers {

    /** District, A (agent) or D (direct), date, sequence: see {@code OrderNumberService}. */
    private static final Pattern ORDER_NUMBER =
            Pattern.compile("\\b[A-Z][A-Z_]*-[AD]-\\d{8}-\\d{3,}\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE = Pattern.compile("(?<![\\d-])(?:\\+94|0)\\d{9}(?![\\d-])");

    private Identifiers() {
    }

    public static Optional<String> orderNumber(String text) {
        return first(ORDER_NUMBER, text).map(number -> number.toUpperCase(Locale.ROOT));
    }

    public static Optional<String> phone(String text) {
        return first(PHONE, text == null ? null : text.replaceAll("(?<=\\d) (?=\\d)", ""));
    }

    /** The reporting period named in the question, as {@code PeriodUtils} spells it; this month if none is. */
    public static String period(String text) {
        String question = text == null ? "" : text.toLowerCase(Locale.ROOT);
        for (String period : new String[] {"yesterday", "today", "last week", "this week", "last month",
                "this month", "last year", "this year"}) {
            if (question.contains(period)) {
                return period.replace(' ', '_');
            }
        }
        return "this_month";
    }

    private static Optional<String> first(Pattern pattern, String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }
}
