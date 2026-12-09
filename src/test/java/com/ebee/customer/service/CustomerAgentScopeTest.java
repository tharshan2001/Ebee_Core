package com.ebee.customer.service;

import com.ebee.agent.entity.Agent;
import com.ebee.customer.dto.CustomerRequest;
import com.ebee.customer.entity.Customer;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** An agent sees and edits only customers they created or have an order with; admins see all. */
@Transactional
class CustomerAgentScopeTest extends RealDatabaseTest {

    @Autowired private CustomerService customerService;

    private void signInAs(Agent agent) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                agent.getUser().getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    private void signInAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                admin.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private CustomerRequest request(String phone) {
        CustomerRequest request = new CustomerRequest();
        request.setFirstName("Scope");
        request.setLastName("Test " + suffix);
        request.setPhoneNumber(phone);
        return request;
    }

    @Test
    void agentSeesCustomerTheyCreated_butNotAnotherAgentsCustomer() {
        Agent a = agent();
        Agent b = agent();
        String phone = nextPhone();

        signInAs(a);
        var created = customerService.createCustomer(request(phone), false);

        assertThat(customerService.getCustomerById(created.getId()).isSuccess()).isTrue();
        assertThat(customerService.getCustomerByPhone(phone).isSuccess()).isTrue();
        assertThat(customerService.searchCustomers("Test " + suffix)).hasSize(1);

        signInAs(b);
        assertThat(customerService.getCustomerById(created.getId()).isSuccess()).isFalse();
        assertThat(customerService.getCustomerByPhone(phone).isSuccess()).isFalse();
        assertThat(customerService.searchCustomers("Test " + suffix)).isEmpty();
        assertThat(customerService.searchCustomersPaginated("Test " + suffix, PageRequest.of(0, 10)).getContent()).isEmpty();
        assertThat(customerService.getAllCustomersPaginated(PageRequest.of(0, 500)).getContent())
                .extracting(r -> r.getId()).doesNotContain(created.getId());
        assertThatThrownBy(() -> customerService.updateCustomer(created.getId(), request(phone)))
                .isInstanceOf(AccessDeniedException.class);

        signInAsAdmin();
        assertThat(customerService.getCustomerById(created.getId()).isSuccess()).isTrue();
    }

    @Test
    void agentSeesCustomerOnceTheyHaveAnOrderWithThem() {
        Agent a = agent();
        Agent b = agent();
        Customer customer = customer();
        order(a, customer, "1000.00");

        signInAs(a);
        assertThat(customerService.getCustomerById(customer.getId()).isSuccess()).isTrue();

        signInAs(b);
        assertThat(customerService.getCustomerById(customer.getId()).isSuccess()).isFalse();
        order(b, customer, "500.00");
        assertThat(customerService.getCustomerById(customer.getId()).isSuccess()).isTrue();
    }

    @Test
    void adminCanHandACustomerToAnotherAgent() {
        Agent a = agent();
        Agent b = agent();
        Customer customer = customer();
        order(a, customer, "1000.00");

        signInAs(b);
        assertThat(customerService.getCustomerById(customer.getId()).isSuccess()).isFalse();

        signInAsAdmin();
        customerService.assignToAgent(customer.getId(), b.getId());

        signInAs(b);
        assertThat(customerService.getCustomerById(customer.getId()).isSuccess()).isTrue();
    }
}
