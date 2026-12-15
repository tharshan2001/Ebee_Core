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


import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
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
    @MockBean private com.ebee.assistant.service.MissedQuestionService missedQuestions;
    @MockBean private com.ebee.assistant.service.ActionService actionService;
    @MockBean private JwtService jwtService;
    @MockBean private UserDetailsServiceImpl userDetailsService;
    @MockBean private RateLimitingService rateLimitingService;
    @MockBean private IpWhitelistService ipWhitelistService;

    @BeforeEach
    void setUp() {
        when(rateLimitingService.isIpAllowed(anyString())).thenReturn(true);
        when(rateLimitingService.isReadAllowed(anyString())).thenReturn(true);
        when(ipWhitelistService.isAllowed(any(), anyString())).thenReturn(true);
        when(assistantService.home()).thenReturn(new AssistantHomeResponse(true));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanReportAMissedQuestion_butABlankOneIsRefused() throws Exception {
        mockMvc.perform(post("/api/assistant/misses").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"where is the diesel receipt\",\"kind\":\"CHAT\"}")).andExpect(status().isOk());
        mockMvc.perform(post("/api/assistant/misses").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\" \",\"kind\":\"CHAT\"}")).andExpect(status().isBadRequest());
        org.mockito.Mockito.verify(missedQuestions, org.mockito.Mockito.times(1)).record(any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    void agentCannotReportAMissedQuestion() throws Exception {
        mockMvc.perform(post("/api/assistant/misses").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"orders\",\"kind\":\"CHAT\"}")).andExpect(status().isForbidden());
        verifyNoInteractions(missedQuestions);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanUseIt() throws Exception {
        mockMvc.perform(get("/api/assistant")).andExpect(status().isOk());
        mockMvc.perform(ask("{\"message\":\"orders\"}")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void streamedReplyArrivesLineByLine() throws Exception {
        when(assistantService.chat(any(), any())).thenAnswer(call -> {
            java.util.function.Consumer<String> onText = call.getArgument(1);
            onText.accept("Hel");
            onText.accept("Hello");
            return com.ebee.assistant.dto.AssistantReply.say(
                    com.ebee.assistant.dto.AssistantReply.Kind.CHAT, "Hello", true, null, null);
        });

        String body = mockMvc.perform(post("/api/assistant/chat/stream").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hi\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body.lines()).hasSize(3);
        assertThat(body).startsWith("{\"text\":\"Hel\"}\n").contains("{\"reply\":");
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
        mockMvc.perform(ask("{\"message\":\"orders\"}")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/assistant/chat/stream").contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"orders\"}")).andExpect(status().isForbidden());
        verifyNoInteractions(assistantService);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    void agentCannotPrepareOrApprove() throws Exception {
        mockMvc.perform(post("/api/assistant/actions/" + java.util.UUID.randomUUID() + "/approve"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/assistant/actions/" + java.util.UUID.randomUUID() + "/reject"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(actionService);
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
        mockMvc.perform(ask("{\"message\":\"" + "a".repeat(1001) + "\"}")).andExpect(status().isBadRequest());
    }

    private static org.springframework.test.web.servlet.RequestBuilder ask(String body) {
        return post("/api/assistant/chat").contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
