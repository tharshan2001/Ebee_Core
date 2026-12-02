package com.ebee.adjustment.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.adjustment.dto.AdjustmentDtos.CreateRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.Detail;
import com.ebee.adjustment.dto.AdjustmentDtos.Direction;
import com.ebee.adjustment.dto.AdjustmentDtos.LineRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.Type;
import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.service.CategoryService;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.service.ProductService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Stock adjustment documents against a real database: stock, movements, costs and all-or-nothing posting. */
class StockAdjustmentIntegrationTest extends AbstractIntegrationTest {

    @Autowired private StockAdjustmentService adjustments;
    @Autowired private CategoryService categories;
    @Autowired private ProductService products;
    @Autowired private InventoryService inventory;
    @Autowired private JdbcTemplate jdbc;

    private ProductResponse product(String cost, String stock) {
        CategoryRequest c = new CategoryRequest();
        c.setName("Cat-" + UUID.randomUUID().toString().substring(0, 8));
        String cat = categories.createCategory(c).getName();
        ProductRequest r = new ProductRequest();
        r.setName("Item " + UUID.randomUUID());
        r.setCategory(cat);
        r.setPrice(new BigDecimal("500"));
        r.setCostPrice(new BigDecimal(cost));
        ProductResponse p = products.createProduct(r);
        inventory.recordPurchaseStocks(List.of(p.getId()), List.of(new BigDecimal(stock)), List.of(new BigDecimal(cost)), List.of("stock"));
        return p;
    }

    private BigDecimal onHand(UUID productId) {
        return jdbc.queryForObject("SELECT quantity FROM inventory WHERE product_id = ?", BigDecimal.class, productId);
    }

    private LineRequest line(ProductResponse p, Direction d, String qty) {
        return new LineRequest(p.getId(), d, new BigDecimal(qty), null, null, null);
    }

    @Test
    void abnormalDecrease_takesStockAtFifoCost_andRecordsADamageMovement() {
        ProductResponse rice = product("420", "62");

        Detail d = adjustments.create(new CreateRequest(null, null, Type.ABNORMAL, "Water damage", new BigDecimal("500"),
                List.of(line(rice, Direction.DECREASE, "4.5"))));

        assertThat(d.summary().refNo()).startsWith("ADJ-");
        assertThat(d.summary().itemCount()).isEqualTo(1);
        assertThat(d.summary().netLoss()).isEqualByComparingTo("1890.00");   // 4.5 x 420
        assertThat(d.summary().amountRecovered()).isEqualByComparingTo("500");
        assertThat(d.lines().get(0).value()).isEqualByComparingTo("1890.00");
        assertThat(onHand(rice.getId())).isEqualByComparingTo("57.5");
        String type = jdbc.queryForObject(
                "SELECT s.movement_type FROM stock s JOIN inventory i ON i.id = s.inventory_id WHERE i.product_id = ? ORDER BY s.created_at DESC LIMIT 1",
                String.class, rice.getId());
        assertThat(type).isEqualTo("DAMAGE");
    }

    @Test
    void increase_addsABatchWithLotAndExpiry_andNetLossGoesNegative() {
        ProductResponse oil = product("690", "9");

        Detail d = adjustments.create(new CreateRequest(null, LocalDate.now().minusDays(1), Type.NORMAL, "Count correction", null,
                List.of(new LineRequest(oil.getId(), Direction.INCREASE, new BigDecimal("2"), new BigDecimal("700"), "L-77", LocalDate.now().plusDays(90)))));

        assertThat(onHand(oil.getId())).isEqualByComparingTo("11");
        assertThat(d.summary().netLoss()).isEqualByComparingTo("-1400.00");
        assertThat(d.lines().get(0).lotNumber()).isEqualTo("L-77");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inventory_layers l JOIN inventory i ON i.id = l.inventory_id "
                + "WHERE i.product_id = ? AND l.lot_number = 'L-77'", Integer.class, oil.getId())).isEqualTo(1);
        String type = jdbc.queryForObject(
                "SELECT s.movement_type FROM stock s JOIN inventory i ON i.id = s.inventory_id WHERE i.product_id = ? ORDER BY s.created_at DESC LIMIT 1",
                String.class, oil.getId());
        assertThat(type).isEqualTo("ADJUSTMENT");
    }

    @Test
    void aLineThatWouldGoBelowZero_savesNothing() {
        ProductResponse a = product("100", "5");
        ProductResponse b = product("100", "1");
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM stock_adjustments", Long.class);

        assertThatThrownBy(() -> adjustments.create(new CreateRequest(null, null, Type.NORMAL, "Count", null,
                List.of(line(a, Direction.DECREASE, "2"), line(b, Direction.DECREASE, "3")))))
                .isInstanceOf(RuntimeException.class);

        assertThat(onHand(a.getId())).isEqualByComparingTo("5");
        assertThat(onHand(b.getId())).isEqualByComparingTo("1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_adjustments", Long.class)).isEqualTo(before);
    }

    @Test
    void list_filtersByType_andFutureDatesAreRejected() {
        ProductResponse p = product("100", "10");
        adjustments.create(new CreateRequest(null, null, Type.ABNORMAL, "Theft", null, List.of(line(p, Direction.DECREASE, "1"))));
        adjustments.create(new CreateRequest(null, null, Type.NORMAL, "Count", null, List.of(line(p, Direction.DECREASE, "1"))));

        var abnormal = adjustments.list(null, null, null, Type.ABNORMAL, PageRequest.of(0, 50));
        assertThat(abnormal.getContent()).isNotEmpty().allMatch(s -> s.type() == Type.ABNORMAL);

        assertThatThrownBy(() -> adjustments.create(new CreateRequest(null, LocalDate.now().plusDays(2), Type.NORMAL, "x", null,
                List.of(line(p, Direction.DECREASE, "1"))))).hasMessageContaining("future");
    }
}
