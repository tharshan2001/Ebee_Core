package com.ebee.assistant.service.action;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.repository.SupplierRepository;
import com.ebee.tax.service.TaxCalculator;
import com.ebee.tax.service.TaxService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.UUID;

/** Checks a purchase can be ordered and works out its total the way the purchase order service does. */
@Service
public class PurchaseTerms {

    public record Terms(String supplierName, String productName, BigDecimal tax, BigDecimal total) {
    }

    private final SupplierRepository supplierRepository;
    private final ProductRepository productRepository;
    private final TaxService taxService;

    public PurchaseTerms(SupplierRepository supplierRepository, ProductRepository productRepository,
                         TaxService taxService) {
        this.supplierRepository = supplierRepository;
        this.productRepository = productRepository;
        this.taxService = taxService;
    }

    @Transactional(readOnly = true)
    public Terms check(UUID supplierId, UUID productId, BigDecimal quantity, BigDecimal unitPrice) {
        Supplier supplier = supplierRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("That supplier no longer exists."));
        if (!supplier.isActive()) {
            throw new IllegalArgumentException(supplier.getName() + " is not an active supplier.");
        }
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("That product no longer exists."));
        if (Boolean.FALSE.equals(product.getIsActive())) {
            throw new IllegalArgumentException(product.getName() + " is not an active product.");
        }
        if (product.isVariableHeader()) {
            throw new IllegalArgumentException("'" + product.getName() + "' has variations. Choose one of them.");
        }
        BigDecimal rate = product.getTaxRateId() == null ? null
                : taxService.effectiveRates(Arrays.asList(product.getTaxRateId())).get(product.getTaxRateId());
        BigDecimal tax = TaxCalculator.taxOnNet(unitPrice, rate).multiply(quantity);
        return new Terms(supplier.getName(), product.getName(), tax.setScale(2, RoundingMode.HALF_UP),
                unitPrice.multiply(quantity).add(tax).setScale(2, RoundingMode.HALF_UP));
    }
}
