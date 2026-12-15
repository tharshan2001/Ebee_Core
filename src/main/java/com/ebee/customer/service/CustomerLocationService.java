package com.ebee.customer.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.customer.dto.CustomerLocationResponse;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.repository.CustomerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CustomerLocationService {

    private final CustomerRepository customers;

    public CustomerLocationService(CustomerRepository customers) {
        this.customers = customers;
    }

    /** All empty when the customer has no address or no point on it. */
    @Transactional(readOnly = true)
    public CustomerLocationResponse of(UUID customerId) {
        Customer customer = customers.findById(customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Customer", "id", customerId));
        Address address = customer.getAddress();
        if (address == null || !address.pinned()) {
            return new CustomerLocationResponse(null, null, null, null, null);
        }
        return new CustomerLocationResponse(address.getLatitude(), address.getLongitude(),
                address.getLocationAccuracy(), address.getLocationSource(), address.getLocatedAt());
    }
}
