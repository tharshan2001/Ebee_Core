package com.ebee.product.service;

import com.ebee.export.dto.TableFile;
import com.ebee.export.service.ExportService;
import com.ebee.inventory.entity.Inventory;
import com.ebee.inventory.repository.InventoryRepository;
import com.ebee.location.entity.Location;
import com.ebee.location.repository.LocationRepository;
import com.ebee.product.dto.ProductListFilter;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The product list's filters, sort, counts and download cover every product, not one page of them. */
@Transactional
class ProductListFilterTest extends RealDatabaseTest {

    @Autowired private ProductService products;
    @Autowired private InventoryRepository inventories;
    @Autowired private LocationRepository locations;
    @Autowired private ExportService exports;

    private Location first;
    private Location second;

    @BeforeEach
    void fiveProducts() {
        first = location("A");
        second = location("B");
        stock(named("Plenty", true), first, "50", "0");
        stock(named("Low", true), first, "4", "0");
        stock(named("Reserved", true), first, "6", "6");
        stock(named("Off", false), first, "80", "0");
        Product split = named("Split", true);
        stock(split, first, "0", "0");
        stock(split, second, "30", "0");
        named("Untracked", true);
        productRepository.flush();
    }

    private Location location(String name) {
        return locations.save(new Location(name + suffix, name + " " + suffix, Location.Type.WAREHOUSE));
    }

    private Product named(String name, boolean active) {
        Product p = product("100.00");
        p.setName(name + " " + suffix);
        p.setCategory("List " + suffix);
        p.setIsActive(active);
        return productRepository.save(p);
    }

    private void stock(Product p, Location at, String quantity, String reserved) {
        inventories.saveAndFlush(Inventory.builder().product(p).location(at).quantity(new BigDecimal(quantity))
                .reservedQuantity(new BigDecimal(reserved)).reorderLevel(new BigDecimal("10")).build());
    }

    private List<String> names(String search, String stock, String active, String stockSort, int page, int size) {
        return products.listProducts(new ProductListFilter(search, "List " + suffix, stock, active), stockSort,
                        PageRequest.of(page, size, Sort.by("name")))
                .map(ProductResponse::getName).map(n -> n.split(" ")[0]).getContent();
    }

    @Test
    void stockFilters_coverEveryPage_andNeverOverlap() {
        assertThat(names(null, "low", null, null, 0, 1)).containsExactly("Low");
        assertThat(names(null, "low", null, null, 1, 1)).containsExactly("Split");
        assertThat(names(null, "out", null, null, 0, 20)).containsExactly("Reserved");
        assertThat(names(null, "in", null, null, 0, 20)).containsExactly("Off", "Plenty");
        assertThat(products.listProducts(new ProductListFilter(null, "List " + suffix, "low", null), null,
                PageRequest.of(0, 1)).getTotalElements()).isEqualTo(2);
    }

    @Test
    void inactiveProducts_canBeFilteredAndSearched() {
        assertThat(names(null, null, "false", null, 0, 20)).containsExactly("Off");
        assertThat(names("off " + suffix, null, "all", null, 0, 20)).containsExactly("Off");
        assertThat(names("off " + suffix, null, "true", null, 0, 20)).isEmpty();
    }

    @Test
    void sortingByStock_usesTheTotalAcrossLocations() {
        assertThat(names(null, null, null, "desc", 0, 3)).containsExactly("Off", "Plenty", "Split");
        assertThat(names(null, null, null, "asc", 0, 3)).containsExactly("Reserved", "Untracked", "Low");
    }

    @Test
    void aPagePastTheEnd_keepsTheTotal() {
        assertThat(products.listProducts(new ProductListFilter(null, "List " + suffix, null, null), null,
                PageRequest.of(9, 5)).getTotalElements()).isEqualTo(6);
    }

    @Test
    void agentsAndVisitors_neverSeeProductsOffSale() {
        signInAsNewUser(RoleType.AGENT);
        assertThat(names(null, null, "false", null, 0, 20)).doesNotContain("Off").hasSize(5);
        assertThat(names(null, "low", null, null, 0, 20)).containsExactly("Low", "Split");

        SecurityContextHolder.clearContext();
        assertThat(names(null, "low", "all", null, 0, 20)).as("stock levels are not for visitors")
                .doesNotContain("Off").hasSize(5);
    }

    @Test
    void theDownload_matchesTheFilters() {
        TableFile low = exports.products(new ProductListFilter(suffix, "List " + suffix, "low", "true"));
        assertThat(low.rows()).extracting(r -> r.get(0)).containsExactly("Low " + suffix, "Split " + suffix);
        assertThat(exports.products(new ProductListFilter(null, "List " + suffix, null, "false")).rows()).hasSize(1);
        assertThat(exports.products(new ProductListFilter(null, "List " + suffix, "out", null)).rows()).hasSize(1);
        assertThat(exports.products(new ProductListFilter(null, "List " + suffix, "in", null)).rows()).hasSize(2);
    }

    @Test
    void counts_matchTheFilters() {
        var stats = products.getProductStats();
        for (var e : java.util.Map.of("lowStock", "low", "outOfStock", "out").entrySet()) {
            assertThat(stats.get(e.getKey())).isEqualTo(products.listProducts(
                    new ProductListFilter(null, null, e.getValue(), null), null, PageRequest.of(0, 1)).getTotalElements());
        }
    }

    @Test
    void anUnknownFilter_isRefused() {
        assertThatThrownBy(() -> new ProductListFilter(null, null, "lots", null)).hasMessageContaining("Invalid stock filter");
    }
}
