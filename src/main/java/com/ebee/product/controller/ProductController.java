package com.ebee.product.controller;

import com.ebee.common.enums.DiscountType;
import com.ebee.common.response.ApiResponse;
import com.ebee.common.response.PageResponse;
import com.ebee.product.dto.ProductListFilter;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.dto.ProductSearchResponse;
import com.ebee.product.dto.ProductSpecification;
import com.ebee.product.service.ProductService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.ebee.common.util.PaginationUtils;
import com.ebee.common.util.SortUtils;
import com.ebee.common.util.SortableFields;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;
    private final com.ebee.product.service.ProductImageOptimizer productImageOptimizer;
    private final Validator validator;
    private final ObjectMapper objectMapper;

    @PostMapping(consumes = "multipart/form-data")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ProductResponse>> createProduct(
            @RequestParam("name") String name,
            @RequestParam(value = "itemCode", required = false) String itemCode,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam("category") String category,
            @RequestParam(value = "price", required = false) BigDecimal price,
            @RequestParam(value = "costPrice", required = false) BigDecimal costPrice,
            @RequestParam(value = "images", required = false) MultipartFile[] images,
            @RequestParam(value = "discountType", required = false) String discountType,
            @RequestParam(value = "discountValue", required = false) BigDecimal discountValue,
            @RequestParam(value = "discountStartsAt", required = false) String discountStartsAt,
            @RequestParam(value = "discountEndsAt", required = false) String discountEndsAt,
            @RequestParam(value = "maxDiscountType", required = false) String maxDiscountType,
            @RequestParam(value = "maxDiscountValue", required = false) BigDecimal maxDiscountValue,
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "taxRateId", required = false) java.util.UUID taxRateId,
            @RequestParam(value = "subCategory", required = false) String subCategory,
            @RequestParam(value = "alertQuantity", required = false) BigDecimal alertQuantity,
            @RequestParam(value = "shelfLifeDays", required = false) Integer shelfLifeDays,
            @RequestParam(value = "weight", required = false) BigDecimal weight,
            @RequestParam(value = "notForSelling", required = false) Boolean notForSelling,
            @RequestParam(value = "tracksExpiry", required = false) Boolean tracksExpiry,
            @RequestParam(value = "productType", required = false) String productType,
            @RequestParam(value = "tags", required = false) String tags,
            @RequestParam(value = "specifications", required = false) String specificationsJson) {

        ProductRequest request = new ProductRequest();
        request.setProductType(productType);
        request.setName(name);
        request.setItemCode(itemCode);
        request.setDescription(description);
        request.setCategory(category);
        request.setPrice(price != null ? price : BigDecimal.ZERO);
        request.setCostPrice(costPrice != null ? costPrice : BigDecimal.ZERO);
        request.setDiscountType(DiscountType.fromString(discountType));
        request.setDiscountValue(discountValue);
        request.setDiscountStartsAt(dateTime(discountStartsAt));
        request.setDiscountEndsAt(dateTime(discountEndsAt));
        request.setDiscountDatesSet(discountStartsAt != null || discountEndsAt != null);
        request.setMaxDiscountType(DiscountType.fromString(maxDiscountType));
        request.setMaxDiscountValue(maxDiscountValue);
        request.setBrand(brand);
        request.setTaxRateId(taxRateId);
        request.setSubCategory(subCategory);
        request.setAlertQuantity(alertQuantity);
        request.setShelfLifeDays(shelfLifeDays);
        request.setWeight(weight);
        request.setNotForSelling(notForSelling);
        request.setTracksExpiry(tracksExpiry);
        request.setTags(tags);
        if (specificationsJson != null && !specificationsJson.isBlank()) {
            try {
                request.setSpecifications(objectMapper.readValue(specificationsJson, new TypeReference<List<ProductSpecification>>() {}));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalArgumentException("Invalid specifications JSON: " + e.getOriginalMessage());
            }
        }
        if (images != null) {
            request.setImages(Arrays.asList(images));
        }
        validate(request);

        ProductResponse response = productService.createProduct(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Product created successfully", response));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<ProductResponse>> getProductById(@PathVariable UUID id) {
        ProductResponse response = productService.getProductById(id);
        return ResponseEntity.ok(ApiResponse.success("Product retrieved successfully", response));
    }

    @GetMapping("/item-code/{itemCode}")
    public ResponseEntity<ApiResponse<ProductResponse>> getProductByItemCode(@PathVariable String itemCode) {
        ProductResponse response = productService.getProductByItemCode(itemCode);
        return ResponseEntity.ok(ApiResponse.success("Product retrieved successfully", response));
    }

    /**
     * The product list. {@code active} is "true", "false" or "all"; left out, a search returns products
     * on sale only (what the product pickers need) and the plain list returns everything an admin may see.
     */
    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<ProductResponse>>> getAllProducts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String stock,
            @RequestParam(required = false) String active) {
        boolean searching = search != null && !search.isBlank();
        String shown = active == null && searching ? "true" : active;
        return listed(new ProductListFilter(search, category, stock, shown), sort, page, size, "Products retrieved successfully");
    }

    /** Stock is a total across locations, not a column, so it is sorted by the query itself. */
    private ResponseEntity<ApiResponse<PageResponse<ProductResponse>>> listed(ProductListFilter filter, String sort,
                                                                              int page, int size, String message) {
        boolean byStock = sort.equals("stock,asc") || sort.equals("stock,desc");
        // The id settles ties, so no product repeats or goes missing between pages.
        Sort order = SortUtils.parse(byStock ? "name,asc" : sort, SortableFields.AllowedFor.PRODUCT).and(Sort.by("id"));
        Pageable pageable = PageRequest.of(PaginationUtils.safePage(page), PaginationUtils.safeSize(size), order);
        Page<ProductResponse> products = productService.listProducts(filter, byStock ? sort.substring(6) : null, pageable);
        return ResponseEntity.ok(ApiResponse.success(message, PageResponse.from(products)));
    }

    @GetMapping("/search")
    public ResponseEntity<ApiResponse<List<ProductResponse>>> searchProducts(@RequestParam("q") String query) {
        List<ProductResponse> response = productService.searchProducts(query.trim());
        return ResponseEntity.ok(ApiResponse.success("Products retrieved successfully", response));
    }

    @GetMapping("/search/advanced")
    public ResponseEntity<ApiResponse<ProductSearchResponse>> searchProductsAdvanced(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortOrder,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size) {

        ProductSearchResponse response = productService.searchProductsAdvanced(
                search, category, minPrice, maxPrice, sortBy, sortOrder, page, size);
        return ResponseEntity.ok(ApiResponse.success("Products retrieved successfully", response));
    }

    @GetMapping("/active")
    public ResponseEntity<ApiResponse<PageResponse<ProductResponse>>> getActiveProducts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String stock) {
        return listed(new ProductListFilter(null, category, stock, "true"), sort, page, size,
                "Active products retrieved successfully");
    }

    @GetMapping("/featured")
    public ResponseEntity<ApiResponse<PageResponse<ProductResponse>>> getFeaturedProducts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "8") int size) {
        Pageable pageable = PageRequest.of(PaginationUtils.safePage(page), PaginationUtils.safeSize(size));
        PageResponse<ProductResponse> response = PageResponse.from(productService.getFeaturedProducts(pageable));
        return ResponseEntity.ok(ApiResponse.success("Featured products retrieved successfully", response));
    }

    /** The agent app's catalogue, a page at a time. */
    /** One batch of stored images; call again with {@code after=next} until next is null. */
    @PostMapping("/images/optimize")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<ApiResponse<com.ebee.product.service.ProductImageOptimizer.Result>> optimizeImages(
            @RequestParam(required = false) UUID after,
            @RequestParam(defaultValue = "20") int limit) {
        return ResponseEntity.ok(ApiResponse.success("Images processed", productImageOptimizer.optimize(after, limit)));
    }

    @GetMapping("/shop")
    public ResponseEntity<ApiResponse<ProductSearchResponse>> getShopProducts(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "false") boolean offers,
            @RequestParam(required = false) String brand,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) UUID banner,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "24") int size) {
        ProductSearchResponse response = productService.getShopProducts(
                new com.ebee.product.dto.ShopSearch(search, category, offers, brand, minPrice, maxPrice, sort, banner), page, size);
        return ResponseEntity.ok(ApiResponse.success("Products retrieved successfully", response));
    }

    @GetMapping("/deals")
    public ResponseEntity<ApiResponse<PageResponse<ProductResponse>>> getDealProducts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "4") int size) {
        Pageable pageable = PageRequest.of(PaginationUtils.safePage(page), PaginationUtils.safeSize(size));
        PageResponse<ProductResponse> response = PageResponse.from(productService.getDealProducts(pageable));
        return ResponseEntity.ok(ApiResponse.success("Deal products retrieved successfully", response));
    }

    @GetMapping("/best-sellers")
    public ResponseEntity<ApiResponse<PageResponse<ProductResponse>>> getBestSellerProducts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "9") int size) {
        Pageable pageable = PageRequest.of(PaginationUtils.safePage(page), PaginationUtils.safeSize(size));
        PageResponse<ProductResponse> response = PageResponse.from(productService.getBestSellerProducts(pageable));
        return ResponseEntity.ok(ApiResponse.success("Best seller products retrieved successfully", response));
    }

    @GetMapping("/new-arrivals")
    public ResponseEntity<ApiResponse<PageResponse<ProductResponse>>> getNewArrivals(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "8") int size) {
        Pageable pageable = PageRequest.of(PaginationUtils.safePage(page), PaginationUtils.safeSize(size));
        PageResponse<ProductResponse> response = PageResponse.from(productService.getNewArrivals(pageable));
        return ResponseEntity.ok(ApiResponse.success("New arrivals retrieved successfully", response));
    }

    @GetMapping("/stats")
    public ResponseEntity<ApiResponse<java.util.Map<String, Object>>> getProductStats() {
        return ResponseEntity.ok(ApiResponse.success("Product stats retrieved successfully", productService.getProductStats()));
    }

    @PatchMapping(value = "/{id}", consumes = "multipart/form-data")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ProductResponse>> updateProduct(
            @PathVariable UUID id,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "itemCode", required = false) String itemCode,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "price", required = false) BigDecimal price,
            @RequestParam(value = "costPrice", required = false) BigDecimal costPrice,
            @RequestParam(value = "images", required = false) MultipartFile[] images,
            @RequestParam(value = "discountType", required = false) String discountType,
            @RequestParam(value = "discountValue", required = false) BigDecimal discountValue,
            @RequestParam(value = "discountStartsAt", required = false) String discountStartsAt,
            @RequestParam(value = "discountEndsAt", required = false) String discountEndsAt,
            @RequestParam(value = "maxDiscountType", required = false) String maxDiscountType,
            @RequestParam(value = "maxDiscountValue", required = false) BigDecimal maxDiscountValue,
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "taxRateId", required = false) String taxRateId,
            @RequestParam(value = "subCategory", required = false) String subCategory,
            @RequestParam(value = "alertQuantity", required = false) BigDecimal alertQuantity,
            @RequestParam(value = "shelfLifeDays", required = false) Integer shelfLifeDays,
            @RequestParam(value = "weight", required = false) BigDecimal weight,
            @RequestParam(value = "notForSelling", required = false) Boolean notForSelling,
            @RequestParam(value = "tracksExpiry", required = false) Boolean tracksExpiry,
            @RequestParam(value = "tags", required = false) String tags,
            @RequestParam(value = "specifications", required = false) String specificationsJson,
            @RequestParam(value = "removeImageUrls", required = false) List<String> removeImageUrls) {

        ProductRequest request = new ProductRequest();
        request.setName(name);
        request.setItemCode(itemCode);
        request.setDescription(description);
        request.setCategory(category);
        request.setPrice(price);
        request.setCostPrice(costPrice);
        request.setDiscountType(DiscountType.fromString(discountType));
        request.setDiscountValue(discountValue);
        request.setDiscountStartsAt(dateTime(discountStartsAt));
        request.setDiscountEndsAt(dateTime(discountEndsAt));
        request.setDiscountDatesSet(discountStartsAt != null || discountEndsAt != null);
        request.setDiscountFieldsSet(discountType != null || discountValue != null);
        request.setMaxDiscountType(DiscountType.fromString(maxDiscountType));
        request.setMaxDiscountValue(maxDiscountValue);
        request.setMaxDiscountFieldsSet(maxDiscountType != null || maxDiscountValue != null);
        request.setBrand(brand);
        if (taxRateId != null && taxRateId.isBlank()) {
            request.setClearTaxRate(true);
        } else if (taxRateId != null) {
            request.setTaxRateId(UUID.fromString(taxRateId.trim()));
        }
        request.setSubCategory(subCategory);
        request.setAlertQuantity(alertQuantity);
        request.setShelfLifeDays(shelfLifeDays);
        request.setWeight(weight);
        request.setNotForSelling(notForSelling);
        request.setTracksExpiry(tracksExpiry);
        request.setTags(tags);
        if (specificationsJson != null && !specificationsJson.isBlank()) {
            try {
                request.setSpecifications(objectMapper.readValue(specificationsJson, new TypeReference<List<ProductSpecification>>() {}));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalArgumentException("Invalid specifications JSON: " + e.getOriginalMessage());
            }
        }
        request.setRemoveImageUrls(removeImageUrls);
        if (images != null) {
            request.setImages(Arrays.asList(images));
        }
        validate(request);

        ProductResponse response = productService.updateProduct(id, request);
        return ResponseEntity.ok(ApiResponse.success("Product updated successfully", response));
    }

    @GetMapping("/category/{category}")
    public ResponseEntity<ApiResponse<List<ProductResponse>>> getProductsByCategory(
            @PathVariable String category) {
        List<ProductResponse> response = productService.getProductsByCategory(category);
        return ResponseEntity.ok(ApiResponse.success("Products retrieved successfully", response));
    }

    @PostMapping("/{id}/images")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ProductResponse>> uploadProductImages(
            @PathVariable UUID id,
            @RequestParam("images") MultipartFile[] images) {

        ProductResponse response = productService.addImagesToProduct(id, Arrays.asList(images));
        return ResponseEntity.ok(ApiResponse.success("Images uploaded successfully", response));
    }

    @DeleteMapping("/{productId}/images/{imageId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteProductImage(
            @PathVariable UUID productId,
            @PathVariable UUID imageId) {

        productService.deleteProductImage(productId, imageId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping(value = "/{productId}/images/{imageId}", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ProductResponse>> replaceProductImage(
            @PathVariable UUID productId,
            @PathVariable UUID imageId,
            @RequestParam("image") MultipartFile image) {

        return ResponseEntity.ok(ApiResponse.success("Image replaced", productService.replaceProductImage(productId, imageId, image)));
    }

    @PatchMapping("/{productId}/images/{imageId}/main")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ProductResponse>> setMainProductImage(
            @PathVariable UUID productId,
            @PathVariable UUID imageId) {

        return ResponseEntity.ok(ApiResponse.success("Main image set", productService.setMainProductImage(productId, imageId)));
    }

    @PatchMapping("/{id}/activate")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ProductResponse>> activateProduct(@PathVariable UUID id) {
        ProductResponse response = productService.activateProduct(id);
        return ResponseEntity.ok(ApiResponse.success("Product activated successfully", response));
    }

    @PatchMapping("/{id}/deactivate")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Void>> deactivateProduct(@PathVariable UUID id) {
        productService.deleteProduct(id);
        return ResponseEntity.ok(ApiResponse.success("Product deactivated successfully", null));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteProduct(@PathVariable UUID id) {
        productService.deleteProduct(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/label")
    public ResponseEntity<Resource> downloadLabel(@PathVariable UUID id) {
        byte[] pdf = productService.generateProductLabelPdf(id);
        ByteArrayResource resource = new ByteArrayResource(pdf);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=product-label-" + id + ".pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(resource);
    }

    private void validate(ProductRequest request) {
        Set<jakarta.validation.ConstraintViolation<ProductRequest>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .collect(Collectors.joining("; "));
            throw new IllegalArgumentException(message);
        }
    }
    /** Blank means "no date". */
    private static java.time.LocalDateTime dateTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalDateTime.parse(value.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("Dates look like 2026-04-14T09:00");
        }
    }
}
