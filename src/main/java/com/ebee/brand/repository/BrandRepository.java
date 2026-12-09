package com.ebee.brand.repository;

import com.ebee.brand.entity.Brand;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface BrandRepository extends JpaRepository<Brand, UUID> {

    List<Brand> findByIsActiveTrueOrderByName();

    Optional<Brand> findByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);

    @Query(value = "SELECT lower(brand), COUNT(*) FROM products WHERE is_active = true AND brand IS NOT NULL GROUP BY lower(brand)", nativeQuery = true)
    List<Object[]> countActiveProductsByBrand();

    /** Products hold the brand by name, so a rename has to follow them. */
    @Modifying
    @Query(value = "UPDATE products SET brand = :newName WHERE lower(brand) = lower(:oldName)", nativeQuery = true)
    int renameOnProducts(@Param("oldName") String oldName, @Param("newName") String newName);
}
