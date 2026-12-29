package com.ebee.product.service;

import com.ebee.common.util.PaginationUtils;
import com.ebee.brand.service.BrandService;
import com.ebee.category.service.CategoryService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.service.PrintTemplateService;
import com.ebee.product.dto.ProductListFilter;
import com.ebee.product.dto.LabelData;
import com.ebee.common.port.StoragePort;
import com.ebee.inventory.mapper.InventoryMapper;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.dto.ProductImageResponse;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.dto.ProductSearchResponse;
import com.ebee.product.entity.Product;
import com.ebee.product.entity.ProductImage;
import com.ebee.product.mapper.ProductMapper;
import com.ebee.product.repository.ProductImageRepository;
import com.ebee.product.repository.ProductRepository;
import com.ebee.common.util.SlugService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    private final ProductRepository productRepository;
    private final ProductMapper productMapper;
    private final ProductImageRepository productImageRepository;
    private final StoragePort storagePort;
    private final JdbcTemplate jdbcTemplate;
    private final InventoryService inventoryService;
    private final InventoryMapper inventoryMapper;
    private final EntityManager entityManager;
    private final CategoryService categoryService;
    private final BrandService brandService;
    private final PrintTemplateService printTemplateService;
    private final com.ebee.tax.service.TaxService taxService;
    private final com.ebee.common.security.SecurityService securityService;
    private final SlugService slugService;

    static final int MAX_IMAGES = 10;

    @Transactional
    @Override
    public ProductResponse createProduct(ProductRequest request) {
        if (request.getItemCode() == null || request.getItemCode().isBlank()) {
            request.setItemCode(generateItemCode());
        } else {
            request.setItemCode(request.getItemCode().trim());
        }
        if (productRepository.existsByItemCodeIgnoreCase(request.getItemCode())) {
            throw new IllegalArgumentException("Item code already exists: " + request.getItemCode());
        }

        requireName(request.getName());
        request.setCategory(categoryService.findByNameOrThrow(request.getCategory()).getName());
        String sub = request.getSubCategory() == null || request.getSubCategory().isBlank() ? null : request.getSubCategory().trim();
        if (sub != null) {
            categoryService.requireSubCategory(request.getCategory(), sub);
        }
        validateDiscount(request);
        request.setBrand(brandService.resolve(request.getBrand()));

        Product product = productMapper.toEntity(request);
        if (request.getTaxRateId() != null) {
            taxService.requireRate(request.getTaxRateId());
        }
        if (product.getPrice() == null) {
            product.setPrice(BigDecimal.ZERO);
        }
        requireDiscountWithinPrice(request.getDiscountType(), request.getDiscountValue(), product.getPrice());
        if (product.getCostPrice() == null) {
            product.setCostPrice(BigDecimal.ZERO);
        }
        product.setSubCategory(sub);
        product.setNotForSelling(Boolean.TRUE.equals(request.getNotForSelling()));
        boolean header = "VARIABLE".equalsIgnoreCase(request.getProductType());
        if (header) {
            product.setProductType("VARIABLE");
        }
        Product savedProduct = productRepository.save(product);
        productRepository.flush();
        UUID productId = savedProduct.getId();
        log.info("Product saved with ID: {}", productId);

        if (!header) {
            inventoryService.createInventory(productId, BigDecimal.ZERO, savedProduct.getAlertQuantity());
            log.info("Inventory created for product: {}", productId);
        }

        if (request.getImages() != null && !request.getImages().isEmpty()) {
            List<MultipartFile> imageList = request.getImages().stream()
                    .filter(img -> img != null && !img.isEmpty())
                    .toList();
            requireRoomForImages(0, imageList.size());

            int sortOrder = 0;
            for (MultipartFile image : imageList) {
                String imageUrl = uploadKeepingOnCommit(image, "products/" + productId, imageObjectName(savedProduct.getName(), sortOrder));
                if (imageUrl != null) {
                    jdbcTemplate.update(
                            "INSERT INTO product_images (id, product_id, image_url, image_name, image_type, sort_order, created_at) VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)",
                            UUID.randomUUID(), productId, imageUrl, image.getOriginalFilename(), image.getContentType(), sortOrder++
                    );
                    log.info("Image inserted for product_id={}", productId);
                }
            }
        }

        return getProductById(productId);
    }

    /** The next free ITM-nnnnn code; numbers someone already typed by hand are skipped. */
    private String generateItemCode() {
        String code;
        do {
            code = String.format("ITM-%05d", productRepository.nextItemCodeNumber());
        } while (productRepository.existsByItemCodeIgnoreCase(code));
        return code;
    }

    @Override
    public ProductResponse getProductById(UUID id) {
        Product product = productRepository.findByIdWithRelations(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));
        requireVisible(product);
        return toResponseWithRelations(product);
    }

    @Override
    public ProductResponse getProductByItemCode(String itemCode) {
        Product product = productRepository.findByItemCodeWithRelations(itemCode)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "itemCode", itemCode));
        requireVisible(product);
        return toResponseWithRelations(product);
    }

    @Override
    public List<ProductResponse> getAllProducts() {
        List<Product> products = productRepository.findAllWithInventoryAndImages();
        return buildResponsesWithBatchImages(products);
    }

    @Override
    public List<ProductResponse> getProductsByCategory(String category) {
        boolean admin = securityService.isAdmin();
        List<Product> products = productRepository.findByCategoryIgnoreCase(category).stream()
                .filter(p -> admin || Boolean.TRUE.equals(p.getIsActive()))
                .toList();
        return buildResponsesWithBatchImages(products);
    }

    @Override
    public List<ProductResponse> getActiveProducts() {
        List<Product> products = productRepository.findAllWithInventoryAndImages().stream()
                .filter(p -> Boolean.TRUE.equals(p.getIsActive()))
                .toList();
        return buildResponsesWithBatchImages(products);
    }

    @Override
    public Page<ProductResponse> getAllProductsPaginated(Pageable pageable, String category, String stock) {
        return listProducts(new ProductListFilter(null, category, stock, null), null, pageable);
    }

    @Override
    public Page<ProductResponse> listProducts(ProductListFilter filter, String stockSort, Pageable pageable) {
        // Products taken off sale are for admins only.
        String active = securityService.isAdmin() ? filter.active() : "true";
        // Visitors are not shown stock levels, so they cannot filter or sort by them either.
        var caller = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean signedIn = caller != null && caller.isAuthenticated()
                && !(caller instanceof org.springframework.security.authentication.AnonymousAuthenticationToken);
        Page<UUID> idPage = productRepository.findListedProductIds(filter.search(), filter.category(), active,
                signedIn ? filter.stock() : "", signedIn && stockSort != null ? stockSort : "", pageable);
        return toProductResponsePage(idPage, pageable);
    }

    @Override
    public Map<String, Object> getProductStats() {
        Map<String, Object> stats = new java.util.LinkedHashMap<>();
        BigDecimal minPrice = productRepository.findMinActivePrice();
        BigDecimal maxPrice = productRepository.findMaxActivePrice();
        stats.put("minPrice", minPrice != null ? minPrice : BigDecimal.ZERO);
        stats.put("maxPrice", maxPrice != null ? maxPrice : BigDecimal.ZERO);
        // The admin product list's summary cards read these counts; the catalog reads the price range above.
        stats.put("total", productRepository.count());
        stats.put("active", productRepository.countByIsActiveTrue());
        stats.put("lowStock", productRepository.countListedProducts("", "", "", "low"));
        stats.put("outOfStock", productRepository.countListedProducts("", "", "", "out"));
        return stats;
    }

    @Override
    public Page<ProductResponse> getFeaturedProducts(Pageable pageable) {
        return toProductResponsePage(productRepository.findFeaturedProductIds(pageable), pageable);
    }

    @Override
    public Page<ProductResponse> getDealProducts(Pageable pageable) {
        return toProductResponsePage(productRepository.findDealProductIds(java.time.LocalDateTime.now(), pageable), pageable);
    }

    @Override
    public Page<ProductResponse> getBestSellerProducts(Pageable pageable) {
        return toProductResponsePage(productRepository.findBestSellerProductIds(pageable), pageable);
    }

    @Override
    public Page<ProductResponse> getNewArrivals(Pageable pageable) {
        return toProductResponsePage(productRepository.findNewArrivalProductIds(pageable), pageable);
    }

    /** A product taken off sale does not exist for anyone but admins. */
    private void requireVisible(Product product) {
        if (!Boolean.TRUE.equals(product.getIsActive()) && !securityService.isAdmin()) {
            throw new ResourceNotFoundException("Product", "id", product.getId());
        }
    }

    private Page<ProductResponse> toProductResponsePage(Page<UUID> idPage, Pageable pageable) {
        if (!idPage.hasContent()) {
            // Keep the total: a page past the end is not an empty list.
            return new PageImpl<>(List.of(), pageable, idPage.getTotalElements());
        }
        List<Product> products = productRepository.findProductsWithRelationsByIds(Set.copyOf(idPage.getContent()));
        Map<UUID, Product> productMap = products.stream()
                .collect(Collectors.toMap(Product::getId, p -> p));
        List<ProductResponse> responses = idPage.getContent().stream()
                .map(id -> toResponseWithRelations(productMap.get(id)))
                .toList();
        return new PageImpl<>(responses, pageable, idPage.getTotalElements());
    }

    @Transactional(readOnly = true)
    @Override
    public List<ProductResponse> searchProducts(String search) {
        return productRepository.findBySearchTerm(search).stream()
                .map(this::toResponseWithRelations)
                .toList();
    }

    @Override
    public ProductSearchResponse searchProductsAdvanced(String search, String category, BigDecimal minPrice, BigDecimal maxPrice, String sortBy, String sortOrder, int page, int size) {
        boolean hasSearch = search != null && !search.trim().isEmpty();
        boolean hasCategory = category != null && !category.trim().isEmpty();
        boolean hasPriceRange = minPrice != null && maxPrice != null;

        String direction = "asc".equalsIgnoreCase(sortOrder) ? "asc" : "desc";
        org.springframework.data.domain.Sort sort = com.ebee.common.util.SortUtils
                .parse((sortBy != null ? sortBy : "createdAt") + "," + direction,
                        com.ebee.common.util.SortableFields.AllowedFor.PRODUCT)
                .and(org.springframework.data.domain.Sort.by("id"));
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(
                PaginationUtils.safePage(page), PaginationUtils.safeSize(size), sort);

        Page<UUID> idPage;

        if (hasSearch && hasCategory && hasPriceRange) {
            idPage = productRepository.findProductIdsBySearchTermAndCategoryAndPriceRange(search.trim(), category.trim(), minPrice, maxPrice, pageable);
        } else if (hasSearch && hasCategory) {
            idPage = productRepository.findProductIdsBySearchTermAndCategory(search.trim(), category.trim(), pageable);
        } else if (hasSearch && hasPriceRange) {
            idPage = productRepository.findProductIdsBySearchTermAndPriceRange(search.trim(), minPrice, maxPrice, pageable);
        } else if (hasSearch) {
            idPage = productRepository.findProductIdsBySearchTerm(search.trim(), pageable);
        } else if (hasCategory && hasPriceRange) {
            idPage = productRepository.findActiveProductIdsByCategoryAndPriceRange(category.trim(), minPrice, maxPrice, pageable);
        } else if (hasCategory) {
            idPage = productRepository.findActiveProductIdsByCategory(category.trim(), pageable);
        } else if (hasPriceRange) {
            idPage = productRepository.findActiveProductIdsByPriceRange(minPrice, maxPrice, pageable);
        } else {
            idPage = productRepository.findActiveProductIds(pageable);
        }

        return toSearchResponse(idPage);
    }

    @Override
    public ProductSearchResponse getShopProducts(com.ebee.product.dto.ShopSearch search, int page, int size) {
        return toSearchResponse(productRepository.findShopProductIds(
                search.search(), search.category(), search.offers(), search.brand(), search.minPrice(),
                search.maxPrice(), search.sort(), java.time.LocalDateTime.now(),
                search.banner(), com.ebee.product.dto.ShopSearch.ANY_BANNER,
                org.springframework.data.domain.PageRequest.of(
                        PaginationUtils.safePage(page), PaginationUtils.safeSize(size))));
    }

    private ProductSearchResponse toSearchResponse(Page<UUID> idPage) {
        if (!idPage.hasContent()) {
            return new ProductSearchResponse(List.of(), false, idPage.getTotalPages(), idPage.getTotalElements());
        }

        List<UUID> ids = idPage.getContent();
        boolean hasMore = idPage.hasNext();

        List<Product> products = productRepository.findProductsWithRelationsByIds(Set.copyOf(ids));
        Map<UUID, Product> productMap = products.stream().collect(Collectors.toMap(Product::getId, p -> p));
        List<ProductResponse> responses = ids.stream().map(id -> toResponseWithRelations(productMap.get(id))).toList();
        return new ProductSearchResponse(responses, hasMore, idPage.getTotalPages(), idPage.getTotalElements());
    }

    private List<ProductResponse> buildResponsesWithBatchImages(List<Product> products) {
        if (products.isEmpty()) return List.of();

        List<UUID> productIds = products.stream().map(Product::getId).toList();
        Map<UUID, List<ProductImage>> imagesByProductId = productImageRepository
                .findByProductIdsWithProductOrderBySortOrder(productIds)
                .stream()
                .collect(Collectors.groupingBy(pi -> pi.getProduct().getId()));

        return products.stream()
                .map(p -> {
                    ProductResponse response = productMapper.toResponse(p);
                    List<ProductImage> productImages = imagesByProductId.getOrDefault(p.getId(), List.of());
                    response.setImageUrls(productImages.stream().map(ProductImage::getImageUrl).toList());
                    response.setImages(productImages.stream().map(this::toProductImageResponse).toList());
                    response.setInventory(inventoryMapper.toProductSummary(p.getInventories()));
                    return response;
                })
                .toList();
    }

    @Transactional
    @Override
    public ProductResponse updateProduct(UUID id, ProductRequest request) {
        Product product = productRepository.findByIdWithRelations(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));

        if (request.getName() != null) {
            requireName(request.getName());
            product.setName(request.getName());
        }
        if (request.getItemCode() != null && !request.getItemCode().isBlank()) {
            String itemCode = request.getItemCode().trim();
            if (!itemCode.equalsIgnoreCase(product.getItemCode()) &&
                productRepository.existsByItemCodeIgnoreCaseAndIdNot(itemCode, id)) {
                throw new IllegalArgumentException("Item code already exists: " + itemCode);
            }
            product.setItemCode(itemCode);
        }
        if (request.getDescription() != null) {
            product.setDescription(request.getDescription());
        }
        if (request.getCategory() != null && !request.getCategory().equals(product.getCategory())) {
            product.setCategory(categoryService.findByNameOrThrow(request.getCategory()).getName());
            // A sub-category belongs to one category; moving the product drops one that no longer fits.
            if (request.getSubCategory() == null && product.getSubCategory() != null
                    && !subCategoryFits(request.getCategory(), product.getSubCategory())) {
                product.setSubCategory(null);
            }
        }
        if (request.getPrice() != null) {
            product.setPrice(request.getPrice());
        }
        if (request.getCostPrice() != null) {
            product.setCostPrice(request.getCostPrice());
        }
        validateDiscount(request);
        if (request.isDiscountFieldsSet()) {
            product.setDiscountType(request.getDiscountType() != null ? request.getDiscountType().name() : null);
            product.setDiscountValue(request.getDiscountValue());
        }
        // Only when one of them is changed, so an older product can still have its other details edited.
        if (request.getPrice() != null || request.isDiscountFieldsSet()) {
            requireDiscountWithinPrice(product.getDiscountType() == null ? null : com.ebee.common.enums.DiscountType.valueOf(product.getDiscountType()),
                    product.getDiscountValue(), product.getPrice());
        }
        if (request.isDiscountDatesSet()) {
            product.setDiscountStartsAt(request.getDiscountStartsAt());
            product.setDiscountEndsAt(request.getDiscountEndsAt());
        }
        if (product.getDiscountValue() == null) {
            product.setDiscountStartsAt(null);
            product.setDiscountEndsAt(null);
        } else if (product.getDiscountStartsAt() != null && product.getDiscountEndsAt() != null
                && !product.getDiscountEndsAt().isAfter(product.getDiscountStartsAt())) {
            throw new IllegalArgumentException("The discount must end after it starts");
        }
        if (request.isMaxDiscountFieldsSet()) {
            product.setMaxDiscountType(request.getMaxDiscountType() != null ? request.getMaxDiscountType().name() : null);
            product.setMaxDiscountValue(request.getMaxDiscountValue());
        }
        // Whichever of the two this request changes, a fixed maximum discount must not exceed the price.
        if ((request.getPrice() != null || request.isMaxDiscountFieldsSet())
                && "FIXED".equals(product.getMaxDiscountType()) && product.getMaxDiscountValue() != null
                && product.getPrice() != null && product.getMaxDiscountValue().compareTo(product.getPrice()) > 0) {
            throw new IllegalArgumentException("The maximum discount of " + product.getMaxDiscountValue()
                    + " is more than the price of " + product.getPrice());
        }
        if (request.getBrand() != null) {
            product.setBrand(brandService.resolve(request.getBrand()));
        }
        if (request.getSubCategory() != null) {
            String sub = request.getSubCategory().isBlank() ? null : request.getSubCategory().trim();
            if (sub != null) {
                categoryService.requireSubCategory(product.getCategory(), sub);
            }
            product.setSubCategory(sub);
        }
        if (request.getShelfLifeDays() != null) {
            product.setShelfLifeDays(request.getShelfLifeDays() > 0 ? request.getShelfLifeDays() : null);
        }
        if (request.getWeight() != null) {
            product.setWeight(request.getWeight());
        }
        if (request.getNotForSelling() != null) {
            product.setNotForSelling(request.getNotForSelling());
        }
        boolean alertChanged = request.getAlertQuantity() != null
                && (product.getAlertQuantity() == null || product.getAlertQuantity().compareTo(request.getAlertQuantity()) != 0);
        if (request.getAlertQuantity() != null) {
            product.setAlertQuantity(request.getAlertQuantity());
        }
        if (request.getTaxRateId() != null) {
            product.setTaxRateId(taxService.requireRate(request.getTaxRateId()).getId());
        } else if (request.isClearTaxRate()) {
            product.setTaxRateId(null);
        }
        if (request.getTracksExpiry() != null) {
            product.setTracksExpiry(request.getTracksExpiry());
        }
        if (request.getTags() != null) {
            product.setTags(request.getTags());
        }
        if (request.getSpecifications() != null) {
            product.setSpecifications(request.getSpecifications());
        }

        boolean imagesChanged = false;
        if (request.getRemoveImageUrls() != null && !request.getRemoveImageUrls().isEmpty()) {
            for (String imageUrl : request.getRemoveImageUrls()) {
                productImageRepository.deleteByProductIdAndImageUrl(id, imageUrl);
            }
            deleteFilesAfterCommit(new ArrayList<>(request.getRemoveImageUrls()));
            product.getImages().removeIf(img -> request.getRemoveImageUrls().contains(img.getImageUrl()));
            jdbcTemplate.update("UPDATE product_images SET sort_order = s.new_order FROM (SELECT id, ROW_NUMBER() OVER (ORDER BY sort_order) - 1 AS new_order FROM product_images WHERE product_id = ?) s WHERE product_images.id = s.id", id);
            imagesChanged = true;
        }

        if (request.getImages() != null && !request.getImages().isEmpty()) {
            int baseSortOrder = product.getImages().size();

            List<MultipartFile> imageList = request.getImages().stream()
                    .filter(img -> img != null && !img.isEmpty())
                    .toList();
            requireRoomForImages(baseSortOrder, imageList.size());

            int sortOrder = baseSortOrder;
            for (MultipartFile image : imageList) {
                String imageUrl = uploadKeepingOnCommit(image, "products/" + id, imageObjectName(product.getName(), sortOrder));
                if (imageUrl != null) {
                    jdbcTemplate.update(
                            "INSERT INTO product_images (id, product_id, image_url, image_name, image_type, sort_order, created_at) VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)",
                            UUID.randomUUID(), id, imageUrl, image.getOriginalFilename(), image.getContentType(), sortOrder++
                    );
                    log.info("Image inserted for product_id={}", id);
                    imagesChanged = true;
                }
            }
        }

        productRepository.save(product);
        if (alertChanged) {
            inventoryService.setReorderLevelForProduct(id, product.getAlertQuantity());
        }
        if (imagesChanged) {
            entityManager.refresh(product);
        }
        return toResponseWithRelations(product);
    }

    @Transactional
    @Override
    public ProductResponse addImagesToProduct(UUID id, List<MultipartFile> images) {
        Product owner = productRepository.findByIdWithRelations(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));

        int sortOrder = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(sort_order), -1) + 1 FROM product_images WHERE product_id = ?",
                Integer.class, id);

        if (sortOrder >= 10) {
            throw new IllegalStateException("Product already has maximum of 10 images");
        }

        List<MultipartFile> imageList = images.stream()
                .filter(img -> img != null && !img.isEmpty())
                .toList();
        requireRoomForImages(sortOrder, imageList.size());

        int currentSortOrder = sortOrder;
        for (MultipartFile image : imageList) {
            String imageUrl = uploadKeepingOnCommit(image, "products/" + id, imageObjectName(owner.getName(), currentSortOrder));
            if (imageUrl != null) {
                jdbcTemplate.update(
                        "INSERT INTO product_images (id, product_id, image_url, image_name, image_type, sort_order, created_at) VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)",
                        UUID.randomUUID(), id, imageUrl, image.getOriginalFilename(), image.getContentType(), currentSortOrder++
                );
            }
        }

        Product refreshed = productRepository.findByIdWithRelations(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));
        return toResponseWithRelations(refreshed);
    }

    @Transactional
    @Override
    public ProductResponse activateProduct(UUID id) {
        Product product = productRepository.findByIdWithRelations(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));

        if (Boolean.TRUE.equals(product.getIsActive())) {
            throw new IllegalArgumentException("Product is already active");
        }

        product.setIsActive(true);
        Product savedProduct = productRepository.save(product);
        return toResponseWithRelations(savedProduct);
    }

    @Transactional
    @Override
    public void deleteProduct(UUID id) {
        Product product = productRepository.findByIdWithRelations(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));

        product.setIsActive(false);
        productRepository.save(product);
    }

    @Transactional
    @Override
    public void deleteProductImage(UUID productId, UUID imageId) {
        ProductImage productImage = productImageRepository.findByIdAndProductId(imageId, productId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductImage", "id", imageId));
        String imageUrl = productImage.getImageUrl();
        int deletedSortOrder = productImage.getSortOrder();
        productImageRepository.delete(productImage);
        productImageRepository.decrementSortOrderAfter(productId, deletedSortOrder);
        deleteFilesAfterCommit(List.of(imageUrl));
    }

    /** A readable name for a stored photo: the product's slug and its position, such as "steel-kettle-1". */
    private String imageObjectName(String productName, int position) {
        String slug = "product";
        try {
            if (productName != null && !productName.isBlank()) {
                String generated = slugService.generate(productName);
                if (!generated.isBlank()) slug = generated;
            }
        } catch (IllegalArgumentException ignored) {
            // nothing usable in the name: keep the fallback
        }
        return slug + "-" + (position + 1);
    }

    /** Uploads a file; if the surrounding transaction rolls back, the uploaded file is removed again. */
    private String uploadKeepingOnCommit(MultipartFile file, String folder, String objectName) {
        String url = storagePort.uploadFile(file, folder, objectName);
        if (url != null && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) storagePort.deleteFile(url);
                }
            });
        }
        return url;
    }

    /** Deletes stored files only once the change that dropped them has been committed. */
    private void deleteFilesAfterCommit(List<String> urls) {
        if (urls.isEmpty()) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    urls.forEach(storagePort::deleteFile);
                }
            });
        } else {
            urls.forEach(storagePort::deleteFile);
        }
    }

    private void requireRoomForImages(int existing, int adding) {
        if (existing + adding > MAX_IMAGES) {
            throw new IllegalArgumentException("A product can have up to " + MAX_IMAGES + " images. It has " + existing + " and " + adding + " more were sent.");
        }
    }

    @Transactional
    @Override
    public ProductResponse replaceProductImage(UUID productId, UUID imageId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Choose an image to replace it with");
        }
        ProductImage existing = productImageRepository.findByIdAndProductId(imageId, productId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductImage", "id", imageId));
        Product product = productRepository.findByIdWithRelations(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", productId));
        String oldUrl = existing.getImageUrl();
        String newUrl = uploadKeepingOnCommit(file, "products/" + productId, imageObjectName(product.getName(), existing.getSortOrder()));
        jdbcTemplate.update("UPDATE product_images SET image_url = ?, image_name = ?, image_type = ? WHERE id = ?",
                newUrl, file.getOriginalFilename(), file.getContentType(), imageId);
        deleteFilesAfterCommit(List.of(oldUrl));
        entityManager.flush();
        entityManager.clear();
        return toResponseWithRelations(productRepository.findByIdWithRelations(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", productId)));
    }

    @Transactional
    @Override
    public ProductResponse setMainProductImage(UUID productId, UUID imageId) {
        productImageRepository.findByIdAndProductId(imageId, productId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductImage", "id", imageId));
        // The chosen photo goes first; the others keep their order behind it.
        jdbcTemplate.update("UPDATE product_images SET sort_order = s.new_order FROM (SELECT id, ROW_NUMBER() OVER (ORDER BY CASE WHEN id = ? THEN 0 ELSE 1 END, sort_order) - 1 AS new_order FROM product_images WHERE product_id = ?) s WHERE product_images.id = s.id", imageId, productId);
        entityManager.flush();
        entityManager.clear();
        return toResponseWithRelations(productRepository.findByIdWithRelations(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", productId)));
    }

    private ProductResponse toResponseWithRelations(Product product) {
        ProductResponse response = productMapper.toResponse(product);
        List<String> imageUrls = product.getImages() != null
                ? product.getImages().stream().map(ProductImage::getImageUrl).toList()
                : List.of();
        response.setImageUrls(imageUrls);
        List<ProductImageResponse> images = product.getImages() != null
                ? product.getImages().stream()
                        .map(this::toProductImageResponse)
                        .toList()
                : List.of();
        response.setImages(images);
        response.setInventory(inventoryMapper.toProductSummary(product.getInventories()));
        return response;
    }

    private ProductImageResponse toProductImageResponse(ProductImage productImage) {
        ProductImageResponse response = new ProductImageResponse();
        response.setId(productImage.getId());
        response.setImageUrl(productImage.getImageUrl());
        response.setImageName(productImage.getImageName());
        response.setImageType(productImage.getImageType());
        response.setSortOrder(productImage.getSortOrder());
        return response;
    }

    @Transactional(readOnly = true)
    @Override
    public byte[] generateProductLabelPdf(UUID id) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));
        requireVisible(product);

        var data = new LabelData(
                product.getName(),
                product.getItemCode(),
                product.getPrice(),
                product.getCategory(),
                product.getBrand()
        );

        return printTemplateService.renderToPdf("product-label", toMap(data));
    }

    private java.util.Map<String, Object> toMap(Object record) {
        java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
        try {
            for (var method : record.getClass().getRecordComponents()) {
                map.put(method.getName(), method.getAccessor().invoke(record));
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to convert record to map", e);
        }
        return map;
    }

    private boolean subCategoryFits(String category, String subCategory) {
        try {
            categoryService.requireSubCategory(category, subCategory);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static void requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Name is required");
        }
    }

    private static void requireDiscountWithinPrice(com.ebee.common.enums.DiscountType type, BigDecimal discount, BigDecimal price) {
        if (type == com.ebee.common.enums.DiscountType.FIXED && discount != null && price != null && discount.compareTo(price) > 0) {
            throw new IllegalArgumentException("The discount is more than the price");
        }
    }

    private void validateDiscount(ProductRequest request) {
        if (request.getDiscountStartsAt() != null && request.getDiscountEndsAt() != null
                && !request.getDiscountEndsAt().isAfter(request.getDiscountStartsAt())) {
            throw new IllegalArgumentException("The discount must end after it starts");
        }
        if (request.getDiscountType() != null || request.getDiscountValue() != null) {
            if (request.getDiscountType() == null) {
                throw new IllegalArgumentException("discountType is required when discountValue is set");
            }
            if (request.getDiscountValue() == null) {
                throw new IllegalArgumentException("discountValue is required when discountType is set");
            }
            if (request.getDiscountValue().compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("discountValue must not be negative");
            }
            if (request.getDiscountType() == com.ebee.common.enums.DiscountType.PERCENTAGE
                    && request.getDiscountValue().compareTo(BigDecimal.valueOf(100)) > 0) {
                throw new IllegalArgumentException("PERCENTAGE discountValue must not exceed 100");
            }
        }
        if (request.getMaxDiscountType() != null || request.getMaxDiscountValue() != null) {
            if (request.getMaxDiscountType() == null) {
                throw new IllegalArgumentException("maxDiscountType is required when maxDiscountValue is set");
            }
            if (request.getMaxDiscountValue() == null) {
                throw new IllegalArgumentException("maxDiscountValue is required when maxDiscountType is set");
            }
            if (request.getMaxDiscountValue().compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("maxDiscountValue must not be negative");
            }
            if (request.getMaxDiscountType() == com.ebee.common.enums.DiscountType.PERCENTAGE
                    && request.getMaxDiscountValue().compareTo(BigDecimal.valueOf(100)) > 0) {
                throw new IllegalArgumentException("PERCENTAGE maxDiscountValue must not exceed 100");
            }
            if (request.getPrice() != null
                    && request.getMaxDiscountType() == com.ebee.common.enums.DiscountType.FIXED
                    && request.getMaxDiscountValue().compareTo(request.getPrice()) > 0) {
                throw new IllegalArgumentException("FIXED maxDiscountValue must not exceed the product price");
            }
        }
    }
}
