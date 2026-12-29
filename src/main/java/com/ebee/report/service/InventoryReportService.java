package com.ebee.report.service;

import com.ebee.inventory.entity.Inventory;
import com.ebee.inventory.repository.InventoryRepository;
import com.ebee.product.entity.Product;
import com.ebee.report.dto.InventorySummaryReport;
import com.ebee.report.dto.LowStockReport;
import com.ebee.stock.repository.StockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InventoryReportService {

    private final InventoryRepository inventoryRepository;
    private final StockRepository stockRepository;

    public InventorySummaryReport getSummary() {
        List<Inventory> all = inventoryRepository.findAll();
        BigDecimal totalQty = BigDecimal.ZERO;
        BigDecimal totalValue = BigDecimal.ZERO;
        long lowStock = 0;
        long outOfStock = 0;

        for (Inventory inv : all) {
            BigDecimal qty = inv.getQuantity() != null ? inv.getQuantity() : BigDecimal.ZERO;
            totalQty = totalQty.add(qty);

            BigDecimal avgCost = inv.getAverageCost();
            if (avgCost != null) {
                totalValue = totalValue.add(avgCost.multiply(qty));
            }

            // The same rule as the low-stock list: what is promised to orders is not there to sell.
            BigDecimal free = available(inv);
            if (inv.getReorderLevel() != null && free.compareTo(inv.getReorderLevel()) <= 0) {
                lowStock++;
            }
            if (free.signum() <= 0) outOfStock++;
        }

        return InventorySummaryReport.builder()
                .totalStockQty(totalQty)
                .totalStockValue(totalValue)
                .lowStockCount(lowStock)
                .outOfStockCount(outOfStock)
                .build();
    }

    public List<LowStockReport> getLowStock() {
        List<Inventory> low = inventoryRepository.findLowStockInventories();
        Map<UUID, LocalDateTime> since = low.isEmpty() ? Map.of() : stockRepository
                .findLowSince(low.stream().map(Inventory::getId).toList()).stream()
                .collect(Collectors.toMap(StockRepository.LowSince::getInventoryId, StockRepository.LowSince::getLowSince));
        List<LowStockReport> list = new ArrayList<>();

        for (Inventory inv : low) {
            BigDecimal qty = available(inv);
            BigDecimal reorder = inv.getReorderLevel() != null ? inv.getReorderLevel() : BigDecimal.ZERO;
            BigDecimal shortfall = reorder.subtract(qty).max(BigDecimal.ZERO);
            Product product = inv.getProduct();

            list.add(LowStockReport.builder()
                    .inventoryId(inv.getId())
                    .locationName(inv.getLocation() != null ? inv.getLocation().getName() : null)
                    .lowSince(since.get(inv.getId()))
                    .productId(product != null ? product.getId() : null)
                    .productName(product != null ? product.getName() : "Unknown")
                    .itemCode(product != null ? product.getItemCode() : "")
                    .currentStock(qty)
                    .reorderLevel(reorder)
                    .shortfall(shortfall)
                    .build());
        }
        return list;
    }

    private static BigDecimal available(Inventory inv) {
        BigDecimal qty = inv.getQuantity() != null ? inv.getQuantity() : BigDecimal.ZERO;
        return inv.getReservedQuantity() != null ? qty.subtract(inv.getReservedQuantity()) : qty;
    }
}
