package com.ebee.location.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One batch a transfer line took from the source: what arrives at the destination. */
@Embeddable
public class TransferLot {

    @Column(name = "lot_number", length = 50)
    private String lotNumber;

    @Column(name = "expiry_date")
    private LocalDate expiryDate;

    @Column(name = "manufactured_date")
    private LocalDate manufacturedDate;

    @Column(nullable = false, precision = 14, scale = 3)
    private BigDecimal quantity;

    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 4)
    private BigDecimal unitCost;

    protected TransferLot() {
    }

    public TransferLot(String lotNumber, LocalDate expiryDate, LocalDate manufacturedDate,
                       BigDecimal quantity, BigDecimal unitCost) {
        this.lotNumber = lotNumber;
        this.expiryDate = expiryDate;
        this.manufacturedDate = manufacturedDate;
        this.quantity = quantity;
        this.unitCost = unitCost;
    }

    public String getLotNumber() { return lotNumber; }
    public LocalDate getExpiryDate() { return expiryDate; }
    public LocalDate getManufacturedDate() { return manufacturedDate; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitCost() { return unitCost; }
}
