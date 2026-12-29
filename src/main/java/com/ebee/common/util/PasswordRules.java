package com.ebee.common.util;

/** What every password must have, wherever it is set. */
public final class PasswordRules {

    /** Empty passes too: then one is made up for a new account, and an existing one keeps its own. */
    public static final String OPTIONAL =
            "^$|^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[!@#$%^&*()_+\\-=\\[\\]{};':\"\\\\|,.<>\\/?]).{8,}$";

    public static final String MESSAGE =
            "Password must be at least 8 characters, with uppercase, lowercase, digit, and special character";

    private PasswordRules() {
    }
}
