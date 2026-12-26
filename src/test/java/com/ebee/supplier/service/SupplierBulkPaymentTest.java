package com.ebee.supplier.service;

import com.ebee.accounting.repository.SupplierLedgerRepository;
import com.ebee.accounting.service.LedgerService;
import com.ebee.common.security.SecurityService;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.purchase.enums.PurchasePaymentStatus;
import com.ebee.purchase.repository.PurchaseOrderRepository;
import com.ebee.purchase.service.PurchaseOrderPaymentService;
import com.ebee.supplier.dto.SupplierPaymentResponse;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.mapper.SupplierMapper;
import com.ebee.supplier.repository.SupplierRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A bulk supplier payment used to post ledger rows but leave the purchase orders unpaid, so they could be paid again. */
class SupplierBulkPaymentTest {

    private final SupplierRepository supplierRepository = mock(SupplierRepository.class);
    private final PurchaseOrderRepository purchaseOrderRepository = mock(PurchaseOrderRepository.class);
    private final LedgerService ledgerService = mock(LedgerService.class);
    private final MoneyAccountService moneyAccountService = mock(MoneyAccountService.class);
    private final SecurityService securityService = mock(SecurityService.class);

    private SupplierServiceImpl service;
    private Supplier supplier;

    @BeforeEach
    void setUp() {
        PurchaseOrderPaymentService poPayments = new PurchaseOrderPaymentService(
                purchaseOrderRepository, supplierRepository, ledgerService, securityService, moneyAccountService);
        SupplierLedgerRepository supplierLedger = mock(SupplierLedgerRepository.class);
        when(supplierLedger.calculateBalance(any())).thenReturn(BigDecimal.ZERO);
        service = new SupplierServiceImpl(supplierRepository, mock(SupplierMapper.class), purchaseOrderRepository,
                supplierLedger, ledgerService, securityService, moneyAccountService, poPayments);
        supplier = new Supplier();
        supplier.setId(UUID.randomUUID());
        supplier.setName("Acme");
        when(supplierRepository.findById(supplier.getId())).thenReturn(Optional.of(supplier));
        when(supplierRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(purchaseOrderRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(ledgerService.getSupplierBalance(any())).thenReturn(BigDecimal.ZERO);
    }

    private PurchaseOrder unpaidPo(String number, String total) {
        PurchaseOrder po = new PurchaseOrder();
        po.setId(UUID.randomUUID());
        po.setPoNumber(number);
        po.setSupplier(supplier);
        po.setTotalAmount(new BigDecimal(total));
        po.setPaidAmount(BigDecimal.ZERO);
        po.setOutstandingBalance(new BigDecimal(total));
        po.setPaymentStatus(PurchasePaymentStatus.UNPAID);
        when(purchaseOrderRepository.findByIdWithItemsLocked(po.getId())).thenReturn(Optional.of(po));
        return po;
    }

    private void listUnpaid(PurchaseOrder... pos) {
        when(purchaseOrderRepository.findBySupplierIdAndPaymentStatusInOrderByReceivedAtAsc(eq(supplier.getId()), any()))
                .thenReturn(List.of(pos));
    }

    @Test
    void paymentCoveringTwoOrders_marksBothPaid_andBooksOneMovement() {
        PurchaseOrder a = unpaidPo("PO-A", "1000.00");
        PurchaseOrder b = unpaidPo("PO-B", "500.00");
        listUnpaid(a, b);

        SupplierPaymentResponse r = service.recordSupplierPayment(supplier.getId(), new BigDecimal("1500.00"),
                PurchasePaymentMethod.CASH, null);

        assertThat(a.getPaymentStatus()).isEqualTo(PurchasePaymentStatus.PAID);
        assertThat(b.getPaymentStatus()).isEqualTo(PurchasePaymentStatus.PAID);
        assertThat(a.getOutstandingBalance()).isEqualByComparingTo("0");
        assertThat(a.getPaidAmount()).isEqualByComparingTo("1000.00");
        assertThat(b.getPaidAmount()).isEqualByComparingTo("500.00");
        verify(moneyAccountService).recordMovement(any(), eq(new BigDecimal("1500.00")), any(), any(), any(), any(), any(), any());
    }

    @Test
    void partialPayment_oldestFirst_leavesRestPartiallyPaid() {
        PurchaseOrder a = unpaidPo("PO-A", "1000.00");
        PurchaseOrder b = unpaidPo("PO-B", "500.00");
        listUnpaid(a, b);

        service.recordSupplierPayment(supplier.getId(), new BigDecimal("1200.00"), PurchasePaymentMethod.CASH, null);

        assertThat(a.getPaymentStatus()).isEqualTo(PurchasePaymentStatus.PAID);
        assertThat(b.getPaymentStatus()).isEqualTo(PurchasePaymentStatus.PARTIALLY_PAID);
        assertThat(b.getOutstandingBalance()).isEqualByComparingTo("300.00");
    }

    @Test
    void orderSettledByConcurrentPayment_isRefusedAndNotPaidTwice() {
        PurchaseOrder a = unpaidPo("PO-A", "1000.00");
        listUnpaid(a);
        // The list was loaded while A was unpaid, but by the time we hold its lock it is already settled.
        a.setPaymentStatus(PurchasePaymentStatus.PAID);
        a.setOutstandingBalance(BigDecimal.ZERO);

        assertThatThrownBy(() -> service.recordSupplierPayment(supplier.getId(), new BigDecimal("1000.00"),
                PurchasePaymentMethod.CASH, null)).isInstanceOf(IllegalArgumentException.class);

        verify(ledgerService, never()).recordSupplierPayment(any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(moneyAccountService);
    }
}
