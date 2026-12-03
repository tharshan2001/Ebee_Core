package com.ebee.assistant.service.task;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reading and showing the values tasks collect. */
final class Answers {

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final int MAX_CHOICES = 8;

    private Answers() {
    }

    static BigDecimal number(String answer, String label) {
        Matcher matcher = NUMBER.matcher(answer.replaceAll("(?<=\\d),(?=\\d{3})", ""));
        if (!matcher.find()) {
            throw new IllegalArgumentException("I need a number for the " + label + ".");
        }
        BigDecimal value = new BigDecimal(matcher.group());
        if (matcher.find()) {
            throw new IllegalArgumentException("I saw more than one number. Just the " + label + ", please.");
        }
        if (value.precision() - value.scale() > 8 || value.scale() > 3) {
            throw new IllegalArgumentException("That " + label + " is too large or has too many decimals.");
        }
        return value;
    }

    static BigDecimal positive(String stored, String label) {
        BigDecimal value = number(stored, label);
        if (value.signum() <= 0) {
            throw new IllegalArgumentException("The " + label + " must be more than 0.");
        }
        return value;
    }

    static String money(BigDecimal amount) {
        return "LKR " + new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US)).format(amount);
    }

    /**
     * Picks one item by what was typed: an exact name, or the only match. Otherwise asks the user to be
     * more exact, naming what was found.
     */
    static <T> T pick(String typed, List<T> found, Function<T, String> name, String what) {
        Optional<T> exact = found.stream().filter(item -> name.apply(item).equalsIgnoreCase(typed.strip())).findFirst();
        if (exact.isPresent()) {
            return exact.get();
        }
        if (found.size() == 1) {
            return found.get(0);
        }
        if (found.isEmpty()) {
            throw new IllegalArgumentException("I couldn't find a " + what + " matching \"" + typed.strip() + "\".");
        }
        String choices = String.join(", ", found.stream().limit(MAX_CHOICES).map(name).toList());
        throw new IllegalArgumentException("I found several: " + choices + ". Type the full name or item code of one.");
    }
}
