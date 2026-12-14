package com.ebee.shop.repository;

import com.ebee.shop.entity.ProductReview;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductReviewRepository extends JpaRepository<ProductReview, UUID> {

    @EntityGraph(attributePaths = "customer")
    List<ProductReview> findTop50ByProductIdAndHiddenFalseOrderByCreatedAtDesc(UUID productId);

    /** [average rating or null, number of ratings] */
    @Query("SELECT AVG(r.rating), COUNT(r) FROM ProductReview r WHERE r.product.id = :productId AND r.hidden = false")
    List<Object[]> summary(@Param("productId") UUID productId);

    Optional<ProductReview> findByProductIdAndCustomerId(UUID productId, UUID customerId);

    @EntityGraph(attributePaths = {"customer", "product"})
    Page<ProductReview> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
