package com.ebee.report.service;

import com.ebee.inventory.entity.Inventory;
import com.ebee.inventory.repository.InventoryRepository;
import com.ebee.product.entity.Product;
import com.ebee.report.dto.InventorySummaryReport;
import com.ebee.report.dto.LowStockReport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InventoryReportService {

    private final InventoryRepository inventoryRepository;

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

            if (inv.getReorderLevel() != null && qty.compareTo(inv.getReorderLevel()) <= 0) {
                lowStock++;
            }
            if (qty.signum() == 0) outOfStock++;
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
        List<LowStockReport> list = new ArrayList<>();

        for (Inventory inv : low) {
            BigDecimal qty = inv.getQuantity() != null ? inv.getQuantity() : BigDecimal.ZERO;
            BigDecimal reorder = inv.getReorderLevel() != null ? inv.getReorderLevel() : BigDecimal.ZERO;
            BigDecimal shortfall = reorder.subtract(qty).max(BigDecimal.ZERO);
            Product product = inv.getProduct();

            list.add(LowStockReport.builder()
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
}
