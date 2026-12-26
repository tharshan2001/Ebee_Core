package com.ebee.auth.controller;

import com.ebee.agent.entity.Agent;
import com.ebee.agent.service.AgentService;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.enums.UserStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Each device keeps its own session. Runs over HTTP and the real database, and not {@code @Transactional}:
 * simultaneous renewals have to be separate transactions.
 */
@AutoConfigureMockMvc
class DeviceSessionTest extends RealDatabaseTest {

    private static final String PASSWORD = "Session!Test123";

    @Autowired private MockMvc mockMvc;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AgentService agentService;
    @Autowired private JdbcTemplate jdbc;
    @MockBean private com.ebee.auth.security.RateLimitingService rateLimitingService;
    private final ObjectMapper json = new ObjectMapper();

    private Agent agent;
    private User user;
    private User driver;

    private record Device(String access, String refresh, JsonNode body) { }

    @BeforeEach
    void setUpAgent() {
        when(rateLimitingService.isIpAllowed(anyString())).thenReturn(true);
        when(rateLimitingService.isReadAllowed(anyString())).thenReturn(true);
        when(rateLimitingService.isLoginAllowed(any())).thenReturn(true);
        agent = agent();
        user = agent.getUser();
        user.setPassword(passwordEncoder.encode(PASSWORD));
        user.setLoginAlertsEnabled(false);
        user = userRepository.save(user);
    }

    @AfterEach
    void removeWhatWasCommitted() {
        agentRepository.deleteById(agent.getId());
        userRepository.deleteById(user.getId());
        if (driver != null) userRepository.deleteById(driver.getId());
        userRepository.delete(admin);
    }

    private MockHttpServletResponse send(String path, String body, String access, String refresh) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON);
        if (body != null) request.content(body);
        if (access != null) request.header("Authorization", "Bearer " + access);
        if (refresh != null) request.cookie(new Cookie("refresh_token", refresh));
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private Device device(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        JsonNode data = json.readTree(response.getContentAsString()).get("data");
        return new Device(data.get("token").asText(), response.getCookie("refresh_token").getValue(), data);
    }

    private Device signIn() throws Exception {
        return signIn(user.getEmail());
    }

    private Device signIn(String email) throws Exception {
        return device(send("/api/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}", null, null));
    }

    private int renewStatus(String refresh) throws Exception {
        return send("/api/auth/refresh", null, null, refresh).getStatus();
    }

    private Device renew(Device device) throws Exception {
        return device(send("/api/auth/refresh", null, null, device.refresh()));
    }

    /** As if the replaced tokens' last minute were over. */
    private void aMinutePasses() {
        jdbc.update("UPDATE refresh_tokens SET expires_at = expires_at - INTERVAL '61 seconds' WHERE user_id = ?", user.getId());
    }

    @Test
    void signingInOnASecondDeviceKeepsTheFirst() throws Exception {
        Device office = signIn();
        Device home = signIn();

        office = renew(renew(office));
        home = renew(home);

        assertThat(renewStatus(office.refresh())).isEqualTo(200);
        assertThat(renewStatus(home.refresh())).isEqualTo(200);
    }

    @Test
    void signingOutEndsOnlyThatDevice() throws Exception {
        Device office = signIn();
        Device home = signIn();
        // Still the same session after renewing
        office = renew(office);

        assertThat(send("/api/auth/logout", null, office.access(), null).getStatus()).isEqualTo(200);

        assertThat(renewStatus(office.refresh())).isEqualTo(403);
        assertThat(renewStatus(home.refresh())).isEqualTo(200);
    }

    @Test
    void aReplacedTokenWorksForAMinuteAndNoLonger() throws Exception {
        Device first = signIn();
        Device second = renew(first);

        assertThat(renewStatus(first.refresh())).isEqualTo(200);
        aMinutePasses();
        assertThat(renewStatus(first.refresh())).isEqualTo(403);
        assertThat(renewStatus(second.refresh())).isEqualTo(200);
    }

    @Test
    void tabsRenewingAtTheSameMomentAllStaySignedIn() throws Exception {
        Device device = signIn();
        try (var pool = Executors.newFixedThreadPool(5)) {
            Callable<Device> tab = () -> renew(device);
            for (var renewed : pool.invokeAll(List.of(tab, tab, tab, tab, tab))) {
                assertThat(renewStatus(renewed.get().refresh())).isEqualTo(200);
            }
        }
    }

    @Test
    void changingThePasswordEndsEveryDevice() throws Exception {
        Device office = signIn();
        Device home = signIn();
        Device renewed = renew(home);

        assertThat(send("/api/auth/change-password",
                "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"Another!Pass456\"}", office.access(), null)
                .getStatus()).isEqualTo(200);

        for (Device device : List.of(office, home, renewed)) {
            assertThat(renewStatus(device.refresh())).isEqualTo(403);
        }
    }

    private int meStatus(String access) throws Exception {
        // Only the token may sign this in, not the admin who set the test up.
        org.springframework.security.test.context.TestSecurityContextHolder.clearContext();
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/users/me")
                .header("Authorization", "Bearer " + access)).andReturn().getResponse().getStatus();
    }

    @Test
    void signingOutStopsTheAccessTokenAtOnce() throws Exception {
        Device office = signIn();
        Device home = signIn();
        assertThat(meStatus(office.access())).isEqualTo(200);

        send("/api/auth/logout", null, office.access(), null);

        assertThat(meStatus(office.access())).isEqualTo(401);
        assertThat(meStatus(home.access())).isEqualTo(200);
    }

    @Test
    void changingThePasswordStopsEveryAccessTokenButTheDeviceCarriesOn() throws Exception {
        Device office = signIn();
        Device stolen = new Device(office.access(), office.refresh(), office.body());

        Device after = device(send("/api/auth/change-password",
                "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"Another!Pass456\"}", office.access(), null));

        assertThat(meStatus(stolen.access())).isEqualTo(401);
        assertThat(meStatus(after.access())).isEqualTo(200);
        assertThat(renewStatus(after.refresh())).isEqualTo(200);
        assertThat(after.body().hasNonNull("refreshToken")).isFalse();
    }

    @Test
    void theOfficeResettingAnAgentsPasswordEndsEveryDevice() throws Exception {
        Device phone = signIn();

        agentService.resetPassword(agent.getId());

        assertThat(renewStatus(phone.refresh())).isEqualTo(403);
    }

    @Test
    void anotherAccountsTokenIsNoUse() throws Exception {
        assertThat(renewStatus("not-a-token")).isEqualTo(403);
        assertThat(renewStatus(signIn().access())).isEqualTo(403);
    }

    @Test
    void onlyTheDriversAppGetsTheRefreshTokenInTheAnswer() throws Exception {
        Device agentPhone = signIn();
        assertThat(agentPhone.body().path("refreshToken").asText(null)).isNull();
        assertThat(renew(agentPhone).body().path("refreshToken").asText(null)).isNull();

        driver = userRepository.save(User.builder()
                .email("driver-" + UUID.randomUUID().toString().substring(0, 8) + "@ebee.test")
                .password(passwordEncoder.encode(PASSWORD)).firstName("Test").lastName("Driver").role(RoleType.DRIVER)
                .isActive(true).status(UserStatus.ACTIVE).mustChangePassword(false).loginAlertsEnabled(false).build());
        String token = signIn(driver.getEmail()).body().get("refreshToken").asText();
        var renewed = send("/api/auth/refresh", "{\"refreshToken\":\"" + token + "\"}", null, null);
        assertThat(device(renewed).body().get("refreshToken").asText()).isNotBlank().isNotEqualTo(token);
    }
}
