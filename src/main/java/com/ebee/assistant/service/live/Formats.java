package com.ebee.assistant.service.live;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

final class Formats {

    static final int MAX_ROWS = 8;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US);

    private Formats() {
    }

    static String money(BigDecimal amount) {
        return "LKR " + new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US))
                .format(amount == null ? BigDecimal.ZERO : amount);
    }

    static String quantity(BigDecimal value) {
        return value == null ? "0" : value.stripTrailingZeros().toPlainString();
    }

    static String day(LocalDate date) {
        return date == null ? "" : DAY.format(date);
    }

    static String count(int number, String one, String many) {
        return number + " " + (number == 1 ? one : many);
    }

    /** Says how much of a long list is shown. */
    static String showing(List<?> all) {
        return all.size() > MAX_ROWS ? " Showing the first " + MAX_ROWS + "." : "";
    }
}
