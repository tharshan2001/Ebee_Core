package com.ebee.product.service;

import com.ebee.common.port.StoragePort;
import com.ebee.product.entity.ProductImage;
import com.ebee.product.repository.ProductImageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Converts product images stored before uploads were resized. The original files stay in storage. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductImageOptimizer {

    private final ProductImageRepository productImageRepository;
    private final StoragePort storagePort;

    /** {@code next} is the {@code after} for the following batch, or null when this was the last. */
    public record Result(int converted, int unchanged, int failed, UUID next) {}

    // No surrounding transaction: each image is saved as soon as its copy exists.
    public Result optimize(UUID after, int limit) {
        int size = Math.min(Math.max(limit, 1), 100);
        List<ProductImage> images = productImageRepository.findUnoptimized(
                after != null ? after : new UUID(0, 0), Limit.of(size));
        int converted = 0;
        int unchanged = 0;
        int failed = 0;
        for (ProductImage image : images) {
            try {
                String url = storagePort.optimizeImage(image.getImageUrl(), "products/");
                if (url == null) {
                    unchanged++;
                } else {
                    log.info("Product image {}: {} -> {}", image.getId(), image.getImageUrl(), url);
                    image.setImageUrl(url);
                    image.setImageType("image/webp");
                    productImageRepository.save(image);
                    converted++;
                }
            } catch (RuntimeException e) {
                log.warn("Could not optimize product image {}", image.getId(), e);
                failed++;
            }
        }
        UUID next = images.size() == size ? images.get(images.size() - 1).getId() : null;
        return new Result(converted, unchanged, failed, next);
    }
}
