package com.ebee.pricing.service;

import com.ebee.customer.repository.CustomerRepository;
import com.ebee.pricing.entity.Unit;
import com.ebee.pricing.repository.PriceGroupRepository;
import com.ebee.pricing.repository.ProductGroupPriceRepository;
import com.ebee.pricing.repository.ProductUnitRepository;
import com.ebee.pricing.repository.UnitRepository;
import com.ebee.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UnitManagementTest {

    private final UnitRepository units = mock(UnitRepository.class);
    private final ProductUnitRepository packs = mock(ProductUnitRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final PricingService service = new PricingService(mock(PriceGroupRepository.class),
            mock(ProductGroupPriceRepository.class), units, packs, products, mock(CustomerRepository.class));

    private Unit unit(String name, String shortName) {
        Unit u = new Unit(name, shortName);
        ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
        when(units.findById(u.getId())).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    void createsAUnitWithAShortNameAndABase() {
        Unit kg = unit("Kilogram", "kg");
        when(units.save(any(Unit.class))).thenAnswer(i -> i.getArgument(0));

        Unit g = service.createUnit(" Gram ", "g", kg.getId(), new BigDecimal("0.001"));

        assertThat(g.getName()).isEqualTo("Gram");
        assertThat(g.getShortName()).isEqualTo("g");
        assertThat(g.getBaseUnit()).isSameAs(kg);
        assertThat(g.getBaseUnitMultiplier()).isEqualByComparingTo("0.001");
    }

    @Test
    void aPackFlagIsKept_andLeftAloneWhenNotSent() {
        when(units.save(any(Unit.class))).thenAnswer(i -> i.getArgument(0));
        Unit dozen = service.createUnit("Dozen", "dz", null, null, Boolean.TRUE);
        assertThat(dozen.isPack()).isTrue();

        ReflectionTestUtils.setField(dozen, "id", UUID.randomUUID());
        when(units.findById(dozen.getId())).thenReturn(Optional.of(dozen));
        assertThat(service.updateUnit(dozen.getId(), "Dozen", "dz", null, null).isPack()).isTrue();
        assertThat(service.updateUnit(dozen.getId(), "Dozen", "dz", null, null, Boolean.FALSE).isPack()).isFalse();
    }

    @Test
    void shortNameDefaultsToTheName() {
        when(units.save(any(Unit.class))).thenAnswer(i -> i.getArgument(0));
        assertThat(service.createUnit("Dozen", " ", null, null).getShortName()).isEqualTo("Dozen");
    }

    @Test
    void baseAndMultiplierGoTogether() {
        Unit kg = unit("Kilogram", "kg");
        assertThatThrownBy(() -> service.createUnit("Gram", "g", kg.getId(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.createUnit("Gram", "g", null, new BigDecimal("0.001")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.createUnit("Gram", "g", kg.getId(), BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void baseCannotItselfBeAMultiple() {
        Unit kg = unit("Kilogram", "kg");
        Unit g = unit("Gram", "g");
        g.setBase(kg, new BigDecimal("0.001"));
        assertThatThrownBy(() -> service.createUnit("Milligram", "mg", g.getId(), new BigDecimal("0.001")))
                .hasMessageContaining("Gram");
    }

    @Test
    void duplicateNameIsRejected() {
        when(units.existsByNameIgnoreCase("Box")).thenReturn(true);
        assertThatThrownBy(() -> service.createUnit("Box", null, null, null))
                .hasMessageContaining("already exists");
    }

    @Test
    void aUnitInUseCannotBeDeleted() {
        Unit kg = unit("Kilogram", "kg");
        when(products.countByUnitId(kg.getId())).thenReturn(3L);
        assertThatThrownBy(() -> service.deleteUnit(kg.getId())).hasMessageContaining("used by products");
        verify(units, never()).delete(any());

        when(products.countByUnitId(kg.getId())).thenReturn(0L);
        when(packs.existsByUnitId(kg.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.deleteUnit(kg.getId())).hasMessageContaining("pack");
    }

    @Test
    void anUnusedUnitIsDeleted() {
        Unit pc = unit("Piece", "pc");
        service.deleteUnit(pc.getId());
        verify(units).delete(pc);
    }
}
