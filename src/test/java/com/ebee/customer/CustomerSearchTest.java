package com.ebee.customer;

import com.ebee.customer.dto.AddressRequest;
import com.ebee.customer.dto.CustomerRequest;
import com.ebee.customer.service.CustomerService;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class CustomerSearchTest extends RealDatabaseTest {

    @Autowired private CustomerService customers;
    @Autowired private jakarta.validation.Validator validator;

    @Test
    void namesAreFoundHoweverTheyAreCapitalised() {
        AddressRequest address = new AddressRequest();
        address.setDistrict("JF");
        CustomerRequest request = new CustomerRequest();
        request.setFirstName("Anton");
        request.setLastName("Sutha" + suffix);
        request.setPhoneNumber(nextPhone());
        request.setAddress(address);
        var made = customers.createCustomer(request, false);

        assertThat(customers.searchCustomers("sutha" + suffix.toUpperCase())).extracting(c -> c.getId()).containsExactly(made.getId());
    }

    @Test
    void aCustomerIsFoundByTheirFullName() {
        AddressRequest address = new AddressRequest();
        address.setDistrict("JF");
        CustomerRequest request = new CustomerRequest();
        request.setFirstName("Nimal");
        request.setLastName("Stores" + suffix);
        request.setPhoneNumber(nextPhone());
        request.setAddress(address);
        var made = customers.createCustomer(request, false);

        assertThat(customers.searchCustomers("nimal stores" + suffix)).extracting(c -> c.getId()).containsExactly(made.getId());
    }

    @Test
    void theLastNameIsOptional() {
        AddressRequest address = new AddressRequest();
        address.setDistrict("JF");
        CustomerRequest request = new CustomerRequest();
        request.setFirstName("Solo" + suffix);
        request.setPhoneNumber(nextPhone());
        request.setAddress(address);
        assertThat(validator.validate(request)).isEmpty();

        var made = customers.createCustomer(request, false);
        assertThat(made.getLastName()).isEmpty();
        assertThat(customers.searchCustomers("solo" + suffix)).extracting(c -> c.getId()).containsExactly(made.getId());

        request.setLastName(" Silva ");
        assertThat(customers.updateCustomer(made.getId(), request).getLastName()).isEqualTo("Silva");
        request.setLastName(null);
        assertThat(customers.updateCustomer(made.getId(), request).getLastName()).isEqualTo("Silva");
        request.setLastName("");
        assertThat(customers.updateCustomer(made.getId(), request).getLastName()).isEmpty();
    }
}
