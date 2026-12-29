package com.ebee.production.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.inventory.dto.LotInfo;
import com.ebee.inventory.service.InventoryService;
import com.ebee.location.entity.Location;
import com.ebee.location.service.LocationService;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.production.dto.ProductionDtos.NeedRow;
import com.ebee.production.dto.ProductionDtos.NeedsResponse;
import com.ebee.production.dto.ProductionDtos.RunDetail;
import com.ebee.production.dto.ProductionDtos.RunIngredient;
import com.ebee.production.dto.ProductionDtos.RunRequest;
import com.ebee.production.dto.ProductionDtos.RunSummary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Production runs. Saving a run takes the ingredients out of stock (oldest or earliest-expiry first),
 * adds the finished goods as one batch costed at ingredients + labour + extra over what was actually
 * made, and keeps the run as a record. All of it happens in one transaction or not at all.
 */
@Service
public class ProductionService {

    private static final String SUMMARY_SELECT =
            "SELECT r.id, r.ref_no, r.run_date, r.recipe_id, r.finished_product_id, p.name AS product_name, r.location_id, "
                    + "l.name AS location_name, r.batches, r.planned_quantity, r.quantity_made, r.quantity_lost, r.total_cost, "
                    + "r.unit_cost, r.lot_number, r.expiry_date, r.created_at "
                    + "FROM production_runs r JOIN products p ON p.id = r.finished_product_id JOIN locations l ON l.id = r.location_id ";

    private record IngredientRow(UUID productId, String name, String itemCode, BigDecimal quantity, BigDecimal wastage) {
    }

    private final JdbcTemplate jdbc;
    private final InventoryService inventoryService;
    private final LocationService locationService;
    private final ProductRepository productRepository;
    private final SecurityService securityService;
    private final com.ebee.accounting.service.AccountingPeriodService periods;

    public ProductionService(JdbcTemplate jdbc, InventoryService inventoryService, LocationService locationService,
                             ProductRepository productRepository, SecurityService securityService,
                             com.ebee.accounting.service.AccountingPeriodService periods) {
        this.jdbc = jdbc;
        this.inventoryService = inventoryService;
        this.locationService = locationService;
        this.productRepository = productRepository;
        this.securityService = securityService;
        this.periods = periods;
    }

    /** A run that makes more than this many times its plan is a typing mistake; it can't be undone. */
    private static final BigDecimal MOST_OVER_PLAN = new BigDecimal("2");

    /** What a run of {@code batches} would use, against stock at the location, before anything is saved. */
    @Transactional(readOnly = true)
    public NeedsResponse needs(UUID recipeId, BigDecimal batches, UUID locationId) {
        Map<String, Object> recipe = recipe(recipeId);
        List<IngredientRow> ingredients = ingredients(recipeId);
        List<UUID> ids = ingredients.stream().map(IngredientRow::productId).toList();
        Map<UUID, BigDecimal> stock = inventoryService.availableAt(locationId, ids);
        Map<UUID, BigDecimal> costs = inventoryService.getAverageCosts(ids);
        List<NeedRow> rows = new ArrayList<>();
        BigDecimal ingredientCost = BigDecimal.ZERO;
        for (IngredientRow i : ingredients) {
            BigDecimal needed = needed(i, batches);
            BigDecimal have = stock.getOrDefault(i.productId(), BigDecimal.ZERO);
            BigDecimal cost = needed.multiply(costs.getOrDefault(i.productId(), BigDecimal.ZERO)).setScale(2, RoundingMode.HALF_UP);
            ingredientCost = ingredientCost.add(cost);
            rows.add(new NeedRow(i.productId(), i.name(), i.itemCode(), needed, have, have.compareTo(needed) < 0, cost));
        }
        BigDecimal labour = ((BigDecimal) recipe.get("extra_cost")).multiply(batches).setScale(2, RoundingMode.HALF_UP);
        BigDecimal planned = ((BigDecimal) recipe.get("output_quantity")).multiply(batches).setScale(3, RoundingMode.HALF_UP);
        return new NeedsResponse(rows, planned, ingredientCost, labour, ingredientCost.add(labour));
    }

    @Transactional
    public RunDetail create(RunRequest r) {
        Map<String, Object> recipe = recipe(r.recipeId());
        if (!Boolean.TRUE.equals(recipe.get("is_active"))) {
            throw new IllegalArgumentException("This recipe is switched off");
        }
        Location location = locationService.resolve(r.locationId(), null);
        LocalDate date = r.runDate() != null ? r.runDate() : LocalDate.now();
        periods.requireBookableDate(date, "a production run");
        UUID finishedId = (UUID) recipe.get("finished_product_id");
        Product finished = productRepository.findById(finishedId).orElseThrow(() -> new ResourceNotFoundException("Product", "id", finishedId));
        List<IngredientRow> ingredients = ingredients(r.recipeId());
        BigDecimal planned = ((BigDecimal) recipe.get("output_quantity")).multiply(r.batches()).setScale(3, RoundingMode.HALF_UP);
        BigDecimal made = r.quantityMade() != null ? r.quantityMade() : planned;
        if (made.compareTo(planned.multiply(MOST_OVER_PLAN)) > 0) {
            throw new IllegalArgumentException("This recipe makes " + planned.stripTrailingZeros().toPlainString() + " and you entered "
                    + made.stripTrailingZeros().toPlainString() + ". Check the quantity made, or raise the number of batches");
        }
        BigDecimal lost = planned.subtract(made).max(BigDecimal.ZERO);

        String refNo = String.format("PRD-%04d", jdbc.queryForObject("SELECT nextval('production_seq')", Long.class));
        List<UUID> ids = ingredients.stream().map(IngredientRow::productId).toList();
        List<BigDecimal> used = ingredients.stream().map(i -> needed(i, r.batches())).toList();
        List<BigDecimal> costs = inventoryService.productionOut(location.getId(), ids, used,
                ids.stream().map(x -> refNo + " - used in " + finished.getName()).toList());

        BigDecimal ingredientCost = costs.stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        BigDecimal labour = ((BigDecimal) recipe.get("extra_cost")).multiply(r.batches()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal extra = r.extraCost() == null ? BigDecimal.ZERO : r.extraCost();
        BigDecimal total = ingredientCost.add(labour).add(extra);
        BigDecimal unitCost = total.divide(made, 4, RoundingMode.HALF_UP);
        String lot = r.lotNumber() == null || r.lotNumber().isBlank() ? refNo : r.lotNumber().trim();
        LocalDate expiry = r.expiryDate();
        if (expiry == null && finished.tracksExpiry() && finished.getShelfLifeDays() != null) {
            expiry = date.plusDays(finished.getShelfLifeDays());
        }
        inventoryService.productionIn(location.getId(), finishedId, made, unitCost, new LotInfo(lot, expiry, date),
                refNo + " - made from recipe", r.newCostPrice());

        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO production_runs (id, ref_no, recipe_id, finished_product_id, location_id, run_date, batches, planned_quantity, "
                        + "quantity_made, quantity_lost, ingredient_cost, labour_cost, extra_cost, total_cost, unit_cost, lot_number, expiry_date, "
                        + "notes, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, refNo, r.recipeId(), finishedId, location.getId(), date, r.batches(), planned, made, lost, ingredientCost, labour, extra,
                total, unitCost, lot, expiry, r.notes() == null || r.notes().isBlank() ? null : r.notes().trim(), currentUserOrNull());
        for (int i = 0; i < ingredients.size(); i++) {
            jdbc.update("INSERT INTO production_run_ingredients (id, run_id, product_id, quantity_used, cost) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID(), id, ingredients.get(i).productId(), used.get(i), costs.get(i).setScale(2, RoundingMode.HALF_UP));
        }
        return get(id);
    }

    @Transactional(readOnly = true)
    public RunDetail get(UUID id) {
        List<RunSummary> found = jdbc.query(SUMMARY_SELECT + "WHERE r.id = ?", (rs, i) -> summary(rs), id);
        if (found.isEmpty()) {
            throw new ResourceNotFoundException("ProductionRun", "id", id);
        }
        Map<String, Object> m = jdbc.queryForMap("SELECT ingredient_cost, labour_cost, extra_cost, notes FROM production_runs WHERE id = ?", id);
        List<RunIngredient> lines = jdbc.query(
                "SELECT x.product_id, p.name, p.item_code, x.quantity_used, x.cost FROM production_run_ingredients x "
                        + "JOIN products p ON p.id = x.product_id WHERE x.run_id = ? ORDER BY p.name",
                (rs, i) -> new RunIngredient(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5)), id);
        return new RunDetail(found.get(0), (BigDecimal) m.get("ingredient_cost"), (BigDecimal) m.get("labour_cost"),
                (BigDecimal) m.get("extra_cost"), (String) m.get("notes"), lines);
    }

    @Transactional(readOnly = true)
    public Page<RunSummary> list(LocalDate from, LocalDate to, UUID recipeId, Pageable pageable) {
        StringBuilder where = new StringBuilder("WHERE 1=1 ");
        List<Object> args = new ArrayList<>();
        if (from != null) {
            where.append("AND r.run_date >= ? ");
            args.add(from);
        }
        if (to != null) {
            where.append("AND r.run_date <= ? ");
            args.add(to);
        }
        if (recipeId != null) {
            where.append("AND r.recipe_id = ? ");
            args.add(recipeId);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM production_runs r " + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(Math.min(Math.max(pageable.getPageSize(), 1), 200));
        pageArgs.add(pageable.getOffset());
        List<RunSummary> content = jdbc.query(SUMMARY_SELECT + where + "ORDER BY r.run_date DESC, r.created_at DESC LIMIT ? OFFSET ?",
                (rs, i) -> summary(rs), pageArgs.toArray());
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    private Map<String, Object> recipe(UUID id) {
        List<Map<String, Object>> found = jdbc.queryForList(
                "SELECT id, finished_product_id, output_quantity, extra_cost, is_active FROM recipes WHERE id = ?", id);
        if (found.isEmpty()) {
            throw new ResourceNotFoundException("Recipe", "id", id);
        }
        return found.get(0);
    }

    private List<IngredientRow> ingredients(UUID recipeId) {
        return jdbc.query("SELECT i.product_id, p.name, p.item_code, i.quantity, i.wastage_percent FROM recipe_ingredients i "
                        + "JOIN products p ON p.id = i.product_id WHERE i.recipe_id = ? ORDER BY p.name",
                (rs, n) -> new IngredientRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5)),
                recipeId);
    }

    private static BigDecimal needed(IngredientRow i, BigDecimal batches) {
        return RecipeService.usedQuantity(i.quantity(), i.wastage()).multiply(batches).setScale(3, RoundingMode.HALF_UP);
    }

    private static RunSummary summary(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RunSummary(rs.getObject("id", UUID.class), rs.getString("ref_no"), rs.getObject("run_date", LocalDate.class),
                rs.getObject("recipe_id", UUID.class), rs.getObject("finished_product_id", UUID.class), rs.getString("product_name"),
                rs.getObject("location_id", UUID.class), rs.getString("location_name"), rs.getBigDecimal("batches"),
                rs.getBigDecimal("planned_quantity"), rs.getBigDecimal("quantity_made"), rs.getBigDecimal("quantity_lost"),
                rs.getBigDecimal("total_cost"), rs.getBigDecimal("unit_cost"), rs.getString("lot_number"),
                rs.getObject("expiry_date", LocalDate.class), rs.getTimestamp("created_at").toLocalDateTime());
    }

    private UUID currentUserOrNull() {
        try {
            return securityService.getCurrentUserId();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
