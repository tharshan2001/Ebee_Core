package com.ebee.product.service;

import com.ebee.inventory.service.InventoryService;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.product.dto.VariationDtos.VariationInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VariationServiceTest {

    private final ProductRepository products = mock(ProductRepository.class);
    private final InventoryService inventory = mock(InventoryService.class);
    private final VariationService service = new VariationService(products, inventory,
            org.mockito.Mockito.mock(com.ebee.common.security.SecurityService.class));
    private Product header;

    @BeforeEach
    void setUp() {
        header = new Product();
        ReflectionTestUtils.setField(header, "id", UUID.randomUUID());
        header.setName("Cotton tee");
        header.setCategory("Clothing");
        header.setBrand("Ebee");
        header.setPrice(new BigDecimal("1500.00"));
        header.setCostPrice(new BigDecimal("900.00"));
        header.setProductType("VARIABLE");
        when(products.findById(header.getId())).thenReturn(Optional.of(header));
        when(products.findByParentProductIdOrderByCreatedAtAscVariationNameAsc(header.getId())).thenReturn(List.of());
        when(products.nextItemCodeNumber()).thenReturn(7L, 8L, 9L);
        when(products.save(any(Product.class))).thenAnswer(i -> {
            Product p = i.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });
    }

    @Test
    void addsVariationsAsProductsThatCopyTheHeader() {
        List<Product> out = service.addVariations(header.getId(), List.of(
                new VariationInput("Small", null, null, null),
                new VariationInput("Large", new BigDecimal("1700"), new BigDecimal("950"), null)));

        assertThat(out).hasSize(2);
        Product small = out.get(0);
        assertThat(small.getName()).isEqualTo("Cotton tee - Small");
        assertThat(small.getVariationName()).isEqualTo("Small");
        assertThat(small.getParentProductId()).isEqualTo(header.getId());
        assertThat(small.getItemCode()).isEqualTo("ITM-00007");
        assertThat(small.getPrice()).isEqualByComparingTo("1500.00");
        assertThat(small.getCostPrice()).isEqualByComparingTo("900.00");
        assertThat(small.getCategory()).isEqualTo("Clothing");
        assertThat(small.isVariableHeader()).isFalse();
        assertThat(out.get(1).getPrice()).isEqualByComparingTo("1700");
        verify(inventory, org.mockito.Mockito.times(2)).createInventory(any(), any(), any());
    }

    @Test
    void duplicateNamesAreRejected_evenAgainstExistingOnes() {
        Product existing = new Product();
        existing.setVariationName("Small");
        when(products.findByParentProductIdOrderByCreatedAtAscVariationNameAsc(header.getId())).thenReturn(List.of(existing));

        assertThatThrownBy(() -> service.addVariations(header.getId(), List.of(new VariationInput(" small ", null, null, null))))
                .hasMessageContaining("already a variation");
        assertThatThrownBy(() -> service.addVariations(header.getId(), List.of(
                new VariationInput("Red", null, null, null), new VariationInput("RED", null, null, null))))
                .hasMessageContaining("already a variation");
        verify(inventory, never()).createInventory(any(), any(), any());
    }

    @Test
    void anItemCodeThatExistsIsRejected() {
        when(products.existsByItemCodeIgnoreCase("TEE-S")).thenReturn(true);
        assertThatThrownBy(() -> service.addVariations(header.getId(), List.of(new VariationInput("Small", null, null, "TEE-S"))))
                .hasMessageContaining("already exists");
    }

    @Test
    void onlyAVariableProductTakesVariations() {
        header.setProductType("SINGLE");
        assertThatThrownBy(() -> service.addVariations(header.getId(), List.of(new VariationInput("Small", null, null, null))))
                .hasMessageContaining("not a variable product");
    }
}
