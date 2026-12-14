package com.ebee.shop.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A phone that has proved itself with a code. The customer record is found by that phone each time,
 * and may not exist yet: it is made with the first order, when we know the name and address.
 */
@Entity
@Table(name = "customer_sessions")
public class CustomerSession {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String phone;

    @Column(name = "token_hash", nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "fcm_token")
    private String fcmToken;

    protected CustomerSession() {
    }

    public CustomerSession(String phone, String tokenHash, LocalDateTime expiresAt) {
        this.id = UUID.randomUUID();
        this.phone = phone;
        this.tokenHash = tokenHash;
        this.createdAt = LocalDateTime.now();
        this.expiresAt = expiresAt;
    }

    public void setFcmToken(String fcmToken) {
        this.fcmToken = fcmToken;
    }

    public String getPhone() {
        return phone;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }
}
