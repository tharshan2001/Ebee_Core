package com.ebee.auth.controller;

import com.ebee.agent.entity.Agent;
import com.ebee.auth.service.JwtService;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sign-out against the real database. Deliberately not {@code @Transactional}: a test-managed
 * transaction would hide a service method that forgot to open its own.
 */
@AutoConfigureMockMvc
class LogoutDatabaseTest extends RealDatabaseTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;

    private Agent agent;

    @AfterEach
    void removeWhatWasCommitted() {
        if (agent != null) {
            agentRepository.deleteById(agent.getId());
            userRepository.deleteById(agent.getUser().getId());
        }
        userRepository.delete(admin);
    }

    @Test
    void logoutEndsTheSessionAndForgetsThePhone() throws Exception {
        agent = agent();
        agent.setFcmToken("phone-" + suffix);
        agentRepository.save(agent);
        User user = userRepository.findById(agent.getUser().getId()).orElseThrow();
        user.setRefreshTokenHash("session-" + suffix);
        userRepository.save(user);

        String jwt = jwtService.generateToken(new UsernamePasswordAuthenticationToken(
                user.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        mockMvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk());

        assertThat(userRepository.findById(user.getId()).orElseThrow().getRefreshTokenHash()).isNull();
        assertThat(agentRepository.findById(agent.getId()).orElseThrow().getFcmToken()).isNull();
    }
}
