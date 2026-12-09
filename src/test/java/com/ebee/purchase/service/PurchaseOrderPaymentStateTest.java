package com.ebee.purchase.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.common.security.SecurityService;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.purchase.dto.RecordPaymentRequest;
import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.enums.PurchaseOrderStatus;
import com.ebee.purchase.enums.PurchasePaymentStatus;
import com.ebee.purchase.repository.PurchaseOrderRepository;
import com.ebee.supplier.repository.SupplierRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Payment state must follow the order's value: edits, cancellations and returns can no longer leave it stale. */
class PurchaseOrderPaymentStateTest {

    private final PurchaseOrderRepository repo = mock(PurchaseOrderRepository.class);
    private final PurchaseOrderPaymentService service = new PurchaseOrderPaymentService(
            repo, mock(SupplierRepository.class), mock(LedgerService.class),
            mock(SecurityService.class), mock(MoneyAccountService.class));

    private PurchaseOrder order(String total, String paid, PurchaseOrderStatus status) {
        PurchaseOrder po = new PurchaseOrder();
        po.setId(UUID.randomUUID());
        po.setPoNumber("PO-1");
        po.setStatus(status);
        po.setTotalAmount(new BigDecimal(total));
        po.setPaidAmount(new BigDecimal(paid));
        po.setReturnedAmount(BigDecimal.ZERO);
        return po;
    }

    @Test
    void raisingTheTotalAfterFullPaymentLeavesTheDifferenceOwed() {
        PurchaseOrder po = order("15000.00", "10000.00", PurchaseOrderStatus.ORDERED);
        service.refreshPaymentState(po);
        assertThat(po.getOutstandingBalance()).isEqualByComparingTo("5000.00");
        assertThat(po.getPaymentStatus()).isEqualTo(PurchasePaymentStatus.PARTIALLY_PAID);
    }

    @Test
    void cancellingAnUnpaidOrderClearsWhatWasOwed() {
        PurchaseOrder po = order("10000.00", "0", PurchaseOrderStatus.CANCELLED);
        service.refreshPaymentState(po);
        assertThat(po.getOutstandingBalance()).isEqualByComparingTo("0");
    }

    @Test
    void cancellingAPaidOrderMakesEverythingPaidRefundable() {
        PurchaseOrder po = order("10000.00", "10000.00", PurchaseOrderStatus.CANCELLED);
        assertThat(service.refundableAmount(po)).isEqualByComparingTo("10000.00");
    }

    @Test
    void returnsAfterFullPaymentMakeTheReturnedValueRefundable() {
        PurchaseOrder po = order("10000.00", "10000.00", PurchaseOrderStatus.RECEIVED);
        po.setReturnedAmount(new BigDecimal("2000.00"));
        assertThat(service.refundableAmount(po)).isEqualByComparingTo("2000.00");
    }

    @Test
    void nothingIsRefundableOnAnOrderThatIsNotOverpaid() {
        PurchaseOrder po = order("10000.00", "4000.00", PurchaseOrderStatus.ORDERED);
        assertThat(service.refundableAmount(po)).isEqualByComparingTo("0");
    }

    @Test
    void aCancelledOrderCannotBePaid() {
        PurchaseOrder po = order("10000.00", "0", PurchaseOrderStatus.CANCELLED);
        when(repo.findByIdWithItemsLocked(po.getId())).thenReturn(Optional.of(po));
        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("1000"),
                com.ebee.purchase.enums.PurchasePaymentMethod.CASH, null);
        assertThatThrownBy(() -> service.recordPayment(po.getId(), request))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cancelled");
    }
}
