package com.ebee.product.service;

import com.ebee.common.port.StoragePort;
import com.ebee.common.util.SlugService;
import com.ebee.product.entity.Product;
import com.ebee.product.entity.ProductImage;
import com.ebee.product.repository.ProductImageRepository;
import com.ebee.product.repository.ProductRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Stored photos are only removed once the change is committed, and a product cannot take more than ten. */
@ExtendWith(MockitoExtension.class)
class ProductImageStorageTest {

    @Mock ProductRepository productRepository;
    @Mock ProductImageRepository productImageRepository;
    @Mock StoragePort storagePort;
    @Mock JdbcTemplate jdbcTemplate;
    @Spy SlugService slugService = new SlugService();
    @InjectMocks ProductServiceImpl service;

    @BeforeEach
    void startTransaction() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void endTransaction() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void deletedPhotoStaysInStorageUntilCommit() {
        UUID productId = UUID.randomUUID();
        UUID imageId = UUID.randomUUID();
        ProductImage image = new ProductImage();
        image.setImageUrl("https://files.example/products/p/steel-kettle-1_x.webp");
        image.setSortOrder(0);
        when(productImageRepository.findByIdAndProductId(imageId, productId)).thenReturn(Optional.of(image));

        service.deleteProductImage(productId, imageId);

        verify(storagePort, never()).deleteFile(anyString());
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(storagePort).deleteFile("https://files.example/products/p/steel-kettle-1_x.webp");
    }

    @Test
    void rolledBackDeleteNeverTouchesStorage() {
        UUID productId = UUID.randomUUID();
        UUID imageId = UUID.randomUUID();
        ProductImage image = new ProductImage();
        image.setImageUrl("https://files.example/a.webp");
        image.setSortOrder(0);
        when(productImageRepository.findByIdAndProductId(imageId, productId)).thenReturn(Optional.of(image));

        service.deleteProductImage(productId, imageId);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(storagePort, never()).deleteFile(anyString());
    }

    @Test
    void tooManyImagesAreRejectedBeforeAnythingIsUploaded() {
        UUID id = UUID.randomUUID();
        Product product = new Product();
        product.setName("Steel Kettle");
        when(productRepository.findByIdWithRelations(id)).thenReturn(Optional.of(product));
        when(jdbcTemplate.queryForObject(anyString(), any(Class.class), any(Object[].class))).thenReturn(9);

        MockMultipartFile a = new MockMultipartFile("images", "a.png", "image/png", new byte[]{1});
        MockMultipartFile b = new MockMultipartFile("images", "b.png", "image/png", new byte[]{1});

        assertThrows(IllegalArgumentException.class, () -> service.addImagesToProduct(id, List.of(a, b)));
        verify(storagePort, never()).uploadFile(any(), anyString(), anyString());
    }
}
