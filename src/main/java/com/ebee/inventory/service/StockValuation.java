package com.ebee.inventory.service;

import com.ebee.inventory.repository.InventoryLayerRepository;
import com.ebee.location.repository.StockTransferRepository;
import com.ebee.stock.repository.StockRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** What stock was worth, at batch cost, at a moment in time. */
@Service
public class StockValuation {

    private final InventoryLayerRepository layers;
    private final StockRepository movements;
    private final StockTransferRepository transfers;

    public StockValuation(InventoryLayerRepository layers, StockRepository movements, StockTransferRepository transfers) {
        this.layers = layers;
        this.movements = movements;
        this.transfers = transfers;
    }

    /** The batches as they are now, with every movement since {@code before} undone, plus goods in transit then. */
    @Transactional(readOnly = true)
    public BigDecimal valueBefore(LocalDateTime before) {
        return layers.currentStockValue().subtract(movements.valueMovedSince(before))
                .add(transfers.valueInTransitBefore(before));
    }

    /** Whether undoing the later movements needed an estimated cost. */
    @Transactional(readOnly = true)
    public boolean isEstimatedBefore(LocalDateTime before) {
        return movements.existsUncostedSince(before);
    }
}
