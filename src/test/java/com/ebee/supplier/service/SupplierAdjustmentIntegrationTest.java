package com.ebee.supplier.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.accounting.repository.SupplierLedgerRepository;
import com.ebee.supplier.dto.AdjustOutstandingRequest;
import com.ebee.supplier.dto.SupplierRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithMockUser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SupplierAdjustmentIntegrationTest extends AbstractIntegrationTest {

    @Autowired private SupplierService supplierService;
    @Autowired private SupplierLedgerRepository supplierLedgerRepository;

    @Test
    @WithMockUser(roles = "ADMIN")
    void addingOutstandingIncreasesWhatIsOwed() {
        UUID id = supplierService.createSupplier(new SupplierRequest("Adjust " + UUID.randomUUID(),
                null, null, null, null, null, null, null, null, null)).id();

        var response = supplierService.manualAdjustOutstanding(id,
                new AdjustOutstandingRequest(new BigDecimal("500.00"), LocalDate.now(), "Old invoice"));

        assertThat(supplierLedgerRepository.calculateBalance(id)).isEqualByComparingTo("500.00");
        assertThat(response.newOutstandingBalance()).isEqualByComparingTo("500.00");
    }
}
