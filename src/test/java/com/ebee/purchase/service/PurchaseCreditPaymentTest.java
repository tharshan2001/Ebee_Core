package com.ebee.purchase.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.common.security.SecurityService;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.purchase.dto.RecordPaymentRequest;
import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.purchase.repository.PurchaseOrderRepository;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.repository.SupplierRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PurchaseCreditPaymentTest {

    private final PurchaseOrderRepository orders = mock(PurchaseOrderRepository.class);
    private final SupplierRepository suppliers = mock(SupplierRepository.class);
    private final LedgerService ledger = mock(LedgerService.class);
    private final MoneyAccountService money = mock(MoneyAccountService.class);
    private final PurchaseOrderPaymentService service =
            new PurchaseOrderPaymentService(orders, suppliers, ledger, mock(SecurityService.class), money);

    private PurchaseOrder order() {
        Supplier supplier = new Supplier();
        supplier.setId(UUID.randomUUID());
        PurchaseOrder order = new PurchaseOrder();
        order.setId(UUID.randomUUID());
        order.setPoNumber("PO-1");
        order.setSupplier(supplier);
        order.setTotalAmount(new BigDecimal("1000.00"));
        order.setOutstandingBalance(new BigDecimal("1000.00"));
        when(ledger.getSupplierBalance(any())).thenReturn(BigDecimal.ZERO);
        when(orders.findByIdWithItemsLocked(order.getId())).thenReturn(Optional.of(order));
        return order;
    }

    @Test
    void creditIsNotAWayOfPaying() {
        PurchaseOrder order = order();

        assertThatThrownBy(() -> service.recordPayment(order.getId(),
                new RecordPaymentRequest(new BigDecimal("100.00"), PurchasePaymentMethod.CREDIT)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(money, ledger);
    }

    @Test
    void moneyPaidOnACreditOrderLeavesTheAccountItWasPaidFrom() {
        PurchaseOrder order = order();

        service.initPayment(order, PurchasePaymentMethod.CREDIT, new BigDecimal("100.00"), PurchasePaymentMethod.BANK_TRANSFER);

        verify(money).recordMovement(any(), eq(new BigDecimal("100.00")), eq("BANK_TRANSFER"), any(), any(), any(), any(), any());
    }
}
