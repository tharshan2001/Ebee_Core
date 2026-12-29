package com.ebee.inventory.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.inventory.dto.InventoryLayerResponse;
import com.ebee.inventory.dto.InventoryResponse;
import com.ebee.inventory.entity.Inventory;
import com.ebee.inventory.entity.InventoryLayer;
import com.ebee.inventory.mapper.InventoryMapper;
import com.ebee.inventory.repository.InventoryLayerRepository;
import com.ebee.inventory.repository.InventoryRepository;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.stock.dto.StockRequest;
import com.ebee.stock.dto.StockResponse;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.stock.entity.Stock;
import com.ebee.stock.mapper.StockMapper;
import com.ebee.stock.repository.StockRepository;
import com.ebee.stock.service.StockMovementRecorder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import lombok.RequiredArgsConstructor;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.Collection;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class InventoryService {

    private final InventoryRepository inventoryRepository;
    private final InventoryLayerRepository inventoryLayerRepository;
    private final ProductRepository productRepository;
    private final InventoryMapper inventoryMapper;
    private final StockMapper stockMapper;
    private final StockRepository stockRepository;
    private final StockMovementRecorder stockMovementRecorder;
    private final InventoryAlertService inventoryAlertService;
    private final com.ebee.location.service.LocationService locationService;
    private final com.ebee.accounting.service.AccountingPeriodService accountingPeriodService;

    // ── location helpers ───────────────────────────────────────────────

    private UUID loc(UUID locationId) {
        return locationId != null ? locationId : locationService.defaultLocation().getId();
    }

    /** Stock row for a product at a location (default location when null). */
    private Inventory inventoryAt(UUID productId, UUID locationId) {
        UUID l = loc(locationId);
        return inventoryRepository.findByProductIdAndLocationId(productId, l)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory", "productId", productId));
    }

    /**
     * Stock row for a product at a location, locked (SELECT … FOR UPDATE) for the rest of the
     * transaction. Every path that changes quantity or reserved quantity uses this, so concurrent
     * orders for the same product queue up instead of failing on version conflicts.
     */
    private Inventory lockedInventoryAt(UUID productId, UUID locationId) {
        return inventoryRepository.findByProductIdWithLock(productId, loc(locationId))
                .orElseThrow(() -> new ResourceNotFoundException("Inventory", "productId", productId));
    }

    private static void requirePositive(BigDecimal quantity) {
        if (quantity == null || quantity.signum() <= 0) {
            throw new IllegalArgumentException("Quantity must be more than zero");
        }
    }

    /** Stock row for a product at a location, created empty if the product has never been there. */
    private Inventory ensureInventory(Product product, com.ebee.location.entity.Location location) {
        return inventoryRepository.findByProductIdAndLocationId(product.getId(), location.getId())
                .orElseGet(() -> inventoryRepository.save(Inventory.builder()
                        .product(product)
                        .location(location)
                        .quantity(BigDecimal.ZERO)
                        .reservedQuantity(BigDecimal.ZERO)
                        .reorderLevel(product.getAlertQuantity())
                        .averageCost(BigDecimal.ZERO)
                        .build()));
    }

    /** Set the low-stock threshold on every stock row of a product (null clears it). */
    @Transactional
    public void setReorderLevelForProduct(UUID productId, BigDecimal reorderLevel) {
        List<Inventory> rows = inventoryRepository.findAllByProductId(productId);
        rows.forEach(r -> r.setReorderLevel(reorderLevel));
        inventoryRepository.saveAll(rows);
    }

    /** Lock (and create if missing, for inbound moves) the rows for these products at one location. */
    private Map<UUID, Inventory> lockRows(Collection<UUID> productIds, UUID locationId, boolean createMissing) {
        UUID l = loc(locationId);
        if (createMissing) {
            com.ebee.location.entity.Location location = locationService.require(l);
            for (UUID pid : new TreeSet<>(productIds)) {
                if (inventoryRepository.findByProductIdAndLocationId(pid, l).isEmpty()) {
                    Product product = productRepository.findById(pid)
                            .orElseThrow(() -> new ResourceNotFoundException("Product", "id", pid));
                    ensureInventory(product, location);
                }
            }
        }
        return inventoryRepository.findByProductIdInWithLock(new TreeSet<>(productIds), l).stream()
                .collect(Collectors.toMap(inv -> inv.getProduct().getId(), Function.identity()));
    }

    @Transactional
    public InventoryResponse createInventory(UUID productId, BigDecimal initialQuantity, BigDecimal reorderLevel) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", productId));

        com.ebee.location.entity.Location location = locationService.defaultLocation();
        if (inventoryRepository.findByProductIdAndLocationId(productId, location.getId()).isPresent()) {
            throw new IllegalArgumentException("Inventory already exists for product: " + productId);
        }

        BigDecimal quantity = initialQuantity != null ? initialQuantity : BigDecimal.ZERO;
        Inventory inventory = Inventory.builder()
                .product(product)
                .location(location)
                .quantity(quantity)
                .reservedQuantity(BigDecimal.ZERO)
                .reorderLevel(reorderLevel)
                .build();

        Inventory saved = inventoryRepository.save(inventory);
        if (quantity.signum() > 0) {
            inventoryAlertService.checkAndNotify(saved);
        }
        return inventoryMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public InventoryResponse getInventoryByProductId(UUID productId) {
        Inventory inventory = inventoryAt(productId, null);
        return inventoryMapper.toResponse(inventory);
    }

    /** Stock for a product at one location (null = the default one). */
    @Transactional(readOnly = true)
    public InventoryResponse getInventoryAt(UUID productId, UUID locationId) {
        return inventoryMapper.toResponse(inventoryAt(productId, locationId));
    }

    /** Stock for a product at every location. */
    @Transactional(readOnly = true)
    public List<InventoryResponse> getStockByLocation(UUID productId) {
        return inventoryRepository.findAllByProductId(productId).stream().map(inventoryMapper::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public InventoryResponse getInventoryById(UUID id) {
        Inventory inventory = inventoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory", "id", id));
        return inventoryMapper.toResponse(inventory);
    }

    @Transactional(readOnly = true)
    public List<InventoryResponse> getAllInventories() {
        return inventoryRepository.findAllWithProduct().stream()
                .map(inventoryMapper::toResponse)
                .toList();
    }

    /** Stock rows (one per product and location) by product name, filtered and paged. */
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<InventoryResponse> searchStock(String search, UUID locationId,
                                                                              Pageable pageable) {
        return inventoryRepository.search(com.ebee.common.util.SearchPatterns.contains(search), locationId == null,
                        locationId != null ? locationId : new UUID(0, 0), pageable)
                .map(inventoryMapper::toResponse);
    }

    @Transactional(readOnly = true)
    public List<InventoryResponse> getLowStockInventories() {
        return inventoryRepository.findLowStockInventories().stream()
                .map(inventoryMapper::toResponse)
                .toList();
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public InventoryResponse adjustStock(StockRequest request) {
        accountingPeriodService.requireOpenCurrentPeriod("a stock change");
        Inventory inventory;
        if (request.getQuantityChange() != null && request.getQuantityChange().signum() > 0) {
            var location = locationService.resolve(request.getLocationId(), null);
            inventory = inventoryRepository.findByProductIdWithLock(request.getProductId(), location.getId())
                    .orElseGet(() -> ensureInventory(productRepository.findById(request.getProductId())
                            .orElseThrow(() -> new ResourceNotFoundException("Product", "id", request.getProductId())),
                            location));
        } else {
            inventory = lockedInventoryAt(request.getProductId(), request.getLocationId());
        }

        BigDecimal quantityBefore = inventory.getQuantity();
        BigDecimal quantityAfter = quantityBefore.add(request.getQuantityChange());

        if (quantityAfter.signum() < 0) {
            String msg = quantityBefore.signum() == 0
                    ? "Out of stock."
                    : "Insufficient stock. Current stock: " + quantityBefore;
            throw new IllegalArgumentException(msg);
        }

        if (quantityAfter.compareTo(inventory.getReservedQuantity()) < 0) {
            throw new IllegalArgumentException(
                    "Cannot reduce stock below reserved quantity. Reserved: "
                            + inventory.getReservedQuantity() + ", would leave: " + quantityAfter);
        }

        BigDecimal change = request.getQuantityChange();
        BigDecimal cost = BigDecimal.ZERO;
        if (change.signum() < 0) {
            cost = consumeFifoLayers(inventory, change.negate());
            recalculateAverageCost(inventory);
        } else if (change.signum() > 0) {
            BigDecimal unitCost = request.getUnitCost() != null
                    ? request.getUnitCost() : resolveReturnCost(inventory, null);
            cost = addLayer(inventory, change, unitCost, new com.ebee.inventory.dto.LotInfo(request.getLotNumber(),
                    request.getExpiryDate(), request.getManufacturedDate()));
            recalculateAverageCost(inventory);
            if (request.getUnitCost() != null) {
                costFollowsStock(inventory);
            }
        }

        inventory.setQuantity(quantityAfter);
        inventoryRepository.save(inventory);

        stockMovementRecorder.recordWithCost(inventory, change, quantityBefore, quantityAfter,
                request.getMovementType(), request.getNotes(), cost);

        inventoryAlertService.checkAndNotify(inventory);
        return inventoryMapper.toResponse(inventory);
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public StockResponse recordOrderStock(UUID productId, BigDecimal quantity, StockMovementType movementType, String notes) {
        // Any other type would change the quantity without touching the cost layers.
        if (movementType != StockMovementType.OUT && movementType != StockMovementType.RETURN) {
            throw new IllegalArgumentException("Only OUT and RETURN can be recorded here");
        }
        requirePositive(quantity);
        Inventory inventory = lockedInventoryAt(productId, null);

        BigDecimal quantityBefore = inventory.getQuantity();
        BigDecimal quantityChange = movementType == StockMovementType.OUT ? quantity.negate() : quantity;
        BigDecimal quantityAfter = quantityBefore.add(quantityChange);

        if (quantityAfter.signum() < 0) {
            String msg = quantityBefore.signum() == 0
                    ? "Out of stock: " + inventory.getProduct().getName()
                    : "Insufficient stock for product: " + inventory.getProduct().getName();
            throw new IllegalArgumentException(msg);
        }

        if (quantityAfter.compareTo(inventory.getReservedQuantity()) < 0) {
            throw new IllegalArgumentException(
                    "Cannot reduce stock below reserved quantity for product: " + inventory.getProduct().getName()
                            + ". Reserved: " + inventory.getReservedQuantity() + ", would leave: " + quantityAfter);
        }

        BigDecimal cost = movementType == StockMovementType.OUT
                ? consumeFifoLayers(inventory, quantity)
                : addLayer(inventory, quantity, resolveReturnCost(inventory, null), null);
        recalculateAverageCost(inventory);

        inventory.setQuantity(quantityAfter);
        inventoryRepository.save(inventory);

        Stock stock = stockMovementRecorder.recordWithCost(inventory, quantityChange, quantityBefore, quantityAfter,
                movementType, notes, cost);
        inventoryAlertService.checkAndNotify(inventory);
        return stockMapper.toResponse(stock);
    }

    /**
     * OUT or RETURN for several lines at once. Rows are locked (PESSIMISTIC_WRITE, in product-id
     * order) so concurrent orders for the same product wait instead of failing on a version conflict.
     * RETURN lines go back in at the current average cost; use {@link #returnStock} to pass the
     * original cost.
     */
    @Transactional
    public List<StockResponse> recordOrderStocks(List<UUID> productIds, List<BigDecimal> quantities,
                                                  StockMovementType movementType, List<String> notes) {
        return recordOrderStocks(null, productIds, quantities, movementType, notes);
    }

    @Transactional
    public List<StockResponse> recordOrderStocks(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                                  StockMovementType movementType, List<String> notes) {
        return applyMovements(locationId, productIds, quantities, movementType, notes, null, null);
    }

    /**
     * Deducts stock FIFO and returns the actual cost of the layers consumed for each line
     * (same order as the input). Used for order-line cost of goods.
     */
    @Transactional
    public List<BigDecimal> deductStock(List<UUID> productIds, List<BigDecimal> quantities, List<String> notes) {
        return deductStock(null, productIds, quantities, notes);
    }

    /** FIFO deduction at a location (default when null), returning the cost consumed per row. */
    @Transactional
    public List<BigDecimal> deductStock(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities, List<String> notes) {
        return deductStock(locationId, StockMovementType.OUT, productIds, quantities, notes);
    }

    @Transactional
    public List<BigDecimal> deductStock(UUID locationId, StockMovementType type, List<UUID> productIds,
                                        List<BigDecimal> quantities, List<String> notes) {
        List<BigDecimal> lineCosts = new ArrayList<>();
        applyMovements(locationId, productIds, quantities, type, notes, null, lineCosts);
        return lineCosts;
    }

    /**
     * Puts stock back. {@code unitCosts} entries are the cost each unit originally left at
     * (null = use the current average cost).
     */
    @Transactional
    public List<StockResponse> returnStock(List<UUID> productIds, List<BigDecimal> quantities,
                                           List<BigDecimal> unitCosts, List<String> notes) {
        return returnStock(null, productIds, quantities, unitCosts, notes);
    }

    @Transactional
    public List<StockResponse> returnStock(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                           List<BigDecimal> unitCosts, List<String> notes) {
        return addStock(locationId, StockMovementType.RETURN, productIds, quantities, unitCosts, notes);
    }

    /**
     * FIFO / earliest-expiry deduction that also says which batches each row came from
     * (for recording the lots an order took).
     */
    @Transactional
    public List<List<com.ebee.inventory.dto.LotAllocation>> deductStockWithLots(UUID locationId, StockMovementType type,
                                                                              List<UUID> productIds, List<BigDecimal> quantities,
                                                                              List<String> notes) {
        List<List<com.ebee.inventory.dto.LotAllocation>> out = new ArrayList<>();
        applyMovements(locationId, productIds, quantities, type, notes, null, null, null, out);
        return out;
    }

    /** Adds stock as batches carrying the given lot details and unit costs (one batch per row). */
    @Transactional
    public List<StockResponse> addStockWithLots(UUID locationId, StockMovementType type, List<UUID> productIds,
                                                List<BigDecimal> quantities, List<BigDecimal> unitCosts,
                                                List<com.ebee.inventory.dto.LotInfo> lots, List<String> notes) {
        return applyMovements(locationId, productIds, quantities, type, notes, unitCosts, lots, null, null);
    }

    /**
     * Sends goods back to a supplier. Recorded as its own movement type, and the batches bought at
     * {@code unitCosts} (the purchase price) are the ones taken out, so average cost stays right.
     *
     * @return what the goods of each row were held at, which is another amount once those batches are used up
     */
    @Transactional
    public List<BigDecimal> returnToSupplier(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                                List<BigDecimal> unitCosts, List<String> notes) {
        List<BigDecimal> costs = new ArrayList<>();
        applyMovements(locationId, productIds, quantities, StockMovementType.PURCHASE_RETURN, notes,
                unitCosts, null, costs, null);
        return costs;
    }

    @Transactional
    public List<List<com.ebee.inventory.dto.LotAllocation>> deductStockWithLots(UUID locationId, List<UUID> productIds,
                                                                              List<BigDecimal> quantities, List<String> notes) {
        List<List<com.ebee.inventory.dto.LotAllocation>> out = new ArrayList<>();
        applyMovements(locationId, productIds, quantities, StockMovementType.OUT, notes, null, null, null, out);
        return out;
    }

    /** Return stock as batches carrying the given lot details and unit costs (null entries = unknown). */
    @Transactional
    public List<StockResponse> returnStock(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                           List<BigDecimal> unitCosts, List<com.ebee.inventory.dto.LotInfo> lots,
                                           List<String> notes) {
        return applyMovements(locationId, productIds, quantities, StockMovementType.RETURN, notes, unitCosts, lots,
                null, null);
    }

    /** Opening stock at a location: one batch per row at its cost, with optional lot / expiry. */
    @Transactional
    public List<StockResponse> addOpeningStock(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                               List<BigDecimal> unitCosts, List<com.ebee.inventory.dto.LotInfo> lots,
                                               List<String> notes) {
        accountingPeriodService.requireOpenCurrentPeriod("opening stock");
        List<StockResponse> results = applyMovements(locationId, productIds, quantities, StockMovementType.OPENING,
                notes, unitCosts, lots, null, null);
        costFollowsStock(locationId, productIds);
        return results;
    }

    /** Whether a product holds stock, or ever had stock moved, at any location. */
    @Transactional(readOnly = true)
    public boolean hasAnyStockHistory(UUID productId) {
        return inventoryRepository.findAllByProductId(productId).stream()
                .anyMatch(inv -> inv.getQuantity().signum() > 0 || stockRepository.existsByInventoryId(inv.getId()));
    }

    /** Whether a product already has stock (or ever had stock moved) at a location — opening stock is refused then. */
    @Transactional(readOnly = true)
    public boolean hasStockHistory(UUID productId, UUID locationId) {
        return inventoryRepository.findByProductIdAndLocationId(productId, loc(locationId))
                .map(inv -> inv.getQuantity().signum() > 0 || stockRepository.existsByInventoryId(inv.getId()))
                .orElse(false);
    }

    /**
     * Stock leaving for a stock adjustment (ADJUSTMENT, or DAMAGE for a loss), FIFO / earliest-expiry.
     * Returns the cost of the batches consumed per row.
     */
    @Transactional
    public List<BigDecimal> adjustOut(UUID locationId, StockMovementType type, List<UUID> productIds,
                                      List<BigDecimal> quantities, List<String> notes) {
        List<BigDecimal> costs = new ArrayList<>();
        applyMovements(locationId, productIds, quantities, type, notes, null, null, costs, null, Boolean.TRUE);
        return costs;
    }

    /** Stock arriving through a stock adjustment, as batches with the given cost (null = current average) and lot details. */
    @Transactional
    public void adjustIn(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                         List<BigDecimal> unitCosts, List<com.ebee.inventory.dto.LotInfo> lots, List<String> notes) {
        applyMovements(locationId, productIds, quantities, StockMovementType.ADJUSTMENT, notes, unitCosts, lots,
                null, null, Boolean.FALSE);
    }

    /** Ingredients leaving stock for a production run, oldest / earliest-expiry first; returns the cost taken per row. */
    @Transactional
    public List<BigDecimal> productionOut(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities, List<String> notes) {
        List<BigDecimal> costs = new ArrayList<>();
        applyMovements(locationId, productIds, quantities, StockMovementType.PRODUCTION_OUT, notes, null, null, costs, null, null);
        return costs;
    }

    /**
     * Finished goods arriving from a production run as one batch at {@code unitCost}, with its lot and expiry.
     * As with a purchase, a product that already has a cost price keeps it unless the admin approved a new one.
     */
    @Transactional
    public void productionIn(UUID locationId, UUID productId, BigDecimal quantity, BigDecimal unitCost,
                             com.ebee.inventory.dto.LotInfo lot, String note, BigDecimal approvedCost) {
        applyMovements(locationId, List.of(productId), List.of(quantity), StockMovementType.PRODUCTION_IN, List.of(note),
                List.of(unitCost), List.of(lot), null, null, null);
        Product product = productRepository.findById(productId).orElseThrow(() -> new ResourceNotFoundException("Product", "id", productId));
        if (approvedCost != null) {
            product.setCostPrice(approvedCost);
            productRepository.save(product);
        } else if (product.getCostPrice() == null || product.getCostPrice().signum() == 0) {
            costFollowsStock(locationId, List.of(productId));
        }
    }

    /** Brings the cost price of these products in line with their stock at a location. */
    @Transactional
    public void costFollowsStock(UUID locationId, List<UUID> productIds) {
        if (!productIds.isEmpty()) {
            inventoryRepository.findByProductIdInAndLocationId(productIds, loc(locationId)).forEach(this::costFollowsStock);
        }
    }

    /**
     * As with a purchase receipt, a product's cost price follows the average cost of its stock, so combos and
     * margins are worked out from what the stock really cost.
     */
    private void costFollowsStock(Inventory inventory) {
        if (inventory.getAverageCost() != null && inventory.getAverageCost().signum() > 0) {
            Product product = inventory.getProduct();
            product.setCostPrice(inventory.getAverageCost().setScale(2, java.math.RoundingMode.HALF_UP));
            productRepository.save(product);
        }
    }

    /** Stock on hand at one location (default when null) for each product; 0 when it has no stock row there. */
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> availableAt(UUID locationId, Collection<UUID> productIds) {
        Map<UUID, BigDecimal> out = new java.util.HashMap<>();
        if (productIds.isEmpty()) {
            return out;
        }
        inventoryRepository.findByProductIdInAndLocationId(productIds, loc(locationId))
                .forEach(inv -> out.put(inv.getProduct().getId(), inv.getAvailableQuantity()));
        return out;
    }

    /** Inbound move (RETURN or TRANSFER_IN) at a location, each row at the given unit cost. */
    @Transactional
    public List<StockResponse> addStock(UUID locationId, StockMovementType type, List<UUID> productIds,
                                        List<BigDecimal> quantities, List<BigDecimal> unitCosts, List<String> notes) {
        return applyMovements(locationId, productIds, quantities, type, notes, unitCosts, null);
    }

    private static boolean isOutbound(StockMovementType t) {
        return t == StockMovementType.OUT || t == StockMovementType.TRANSFER_OUT || t == StockMovementType.DAMAGE
                || t == StockMovementType.PRODUCTION_OUT
                || t == StockMovementType.PURCHASE_RETURN;
    }

    private List<StockResponse> applyMovements(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                               StockMovementType movementType, List<String> notes,
                                               List<BigDecimal> returnUnitCosts, List<BigDecimal> lineCostsOut) {
        return applyMovements(locationId, productIds, quantities, movementType, notes, returnUnitCosts, null,
                lineCostsOut, null);
    }

    private List<StockResponse> applyMovements(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                               StockMovementType movementType, List<String> notes,
                                               List<BigDecimal> returnUnitCosts,
                                               List<com.ebee.inventory.dto.LotInfo> inboundLots,
                                               List<BigDecimal> lineCostsOut,
                                               List<List<com.ebee.inventory.dto.LotAllocation>> allocationsOut) {
        return applyMovements(locationId, productIds, quantities, movementType, notes, returnUnitCosts, inboundLots,
                lineCostsOut, allocationsOut, null);
    }

    /** {@code outboundOverride} says which way an ADJUSTMENT goes; other types decide for themselves. */
    private List<StockResponse> applyMovements(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                               StockMovementType movementType, List<String> notes,
                                               List<BigDecimal> returnUnitCosts,
                                               List<com.ebee.inventory.dto.LotInfo> inboundLots,
                                               List<BigDecimal> lineCostsOut,
                                               List<List<com.ebee.inventory.dto.LotAllocation>> allocationsOut,
                                               Boolean outboundOverride) {
        if (movementType != StockMovementType.OUT && movementType != StockMovementType.RETURN
                && movementType != StockMovementType.TRANSFER_OUT && movementType != StockMovementType.TRANSFER_IN
                && movementType != StockMovementType.OPENING
                && movementType != StockMovementType.ADJUSTMENT && movementType != StockMovementType.DAMAGE
                && movementType != StockMovementType.PRODUCTION_OUT && movementType != StockMovementType.PRODUCTION_IN
                && movementType != StockMovementType.PURCHASE_RETURN) {
            throw new IllegalArgumentException("Unsupported batch movement: " + movementType);
        }
        boolean outbound = outboundOverride != null ? outboundOverride : isOutbound(movementType);
        Map<UUID, Inventory> inventoryMap = lockRows(productIds, locationId, !outbound);

        // Validate against the combined quantity per product (the same product can appear on several
        // lines, e.g. a regular item and inside a combo).
        Map<UUID, BigDecimal> netChange = new LinkedHashMap<>();
        for (int i = 0; i < productIds.size(); i++) {
            UUID pid = productIds.get(i);
            if (!inventoryMap.containsKey(pid)) {
                throw new ResourceNotFoundException("Inventory", "productId", pid);
            }
            if (quantities.get(i) == null || quantities.get(i).signum() <= 0) {
                throw new IllegalArgumentException("Quantity must be positive");
            }
            BigDecimal change = outbound ? quantities.get(i).negate() : quantities.get(i);
            netChange.merge(pid, change, BigDecimal::add);
        }
        for (Map.Entry<UUID, BigDecimal> e : netChange.entrySet()) {
            Inventory inv = inventoryMap.get(e.getKey());
            BigDecimal projected = inv.getQuantity().add(e.getValue());
            if (projected.signum() < 0) {
                throw new IllegalArgumentException(
                        (inv.getQuantity().signum() == 0 ? "Out of stock: " : "Insufficient stock for product: ")
                                + inv.getProduct().getName());
            }
            if (projected.compareTo(inv.getReservedQuantity()) < 0) {
                throw new IllegalArgumentException(
                        "Cannot reduce stock below reserved quantity for product: " + inv.getProduct().getName()
                                + ". Reserved: " + inv.getReservedQuantity() + ", would leave: " + projected);
            }
        }

        List<StockResponse> results = new ArrayList<>();
        for (int i = 0; i < productIds.size(); i++) {
            Inventory inv = inventoryMap.get(productIds.get(i));
            BigDecimal qty = quantities.get(i);
            BigDecimal before = inv.getQuantity();
            BigDecimal change = outbound ? qty.negate() : qty;
            BigDecimal after = before.add(change);
            BigDecimal cost;

            if (outbound) {
                BigDecimal preferredCost = movementType == StockMovementType.PURCHASE_RETURN && returnUnitCosts != null
                        ? returnUnitCosts.get(i) : null;
                List<com.ebee.inventory.dto.LotAllocation> taken = consumeLayers(inv, qty, preferredCost,
                        movementType == StockMovementType.PURCHASE_RETURN);
                cost = totalCost(taken);
                if (lineCostsOut != null) {
                    lineCostsOut.add(cost);
                }
                if (allocationsOut != null) {
                    allocationsOut.add(taken);
                }
            } else {
                BigDecimal unitCost = returnUnitCosts != null ? returnUnitCosts.get(i) : null;
                cost = addLayer(inv, qty, resolveReturnCost(inv, unitCost), inboundLots != null ? inboundLots.get(i) : null);
            }
            recalculateAverageCost(inv);

            inv.setQuantity(after);
            Stock stock = stockMovementRecorder.recordWithCost(inv, change, before, after, movementType, notes.get(i), cost);
            inventoryAlertService.checkAndNotify(inv);
            results.add(stockMapper.toResponse(stock));
        }
        inventoryRepository.saveAll(inventoryMap.values());
        return results;
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public InventoryResponse reserveStock(UUID productId, BigDecimal quantity) {
        return reserveStock(productId, quantity, null);
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public InventoryResponse reserveStock(UUID productId, BigDecimal quantity, UUID locationId) {
        requirePositive(quantity);
        Inventory inventory = lockedInventoryAt(productId, locationId);

        BigDecimal available = inventory.getQuantity().subtract(inventory.getReservedQuantity());
        if (available.compareTo(quantity) < 0) {
            String msg = available.signum() == 0
                    ? "Out of stock"
                    : "Insufficient available stock. Available: " + available;
            throw new IllegalArgumentException(msg);
        }

        BigDecimal reservedBefore = inventory.getReservedQuantity();
        inventory.setReservedQuantity(reservedBefore.add(quantity));
        Inventory saved = inventoryRepository.save(inventory);

        stockMovementRecorder.record(inventory, BigDecimal.ZERO, inventory.getQuantity(), inventory.getQuantity(),
                StockMovementType.RESERVE, "Reserved " + quantity + " units",
                reservedBefore, reservedBefore.add(quantity));

        return inventoryMapper.toResponse(saved);
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public InventoryResponse releaseReservedStock(UUID productId, BigDecimal quantity) {
        return releaseReservedStock(productId, quantity, null);
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public InventoryResponse releaseReservedStock(UUID productId, BigDecimal quantity, UUID locationId) {
        requirePositive(quantity);
        Inventory inventory = lockedInventoryAt(productId, locationId);

        if (inventory.getReservedQuantity().compareTo(quantity) < 0) {
            throw new IllegalArgumentException("Cannot release more than reserved quantity");
        }

        BigDecimal reservedBefore = inventory.getReservedQuantity();
        inventory.setReservedQuantity(reservedBefore.subtract(quantity));
        Inventory saved = inventoryRepository.save(inventory);

        stockMovementRecorder.record(inventory, BigDecimal.ZERO, inventory.getQuantity(), inventory.getQuantity(),
                StockMovementType.RELEASE, "Released " + quantity + " units",
                reservedBefore, reservedBefore.subtract(quantity));

        return inventoryMapper.toResponse(saved);
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public InventoryResponse confirmOrderStock(UUID productId, BigDecimal quantity) {
        return confirmOrderStock(productId, quantity, null);
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public InventoryResponse confirmOrderStock(UUID productId, BigDecimal quantity, UUID locationId) {
        requirePositive(quantity);
        Inventory inventory = lockedInventoryAt(productId, locationId);

        if (inventory.getReservedQuantity().compareTo(quantity) < 0) {
            throw new IllegalArgumentException("Insufficient reserved stock");
        }

        BigDecimal quantityBefore = inventory.getQuantity();
        BigDecimal reservedBefore = inventory.getReservedQuantity();

        BigDecimal cost = consumeFifoLayers(inventory, quantity);
        recalculateAverageCost(inventory);

        inventory.setReservedQuantity(reservedBefore.subtract(quantity));
        inventory.setQuantity(quantityBefore.subtract(quantity));

        Inventory saved = inventoryRepository.save(inventory);

        Stock movement = stockMovementRecorder.recordWithCost(inventory, quantity.negate(), quantityBefore,
                inventory.getQuantity(), StockMovementType.OUT,
                "Confirmed order: released " + quantity + " reserved units", cost);
        movement.setReservedQuantityBefore(reservedBefore);
        movement.setReservedQuantityAfter(inventory.getReservedQuantity());

        inventoryAlertService.checkAndNotify(saved);
        return inventoryMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public boolean hasSufficientStock(UUID productId, BigDecimal quantity) {
        Inventory inventory = inventoryAt(productId, null);
        return inventory.hasSufficientStock(quantity);
    }

    @Transactional(readOnly = true)
    public void checkStockAvailability(List<UUID> productIds, List<BigDecimal> quantities) {
        checkStockAvailability(null, productIds, quantities);
    }

    @Transactional(readOnly = true)
    public void checkStockAvailability(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities) {
        Map<UUID, Inventory> inventoryMap = inventoryRepository.findByProductIdInAndLocationId(productIds, loc(locationId))
                .stream()
                .collect(Collectors.toMap(inv -> inv.getProduct().getId(), Function.identity()));

        // Two lines can name the same product (a combo's item given free again): check what they need together.
        Map<UUID, BigDecimal> needed = new java.util.LinkedHashMap<>();
        for (int i = 0; i < productIds.size(); i++) {
            needed.merge(productIds.get(i), quantities.get(i), BigDecimal::add);
        }

        for (Map.Entry<UUID, BigDecimal> line : needed.entrySet()) {
            Inventory inv = inventoryMap.get(line.getKey());
            if (inv == null) {
                throw new ResourceNotFoundException("Inventory", "productId", line.getKey());
            }
            if (inv.getQuantity().compareTo(line.getValue()) < 0) {
                throw new IllegalArgumentException(
                        (inv.getQuantity().signum() == 0 ? "Out of stock: " : "Insufficient stock for ")
                                + inv.getProduct().getName()
                                + " (available: " + inv.getQuantity()
                                + ", requested: " + line.getValue() + ")");
            }
        }
    }

    /** Stock on hand at the default location for each product (0 when it has no stock row). */
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> availableByProduct(Collection<UUID> productIds) {
        Map<UUID, BigDecimal> out = new java.util.HashMap<>();
        if (productIds.isEmpty()) {
            return out;
        }
        inventoryRepository.findByProductIdInAndLocationId(productIds, loc(null))
                .forEach(inv -> out.put(inv.getProduct().getId(), inv.getAvailableQuantity()));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> getAverageCosts(List<UUID> productIds) {
        return inventoryRepository.findByProductIdInAndLocationId(productIds, loc(null))
                .stream()
                .collect(Collectors.toMap(
                        inv -> inv.getProduct().getId(),
                        inv -> inv.getAverageCost() != null ? inv.getAverageCost() : BigDecimal.ZERO
                ));
    }

    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 100, multiplier = 2))
    @Transactional
    public List<StockResponse> recordPurchaseStocks(List<UUID> productIds, List<BigDecimal> quantities,
                                                     List<BigDecimal> unitCosts, List<String> notes) {
        return recordPurchaseStocks(null, productIds, quantities, unitCosts, notes);
    }

    /** Receive purchased stock into a location (rows are created for products new to it). */
    @Transactional
    public List<StockResponse> recordPurchaseStocks(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                                     List<BigDecimal> unitCosts, List<String> notes) {
        return recordPurchaseStocks(locationId, productIds, quantities, unitCosts, null, notes);
    }

    /** Receive purchased stock with lot / expiry details per row (required for products that track expiry). */
    @Transactional
    public List<StockResponse> recordPurchaseStocks(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                                     List<BigDecimal> unitCosts, List<com.ebee.inventory.dto.LotInfo> lots,
                                                     List<String> notes) {
        Map<UUID, Inventory> inventoryMap = lockRows(productIds, locationId, true);

        for (int i = 0; i < productIds.size(); i++) {
            Inventory inv = inventoryMap.get(productIds.get(i));
            if (inv == null) {
                throw new ResourceNotFoundException("Inventory", "productId", productIds.get(i));
            }
            BigDecimal change = quantities.get(i);
            BigDecimal projectedQuantity = inv.getQuantity().add(change);
            if (projectedQuantity.signum() < 0) {
                throw new IllegalArgumentException(
                        (inv.getQuantity().signum() == 0 ? "Out of stock: " : "Insufficient stock for product: ")
                                + inv.getProduct().getName());
            }
            if (projectedQuantity.compareTo(inv.getReservedQuantity()) < 0) {
                throw new IllegalArgumentException(
                        "Cannot reduce stock below reserved quantity for product: " + inv.getProduct().getName()
                                + ". Reserved: " + inv.getReservedQuantity() + ", would leave: " + projectedQuantity);
            }
        }

        List<StockResponse> results = new ArrayList<>();
        for (int i = 0; i < productIds.size(); i++) {
            Inventory inv = inventoryMap.get(productIds.get(i));
            BigDecimal qty = quantities.get(i);
            BigDecimal unitCost = unitCosts.get(i);
            BigDecimal before = inv.getQuantity();
            BigDecimal after = before.add(qty);

            BigDecimal cost = addLayer(inv, qty, unitCost, lots != null ? lots.get(i) : null);

            recalculateAverageCost(inv);

            inv.setQuantity(after);

            Stock stock = stockMovementRecorder.recordWithCost(inv, qty, before, after, StockMovementType.PURCHASE,
                    notes.get(i), cost);
            inventoryAlertService.checkAndNotify(inv);
            results.add(stockMapper.toResponse(stock));
        }
        inventoryRepository.saveAll(inventoryMap.values());
        return results;
    }

    @Transactional(readOnly = true)
    public BigDecimal getAvailableStock(UUID productId) {
        Inventory inventory = inventoryAt(productId, null);
        return inventory.getAvailableQuantity();
    }

    @Transactional(readOnly = true)
    public Page<StockResponse> getStockHistoryByProductId(UUID productId, UUID locationId, Pageable pageable) {
        Inventory inventory = inventoryAt(productId, locationId);

        return stockRepository.findByInventoryIdOrderByCreatedAtDesc(inventory.getId(), pageable)
                .map(stockMapper::toResponse);
    }

    @Transactional(readOnly = true)
    public Page<InventoryLayerResponse> getLayersByProductId(UUID productId, UUID locationId, Pageable pageable) {
        Inventory inventory = inventoryAt(productId, locationId);

        return inventoryLayerRepository
                .findByInventoryIdOrderByReceivedAtAsc(inventory.getId(), pageable)
                .map(layer -> new InventoryLayerResponse(
                        layer.getId(),
                        inventory.getId(),
                        layer.getQuantity(),
                        layer.getRemainingQuantity(),
                        layer.getUnitCost(),
                        layer.getReceivedAt()));
    }

    // ── expiry ─────────────────────────────────────────────────────────

    /** Batches with stock that expire within {@code days} days (or already have), optionally at one location. */
    @Transactional(readOnly = true)
    public List<com.ebee.inventory.dto.ExpiringStockResponse> expiringStock(int days, UUID locationId) {
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate until = today.plusDays(Math.max(days, 0));
        List<InventoryLayer> layers = locationId != null
                ? inventoryLayerRepository.findExpiringByAtLocation(until, locationId)
                : inventoryLayerRepository.findExpiringBy(until);
        return layers.stream().map(l -> toExpiring(l, today)).toList();
    }

    @Transactional(readOnly = true)
    public com.ebee.inventory.dto.ExpiringStockPage expiringStockPage(int days, UUID locationId,
                                                                      org.springframework.data.domain.Pageable pageable) {
        java.time.LocalDate today = java.time.LocalDate.now();
        UUID location = locationId != null ? locationId : new UUID(0, 0);
        var page = inventoryLayerRepository.findExpiringPage(today.plusDays(Math.max(days, 0)), locationId == null, location, pageable)
                .map(l -> toExpiring(l, today));
        return new com.ebee.inventory.dto.ExpiringStockPage(com.ebee.common.response.PageResponse.from(page),
                inventoryLayerRepository.countExpiring(today.minusDays(1), locationId == null, location));
    }

    private static com.ebee.inventory.dto.ExpiringStockResponse toExpiring(InventoryLayer l, java.time.LocalDate today) {
        Inventory inv = l.getInventory();
        return new com.ebee.inventory.dto.ExpiringStockResponse(l.getId(), inv.getProduct().getId(),
                inv.getProduct().getName(), inv.getProduct().getItemCode(),
                inv.getLocation() != null ? inv.getLocation().getId() : null,
                inv.getLocation() != null ? inv.getLocation().getName() : null,
                l.getLotNumber(), l.getExpiryDate(),
                java.time.temporal.ChronoUnit.DAYS.between(today, l.getExpiryDate()),
                l.getRemainingQuantity(), l.getUnitCost(),
                l.getUnitCost().multiply(l.getRemainingQuantity()));
    }

    /**
     * Remove every expired batch's remaining stock (movement type EXPIRED). Units still needed for
     * reservations are kept and reported, never pushed below the reserved quantity.
     */
    @Transactional
    public com.ebee.inventory.dto.WriteOffResult writeOffExpired(UUID locationId) {
        accountingPeriodService.requireOpenCurrentPeriod("an expiry write-off");
        java.time.LocalDate yesterday = java.time.LocalDate.now().minusDays(1);
        List<InventoryLayer> expired = locationId != null
                ? inventoryLayerRepository.findExpiringByAtLocation(yesterday, locationId)
                : inventoryLayerRepository.findExpiringBy(yesterday);
        int batches = 0;
        BigDecimal units = BigDecimal.ZERO;
        BigDecimal kept = BigDecimal.ZERO;
        BigDecimal value = BigDecimal.ZERO;
        for (InventoryLayer layer : expired) {
            Inventory inv = inventoryRepository.findByProductIdWithLock(layer.getInventory().getProduct().getId(),
                    layer.getInventory().getLocation().getId()).orElse(layer.getInventory());
            BigDecimal removable = layer.getRemainingQuantity().min(inv.getQuantity().subtract(inv.getReservedQuantity()));
            kept = kept.add(layer.getRemainingQuantity().subtract(removable.max(BigDecimal.ZERO)));
            if (removable.signum() <= 0) {
                continue;
            }
            BigDecimal before = inv.getQuantity();
            layer.setRemainingQuantity(layer.getRemainingQuantity().subtract(removable));
            inventoryLayerRepository.save(layer);
            inv.setQuantity(before.subtract(removable));
            recalculateAverageCost(inv);
            inventoryRepository.save(inv);
            stockMovementRecorder.recordWithCost(inv, removable.negate(), before, inv.getQuantity(), StockMovementType.EXPIRED,
                    "Expired" + (layer.getLotNumber() != null ? " lot " + layer.getLotNumber() : "")
                            + " (expiry " + layer.getExpiryDate() + ")",
                    layer.getUnitCost().multiply(removable));
            inventoryAlertService.checkAndNotify(inv);
            batches++;
            units = units.add(removable);
            value = value.add(layer.getUnitCost().multiply(removable));
        }
        return new com.ebee.inventory.dto.WriteOffResult(batches, units, value, kept);
    }

    /** Total cost of the batches consumed (see {@link #consumeLayers}). */
    private BigDecimal consumeFifoLayers(Inventory inventory, BigDecimal quantity) {
        return totalCost(consumeLayers(inventory, quantity));
    }

    private static BigDecimal totalCost(List<com.ebee.inventory.dto.LotAllocation> taken) {
        return taken.stream().map(com.ebee.inventory.dto.LotAllocation::cost).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Takes {@code quantity} units from the batches and says which batches they came from.
     * Products that track expiry: earliest expiry first, expired batches skipped (never sold).
     * Other products: oldest received first (FIFO).
     */
    private List<com.ebee.inventory.dto.LotAllocation> consumeLayers(Inventory inventory, BigDecimal quantity) {
        return consumeLayers(inventory, quantity, null, false);
    }

    /**
     * Takes stock from the batches. With a {@code preferredCost} (a purchase return) the batches bought at
     * that price go first, oldest first, so the goods sent back leave at the cost they came in at and the
     * remaining batches keep their own cost; anything not covered falls back to the normal order.
     * Expired batches are only taken when {@code expiredToo}: they are never sold, but a supplier can take them back.
     */
    private List<com.ebee.inventory.dto.LotAllocation> consumeLayers(Inventory inventory, BigDecimal quantity,
                                                                     BigDecimal preferredCost, boolean expiredToo) {
        List<InventoryLayer> layers = new ArrayList<>(inventoryLayerRepository
                .findByInventoryIdAndRemainingQuantityGreaterThanOrderByReceivedAtAsc(inventory.getId(), BigDecimal.ZERO));
        boolean byExpiry = inventory.getProduct() != null && inventory.getProduct().tracksExpiry();
        if (byExpiry) {
            java.time.LocalDate today = java.time.LocalDate.now();
            if (!expiredToo) {
                layers.removeIf(l -> l.isExpired(today));
            }
            layers.sort(Comparator.comparing(InventoryLayer::getExpiryDate, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(InventoryLayer::getReceivedAt));
        }
        if (preferredCost != null) {
            // Stable sort: matching-cost batches move to the front, keeping their existing order.
            layers.sort(Comparator.comparing((InventoryLayer l) -> l.getUnitCost().compareTo(preferredCost) == 0 ? 0 : 1));
        }

        BigDecimal toConsume = quantity;
        List<com.ebee.inventory.dto.LotAllocation> taken = new ArrayList<>();
        for (InventoryLayer layer : layers) {
            if (toConsume.signum() <= 0) break;
            BigDecimal consumable = toConsume.min(layer.getRemainingQuantity());
            layer.setRemainingQuantity(layer.getRemainingQuantity().subtract(consumable));
            taken.add(new com.ebee.inventory.dto.LotAllocation(inventory.getProduct().getId(), layer, consumable,
                    layer.getUnitCost()));
            toConsume = toConsume.subtract(consumable);
        }
        inventoryLayerRepository.saveAll(layers);

        if (toConsume.signum() > 0) {
            throw new IllegalArgumentException((byExpiry ? "Not enough unexpired stock for product: "
                    : "Insufficient stock layers for product: ") + inventory.getProduct().getName());
        }
        return taken;
    }

    /** Adds a batch and returns what it is worth. Its unit cost is kept in cents, as the column stores it. */
    private BigDecimal addLayer(Inventory inventory, BigDecimal quantity, BigDecimal unitCost, com.ebee.inventory.dto.LotInfo lot) {
        BigDecimal cost = unitCost.setScale(2, java.math.RoundingMode.HALF_UP);
        InventoryLayer layer = new InventoryLayer(inventory, quantity, quantity, cost, LocalDateTime.now());
        applyLot(layer, inventory, lot);
        inventoryLayerRepository.save(layer);
        return cost.multiply(quantity);
    }

    /** Copies lot details onto a new batch; products that track expiry must have an expiry date. */
    private static void applyLot(InventoryLayer layer, Inventory inventory, com.ebee.inventory.dto.LotInfo lot) {
        if (lot != null) {
            layer.setLotNumber(lot.lotNumber() != null && !lot.lotNumber().isBlank() ? lot.lotNumber().trim() : null);
            layer.setExpiryDate(lot.expiryDate());
            layer.setManufacturedDate(lot.manufacturedDate());
        }
        if (inventory.getProduct() != null && inventory.getProduct().tracksExpiry() && layer.getExpiryDate() == null
                && inventory.getProduct().getShelfLifeDays() != null) {
            // No date given: shelf life counted from the manufacture date, else from today.
            java.time.LocalDate from = layer.getManufacturedDate() != null ? layer.getManufacturedDate() : java.time.LocalDate.now();
            layer.setExpiryDate(from.plusDays(inventory.getProduct().getShelfLifeDays()));
        }
        if (inventory.getProduct() != null && inventory.getProduct().tracksExpiry() && layer.getExpiryDate() == null) {
            throw new IllegalArgumentException("An expiry date is required for " + inventory.getProduct().getName());
        }
    }

    /** Cost for stock coming back: the original cost if known, else the current average, else the last receipt. */
    private BigDecimal resolveReturnCost(Inventory inventory, BigDecimal originalUnitCost) {
        if (originalUnitCost != null && originalUnitCost.signum() > 0) {
            return originalUnitCost;
        }
        if (inventory.getAverageCost() != null && inventory.getAverageCost().signum() > 0) {
            return inventory.getAverageCost();
        }
        return inventoryLayerRepository.findTopByInventoryIdOrderByReceivedAtDesc(inventory.getId())
                .map(InventoryLayer::getUnitCost)
                .filter(c -> c.signum() > 0)
                .orElse(BigDecimal.ZERO);
    }

    /**
     * Weighted average cost of the stock still on hand: Σ(remaining × unitCost) / Σ remaining.
     * When nothing is left, the last average is kept so new returns/adjustments have a sensible cost.
     */
    private void recalculateAverageCost(Inventory inventory) {
        List<InventoryLayer> layers = inventoryLayerRepository
                .findByInventoryIdAndRemainingQuantityGreaterThanOrderByReceivedAtAsc(inventory.getId(), BigDecimal.ZERO);
        BigDecimal units = BigDecimal.ZERO;
        BigDecimal value = BigDecimal.ZERO;
        for (InventoryLayer layer : layers) {
            units = units.add(layer.getRemainingQuantity());
            value = value.add(layer.getUnitCost().multiply(layer.getRemainingQuantity()));
        }
        if (units.signum() > 0) {
            inventory.setAverageCost(value.divide(units, 4, java.math.RoundingMode.HALF_UP));
        }
    }

}