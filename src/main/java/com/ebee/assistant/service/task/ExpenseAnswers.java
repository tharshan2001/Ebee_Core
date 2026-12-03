package com.ebee.assistant.service.task;

import com.ebee.expense.enums.ExpenseCategory;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Reading expense categories, dates and amounts as people say them. */
final class ExpenseAnswers {

    /** Everyday words for each category. */
    private static final Map<String, ExpenseCategory> WORDS = new LinkedHashMap<>();

    static {
        for (ExpenseCategory category : offered()) {
            WORDS.put(label(category).toLowerCase(Locale.ROOT), category);
        }
        WORDS.put("fuel", ExpenseCategory.PETROL);
        WORDS.put("diesel", ExpenseCategory.PETROL);
        WORDS.put("repair", ExpenseCategory.MAINTENANCE);
        WORDS.put("stationery", ExpenseCategory.OFFICE_SUPPLIES);
        WORDS.put("electricity", ExpenseCategory.UTILITIES);
        WORDS.put("water bill", ExpenseCategory.UTILITIES);
        WORDS.put("internet", ExpenseCategory.UTILITIES);
        WORDS.put("bus", ExpenseCategory.TRAVEL);
        WORDS.put("train", ExpenseCategory.TRAVEL);
    }

    private static final Pattern AMOUNT = Pattern.compile(
            "(?:\\blkr|\\brs\\.?|\\bof|\\bfor)\\s*(\\d+(?:\\.\\d{1,2})?)(?![\\d-])|(\\d+(?:\\.\\d{1,2})?)\\s*(?:rupees|/=|lkr)",
            Pattern.CASE_INSENSITIVE);
    private static final List<DateTimeFormatter> DATES = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/uuuu"));

    private ExpenseAnswers() {
    }

    /** Every category but mileage, whose distance is not asked for here. */
    private static List<ExpenseCategory> offered() {
        return Arrays.stream(ExpenseCategory.values()).filter(c -> c != ExpenseCategory.MILEAGE).toList();
    }

    static String label(ExpenseCategory category) {
        String words = category.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    static String categories() {
        return offered().stream().map(ExpenseAnswers::label).collect(Collectors.joining(", "));
    }

    static ExpenseCategory category(String answer) {
        String text = answer.strip().toLowerCase(Locale.ROOT).replace('_', ' ').replaceAll("[.!]+$", "");
        if (text.contains("mileage")) {
            throw new IllegalArgumentException("I can't save mileage claims yet. Choose another kind, or say \"cancel\".");
        }
        ExpenseCategory exact = WORDS.get(text);
        if (exact != null) {
            return exact;
        }
        return mentioned(text).orElseThrow(() ->
                new IllegalArgumentException("I don't know that kind of expense. Choose one of: " + categories() + "."));
    }

    private static java.util.Optional<ExpenseCategory> mentioned(String text) {
        return WORDS.entrySet().stream()
                .filter(word -> !word.getKey().equals("other"))
                .filter(word -> Pattern.compile("\\b" + Pattern.quote(word.getKey()) + "s?\\b").matcher(text).find())
                .map(Map.Entry::getValue)
                .findFirst();
    }

    static LocalDate date(String answer) {
        String text = answer.strip().toLowerCase(Locale.ROOT).replaceAll("[.!]+$", "");
        LocalDate today = LocalDate.now();
        LocalDate date = null;
        if (text.equals("today")) {
            date = today;
        } else if (text.equals("yesterday")) {
            date = today.minusDays(1);
        }
        for (DateTimeFormatter format : DATES) {
            if (date == null) {
                try {
                    date = LocalDate.parse(text, format);
                } catch (DateTimeParseException e) {
                    // Try the next way of writing it.
                }
            }
        }
        if (date == null) {
            throw new IllegalArgumentException("Say \"today\", \"yesterday\" or a date like 2026-12-01.");
        }
        if (date.isAfter(today)) {
            throw new IllegalArgumentException("An expense can't be dated in the future.");
        }
        return date;
    }

    /** What the opening sentence plainly says: a kind, an amount, a day. */
    static Map<String, String> spot(String message) {
        String text = message.toLowerCase(Locale.ROOT).replaceAll("(?<=\\d),(?=\\d{3})", "");
        Map<String, String> found = new HashMap<>();
        mentioned(text).ifPresent(category -> found.put("category", category.name()));
        Matcher amount = AMOUNT.matcher(text);
        if (amount.find()) {
            found.put("amount", amount.group(1) != null ? amount.group(1) : amount.group(2));
        }
        if (text.matches("(?s).*\\byesterday\\b.*")) {
            found.put("date", "yesterday");
        } else if (text.matches("(?s).*\\btoday\\b.*")) {
            found.put("date", "today");
        }
        return found;
    }
}
