package com.ebee.purchase.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.common.security.SecurityService;
import com.ebee.purchase.dto.RecordPaymentRequest;
import com.ebee.purchase.dto.RecordRefundRequest;
import com.ebee.purchase.enums.PurchaseOrderStatus;
import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.purchase.enums.PurchasePaymentStatus;
import com.ebee.purchase.repository.PurchaseOrderRepository;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.repository.SupplierRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
@Transactional
public class PurchaseOrderPaymentService {

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final SupplierRepository supplierRepository;
    private final LedgerService ledgerService;
    private final SecurityService securityService;
    private final com.ebee.finance.service.MoneyAccountService moneyAccountService;

    public PurchaseOrderPaymentService(PurchaseOrderRepository purchaseOrderRepository,
                                       SupplierRepository supplierRepository,
                                       LedgerService ledgerService,
                                       SecurityService securityService,
                                       com.ebee.finance.service.MoneyAccountService moneyAccountService) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.supplierRepository = supplierRepository;
        this.ledgerService = ledgerService;
        this.securityService = securityService;
        this.moneyAccountService = moneyAccountService;
    }

    public void initPayment(PurchaseOrder order, PurchasePaymentMethod paymentMethod, BigDecimal paidAmount) {
        initPayment(order, paymentMethod, paidAmount, null);
    }

    public void initPayment(PurchaseOrder order, PurchasePaymentMethod paymentMethod, BigDecimal paidAmount,
                            PurchasePaymentMethod paidMethod) {
        BigDecimal totalAmount = order.getTotalAmount();
        if (paidMethod == PurchasePaymentMethod.CREDIT) {
            requireRealMethod(paidMethod);
        }
        if (paidAmount != null && paidAmount.signum() < 0) {
            throw new IllegalArgumentException("Paid amount must not be negative");
        }
        if (paidAmount != null && paidAmount.compareTo(totalAmount) > 0) {
            throw new IllegalArgumentException("Paid amount " + paidAmount + " is more than the order total " + totalAmount);
        }
        if (paymentMethod == PurchasePaymentMethod.CREDIT && paidMethod == null
                && paidAmount != null && paidAmount.signum() > 0) {
            throw new IllegalArgumentException("Say how the money was paid: cash, bank transfer or card");
        }
        // A credit order names how its upfront money was paid; without it no account can be charged.
        PurchasePaymentMethod paidBy = paymentMethod == PurchasePaymentMethod.CREDIT && paidMethod != null
                ? paidMethod : paymentMethod;

        if (paymentMethod == PurchasePaymentMethod.CREDIT) {
            if (paidAmount != null && paidAmount.compareTo(BigDecimal.ZERO) > 0) {
                order.setPaidAmount(paidAmount);
                if (paidAmount.compareTo(totalAmount) >= 0) {
                    order.setPaymentStatus(PurchasePaymentStatus.PAID);
                    order.setOutstandingBalance(BigDecimal.ZERO);
                    order.setPaidAt(LocalDateTime.now());
                } else {
                    order.setPaymentStatus(PurchasePaymentStatus.PARTIALLY_PAID);
                    order.setOutstandingBalance(totalAmount.subtract(paidAmount));
                    order.setPaidAt(LocalDateTime.now());
                }
            } else {
                order.setPaymentStatus(PurchasePaymentStatus.UNPAID);
                order.setOutstandingBalance(totalAmount);
            }
        } else {
            order.setPaidAmount(totalAmount);
            order.setPaymentStatus(PurchasePaymentStatus.PAID);
            order.setOutstandingBalance(BigDecimal.ZERO);
            order.setPaidAt(LocalDateTime.now());
        }

        order.setPaymentMethod(paymentMethod);
        // Money paid when the order is placed is a supplier payment like any other: on the ledger
        // now (the ledger goes negative = prepaid) and netted when the stock is invoiced on receipt.
        if (order.getPaidAmount() != null && order.getPaidAmount().signum() > 0) {
            subtractSupplierOutstandingWithLedger(order.getSupplier(), order.getPaidAmount(), order.getId(),
                    "Paid at order: PO " + order.getPoNumber() + " via " + paidBy,
                    "PO Payment: " + order.getPoNumber());
        }
        moneyAccountService.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.OUT, order.getPaidAmount(), paidBy.name(), null,
                com.ebee.finance.entity.AccountTransaction.Type.SUPPLIER_PAYMENT, "PURCHASE_ORDER", order.getId(), "Paid at order: PO " + order.getPoNumber());
    }

    /** A PO placed without a payment method becomes an unpaid credit order when stock first arrives. */
    public void initPaymentOnReceipt(PurchaseOrder order) {
        if (order.getPaymentMethod() != null) {
            return;
        }
        BigDecimal paid = order.getPaidAmount() != null ? order.getPaidAmount() : BigDecimal.ZERO;
        order.setPaymentMethod(PurchasePaymentMethod.CREDIT);
        order.setPaidAmount(paid);
        order.setOutstandingBalance(order.getTotalAmount().subtract(paid).max(BigDecimal.ZERO));
        order.setPaymentStatus(order.getOutstandingBalance().signum() == 0 ? PurchasePaymentStatus.PAID
                : paid.signum() > 0 ? PurchasePaymentStatus.PARTIALLY_PAID : PurchasePaymentStatus.UNPAID);
    }

    private static void requireRealMethod(PurchasePaymentMethod method) {
        if (method == PurchasePaymentMethod.CREDIT) {
            throw new IllegalArgumentException("Credit is not a way of paying. Choose how the money was paid.");
        }
    }

    public PurchaseOrder recordPayment(UUID orderId, RecordPaymentRequest request) {
        requireRealMethod(request.paymentMethod());
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Purchase order not found: " + orderId));

        if (order.getStatus() == PurchaseOrderStatus.CANCELLED) {
            throw new IllegalArgumentException("Purchase order " + order.getPoNumber()
                    + " is cancelled; nothing can be paid on it");
        }
        if (order.getPaymentStatus() == PurchasePaymentStatus.PAID) {
            throw new IllegalArgumentException("Purchase order is already fully paid");
        }

        if (request.amount().compareTo(order.getOutstandingBalance()) > 0) {
            throw new IllegalArgumentException(
                    "Payment amount " + request.amount() + " exceeds outstanding balance "
                            + order.getOutstandingBalance());
        }

        applyToOrder(order, request.amount(), request.paymentMethod(),
                "Payment for PO " + order.getPoNumber() + " via " + request.paymentMethod());
        moneyAccountService.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.OUT, request.amount(), request.paymentMethod().name(),
                request.accountId(), com.ebee.finance.entity.AccountTransaction.Type.SUPPLIER_PAYMENT, "PURCHASE_ORDER", order.getId(),
                "Payment for PO " + order.getPoNumber());

        return purchaseOrderRepository.save(order);
    }


    /**
     * What the supplier owes us back on this order: everything paid on a cancelled order, or what was
     * paid beyond the value kept (total less returns, after an edit or a return).
     */
    public BigDecimal refundableAmount(PurchaseOrder order) {
        BigDecimal paid = order.getPaidAmount() != null ? order.getPaidAmount() : BigDecimal.ZERO;
        if (order.getStatus() == PurchaseOrderStatus.CANCELLED) {
            return paid;
        }
        BigDecimal returned = order.getReturnedAmount() != null ? order.getReturnedAmount() : BigDecimal.ZERO;
        return paid.subtract(order.getTotalAmount().subtract(returned)).max(BigDecimal.ZERO);
    }

    /**
     * Brings outstanding balance and payment status back in line with the order's value and what has
     * been paid. Call after anything that changes the value (an edit, a cancellation, a refund).
     * Paid money is never wound back here: an overpayment shows up as {@link #refundableAmount}.
     */
    public void refreshPaymentState(PurchaseOrder order) {
        BigDecimal paid = order.getPaidAmount() != null ? order.getPaidAmount() : BigDecimal.ZERO;
        BigDecimal kept = order.getStatus() == PurchaseOrderStatus.CANCELLED
                ? BigDecimal.ZERO
                : order.getTotalAmount().subtract(order.getReturnedAmount() != null ? order.getReturnedAmount() : BigDecimal.ZERO);
        BigDecimal outstanding = kept.subtract(paid).max(BigDecimal.ZERO);
        order.setOutstandingBalance(outstanding);
        if (outstanding.signum() == 0) {
            order.setPaymentStatus(PurchasePaymentStatus.PAID);
            if (paid.signum() > 0 && order.getPaidAt() == null) {
                order.setPaidAt(LocalDateTime.now());
            }
        } else {
            order.setPaymentStatus(paid.signum() > 0 ? PurchasePaymentStatus.PARTIALLY_PAID : PurchasePaymentStatus.UNPAID);
        }
    }

    /** The supplier gave money back: ledger credit, cash/bank IN, and the order's paid amount comes down. */
    public PurchaseOrder recordRefund(UUID orderId, RecordRefundRequest request) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Purchase order not found: " + orderId));
        BigDecimal refundable = refundableAmount(order);
        if (request.amount().compareTo(refundable) > 0) {
            throw new IllegalArgumentException("Refund " + request.amount() + " is more than the "
                    + refundable + " the supplier owes back on " + order.getPoNumber());
        }
        String description = "Refund from supplier for PO " + order.getPoNumber() + " via " + request.paymentMethod();
        ledgerService.recordSupplierRefund(order.getSupplier().getId(), order.getId(), request.amount(), description,
                LocalDate.now(), "PO Refund: " + order.getPoNumber(), securityService.getCurrentUserId());
        moneyAccountService.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.IN, request.amount(),
                request.paymentMethod().name(), request.accountId(),
                com.ebee.finance.entity.AccountTransaction.Type.SUPPLIER_REFUND, "PURCHASE_ORDER", order.getId(), description);
        order.setPaidAmount(order.getPaidAmount().subtract(request.amount()));
        refreshPaymentState(order);
        syncSupplierBalance(order.getSupplier());
        return purchaseOrderRepository.save(order);
    }

    /**
     * Applies part of a supplier payment to one PO: paid amount, outstanding, status and the supplier
     * ledger row. Does not touch the money account; the caller books the cash movement. The order must
     * already be locked by the caller and the amount must not exceed its outstanding balance.
     */
    public void applyToOrder(PurchaseOrder order, BigDecimal amount, PurchasePaymentMethod method, String description) {
        BigDecimal newPaidAmount = order.getPaidAmount().add(amount);
        BigDecimal newOutstanding = order.getOutstandingBalance().subtract(amount);

        order.setPaidAmount(newPaidAmount);
        order.setOutstandingBalance(newOutstanding);
        order.setPaymentMethod(method);

        if (newOutstanding.compareTo(BigDecimal.ZERO) <= 0) {
            order.setPaymentStatus(PurchasePaymentStatus.PAID);
            order.setOutstandingBalance(BigDecimal.ZERO);
            order.setPaidAt(LocalDateTime.now());
        } else {
            order.setPaymentStatus(PurchasePaymentStatus.PARTIALLY_PAID);
        }

        subtractSupplierOutstandingWithLedger(order.getSupplier(), amount, order.getId(), description,
                "PO Payment: " + order.getPoNumber());
        purchaseOrderRepository.save(order);
    }

    public Supplier addSupplierOutstandingWithLedger(Supplier supplier, BigDecimal amount, UUID purchaseOrderId,
                                                     String poNumber, String description) {
        if (amount.compareTo(BigDecimal.ZERO) > 0) {
            ledgerService.recordSupplierInvoice(
                    supplier.getId(),
                    purchaseOrderId,
                    amount,
                    description,
                    LocalDate.now(),
                    "PO Invoice: " + poNumber,
                    securityService.getCurrentUserId()
            );
        }
        return syncSupplierBalance(supplier);
    }

    public Supplier subtractSupplierOutstandingWithLedger(Supplier supplier, BigDecimal amount, UUID purchaseOrderId,
                                                         String description, String reference) {
        if (amount.compareTo(BigDecimal.ZERO) > 0) {
            ledgerService.recordSupplierPayment(
                    supplier.getId(),
                    purchaseOrderId,
                    amount,
                    description,
                    LocalDate.now(),
                    reference,
                    securityService.getCurrentUserId()
            );
        }
        return syncSupplierBalance(supplier);
    }

    public Supplier subtractSupplierOutstandingForReturn(Supplier supplier, BigDecimal amount, UUID purchaseOrderId,
                                                        String poNumber, String description) {
        if (amount.compareTo(BigDecimal.ZERO) > 0) {
            ledgerService.recordSupplierReturn(
                    supplier.getId(),
                    purchaseOrderId,
                    amount,
                    description,
                    LocalDate.now(),
                    "PO Return: " + poNumber,
                    securityService.getCurrentUserId()
            );
        }
        return syncSupplierBalance(supplier);
    }

    /**
     * The supplier's cached outstanding balance is what the ledger says we owe (never negative:
     * a prepaid supplier shows 0 here and a negative ledger balance). It used to be added to and
     * clamped separately, so it drifted from the ledger whenever a supplier was prepaid.
     */
    private Supplier syncSupplierBalance(Supplier supplier) {
        supplier.setOutstandingBalance(ledgerService.getSupplierBalance(supplier.getId()).max(BigDecimal.ZERO));
        return supplierRepository.save(supplier);
    }
}
