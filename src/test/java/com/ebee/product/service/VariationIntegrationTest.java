package com.ebee.product.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.product.dto.VariationDtos.VariationInput;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Variations against a real database: the migration's constraints, stock rows and templates. */
class VariationIntegrationTest extends AbstractIntegrationTest {

    @Autowired private ProductRepository products;
    @Autowired private VariationService variations;
    @Autowired private TemplateService templates;
    @Autowired private JdbcTemplate jdbc;

    private Product header() {
        Product h = new Product();
        h.setName("Test tee " + UUID.randomUUID());
        h.setItemCode("HDR-" + UUID.randomUUID().toString().substring(0, 8));
        h.setCategory("Clothing");
        h.setPrice(new BigDecimal("1500.00"));
        h.setCostPrice(new BigDecimal("900.00"));
        h.setProductType("VARIABLE");
        return products.save(h);
    }

    @Test
    void variationsAreProducts_withTheirOwnStockRow_andTheHeaderHasNone() {
        Product h = header();

        List<Product> made = variations.addVariations(h.getId(), List.of(
                new VariationInput("Small", null, null, null),
                new VariationInput("Large", new BigDecimal("1700"), null, null)));

        assertThat(made).hasSize(2);
        assertThat(variations.variationsOf(h.getId())).extracting(Product::getVariationName)
                .containsExactly("Small", "Large");  // the order they were added in
        Integer childStock = jdbc.queryForObject("SELECT COUNT(*) FROM inventory WHERE product_id IN (?, ?)",
                Integer.class, made.get(0).getId(), made.get(1).getId());
        Integer headerStock = jdbc.queryForObject("SELECT COUNT(*) FROM inventory WHERE product_id = ?",
                Integer.class, h.getId());
        assertThat(childStock).isEqualTo(2);
        assertThat(headerStock).isZero();
    }

    @Test
    void aVariationNeedsAParent_andAHeaderCannotHaveOne() {
        Product h = header();
        assertThatThrownBy(() -> jdbc.update("UPDATE products SET variation_name = 'Orphan' WHERE id = ?", h.getId()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        Product other = header();
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE products SET parent_product_id = ?, variation_name = 'X' WHERE id = ?", other.getId(), h.getId()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void templates_createReadUpdateDelete() {
        String name = "Size " + UUID.randomUUID().toString().substring(0, 6);
        var t = templates.create(name, List.of("S", "M", " L ", "m"));
        assertThat(t.values()).containsExactly("S", "M", "L");

        assertThatThrownBy(() -> templates.create(name.toLowerCase(), List.of("A"))).hasMessageContaining("already exists");

        var updated = templates.update(t.id(), name, List.of("XS", "XL"));
        assertThat(updated.values()).containsExactly("XS", "XL");
        assertThat(templates.list()).anyMatch(x -> x.id().equals(t.id()));

        templates.delete(t.id());
        assertThat(templates.list()).noneMatch(x -> x.id().equals(t.id()));
    }
}
