package com.ebee.export.service;

import com.ebee.audit.enums.AuditCategory;
import com.ebee.export.dto.TableFile;
import com.ebee.product.dto.ProductListFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The tables behind the Download buttons. Each one reads straight from the database and returns plain
 * rows; filters match the ones on the page the button sits on. Capped so a huge export can't exhaust memory.
 */
@Service
public class ExportService {

    private static final int MAX_ROWS = 200_000;

    private final JdbcTemplate jdbc;

    public ExportService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public TableFile products(ProductListFilter filter) {
        // Same rules as the product list (ProductRepository.LIST_FILTER).
        String available = "(SELECT SUM(i.quantity - i.reserved_quantity) FROM inventory i WHERE i.product_id = p.id)";
        String reorderReached = "EXISTS (SELECT 1 FROM inventory r WHERE r.product_id = p.id AND r.reorder_level IS NOT NULL "
                + "AND r.quantity - r.reserved_quantity <= r.reorder_level)";
        Filter where = new Filter();
        if (!filter.search().isEmpty()) {
            where.raw("AND (LOWER(p.name) LIKE LOWER(CONCAT('%', ?::text, '%')) OR LOWER(p.item_code) LIKE LOWER(CONCAT('%', ?::text, '%'))) ",
                    List.of(filter.search(), filter.search()));
        }
        where.equalsText("p.category", filter.category());
        if (!filter.active().isEmpty()) {
            where.raw("AND p.is_active = ? ", List.of(Boolean.valueOf(filter.active())));
        }
        switch (filter.stock()) {
            case "out" -> where.raw("AND " + available + " <= 0 ", List.of());
            case "low" -> where.raw("AND " + available + " > 0 AND " + reorderReached + " ", List.of());
            case "in" -> where.raw("AND " + available + " > 0 AND NOT " + reorderReached + " ", List.of());
            default -> { }
        }
        return table("products",
                List.of("Name", "Item code", "Type", "Variation of (code)", "Variation", "Category", "Sub-category", "Brand", "Unit",
                        "Price", "Cost price", "Alert quantity", "Shelf life (days)", "Weight (kg)", "Not for selling", "Tracks expiry",
                        "Active", "On hand (all locations)"),
                "SELECT p.name, p.item_code, p.product_type, par.item_code, p.variation_name, p.category, p.sub_category, p.brand, u.short_name, "
                        + "p.price, p.cost_price, p.alert_quantity, p.shelf_life_days, p.weight, p.not_for_selling, p.tracks_expiry, p.is_active, "
                        + "COALESCE((SELECT SUM(i.quantity) FROM inventory i WHERE i.product_id = p.id), 0) "
                        + "FROM products p LEFT JOIN products par ON par.id = p.parent_product_id LEFT JOIN units u ON u.id = p.unit_id "
                        + "WHERE 1 = 1 " + where.sql + "ORDER BY p.name LIMIT " + MAX_ROWS, where.args.toArray());
    }

    @Transactional(readOnly = true)
    public TableFile combos() {
        return table("combos",
                List.of("Combo code", "Combo", "Active", "Selling price", "Profit margin %", "Item code", "Item", "Quantity", "Item cost price"),
                "SELECT c.item_code, c.name, c.is_active, c.selling_price, c.profit_percent, p.item_code, p.name, ci.quantity, p.cost_price "
                        + "FROM combos c JOIN combo_items ci ON ci.combo_id = c.id JOIN products p ON p.id = ci.product_id "
                        + "ORDER BY c.name, p.name LIMIT " + MAX_ROWS);
    }

    @Transactional(readOnly = true)
    public TableFile stock() {
        return table("stock-on-hand",
                List.of("Product", "Item code", "Location", "On hand", "Reserved", "Available", "Average cost", "Value"),
                "SELECT p.name, p.item_code, l.name, i.quantity, i.reserved_quantity, i.quantity - i.reserved_quantity, i.average_cost, "
                        + "i.quantity * i.average_cost FROM inventory i JOIN products p ON p.id = i.product_id JOIN locations l ON l.id = i.location_id "
                        + "ORDER BY p.name, l.name LIMIT " + MAX_ROWS);
    }

    @Transactional(readOnly = true)
    public TableFile stockAdjustments(LocalDate from, LocalDate to, UUID locationId, String type) {
        Filter f = new Filter();
        f.dateRange("a.adjustment_date", from, to);
        f.equalsUuid("a.location_id", locationId);
        f.equalsText("a.adjustment_type", type);
        return table("stock-adjustments",
                List.of("Ref no", "Date", "Location", "Type", "Reason", "Amount recovered", "Item code", "Product", "Direction", "Quantity",
                        "Unit cost", "Value", "Lot", "Expiry"),
                "SELECT a.ref_no, a.adjustment_date, l.name, a.adjustment_type, a.reason, a.amount_recovered, p.item_code, p.name, x.direction, "
                        + "x.quantity, x.unit_cost, x.line_value, x.lot_number, x.expiry_date FROM stock_adjustment_lines x "
                        + "JOIN stock_adjustments a ON a.id = x.adjustment_id JOIN locations l ON l.id = a.location_id JOIN products p ON p.id = x.product_id "
                        + "WHERE 1=1 " + f.sql + "ORDER BY a.adjustment_date DESC, a.ref_no, p.name LIMIT " + MAX_ROWS, f.args.toArray());
    }

    @Transactional(readOnly = true)
    public TableFile productionRuns(LocalDate from, LocalDate to, UUID recipeId, UUID locationId) {
        Filter f = new Filter();
        f.dateRange("r.run_date", from, to);
        f.equalsUuid("r.recipe_id", recipeId);
        f.equalsUuid("r.location_id", locationId);
        return table("production-runs",
                List.of("Ref no", "Date", "Product", "Location", "Batches", "Planned", "Made", "Lost", "Ingredient cost", "Labour", "Extra cost",
                        "Total cost", "Cost per piece", "Lot", "Expiry", "Ingredient", "Quantity used", "Ingredient cost (line)"),
                "SELECT r.ref_no, r.run_date, fp.name, l.name, r.batches, r.planned_quantity, r.quantity_made, r.quantity_lost, r.ingredient_cost, "
                        + "r.labour_cost, r.extra_cost, r.total_cost, r.unit_cost, r.lot_number, r.expiry_date, ip.name, x.quantity_used, x.cost "
                        + "FROM production_runs r JOIN products fp ON fp.id = r.finished_product_id JOIN locations l ON l.id = r.location_id "
                        + "LEFT JOIN production_run_ingredients x ON x.run_id = r.id LEFT JOIN products ip ON ip.id = x.product_id "
                        + "WHERE 1=1 " + f.sql + "ORDER BY r.run_date DESC, r.ref_no, ip.name LIMIT " + MAX_ROWS, f.args.toArray());
    }

    @Transactional(readOnly = true)
    public TableFile recipes() {
        return table("recipes",
                List.of("Finished product", "Item code", "One batch makes", "Labour and overhead per batch", "Active", "Ingredient",
                        "Ingredient code", "Quantity per batch", "Wastage %"),
                "SELECT fp.name, fp.item_code, r.output_quantity, r.extra_cost, r.is_active, ip.name, ip.item_code, i.quantity, i.wastage_percent "
                        + "FROM recipes r JOIN products fp ON fp.id = r.finished_product_id JOIN recipe_ingredients i ON i.recipe_id = r.id "
                        + "JOIN products ip ON ip.id = i.product_id ORDER BY fp.name, ip.name LIMIT " + MAX_ROWS);
    }

    @Transactional(readOnly = true)
    /** The same orders as the office's list for these filters ({@link com.ebee.order.repository.OrderRepository#LIST_FILTER}). */
    public TableFile orders(LocalDate from, LocalDate to, String status, String search) {
        Filter f = new Filter();
        f.dateRange("CAST(o.created_at AS date)", from, to);
        f.equalsText("o.status", status);
        if (search != null && !search.isBlank()) {
            String like = "%" + search.trim().toLowerCase(java.util.Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            f.raw("AND (LOWER(o.order_number) LIKE ? ESCAPE '!' "
                    + "OR LOWER(CONCAT(c.first_name, ' ', c.last_name)) LIKE ? ESCAPE '!' "
                    + "OR c.phone_number LIKE ? ESCAPE '!' OR c.phone_number_2 LIKE ? ESCAPE '!' "
                    + "OR LOWER(CONCAT(u.first_name, ' ', u.last_name)) LIKE ? ESCAPE '!') ", java.util.Collections.nCopies(5, like));
        }
        return table("orders",
                List.of("Order no", "Date", "Customer", "Phone", "Agent", "Status", "Payment status", "Payment method", "Item code", "Item",
                        "Quantity", "Unit price", "Line total", "Tax", "Order total"),
                "SELECT o.order_number, o.created_at, TRIM(COALESCE(c.first_name, '') || ' ' || COALESCE(c.last_name, '')), c.phone_number, a.agent_code, "
                        + "o.status, o.payment_status, o.payment_method, COALESCE(p.item_code, cb.item_code), COALESCE(p.name, cb.name), "
                        + "oi.quantity, oi.unit_price, oi.subtotal, oi.tax_amount, o.total_amount FROM orders o JOIN order_items oi ON oi.order_id = o.id "
                        + "LEFT JOIN products p ON p.id = oi.product_id LEFT JOIN combos cb ON cb.id = oi.combo_id "
                        + "LEFT JOIN customers c ON c.id = o.customer_id LEFT JOIN agents a ON a.id = o.agent_id "
                        + "LEFT JOIN users u ON u.id = a.user_id "
                        + "WHERE 1=1 " + f.sql + "ORDER BY o.created_at DESC, o.order_number LIMIT " + MAX_ROWS, f.args.toArray());
    }

    public TableFile activity(LocalDate from, LocalDate to, String category, String search, boolean includeGeneric) {
        Filter f = new Filter();
        f.dateRange("CAST(a.created_at AS date)", from, to);
        AuditCategory cat = AuditCategory.parse(category);
        if (cat != null) {
            List<String> actions = cat.actions().stream().map(Enum::name).toList();
            List<String> types = List.copyOf(cat.entityTypes());
            List<String> security = AuditCategory.securityActions().stream().map(Enum::name).toList();
            StringBuilder cond = new StringBuilder("AND (");
            List<Object> args = new ArrayList<>();
            if (!actions.isEmpty()) {
                cond.append("a.action IN (").append(marks(actions.size())).append(") OR ");
                args.addAll(actions);
            }
            cond.append("a.entity_type IN (").append(marks(types.size())).append(")");
            args.addAll(types);
            if (cat != AuditCategory.SECURITY) {
                cond.append(" AND a.action NOT IN (").append(marks(security.size())).append(")");
                args.addAll(security);
            }
            cond.append(") ");
            f.raw(cond.toString(), args);
        }
        if (search != null && !search.isBlank()) {
            String like = "%" + search.trim().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            f.raw("AND (LOWER(a.summary) LIKE ? OR LOWER(a.performed_by_email) LIKE ?) ", List.of(like, like));
        }
        if (!includeGeneric) {
            f.raw("AND a.generic = FALSE ", List.of());
        }
        return table("activity",
                List.of("Time", "Who", "Role", "Action", "What happened", "Record type", "Record id", "IP address"),
                "SELECT a.created_at, COALESCE(a.performed_by_email, 'system'), a.performed_by_role, a.action, a.summary, "
                        + "a.entity_type, a.entity_id, a.ip_address FROM audit_logs a WHERE 1=1 " + f.sql
                        + "ORDER BY a.created_at DESC LIMIT " + MAX_ROWS, f.args.toArray());
    }

    private static String marks(int n) {
        return String.join(", ", java.util.Collections.nCopies(n, "?"));
    }

    private TableFile table(String name, List<String> headers, String sql, Object... args) {
        int columns = headers.size();
        List<List<Object>> rows = jdbc.query(sql, (ResultSet rs, int n) -> row(rs, columns), args);
        return new TableFile(name, headers, rows);
    }

    private static List<Object> row(ResultSet rs, int columns) throws SQLException {
        List<Object> out = new ArrayList<>(columns);
        for (int c = 1; c <= columns; c++) {
            Object v = rs.getObject(c);
            if (v instanceof java.sql.Timestamp ts) {
                v = ts.toLocalDateTime().toString().replace('T', ' ');
            } else if (v instanceof java.sql.Date d) {
                v = d.toLocalDate().toString();
            }
            out.add(v);
        }
        return out;
    }

    /** Builds the optional WHERE parts (and their arguments) for a page's filters. */
    private static final class Filter {
        final StringBuilder sqlBuilder = new StringBuilder();
        final List<Object> args = new ArrayList<>();
        String sql = "";

        void dateRange(String column, LocalDate from, LocalDate to) {
            if (from != null) {
                add("AND " + column + " >= ? ", from);
            }
            if (to != null) {
                add("AND " + column + " <= ? ", to);
            }
        }

        void equalsUuid(String column, UUID value) {
            if (value != null) {
                add("AND " + column + " = ? ", value);
            }
        }

        void equalsText(String column, String value) {
            if (value != null && !value.isBlank()) {
                add("AND " + column + " = ? ", value.trim());
            }
        }

        void raw(String part, List<Object> partArgs) {
            sqlBuilder.append(part);
            args.addAll(partArgs);
            sql = sqlBuilder.toString();
        }

        private void add(String part, Object arg) {
            sqlBuilder.append(part);
            args.add(arg);
            sql = sqlBuilder.toString();
        }
    }
}
