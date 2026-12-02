package com.ebee.order.dto;

import java.math.BigDecimal;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OrderItemRequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private OrderItemRequest line(String code, UUID comboId) {
        OrderItemRequest r = new OrderItemRequest();
        r.setProductItemCode(code);
        r.setComboId(comboId);
        r.setQuantity(BigDecimal.valueOf(1));
        return r;
    }

    @Test
    void comboLineNeedsNoItemCode() {
        assertThat(validator.validate(line(null, UUID.randomUUID()))).isEmpty();
    }

    @Test
    void productLineNeedsItemCode() {
        assertThat(validator.validate(line("P-1", null))).isEmpty();
        assertThat(validator.validate(line(null, null))).hasSize(1);
        assertThat(validator.validate(line("  ", null))).hasSize(1);
    }
}
