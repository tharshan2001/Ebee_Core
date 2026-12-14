package com.ebee.shop.controller;

import com.ebee.brand.service.BrandService;
import com.ebee.checkout.dto.CheckoutDtos;
import com.ebee.checkout.service.DeliveryRateService;
import com.ebee.common.response.ApiResponse;
import com.ebee.order.dto.OnlineQuote;
import com.ebee.shop.dto.ShopExtras;
import com.ebee.shop.service.BannerService;
import com.ebee.shop.service.ReviewService;
import com.ebee.shop.service.SavedService;
import com.ebee.shop.service.ShopAuthService;
import com.ebee.shop.service.ShopService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** The rest of the public shop: what anyone may see, and what a customer keeps under their own cookie. */
@RestController
@RequestMapping("/api/shop")
public class ShopExtrasController {

    private final ShopAuthService auth;
    private final ShopService shop;
    private final BannerService banners;
    private final ReviewService reviews;
    private final SavedService saved;
    private final DeliveryRateService rates;
    private final BrandService brands;

    public ShopExtrasController(ShopAuthService auth, ShopService shop, BannerService banners, ReviewService reviews,
                                SavedService saved, DeliveryRateService rates, BrandService brands) {
        this.auth = auth;
        this.shop = shop;
        this.banners = banners;
        this.reviews = reviews;
        this.saved = saved;
        this.rates = rates;
        this.brands = brands;
    }

    @GetMapping("/banners")
    public ResponseEntity<ApiResponse<List<ShopExtras.BannerResponse>>> banners() {
        return ResponseEntity.ok(ApiResponse.success("Banners", banners.showing()));
    }

    @GetMapping("/brands")
    public ResponseEntity<ApiResponse<List<String>>> brands() {
        return ResponseEntity.ok(ApiResponse.success("Brands", brands.getAllBrands().stream().map(com.ebee.brand.dto.BrandResponse::getName).toList()));
    }

    @GetMapping("/delivery-rates")
    public ResponseEntity<ApiResponse<List<CheckoutDtos.Rate>>> rates() {
        return ResponseEntity.ok(ApiResponse.success("Delivery rates", rates.list()));
    }

    @PostMapping("/quote")
    public ResponseEntity<ApiResponse<OnlineQuote>> quote(@CookieValue(name = ShopController.COOKIE, required = false) String token,
                                                          @Valid @RequestBody ShopExtras.Quote body) {
        // A visitor may check a price; only a proved phone can be told it has used a code.
        String phone = token == null || token.isBlank() ? null : phone(token);
        return ResponseEntity.ok(ApiResponse.success("Price", shop.quote(phone, body)));
    }

    @GetMapping("/products/{productId}/reviews")
    public ResponseEntity<ApiResponse<ShopExtras.Reviews>> reviews(@PathVariable UUID productId) {
        return ResponseEntity.ok(ApiResponse.success("Reviews", reviews.list(productId)));
    }

    @PutMapping("/products/{productId}/reviews")
    public ResponseEntity<ApiResponse<Void>> review(@CookieValue(name = ShopController.COOKIE, required = false) String token,
                                                    @PathVariable UUID productId,
                                                    @Valid @RequestBody ShopExtras.ReviewRequest body) {
        reviews.write(phone(token), productId, body);
        return ResponseEntity.ok(ApiResponse.success("Thank you", null));
    }

    @GetMapping("/saved")
    public ResponseEntity<ApiResponse<List<ShopExtras.Saved>>> saved(
            @CookieValue(name = ShopController.COOKIE, required = false) String token) {
        return ResponseEntity.ok(ApiResponse.success("Saved products", saved.products(phone(token))));
    }

    @PutMapping("/saved/{productId}")
    public ResponseEntity<ApiResponse<Void>> save(@CookieValue(name = ShopController.COOKIE, required = false) String token,
                                                  @PathVariable UUID productId) {
        saved.save(phone(token), productId);
        return ResponseEntity.ok(ApiResponse.success("Saved", null));
    }

    @DeleteMapping("/saved/{productId}")
    public ResponseEntity<ApiResponse<Void>> unsave(@CookieValue(name = ShopController.COOKIE, required = false) String token,
                                                    @PathVariable UUID productId) {
        saved.remove(phone(token), productId);
        return ResponseEntity.ok(ApiResponse.success("Removed", null));
    }

    @GetMapping("/addresses")
    public ResponseEntity<ApiResponse<List<ShopExtras.Address>>> addresses(
            @CookieValue(name = ShopController.COOKIE, required = false) String token) {
        return ResponseEntity.ok(ApiResponse.success("Addresses", saved.addresses(phone(token))));
    }

    @PostMapping("/addresses")
    public ResponseEntity<ApiResponse<ShopExtras.Address>> addAddress(
            @CookieValue(name = ShopController.COOKIE, required = false) String token,
            @Valid @RequestBody ShopExtras.AddressRequest body) {
        return ResponseEntity.ok(ApiResponse.success("Saved", saved.addAddress(phone(token), body)));
    }

    @DeleteMapping("/addresses/{id}")
    public ResponseEntity<ApiResponse<Void>> removeAddress(
            @CookieValue(name = ShopController.COOKIE, required = false) String token, @PathVariable UUID id) {
        saved.removeAddress(phone(token), id);
        return ResponseEntity.ok(ApiResponse.success("Removed", null));
    }

    private String phone(String token) {
        return auth.require(token).getPhone();
    }
}
