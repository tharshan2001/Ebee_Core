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

    @Query("SELECT p.id FROM Product p ORDER BY p.createdAt DESC")
    Page<UUID> findProductIds(Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.category = :category ORDER BY p.createdAt DESC")
    Page<UUID> findProductIdsByCategory(@Param("category") String category, Pageable pageable);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE p.id IN :ids")
    List<Product> findProductsWithRelationsByIds(@Param("ids") Set<UUID> ids);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE p.itemCode = :itemCode")
    Optional<Product> findByItemCodeWithRelations(@Param("itemCode") String itemCode);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE LOWER(p.category) = LOWER(:category)")
    List<Product> findByCategoryIgnoreCase(@Param("category") String category);

    @Query("SELECT COUNT(DISTINCT p.category) FROM Product p WHERE p.category IS NOT NULL")
    Long countDistinctCategories();

    @Query(value = "SELECT p.category, COUNT(DISTINCT p.id), COALESCE(SUM(oi.quantity * oi.units_per_sales_unit), 0), COALESCE(SUM(oi.subtotal), 0) FROM products p LEFT JOIN order_items oi ON oi.product_id = p.id LEFT JOIN orders o ON o.id = oi.order_id AND o.status NOT IN ('CANCELLED', 'RETURNED') AND o.created_at >= :start AND o.created_at < :end GROUP BY p.category ORDER BY COALESCE(SUM(oi.subtotal), 0) DESC", nativeQuery = true)
    List<Object[]> findProductCategorySummary(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    @Query("SELECT p.id FROM Product p WHERE (LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.isActive = true ORDER BY p.createdAt DESC")
    Page<UUID> findProductIdsBySearchTerm(@Param("search") String search, Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE (LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.category = :category AND p.isActive = true ORDER BY p.createdAt DESC")
    Page<UUID> findProductIdsBySearchTermAndCategory(@Param("search") String search, @Param("category") String category, Pageable pageable);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.inventories LEFT JOIN FETCH p.images WHERE (LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.category) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.isActive = true")
    List<Product> findBySearchTerm(@Param("search") String search);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true ORDER BY p.createdAt DESC")
    Page<UUID> findActiveProductIds(Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.category = :category ORDER BY p.createdAt DESC")
    Page<UUID> findActiveProductIdsByCategory(@Param("category") String category, Pageable pageable);

    long countByIsActiveTrue();

    @Query("SELECT COUNT(DISTINCT i.product.id) FROM Inventory i WHERE i.quantity <= COALESCE(i.reorderLevel, 0)")
    long countLowStockProducts();

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.featured = true ORDER BY p.createdAt DESC")
    Page<UUID> findFeaturedProductIds(Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.discountType IS NOT NULL AND p.discountValue > 0 ORDER BY p.createdAt DESC")
    Page<UUID> findDealProductIds(Pageable pageable);

    /**
     * The order-taking catalogue: what can be sold first, then sold out, newest first within each.
     * An empty search or category means any; a null one would leave Postgres unable to type it.
     */
    @Query(value = "SELECT p.id FROM Product p WHERE p.isActive = true "
            + "AND (:search = '' OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%'))) "
            + "AND (:category = '' OR p.category = :category) "
            + "AND (:offers = false OR (p.discountType IS NOT NULL AND p.discountValue > 0)) "
            + "ORDER BY CASE WHEN EXISTS (SELECT 1 FROM Inventory i WHERE i.product = p AND i.quantity - i.reservedQuantity > 0) THEN 0 ELSE 1 END, "
            + "p.createdAt DESC, p.id",
           countQuery = "SELECT COUNT(p) FROM Product p WHERE p.isActive = true "
            + "AND (:search = '' OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%'))) "
            + "AND (:category = '' OR p.category = :category) "
            + "AND (:offers = false OR (p.discountType IS NOT NULL AND p.discountValue > 0))")
    Page<UUID> findShopProductIds(@Param("search") String search, @Param("category") String category,
                                  @Param("offers") boolean offers, Pageable pageable);

    @Query("SELECT oi.product.id FROM OrderItem oi WHERE oi.order.status NOT IN ('CANCELLED', 'RETURNED') AND oi.product.isActive = true GROUP BY oi.product.id ORDER BY SUM(oi.quantity * oi.unitsPerSalesUnit) DESC")
    Page<UUID> findBestSellerProductIds(Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true ORDER BY p.createdAt DESC")
    Page<UUID> findNewArrivalProductIds(Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.price >= :minPrice AND p.price <= :maxPrice ORDER BY p.createdAt DESC")
    Page<UUID> findActiveProductIdsByPriceRange(@Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice, Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE p.isActive = true AND p.category = :category AND p.price >= :minPrice AND p.price <= :maxPrice ORDER BY p.createdAt DESC")
    Page<UUID> findActiveProductIdsByCategoryAndPriceRange(@Param("category") String category, @Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice, Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE (LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.isActive = true AND p.price >= :minPrice AND p.price <= :maxPrice ORDER BY p.createdAt DESC")
    Page<UUID> findProductIdsBySearchTermAndPriceRange(@Param("search") String search, @Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice, Pageable pageable);

    @Query("SELECT p.id FROM Product p WHERE (LOWER(p.itemCode) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))) AND p.category = :category AND p.isActive = true AND p.price >= :minPrice AND p.price <= :maxPrice ORDER BY p.createdAt DESC")
    Page<UUID> findProductIdsBySearchTermAndCategoryAndPriceRange(@Param("search") String search, @Param("category") String category, @Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice, Pageable pageable);

    @Query("SELECT MIN(p.price) FROM Product p WHERE p.isActive = true")
    BigDecimal findMinActivePrice();

    @Query("SELECT MAX(p.price) FROM Product p WHERE p.isActive = true")
    BigDecimal findMaxActivePrice();
}
