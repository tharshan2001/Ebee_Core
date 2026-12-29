package com.ebee.order.service;

import com.ebee.order.enums.OrderStatus;
import com.ebee.order.dto.OrderRequest;
import com.ebee.accounting.service.LedgerService;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.entity.CustomerAdvanceTransaction;
import com.ebee.customer.enums.AdvanceReferenceType;
import com.ebee.customer.enums.AdvanceTransactionType;
import com.ebee.customer.enums.DuesChangeType;
import com.ebee.customer.event.CustomerDuesChangedEvent;
import com.ebee.customer.repository.CustomerAdvanceTransactionRepository;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.PaymentResponse;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.Payment;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.mapper.OrderMapper;
import com.ebee.order.repository.OrderRepository;
import com.ebee.order.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderPaymentService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final CustomerAdvanceTransactionRepository advanceTransactionRepository;
    private final CustomerRepository customerRepository;
    private final OrderMapper orderMapper;
    private final AuditLogService auditLogService;
    private final SecurityService securityService;
    private final ApplicationEventPublisher eventPublisher;
    private final LedgerService ledgerService;
    private final com.ebee.finance.service.MoneyAccountService moneyAccountService;
    private final com.ebee.accounting.service.AccountingPeriodService accountingPeriodService;


    public void initPayment(Order order, PaymentMethod paymentMethod, BigDecimal paidAmount, String chequeNumber, String proofFileUrl) {
        if (paymentMethod == PaymentMethod.DISCOUNT) {
            throw new IllegalArgumentException("A discount is given with Give discount, not as a payment");
        }
        if (paidAmount != null && paidAmount.signum() < 0) {
            throw new IllegalArgumentException("Paid amount must not be negative");
        }
        if (paymentMethod != PaymentMethod.COD && paidAmount != null
                && paidAmount.compareTo(order.getTotalAmount()) > 0) {
            throw new IllegalArgumentException("Paid amount " + paidAmount
                    + " is more than the order total of " + order.getTotalAmount());
        }
        if (paymentMethod == PaymentMethod.CHEQUE
                && (chequeNumber == null || chequeNumber.isBlank())) {
            throw new IllegalArgumentException("Cheque number is required for CHEQUE payment method");
        }

        if ((paymentMethod == PaymentMethod.BANK_TRANSFER || paymentMethod == PaymentMethod.CARD_PAYMENT)
                && paidAmount != null && paidAmount.compareTo(BigDecimal.ZERO) > 0
                && (proofFileUrl == null || proofFileUrl.isBlank())) {
            throw new IllegalArgumentException("Payment proof (slip/receipt) is required for " + paymentMethod + " when paying upfront");
        }

        if (paymentMethod == PaymentMethod.COD) {
            order.setPaymentMethod(PaymentMethod.COD);
            order.setPaymentStatus(PaymentStatus.UNPAID);
            order.setPaidAmount(BigDecimal.ZERO);
            order.setOutstandingBalance(order.getTotalAmount());
        } else if (paymentMethod == PaymentMethod.CREDIT) {
            order.setPaymentMethod(PaymentMethod.CREDIT);
            BigDecimal paid = paidAmount != null ? paidAmount : BigDecimal.ZERO;
            order.setPaidAmount(paid);
            if (paid.compareTo(BigDecimal.ZERO) <= 0) {
                order.setPaymentStatus(PaymentStatus.UNPAID);
                order.setOutstandingBalance(order.getTotalAmount());
            } else if (paid.compareTo(order.getTotalAmount()) >= 0) {
                order.setPaymentStatus(PaymentStatus.PAID);
                order.setPaidAmount(order.getTotalAmount());
                order.setOutstandingBalance(BigDecimal.ZERO);
                order.setPaidAt(LocalDateTime.now());
            } else {
                order.setPaymentStatus(PaymentStatus.PARTIALLY_PAID);
                order.setOutstandingBalance(order.getTotalAmount().subtract(paid));
                order.setPaidAt(LocalDateTime.now());
            }
        } else {
            BigDecimal paid = paidAmount != null ? paidAmount : BigDecimal.ZERO;
            order.setPaymentMethod(paymentMethod);
            if (paid.compareTo(BigDecimal.ZERO) <= 0) {
                order.setPaymentStatus(PaymentStatus.UNPAID);
                order.setPaidAmount(BigDecimal.ZERO);
                order.setOutstandingBalance(order.getTotalAmount());
            } else if (paid.compareTo(order.getTotalAmount()) >= 0) {
                order.setPaymentStatus(PaymentStatus.PAID);
                order.setPaidAmount(order.getTotalAmount());
                order.setOutstandingBalance(BigDecimal.ZERO);
                order.setPaidAt(LocalDateTime.now());
            } else {
                order.setPaymentStatus(PaymentStatus.PARTIALLY_PAID);
                order.setPaidAmount(paid);
                order.setOutstandingBalance(order.getTotalAmount().subtract(paid));
                order.setPaidAt(LocalDateTime.now());
            }
        }
        if (order.getCustomer() != null
                && order.getCustomer().getCreditLimit().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal projectedOutstanding = order.getCustomer().getOutstandingBalance()
                    .add(order.getOutstandingBalance());
            if (projectedOutstanding.compareTo(order.getCustomer().getCreditLimit()) > 0) {
                throw new IllegalArgumentException(
                        "Order would exceed customer credit limit of " + order.getCustomer().getCreditLimit()
                                + ". Projected outstanding: " + projectedOutstanding);
            }
        }
    }

    /**
     * How money taken with a new order was paid. A credit order must name it separately: without it the
     * order would count as paid while nothing reached a cash or bank account.
     */
    public PaymentMethod upfrontMethod(OrderRequest request) {
        PaymentMethod paidMethod = request.getPaidMethod();
        if (request.getPaymentMethod() != PaymentMethod.CREDIT) {
            return request.getPaymentMethod();
        }
        if (paidMethod == null || paidMethod == PaymentMethod.CREDIT || paidMethod == PaymentMethod.COD
                || paidMethod == PaymentMethod.DISCOUNT) {
            throw new IllegalArgumentException("Say how the money was paid: cash, bank transfer, card or cheque");
        }
        if (paidMethod == PaymentMethod.CHEQUE
                && (request.getChequeNumber() == null || request.getChequeNumber().isBlank())) {
            throw new IllegalArgumentException("Cheque number is required when paying by cheque");
        }
        if ((paidMethod == PaymentMethod.BANK_TRANSFER || paidMethod == PaymentMethod.CARD_PAYMENT)
                && (request.getProofFileUrl() == null || request.getProofFileUrl().isBlank())) {
            throw new IllegalArgumentException("Payment proof (slip/receipt) is required for " + paidMethod);
        }
        return paidMethod;
    }

    @Transactional
    public OrderResponse recordPayment(UUID id, RecordPaymentRequest request) {
        return recordPayment(id, request, true);
    }

    @Transactional
    public OrderResponse recordPayment(UUID id, RecordPaymentRequest request, boolean syncCustomer) {
        // Locked: two parallel payments must not both pass the outstanding-balance check below.
        Order order = orderRepository.findByIdForUpdateWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", id));
        OrderAccess.require(order, securityService);
        return applyPayment(order, request, syncCustomer);
    }

    /**
     * Cash on delivery: when the order is handed over, the money still owed on a COD order is taken as a
     * cash receipt. The caller has already checked that this person may complete the delivery.
     */
    @Transactional
    public void collectCashOnDelivery(UUID orderId) {
        collectCashOnDelivery(orderId, null);
    }

    /** {@code cashReceived} is what the customer chose to pay at the door on a credit order; empty is nothing. */
    @Transactional
    public void collectCashOnDelivery(UUID orderId, BigDecimal cashReceived) {
        Order order = orderRepository.findByIdForUpdateWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        requireCashOwed(order, cashReceived);
        boolean paidOnCredit = order.getPaymentMethod() == PaymentMethod.CREDIT && cashReceived != null && cashReceived.signum() > 0;
        if ((order.getPaymentMethod() != PaymentMethod.COD && !paidOnCredit) || order.getCustomer() == null
                || order.getPaymentStatus() == PaymentStatus.PAID
                || order.getOutstandingBalance().signum() <= 0) {
            return;
        }
        // A closed month must not stop a driver finishing a delivery: the office records the payment then.
        if (accountingPeriodService.isCurrentPeriodBlocked()) {
            log.warn("Accounting period is closed: cash for order {} was not recorded automatically", order.getOrderNumber());
            return;
        }
        applyPayment(order, new RecordPaymentRequest(paidOnCredit ? cashReceived : order.getOutstandingBalance(), PaymentMethod.CASH, null, null), true);
    }

    /** Cash the driver takes on a credit order: up to what is still owed. */
    public static void requireCashOwed(Order order, BigDecimal cashReceived) {
        if (order.getPaymentMethod() == PaymentMethod.CREDIT && cashReceived != null
                && (cashReceived.signum() < 0 || cashReceived.stripTrailingZeros().scale() > 2
                || cashReceived.compareTo(order.getOutstandingBalance()) > 0)) {
            throw new IllegalArgumentException("The cash received must be between 0 and the "
                    + order.getOutstandingBalance() + " still owed");
        }
    }

    /** A cheque needs its number, a bank or card payment its slip. */
    public static void requireDetails(RecordPaymentRequest request) {
        if (request.paymentMethod() == PaymentMethod.CHEQUE
                && (request.chequeNumber() == null || request.chequeNumber().isBlank())) {
            throw new IllegalArgumentException("Cheque number is required when paying by cheque");
        }

        if ((request.paymentMethod() == PaymentMethod.BANK_TRANSFER || request.paymentMethod() == PaymentMethod.CARD_PAYMENT)
                && (request.proofFileUrl() == null || request.proofFileUrl().isBlank())) {
            throw new IllegalArgumentException("Payment proof (slip/receipt) is required for " + request.paymentMethod());
        }
    }

    private OrderResponse applyPayment(Order order, RecordPaymentRequest request, boolean syncCustomer) {
        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.RETURNED) {
            throw new IllegalArgumentException(
                    "Cannot take a payment on a " + order.getStatus().name().toLowerCase() + " order");
        }
        if (request.paymentMethod() == PaymentMethod.DISCOUNT) {
            throw new IllegalArgumentException("A discount is given with Give discount, not as a payment");
        }
        if (request.paymentMethod() == PaymentMethod.CREDIT) {
            throw new IllegalArgumentException(
                    "Credit is not a way of paying. Choose how the money was paid, or use the customer's advance.");
        }

        if (order.getPaymentStatus() == PaymentStatus.PAID) {
            throw new IllegalArgumentException("Order is already fully paid");
        }

        if (request.amount().compareTo(order.getOutstandingBalance()) > 0) {
            throw new IllegalArgumentException(
                    "Payment amount cannot exceed outstanding balance of " + order.getOutstandingBalance());
        }

        requireDetails(request);


        BigDecimal newPaidAmount = order.getPaidAmount().add(request.amount());

        if (newPaidAmount.compareTo(order.getTotalAmount()) >= 0) {
            order.setPaymentStatus(PaymentStatus.PAID);
            order.setPaidAmount(order.getTotalAmount());
            order.setOutstandingBalance(BigDecimal.ZERO);
        } else {
            order.setPaymentStatus(PaymentStatus.PARTIALLY_PAID);
            order.setPaidAmount(newPaidAmount);
            order.setOutstandingBalance(order.getTotalAmount().subtract(newPaidAmount));
        }
        // Keep the order's original payment method (e.g. COD); each Payment row records how it was paid.
        order.setPaidAt(LocalDateTime.now());

        order = orderRepository.save(order);

        // Insert payment record
        UUID currentUserId = securityService.getCurrentUserId();
        String currentUserName = securityService.getCurrentUserEmail();
        Payment payment = Payment.builder()
                .orderId(order.getId())
                .amount(request.amount())
                .paymentMethod(request.paymentMethod())
                .chequeNumber(request.chequeNumber())
                .proofFileUrl(request.proofFileUrl())
                .recordedBy(currentUserId)
                .recordedByName(currentUserName)
                .build();
        paymentRepository.save(payment);
        moneyAccountService.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.IN, request.amount(), request.paymentMethod().name(),
                request.accountId(), com.ebee.finance.entity.AccountTransaction.Type.CUSTOMER_RECEIPT, "PAYMENT", payment.getId(),
                "Payment for Order " + order.getOrderNumber() + " via " + request.paymentMethod());

        ledgerService.recordCustomerPayment(
                order.getCustomer().getId(),
                payment.getId(),
                request.amount(),
                "Payment for Order " + order.getOrderNumber() + " via " + request.paymentMethod(),
                currentUserId
        );

        if (syncCustomer) {
            syncCustomerOutstanding(order.getCustomer());
            customerRepository.save(order.getCustomer());
        }

        auditLogService.record(AuditAction.UPDATE, "Order", order.getId(),
                "Payment recorded for order " + order.getOrderNumber()
                + ": " + request.amount() + " via " + request.paymentMethod());

        return orderMapper.toResponse(order);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> getPaymentHistory(UUID orderId) {
        Order order = orderRepository.findByIdWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        OrderAccess.require(order, securityService);
        return paymentRepository.findByOrderIdOrderByCreatedAtAsc(orderId).stream()
                .map(p -> new PaymentResponse(
                        p.getId(),
                        p.getAmount(),
                        p.getPaymentMethod(),
                        p.getChequeNumber(),
                        p.getProofFileUrl(),
                        p.getRecordedByName(),
                        p.getCreatedAt(),
                        p.getBouncedOn()))
                .toList();
    }

    @Transactional
    public void useAdvanceForOrder(Order order, BigDecimal amount) {
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }

        Customer customer = order.getCustomer();
        // Serialise advance spending per customer and read the balance as it is now, not as loaded earlier.
        BigDecimal currentAdvance = customerRepository.lockAdvanceBalance(customer.getId());
        if (currentAdvance != null) {
            customer.setAdvanceBalance(currentAdvance);
        }
        if (customer.getAdvanceBalance().compareTo(amount) < 0) {
            throw new IllegalArgumentException("Insufficient advance balance");
        }
        if (amount.compareTo(order.getOutstandingBalance()) > 0) {
            throw new IllegalArgumentException("Advance amount " + amount
                    + " exceeds the order's outstanding balance of " + order.getOutstandingBalance());
        }

        BigDecimal previousOutstanding = customer.getOutstandingBalance();
        BigDecimal previousAdvance = customer.getAdvanceBalance();

        BigDecimal newAdvance = previousAdvance.subtract(amount);
        customer.setAdvanceBalance(newAdvance);

        BigDecimal newPaidAmount = order.getPaidAmount().add(amount);
        if (newPaidAmount.compareTo(order.getTotalAmount()) >= 0) {
            order.setPaymentStatus(PaymentStatus.PAID);
            order.setPaidAmount(order.getTotalAmount());
            order.setOutstandingBalance(BigDecimal.ZERO);
        } else {
            order.setPaymentStatus(PaymentStatus.PARTIALLY_PAID);
            order.setPaidAmount(newPaidAmount);
            order.setOutstandingBalance(order.getTotalAmount().subtract(newPaidAmount));
        }
        order.setPaidAt(LocalDateTime.now());

        orderRepository.save(order);

        UUID currentUserId = securityService.getCurrentUserId();
        String currentUserName = securityService.getCurrentUserEmail();
        Payment payment = Payment.builder()
                .orderId(order.getId())
                .amount(amount)
                .paymentMethod(PaymentMethod.CREDIT)
                .recordedBy(currentUserId)
                .recordedByName(currentUserName)
                .build();
        paymentRepository.save(payment);

        ledgerService.recordCustomerPayment(
                customer.getId(),
                payment.getId(),
                amount,
                "Advance payment for Order " + order.getOrderNumber(),
                currentUserId
        );

        CustomerAdvanceTransaction transaction = CustomerAdvanceTransaction.builder()
                .customer(customer)
                .order(order)
                .amount(amount.negate())
                .balanceAfter(newAdvance)
                .transactionType(AdvanceTransactionType.ADVANCE_USED)
                .referenceType(AdvanceReferenceType.PAYMENT)
                .referenceId(order.getId())
                .description("Used advance for order #" + order.getOrderNumber())
                .build();
        advanceTransactionRepository.save(transaction);

        syncCustomerOutstanding(customer);
        customerRepository.save(customer);
        publishDuesChange(customer, previousOutstanding, previousAdvance, DuesChangeType.ADVANCE_USED);
    }

    private void publishDuesChange(Customer customer, BigDecimal previousOutstanding,
                                   BigDecimal previousAdvance, DuesChangeType changeType) {
        eventPublisher.publishEvent(new CustomerDuesChangedEvent(
                this, customer,
                previousOutstanding, customer.getOutstandingBalance(),
                previousAdvance, customer.getAdvanceBalance(),
                changeType
        ));
    }

    /** The customer's stored outstanding balance is what their ledger says. */
    void syncCustomerOutstanding(Customer customer) {
        if (customer == null) return;
        customerRepository.lockAdvanceBalance(customer.getId());
        customer.setOutstandingBalance(ledgerService.getCustomerBalance(customer.getId()));
    }

    public List<PaymentResponse> getPaymentsByOrderId(UUID orderId) {
        List<Payment> payments = paymentRepository.findByOrderIdOrderByCreatedAtAsc(orderId);
        return payments.stream()
                .map(p -> new PaymentResponse(
                        p.getId(),
                        p.getAmount(),
                        p.getPaymentMethod(),
                        p.getChequeNumber(),
                        p.getProofFileUrl(),
                        p.getRecordedByName(),
                        p.getCreatedAt(),
                        p.getBouncedOn()
                ))
                .toList();
    }
}
