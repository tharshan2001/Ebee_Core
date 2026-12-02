package com.ebee.production.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.production.dto.ProductionDtos.IngredientInput;
import com.ebee.production.dto.ProductionDtos.IngredientResponse;
import com.ebee.production.dto.ProductionDtos.RecipeRequest;
import com.ebee.production.dto.ProductionDtos.RecipeResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Recipes: how a finished product is made. One recipe per finished product; production runs keep their own copy of what they used. */
@Service
public class RecipeService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final JdbcTemplate jdbc;
    private final ProductRepository productRepository;
    private final InventoryService inventoryService;

    public RecipeService(JdbcTemplate jdbc, ProductRepository productRepository, InventoryService inventoryService) {
        this.jdbc = jdbc;
        this.productRepository = productRepository;
        this.inventoryService = inventoryService;
    }

    @Transactional(readOnly = true)
    public List<RecipeResponse> list() {
        List<UUID> ids = jdbc.queryForList("SELECT r.id FROM recipes r JOIN products p ON p.id = r.finished_product_id ORDER BY p.name", UUID.class);
        return ids.stream().map(this::get).toList();
    }

    @Transactional(readOnly = true)
    public RecipeResponse get(UUID id) {
        List<Map<String, Object>> head = jdbc.queryForList(
                "SELECT r.id, r.finished_product_id, p.name, p.item_code, r.output_quantity, r.extra_cost, r.notes, r.is_active "
                        + "FROM recipes r JOIN products p ON p.id = r.finished_product_id WHERE r.id = ?", id);
        if (head.isEmpty()) {
            throw new ResourceNotFoundException("Recipe", "id", id);
        }
        Map<String, Object> h = head.get(0);
        List<Object[]> rows = jdbc.query(
                "SELECT i.product_id, p.name, p.item_code, i.quantity, i.wastage_percent FROM recipe_ingredients i "
                        + "JOIN products p ON p.id = i.product_id WHERE i.recipe_id = ? ORDER BY p.name",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5)}, id);
        Map<UUID, BigDecimal> costs = inventoryService.getAverageCosts(rows.stream().map(r -> (UUID) r[0]).toList());
        List<IngredientResponse> ingredients = new ArrayList<>();
        BigDecimal perBatch = BigDecimal.ZERO;
        for (Object[] r : rows) {
            BigDecimal qty = (BigDecimal) r[3];
            BigDecimal waste = (BigDecimal) r[4];
            BigDecimal used = usedQuantity(qty, waste);
            BigDecimal each = costs.getOrDefault((UUID) r[0], BigDecimal.ZERO);
            BigDecimal cost = used.multiply(each).setScale(2, RoundingMode.HALF_UP);
            perBatch = perBatch.add(cost);
            ingredients.add(new IngredientResponse((UUID) r[0], (String) r[1], (String) r[2], qty, waste, used, each, cost));
        }
        BigDecimal extra = (BigDecimal) h.get("extra_cost");
        BigDecimal output = (BigDecimal) h.get("output_quantity");
        BigDecimal batchCost = perBatch.add(extra);
        return new RecipeResponse((UUID) h.get("id"), (UUID) h.get("finished_product_id"), (String) h.get("name"), (String) h.get("item_code"),
                output, extra, (String) h.get("notes"), Boolean.TRUE.equals(h.get("is_active")), ingredients,
                batchCost.setScale(2, RoundingMode.HALF_UP), batchCost.divide(output, 4, RoundingMode.HALF_UP));
    }

    @Transactional
    public RecipeResponse create(RecipeRequest r) {
        if (r.finishedProductId() == null) {
            throw new IllegalArgumentException("Choose the finished product");
        }
        Product finished = productRepository.findById(r.finishedProductId())
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", r.finishedProductId()));
        if (finished.isVariableHeader()) {
            throw new IllegalArgumentException("'" + finished.getName() + "' has variations. Make a recipe for one of them.");
        }
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM recipes WHERE finished_product_id = ?", Integer.class, finished.getId());
        if (existing != null && existing > 0) {
            throw new IllegalArgumentException("'" + finished.getName() + "' already has a recipe. Edit that one.");
        }
        checkIngredients(finished.getId(), r.ingredients());
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, finished_product_id, output_quantity, extra_cost, notes, is_active) VALUES (?, ?, ?, ?, ?, ?)",
                id, finished.getId(), r.outputQuantity(), r.extraCost() == null ? BigDecimal.ZERO : r.extraCost(), blankToNull(r.notes()),
                r.active() == null || r.active());
        replaceIngredients(id, r.ingredients());
        return get(id);
    }

    @Transactional
    public RecipeResponse update(UUID id, RecipeRequest r) {
        UUID finishedId = finishedProductOf(id);
        checkIngredients(finishedId, r.ingredients());
        jdbc.update("UPDATE recipes SET output_quantity = ?, extra_cost = ?, notes = ?, is_active = ?, updated_at = NOW() WHERE id = ?",
                r.outputQuantity(), r.extraCost() == null ? BigDecimal.ZERO : r.extraCost(), blankToNull(r.notes()),
                r.active() == null || r.active(), id);
        replaceIngredients(id, r.ingredients());
        return get(id);
    }

    /** A recipe that no run used is removed; one that was used is switched off instead. */
    @Transactional
    public void delete(UUID id) {
        finishedProductOf(id);
        Integer runs = jdbc.queryForObject("SELECT COUNT(*) FROM production_runs WHERE recipe_id = ?", Integer.class, id);
        if (runs != null && runs > 0) {
            jdbc.update("UPDATE recipes SET is_active = FALSE, updated_at = NOW() WHERE id = ?", id);
        } else {
            jdbc.update("DELETE FROM recipes WHERE id = ?", id);
        }
    }

    /** Units of an ingredient used for one batch: the recipe quantity plus its wastage. */
    public static BigDecimal usedQuantity(BigDecimal quantity, BigDecimal wastagePercent) {
        BigDecimal w = wastagePercent == null ? BigDecimal.ZERO : wastagePercent;
        return quantity.multiply(BigDecimal.ONE.add(w.divide(HUNDRED, 6, RoundingMode.HALF_UP))).setScale(3, RoundingMode.HALF_UP);
    }

    private UUID finishedProductOf(UUID recipeId) {
        List<UUID> found = jdbc.queryForList("SELECT finished_product_id FROM recipes WHERE id = ?", UUID.class, recipeId);
        if (found.isEmpty()) {
            throw new ResourceNotFoundException("Recipe", "id", recipeId);
        }
        return found.get(0);
    }

    private void checkIngredients(UUID finishedId, List<IngredientInput> ingredients) {
        Set<UUID> seen = new HashSet<>();
        Map<UUID, Product> products = productRepository.findAllById(ingredients.stream().map(IngredientInput::productId).distinct().toList())
                .stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        for (IngredientInput in : ingredients) {
            Product p = products.get(in.productId());
            if (p == null) {
                throw new ResourceNotFoundException("Product", "id", in.productId());
            }
            if (p.isVariableHeader()) {
                throw new IllegalArgumentException("'" + p.getName() + "' has variations. Use one of them as the ingredient.");
            }
            if (in.productId().equals(finishedId)) {
                throw new IllegalArgumentException("A product can't be an ingredient of itself");
            }
            if (!seen.add(in.productId())) {
                throw new IllegalArgumentException("'" + p.getName() + "' is listed twice");
            }
        }
        // An ingredient that is itself made from the finished product would make the recipes loop.
        Map<UUID, List<UUID>> uses = new HashMap<>();
        jdbc.query("SELECT r.finished_product_id, i.product_id FROM recipes r JOIN recipe_ingredients i ON i.recipe_id = r.id",
                rs -> { uses.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(rs.getObject(2, UUID.class)); });
        Deque<UUID> todo = new ArrayDeque<>(seen);
        Set<UUID> visited = new HashSet<>();
        while (!todo.isEmpty()) {
            UUID next = todo.pop();
            if (!visited.add(next)) {
                continue;
            }
            for (UUID sub : uses.getOrDefault(next, List.of())) {
                if (sub.equals(finishedId)) {
                    throw new IllegalArgumentException("These recipes would make each other: an ingredient is made from the finished product");
                }
                todo.push(sub);
            }
        }
    }

    private void replaceIngredients(UUID recipeId, List<IngredientInput> ingredients) {
        jdbc.update("DELETE FROM recipe_ingredients WHERE recipe_id = ?", recipeId);
        for (IngredientInput in : ingredients) {
            jdbc.update("INSERT INTO recipe_ingredients (id, recipe_id, product_id, quantity, wastage_percent) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID(), recipeId, in.productId(), in.quantity(), in.wastagePercent() == null ? BigDecimal.ZERO : in.wastagePercent());
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
