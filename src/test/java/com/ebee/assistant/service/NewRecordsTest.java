package com.ebee.assistant.service;

import com.ebee.assistant.dto.AssistantReply;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class NewRecordsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "add a driver                          | driver",
            "Please register a new agent           | agent",
            "create a price group                  | price-group",
            "add vat rate                          | tax-rate",
            "i want to add a bank account          | bank-account",
            "add a reminder to call Kamal          | reminder",
            "create variation template             | variation-template",
            "transfer stock                        | stock-transfer",
            "new stock transfer                    | stock-transfer",
            "adjust stock                          | stock-adjustment",
            "record a stock adjustment             | stock-adjustment",
            "add a recipe                          | recipe",
            "record a production run               | production-run",
            "create a combo                        | combo",
            "schedule a trip                       | trip",
            "place an order                        | order",
            "can you create a new order?           | order",
            "prepare a purchase order              | purchase-order",
            "assign order to it                    | trip-orders",
            "assign orders                         | trip-orders",
            "add order to it                       | trip-orders",
            "add orders to the trip                | trip-orders",
            "please assign some orders to a trip   | trip-orders",
            "put these orders on the Monday trip   | trip-orders",
            "can you add orders to trip Siva?      | trip-orders",
    })
    void namesTheForm(String message, String form) {
        assertThat(NewRecords.reply(message)).get().extracting(AssistantReply::form).isEqualTo(form);
    }

    @ParameterizedTest
    @ValueSource(strings = {"how do I add a driver", "add a driver to the trip",
            "how do I assign orders to a trip", "assign order to a driver", "assign orders to Ravi", "new orders today", "new order count",
            "add agent commission", "show drivers", "where is my order", "add a product", "add a supplier",
            "record an order payment", "I made an order yesterday"})
    void leavesOtherMessagesAlone(String message) {
        assertThat(NewRecords.reply(message)).isEmpty();
    }
}
