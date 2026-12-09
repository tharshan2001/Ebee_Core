package com.ebee.stock.service;

import java.math.BigDecimal;
import com.ebee.common.security.SecurityService;
import com.ebee.inventory.entity.Inventory;
import com.ebee.stock.entity.Stock;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.stock.repository.StockRepository;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StockMovementRecorder {

    private final StockRepository stockRepository;
    private final SecurityService securityService;
    private final UserRepository userRepository;

    public Stock record(Inventory inventory, BigDecimal quantityChange,
                        BigDecimal quantityBefore, BigDecimal quantityAfter,
                        StockMovementType movementType, String notes) {
        return record(inventory, quantityChange, quantityBefore, quantityAfter,
                movementType, notes, null, null);
    }

    /** A movement that also records what the units cost (used for expiry write-offs). */
    public Stock recordWithCost(Inventory inventory, BigDecimal quantityChange,
                                BigDecimal quantityBefore, BigDecimal quantityAfter,
                                StockMovementType movementType, String notes, BigDecimal costValue) {
        Stock stock = record(inventory, quantityChange, quantityBefore, quantityAfter, movementType, notes);
        stock.setCostValue(costValue.setScale(2, java.math.RoundingMode.HALF_UP));
        return stockRepository.save(stock);
    }

    public Stock record(Inventory inventory, BigDecimal quantityChange,
                        BigDecimal quantityBefore, BigDecimal quantityAfter,
                        StockMovementType movementType, String notes,
                        BigDecimal reservedBefore, BigDecimal reservedAfter) {
        UUID userId = securityService.getCurrentUserId();
        User createdBy = userId != null ? userRepository.findById(userId).orElse(null) : null;

        Stock stock = Stock.builder()
                .inventory(inventory)
                .quantityChange(quantityChange)
                .quantityBefore(quantityBefore)
                .quantityAfter(quantityAfter)
                .reservedQuantityBefore(reservedBefore)
                .reservedQuantityAfter(reservedAfter)
                .movementType(movementType)
                .notes(notes)
                .createdBy(createdBy)
                .build();

        return stockRepository.save(stock);
    }
}
