package com.ebee.export.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.adjustment.dto.AdjustmentDtos.CreateRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.Direction;
import com.ebee.adjustment.dto.AdjustmentDtos.LineRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.Type;
import com.ebee.adjustment.service.StockAdjustmentService;
import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.service.CategoryService;
import com.ebee.combo.dto.ComboItemRequest;
import com.ebee.combo.dto.ComboRequest;
import com.ebee.combo.service.ComboService;
import com.ebee.export.dto.TableFile;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.service.ProductService;
import com.ebee.production.dto.ProductionDtos.IngredientInput;
import com.ebee.production.dto.ProductionDtos.RecipeRequest;
import com.ebee.production.dto.ProductionDtos.RecipeResponse;
import com.ebee.production.dto.ProductionDtos.RunRequest;
import com.ebee.production.service.ProductionService;
import com.ebee.production.service.RecipeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Every export against a real database: the SQL runs, and the right rows and columns come back. */
class ExportIntegrationTest extends AbstractIntegrationTest {

    @Autowired private ExportService exports;
    @Autowired private CategoryService categories;
    @Autowired private ProductService products;
    @Autowired private InventoryService inventory;
    @Autowired private ComboService combos;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private RecipeService recipes;
    @Autowired private ProductionService production;

    private ProductResponse product(String category, String name, String cost, String stock) {
        ProductRequest r = new ProductRequest();
        r.setName(name);
        r.setCategory(category);
        r.setPrice(new BigDecimal("500"));
        r.setCostPrice(new BigDecimal(cost));
        ProductResponse p = products.createProduct(r);
        inventory.recordPurchaseStocks(List.of(p.getId()), List.of(new BigDecimal(stock)), List.of(new BigDecimal(cost)), List.of("stock"));
        return p;
    }

    private int col(TableFile t, String header) {
        int i = t.headers().indexOf(header);
        assertThat(i).as("column " + header).isGreaterThanOrEqualTo(0);
        return i;
    }

    @Test
    void everyExportRuns_andShowsTheSeededData() {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        CategoryRequest c = new CategoryRequest();
        c.setName("Cat-" + tag);
        String cat = categories.createCategory(c).getName();
        ProductResponse rice = product(cat, "Rice " + tag, "420", "50");
        ProductResponse oil = product(cat, "Oil " + tag, "690", "20");
        ProductResponse mix = product(cat, "Mix " + tag, "0", "0");

        ComboItemRequest ci = new ComboItemRequest();
        ci.setProductId(rice.getId());
        ci.setQuantity(new BigDecimal("2"));
        ComboRequest combo = new ComboRequest();
        combo.setName("Pack " + tag);
        combo.setItems(List.of(ci));
        combo.setSellingPrice(new BigDecimal("1100"));
        combos.createCombo(combo);

        adjustments.create(new CreateRequest(null, null, Type.ABNORMAL, "Damage " + tag, new BigDecimal("100"),
                List.of(new LineRequest(oil.getId(), Direction.DECREASE, new BigDecimal("1.5"), null, null, null))));

        RecipeResponse recipe = recipes.create(new RecipeRequest(mix.getId(), new BigDecimal("10"), new BigDecimal("100"), null, true,
                List.of(new IngredientInput(rice.getId(), new BigDecimal("2"), null), new IngredientInput(oil.getId(), new BigDecimal("1"), null))));
        production.create(new RunRequest(recipe.id(), BigDecimal.ONE, null, LocalDate.now(), null, null, null, null, null, null));

        TableFile p = exports.products(new com.ebee.product.dto.ProductListFilter(tag, null, null, null));
        assertThat(p.rows()).anyMatch(r -> ("Rice " + tag).equals(r.get(col(p, "Name"))));

        TableFile cb = exports.combos();
        assertThat(cb.rows()).anyMatch(r -> ("Pack " + tag).equals(r.get(col(cb, "Combo"))) && new BigDecimal("2").compareTo((BigDecimal) r.get(col(cb, "Quantity"))) == 0);

        TableFile st = exports.stock();
        assertThat(st.rows()).anyMatch(r -> ("Oil " + tag).equals(r.get(col(st, "Product"))));

        TableFile adj = exports.stockAdjustments(null, null, null, "ABNORMAL");
        assertThat(adj.rows()).anyMatch(r -> ("Damage " + tag).equals(r.get(col(adj, "Reason"))) && "DECREASE".equals(r.get(col(adj, "Direction"))));
        assertThat(exports.stockAdjustments(LocalDate.now().plusDays(1), null, null, null).rows()).isEmpty();
        assertThat(exports.stockAdjustments(null, null, null, "NORMAL").rows()).noneMatch(r -> ("Damage " + tag).equals(r.get(col(adj, "Reason"))));

        TableFile runs = exports.productionRuns(null, null, recipe.id(), null);
        assertThat(runs.rows()).hasSize(2);   // one row per ingredient
        assertThat(runs.rows()).allMatch(r -> ("Mix " + tag).equals(r.get(col(runs, "Product"))));
        assertThat(exports.productionRuns(null, null, UUID.randomUUID(), null).rows()).isEmpty();

        TableFile rec = exports.recipes();
        assertThat(rec.rows()).filteredOn(r -> ("Mix " + tag).equals(r.get(col(rec, "Finished product")))).hasSize(2);

        TableFile ord = exports.orders(null, null, null, null);   // no orders in this test; the query must still run
        assertThat(ord.headers()).contains("Order no", "Item", "Line total");
    }
}
