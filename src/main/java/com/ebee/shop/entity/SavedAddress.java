package com.ebee.shop.entity;

import com.ebee.common.enums.District;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

/** A delivery address the customer named, to choose from at checkout. */
@Entity
@Table(name = "shop_addresses")
public class SavedAddress {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 20)
    private String phone;

    @Column(nullable = false, length = 40)
    private String label;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private District district;

    @Column(nullable = false, length = 255)
    private String address;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    protected SavedAddress() {
    }

    public SavedAddress(String phone, String label, District district, String address) {
        this.phone = phone;
        this.label = label;
        this.district = district;
        this.address = address;
    }

    public UUID getId() {
        return id;
    }

    public String getLabel() {
        return label;
    }

    public District getDistrict() {
        return district;
    }

    public String getAddress() {
        return address;
    }
}
