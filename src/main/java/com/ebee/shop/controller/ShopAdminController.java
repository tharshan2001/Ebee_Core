package com.ebee.shop.controller;

import com.ebee.common.response.ApiResponse;
import com.ebee.shop.dto.ShopExtras;
import com.ebee.shop.service.BannerService;
import com.ebee.shop.service.ReviewService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

/** The office's side of the shop: banners and reviews. */
@RestController
@RequestMapping("/api/shop-admin")
@PreAuthorize("hasRole('ADMIN')")
public class ShopAdminController {

    private final BannerService banners;
    private final ReviewService reviews;

    public ShopAdminController(BannerService banners, ReviewService reviews) {
        this.banners = banners;
        this.reviews = reviews;
    }

    @GetMapping("/banners")
    public ResponseEntity<ApiResponse<List<ShopExtras.BannerResponse>>> banners() {
        return ResponseEntity.ok(ApiResponse.success("Banners", banners.all()));
    }

    @PostMapping("/banners")
    public ResponseEntity<ApiResponse<ShopExtras.BannerResponse>> create(@Valid @RequestBody ShopExtras.BannerRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Banner created", banners.create(body)));
    }

    @PutMapping("/banners/{id}")
    public ResponseEntity<ApiResponse<ShopExtras.BannerResponse>> update(@PathVariable UUID id,
                                                                         @Valid @RequestBody ShopExtras.BannerRequest body) {
        return ResponseEntity.ok(ApiResponse.success("Saved", banners.update(id, body)));
    }

    @PostMapping(value = "/banners/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<ShopExtras.BannerResponse>> image(@PathVariable UUID id,
                                                                        @RequestParam("image") MultipartFile image) {
        return ResponseEntity.ok(ApiResponse.success("Picture saved", banners.setImage(id, image)));
    }

    @DeleteMapping("/banners/{id}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable UUID id) {
        banners.delete(id);
        return ResponseEntity.ok(ApiResponse.success("Removed", null));
    }

    @GetMapping("/reviews")
    public ResponseEntity<ApiResponse<Page<ShopExtras.AdminReview>>> reviews(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(ApiResponse.success("Reviews", reviews.all(page, size)));
    }

    @PutMapping("/reviews/{id}/hidden")
    public ResponseEntity<ApiResponse<Void>> hide(@PathVariable UUID id, @RequestParam boolean value) {
        reviews.setHidden(id, value);
        return ResponseEntity.ok(ApiResponse.success("Saved", null));
    }
}
