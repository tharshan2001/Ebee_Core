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
}
