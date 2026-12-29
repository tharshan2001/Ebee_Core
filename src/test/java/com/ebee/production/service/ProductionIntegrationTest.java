package com.ebee.production.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.service.CategoryService;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.service.ProductService;
import com.ebee.production.dto.ProductionDtos.IngredientInput;
import com.ebee.production.dto.ProductionDtos.NeedsResponse;
import com.ebee.production.dto.ProductionDtos.RecipeRequest;
import com.ebee.production.dto.ProductionDtos.RecipeResponse;
import com.ebee.production.dto.ProductionDtos.RunDetail;
import com.ebee.production.dto.ProductionDtos.RunRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Recipes and production runs against a real database: stock, FIFO costs, wastage and all-or-nothing posting. */
class ProductionIntegrationTest extends AbstractIntegrationTest {

    @Autowired private CategoryService categories;
    @Autowired private ProductService products;
    @Autowired private InventoryService inventory;
    @Autowired private RecipeService recipes;
    @Autowired private ProductionService production;
    @Autowired private JdbcTemplate jdbc;

    private String category;
    private ProductResponse chilli;
    private ProductResponse oil;
    private ProductResponse paste;

    @BeforeEach
    void setUp() {
        CategoryRequest c = new CategoryRequest();
        c.setName("Cat-" + UUID.randomUUID().toString().substring(0, 8));
        category = categories.createCategory(c).getName();
        chilli = product("1150", "12");
        oil = product("690", "9");
        paste = product("0", "0");
    }

    private ProductResponse product(String cost, String stock) {
        ProductRequest r = new ProductRequest();
        r.setName("Item " + UUID.randomUUID());
        r.setCategory(category);
        r.setPrice(new BigDecimal("500"));
        r.setCostPrice(new BigDecimal(cost));
        ProductResponse p = products.createProduct(r);
        if (new BigDecimal(stock).signum() > 0) {
            inventory.recordPurchaseStocks(List.of(p.getId()), List.of(new BigDecimal(stock)), List.of(new BigDecimal(cost)), List.of("stock"));
        }
        return p;
    }

    private BigDecimal onHand(UUID productId) {
        return jdbc.queryForObject("SELECT quantity FROM inventory WHERE product_id = ?", BigDecimal.class, productId);
    }

    private RecipeResponse recipe() {
        // One batch makes 40 pieces: 2 kg chilli (2% wastage), 3.5 l oil, plus 1,200 labour.
        return recipes.create(new RecipeRequest(paste.getId(), new BigDecimal("40"), new BigDecimal("1200"), null, true,
                List.of(new IngredientInput(chilli.getId(), new BigDecimal("2"), new BigDecimal("2")),
                        new IngredientInput(oil.getId(), new BigDecimal("3.5"), BigDecimal.ZERO))));
    }

    @Test
    void recipeShowsWhatABatchUsesAndCosts() {
        RecipeResponse r = recipe();

        assertThat(r.ingredients()).extracting(i -> i.usedPerBatch().stripTrailingZeros().toPlainString())
                .containsExactlyInAnyOrder("2.04", "3.5");
        // 2.04 x 1150 + 3.5 x 690 + 1200 labour
        assertThat(r.costPerBatch()).isEqualByComparingTo("5961.00");
        assertThat(r.costPerUnit()).isEqualByComparingTo("149.0250");
    }

    @Test
    void run_takesIngredients_addsOneBatchAtRealCost_andKeepsTheRecord() {
        RecipeResponse r = recipe();

        RunDetail run = production.create(new RunRequest(r.id(), new BigDecimal("2"), null, LocalDate.now(),
                new BigDecimal("76"), null, null, LocalDate.now().plusDays(180), "first run", null));

        // 2 batches: 4.08 kg chilli, 7 l oil taken; 80 planned, 76 made.
        assertThat(onHand(chilli.getId())).isEqualByComparingTo("7.92");
        assertThat(onHand(oil.getId())).isEqualByComparingTo("2");
        assertThat(onHand(paste.getId())).isEqualByComparingTo("76");
        assertThat(run.summary().plannedQuantity()).isEqualByComparingTo("80");
        assertThat(run.summary().quantityLost()).isEqualByComparingTo("4");
        // ingredients 4.08 x 1150 + 7 x 690 = 4692 + 4830; labour 2 x 1200; total 11922 over 76 pieces.
        assertThat(run.ingredientCost()).isEqualByComparingTo("9522.00");
        assertThat(run.labourCost()).isEqualByComparingTo("2400.00");
        assertThat(run.summary().totalCost()).isEqualByComparingTo("11922.00");
        assertThat(run.summary().unitCost()).isEqualByComparingTo("156.8684");
        assertThat(run.summary().refNo()).startsWith("PRD-");
        assertThat(run.summary().lotNumber()).isEqualTo(run.summary().refNo());
        assertThat(run.ingredients()).hasSize(2);

        String lot = jdbc.queryForObject("SELECT l.lot_number FROM inventory_layers l JOIN inventory i ON i.id = l.inventory_id WHERE i.product_id = ?",
                String.class, paste.getId());
        assertThat(lot).isEqualTo(run.summary().refNo());
        String type = jdbc.queryForObject(
                "SELECT s.movement_type FROM stock s JOIN inventory i ON i.id = s.inventory_id WHERE i.product_id = ? ORDER BY s.created_at DESC LIMIT 1",
                String.class, chilli.getId());
        assertThat(type).isEqualTo("PRODUCTION_OUT");
    }

    @Test
    void aShortIngredient_blocksTheRun_andNothingMoves() {
        RecipeResponse r = recipe();
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM production_runs", Long.class);

        // 3 batches need 10.5 l of oil; only 9 on hand.
        assertThatThrownBy(() -> production.create(new RunRequest(r.id(), new BigDecimal("3"), null, null, null, null, null, null, null, null)))
                .isInstanceOf(RuntimeException.class);

        assertThat(onHand(chilli.getId())).isEqualByComparingTo("12");
        assertThat(onHand(oil.getId())).isEqualByComparingTo("9");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_runs", Long.class)).isEqualTo(before);
    }

    @Test
    void needsShowsTheShortage_beforeSaving() {
        RecipeResponse r = recipe();

        NeedsResponse n = production.needs(r.id(), new BigDecimal("3"), null);

        assertThat(n.plannedQuantity()).isEqualByComparingTo("120");
        assertThat(n.rows()).filteredOn(x -> x.productId().equals(oil.getId())).singleElement().satisfies(x -> {
            assertThat(x.needed()).isEqualByComparingTo("10.5");
            assertThat(x.isShort()).isTrue();
        });
        assertThat(n.rows()).filteredOn(x -> x.productId().equals(chilli.getId())).singleElement()
                .satisfies(x -> assertThat(x.isShort()).isFalse());
    }

    @Test
    void recipesCannotLoopOrRepeat() {
        recipe();
        assertThatThrownBy(() -> recipes.create(new RecipeRequest(paste.getId(), BigDecimal.ONE, null, null, true,
                List.of(new IngredientInput(oil.getId(), BigDecimal.ONE, null))))).hasMessageContaining("already has a recipe");

        // The paste is made from chilli; a recipe making chilli from the paste would loop.
        assertThatThrownBy(() -> recipes.create(new RecipeRequest(chilli.getId(), BigDecimal.ONE, null, null, true,
                List.of(new IngredientInput(paste.getId(), BigDecimal.ONE, null))))).hasMessageContaining("make each other");
        assertThatThrownBy(() -> recipes.create(new RecipeRequest(oil.getId(), BigDecimal.ONE, null, null, true,
                List.of(new IngredientInput(oil.getId(), BigDecimal.ONE, null))))).hasMessageContaining("itself");
    }

    @Test
    void aUsedRecipeIsSwitchedOff_notDeleted() {
        RecipeResponse r = recipe();
        production.create(new RunRequest(r.id(), BigDecimal.ONE, null, null, null, null, null, null, null, null));

        recipes.delete(r.id());

        assertThat(recipes.get(r.id()).active()).isFalse();
        assertThatThrownBy(() -> production.create(new RunRequest(r.id(), BigDecimal.ONE, null, null, null, null, null, null, null, null)))
                .hasMessageContaining("switched off");
    }

    @Test
    void theCostPriceStaysUnlessTheAdminApprovesANewOne() {
        RecipeResponse r = recipe();
        inventory.recordPurchaseStocks(List.of(oil.getId()), List.of(new BigDecimal("9")), List.of(new BigDecimal("690")), List.of("stock"));
        // The first run of a product without a cost price fills it in: 5,961 over 40 pieces
        run(r, null);
        assertThat(costOf(paste)).isEqualByComparingTo("149.03");

        jdbc.update("UPDATE recipes SET extra_cost = 2400 WHERE id = ?", r.id());
        run(r, null);
        assertThat(costOf(paste)).isEqualByComparingTo("149.03");

        run(r, new BigDecimal("169.03"));
        assertThat(costOf(paste)).isEqualByComparingTo("169.03");
    }

    private void run(RecipeResponse r, BigDecimal newCostPrice) {
        production.create(new RunRequest(r.id(), BigDecimal.ONE, null, null, null, null, null, null, null, newCostPrice));
    }

    private BigDecimal costOf(ProductResponse product) {
        return products.getProductById(product.getId()).getCostPrice();
    }
}
