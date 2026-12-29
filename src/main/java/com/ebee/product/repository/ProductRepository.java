package com.ebee.product.repository;

import com.ebee.product.entity.Product;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public interface ProductRepository extends JpaRepository<Product, UUID> {
    List<Product> findByParentProductIdOrderByCreatedAtAscVariationNameAsc(UUID parentProductId);

    long countByUnitId(UUID unitId);


    Optional<Product> findByItemCode(String itemCode);

    List<Product> findByItemCodeIn(Collection<String> itemCodes);

    @Query(value = "SELECT nextval('item_code_seq')", nativeQuery = true)
    long nextItemCodeNumber();

    List<Product> findByNameIgnoreCase(String name);

    /** Item codes are unique ignoring case; older data may still hold variants, hence a list. */
    List<Product> findByItemCodeIgnoreCase(String itemCode);

    boolean existsByItemCodeIgnoreCase(String itemCode);

    boolean existsByItemCodeIgnoreCaseAndIdNot(String itemCode, UUID id);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE p.id = :id")
    Optional<Product> findByIdWithRelations(@Param("id") UUID id);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories")
    List<Product> findAllWithInventory();

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images")
    List<Product> findAllWithInventoryAndImages();

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE p.id IN :ids")
    List<Product> findProductsWithRelationsByIds(@Param("ids") Set<UUID> ids);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE p.itemCode = :itemCode")
    Optional<Product> findByItemCodeWithRelations(@Param("itemCode") String itemCode);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE LOWER(p.category) = LOWER(:category)")
    List<Product> findByCategoryIgnoreCase(@Param("category") String category);

    @Query("SELECT COUNT(DISTINCT p.category) FROM Product p WHERE p.category IS NOT NULL")
    Long countDistinctCategories();

    /** Every category, with what it sold in the period. A line counts only when its order is a sale of that period. */
    @Query(value = "SELECT p.category, COUNT(DISTINCT p.id), COALESCE(SUM(oi.quantity * oi.units_per_sales_unit) FILTER (WHERE o.id IS NOT NULL), 0), COALESCE(SUM(oi.subtotal) FILTER (WHERE o.id IS NOT NULL), 0) FROM products p LEFT JOIN order_items oi ON oi.product_id = p.id LEFT JOIN orders o ON o.id = oi.order_id AND o.status NOT IN ('CANCELLED', 'RETURNED') AND o.created_at >= :start AND o.created_at < :end GROUP BY p.category ORDER BY 4 DESC, 1", nativeQuery = true)
    List<Object[]> findProductCategorySummary(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    @Query("SELECT p.id FROM Product p WHERE (LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.isActive = true")
    Page<UUID> findProductIdsBySearchTerm(@Param("search") String search, Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE (LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.category = :category AND p.isActive = true")
    Page<UUID> findProductIdsBySearchTermAndCategory(@Param("search") String search, @Param("category") String category, Pageable pageable);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE (LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.category) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.isActive = true")
    List<Product> findBySearchTerm(@Param("search") String search);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true")
    Page<UUID> findActiveProductIds(Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.category = :category")
    Page<UUID> findActiveProductIdsByCategory(@Param("category") String category, Pageable pageable);

    long countByIsActiveTrue();

    @Query("SELECT COUNT(DISTINCT i.product.id) FROM Inventory i WHERE i.reorderLevel IS NOT NULL AND i.quantity - i.reservedQuantity <= i.reorderLevel")
    long countLowStockProducts();

    /** What is free to sell across every location; null for a product with no stock record. */
    String AVAILABLE = "(SELECT SUM(i.quantity - i.reservedQuantity) FROM Inventory i WHERE i.product = p)";

    /** Some location is at or below its reorder level. */
    String REORDER_REACHED = "EXISTS (SELECT 1 FROM Inventory r WHERE r.product = p AND r.reorderLevel IS NOT NULL "
            + "AND r.quantity - r.reservedQuantity <= r.reorderLevel)";

    /** "in", "low" and "out" never overlap: a product with nothing left is out, not low. */
    String LIST_FILTER = "FROM Product p WHERE "
            + "(:search = '' OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%'))) "
            + "AND (:category = '' OR p.category = :category) "
            + "AND (:active = '' OR (:active = 'true' AND p.isActive = true) OR (:active = 'false' AND p.isActive = false)) "
            + "AND (:stock = '' OR (:stock = 'out' AND " + AVAILABLE + " <= 0) "
            + "OR (:stock = 'low' AND " + AVAILABLE + " > 0 AND " + REORDER_REACHED + ") "
            + "OR (:stock = 'in' AND " + AVAILABLE + " > 0 AND NOT " + REORDER_REACHED + "))";

    /**
     * The product list. An empty filter means any. {@code stockSort} is "asc", "desc" or empty; the
     * pageable's own sort follows it.
     */
    @Query(value = "SELECT p.id " + LIST_FILTER
            + " ORDER BY CASE WHEN :stockSort = 'asc' THEN COALESCE(" + AVAILABLE + ", 0) ELSE 0 END ASC, "
            + "CASE WHEN :stockSort = 'desc' THEN COALESCE(" + AVAILABLE + ", 0) ELSE 0 END DESC",
           countQuery = "SELECT COUNT(p) " + LIST_FILTER)
    Page<UUID> findListedProductIds(@Param("search") String search, @Param("category") String category,
                                    @Param("active") String active, @Param("stock") String stock,
                                    @Param("stockSort") String stockSort, Pageable pageable);

    @Query("SELECT COUNT(p) " + LIST_FILTER)
    long countListedProducts(@Param("search") String search, @Param("category") String category,
                             @Param("active") String active, @Param("stock") String stock);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.featured = true ORDER BY p.createdAt DESC")
    Page<UUID> findFeaturedProductIds(Pageable pageable);

    /** A catalog discount that is running at :now. */
    String ON_OFFER = "(p.discountType IS NOT NULL AND p.discountValue > 0 "
            + "AND (p.discountStartsAt IS NULL OR p.discountStartsAt <= :now) "
            + "AND (p.discountEndsAt IS NULL OR p.discountEndsAt > :now))";

    /** What the customer pays: the list price, less a running discount. */
    String SELLING_PRICE = "(CASE WHEN " + ON_OFFER + " AND p.discountType = 'PERCENTAGE' "
            + "THEN p.price * (100 - p.discountValue) / 100 "
            + "WHEN " + ON_OFFER + " AND p.discountType = 'FIXED' THEN p.price - p.discountValue ELSE p.price END)";

    String SHOP_FILTER = "FROM Product p WHERE p.isActive = true "
            + "AND (:search = '' OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%'))) "
            + "AND (:category = '' OR p.category = :category) "
            + "AND (:brand = '' OR p.brand = :brand) "
            + "AND " + SELLING_PRICE + " BETWEEN :minPrice AND :maxPrice "
            + "AND (:offers = false OR " + ON_OFFER + ") "
            // A banner's hand-picked products, only for as long as that banner is showing.
            + "AND (:banner = :anyBanner OR p.id IN (SELECT picked FROM Banner b JOIN b.productIds picked "
            + "WHERE b.id = :banner AND b.active = true AND (b.startsAt IS NULL OR b.startsAt <= :now) "
            + "AND (b.endsAt IS NULL OR b.endsAt > :now)))";

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND " + ON_OFFER + " ORDER BY p.createdAt DESC")
    Page<UUID> findDealProductIds(@Param("now") java.time.LocalDateTime now, Pageable pageable);

    /**
     * The order-taking catalogue: what can be sold first, then sold out; within each by price when
     * asked ("price_asc" or "price_desc"), else newest first.
     * An empty search, category or brand means any; a null one would leave Postgres unable to type it.
     */
    @Query(value = "SELECT p.id " + SHOP_FILTER
            + " ORDER BY CASE WHEN EXISTS (SELECT 1 FROM Inventory i WHERE i.product = p AND i.quantity - i.reservedQuantity > 0) THEN 0 ELSE 1 END, "
            + "CASE WHEN :sort = 'price_asc' THEN " + SELLING_PRICE + " ELSE 0 END ASC, "
            + "CASE WHEN :sort = 'price_desc' THEN " + SELLING_PRICE + " ELSE 0 END DESC, "
            + "p.createdAt DESC, p.id",
           countQuery = "SELECT COUNT(p) " + SHOP_FILTER)
    Page<UUID> findShopProductIds(@Param("search") String search, @Param("category") String category,
                                  @Param("offers") boolean offers, @Param("brand") String brand,
                                  @Param("minPrice") java.math.BigDecimal minPrice,
                                  @Param("maxPrice") java.math.BigDecimal maxPrice,
                                  @Param("sort") String sort, @Param("now") java.time.LocalDateTime now,
                                  @Param("banner") UUID banner, @Param("anyBanner") UUID anyBanner,
                                  Pageable pageable);

    @Query("SELECT oi.product.id FROM OrderItem oi WHERE oi.order.status NOT IN ('CANCELLED', 'RETURNED') AND oi.product.isActive = true GROUP BY oi.product.id ORDER BY SUM(oi.quantity * oi.unitsPerSalesUnit) DESC")
    Page<UUID> findBestSellerProductIds(Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true ORDER BY p.createdAt DESC")
    Page<UUID> findNewArrivalProductIds(Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.price >= :minPrice AND p.price <= :maxPrice")
    Page<UUID> findActiveProductIdsByPriceRange(@Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice, Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.category = :category AND p.price >= :minPrice AND p.price <= :maxPrice")
    Page<UUID> findActiveProductIdsByCategoryAndPriceRange(@Param("category") String category, @Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice, Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE (LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.isActive = true AND p.price >= :minPrice AND p.price <= :maxPrice")
    Page<UUID> findProductIdsBySearchTermAndPriceRange(@Param("search") String search, @Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice, Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE (LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.category = :category AND p.isActive = true AND p.price >= :minPrice AND p.price <= :maxPrice")
    Page<UUID> findProductIdsBySearchTermAndCategoryAndPriceRange(@Param("search") String search, @Param("category") String category, @Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice, Pageable pageable);

    @Query("SELECT MIN(p.price) FROM Product p WHERE p.isActive = true")
    BigDecimal findMinActivePrice();

    @Query("SELECT MAX(p.price) FROM Product p WHERE p.isActive = true")
    BigDecimal findMaxActivePrice();
}
