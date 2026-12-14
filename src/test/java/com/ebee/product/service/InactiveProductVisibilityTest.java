package com.ebee.product.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A product taken off sale is for admins only. */
@Transactional
class InactiveProductVisibilityTest extends RealDatabaseTest {

    @Autowired private ProductService products;

    private Product offSale() {
        Product p = product("100.00");
        p.setIsActive(false);
        p.setCategory("Hidden " + suffix);
        return productRepository.saveAndFlush(p);
    }

    private List<UUID> listed(Product p) {
        return products.getAllProductsPaginated(PageRequest.of(0, 20), p.getCategory(), null)
                .map(ProductResponse::getId).getContent();
    }

    @Test
    void visitorsCannotSeeIt() {
        Product p = offSale();
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> products.getProductById(p.getId())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> products.getProductByItemCode(p.getItemCode())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> products.generateProductLabelPdf(p.getId())).isInstanceOf(ResourceNotFoundException.class);
        assertThat(listed(p)).isEmpty();
        assertThat(products.getProductsByCategory(p.getCategory())).isEmpty();
    }

    @Test
    void adminsStillSeeIt() {
        Product p = offSale();

        assertThat(products.getProductById(p.getId()).getId()).isEqualTo(p.getId());
        assertThat(products.getProductByItemCode(p.getItemCode()).getId()).isEqualTo(p.getId());
        assertThat(listed(p)).containsExactly(p.getId());
        assertThat(products.getProductsByCategory(p.getCategory())).extracting(ProductResponse::getId).containsExactly(p.getId());
    }
}
