package com.ebee.order.service;

import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.accounting.service.LedgerService;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.expense.entity.Expense;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.finance.repository.AccountTransactionRepository;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.order.dto.BounceChequePreview;
import com.ebee.order.dto.BounceChequeRequest;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A cheque the bank sent back. The whole cheque is undone, on every order it paid: its money leaves the
 * account it is in and the customer owes it again. The payments stay on their orders, marked as bounced.
 */
@Service
public class ChequeBounceService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final AccountTransactionRepository accountTransactionRepository;
    private final CustomerRepository customerRepository;
    private final ExpenseRepository expenseRepository;
    private final UserRepository userRepository;
    private final MoneyAccountService moneyAccountService;
    private final LedgerService ledgerService;
    private final AccountingPeriodService accountingPeriodService;
    private final OrderPaymentService orderPaymentService;
    private final AuditLogService auditLogService;
    private final SecurityService securityService;
    private final OrderMapper orderMapper;

    public ChequeBounceService(OrderRepository orderRepository, PaymentRepository paymentRepository,
                               AccountTransactionRepository accountTransactionRepository,
                               CustomerRepository customerRepository, ExpenseRepository expenseRepository,
                               UserRepository userRepository, MoneyAccountService moneyAccountService,
                               LedgerService ledgerService, AccountingPeriodService accountingPeriodService,
                               OrderPaymentService orderPaymentService, AuditLogService auditLogService,
                               SecurityService securityService, OrderMapper orderMapper) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.accountTransactionRepository = accountTransactionRepository;
        this.customerRepository = customerRepository;
        this.expenseRepository = expenseRepository;
        this.userRepository = userRepository;
        this.moneyAccountService = moneyAccountService;
        this.ledgerService = ledgerService;
        this.accountingPeriodService = accountingPeriodService;
        this.orderPaymentService = orderPaymentService;
        this.auditLogService = auditLogService;
        this.securityService = securityService;
        this.orderMapper = orderMapper;
    }

    /** @param onAccount what the cheque paid of the customer's other debts, on no order
     *  @param account   where the money is now; null when it was never put into one */
    private record Cheque(String number, List<Payment> payments, BigDecimal onAccount, BigDecimal amount,
                          PaymentAccount account, LocalDate receivedOn) {}

    @Transactional(readOnly = true)
    public BounceChequePreview preview(UUID orderId, UUID paymentId) {
        Order order = orderRepository.findByIdWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        Cheque cheque = cheque(order, paymentId);
        List<String> others = cheque.payments().stream().map(Payment::getOrderId)
                .filter(id -> !id.equals(orderId)).distinct()
                .map(id -> orderRepository.findById(id).map(Order::getOrderNumber).orElse("")).toList();
        String account = cheque.account() != null ? cheque.account().getName()
                : moneyAccountService.defaultAccountName("BANK_TRANSFER").orElse(null);
        return new BounceChequePreview(cheque.number(), cheque.amount(), account, cheque.receivedOn(), others);
    }

    @Transactional
    public OrderResponse bounce(UUID orderId, UUID paymentId, BounceChequeRequest request) {
        Order order = lock(orderId);
        Cheque cheque = cheque(order, paymentId);
        LocalDate date = request.date();
        accountingPeriodService.requireBookableDate(date, "a bounced cheque");
        if (date.isBefore(cheque.receivedOn())) {
            throw new IllegalArgumentException("The cheque was received on " + cheque.receivedOn()
                    + ", so it can't have come back before that");
        }
        User admin = userRepository.findById(securityService.getCurrentUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", securityService.getCurrentUserId()));
        Customer customer = order.getCustomer();
        String what = "Cheque " + cheque.number() + " bounced";

        for (Payment payment : cheque.payments()) {
            if (paymentRepository.markBounced(payment.getId(), date) == 0) {
                throw new IllegalStateException("This cheque is already recorded as bounced");
            }
            Order paid = payment.getOrderId().equals(orderId) ? order : lock(payment.getOrderId());
            BigDecimal owedOnOrder = takeOff(paid, payment.getAmount());
            String line = what + ", Order " + paid.getOrderNumber();
            leave(cheque, payment.getAmount(), "PAYMENT", payment.getId(), line, date);
            // What was refunded on this order is not owed on it any more, but the customer has had that money.
            BigDecimal rest = payment.getAmount().subtract(owedOnOrder);
            if (owedOnOrder.signum() > 0) {
                ledgerService.recordCustomerBouncedCheque(customer.getId(), payment.getId(), owedOnOrder, date, line, admin.getId());
            }
            if (rest.signum() > 0) {
                ledgerService.recordCustomerBouncedCheque(customer.getId(), null, rest, date, line, admin.getId());
            }
            auditLogService.record(AuditAction.UPDATE, "Order", paid.getId(),
                    what + " on order " + paid.getOrderNumber() + ": LKR " + payment.getAmount() + " is owed again");
        }
        if (cheque.onAccount().signum() > 0) {
            leave(cheque, cheque.onAccount(), "CUSTOMER", customer.getId(), what, date);
            ledgerService.recordCustomerBouncedCheque(customer.getId(), null, cheque.onAccount(), date, what, admin.getId());
        }
        chargeByBank(cheque, request.bankCharge(), date, admin);

        orderPaymentService.syncCustomerOutstanding(customer);
        customerRepository.save(customer);
        return orderMapper.toResponse(order);
    }

    private Order lock(UUID orderId) {
        return orderRepository.findByIdForUpdateWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
    }

    private Cheque cheque(Order order, UUID paymentId) {
        Payment asked = paymentRepository.findById(paymentId).filter(p -> p.getOrderId().equals(order.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Payment", "id", paymentId));
        if (asked.getPaymentMethod() != PaymentMethod.CHEQUE || asked.getChequeNumber() == null) {
            throw new IllegalArgumentException("Only a cheque can bounce");
        }
        if (asked.getBouncedOn() != null) {
            throw new IllegalStateException("This cheque is already recorded as bounced");
        }
        String number = asked.getChequeNumber().trim();
        List<Payment> payments = paymentRepository.findByCheque(order.getCustomer().getId(), number);
        BigDecimal onAccount = onAccount(order.getCustomer().getId(), number);
        BigDecimal amount = payments.stream().map(Payment::getAmount).reduce(onAccount, BigDecimal::add);
        AccountTransaction receipt = accountTransactionRepository
                .findByReferenceTypeAndReferenceIdAndDirection("PAYMENT", paymentId, AccountTransaction.Direction.IN)
                .stream().findFirst().orElse(null);
        return new Cheque(number, payments, onAccount, amount, receipt == null ? null : whereNow(receipt, amount),
                asked.getCreatedAt().toLocalDate());
    }

    /** What the cheque paid of debts on no order. Such a payment has no record of its own but the account's line. */
    private BigDecimal onAccount(UUID customerId, String number) {
        String received = "Account payment via CHEQUE no. " + number;
        String bounced = "Cheque " + number + " bounced";
        BigDecimal left = BigDecimal.ZERO;
        for (AccountTransaction.Direction direction : AccountTransaction.Direction.values()) {
            for (AccountTransaction t : accountTransactionRepository
                    .findByReferenceTypeAndReferenceIdAndDirection("CUSTOMER", customerId, direction)) {
                if (received.equals(t.getDescription()) || bounced.equals(t.getDescription())) {
                    left = left.add(t.signedAmount());
                }
            }
        }
        return left.max(BigDecimal.ZERO);
    }

    /**
     * Cheques are banked together, so no deposit names its cheques: this one went with the first deposit
     * since it was received that is big enough to hold it. With none, it is still in hand.
     */
    private PaymentAccount whereNow(AccountTransaction receipt, BigDecimal amount) {
        PaymentAccount account = receipt.getAccount();
        if (account.getType() != PaymentAccount.Type.CHEQUES_IN_HAND) {
            return account;
        }
        return accountTransactionRepository.depositsSince(account.getId(), receipt.getCreatedAt()).stream()
                .filter(d -> d.getAmount().compareTo(amount) >= 0).findFirst()
                .flatMap(d -> accountTransactionRepository.findByTransferGroupAndDirection(
                        d.getTransferGroup(), AccountTransaction.Direction.IN).stream().findFirst())
                .map(AccountTransaction::getAccount).orElse(account);
    }

    /** The order's paid amount without the cheque; returns how much of the cheque is owed on it again. */
    private BigDecimal takeOff(Order order, BigDecimal amount) {
        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.RETURNED) {
            return BigDecimal.ZERO;
        }
        // A bill discount counts as paid but never came by cheque.
        BigDecimal taken = amount.min(order.getPaidAmount().subtract(order.getBillDiscount())).max(BigDecimal.ZERO);
        BigDecimal paid = order.getPaidAmount().subtract(taken);
        order.setPaidAmount(paid);
        order.setOutstandingBalance(order.getTotalAmount().subtract(paid).max(BigDecimal.ZERO));
        if (order.getOutstandingBalance().signum() > 0) {
            order.setPaymentStatus(paid.signum() > 0 ? PaymentStatus.PARTIALLY_PAID : PaymentStatus.UNPAID);
        }
        if (paid.signum() == 0) {
            order.setPaidAt(null);
        }
        orderRepository.save(order);
        return taken;
    }

    /** Money received that was never ours: it comes off what customers paid, it is not a refund. */
    private void leave(Cheque cheque, BigDecimal amount, String referenceType, UUID referenceId, String description, LocalDate date) {
        moneyAccountService.recordMovement(AccountTransaction.Direction.OUT, amount, "BANK_TRANSFER",
                cheque.account() == null ? null : cheque.account().getId(), AccountTransaction.Type.CUSTOMER_RECEIPT,
                referenceType, referenceId, description, date);
    }

    private void chargeByBank(Cheque cheque, BigDecimal charge, LocalDate date, User admin) {
        if (charge == null || charge.signum() == 0) {
            return;
        }
        String description = "Bank charge for bounced cheque " + cheque.number();
        Expense expense = expenseRepository.save(Expense.builder()
                .category(ExpenseCategory.OTHER).amount(charge).description(description).dateIncurred(date)
                .createdBy(admin).status(ExpenseStatus.APPROVED).approvedBy(admin).approvedAt(LocalDateTime.now())
                .build());
        boolean inBank = cheque.account() != null && cheque.account().getType() == PaymentAccount.Type.BANK;
        moneyAccountService.recordMovement(AccountTransaction.Direction.OUT, charge, "BANK_TRANSFER",
                inBank ? cheque.account().getId() : null, AccountTransaction.Type.EXPENSE,
                "EXPENSE", expense.getId(), description, date);
    }
}
