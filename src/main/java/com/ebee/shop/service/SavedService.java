package com.ebee.shop.service;

import com.ebee.common.enums.District;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductImageRepository;
import com.ebee.product.repository.ProductRepository;
import com.ebee.shop.dto.ShopExtras;
import com.ebee.shop.entity.SavedAddress;
import com.ebee.shop.entity.SavedProduct;
import com.ebee.shop.repository.SavedAddressRepository;
import com.ebee.shop.repository.SavedProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** What a signed-in customer keeps for later. Everything is scoped by their proved phone. */
@Service
public class SavedService {

    private static final int MAX_PRODUCTS = 100;
    private static final int MAX_ADDRESSES = 5;

    private final SavedProductRepository saved;
    private final SavedAddressRepository addresses;
    private final ProductRepository products;
    private final ProductImageRepository images;
    private final com.ebee.tax.service.TaxService taxes;

    public SavedService(SavedProductRepository saved, SavedAddressRepository addresses,
                        ProductRepository products, ProductImageRepository images,
                        com.ebee.tax.service.TaxService taxes) {
        this.saved = saved;
        this.addresses = addresses;
        this.products = products;
        this.images = images;
        this.taxes = taxes;
    }

    @Transactional(readOnly = true)
    public List<ShopExtras.Saved> products(String phone) {
        List<Product> list = saved.findByPhoneOrderByCreatedAtDesc(phone).stream()
                .map(SavedProduct::getProduct)
                .filter(p -> Boolean.TRUE.equals(p.getIsActive()) && !Boolean.TRUE.equals(p.getNotForSelling()))
                .toList();
        if (list.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> firstImage = images
                .findByProductIdsWithProductOrderBySortOrder(list.stream().map(Product::getId).toList()).stream()
                .collect(Collectors.toMap(i -> i.getProduct().getId(), i -> i.getImageUrl(), (first, later) -> first));
        var prices = taxes.shopPrices(list.stream().map(Product::getTaxRateId).toList());
        return list.stream()
                .map(p -> new ShopExtras.Saved(p.getId(), p.getItemCode(), p.getName(),
                        prices.of(p.getPrice(), p.getTaxRateId()), prices.of(p.getEffectivePrice(), p.getTaxRateId()), firstImage.get(p.getId())))
                .toList();
    }

    @Transactional
    public void save(String phone, UUID productId) {
        if (saved.existsByPhoneAndProductId(phone, productId)) {
            return;
        }
        if (saved.countByPhone(phone) >= MAX_PRODUCTS) {
            throw new IllegalStateException("You can keep " + MAX_PRODUCTS + " saved products. Remove one first.");
        }
        Product product = products.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", productId));
        saved.save(new SavedProduct(phone, product));
    }

    @Transactional
    public void remove(String phone, UUID productId) {
        saved.deleteByPhoneAndProductId(phone, productId);
    }

    @Transactional(readOnly = true)
    public List<ShopExtras.Address> addresses(String phone) {
        return addresses.findByPhoneOrderByCreatedAt(phone).stream().map(SavedService::response).toList();
    }

    @Transactional
    public ShopExtras.Address addAddress(String phone, ShopExtras.AddressRequest request) {
        if (addresses.countByPhone(phone) >= MAX_ADDRESSES) {
            throw new IllegalStateException("You can keep " + MAX_ADDRESSES + " addresses. Remove one first.");
        }
        return response(addresses.save(new SavedAddress(phone, request.label().trim(),
                District.fromDisplayName(request.district()), request.address().trim())));
    }

    @Transactional
    public void removeAddress(String phone, UUID id) {
        addresses.deleteByPhoneAndId(phone, id);
    }

    private static ShopExtras.Address response(SavedAddress a) {
        return new ShopExtras.Address(a.getId(), a.getLabel(), a.getDistrict().getDisplayName(), a.getAddress());
    }
}
