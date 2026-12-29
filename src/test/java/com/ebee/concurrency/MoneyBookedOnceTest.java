package com.ebee.concurrency;

import com.ebee.customer.dto.AdjustAdvanceRequest;
import com.ebee.customer.dto.AdjustOutstandingRequest;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.accounting.repository.CustomerLedgerRepository;
import com.ebee.customer.repository.CustomerAdvanceTransactionRepository;
import com.ebee.customer.service.CustomerAccountService;
import com.ebee.finance.dto.VatPaymentRequest;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.finance.repository.AccountTransactionRepository;
import com.ebee.finance.repository.PaymentAccountRepository;
import com.ebee.finance.service.VatPaymentService;
import com.ebee.accounting.service.LedgerService;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.purchase.dto.RecordPaymentRequest;
import com.ebee.purchase.dto.RecordRefundRequest;
import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.enums.PurchaseOrderStatus;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.purchase.enums.PurchasePaymentStatus;
import com.ebee.purchase.repository.PurchaseOrderRepository;
import com.ebee.purchase.service.PurchaseOrderService;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.repository.SupplierRepository;
import com.ebee.supplier.service.SupplierService;
import com.ebee.support.RealDatabaseTest;
import com.ebee.tax.entity.VatEntry;
import com.ebee.tax.service.VatService;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The same payment sent twice at the same moment, where only one fits what is owed: one is booked,
 * the other refused. Not @Transactional (each request is its own transaction, as in production), so
 * it leaves rows behind: run it only on a scratch database.
 */
class MoneyBookedOnceTest extends RealDatabaseTest {

    @Autowired private CustomerAccountService customerAccounts;
    @Autowired private CustomerLedgerRepository customerLedger;
    @Autowired private CustomerAdvanceTransactionRepository advances;
    @Autowired private SupplierService suppliers;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private PurchaseOrderService purchaseOrders;
    @Autowired private PurchaseOrderRepository purchaseOrderRepository;
    @Autowired private LedgerService ledger;
    @Autowired private VatPaymentService vatPayments;
    @Autowired private VatService vat;
    @Autowired private PaymentAccountRepository accounts;
    @Autowired private AccountTransactionRepository movements;
    @Autowired private TransactionTemplate transaction;

    private static final BigDecimal SIXTY = new BigDecimal("60.00");

    @RepeatedTest(3)
    void customerPayment() throws Exception {
        Customer customer = customerWithAddress();
        customerAccounts.manualAdjustOutstanding(customer.getId(),
                new AdjustOutstandingRequest(new BigDecimal("100.00"), LocalDate.now(), "Old debt"));

        int accepted = twiceAtOnce(() -> customerAccounts.recordCustomerPayment(customer.getId(),
                new com.ebee.order.dto.RecordPaymentRequest(SIXTY, PaymentMethod.CASH, null, null)));

        assertThat(accepted).isEqualTo(1);
        assertThat(customerLedger.calculateBalance(customer.getId())).isEqualByComparingTo("40.00");
        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getOutstandingBalance())
                .isEqualByComparingTo("40.00");
        assertThat(moved(customer.getId(), AccountTransaction.Direction.IN)).isEqualByComparingTo(SIXTY);
    }

    @RepeatedTest(3)
    void customerCredit() throws Exception {
        Customer customer = customerWithAddress();
        customerAccounts.manualAdjustAdvance(customer.getId(), new AdjustAdvanceRequest(new BigDecimal("100.00"), "Paid ahead"));

        int accepted = twiceAtOnce(() -> customerAccounts.manualAdjustAdvance(customer.getId(),
                new AdjustAdvanceRequest(SIXTY.negate(), "Given back")));

        assertThat(accepted).isEqualTo(1);
        assertThat(advances.sumAdvanceByCustomerId(customer.getId())).isEqualByComparingTo("40.00");
        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getAdvanceBalance())
                .isEqualByComparingTo("40.00");
    }

    @RepeatedTest(3)
    void purchaseOrderPayment() throws Exception {
        PurchaseOrder order = purchaseOrder("100.00", "0.00", PurchaseOrderStatus.ORDERED);

        int accepted = twiceAtOnce(() -> purchaseOrders.recordPayment(order.getId(),
                new RecordPaymentRequest(SIXTY, PurchasePaymentMethod.CASH)));

        assertThat(accepted).isEqualTo(1);
        assertThat(purchaseOrderRepository.findById(order.getId()).orElseThrow().getPaidAmount()).isEqualByComparingTo(SIXTY);
        assertThat(moved(order.getId(), AccountTransaction.Direction.OUT)).isEqualByComparingTo(SIXTY);
    }

    @RepeatedTest(3)
    void purchaseOrderRefund() throws Exception {
        PurchaseOrder order = purchaseOrder("100.00", "100.00", PurchaseOrderStatus.CANCELLED);

        int accepted = twiceAtOnce(() -> purchaseOrders.recordRefund(order.getId(),
                new RecordRefundRequest(SIXTY, PurchasePaymentMethod.CASH, null)));

        assertThat(accepted).isEqualTo(1);
        assertThat(purchaseOrderRepository.findById(order.getId()).orElseThrow().getPaidAmount()).isEqualByComparingTo("40.00");
        assertThat(moved(order.getId(), AccountTransaction.Direction.IN)).isEqualByComparingTo(SIXTY);
    }

    @RepeatedTest(3)
    void supplierPayment() throws Exception {
        PurchaseOrder order = purchaseOrder("100.00", "0.00", PurchaseOrderStatus.RECEIVED);
        UUID supplierId = order.getSupplier().getId();
        ledger.recordSupplierInvoice(supplierId, order.getId(), new BigDecimal("100.00"), "Stock", LocalDate.now(),
                "Test", admin.getId());

        int accepted = twiceAtOnce(() -> suppliers.recordSupplierPayment(supplierId, SIXTY, PurchasePaymentMethod.CASH, null));

        assertThat(accepted).isEqualTo(1);
        assertThat(ledger.getSupplierBalance(supplierId)).isEqualByComparingTo("40.00");
        assertThat(purchaseOrderRepository.findById(order.getId()).orElseThrow().getPaidAmount()).isEqualByComparingTo(SIXTY);
        assertThat(moved(supplierId, AccountTransaction.Direction.OUT)).isEqualByComparingTo(SIXTY);
    }

    /** One pays the order, the other pays the supplier: together they may not pay more than is owed. */
    @RepeatedTest(3)
    void orderPaymentAndSupplierPaymentTogether() throws Exception {
        PurchaseOrder order = purchaseOrder("100.00", "0.00", PurchaseOrderStatus.RECEIVED);
        UUID supplierId = order.getSupplier().getId();
        ledger.recordSupplierInvoice(supplierId, order.getId(), new BigDecimal("100.00"), "Stock", LocalDate.now(),
                "Test", admin.getId());

        int accepted = atOnce(List.of(
                () -> suppliers.recordSupplierPayment(supplierId, SIXTY, PurchasePaymentMethod.CASH, null),
                () -> purchaseOrders.recordPayment(order.getId(), new RecordPaymentRequest(SIXTY, PurchasePaymentMethod.CASH))));

        assertThat(accepted).isEqualTo(1);
        assertThat(ledger.getSupplierBalance(supplierId)).isEqualByComparingTo("40.00");
        assertThat(supplierRepository.findById(supplierId).orElseThrow().getOutstandingBalance()).isEqualByComparingTo("40.00");
    }

    @RepeatedTest(3)
    void vatPayment() throws Exception {
        BigDecimal left = vatPayments.vatDue().negate().add(new BigDecimal("100.00"));
        transaction.executeWithoutResult(s -> vat.post(VatEntry.Direction.OUTPUT, VatEntry.SourceType.values()[0],
                UUID.randomUUID(), "Test " + suffix, BigDecimal.ZERO, left));
        UUID accountId = accounts.findAll().stream().filter(PaymentAccount::isActive).findFirst().orElseThrow().getId();

        int accepted = twiceAtOnce(() -> vatPayments.pay(new VatPaymentRequest(SIXTY, accountId, null)));

        assertThat(accepted).isEqualTo(1);
        assertThat(vatPayments.vatDue()).isEqualByComparingTo("40.00");
    }

    private Customer customerWithAddress() {
        Customer customer = Customer.builder().firstName("Test").lastName("Customer " + suffix).phoneNumber(nextPhone())
                .customerCode("CU-" + UUID.randomUUID().toString().substring(0, 8)).build();
        customer.setAddress(Address.builder().customer(customer).district(District.JF)
                .city("Jaffna").street("Main Street").country("Sri Lanka").build());
        return customerRepository.save(customer);
    }

    private PurchaseOrder purchaseOrder(String total, String paid, PurchaseOrderStatus status) {
        Supplier supplier = new Supplier();
        supplier.setName("Supplier " + UUID.randomUUID());
        supplier.setPhone(nextPhone());
        supplier.setCountry("Sri Lanka");
        supplier = supplierRepository.save(supplier);
        PurchaseOrder order = new PurchaseOrder();
        order.setPoNumber("T-" + UUID.randomUUID().toString().substring(0, 12));
        order.setSupplier(supplier);
        order.setStatus(status);
        order.setTotalAmount(new BigDecimal(total));
        order.setPaidAmount(new BigDecimal(paid));
        order.setOutstandingBalance(order.getTotalAmount().subtract(order.getPaidAmount()));
        order.setPaymentStatus(order.getOutstandingBalance().signum() == 0 ? PurchasePaymentStatus.PAID : PurchasePaymentStatus.UNPAID);
        return purchaseOrderRepository.save(order);
    }

    private BigDecimal moved(UUID reference, AccountTransaction.Direction direction) {
        return movements.findAll().stream()
                .filter(t -> reference.equals(t.getReferenceId()) && t.getDirection() == direction)
                .map(AccountTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private int twiceAtOnce(Runnable request) throws Exception {
        return atOnce(List.of(request, request));
    }

    /** Runs the requests at the same moment; returns how many were accepted. */
    private int atOnce(List<Runnable> requests) throws Exception {
        Authentication who = SecurityContextHolder.getContext().getAuthentication();
        ExecutorService pool = Executors.newFixedThreadPool(requests.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (Runnable request : requests) {
            results.add(pool.submit(() -> {
                SecurityContextHolder.getContext().setAuthentication(who);
                start.await();
                try {
                    request.run();
                    return true;
                } catch (IllegalArgumentException | IllegalStateException refused) {
                    return false;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
        }
        start.countDown();
        int accepted = 0;
        for (Future<Boolean> result : results) {
            if (result.get()) accepted++;
        }
        pool.shutdown();
        return accepted;
    }
}
