package com.ebee.assistant.service.task;

import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.common.security.SecurityService;
import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.service.ExpenseService;
import com.ebee.finance.service.MoneyAccountService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Records an expense through the same service as the Expenses page, so the same rules apply: an admin's
 * expense is saved as approved and paid from the default expense account, a super admin's waits for approval.
 * Receipts and trips are added there. Mileage is not offered: it needs a distance, asked only for that kind.
 */
@Service
public class AddExpenseTask implements ChatTask {

    private final ExpenseService expenseService;
    private final SecurityService securityService;
    private final MoneyAccountService moneyAccountService;

    public AddExpenseTask(ExpenseService expenseService, SecurityService securityService,
                          MoneyAccountService moneyAccountService) {
        this.expenseService = expenseService;
        this.securityService = securityService;
        this.moneyAccountService = moneyAccountService;
    }

    @Override
    public String type() {
        return "action-add-expense";
    }

    @Override
    public List<Slot> slots() {
        return List.of(
                new Slot("category", "category", "What kind of expense is it? " + ExpenseAnswers.categories() + ".",
                        List.of("category", "type"), false, false),
                new Slot("amount", "amount", "How much was it, in rupees?", List.of("amount", "cost", "price"), true, false),
                new Slot("description", "description", "What was it for?", List.of("description", "reason"), false, false),
                new Slot("date", "date", "When was it? Say \"today\", \"yesterday\" or a date like 2026-12-01.",
                        List.of("date"), false, false));
    }

    @Override
    public Map<String, String> spot(String message) {
        return ExpenseAnswers.spot(message);
    }

    @Override
    public Map<String, String> read(String key, String answer, Map<String, String> values) {
        return switch (key) {
            case "category" -> Map.of(key, ExpenseAnswers.category(answer).name());
            case "amount" -> {
                BigDecimal amount = Answers.positive(answer, "amount");
                if (amount.scale() > 2) {
                    throw new IllegalArgumentException("An amount can have at most 2 decimals.");
                }
                yield Map.of(key, amount.toPlainString());
            }
            case "date" -> Map.of(key, ExpenseAnswers.date(answer).toString());
            default -> {
                String text = answer.strip();
                if (text.length() < 2 || text.length() > 500) {
                    throw new IllegalArgumentException("Describe it in 2 to 500 characters.");
                }
                yield Map.of(key, text);
            }
        };
    }

    @Override
    public Summary check(Map<String, String> values) {
        ExpenseRequest request = request(values);
        List<ActionPreview.Line> lines = new ArrayList<>();
        lines.add(new ActionPreview.Line("Category", ExpenseAnswers.label(request.getCategory())));
        lines.add(new ActionPreview.Line("Amount", Answers.money(request.getAmount())));
        lines.add(new ActionPreview.Line("Description", request.getDescription()));
        lines.add(new ActionPreview.Line("Date", request.getDateIncurred().toString()));
        String note = securityService.isSuperAdmin()
                ? "It will wait for approval on the Expenses page."
                : "As on the Expenses page, it is saved as approved. " + moneyAccountService.defaultAccountName("EXPENSE")
                        .map(account -> "It is paid from " + account + ", the default expense account.")
                        .orElse("No default expense account is set, so no bank or cash account is reduced.");
        return new Summary("New expense", lines, note, "Save expense");
    }

    private ExpenseRequest request(Map<String, String> values) {
        ExpenseRequest request = new ExpenseRequest();
        request.setCategory(ExpenseAnswers.category(values.getOrDefault("category", "")));
        request.setAmount(new BigDecimal(read("amount", values.getOrDefault("amount", ""), values).get("amount")));
        request.setDescription(read("description", values.getOrDefault("description", ""), values).get("description"));
        request.setDateIncurred(ExpenseAnswers.date(values.getOrDefault("date", "")));
        return request;
    }

    @Override
    public AssistantReply.Link execute(Map<String, String> values, UUID userId) {
        expenseService.createExpense(request(values), null);
        return new AssistantReply.Link("Expense saved", "/expenses");
    }
}
