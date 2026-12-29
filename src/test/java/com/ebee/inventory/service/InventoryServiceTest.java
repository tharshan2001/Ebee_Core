package com.ebee.inventory.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.inventory.dto.InventoryResponse;
import com.ebee.inventory.entity.Inventory;
import com.ebee.inventory.entity.InventoryLayer;
import com.ebee.inventory.mapper.InventoryMapper;
import com.ebee.inventory.repository.InventoryLayerRepository;
import com.ebee.inventory.repository.InventoryRepository;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.stock.dto.StockRequest;
import com.ebee.stock.dto.StockResponse;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.stock.mapper.StockMapper;
import com.ebee.stock.repository.StockRepository;
import com.ebee.stock.service.StockMovementRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    private static final java.util.UUID MAIN_LOCATION_ID = java.util.UUID.randomUUID();

    private InventoryResponse dummyResponse() {
        return InventoryResponse.builder()
                .id(UUID.randomUUID())
                .quantity(BigDecimal.valueOf(0))
                .reservedQuantity(BigDecimal.valueOf(0))
                .build();
    }

    @Mock private InventoryRepository inventoryRepository;
    @Mock private InventoryLayerRepository inventoryLayerRepository;
    @Mock private ProductRepository productRepository;
    @Mock private InventoryMapper inventoryMapper;
    @Mock private StockMapper stockMapper;
    @Mock private StockRepository stockRepository;
    @Mock private StockMovementRecorder stockMovementRecorder;
    @Mock private InventoryAlertService inventoryAlertService;
    @Mock private com.ebee.accounting.service.AccountingPeriodService accountingPeriodService;

    @org.mockito.Mock private com.ebee.location.service.LocationService locationService;
    @InjectMocks private InventoryService inventoryService;

    private Product product;
    private Inventory inventory;
    private UUID productId;

    @BeforeEach
    void setUp() {
        // Single default location, like a fresh V127 database.
        com.ebee.location.entity.Location mainLocation = new com.ebee.location.entity.Location("MAIN", "Main",
                com.ebee.location.entity.Location.Type.WAREHOUSE);
        org.springframework.test.util.ReflectionTestUtils.setField(mainLocation, "id", MAIN_LOCATION_ID);
        lenient().when(locationService.defaultLocation()).thenReturn(mainLocation);
        lenient().when(locationService.resolve(any(), any())).thenReturn(mainLocation);
        lenient().when(locationService.require(any())).thenReturn(mainLocation);
        productId = UUID.randomUUID();
        product = Product.builder().id(productId).name("Test Product").isActive(true).build();
        inventory = Inventory.builder()
                .id(UUID.randomUUID())
                .product(product)
                .quantity(BigDecimal.valueOf(100))
                .reservedQuantity(BigDecimal.valueOf(0))
                .version(0)
                .build();
    }

    @Test
    void createInventory_success() {
        when(productRepository.findById(productId)).thenReturn(Optional.of(product));
        when(inventoryRepository.findByProductIdAndLocationId(productId, MAIN_LOCATION_ID)).thenReturn(Optional.empty());
        when(inventoryRepository.save(any())).thenReturn(inventory);
        when(inventoryMapper.toResponse(any())).thenReturn(dummyResponse());

        var result = inventoryService.createInventory(productId, BigDecimal.valueOf(50), BigDecimal.valueOf(10));

        assertThat(result).isNotNull();
        verify(inventoryAlertService).checkAndNotify(any());
    }

    @Test
    void createInventory_initialZeroStock_doesNotNotify() {
        when(productRepository.findById(productId)).thenReturn(Optional.of(product));
        when(inventoryRepository.findByProductIdAndLocationId(productId, MAIN_LOCATION_ID)).thenReturn(Optional.empty());
        when(inventoryRepository.save(any())).thenReturn(inventory);
        when(inventoryMapper.toResponse(any())).thenReturn(dummyResponse());

        inventoryService.createInventory(productId, BigDecimal.ZERO, BigDecimal.TEN);

        verifyNoInteractions(inventoryAlertService);
    }

    @Test
    void createInventory_alreadyExists_throws() {
        when(productRepository.findById(productId)).thenReturn(Optional.of(product));
        when(inventoryRepository.findByProductIdAndLocationId(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));

        assertThatThrownBy(() -> inventoryService.createInventory(productId, BigDecimal.valueOf(50), BigDecimal.valueOf(10)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void adjustStock_sufficientStock_succeeds() {
        StockRequest request = new StockRequest();
        request.setProductId(productId);
        request.setQuantityChange(BigDecimal.valueOf(-10));
        request.setMovementType(StockMovementType.OUT);

        InventoryLayer layer = new InventoryLayer(inventory, BigDecimal.valueOf(100), BigDecimal.valueOf(100), BigDecimal.TEN, java.time.LocalDateTime.now());

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));
        when(inventoryLayerRepository.findByInventoryIdAndRemainingQuantityGreaterThanOrderByReceivedAtAsc(
                any(), eq(BigDecimal.valueOf(0)))).thenReturn(List.of(layer));
        when(inventoryLayerRepository.saveAll(anyList())).thenReturn(List.of(layer));
        when(inventoryRepository.save(any())).thenReturn(inventory);
        when(inventoryMapper.toResponse(any())).thenReturn(dummyResponse());

        inventoryService.adjustStock(request);

        assertThat(inventory.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(90));
        assertThat(layer.getRemainingQuantity()).isEqualByComparingTo(BigDecimal.valueOf(90));
        assertThat(inventory.getAverageCost()).isEqualByComparingTo(BigDecimal.TEN);
        verify(stockMovementRecorder).recordWithCost(any(), eq(BigDecimal.valueOf(-10)), eq(BigDecimal.valueOf(100)), eq(BigDecimal.valueOf(90)), eq(StockMovementType.OUT), any(),
                org.mockito.ArgumentMatchers.argThat(cost -> cost.compareTo(BigDecimal.valueOf(100)) == 0));
    }

    @Test
    void adjustStock_withUnitCost_updatesTheProductCost() {
        StockRequest request = new StockRequest();
        request.setProductId(productId);
        request.setQuantityChange(BigDecimal.valueOf(100));
        request.setUnitCost(BigDecimal.valueOf(700));
        request.setMovementType(StockMovementType.ADJUSTMENT);
        inventory.setQuantity(BigDecimal.ZERO);
        inventory.getProduct().setCostPrice(BigDecimal.ZERO);

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));
        when(inventoryLayerRepository.findByInventoryIdAndRemainingQuantityGreaterThanOrderByReceivedAtAsc(any(), any()))
                .thenReturn(List.of(new InventoryLayer(inventory, BigDecimal.valueOf(100), BigDecimal.valueOf(100),
                        BigDecimal.valueOf(700), java.time.LocalDateTime.now())));

        inventoryService.adjustStock(request);

        assertThat(inventory.getProduct().getCostPrice()).isEqualByComparingTo("700");
    }

    @Test
    void adjustStock_insufficientStock_throws() {
        StockRequest request = new StockRequest();
        request.setProductId(productId);
        request.setQuantityChange(BigDecimal.valueOf(-200));
        request.setMovementType(StockMovementType.OUT);

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));

        assertThatThrownBy(() -> inventoryService.adjustStock(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Insufficient stock");
    }

    @Test
    void adjustStock_exactlyOutOfStock_throws() {
        inventory.setQuantity(BigDecimal.valueOf(10));
        StockRequest request = new StockRequest();
        request.setProductId(productId);
        request.setQuantityChange(BigDecimal.valueOf(-20));
        request.setMovementType(StockMovementType.OUT);

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));

        assertThatThrownBy(() -> inventoryService.adjustStock(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Insufficient stock");
    }

    @Test
    void adjustStock_productNotFound_throws() {
        StockRequest request = new StockRequest();
        request.setProductId(productId);

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> inventoryService.adjustStock(request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Inventory not found");
    }

    @Test
    void reserveStock_sufficientAvailable_reserves() {
        inventory.setQuantity(BigDecimal.valueOf(50));
        inventory.setReservedQuantity(BigDecimal.valueOf(10));

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));
        when(inventoryRepository.save(any())).thenReturn(inventory);
        when(inventoryMapper.toResponse(any())).thenReturn(dummyResponse());

        inventoryService.reserveStock(productId, BigDecimal.valueOf(20));

        assertThat(inventory.getReservedQuantity()).isEqualByComparingTo(BigDecimal.valueOf(30));
        verify(stockMovementRecorder).record(inventory, BigDecimal.valueOf(0), BigDecimal.valueOf(50), BigDecimal.valueOf(50),
                StockMovementType.RESERVE, "Reserved 20 units", BigDecimal.valueOf(10), BigDecimal.valueOf(30));
    }

    @Test
    void reserveStock_insufficientAvailable_throws() {
        inventory.setQuantity(BigDecimal.valueOf(50));
        inventory.setReservedQuantity(BigDecimal.valueOf(45));

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));

        assertThatThrownBy(() -> inventoryService.reserveStock(productId, BigDecimal.valueOf(10)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Insufficient available stock");
    }

    @Test
    void releaseReservedStock_success_releases() {
        inventory.setQuantity(BigDecimal.valueOf(50));
        inventory.setReservedQuantity(BigDecimal.valueOf(30));

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));
        when(inventoryRepository.save(any())).thenReturn(inventory);
        when(inventoryMapper.toResponse(any())).thenReturn(dummyResponse());

        inventoryService.releaseReservedStock(productId, BigDecimal.valueOf(10));

        assertThat(inventory.getReservedQuantity()).isEqualByComparingTo(BigDecimal.valueOf(20));
        verify(stockMovementRecorder).record(inventory, BigDecimal.valueOf(0), BigDecimal.valueOf(50), BigDecimal.valueOf(50),
                StockMovementType.RELEASE, "Released 10 units", BigDecimal.valueOf(30), BigDecimal.valueOf(20));
    }

    @Test
    void releaseReservedStock_moreThanReserved_throws() {
        inventory.setReservedQuantity(BigDecimal.valueOf(5));

        when(inventoryRepository.findByProductIdWithLock(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));

        assertThatThrownBy(() -> inventoryService.releaseReservedStock(productId, BigDecimal.valueOf(10)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Cannot release more than reserved quantity");
    }

    @Test
    void hasSufficientStock_returnsTrue() {
        when(inventoryRepository.findByProductIdAndLocationId(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));
        assertThat(inventoryService.hasSufficientStock(productId, BigDecimal.valueOf(50))).isTrue();
    }

    @Test
    void hasSufficientStock_returnsFalse() {
        when(inventoryRepository.findByProductIdAndLocationId(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));
        assertThat(inventoryService.hasSufficientStock(productId, BigDecimal.valueOf(150))).isFalse();
    }

    @Test
    void getAvailableStock_returnsDifference() {
        inventory.setQuantity(BigDecimal.valueOf(100));
        inventory.setReservedQuantity(BigDecimal.valueOf(30));
        when(inventoryRepository.findByProductIdAndLocationId(productId, MAIN_LOCATION_ID)).thenReturn(Optional.of(inventory));
        assertThat(inventoryService.getAvailableStock(productId)).isEqualByComparingTo(BigDecimal.valueOf(70));
    }
}
