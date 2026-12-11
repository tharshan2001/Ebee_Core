package com.ebee.customer.service;

import com.ebee.agent.entity.Agent;
import com.ebee.common.exception.ResourceNotFoundException;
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

/** An agent sees and edits only customers they created or were assigned; admins see all. */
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
    void anOrderDoesNotMakeSomeoneElsesCustomerVisible() {
        Agent a = agent();
        Customer customer = customer();
        order(a, customer, "1000.00");

        signInAs(a);
        assertThat(customerService.getCustomerById(customer.getId()).isSuccess()).isFalse();
    }

    @Test
    void agentCanOrderOnlyForTheirOwnCustomers() {
        Agent a = agent();
        Agent b = agent();
        String phone = nextPhone();

        signInAs(a);
        var created = customerService.createCustomer(request(phone), false);
        assertThat(customerService.findByPhone(phone).getId()).isEqualTo(created.getId());

        signInAs(b);
        assertThatThrownBy(() -> customerService.findByPhone(phone))
                .isInstanceOf(ResourceNotFoundException.class);

        signInAsAdmin();
        assertThat(customerService.findByPhone(phone).getId()).isEqualTo(created.getId());
    }

    @Test
    void myCustomersListsOnlyTheSignedInAgentsOwn() {
        Agent a = agent();
        Agent b = agent();
        signInAs(a);
        var mine = customerService.createCustomer(request(nextPhone()), false);
        signInAs(b);
        customerService.createCustomer(request(nextPhone()), false);

        signInAs(a);
        assertThat(customerService.getMyCustomers(null, PageRequest.of(0, 500)).getContent())
                .extracting(r -> r.getId()).containsExactly(mine.getId());
        assertThat(customerService.getMyCustomers("Test " + suffix, PageRequest.of(0, 10)).getContent())
                .extracting(r -> r.getId()).containsExactly(mine.getId());
    }

    @Test
    void adminCanHandACustomerToAnotherAgent() {
        Agent a = agent();
        Agent b = agent();
        Customer customer = customer();

        signInAs(b);
        assertThat(customerService.getCustomerById(customer.getId()).isSuccess()).isFalse();

        signInAsAdmin();
        customerService.assignToAgent(customer.getId(), b.getId());

        signInAs(b);
        assertThat(customerService.getCustomerById(customer.getId()).isSuccess()).isTrue();
    }
}
