package com.ebee.expense.event;

import java.util.UUID;

public record ExpenseChangedEvent(UUID expenseId, String status) {
}
