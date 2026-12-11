package com.ebee.product.service;

import com.ebee.common.port.StoragePort;
import com.ebee.product.repository.ProductImageRepository;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@Transactional
class ProductImageOptimizerTest extends RealDatabaseTest {

    @Autowired private ProductImageOptimizer optimizer;
    @Autowired private ProductImageRepository images;
    @MockitoBean private StoragePort storagePort;

    @Test
    void convertsPngAndJpegInBatches_andLeavesTheRest() {
        UUID product = product("100.00").getId();
        String[] names = {"a.png", "b.JPG", "c.webp"};
        for (int i = 0; i < names.length; i++) {
            String name = names[i];
            images.insertImage(UUID.randomUUID(), product, "http://store/ebee-store/" + suffix + name, name, "image/png", i);
        }
        when(storagePort.optimizeImage(anyString(), any()))
                .thenAnswer(call -> call.getArgument(0, String.class).replaceAll("\\.[^.]+$", ".webp"));

        ProductImageOptimizer.Result result;
        UUID after = null;
        do {
            result = optimizer.optimize(after, 1);
            after = result.next();
        } while (after != null);

        assertThat(images.findByProductIdOrderBySortOrder(product))
                .allSatisfy(image -> assertThat(image.getImageUrl()).endsWith(".webp"));
    }
}
