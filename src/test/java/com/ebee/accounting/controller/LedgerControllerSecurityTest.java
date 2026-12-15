package com.ebee.accounting.controller;

import com.ebee.accounting.service.LedgerService;
import com.ebee.auth.config.AuthPropertiesConfig;
import com.ebee.auth.security.RateLimitingService;
import com.ebee.auth.security.SecurityConfig;
import com.ebee.auth.service.IpWhitelistService;
import com.ebee.auth.service.JwtService;
import com.ebee.auth.service.UserDetailsServiceImpl;
import com.ebee.common.config.CommonPropertiesConfig;
import com.ebee.common.security.SecurityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The raw ledger POST endpoints write a ledger row with no order, payment row or money-account movement.
 * One of them was open to agents, who could clear any customer's balance with no cash received.
 */
@WebMvcTest(LedgerController.class)
@Import({SecurityConfig.class, AuthPropertiesConfig.class, CommonPropertiesConfig.class})
class LedgerControllerSecurityTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private LedgerService ledgerService;
    @MockBean private SecurityService securityService;
    @MockBean private JwtService jwtService;
    @MockBean private UserDetailsServiceImpl userDetailsService;
    @MockBean private RateLimitingService rateLimitingService;
    @MockBean private IpWhitelistService ipWhitelistService;

    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(rateLimitingService.isIpAllowed(anyString())).thenReturn(true);
        when(rateLimitingService.isReadAllowed(anyString())).thenReturn(true);
        when(ipWhitelistService.isAllowed(any(), anyString())).thenReturn(true);
        when(ledgerService.getCustomerBalance(any())).thenReturn(BigDecimal.ZERO);
        when(ledgerService.recordCustomerPayment(any(), any(), any(), any(), any()))
                .thenReturn(new com.ebee.accounting.entity.CustomerLedger());
    }

    private String[] rawPostUrls() {
        return new String[] {
                "/api/accounting/ledger/customer/" + id + "/invoice?orderId=" + id + "&amount=10",
                "/api/accounting/ledger/customer/" + id + "/payment?paymentId=" + id + "&amount=10",
                "/api/accounting/ledger/customer/" + id + "/refund?returnId=" + id + "&amount=10",
                "/api/accounting/ledger/supplier/" + id + "/invoice?purchaseOrderId=" + id + "&amount=10",
                "/api/accounting/ledger/supplier/" + id + "/payment?supplierPaymentId=" + id + "&amount=10",
        };
    }

    @Test
    @WithMockUser(roles = "AGENT")
    void agent_cannotPostRawLedgerEntries() throws Exception {
        for (String url : rawPostUrls()) {
            mockMvc.perform(post(url)).andExpect(status().isForbidden());
        }
        verify(ledgerService, never()).recordCustomerPayment(any(), any(), any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void admin_cannotPostRawLedgerEntries() throws Exception {
        for (String url : rawPostUrls()) {
            mockMvc.perform(post(url)).andExpect(status().isForbidden());
        }
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void superAdmin_canPostRawCustomerPayment() throws Exception {
        mockMvc.perform(post("/api/accounting/ledger/customer/" + id + "/payment?paymentId=" + id + "&amount=10"))
                .andExpect(status().isOk());
        verify(ledgerService).recordCustomerPayment(any(), any(), any(), any(), any());
    }
}
