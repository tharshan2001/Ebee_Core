package com.ebee.shop.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** A promotion at the top of the shop's home page. */
@Entity
@Table(name = "shop_banners")
public class Banner {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(length = 255)
    private String link;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "starts_at")
    private LocalDateTime startsAt;

    @Column(name = "ends_at")
    private LocalDateTime endsAt;

    /** The products it opens, when they were hand-picked. */
    @ElementCollection
    @CollectionTable(name = "shop_banner_products", joinColumns = @JoinColumn(name = "banner_id"))
    @Column(name = "product_id", nullable = false)
    private Set<UUID> productIds = new HashSet<>();

    public void set(String title, String link, int sortOrder, boolean active, LocalDateTime startsAt, LocalDateTime endsAt) {
        this.title = title;
        this.link = link;
        this.sortOrder = sortOrder;
        this.active = active;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
    }

    public void choose(Collection<UUID> chosen) {
        productIds.clear();
        productIds.addAll(chosen);
    }

    public void setLink(String link) {
        this.link = link;
    }

    public Set<UUID> getProductIds() {
        return productIds;
    }

    public void setImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getLink() {
        return link;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public boolean isActive() {
        return active;
    }

    public LocalDateTime getStartsAt() {
        return startsAt;
    }

    public LocalDateTime getEndsAt() {
        return endsAt;
    }
}
