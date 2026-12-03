package com.ebee.assistant.service.live;

import com.ebee.assistant.dto.AssistantReply;
import com.ebee.inventory.dto.ExpiringStockResponse;
import com.ebee.inventory.service.InventoryService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

@Component
public class ExpiringStockAnswer implements LiveAnswer {

    private static final int DAYS = 30;

    private final InventoryService inventoryService;

    public ExpiringStockAnswer(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @Override
    public String id() {
        return "data-expiring";
    }

    @Override
    public Result answer(String question) {
        List<ExpiringStockResponse> batches = inventoryService.expiringStock(DAYS, null).stream()
                .sorted(Comparator.comparing(ExpiringStockResponse::expiryDate))
                .toList();
        if (batches.isEmpty()) {
            return Result.of("No stock has expired or expires in the next " + DAYS + " days.");
        }
        BigDecimal value = batches.stream().map(ExpiringStockResponse::value)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Result(Formats.count(batches.size(), "batch has", "batches have")
                + " expired or will within " + DAYS + " days, costing " + Formats.money(value) + "."
                + Formats.showing(batches),
                batches.stream().limit(Formats.MAX_ROWS).map(batch -> new AssistantReply.Row(
                        batch.productName(),
                        (batch.daysLeft() < 0 ? "Expired " : "Expires ") + Formats.day(batch.expiryDate()),
                        Formats.quantity(batch.remainingQuantity()),
                        "/products/" + batch.productId())).toList());
    }
}
