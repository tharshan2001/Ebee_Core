package com.ebee.auth;

import com.ebee.agent.entity.Agent;
import com.ebee.auth.dto.IpWhitelistRequest;
import com.ebee.auth.service.IpWhitelistService;
import com.ebee.auth.service.JwtService;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.enums.UserStatus;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who may do what, and what an account may look like. */
@AutoConfigureMockMvc
@Transactional
class SignInAndRightsTest extends RealDatabaseTest {

    private static final String GOOD = "Palmyrah-9";

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private DriverRepository driverRepository;
    @Autowired private IpWhitelistService whitelist;
    @Autowired private EntityManager entityManager;

    private MockHttpServletRequestBuilder as(User user, MockHttpServletRequestBuilder request) {
        signInAs(user);
        return request.header("Authorization", "Bearer " + jwtService.generateToken(new UsernamePasswordAuthenticationToken(
                user.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())))));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String person(String email, String password, String phone) {
        return """
                {"email":"%s","firstName":"Nila","lastName":"Rasa","role":"ADMIN"%s%s}""".formatted(email,
                password == null ? "" : ",\"password\":\"" + password + "\"",
                phone == null ? "" : ",\"phoneNumber\":\"" + phone + "\"");
    }

    @Test
    void onlyASuperAdminChangesCommissionRates() throws Exception {
        String rate = "{\"name\":\"x\",\"commissionRate\":7,\"type\":\"DEFAULT\",\"appliesTo\":\"ALL\",\"effectiveFrom\":\"2026-01-01T00:00:00\",\"isActive\":true}";
        String one = "/api/commission-configs/" + UUID.randomUUID();
        mockMvc.perform(as(admin, json(patch(one), rate))).andExpect(status().isForbidden());
        mockMvc.perform(as(admin, json(post("/api/commission-configs"), rate))).andExpect(status().isForbidden());
        mockMvc.perform(as(admin, delete(one))).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "11111", "palmyrah-9", "Palmyrah9", "Pal-9"})
    void aWeakPasswordIsRefusedForAnAdmin(String weak) throws Exception {
        User boss = signInAsNewUser(RoleType.SUPER_ADMIN);
        mockMvc.perform(as(boss, json(post("/api/users"), person("nila-" + suffix + "@ebee.test", weak, null))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(boss, json(patch("/api/users/" + admin.getId()), person(admin.getEmail(), weak, null))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void editingAnAdminKeepsThePhoneAndThePasswordThatWereNotSent() throws Exception {
        User boss = signInAsNewUser(RoleType.SUPER_ADMIN);
        admin.setPhoneNumber("0771234567");
        userRepository.saveAndFlush(admin);

        mockMvc.perform(as(boss, json(patch("/api/users/" + admin.getId()), person(admin.getEmail(), "", null))))
                .andExpect(status().isOk());

        User after = userRepository.findById(admin.getId()).orElseThrow();
        assertThat(after.getLastName()).isEqualTo("Rasa");
        assertThat(after.getPhoneNumber()).isEqualTo("0771234567");
        assertThat(after.getPassword()).isEqualTo("encoded");
    }

    @Test
    void capitalsDoNotMakeAnotherAddress() throws Exception {
        User boss = signInAsNewUser(RoleType.SUPER_ADMIN);
        String email = "nila-" + suffix + "@ebee.test";
        mockMvc.perform(as(boss, json(post("/api/users"), person("Nila-" + suffix + "@Ebee.test", GOOD, null))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.email").value(email));
        mockMvc.perform(as(boss, json(post("/api/users"), person(email.toUpperCase(), GOOD, null))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(boss, json(post("/api/drivers"), person(email.toUpperCase(), null, null))))
                .andExpect(status().isBadRequest());

        // Older accounts can still differ only in capitals: each keeps its own
        User capitals = userRepository.saveAndFlush(user(email.toUpperCase(), RoleType.AGENT));
        assertThat(userRepository.findByEmail(email.toUpperCase()).orElseThrow().getId()).isEqualTo(capitals.getId());
        assertThat(userRepository.findByEmail(email).orElseThrow().getId()).isNotEqualTo(capitals.getId());
    }

    @Test
    void signingInTakesCapitals() throws Exception {
        User agent = userRepository.saveAndFlush(user("meena-" + suffix + "@ebee.test", RoleType.AGENT));
        mockMvc.perform(json(post("/api/auth/login"), login(agent.getEmail().toUpperCase(), GOOD))).andExpect(status().isOk());
    }

    @Test
    void aDriverCannotTakeSomeoneElsesAddress() throws Exception {
        Driver driver = driver();
        mockMvc.perform(as(admin, json(patch("/api/drivers/" + driver.getId()), person(admin.getEmail().toUpperCase(), null, null))))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @CsvSource({"phoneNumber,12", "phoneNumber,99", "firstName,'   '", "email,not-an-email", "city,''"})
    void anAgentWithWrongDetailsIsRefused(String field, String value) throws Exception {
        ensureDefaultCommissionRate();
        long before = agentRepository.count();
        mockMvc.perform(newAgent(field, value)).andExpect(status().isBadRequest());
        assertThat(agentRepository.count()).isEqualTo(before);
    }

    @ParameterizedTest
    @CsvSource({"+94 77 123 4567,0771234567", "771234567,0771234567", "'',"})
    void anAgentsPhoneIsStoredInOneForm(String typed, String stored) throws Exception {
        ensureDefaultCommissionRate();
        mockMvc.perform(newAgent("phoneNumber", typed)).andExpect(status().isCreated());
        assertThat(userRepository.findByEmail("arul-" + suffix + "@ebee.test").orElseThrow().getPhoneNumber()).isEqualTo(stored);
    }

    @Test
    void editingAnAgentChecksThePhoneToo() throws Exception {
        Agent agent = agent();
        mockMvc.perform(edit(agent, "12")).andExpect(status().isBadRequest());
        mockMvc.perform(edit(agent, "0771234567")).andExpect(status().isOk());
        assertThat(agentRepository.findById(agent.getId()).orElseThrow().getPhoneNumber()).isEqualTo("0771234567");
    }

    @Test
    void aBlockedPersonIsToldSoOnceThePasswordIsRight() throws Exception {
        User agent = user("fathima-" + suffix + "@ebee.test", RoleType.AGENT);
        agent.setIsActive(false);
        userRepository.saveAndFlush(agent);
        mockMvc.perform(json(post("/api/auth/login"), login(agent.getEmail(), GOOD)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value("Account is not active"));
        mockMvc.perform(json(post("/api/auth/login"), login(agent.getEmail(), "wrong")))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"my house", "abc", "999.1.1.1", "10.0.0", "10.0.0.0/33", "10.0.0.1,abc", "::zz", "10.0.0.1,"})
    void theOfficeListTakesNoTextThatIsNotAnAddress(String text) {
        assertThatThrownBy(() -> whitelist.addEntry(entry(text))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("isn't an IP address");
    }

    @ParameterizedTest
    @ValueSource(strings = {"203.94.72.10", "203.94.72.0/24", "203.94.72.10, 10.0.0.1", "2402:4000::1", "::1", "::ffff:10.0.0.1"})
    void theOfficeListTakesAddresses(String text) {
        assertThat(whitelist.addEntry(entry(text)).getId()).isNotNull();
    }

    @Test
    void aDriversNameCannotBeEmptied() throws Exception {
        Driver driver = driver();
        for (String name : List.of("", "   ")) {
            mockMvc.perform(as(driver.getUser(), json(patch("/api/driver/profile"), "{\"firstName\":\"" + name + "\"}")))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(as(driver.getUser(), json(patch("/api/driver/profile"), "{\"lastName\":\"Kumar\"}")))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(driver.getUser().getId()).orElseThrow().getFirstName()).isEqualTo("Ravi");
    }

    @Test
    void signingOutForgetsTheDriversPhone() throws Exception {
        Driver driver = driver();
        driver.setFcmToken("phone-" + suffix);
        driverRepository.saveAndFlush(driver);
        mockMvc.perform(as(driver.getUser(), post("/api/auth/logout"))).andExpect(status().isOk());
        entityManager.clear();
        assertThat(driverRepository.findById(driver.getId()).orElseThrow().getFcmToken()).isNull();
    }

    private IpWhitelistRequest entry(String text) {
        IpWhitelistRequest request = new IpWhitelistRequest();
        request.setUserId(admin.getId());
        request.setIpAddress(text);
        return request;
    }

    private String login(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private User user(String email, RoleType role) {
        return User.builder().email(email).password(passwordEncoder.encode(GOOD)).firstName("Ravi").lastName("Test")
                .role(role).isActive(true).status(UserStatus.ACTIVE).mustChangePassword(false).build();
    }

    private Driver driver() {
        User user = userRepository.save(user("ravi-" + UUID.randomUUID() + "@ebee.test", RoleType.DRIVER));
        return driverRepository.saveAndFlush(Driver.builder().user(user).build());
    }

    private MockHttpServletRequestBuilder newAgent(String field, String value) {
        var details = new java.util.LinkedHashMap<>(java.util.Map.of("email", "arul-" + suffix + "@ebee.test",
                "firstName", "Arul", "lastName", "Test", "addressLine1", "Main Street", "city", "Mannar", "district", "Mannar"));
        details.put(field, value);
        MockHttpServletRequestBuilder request = multipart("/api/agents");
        details.forEach((name, text) -> request.param(name, text));
        return as(admin, request);
    }

    private MockHttpServletRequestBuilder edit(Agent agent, String phone) {
        MockHttpServletRequestBuilder request = multipart(org.springframework.http.HttpMethod.PATCH, "/api/agents/" + agent.getId());
        return as(admin, request.param("agentCode", agent.getAgentCode()).param("addressLine1", "Main Street")
                .param("city", "Mannar").param("district", "Mannar").param("phoneNumber", phone));
    }
}
