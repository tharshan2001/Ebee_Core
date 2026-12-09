package com.ebee.expense.enums;

public enum ExpenseStatus {
    PENDING,
    APPROVED,
    REJECTED,
    /** Approved, then taken back: the money was returned to the account it left. */
    CANCELLED
}
