package com.ebee.combo.service;

import com.ebee.combo.dto.ComboItemRequest;
import com.ebee.combo.dto.ComboRequest;
import com.ebee.combo.dto.ComboResponse;
import com.ebee.combo.dto.ComboRuleRequest;
import com.ebee.combo.entity.Combo;
import com.ebee.combo.entity.ComboItem;
import com.ebee.combo.entity.ComboRule;
import com.ebee.combo.enums.ComboRuleType;
import com.ebee.combo.mapper.ComboMapper;
import com.ebee.combo.repository.ComboRepository;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.enums.DiscountType;
import com.ebee.common.result.Result;
import com.ebee.order.repository.OrderItemRepository;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ComboServiceImpl implements ComboService {

    private final ComboRepository comboRepository;
    private final ProductRepository productRepository;
    private final OrderItemRepository orderItemRepository;
    private final com.ebee.inventory.service.InventoryService inventoryService;
    private final ComboMapper comboMapper;
    private final com.ebee.common.security.SecurityService securityService;

    @Transactional
    @Override
    public ComboResponse createCombo(ComboRequest request) {
        requireDistinctItems(request);
        Set<UUID> productIds = request.getItems().stream()
                .map(ComboItemRequest::getProductId)
                .collect(Collectors.toSet());

        if (request.getRule() != null && request.getRule().getFreeProductId() != null) {
            productIds.add(request.getRule().getFreeProductId());
        }

        Map<UUID, Product> productMap = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, p -> p));

        for (ComboItemRequest item : request.getItems()) {
            Product product = productMap.get(item.getProductId());
            if (product == null) {
                throw new ResourceNotFoundException("Product", "id", item.getProductId());
            }
            if (!Boolean.TRUE.equals(product.getIsActive())) {
                throw new IllegalArgumentException(
                        "Product '" + product.getName() + "' is not active and cannot be added to a combo");
            }
            if (product.isVariableHeader()) {
                throw new IllegalArgumentException(
                        "'" + product.getName() + "' has variations. Add one of its variations to the combo.");
            }
        }

        Combo combo = Combo.builder()
                .name(request.getName())
                .description(request.getDescription())
                .isActive(true)
                .items(new ArrayList<>())
                .build();
        applyPricing(combo, request, null, null);

        for (ComboItemRequest itemReq : request.getItems()) {
            Product product = productMap.get(itemReq.getProductId());
            ComboItem item = ComboItem.builder()
                    .combo(combo)
                    .product(product)
                    .quantity(itemReq.getQuantity())
                    .build();
            combo.getItems().add(item);
        }

        if (request.getRule() != null) {
            ComboRuleRequest ruleReq = request.getRule();
            validateRuleRequest(ruleReq, productMap);

            ComboRule rule = ComboRule.builder()
                    .combo(combo)
                    .ruleType(ruleReq.getRuleType())
                    .discountType(ruleReq.getDiscountType() != null ? ruleReq.getDiscountType().name() : null)
                    .discountValue(ruleReq.getDiscountValue())
                    .build();

            if (ruleReq.getRuleType() == ComboRuleType.FREE_PRODUCT) {
                Product freeProduct = productMap.get(ruleReq.getFreeProductId());
                rule.setFreeProduct(freeProduct);
            }

            combo.setRule(rule);
        }

        Combo saved = comboRepository.save(combo);
        log.info("Created combo '{}' with {} items", saved.getName(), saved.getItems().size());
        return toResponse(saved);
    }

    @Transactional
    @Override
    public ComboResponse updateCombo(UUID id, ComboRequest request) {
        Combo existing = comboRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Combo", "id", id));

        if (orderItemRepository.existsByComboId(id)) {
            return cloneCombo(existing, request);
        }

        requireDistinctItems(request);
        Set<UUID> productIds = request.getItems().stream()
                .map(ComboItemRequest::getProductId)
                .collect(Collectors.toSet());

        if (request.getRule() != null && request.getRule().getFreeProductId() != null) {
            productIds.add(request.getRule().getFreeProductId());
        }

        Map<UUID, Product> productMap = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, p -> p));

        for (ComboItemRequest item : request.getItems()) {
            Product product = productMap.get(item.getProductId());
            if (product == null) {
                throw new ResourceNotFoundException("Product", "id", item.getProductId());
            }
            if (!Boolean.TRUE.equals(product.getIsActive())) {
                throw new IllegalArgumentException(
                        "Product '" + product.getName() + "' is not active and cannot be added to a combo");
            }
            if (product.isVariableHeader()) {
                throw new IllegalArgumentException(
                        "'" + product.getName() + "' has variations. Add one of its variations to the combo.");
            }
        }

        existing.setName(request.getName());
        existing.setDescription(request.getDescription());
        applyPricing(existing, request, existing.getId(), existing.getItemCode());
        existing.getItems().clear();
        comboRepository.flush();

        for (ComboItemRequest itemReq : request.getItems()) {
            Product product = productMap.get(itemReq.getProductId());
            ComboItem item = ComboItem.builder()
                    .combo(existing)
                    .product(product)
                    .quantity(itemReq.getQuantity())
                    .build();
            existing.getItems().add(item);
        }

        if (existing.getRule() != null) {
            existing.setRule(null);
        }

        if (request.getRule() != null) {
            ComboRuleRequest ruleReq = request.getRule();
            validateRuleRequest(ruleReq, productMap);

            ComboRule rule = ComboRule.builder()
                    .combo(existing)
                    .ruleType(ruleReq.getRuleType())
                    .discountType(ruleReq.getDiscountType() != null ? ruleReq.getDiscountType().name() : null)
                    .discountValue(ruleReq.getDiscountValue())
                    .build();

            if (ruleReq.getRuleType() == ComboRuleType.FREE_PRODUCT) {
                Product freeProduct = productMap.get(ruleReq.getFreeProductId());
                rule.setFreeProduct(freeProduct);
            }

            existing.setRule(rule);
        }

        Combo saved = comboRepository.save(existing);
        log.info("Updated combo '{}' (id={})", saved.getName(), saved.getId());
        return toResponse(saved);
    }

    @Transactional
    @Override
    public void deleteCombo(UUID id) {
        Combo combo = comboRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Combo", "id", id));

        combo.setIsActive(false);
        comboRepository.save(combo);
        log.info("Deactivated combo '{}' (id={})", combo.getName(), id);
    }

    @Transactional
    @Override
    public void activateCombo(UUID id) {
        Combo combo = comboRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Combo", "id", id));
        // Editing a combo that has been sold retires the old version, which gives its code to the new one.
        if (combo.getItemCode() == null) {
            throw new IllegalArgumentException(
                    "This is an older version of '" + combo.getName() + "', kept for past orders. Use the newer one.");
        }
        List<Product> products = new ArrayList<>(combo.getItems().stream().map(ComboItem::getProduct).toList());
        if (combo.getRule() != null && combo.getRule().getFreeProduct() != null) {
            products.add(combo.getRule().getFreeProduct());
        }
        for (Product product : products) {
            if (!Boolean.TRUE.equals(product.getIsActive())) {
                throw new IllegalArgumentException(
                        "'" + product.getName() + "' in this combo is not active. Activate it first.");
            }
        }
        combo.setIsActive(true);
        comboRepository.save(combo);
        log.info("Activated combo '{}' (id={})", combo.getName(), id);
    }

    @Transactional(readOnly = true)
    @Override
    public Result<ComboResponse> getComboById(UUID id) {
        return comboRepository.findByIdWithDetails(id)
                .filter(combo -> Boolean.TRUE.equals(combo.getIsActive()) || securityService.isAdmin())
                .map(combo -> Result.<ComboResponse>ok(toResponse(combo)))
                .orElseGet(() -> Result.<ComboResponse>notFound("Combo", "id", id));
    }

    @Transactional(readOnly = true)
    @Override
    public Page<ComboResponse> listActiveCombos(Pageable pageable) {
        return toResponses(comboRepository.findAllByIsActiveTrue(pageable));
    }

    @Transactional(readOnly = true)
    @Override
    public Page<ComboResponse> listActiveCombos(String search, Pageable pageable) {
        if (search == null || search.isBlank()) {
            return toResponses(comboRepository.findAllByIsActiveTrue(pageable));
        }
        return toResponses(comboRepository.findAllByIsActiveTrueAndNameContainingIgnoreCase(search.trim(), pageable));
    }

    @Transactional(readOnly = true)
    @Override
    public Page<ComboResponse> listAllCombos(Pageable pageable) {
        return toResponses(comboRepository.findAll(pageable));
    }

    @Transactional(readOnly = true)
    @Override
    public Page<ComboResponse> listAllCombos(String search, Pageable pageable) {
        if (search == null || search.isBlank()) {
            return toResponses(comboRepository.findAll(pageable));
        }
        return toResponses(comboRepository.findByNameContainingIgnoreCase(search.trim(), pageable));
    }

    private ComboResponse cloneCombo(Combo existing, ComboRequest request) {
        requireDistinctItems(request);
        Set<UUID> productIds = request.getItems().stream()
                .map(ComboItemRequest::getProductId)
                .collect(Collectors.toSet());

        if (request.getRule() != null && request.getRule().getFreeProductId() != null) {
            productIds.add(request.getRule().getFreeProductId());
        }

        Map<UUID, Product> productMap = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, p -> p));

        for (ComboItemRequest item : request.getItems()) {
            Product product = productMap.get(item.getProductId());
            if (product == null) {
                throw new ResourceNotFoundException("Product", "id", item.getProductId());
            }
            if (!Boolean.TRUE.equals(product.getIsActive())) {
                throw new IllegalArgumentException(
                        "Product '" + product.getName() + "' is not active and cannot be added to a combo");
            }
            if (product.isVariableHeader()) {
                throw new IllegalArgumentException(
                        "'" + product.getName() + "' has variations. Add one of its variations to the combo.");
            }
        }

        // The edited combo keeps its code; the retired one lets go of it.
        String keptCode = request.getItemCode() == null || request.getItemCode().isBlank()
                ? existing.getItemCode() : request.getItemCode().trim();
        existing.setIsActive(false);
        if (keptCode != null && keptCode.equalsIgnoreCase(existing.getItemCode())) {
            existing.setItemCode(null);
        }
        comboRepository.save(existing);
        comboRepository.flush();

        Combo clone = Combo.builder()
                .name(request.getName())
                .description(request.getDescription())
                .isActive(true)
                .items(new ArrayList<>())
                .build();
        applyPricing(clone, request, null, keptCode);

        for (ComboItemRequest itemReq : request.getItems()) {
            Product product = productMap.get(itemReq.getProductId());
            ComboItem item = ComboItem.builder()
                    .combo(clone)
                    .product(product)
                    .quantity(itemReq.getQuantity())
                    .build();
            clone.getItems().add(item);
        }

        if (request.getRule() != null) {
            ComboRuleRequest ruleReq = request.getRule();
            validateRuleRequest(ruleReq, productMap);

            ComboRule rule = ComboRule.builder()
                    .combo(clone)
                    .ruleType(ruleReq.getRuleType())
                    .discountType(ruleReq.getDiscountType() != null ? ruleReq.getDiscountType().name() : null)
                    .discountValue(ruleReq.getDiscountValue())
                    .build();

            if (ruleReq.getRuleType() == ComboRuleType.FREE_PRODUCT) {
                Product freeProduct = productMap.get(ruleReq.getFreeProductId());
                rule.setFreeProduct(freeProduct);
            }

            clone.setRule(rule);
        }

        Combo saved = comboRepository.save(clone);
        log.info("Cloned combo '{}' (id={}) → new combo '{}' (id={})",
                existing.getName(), existing.getId(), saved.getName(), saved.getId());
        return toResponse(saved);
    }

    private static void requireDistinctItems(ComboRequest request) {
        long distinct = request.getItems().stream().map(ComboItemRequest::getProductId).distinct().count();
        if (distinct != request.getItems().size()) {
            throw new IllegalArgumentException("A product can be in a combo only once; raise its quantity instead");
        }
    }

    private void validateRuleRequest(ComboRuleRequest ruleReq, Map<UUID, Product> productMap) {
        if (ruleReq.getRuleType() == ComboRuleType.FREE_PRODUCT) {
            if (ruleReq.getFreeProductId() == null) {
                throw new IllegalArgumentException("FREE_PRODUCT rule requires a freeProductId");
            }
            Product freeProduct = productMap.get(ruleReq.getFreeProductId());
            if (freeProduct == null) {
                throw new ResourceNotFoundException("Product", "id", ruleReq.getFreeProductId());
            }
            if (!Boolean.TRUE.equals(freeProduct.getIsActive())) {
                throw new IllegalArgumentException(
                        "Free product '" + freeProduct.getName() + "' is not active");
            }
            if (freeProduct.isVariableHeader()) {
                throw new IllegalArgumentException(
                        "'" + freeProduct.getName() + "' has variations. Give one of its variations free.");
            }
        } else if (ruleReq.getRuleType() == ComboRuleType.DISCOUNT) {
            if (ruleReq.getDiscountType() == null || ruleReq.getDiscountValue() == null) {
                throw new IllegalArgumentException("DISCOUNT rule requires discountType and discountValue");
            }
            if (ruleReq.getDiscountValue().signum() < 0) {
                throw new IllegalArgumentException("discountValue must not be negative");
            }
            if (ruleReq.getDiscountType() == DiscountType.PERCENTAGE
                    && ruleReq.getDiscountValue().compareTo(java.math.BigDecimal.valueOf(100)) > 0) {
                throw new IllegalArgumentException("PERCENTAGE discount cannot exceed 100");
            }
        }
    }

    /** Item code (own or generated), fixed selling price and margin from the request. */
    private void applyPricing(Combo combo, ComboRequest request, UUID selfId, String currentCode) {
        String code = request.getItemCode() == null || request.getItemCode().isBlank() ? currentCode : request.getItemCode().trim();
        if (code == null || code.isBlank()) {
            do {
                code = String.format("ITM-%05d", productRepository.nextItemCodeNumber());
            } while (codeTaken(code, selfId));
        } else if (codeTaken(code, selfId)) {
            throw new IllegalArgumentException("Item code already exists: " + code);
        }
        combo.setItemCode(code);
        combo.setSellingPrice(request.getSellingPrice());
        combo.setProfitPercent(request.getSellingPrice() == null ? null : request.getProfitPercent());
    }

    private boolean codeTaken(String code, UUID selfId) {
        boolean combo = selfId == null
                ? comboRepository.existsByItemCodeIgnoreCase(code)
                : comboRepository.existsByItemCodeIgnoreCaseAndIdNot(code, selfId);
        return combo || productRepository.existsByItemCodeIgnoreCase(code);
    }

    private ComboResponse toResponse(Combo combo) {
        return toResponses(List.of(combo)).get(0);
    }

    private Page<ComboResponse> toResponses(Page<Combo> page) {
        List<ComboResponse> out = toResponses(page.getContent());
        return new org.springframework.data.domain.PageImpl<>(out, page.getPageable(), page.getTotalElements());
    }

    /** Responses with stock: one stock lookup for all the products involved. */
    private List<ComboResponse> toResponses(List<Combo> combos) {
        Set<UUID> ids = new java.util.HashSet<>();
        for (Combo c : combos) {
            c.getItems().forEach(i -> ids.add(i.getProduct().getId()));
            if (c.getRule() != null && c.getRule().getFreeProduct() != null) {
                ids.add(c.getRule().getFreeProduct().getId());
            }
        }
        Map<UUID, java.math.BigDecimal> stock = inventoryService.availableByProduct(ids);
        List<ComboResponse> out = new ArrayList<>();
        for (Combo c : combos) {
            ComboResponse r = comboMapper.toResponse(c);
            java.math.BigDecimal canMake = null;
            Product free = c.getRule() != null && c.getRule().getRuleType() == ComboRuleType.FREE_PRODUCT
                    ? c.getRule().getFreeProduct() : null;
            boolean freeIsAnItem = false;
            for (int i = 0; i < c.getItems().size(); i++) {
                ComboItem ci = c.getItems().get(i);
                java.math.BigDecimal have = stock.getOrDefault(ci.getProduct().getId(), java.math.BigDecimal.ZERO);
                if (r.getItems() != null && i < r.getItems().size()) {
                    r.getItems().get(i).setAvailableStock(have);
                }
                java.math.BigDecimal perSet = ci.getQuantity();
                if (free != null && free.getId().equals(ci.getProduct().getId())) {
                    // One more of the same product goes out free with each set.
                    perSet = perSet.add(java.math.BigDecimal.ONE);
                    freeIsAnItem = true;
                }
                java.math.BigDecimal sets = have.divide(perSet, 0, java.math.RoundingMode.FLOOR);
                canMake = canMake == null ? sets : canMake.min(sets);
            }
            if (free != null && !freeIsAnItem && canMake != null) {
                canMake = canMake.min(stock.getOrDefault(free.getId(), java.math.BigDecimal.ZERO)
                        .setScale(0, java.math.RoundingMode.FLOOR));
            }
            r.setAvailableQuantity(canMake == null ? java.math.BigDecimal.ZERO : canMake.max(java.math.BigDecimal.ZERO));
            out.add(r);
        }
        return out;
    }
}
