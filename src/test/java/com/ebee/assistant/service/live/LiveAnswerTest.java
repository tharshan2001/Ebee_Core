package com.ebee.assistant.service.live;

import com.ebee.assistant.service.AssistantCatalog;
import com.ebee.assistant.service.LiveAnswers;
import com.ebee.customer.dto.CustomerResponse;
import com.ebee.customer.service.CustomerService;
import com.ebee.expense.dto.ExpenseSummary;
import com.ebee.expense.service.ExpenseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LiveAnswerTest {

    private final CustomerService customers = mock(CustomerService.class);

    private static CustomerResponse customer(String name, String owes) {
        CustomerResponse c = mock(CustomerResponse.class);
        when(c.getId()).thenReturn(UUID.randomUUID());
        when(c.getFirstName()).thenReturn(name);
        when(c.getOutstandingBalance()).thenReturn(new BigDecimal(owes));
        return c;
    }

    @Test
    void totalsEveryCustomerButListsOnlyTheFirstFew() {
        List<CustomerResponse> owing = IntStream.range(0, 10).mapToObj(i -> customer("Shop" + i, "1000")).toList();
        when(customers.getCustomersWithDues()).thenReturn(owing);

        LiveAnswer.Result result = new CustomersOwingAnswer(customers).answer("");

        assertThat(result.summary()).contains("10 customers owe us LKR 10,000.00").contains("first 8");
        assertThat(result.rows()).hasSize(8);
        assertThat(result.rows().get(0).route()).startsWith("/customers/");
    }

    @Test
    void saysSoWhenThereIsNothing() {
        ExpenseService expenses = mock(ExpenseService.class);
        when(expenses.getSummary()).thenReturn(new ExpenseSummary(0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));

        assertThat(new ExpensesWaitingAnswer(expenses).answer("").summary()).startsWith("No expense is waiting");
        assertThat(new CustomersOwingAnswer(customers).answer("").summary()).startsWith("No customer owes");
    }

    @Test
    void doesNotSearchWithoutAPhoneNumber() {
        assertThat(new CustomerByPhoneAnswer(customers).answer("find a customer").rows()).isEmpty();
        verify(customers, never()).searchCustomers(anyString());
    }

    @Test
    void readsExactValuesFromAQuestion() {
        assertThat(Identifiers.orderNumber("status of colombo-a-20261203-012 please")).contains("COLOMBO-A-20261203-012");
        assertThat(Identifiers.orderNumber("NUWARA_ELIYA-D-20261203-001")).isPresent();
        assertThat(Identifiers.phone("who is 077 123 4567?")).contains("0771234567");
        assertThat(Identifiers.phone("+94771234567")).contains("+94771234567");
        assertThat(Identifiers.phone("order COLOMBO-A-20261203-012")).isEmpty();
        assertThat(Identifiers.phone("we sold 500 kg")).isEmpty();
        assertThat(Identifiers.period("sales last week")).isEqualTo("last_week");
        assertThat(Identifiers.period("how are sales")).isEqualTo("this_month");
    }

    @Test
    void startupFailsIfAnAnswerHasNoCode() {
        assertThatThrownBy(() -> new LiveAnswers(List.of(), new AssistantCatalog(new ObjectMapper())))
                .isInstanceOf(IllegalStateException.class);
    }
}
