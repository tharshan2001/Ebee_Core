package com.ebee.order.service;

import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.accounting.service.LedgerService;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.expense.entity.Expense;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.order.dto.GiveDiscountRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.Payment;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.mapper.OrderMapper;
import com.ebee.order.repository.OrderRepository;
import com.ebee.order.repository.PaymentRepository;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A flat discount on a bill. The bill's balance drops like a payment, but no money moves, so no
 * account is touched. The same amount is booked as an approved DISCOUNT expense so profit shows it.
 * Only the office gives one; the caller must be an admin.
 */
@Service
@RequiredArgsConstructor
public class OrderDiscountService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final ExpenseRepository expenseRepository;
    private final CustomerRepository customerRepository;
    private final UserRepository userRepository;
    private final LedgerService ledgerService;
    private final AccountingPeriodService accountingPeriodService;
    private final AuditLogService auditLogService;
    private final SecurityService securityService;
    private final OrderMapper orderMapper;
    private final OrderPaymentService orderPaymentService;
    private final BillDiscounts billDiscounts;
    private final com.ebee.expense.service.ExpenseService expenseService;

    @Transactional
    public OrderResponse giveDiscount(UUID orderId, GiveDiscountRequest request) {
        // Locked, like a payment: two discounts must not both pass the balance check.
        Order order = orderRepository.findByIdForUpdateWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));

        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.RETURNED) {
            throw new IllegalArgumentException(
                    "Cannot give a discount on a " + order.getStatus().name().toLowerCase() + " order");
        }
        if (order.getPaymentStatus() == PaymentStatus.PAID || order.getOutstandingBalance().signum() <= 0) {
            throw new IllegalArgumentException("This bill has nothing left to pay");
        }
        BigDecimal amount = request.amount().setScale(2, java.math.RoundingMode.HALF_UP);
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Discount amount must be positive");
        }
        if (amount.compareTo(order.getOutstandingBalance()) > 0) {
            throw new IllegalArgumentException(
                    "A discount cannot be more than the balance of " + order.getOutstandingBalance());
        }
        // It is a booking in today's books, so not into a closed month.
        accountingPeriodService.requireOpenCurrentPeriod("a discount");

        UUID userId = securityService.getCurrentUserId();
        User admin = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));
        String reason = request.reason().trim();

        BigDecimal newPaid = order.getPaidAmount().add(amount);
        if (newPaid.compareTo(order.getTotalAmount()) >= 0) {
            order.setPaymentStatus(PaymentStatus.PAID);
            order.setPaidAmount(order.getTotalAmount());
            order.setOutstandingBalance(BigDecimal.ZERO);
        } else {
            order.setPaymentStatus(PaymentStatus.PARTIALLY_PAID);
            order.setPaidAmount(newPaid);
            order.setOutstandingBalance(order.getTotalAmount().subtract(newPaid));
        }
        order.setBillDiscount(order.getBillDiscount().add(amount));
        order.setPaidAt(LocalDateTime.now());
        order = orderRepository.save(order);

        Payment payment = Payment.builder()
                .orderId(order.getId())
                .amount(amount)
                .paymentMethod(PaymentMethod.DISCOUNT)
                .recordedBy(userId)
                .recordedByName(admin.getEmail())
                .build();
        paymentRepository.saveAndFlush(payment);  // the ledger row references it; batched inserts would reorder

        ledgerService.recordCustomerPayment(order.getCustomer().getId(), payment.getId(), amount,
                "Discount on Order " + order.getOrderNumber() + ": " + reason, userId);
        orderPaymentService.syncCustomerOutstanding(order.getCustomer());
        customerRepository.save(order.getCustomer());

        Expense expense = expenseRepository.save(Expense.builder()
                .category(ExpenseCategory.DISCOUNT)
                .amount(amount)
                .description("Discount on " + order.getOrderNumber() + ": " + reason)
                .dateIncurred(LocalDate.now())
                .createdBy(admin)
                .order(order)
                .status(ExpenseStatus.APPROVED)
                .approvedBy(admin)
                .approvedAt(LocalDateTime.now())
                .build());

        auditLogService.record(AuditAction.UPDATE, "Order", order.getId(),
                "Discount of LKR " + amount + " given on order " + order.getOrderNumber() + ": " + reason
                        + " (expense " + expense.getId() + ")");
        return orderMapper.toResponse(order);
    }

    /** The discounts on an order that still count, with what is left of each. */
    @Transactional(readOnly = true)
    public java.util.List<com.ebee.expense.dto.ExpenseResponse> activeDiscounts(UUID orderId) {
        return expenseService.withDiscountLeft(expenseRepository.findDiscountsByOrderId(orderId)).stream()
                .filter(d -> d.getDiscountLeft().signum() > 0).toList();
    }

    /** Takes a discount back (wrong amount, wrong order): the customer owes it again. */
    @Transactional
    public OrderResponse undoDiscount(UUID orderId, UUID discountId, String reason) {
        Order order = orderRepository.findByIdForUpdateWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        Expense discount = expenseRepository.findById(discountId)
                .filter(e -> e.getCategory() == ExpenseCategory.DISCOUNT && e.getCorrectsId() == null
                        && e.getOrder() != null && orderId.equals(e.getOrder().getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Discount", "id", discountId));
        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.RETURNED) {
            throw new IllegalArgumentException("The order is " + order.getStatus().name().toLowerCase()
                    + ", so its discount no longer counts");
        }
        accountingPeriodService.requireOpenCurrentPeriod("a discount");

        String why = reason.trim();
        BigDecimal amount = billDiscounts.undo(order, discount, why, securityService.getCurrentUserId());
        order.setOutstandingBalance(order.getTotalAmount().subtract(order.getPaidAmount()).max(BigDecimal.ZERO));
        if (order.getPaidAmount().signum() == 0) {
            order.setPaymentStatus(PaymentStatus.UNPAID);
            order.setPaidAt(null);
        } else {
            order.setPaymentStatus(order.getOutstandingBalance().signum() == 0 ? PaymentStatus.PAID : PaymentStatus.PARTIALLY_PAID);
        }
        order = orderRepository.save(order);
        orderPaymentService.syncCustomerOutstanding(order.getCustomer());
        customerRepository.save(order.getCustomer());

        auditLogService.record(AuditAction.UPDATE, "Order", order.getId(),
                "Discount of LKR " + amount + " undone on order " + order.getOrderNumber() + ": " + why);
        return orderMapper.toResponse(order);
    }
}
