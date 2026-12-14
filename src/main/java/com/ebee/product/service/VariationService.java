package com.ebee.product.service;

import com.ebee.common.security.SecurityService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.product.dto.VariationDtos.VariationInput;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Variations of a VARIABLE product. A variation is an ordinary product row (own item code, price,
 * cost, stock) that points at the header, named "Header - Variation" so every existing screen
 * shows it readably.
 */
@Service
public class VariationService {

    private final ProductRepository productRepository;
    private final InventoryService inventoryService;

    private final SecurityService securityService;

    public VariationService(ProductRepository productRepository, InventoryService inventoryService,
                            SecurityService securityService) {
        this.securityService = securityService;
        this.productRepository = productRepository;
        this.inventoryService = inventoryService;
    }

    @Transactional(readOnly = true)
    public List<Product> variationsOf(UUID headerId) {
        requireHeader(headerId);
        boolean admin = securityService.isAdmin();
        return productRepository.findByParentProductIdOrderByCreatedAtAscVariationNameAsc(headerId).stream()
                .filter(v -> admin || Boolean.TRUE.equals(v.getIsActive()))
                .toList();
    }

    @Transactional
    public List<Product> addVariations(UUID headerId, List<VariationInput> inputs) {
        Product header = requireHeader(headerId);
        Set<String> taken = new HashSet<>();
        for (Product existing : productRepository.findByParentProductIdOrderByCreatedAtAscVariationNameAsc(headerId)) {
            taken.add(existing.getVariationName().toLowerCase(Locale.ROOT));
        }

        List<Product> created = new ArrayList<>();
        for (VariationInput in : inputs) {
            String name = in.variationName().trim();
            if (!taken.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("'" + name + "' is already a variation of " + header.getName());
            }
            String code = in.itemCode() == null || in.itemCode().isBlank() ? nextItemCode() : in.itemCode().trim();
            if (productRepository.existsByItemCodeIgnoreCase(code)) {
                throw new IllegalArgumentException("Item code already exists: " + code);
            }
            Product v = new Product();
            v.setName(header.getName() + " - " + name);
            v.setItemCode(code);
            v.setDescription(header.getDescription());
            v.setCategory(header.getCategory());
            v.setBrand(header.getBrand());
            v.setPrice(in.price() != null ? in.price() : header.getPrice());
            v.setCostPrice(in.costPrice() != null ? in.costPrice() : header.getCostPrice());
            v.setTaxRateId(header.getTaxRateId());
            v.setUnitId(header.getUnitId());
            v.setTracksExpiry(header.getTracksExpiry());
            v.setSubCategory(header.getSubCategory());
            v.setAlertQuantity(header.getAlertQuantity());
            v.setShelfLifeDays(header.getShelfLifeDays());
            v.setWeight(header.getWeight());
            v.setNotForSelling(header.getNotForSelling());
            v.setTags(header.getTags());
            v.setSpecifications(header.getSpecifications());
            v.setIsActive(true);
            v.setParentProductId(headerId);
            v.setVariationName(name);
            created.add(productRepository.save(v));
        }
        productRepository.flush();
        for (Product v : created) {
            inventoryService.createInventory(v.getId(), BigDecimal.ZERO, v.getAlertQuantity());
        }
        return created;
    }

    private Product requireHeader(UUID id) {
        Product p = productRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));
        if (!p.isVariableHeader()) {
            throw new IllegalArgumentException("'" + p.getName() + "' is not a variable product");
        }
        return p;
    }

    private String nextItemCode() {
        String code;
        do {
            code = String.format("ITM-%05d", productRepository.nextItemCodeNumber());
        } while (productRepository.existsByItemCodeIgnoreCase(code));
        return code;
    }
}
