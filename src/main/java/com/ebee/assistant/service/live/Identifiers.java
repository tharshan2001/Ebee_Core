package com.ebee.assistant.service.live;

import java.math.BigDecimal;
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

    private static final Pattern QUANTITY = Pattern.compile(
            "(?<![\\d.-])(\\d+(?:\\.\\d+)?)\\s*(?:kgs?|g|l|litres?|liters?|units?|pcs|pieces?|bags?|boxes|box|packs?|bottles?)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern UNIT_PRICE = Pattern.compile(
            "(?:\\bat|@|\\bprice(?: of)?)\\s*(?:lkr|rs\\.?)?\\s*(\\d+(?:\\.\\d+)?)",
            Pattern.CASE_INSENSITIVE);

    private Identifiers() {
    }

    public static Optional<String> orderNumber(String text) {
        return first(ORDER_NUMBER, text).map(number -> number.toUpperCase(Locale.ROOT));
    }

    public static Optional<String> phone(String text) {
        return first(PHONE, text == null ? null : text.replaceAll("(?<=\\d) (?=\\d)", ""));
    }

    /** A number written with a unit, such as "500 kg" or "20 bags". */
    public static Optional<BigDecimal> quantity(String text) {
        return number(QUANTITY, text);
    }

    /** A number written as a price: "at 850", "@ 850", "for Rs 850 each". */
    public static Optional<BigDecimal> unitPrice(String text) {
        return number(UNIT_PRICE, text);
    }

    private static Optional<BigDecimal> number(Pattern pattern, String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = pattern.matcher(text.replaceAll("(?<=\\d),(?=\\d{3})", ""));
        return matcher.find() ? Optional.of(new BigDecimal(matcher.group(1))) : Optional.empty();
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
