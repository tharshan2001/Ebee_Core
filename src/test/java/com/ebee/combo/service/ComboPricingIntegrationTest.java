package com.ebee.combo.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.service.CategoryService;
import com.ebee.combo.dto.ComboItemRequest;
import com.ebee.combo.dto.ComboRequest;
import com.ebee.combo.dto.ComboResponse;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.service.ProductService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Combo selling price, margin, item code and "can be made" against a real database. */
class ComboPricingIntegrationTest extends AbstractIntegrationTest {

    @Autowired private CategoryService categories;
    @Autowired private ProductService products;
    @Autowired private InventoryService inventory;
    @Autowired private ComboService combos;

    private ProductResponse product(String category, String price, String cost, String stock) {
        ProductRequest r = new ProductRequest();
        r.setName("Item " + UUID.randomUUID());
        r.setCategory(category);
        r.setPrice(new BigDecimal(price));
        r.setCostPrice(new BigDecimal(cost));
        ProductResponse p = products.createProduct(r);
        inventory.recordPurchaseStocks(List.of(p.getId()), List.of(new BigDecimal(stock)), List.of(new BigDecimal(cost)), List.of("stock"));
        return p;
    }

    private String category() {
        CategoryRequest r = new CategoryRequest();
        r.setName("Cat-" + UUID.randomUUID().toString().substring(0, 8));
        return categories.createCategory(r).getName();
    }

    private ComboItemRequest item(ProductResponse p, String qty) {
        ComboItemRequest i = new ComboItemRequest();
        i.setProductId(p.getId());
        i.setQuantity(new BigDecimal(qty));
        return i;
    }

    private ComboRequest request(String name, List<ComboItemRequest> items) {
        ComboRequest r = new ComboRequest();
        r.setName(name + " " + UUID.randomUUID());
        r.setItems(items);
        return r;
    }

    @Test
    void sellingPriceCostAndCanBeMade() {
        String cat = category();
        ProductResponse rice = product(cat, "520", "420", "62");
        ProductResponse oil = product(cat, "800", "690", "9");

        ComboRequest r = request("Pack", List.of(item(rice, "2"), item(oil, "1")));
        r.setSellingPrice(new BigDecimal("1800"));
        r.setProfitPercent(new BigDecimal("15.5"));
        ComboResponse c = combos.createCombo(r);

        assertThat(c.getItemCode()).startsWith("ITM-");
        assertThat(c.getComboPrice()).isEqualByComparingTo("1800");
        assertThat(c.getSellingPrice()).isEqualByComparingTo("1800");
        assertThat(c.getCostTotal()).isEqualByComparingTo("1530");   // 2 x 420 + 690
        assertThat(c.getAvailableQuantity()).isEqualByComparingTo("9"); // oil: 9, rice: 31
        assertThat(c.getItems()).extracting(i -> i.getAvailableStock().intValue()).containsExactlyInAnyOrder(62, 9);
    }

    @Test
    void withoutASellingPrice_theComboCostsTheSumOfItsProducts() {
        String cat = category();
        ProductResponse a = product(cat, "100", "60", "5");
        ProductResponse b = product(cat, "250", "150", "5");

        ComboResponse c = combos.createCombo(request("Sum", List.of(item(a, "1"), item(b, "2"))));

        assertThat(c.getSellingPrice()).isNull();
        assertThat(c.getComboPrice()).isEqualByComparingTo("600");
        assertThat(c.getAvailableQuantity()).isEqualByComparingTo("2"); // b: 5 / 2
    }

    @Test
    void anItemCodeCannotBeReused() {
        String cat = category();
        ProductResponse a = product(cat, "100", "60", "5");
        ComboRequest first = request("One", List.of(item(a, "1")));
        ComboResponse created = combos.createCombo(first);

        ComboRequest second = request("Two", List.of(item(a, "1")));
        second.setItemCode(created.getItemCode());
        assertThatThrownBy(() -> combos.createCombo(second)).hasMessageContaining("Item code already exists");

        ComboRequest clash = request("Three", List.of(item(a, "1")));
        clash.setItemCode(a.getItemCode());
        assertThatThrownBy(() -> combos.createCombo(clash)).hasMessageContaining("Item code already exists");
    }
}
