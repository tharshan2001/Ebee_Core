package com.ebee.importer.service.importers;

import com.ebee.importer.service.ImportRow;
import com.ebee.importer.service.RowError;
import com.ebee.inventory.dto.LotInfo;
import com.ebee.inventory.service.InventoryService;
import com.ebee.location.entity.Location;
import com.ebee.location.repository.LocationRepository;
import com.ebee.location.service.LocationService;
import com.ebee.product.entity.Product;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Opening stock given on the product import: {@code quantity}, optionally with where it is and its batch. It is
 * added only to a product with no stock there yet, valued at {@code cost_price}.
 */
@Component
public class ProductStockColumns {

    private static final List<String> DETAILS = List.of("location_code", "lot_number", "expiry_date", "manufactured_date");

    private final LocationRepository locationRepository;
    private final LocationService locationService;
    private final InventoryService inventoryService;

    public ProductStockColumns(LocationRepository locationRepository, LocationService locationService,
                        InventoryService inventoryService) {
        this.locationRepository = locationRepository;
        this.locationService = locationService;
        this.inventoryService = inventoryService;
    }

    /** Stock one row adds to its product. */
    record Opening(UUID locationId, UUID productId, BigDecimal quantity, BigDecimal unitCost, LotInfo lot) {
    }

    void validate(ImportRow row, Product existing, List<RowError> errors, List<RowError> notices,
                  Map<String, Optional<Location>> locations) {
        int n = row.rowNumber();
        if (row.text("quantity") == null) {
            DETAILS.stream().filter(column -> row.text(column) != null).findFirst().ifPresent(column ->
                    notices.add(new RowError(n, column, "ignored: there is no quantity to add")));
            return;
        }
        if (isZero(row)) {
            return;
        }
        row.positiveQuantity("quantity", errors);
        row.maxLength("lot_number", 50, errors);
        var expiry = row.date("expiry_date", errors);
        row.date("manufactured_date", errors);
        Optional<Location> location = location(row, locations);
        if (location.isEmpty()) {
            errors.add(new RowError(n, "location_code", "no location with code '" + row.text("location_code") + "'"));
            return;
        }
        if (!location.get().isActive()) {
            errors.add(new RowError(n, "location_code", "location '" + location.get().getCode() + "' is inactive"));
            return;
        }
        Optional<String> refusal = refusal(existing, location.get());
        if (refusal.isPresent()) {
            notices.add(new RowError(n, "quantity", refusal.get()));
            return;
        }
        if (unitCost(row, existing) == null) {
            errors.add(new RowError(n, "cost_price", "is required to add stock"));
        }
        Boolean tracks = row.bool("tracks_expiry", new ArrayList<>());
        boolean needsExpiry = tracks != null ? tracks : existing != null && existing.tracksExpiry();
        if (needsExpiry && expiry == null) {
            errors.add(new RowError(n, "expiry_date", "is required: this product tracks expiry"));
        }
    }

    /** What this row adds. Ask before the product is saved: saving must not change the answer. */
    Optional<Opening> opening(ImportRow row, Product existing, Map<String, Optional<Location>> locations) {
        if (row.text("quantity") == null || isZero(row)) {
            return Optional.empty();
        }
        Location location = location(row, locations).orElseThrow();
        if (refusal(existing, location).isPresent()) {
            return Optional.empty();
        }
        List<RowError> ignored = new ArrayList<>();
        return Optional.of(new Opening(location.getId(), existing == null ? null : existing.getId(),
                row.positiveQuantity("quantity", ignored), unitCost(row, existing),
                new LotInfo(row.text("lot_number"), row.date("expiry_date", ignored),
                        row.date("manufactured_date", ignored))));
    }

    /** One stock call per location. */
    void add(List<Opening> openings) {
        Map<UUID, List<Opening>> byLocation = new LinkedHashMap<>();
        openings.forEach(o -> byLocation.computeIfAbsent(o.locationId(), id -> new ArrayList<>()).add(o));
        byLocation.forEach((locationId, here) -> inventoryService.addOpeningStock(locationId,
                here.stream().map(Opening::productId).toList(),
                here.stream().map(Opening::quantity).toList(),
                here.stream().map(Opening::unitCost).toList(),
                here.stream().map(Opening::lot).toList(),
                Stream.generate(() -> "Opening stock (product import)").limit(here.size()).toList()));
    }

    /** "0" is how a spreadsheet often says there is none. */
    private static boolean isZero(ImportRow row) {
        BigDecimal quantity = row.decimal("quantity", false, true, new ArrayList<>());
        return quantity != null && quantity.signum() == 0;
    }

    /** The location a row names, or the default one. Looked up once per code, in {@code known}. */
    private Optional<Location> location(ImportRow row, Map<String, Optional<Location>> known) {
        String code = row.text("location_code");
        String key = code == null ? "" : code.toLowerCase(java.util.Locale.ROOT);
        return known.computeIfAbsent(key, k -> code == null ? Optional.of(locationService.defaultLocation())
                : locationRepository.findByCodeIgnoreCase(code));
    }

    private Optional<String> refusal(Product existing, Location location) {
        if (existing == null) {
            return Optional.empty();
        }
        if (existing.isVariableHeader()) {
            return Optional.of("not added: stock is kept on this product's variations");
        }
        return inventoryService.hasStockHistory(existing.getId(), location.getId())
                ? Optional.of("not added: " + existing.getName() + " already has stock at " + location.getName()
                        + "; use a stock adjustment")
                : Optional.empty();
    }

    private static BigDecimal unitCost(ImportRow row, Product existing) {
        BigDecimal typed = row.decimal("cost_price", false, false, new ArrayList<>());
        if (typed != null) {
            return typed;
        }
        return existing == null || existing.getCostPrice() == null || existing.getCostPrice().signum() == 0
                ? null : existing.getCostPrice();
    }
}
