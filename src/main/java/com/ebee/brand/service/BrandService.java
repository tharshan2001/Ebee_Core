package com.ebee.brand.service;

import com.ebee.brand.dto.BrandRequest;
import com.ebee.brand.dto.BrandResponse;
import com.ebee.brand.entity.Brand;
import com.ebee.brand.repository.BrandRepository;
import com.ebee.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BrandService {

    private final BrandRepository brandRepository;

    @Transactional
    public BrandResponse createBrand(BrandRequest request) {
        String name = request.getName().trim();
        return brandRepository.findByNameIgnoreCase(name)
                .map(existing -> {
                    if (Boolean.FALSE.equals(existing.getIsActive())) {
                        existing.setIsActive(true);
                        existing.setName(name);
                        return toResponse(brandRepository.saveAndFlush(existing), 0L);
                    }
                    throw new IllegalArgumentException("Brand already exists: " + name);
                })
                .orElseGet(() -> toResponse(brandRepository.saveAndFlush(Brand.builder().name(name).build()), 0L));
    }

    @Transactional(readOnly = true)
    public List<BrandResponse> getAllBrands() {
        Map<String, Long> counts = brandRepository.countActiveProductsByBrand().stream()
                .collect(Collectors.toMap(
                        row -> (String) row[0],
                        row -> ((Number) row[1]).longValue()));
        return brandRepository.findByIsActiveTrueOrderByName().stream()
                .map(b -> toResponse(b, counts.getOrDefault(b.getName().toLowerCase(Locale.ROOT), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public BrandResponse getBrandById(UUID id) {
        return toResponse(find(id), 0L);
    }

    @Transactional
    public BrandResponse updateBrand(UUID id, BrandRequest request) {
        Brand brand = find(id);
        String newName = request.getName().trim();
        if (!brand.getName().equalsIgnoreCase(newName)
                && brandRepository.existsByNameIgnoreCaseAndIdNot(newName, id)) {
            throw new IllegalArgumentException("Brand already exists: " + newName);
        }
        String oldName = brand.getName();
        brand.setName(newName);
        brand.setIsActive(true);
        brand = brandRepository.saveAndFlush(brand);
        if (!oldName.equals(newName)) {
            brandRepository.renameOnProducts(oldName, newName);
        }
        return toResponse(brand, 0L);
    }

    /** Hides the brand from product forms; products that already carry it keep working. */
    @Transactional
    public void deleteBrand(UUID id) {
        Brand brand = find(id);
        if (Boolean.FALSE.equals(brand.getIsActive())) {
            throw new IllegalArgumentException("Brand is already deleted");
        }
        brand.setIsActive(false);
        brandRepository.save(brand);
    }

    /**
     * The registered spelling of a brand named on a product, registering it (or bringing a deleted one back)
     * when it is new. Blank means no brand. Keeps imports and the API working without a separate setup step.
     */
    @Transactional
    public String resolve(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String trimmed = name.trim();
        if (trimmed.length() > 100) {
            throw new IllegalArgumentException("Brand name must not exceed 100 characters");
        }
        Brand brand = brandRepository.findByNameIgnoreCase(trimmed)
                .map(existing -> {
                    if (Boolean.FALSE.equals(existing.getIsActive())) {
                        existing.setIsActive(true);
                        return brandRepository.save(existing);
                    }
                    return existing;
                })
                .orElseGet(() -> brandRepository.save(Brand.builder().name(trimmed).build()));
        return brand.getName();
    }

    private Brand find(UUID id) {
        return brandRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Brand", "id", id));
    }

    private BrandResponse toResponse(Brand brand, long productCount) {
        BrandResponse response = new BrandResponse();
        response.setId(brand.getId());
        response.setName(brand.getName());
        response.setActive(Boolean.TRUE.equals(brand.getIsActive()));
        response.setProductCount(productCount);
        return response;
    }
}
