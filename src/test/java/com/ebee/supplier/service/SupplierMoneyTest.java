package com.ebee.supplier.service;

import com.ebee.accounting.repository.SupplierLedgerRepository;
import com.ebee.accounting.service.LedgerService;
import com.ebee.common.security.SecurityService;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.entity.PurchaseOrderItem;
import com.ebee.purchase.enums.PurchaseOrderStatus;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SupplierMoneyTest {

    private final SupplierRepository supplierRepository = mock(SupplierRepository.class);
    private final PurchaseOrderRepository purchaseOrderRepository = mock(PurchaseOrderRepository.class);
    private final SupplierLedgerRepository supplierLedgerRepository = mock(SupplierLedgerRepository.class);
    private final LedgerService ledgerService = mock(LedgerService.class);
    private final MoneyAccountService moneyAccountService = mock(MoneyAccountService.class);
    private final SecurityService securityService = mock(SecurityService.class);

    private SupplierServiceImpl service;
    private final Supplier supplier = new Supplier();

    @BeforeEach
    void setUp() {
        service = new SupplierServiceImpl(supplierRepository, mock(SupplierMapper.class), purchaseOrderRepository,
                supplierLedgerRepository, ledgerService, securityService, moneyAccountService,
                new PurchaseOrderPaymentService(purchaseOrderRepository, supplierRepository, ledgerService,
                        securityService, moneyAccountService));
        supplier.setId(UUID.randomUUID());
        supplier.setName("Acme");
        when(supplierRepository.findById(supplier.getId())).thenReturn(Optional.of(supplier));
        when(supplierRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        owed("0.00");
    }

    /** What the ledger says is owed, however the service asks for it. */
    private void owed(String amount) {
        when(supplierLedgerRepository.calculateBalance(supplier.getId())).thenReturn(new BigDecimal(amount));
        when(ledgerService.getSupplierBalance(supplier.getId())).thenReturn(new BigDecimal(amount));
    }

    private SupplierPaymentResponse pay(String amount) {
        return service.recordSupplierPayment(supplier.getId(), new BigDecimal(amount), PurchasePaymentMethod.CASH, null);
    }

    private PurchaseOrder po(PurchaseOrderStatus status, String total, String paid, String received) {
        PurchaseOrderItem item = new PurchaseOrderItem();
        item.setQuantity(new BigDecimal("10"));
        item.setUnitPrice(new BigDecimal("100.00"));
        item.setReceivedQuantity(new BigDecimal(received));
        PurchaseOrder po = new PurchaseOrder();
        po.setId(UUID.randomUUID());
        po.setPoNumber("PO-" + status);
        po.setSupplier(supplier);
        po.setStatus(status);
        po.setItems(new ArrayList<>(List.of(item)));
        po.setTotalAmount(new BigDecimal(total));
        po.setPaidAmount(new BigDecimal(paid));
        po.setOutstandingBalance(new BigDecimal(total).subtract(new BigDecimal(paid)));
        po.setPaymentStatus(PurchasePaymentStatus.UNPAID);
        return po;
    }

    private void listUnpaid(PurchaseOrder... pos) {
        when(purchaseOrderRepository.findBySupplierIdAndPaymentStatusInOrderByReceivedAtAsc(eq(supplier.getId()), any()))
                .thenReturn(List.of(pos));
    }

    @Test
    void aNegativePaymentIsRefused() {
        assertThatThrownBy(() -> pay("-500.00")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(ledgerService, moneyAccountService);
    }

    @Test
    void payingAnAmountAddedByHandReportsWhatWasPaid() {
        owed("300.00");

        assertThat(pay("300.00").amountPaid()).isEqualByComparingTo("300.00");
    }

    @Test
    void morethanIsOwedIsRefusedRatherThanDropped() {
        owed("300.00");

        assertThatThrownBy(() -> pay("500.00")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(moneyAccountService);
    }

    @Test
    void theOutstandingListShowsOnlyWhatHasArrivedAndIsUnpaid() {
        listUnpaid(po(PurchaseOrderStatus.PARTIALLY_RECEIVED, "1000.00", "100.00", "4"),
                po(PurchaseOrderStatus.ORDERED, "1000.00", "0.00", "0"));

        var response = service.getSupplierOutstandingOrders(supplier.getId());

        assertThat(response.totalOutstanding()).isEqualByComparingTo("300.00");
        assertThat(response.orders()).hasSize(1);
        assertThat(response.orders().get(0).outstandingBalance()).isEqualByComparingTo("300.00");
    }

    @Test
    void aDeactivatedSupplierCanBeTurnedBackOn() {
        service.deactivateSupplier(supplier.getId());
        assertThat(supplier.isActive()).isFalse();

        service.activateSupplier(supplier.getId());
        assertThat(supplier.isActive()).isTrue();
    }
}
