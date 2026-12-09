package com.ebee.location.entity;

import com.ebee.product.entity.Product;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "stock_transfer_items")
public class StockTransferItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_id", nullable = false)
    private StockTransfer transfer;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false, precision = 14, scale = 3)
    private BigDecimal quantity;

    /** FIFO cost of the units taken from the source, set on dispatch. */
    @Column(name = "total_cost", precision = 14, scale = 4)
    private BigDecimal totalCost;

    /** The batches taken on dispatch; empty for transfers dispatched before lots were tracked. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "stock_transfer_item_lots", joinColumns = @JoinColumn(name = "item_id"))
    private List<TransferLot> lots = new ArrayList<>();

    protected StockTransferItem() {
    }

    public StockTransferItem(Product product, BigDecimal quantity) {
        this.product = product;
        this.quantity = quantity;
    }

    /** Cost per unit carried to the destination (null before dispatch). */
    public BigDecimal getUnitCost() {
        if (totalCost == null || quantity == null || quantity.signum() == 0) {
            return null;
        }
        return totalCost.divide(quantity, 4, java.math.RoundingMode.HALF_UP);
    }

    public UUID getId() { return id; }
    public StockTransfer getTransfer() { return transfer; }
    void setTransfer(StockTransfer transfer) { this.transfer = transfer; }
    public Product getProduct() { return product; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getTotalCost() { return totalCost; }
    public void setTotalCost(BigDecimal totalCost) { this.totalCost = totalCost; }
    public List<TransferLot> getLots() { return lots; }
}
