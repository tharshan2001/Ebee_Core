package com.ebee.assistant.service.live;

import com.ebee.customer.dto.CustomerResponse;
import com.ebee.customer.service.CustomerService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
public class CustomerByPhoneAnswer implements LiveAnswer {

    public static final String ID = "data-customer-phone";

    private final CustomerService customerService;

    public CustomerByPhoneAnswer(CustomerService customerService) {
        this.customerService = customerService;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Result answer(String question) {
        Optional<String> phone = Identifiers.phone(question);
        if (phone.isEmpty()) {
            return Result.of("Type the customer's phone number, for example 0771234567.");
        }
        List<CustomerResponse> found = customerService.searchCustomers(phone.get());
        if (found.isEmpty()) {
            return Result.of("I found no customer with the number " + phone.get() + ".");
        }
        return new Result(Formats.count(found.size(), "customer", "customers") + " with that number. "
                + "The amount is what they owe us." + Formats.showing(found),
                found.stream().limit(Formats.MAX_ROWS).map(CustomersOwingAnswer::row).toList());
    }
}
