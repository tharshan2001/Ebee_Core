package com.ebee.assistant.service;

import com.ebee.assistant.dto.AssistantReply;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class LookupsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "get the sutharshan complete details        | find-view     | sutharshan",
            "i wanna one customer details               | customer-view | ''",
            "show customer Nila Siva details            | customer-view | Nila Siva",
            "details of Kamal                           | find-view     | Kamal",
            "give me Lanka Foods supplier info          | supplier-view | Lanka Foods",
            "show me driver Ravi's details              | driver-view   | Ravi",
            "what are the agent Selvi details?          | agent-view    | Selvi",
            "find customer sutharshan                   | customer-view | sutharshan",
            "Fresh Curd product details                 | product-view  | Fresh Curd",
            "customer details                           | customer-view | ''",
    })
    void namesTheViewAndWhatToSearchFor(String message, String form, String query) {
        assertThat(Lookups.reply(message)).get().satisfies(reply -> {
            assertThat(reply.form()).isEqualTo(form);
            assertThat(reply.query()).isEqualTo(query);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"how do I see customer details", "show my sales today", "order details for today",
            "company details", "edit customer details", "add customer details", "details", "show customers",
            "customer details 0771234567", "tell me about yourself", "find out how much stock is left",
            "i want the details of how the new commission payout process works"})
    void leavesOtherMessagesAlone(String message) {
        assertThat(Lookups.reply(message)).isEmpty();
    }
}
