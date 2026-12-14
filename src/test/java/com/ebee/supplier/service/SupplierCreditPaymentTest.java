package com.ebee.supplier.service;

import com.ebee.accounting.repository.SupplierLedgerRepository;
import com.ebee.accounting.service.LedgerService;
import com.ebee.common.security.SecurityService;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.purchase.repository.PurchaseOrderRepository;
import com.ebee.purchase.service.PurchaseOrderPaymentService;
import com.ebee.supplier.mapper.SupplierMapper;
import com.ebee.supplier.repository.SupplierRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class SupplierCreditPaymentTest {

    @Test
    void creditIsNotAWayOfPayingASupplier() {
        LedgerService ledger = mock(LedgerService.class);
        MoneyAccountService money = mock(MoneyAccountService.class);
        SupplierServiceImpl service = new SupplierServiceImpl(mock(SupplierRepository.class), mock(SupplierMapper.class),
                mock(PurchaseOrderRepository.class), mock(SupplierLedgerRepository.class), ledger,
                mock(SecurityService.class), money, mock(PurchaseOrderPaymentService.class));

        assertThatThrownBy(() -> service.recordSupplierPayment(UUID.randomUUID(), new BigDecimal("100.00"),
                PurchasePaymentMethod.CREDIT, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Credit");
        verifyNoInteractions(ledger, money);
    }
}
