package com.ebee.assistant.service.live;

import com.ebee.expense.dto.ExpenseSummary;
import com.ebee.expense.service.ExpenseService;
import org.springframework.stereotype.Component;

@Component
public class ExpensesWaitingAnswer implements LiveAnswer {

    private final ExpenseService expenseService;

    public ExpensesWaitingAnswer(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    @Override
    public String id() {
        return "data-expenses-waiting";
    }

    @Override
    public Result answer(String question) {
        ExpenseSummary summary = expenseService.getSummary();
        String waiting = summary.pendingCount() == 0
                ? "No expense is waiting for approval."
                : summary.pendingCount() + (summary.pendingCount() == 1 ? " expense is" : " expenses are")
                        + " waiting for approval, " + Formats.money(summary.pendingAmount()) + " in total.";
        return Result.of(waiting + " Approved this month: " + Formats.money(summary.approvedThisMonth()) + ".");
    }
}
