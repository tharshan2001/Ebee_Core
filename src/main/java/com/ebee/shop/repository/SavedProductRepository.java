package com.ebee.shop.repository;

import com.ebee.shop.entity.SavedProduct;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SavedProductRepository extends JpaRepository<SavedProduct, UUID> {

    @EntityGraph(attributePaths = "product")
    List<SavedProduct> findByPhoneOrderByCreatedAtDesc(String phone);

    boolean existsByPhoneAndProductId(String phone, UUID productId);

    long countByPhone(String phone);

    void deleteByPhoneAndProductId(String phone, UUID productId);
}
