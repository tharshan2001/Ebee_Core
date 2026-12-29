package com.ebee.product.service;

import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.dto.ProductSearchResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ProductService {

    ProductResponse createProduct(ProductRequest request);

    ProductResponse getProductById(UUID id);

    ProductResponse getProductByItemCode(String itemCode);

    List<ProductResponse> getAllProducts();

    List<ProductResponse> getProductsByCategory(String category);

    List<ProductResponse> getActiveProducts();

    Page<ProductResponse> getAllProductsPaginated(Pageable pageable, String category, String stock);

    /** The product list; {@code stockSort} is "asc", "desc" or null. Only admins see products taken off sale. */
    Page<ProductResponse> listProducts(com.ebee.product.dto.ProductListFilter filter, String stockSort, Pageable pageable);

    Map<String, Object> getProductStats();

    List<ProductResponse> searchProducts(String search);

    ProductSearchResponse searchProductsAdvanced(String search, String category, BigDecimal minPrice, BigDecimal maxPrice, String sortBy, String sortOrder, int page, int size);

    ProductResponse updateProduct(UUID id, ProductRequest request);

    ProductResponse addImagesToProduct(UUID id, List<MultipartFile> images);

    ProductResponse activateProduct(UUID id);

    void deleteProduct(UUID id);

    void deleteProductImage(UUID productId, UUID imageId);

    /** Swaps one photo for another, keeping its place in the order. */
    ProductResponse replaceProductImage(UUID productId, UUID imageId, MultipartFile file);

    /** Moves a photo to the front, so it becomes the product's main image. */
    ProductResponse setMainProductImage(UUID productId, UUID imageId);

    byte[] generateProductLabelPdf(UUID id);

    Page<ProductResponse> getFeaturedProducts(Pageable pageable);

    Page<ProductResponse> getDealProducts(Pageable pageable);

    /** One page of the catalogue for taking orders: sold-out products come last. */
    ProductSearchResponse getShopProducts(com.ebee.product.dto.ShopSearch search, int page, int size);

    Page<ProductResponse> getBestSellerProducts(Pageable pageable);

    Page<ProductResponse> getNewArrivals(Pageable pageable);
}
