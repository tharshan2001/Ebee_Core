package com.ebee.assistant.service.live;

import com.ebee.assistant.dto.AssistantReply;
import com.ebee.report.dto.LowStockReport;
import com.ebee.report.service.InventoryReportService;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

@Component
public class LowStockAnswer implements LiveAnswer {

    private final InventoryReportService inventoryReportService;

    public LowStockAnswer(InventoryReportService inventoryReportService) {
        this.inventoryReportService = inventoryReportService;
    }

    @Override
    public String id() {
        return "data-low-stock";
    }

    @Override
    public Result answer(String question) {
        List<LowStockReport> low = inventoryReportService.getLowStock().stream()
                .sorted(Comparator.comparing(LowStockReport::getShortfall).reversed())
                .toList();
        if (low.isEmpty()) {
            return Result.of("Nothing is at or below its reorder level.");
        }
        return new Result(Formats.count(low.size(), "stock record is", "stock records are")
                + " at or below the reorder level." + Formats.showing(low),
                low.stream().limit(Formats.MAX_ROWS).map(item -> new AssistantReply.Row(
                        item.getProductName(), "Reorder at " + Formats.quantity(item.getReorderLevel()),
                        Formats.quantity(item.getCurrentStock()) + " left",
                        item.getProductId() == null ? null : "/products/" + item.getProductId())).toList());
    }
}
