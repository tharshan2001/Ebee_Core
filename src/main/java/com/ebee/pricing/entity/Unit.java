package com.ebee.pricing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/** A pack name (Box, Pack, Dozen…). */
@Entity
@Table(name = "units")
public class Unit {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(nullable = false, unique = true, length = 50)
    private String name;
    @Column(name = "short_name", nullable = false, length = 20)
    private String shortName;
    /** This unit is {@code baseUnitMultiplier} of {@code baseUnit} (1 g = 0.001 kg); both null if not. */
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "base_unit_id")
    private Unit baseUnit;
    @Column(name = "base_unit_multiplier", precision = 14, scale = 6)
    private java.math.BigDecimal baseUnitMultiplier;
    /** A pack name (Box, Dozen) rather than a unit stock is counted in. */
    @Column(name = "is_pack", nullable = false)
    private boolean pack;
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected Unit() {
    }

    public Unit(String name) {
        this(name, name);
    }

    public Unit(String name, String shortName) {
        this.name = name;
        this.shortName = shortName;
    }

    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getShortName() { return shortName; }
    public void setShortName(String shortName) { this.shortName = shortName; }
    public boolean isPack() { return pack; }
    public void setPack(boolean pack) { this.pack = pack; }
    public Unit getBaseUnit() { return baseUnit; }
    public java.math.BigDecimal getBaseUnitMultiplier() { return baseUnitMultiplier; }
    public void setBase(Unit baseUnit, java.math.BigDecimal multiplier) {
        this.baseUnit = baseUnit;
        this.baseUnitMultiplier = multiplier;
    }
}
