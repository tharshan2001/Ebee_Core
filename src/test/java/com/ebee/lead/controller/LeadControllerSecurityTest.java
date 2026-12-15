package com.ebee.lead.controller;

import com.ebee.auth.config.AuthPropertiesConfig;
import com.ebee.auth.security.RateLimitingService;
import com.ebee.auth.security.SecurityConfig;
import com.ebee.auth.service.IpWhitelistService;
import com.ebee.auth.service.JwtService;
import com.ebee.auth.service.UserDetailsServiceImpl;
import com.ebee.common.config.CommonPropertiesConfig;
import com.ebee.lead.service.LeadService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Leads hold customer contact details: only admins list them all; agents are limited to their own in the service. */
@WebMvcTest(LeadController.class)
@Import({SecurityConfig.class, AuthPropertiesConfig.class, CommonPropertiesConfig.class})
class LeadControllerSecurityTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private LeadService leadService;
    @MockBean private JwtService jwtService;
    @MockBean private UserDetailsServiceImpl userDetailsService;
    @MockBean private RateLimitingService rateLimitingService;
    @MockBean private IpWhitelistService ipWhitelistService;

    @BeforeEach
    void setUp() {
        when(rateLimitingService.isIpAllowed(anyString())).thenReturn(true);
        when(rateLimitingService.isReadAllowed(anyString())).thenReturn(true);
        when(ipWhitelistService.isAllowed(any(), anyString())).thenReturn(true);
        when(leadService.getAllLeads()).thenReturn(List.of());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanListEveryLead() throws Exception {
        mockMvc.perform(get("/api/leads")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    void agentCannotListEveryLead() throws Exception {
        mockMvc.perform(get("/api/leads")).andExpect(status().isForbidden());
        verifyNoInteractions(leadService);
    }

    @Test
    @WithMockUser(roles = {"DRIVER"})
    void driverCannotTouchLeadsAtAll() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(get("/api/leads/" + id)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/leads/agent/" + id)).andExpect(status().isForbidden());
        mockMvc.perform(put("/api/leads/" + id + "/convert").param("orderId", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(leadService);
    }
}
