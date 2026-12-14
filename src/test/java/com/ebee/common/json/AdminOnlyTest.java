package com.ebee.common.json;

import com.ebee.combo.dto.ComboItemResponse;
import com.ebee.combo.dto.ComboResponse;
import com.ebee.inventory.dto.InventoryLayerResponse;
import com.ebee.inventory.dto.InventoryResponse;
import com.ebee.order.dto.OrderItemResponse;
import com.ebee.product.dto.ProductResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AdminOnlyTest {

    private static final BigDecimal COST = new BigDecimal("42.50");
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminsReadCosts() throws Exception {
        for (String role : List.of("ADMIN", "SUPER_ADMIN")) {
            signIn(role);
            for (Map.Entry<JsonNode, String> field : costFields()) {
                assertThat(field.getKey().get(field.getValue()).decimalValue()).isEqualByComparingTo(COST);
            }
        }
    }

    @Test
    void nobodyElseDoes() throws Exception {
        for (String role : new String[]{"AGENT", "DRIVER", null}) {
            SecurityContextHolder.clearContext();
            if (role != null) signIn(role);
            for (Map.Entry<JsonNode, String> field : costFields()) {
                assertThat(field.getKey().get(field.getValue()).isNull())
                        .as("%s for %s", field.getValue(), role).isTrue();
            }
        }
    }

    /** Each response carrying a cost, as it is sent, with the name of the cost field. */
    private List<Map.Entry<JsonNode, String>> costFields() {
        ProductResponse product = new ProductResponse();
        product.setCostPrice(COST);
        InventoryResponse inventory = InventoryResponse.builder().averageCost(COST).build();
        OrderItemResponse line = new OrderItemResponse();
        line.setCostPrice(COST);
        ComboResponse combo = new ComboResponse();
        combo.setCostTotal(COST);
        combo.setProfitPercent(COST);
        ComboItemResponse part = new ComboItemResponse();
        part.setProductCostPrice(COST);
        InventoryLayerResponse layer = new InventoryLayerResponse(null, null, null, null, COST, null);
        return List.of(
                Map.entry(json.valueToTree(product), "costPrice"),
                Map.entry(json.valueToTree(inventory), "averageCost"),
                Map.entry(json.valueToTree(line), "costPrice"),
                Map.entry(json.valueToTree(combo), "costTotal"),
                Map.entry(json.valueToTree(combo), "profitPercent"),
                Map.entry(json.valueToTree(part), "productCostPrice"),
                Map.entry(json.valueToTree(layer), "unitCost"));
    }

    private void signIn(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
