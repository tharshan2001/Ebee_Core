package com.ebee.assistant.controller;

import com.ebee.assistant.dto.AssistantHomeResponse;
import com.ebee.assistant.service.AssistantService;
import com.ebee.auth.config.AuthPropertiesConfig;
import com.ebee.auth.security.RateLimitingService;
import com.ebee.auth.security.SecurityConfig;
import com.ebee.auth.service.IpWhitelistService;
import com.ebee.auth.service.JwtService;
import com.ebee.auth.service.UserDetailsServiceImpl;
import com.ebee.common.config.CommonPropertiesConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({AssistantController.class, AssistantActionController.class})
@Import({SecurityConfig.class, AuthPropertiesConfig.class, CommonPropertiesConfig.class})
class AssistantControllerSecurityTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private AssistantService assistantService;
    @MockBean private com.ebee.assistant.service.PurchaseActionService purchaseActionService;
    @MockBean private JwtService jwtService;
    @MockBean private UserDetailsServiceImpl userDetailsService;
    @MockBean private RateLimitingService rateLimitingService;
    @MockBean private IpWhitelistService ipWhitelistService;

    @BeforeEach
    void setUp() {
        when(rateLimitingService.isIpAllowed(anyString())).thenReturn(true);
        when(ipWhitelistService.isAllowed(any(), anyString())).thenReturn(true);
        when(assistantService.home()).thenReturn(new AssistantHomeResponse(true, List.of()));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanUseIt() throws Exception {
        mockMvc.perform(get("/api/assistant")).andExpect(status().isOk());
        mockMvc.perform(ask("{\"text\":\"orders\"}")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void superAdminCanUseIt() throws Exception {
        mockMvc.perform(get("/api/assistant")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    void agentIsRefused() throws Exception {
        mockMvc.perform(get("/api/assistant")).andExpect(status().isForbidden());
        mockMvc.perform(ask("{\"text\":\"orders\"}")).andExpect(status().isForbidden());
        verifyNoInteractions(assistantService);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    void agentCannotPrepareOrApprove() throws Exception {
        mockMvc.perform(post("/api/assistant/actions/" + java.util.UUID.randomUUID() + "/approve"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/assistant/actions/purchase").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"00000000-0000-0000-0000-000000000001\",\"productId\":\"00000000-0000-0000-0000-000000000002\",\"quantity\":1,\"unitPrice\":1}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(purchaseActionService);
    }

    @Test
    @WithMockUser(roles = "DRIVER")
    void driverIsRefused() throws Exception {
        mockMvc.perform(get("/api/assistant")).andExpect(status().isForbidden());
    }

    @Test
    void signedOutIsRefused() throws Exception {
        mockMvc.perform(get("/api/assistant")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void overlongQuestionIsRejected() throws Exception {
        mockMvc.perform(ask("{\"text\":\"" + "a".repeat(301) + "\"}")).andExpect(status().isBadRequest());
    }

    private static org.springframework.test.web.servlet.RequestBuilder ask(String body) {
        return post("/api/assistant/ask").contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
