package com.ebee.agent.controller;

import com.ebee.agent.entity.Agent;
import com.ebee.auth.service.JwtService;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.payout.entity.Payout;
import com.ebee.payout.enums.PayoutStatus;
import com.ebee.payout.repository.PayoutRepository;
import com.ebee.support.RealDatabaseTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The endpoints the agent app uses: each agent gets their own records and nobody else's. */
@Transactional
@AutoConfigureMockMvc
class AgentAppEndpointsTest extends RealDatabaseTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private PayoutRepository payoutRepository;
    @Autowired private CommissionRepository commissionRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private JwtService jwtService;

    private static RequestPostProcessor as(Agent agent) {
        return user(agent.getUser().getEmail()).roles("AGENT");
    }

    private Payout payout(Agent agent, String amount) {
        return payoutRepository.save(Payout.builder()
                .agentId(agent.getId())
                .agentName("Test Agent")
                .totalAmount(new BigDecimal(amount))
                .commissionIds(new ArrayList<>(List.of()))
                .status(PayoutStatus.PENDING)
                .build());
    }

    private void commission(Agent agent, String amount) {
        commissionRepository.save(Commission.builder()
                .agent(agent)
                .order(order(agent, customer(), "1000.00"))
                .orderAmount(new BigDecimal("1000.00"))
                .commissionRate(new BigDecimal("7.5"))
                .commissionAmount(new BigDecimal(amount))
                .build());
    }

    private String token(Agent agent) {
        entityManager.flush();
        return (String) entityManager.createNativeQuery("SELECT fcm_token FROM agents WHERE id = :id")
                .setParameter("id", agent.getId())
                .getSingleResult();
    }

    @Test
    void agentReadsOwnRecord() throws Exception {
        Agent a = agent();
        agent();

        mockMvc.perform(get("/api/agents/me").with(as(a)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(a.getId().toString()))
                .andExpect(jsonPath("$.data.agentCode").value(a.getAgentCode()));
        mockMvc.perform(get("/api/agents/" + a.getId()).with(as(a)))
                .andExpect(status().isForbidden());
    }

    @Test
    void agentListsOnlyOwnPayouts() throws Exception {
        Agent a = agent();
        Agent b = agent();
        Payout mine = payout(a, "100.00");
        payout(b, "200.00");

        mockMvc.perform(get("/api/payouts/my").with(as(a)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(mine.getId().toString()));
    }

    @Test
    void agentPagesThroughOwnOrdersAndCommissionsOnly() throws Exception {
        Agent a = agent();
        Agent b = agent();
        commission(a, "10.00");
        commission(a, "20.00");
        commission(a, "30.00");
        commission(b, "40.00");

        mockMvc.perform(get("/api/orders/my/paginated?size=2").with(as(a)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.totalElements").value(3));
        mockMvc.perform(get("/api/commissions/my/paginated?size=2&page=1&sort=commissionAmount,asc").with(as(a)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].commissionAmount").value(30.0))
                .andExpect(jsonPath("$.data.totalElements").value(3));
    }

    @Test
    void aPhonesTokenFollowsWhoeverSignedInLast() throws Exception {
        Agent a = agent();
        Agent b = agent();
        String body = "{\"fcmToken\":\"phone-" + suffix + "\"}";

        mockMvc.perform(post("/api/agents/me/device-token").with(as(a))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        assertThat(token(a)).isEqualTo("phone-" + suffix);

        mockMvc.perform(post("/api/agents/me/device-token").with(as(b))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        assertThat(token(a)).isNull();
        assertThat(token(b)).isEqualTo("phone-" + suffix);

        // Logout reads who is leaving from the bearer token itself.
        String jwt = jwtService.generateToken(new UsernamePasswordAuthenticationToken(
                b.getUser().getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        mockMvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk());
        assertThat(token(b)).isNull();
    }
}
