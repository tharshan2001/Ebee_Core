package com.ebee.product.repository;

import com.ebee.product.entity.ProductImage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ProductImageRepository extends JpaRepository<ProductImage, UUID> {

    /** PNG and JPEG images in id order, for converting them a batch at a time. */
    @Query("SELECT pi FROM ProductImage pi WHERE pi.id > :after AND (LOWER(pi.imageUrl) LIKE '%.png' "
            + "OR LOWER(pi.imageUrl) LIKE '%.jpg' OR LOWER(pi.imageUrl) LIKE '%.jpeg') ORDER BY pi.id")
    List<ProductImage> findUnoptimized(@Param("after") UUID after, org.springframework.data.domain.Limit limit);

    List<ProductImage> findByProductIdOrderBySortOrder(UUID productId);

    List<ProductImage> findByProductIdInOrderBySortOrder(List<UUID> productIds);

    @Query("SELECT pi FROM ProductImage pi WHERE pi.product.id IN :productIds ORDER BY pi.product.id, pi.sortOrder")
    List<ProductImage> findByProductIdsWithProductOrderBySortOrder(List<UUID> productIds);

    Optional<ProductImage> findByIdAndProductId(UUID id, UUID productId);

    void deleteByProductId(UUID productId);

    void deleteByProductIdAndImageUrl(UUID productId, String imageUrl);

    @Modifying(clearAutomatically = true)
    @Query(value = "INSERT INTO product_images (id, product_id, image_url, image_name, image_type, sort_order, created_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, CURRENT_TIMESTAMP)", nativeQuery = true)
    void insertImage(UUID id, UUID productId, String imageUrl, String imageName, String imageType, Integer sortOrder);

    @Modifying
    @Query("UPDATE ProductImage pi SET pi.sortOrder = pi.sortOrder - 1 WHERE pi.product.id = :productId AND pi.sortOrder > :deletedSortOrder")
    void decrementSortOrderAfter(@Param("productId") UUID productId, @Param("deletedSortOrder") Integer deletedSortOrder);
}
