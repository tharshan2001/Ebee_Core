package com.ebee.common.util;

import java.util.Locale;

public final class EmailUtils {

    private EmailUtils() {
    }

    /** Capitals don't make another address, so accounts keep theirs in small letters. */
    public static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
