package com.ebee.order.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.expense.entity.Expense;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.Payment;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.repository.PaymentRepository;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import com.ebee.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Takes a bill discount back, in whole or in part. The order's paid amount, the customer's account and
 * the Discount expense all go down together; no cash or bank account is touched. The caller holds the
 * order lock, works out the balance and status, and syncs the customer.
 */
@Component
@RequiredArgsConstructor
public class BillDiscounts {

    private final ExpenseRepository expenseRepository;
    private final PaymentRepository paymentRepository;
    private final LedgerService ledgerService;
    private final UserRepository userRepository;

    /** The part of the order's discount that belongs to {@code removed} of its {@code total}. */
    public static BigDecimal shareOf(Order order, BigDecimal removed, BigDecimal total) {
        BigDecimal discount = order.getBillDiscount();
        if (discount.signum() == 0 || removed.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return removed.compareTo(total) >= 0 ? discount
                : discount.multiply(removed).divide(total, 2, RoundingMode.HALF_UP).min(discount);
    }

    /** What is left of one discount after the parts already taken back. */
    public BigDecimal left(Expense discount) {
        return discount.getAmount().add(expenseRepository.sumCorrections(discount.getId()));
    }

    /** Takes {@code amount} back, shared over the order's discounts by what is left of each. */
    public void takeBack(Order order, BigDecimal amount, String note, UUID actor) {
        List<Expense> active = expenseRepository.findDiscountsByOrderId(order.getId()).stream()
                .filter(e -> left(e).signum() > 0).toList();
        BigDecimal pool = active.stream().map(this::left).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal rest = amount.min(pool);
        BigDecimal toShare = rest;
        for (int i = 0; i < active.size() && rest.signum() > 0; i++) {
            BigDecimal left = left(active.get(i));
            BigDecimal part = i == active.size() - 1 ? rest
                    : toShare.multiply(left).divide(pool, 2, RoundingMode.HALF_UP).min(rest);
            if (part.signum() > 0) {
                bookCorrection(active.get(i), order, part, "Discount taken back on " + order.getOrderNumber() + ": " + note, actor);
            }
            rest = rest.subtract(part);
        }
        lower(order, amount, "Discount taken back: " + note + " - Order " + order.getOrderNumber(), actor);
    }

    /** Takes back everything left of one discount and returns how much that was. */
    public BigDecimal undo(Order order, Expense discount, String reason, UUID actor) {
        BigDecimal amount = left(discount).min(order.getBillDiscount());
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("This discount has already been taken back");
        }
        bookCorrection(discount, order, amount, "Discount undone on " + order.getOrderNumber() + ": " + reason, actor);
        lower(order, amount, "Discount undone on Order " + order.getOrderNumber() + ": " + reason, actor);
        return amount;
    }

    private void lower(Order order, BigDecimal amount, String description, UUID actor) {
        paymentRepository.save(Payment.builder()
                .orderId(order.getId())
                .amount(amount.negate())
                .paymentMethod(PaymentMethod.DISCOUNT)
                .recordedBy(actor)
                .recordedByName(user(actor).getEmail())
                .build());
        ledgerService.recordCustomerDiscountTakenBack(order.getCustomer().getId(), order.getId(), amount, description, actor);
        order.setBillDiscount(order.getBillDiscount().subtract(amount));
        order.setPaidAmount(order.getPaidAmount().subtract(amount));
    }

    private void bookCorrection(Expense discount, Order order, BigDecimal amount, String description, UUID actor) {
        User by = user(actor);
        expenseRepository.save(Expense.builder()
                .category(ExpenseCategory.DISCOUNT)
                .amount(amount.negate())
                .description(description)
                .dateIncurred(LocalDate.now())
                .createdBy(by)
                .order(order)
                .correctsId(discount.getId())
                .status(ExpenseStatus.APPROVED)
                .approvedBy(by)
                .approvedAt(LocalDateTime.now())
                .build());
    }

    private User user(UUID id) {
        return userRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
    }
}
