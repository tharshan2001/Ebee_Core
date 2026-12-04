package com.ebee.assistant.service;

import com.ebee.assistant.dto.AssistantReply;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ChangesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "edit a product                         | product-edit",
            "Please update the supplier Lanka Foods | supplier-edit",
            "i want to change a customer's phone    | customer-edit",
            "rename category Dairy                  | category-edit",
            "edit units                             | unit-edit",
            "update location                        | location-edit",
            "delete a product                       | product-delete",
            "deactivate product                     | product-deactivate",
            "can you activate a product?            | product-activate",
            "remove the supplier                    | supplier-deactivate",
            "delete this category                   | category-delete",
            "delete unit box                        | unit-delete",
            "delete a location                      | location-edit",
    })
    void namesTheForm(String message, String form) {
        assertThat(Changes.reply(message)).get().extracting(AssistantReply::form).isEqualTo(form);
    }

    @ParameterizedTest
    @ValueSource(strings = {"delete a customer", "deactivate customer", "delete an expense", "edit expense",
            "activate a supplier"})
    void saysSoWhereEbeeHasNoSuchChange(String message) {
        assertThat(Changes.reply(message)).get().satisfies(reply -> {
            assertThat(reply.form()).isNull();
            assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.PAGE);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"how do I delete a product", "add a product", "delete the product image",
            "change customer payment", "update product stock", "remove a product from the order",
            "edit supplier invoice", "I deleted a product yesterday", "change my password", "delete order 42"})
    void leavesOtherMessagesAlone(String message) {
        assertThat(Changes.reply(message)).isEmpty();
    }
}
