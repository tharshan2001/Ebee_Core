package com.ebee.shop.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Banners, reviews, saved things and price checks. */
public final class ShopExtras {

    public record Quote(@NotBlank(message = "Choose a district") String district,
                        @Size(max = 30) String voucherCode,
                        @NotEmpty(message = "Your cart is empty") @Size(max = 20) java.util.List<ShopRequests.@Valid Line> items) {
    }

    public record BannerRequest(@NotBlank @Size(max = 120) String title,
                                @Size(max = 255) String link,
                                int sortOrder,
                                Boolean active,
                                LocalDateTime startsAt,
                                LocalDateTime endsAt,
                                @Size(max = 100, message = "A banner can hold up to 100 products") List<UUID> productIds) {
    }

    /** products is filled in for the office only; the shop asks for them by the banner's id. */
    public record BannerResponse(UUID id, String title, String imageUrl, String link, int sortOrder, boolean active,
                                 LocalDateTime startsAt, LocalDateTime endsAt, List<BannerProduct> products) {
    }

    public record BannerProduct(UUID id, String name, String itemCode) {
    }

    public record ReviewRequest(@Min(1) @Max(5) int rating, @Size(max = 1000) String comment) {
    }

    /** What the public sees: a first name, never a number. */
    public record Review(String name, int rating, String comment, LocalDateTime createdAt) {
    }

    /** average is null while nobody has rated it. */
    public record Reviews(Double average, long count, List<Review> reviews) {
    }

    public record AdminReview(UUID id, String productName, String itemCode, String customerName, String customerPhone,
                              int rating, String comment, boolean hidden, LocalDateTime createdAt) {
    }

    public record Saved(UUID productId, String itemCode, String name, BigDecimal price, BigDecimal effectivePrice,
                        String imageUrl) {
    }

    public record AddressRequest(@NotBlank(message = "Give the address a name, like Home") @Size(max = 40) String label,
                                 @NotBlank(message = "District is required") String district,
                                 @NotBlank(message = "Address is required") @Size(max = 255) String address) {
    }

    public record Address(UUID id, String label, String district, String address) {
    }

    private ShopExtras() {
    }
}
