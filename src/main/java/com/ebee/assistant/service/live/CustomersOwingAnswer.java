package com.ebee.assistant.service.live;

import com.ebee.assistant.dto.AssistantReply;
import com.ebee.customer.dto.CustomerResponse;
import com.ebee.customer.service.CustomerService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

@Component
public class CustomersOwingAnswer implements LiveAnswer {

    private final CustomerService customerService;

    public CustomersOwingAnswer(CustomerService customerService) {
        this.customerService = customerService;
    }

    @Override
    public String id() {
        return "data-customers-owing";
    }

    @Override
    public Result answer(String question) {
        List<CustomerResponse> owing = customerService.getCustomersWithDues();
        if (owing.isEmpty()) {
            return Result.of("No customer owes us anything right now.");
        }
        BigDecimal total = owing.stream().map(CustomerResponse::getOutstandingBalance)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Result(Formats.count(owing.size(), "customer owes", "customers owe") + " us "
                + Formats.money(total) + " in total." + Formats.showing(owing),
                owing.stream().limit(Formats.MAX_ROWS).map(CustomersOwingAnswer::row).toList());
    }

    static AssistantReply.Row row(CustomerResponse customer) {
        String name = (Objects.toString(customer.getFirstName(), "") + " "
                + Objects.toString(customer.getLastName(), "")).strip();
        return new AssistantReply.Row(name, customer.getPhoneNumber(),
                Formats.money(customer.getOutstandingBalance()), "/customers/" + customer.getId());
    }
}
