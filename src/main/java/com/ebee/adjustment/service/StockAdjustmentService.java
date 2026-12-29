package com.ebee.adjustment.service;

import com.ebee.adjustment.dto.AdjustmentDtos.CreateRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.Detail;
import com.ebee.adjustment.dto.AdjustmentDtos.Direction;
import com.ebee.adjustment.dto.AdjustmentDtos.LineRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.LineResponse;
import com.ebee.adjustment.dto.AdjustmentDtos.Summary;
import com.ebee.adjustment.dto.AdjustmentDtos.Type;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.inventory.dto.InventoryResponse;
import com.ebee.inventory.dto.LotInfo;
import com.ebee.inventory.service.InventoryService;
import com.ebee.location.entity.Location;
import com.ebee.location.service.LocationService;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.stock.dto.StockRequest;
import com.ebee.stock.enums.StockMovementType;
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
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Stock adjustment documents. Saving posts all the lines to stock in one transaction (nothing is
 * saved if any line would take stock below zero or below what is reserved) and keeps the document
 * as the record of why.
 */
@Service
public class StockAdjustmentService {

    private static final String NET_LOSS =
            "(SELECT COALESCE(SUM(CASE WHEN x.direction = 'DECREASE' THEN x.line_value ELSE -x.line_value END), 0) "
                    + "   FROM stock_adjustment_lines x WHERE x.adjustment_id = a.id)";

    private static final String SUMMARY_SELECT =
            "SELECT a.id, a.ref_no, a.adjustment_date, a.location_id, l.name AS location_name, a.adjustment_type, a.reason, "
                    + "a.amount_recovered, a.created_at, "
                    + "(SELECT COUNT(*) FROM stock_adjustment_lines x WHERE x.adjustment_id = a.id) AS item_count, "
                    + NET_LOSS + " AS net_loss "
                    + "FROM stock_adjustments a JOIN locations l ON l.id = a.location_id ";

    /**
     * Cost of stock lost to abnormal adjustments (damage, theft, spoilage) dated in the range, less
     * anything recovered (insurance, supplier credit), plus expired stock written off. Normal count
     * corrections are not a loss.
     */
    @Transactional(readOnly = true)
    public BigDecimal sumStockLosses(LocalDate from, LocalDate to) {
        BigDecimal loss = jdbc.queryForObject(
                "SELECT COALESCE(SUM(GREATEST(" + NET_LOSS + " - a.amount_recovered, 0)), 0) FROM stock_adjustments a "
                        + "WHERE a.adjustment_type = 'ABNORMAL' AND a.adjustment_date BETWEEN ? AND ?",
                BigDecimal.class, from, to);
        // Expired stock written off in the period, at the cost it was held at.
        BigDecimal expired = jdbc.queryForObject(
                "SELECT COALESCE(SUM(cost_value), 0) FROM stock WHERE movement_type = 'EXPIRED' "
                        + "AND created_at >= ? AND created_at < ?",
                BigDecimal.class, from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        return (loss == null ? BigDecimal.ZERO : loss).add(expired == null ? BigDecimal.ZERO
                : expired.setScale(2, RoundingMode.HALF_UP));
    }

    /** The part of the abnormal losses that insurance or a supplier made good (already off {@link #sumStockLosses}). */
    @Transactional(readOnly = true)
    public BigDecimal sumRecovered(LocalDate from, LocalDate to) {
        return jdbc.queryForObject(
                "SELECT COALESCE(SUM(LEAST(a.amount_recovered, GREATEST(" + NET_LOSS + ", 0))), 0) FROM stock_adjustments a "
                        + "WHERE a.adjustment_type = 'ABNORMAL' AND a.adjustment_date BETWEEN ? AND ?",
                BigDecimal.class, from, to);
    }

    private final JdbcTemplate jdbc;
    private final InventoryService inventoryService;
    private final LocationService locationService;
    private final ProductRepository productRepository;
    private final SecurityService securityService;
    private final com.ebee.accounting.service.AccountingPeriodService periods;
    private final com.ebee.finance.service.MoneyAccountService moneyAccounts;

    public StockAdjustmentService(JdbcTemplate jdbc, InventoryService inventoryService, LocationService locationService,
                                  ProductRepository productRepository, SecurityService securityService,
                                  com.ebee.accounting.service.AccountingPeriodService periods,
                                  com.ebee.finance.service.MoneyAccountService moneyAccounts) {
        this.jdbc = jdbc;
        this.inventoryService = inventoryService;
        this.locationService = locationService;
        this.productRepository = productRepository;
        this.securityService = securityService;
        this.periods = periods;
        this.moneyAccounts = moneyAccounts;
    }

    @Transactional
    public Detail create(CreateRequest request) {
        Location location = locationService.resolve(request.locationId(), null);
        LocalDate date = request.adjustmentDate() != null ? request.adjustmentDate() : LocalDate.now();
        periods.requireBookableDate(date, "a stock adjustment");
        Map<UUID, Product> products = productRepository.findAllById(
                request.lines().stream().map(LineRequest::productId).distinct().toList()).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        for (LineRequest line : request.lines()) {
            Product p = products.get(line.productId());
            if (p == null) {
                throw new ResourceNotFoundException("Product", "id", line.productId());
            }
            if (p.isVariableHeader()) {
                throw new IllegalArgumentException("'" + p.getName() + "' has variations. Adjust one of them.");
            }
        }

        Long seq = jdbc.queryForObject("SELECT nextval('stock_adjustment_seq')", Long.class);
        String refNo = String.format("ADJ-%04d", seq);
        UUID id = UUID.randomUUID();
        BigDecimal recovered = request.amountRecovered() == null ? BigDecimal.ZERO : request.amountRecovered();
        jdbc.update("INSERT INTO stock_adjustments (id, ref_no, location_id, adjustment_date, adjustment_type, reason, "
                        + "amount_recovered, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, refNo, location.getId(), date, request.type().name(), request.reason().trim(), recovered,
                currentUserOrNull());
        if (recovered.signum() > 0 && request.type() != Type.ABNORMAL) {
            throw new IllegalArgumentException("Money is only recovered on lost or damaged stock (an abnormal adjustment)");
        }

        String note = refNo + " - " + request.reason().trim();
        List<LineRequest> decreases = request.lines().stream().filter(l -> l.direction() == Direction.DECREASE).toList();
        List<LineRequest> increases = request.lines().stream().filter(l -> l.direction() == Direction.INCREASE).toList();

        List<LineRow> rows = new ArrayList<>();
        if (!decreases.isEmpty()) {
            StockMovementType type = request.type() == Type.ABNORMAL ? StockMovementType.DAMAGE : StockMovementType.ADJUSTMENT;
            List<BigDecimal> costs = inventoryService.adjustOut(location.getId(), type,
                    decreases.stream().map(LineRequest::productId).toList(),
                    decreases.stream().map(LineRequest::quantity).toList(),
                    decreases.stream().map(l -> note).toList());
            for (int i = 0; i < decreases.size(); i++) {
                LineRequest l = decreases.get(i);
                BigDecimal value = costs.get(i).setScale(2, RoundingMode.HALF_UP);
                rows.add(new LineRow(l, l.quantity().signum() == 0 ? BigDecimal.ZERO
                        : costs.get(i).divide(l.quantity(), 4, RoundingMode.HALF_UP), value));
            }
        }
        if (!increases.isEmpty()) {
            List<UUID> ids = increases.stream().map(LineRequest::productId).toList();
            Map<UUID, BigDecimal> averages = inventoryService.getAverageCosts(ids);
            List<BigDecimal> unitCosts = new ArrayList<>();
            for (LineRequest l : increases) {
                unitCosts.add(l.unitCost() != null ? l.unitCost() : averages.getOrDefault(l.productId(), BigDecimal.ZERO));
            }
            inventoryService.adjustIn(location.getId(), ids, increases.stream().map(LineRequest::quantity).toList(), unitCosts,
                    increases.stream().map(l -> new LotInfo(l.lotNumber(), l.expiryDate(), null)).toList(),
                    increases.stream().map(l -> note).toList());
            inventoryService.costFollowsStock(location.getId(),
                    increases.stream().filter(l -> l.unitCost() != null).map(LineRequest::productId).toList());
            for (int i = 0; i < increases.size(); i++) {
                LineRequest l = increases.get(i);
                rows.add(new LineRow(l, unitCosts.get(i), unitCosts.get(i).multiply(l.quantity()).setScale(2, RoundingMode.HALF_UP)));
            }
        }
        for (LineRow r : rows) {
            jdbc.update("INSERT INTO stock_adjustment_lines (id, adjustment_id, product_id, direction, quantity, unit_cost, "
                            + "line_value, lot_number, expiry_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID(), id, r.line.productId(), r.line.direction().name(), r.line.quantity(), r.unitCost,
                    r.value, r.line.direction() == Direction.INCREASE ? blankToNull(r.line.lotNumber()) : null,
                    r.line.direction() == Direction.INCREASE ? r.line.expiryDate() : null);
        }
        if (recovered.signum() > 0) {
            BigDecimal loss = rows.stream()
                    .map(r -> r.line.direction() == Direction.DECREASE ? r.value : r.value.negate())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (recovered.compareTo(loss) > 0) {
                throw new IllegalArgumentException("The amount recovered (" + recovered + ") is more than the loss (" + loss + ")");
            }
            moneyAccounts.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.IN, recovered, "BANK_TRANSFER",
                    request.recoveredAccountId(), com.ebee.finance.entity.AccountTransaction.Type.LOSS_RECOVERY,
                    "STOCK_ADJUSTMENT", id, "Recovered on " + note, date);
        }
        return get(id);
    }

    /**
     * The "Adjust stock" window of a product. Stock taken out there (damaged, or gone without a sale) is a
     * loss, so it is kept as a stock adjustment and reaches the profit; the rest only changes the count.
     */
    @Transactional
    public InventoryResponse adjustFromProduct(StockRequest request) {
        boolean out = request.getQuantityChange().signum() < 0;
        switch (request.getMovementType()) {
            case IN -> {
                if (out) {
                    throw new IllegalArgumentException("Stock In adds stock; the quantity can't be negative");
                }
            }
            case ADJUSTMENT -> { }
            case OUT, RETURN, DAMAGE -> {
                if (!out) {
                    throw new IllegalArgumentException("This type takes stock out; the quantity must be negative");
                }
                create(new CreateRequest(request.getLocationId(), null, Type.ABNORMAL, request.getNotes(), null,
                        List.of(new LineRequest(request.getProductId(), Direction.DECREASE,
                                request.getQuantityChange().negate(), null, null, null))));
                return inventoryService.getInventoryAt(request.getProductId(), request.getLocationId());
            }
            default -> throw new IllegalArgumentException(
                    "This stock change is made where it happens (a purchase order, a sale or a production run)");
        }
        return inventoryService.adjustStock(request);
    }

    @Transactional(readOnly = true)
    public Detail get(UUID id) {
        List<Summary> found = jdbc.query(SUMMARY_SELECT + "WHERE a.id = ?", (rs, i) -> summary(rs), id);
        if (found.isEmpty()) {
            throw new ResourceNotFoundException("StockAdjustment", "id", id);
        }
        List<LineResponse> lines = jdbc.query(
                "SELECT x.product_id, p.name, p.item_code, x.direction, x.quantity, x.unit_cost, x.line_value, x.lot_number, x.expiry_date "
                        + "FROM stock_adjustment_lines x JOIN products p ON p.id = x.product_id WHERE x.adjustment_id = ? ORDER BY x.direction DESC, p.name",
                (rs, i) -> new LineResponse(rs.getObject("product_id", UUID.class), rs.getString("name"), rs.getString("item_code"),
                        Direction.valueOf(rs.getString("direction")), rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_cost"),
                        rs.getBigDecimal("line_value"), rs.getString("lot_number"),
                        rs.getObject("expiry_date", LocalDate.class)), id);
        return new Detail(found.get(0), lines);
    }

    @Transactional(readOnly = true)
    public Page<Summary> list(LocalDate from, LocalDate to, UUID locationId, Type type, Pageable pageable) {
        StringBuilder where = new StringBuilder("WHERE 1=1 ");
        List<Object> args = new ArrayList<>();
        if (from != null) {
            where.append("AND a.adjustment_date >= ? ");
            args.add(from);
        }
        if (to != null) {
            where.append("AND a.adjustment_date <= ? ");
            args.add(to);
        }
        if (locationId != null) {
            where.append("AND a.location_id = ? ");
            args.add(locationId);
        }
        if (type != null) {
            where.append("AND a.adjustment_type = ? ");
            args.add(type.name());
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM stock_adjustments a " + where, Long.class, args.toArray());
        int size = Math.min(Math.max(pageable.getPageSize(), 1), 200);
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add(pageable.getOffset());
        List<Summary> content = jdbc.query(SUMMARY_SELECT + where + "ORDER BY a.adjustment_date DESC, a.created_at DESC LIMIT ? OFFSET ?",
                (rs, i) -> summary(rs), pageArgs.toArray());
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    private static Summary summary(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Summary(rs.getObject("id", UUID.class), rs.getString("ref_no"), rs.getObject("adjustment_date", LocalDate.class),
                rs.getObject("location_id", UUID.class), rs.getString("location_name"), Type.valueOf(rs.getString("adjustment_type")),
                rs.getString("reason"), rs.getBigDecimal("amount_recovered"), rs.getInt("item_count"), rs.getBigDecimal("net_loss"),
                rs.getTimestamp("created_at").toLocalDateTime());
    }

    private UUID currentUserOrNull() {
        try {
            return securityService.getCurrentUserId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private record LineRow(LineRequest line, BigDecimal unitCost, BigDecimal value) {
    }
}
