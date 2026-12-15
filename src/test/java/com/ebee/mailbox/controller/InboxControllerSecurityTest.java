package com.ebee.mailbox.controller;

import com.ebee.auth.config.AuthPropertiesConfig;
import com.ebee.auth.security.RateLimitingService;
import com.ebee.auth.security.SecurityConfig;
import com.ebee.auth.service.IpWhitelistService;
import com.ebee.auth.service.JwtService;
import com.ebee.auth.service.UserDetailsServiceImpl;
import com.ebee.common.config.CommonPropertiesConfig;
import com.ebee.mailbox.service.InboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Company mail is for admins only. */
@WebMvcTest(InboxController.class)
@Import({SecurityConfig.class, AuthPropertiesConfig.class, CommonPropertiesConfig.class})
class InboxControllerSecurityTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private InboxService inboxService;
    @MockBean private JwtService jwtService;
    @MockBean private UserDetailsServiceImpl userDetailsService;
    @MockBean private RateLimitingService rateLimitingService;
    @MockBean private IpWhitelistService ipWhitelistService;

    @BeforeEach
    void setUp() {
        when(rateLimitingService.isIpAllowed(anyString())).thenReturn(true);
        when(rateLimitingService.isReadAllowed(anyString())).thenReturn(true);
        when(ipWhitelistService.isAllowed(any(), anyString())).thenReturn(true);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void admin_canReadTheInbox() throws Exception {
        mockMvc.perform(get("/api/inbox")).andExpect(status().isOk());
        mockMvc.perform(get("/api/inbox/1")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    void agent_cannotReadTheInbox() throws Exception {
        mockMvc.perform(get("/api/inbox")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/inbox/1")).andExpect(status().isForbidden());
        verifyNoInteractions(inboxService);
    }

    @Test
    void signedOut_cannotReadTheInbox() throws Exception {
        mockMvc.perform(get("/api/inbox")).andExpect(status().isUnauthorized());
    }
}
