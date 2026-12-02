package com.ebee.product.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.service.CategoryService;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Sub-categories, alert quantity, shelf life and not-for-selling, against a real database. */
class ProductFieldsIntegrationTest extends AbstractIntegrationTest {

    @Autowired private CategoryService categories;
    @Autowired private ProductService products;
    @Autowired private InventoryService inventory;
    @Autowired private JdbcTemplate jdbc;

    private String category(String... subs) {
        CategoryRequest r = new CategoryRequest();
        r.setName("Cat-" + UUID.randomUUID().toString().substring(0, 8));
        r.setSubCategories(List.of(subs));
        return categories.createCategory(r).getName();
    }

    private ProductRequest request(String category) {
        ProductRequest r = new ProductRequest();
        r.setName("Item " + UUID.randomUUID());
        r.setCategory(category);
        r.setPrice(new BigDecimal("100"));
        return r;
    }

    @Test
    void categoryKeepsItsSubCategories_andAProductMustUseOneOfThem() {
        String cat = category("Rice", "Flour");
        assertThat(categories.getAllCategories()).filteredOn(c -> c.getName().equals(cat))
                .singleElement().satisfies(c -> assertThat(c.getSubCategories()).containsExactly("Flour", "Rice"));

        ProductRequest ok = request(cat);
        ok.setSubCategory("Rice");
        assertThat(products.createProduct(ok).getSubCategory()).isEqualTo("Rice");

        ProductRequest bad = request(cat);
        bad.setSubCategory("Spices");
        assertThatThrownBy(() -> products.createProduct(bad)).hasMessageContaining("not a sub-category");
    }

    @Test
    void aSubCategoryInUseCannotBeRemoved() {
        String cat = category("Rice", "Flour");
        ProductRequest r = request(cat);
        r.setSubCategory("Rice");
        products.createProduct(r);

        UUID id = categories.getAllCategories().stream().filter(c -> c.getName().equals(cat)).findFirst().orElseThrow().getId();
        CategoryRequest drop = new CategoryRequest();
        drop.setName(cat);
        drop.setSubCategories(List.of("Flour"));
        assertThatThrownBy(() -> categories.updateCategory(id, drop)).hasMessageContaining("used by 1 products");
    }

    @Test
    void alertQuantity_setsTheLowStockLevel_onCreateAndOnChange() {
        ProductRequest r = request(category());
        r.setAlertQuantity(new BigDecimal("10"));
        ProductResponse p = products.createProduct(r);

        assertThat(reorderLevel(p.getId())).isEqualByComparingTo("10");

        ProductRequest change = new ProductRequest();
        change.setAlertQuantity(new BigDecimal("15.5"));
        products.updateProduct(p.getId(), change);
        assertThat(reorderLevel(p.getId())).isEqualByComparingTo("15.5");
    }

    @Test
    void shelfLife_suggestsTheExpiryDate_whenStockArrivesWithoutOne() {
        ProductRequest r = request(category());
        r.setTracksExpiry(true);
        r.setShelfLifeDays(30);
        r.setNotForSelling(true);
        r.setWeight(new BigDecimal("0.250"));
        ProductResponse p = products.createProduct(r);
        assertThat(p.getNotForSelling()).isTrue();
        assertThat(p.getWeight()).isEqualByComparingTo("0.25");

        inventory.recordPurchaseStocks(List.of(p.getId()), List.of(new BigDecimal("4")), List.of(new BigDecimal("50")), List.of("receipt"));

        LocalDate expiry = jdbc.queryForObject(
                "SELECT l.expiry_date FROM inventory_layers l JOIN inventory i ON i.id = l.inventory_id WHERE i.product_id = ?",
                LocalDate.class, p.getId());
        assertThat(expiry).isEqualTo(LocalDate.now().plusDays(30));
    }

    private BigDecimal reorderLevel(UUID productId) {
        return jdbc.queryForObject("SELECT reorder_level FROM inventory WHERE product_id = ?", BigDecimal.class, productId);
    }

    @Test
    void productStats_countsProductsAndKeepsThePriceRange() {
        var before = products.getProductStats();
        ProductRequest r = request(category());
        r.setPrice(new BigDecimal("999999.00"));
        products.createProduct(r);

        var after = products.getProductStats();
        assertThat(((Number) after.get("total")).longValue()).isEqualTo(((Number) before.get("total")).longValue() + 1);
        assertThat(((Number) after.get("active")).longValue()).isEqualTo(((Number) before.get("active")).longValue() + 1);
        assertThat(after).containsKeys("lowStock", "minPrice", "maxPrice");
        assertThat((BigDecimal) after.get("maxPrice")).isGreaterThanOrEqualTo(new BigDecimal("999999.00"));
    }
}
