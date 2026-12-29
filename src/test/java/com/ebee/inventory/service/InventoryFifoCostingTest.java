package com.ebee.inventory.service;

import com.ebee.inventory.entity.Inventory;
import com.ebee.inventory.entity.InventoryLayer;
import com.ebee.inventory.mapper.InventoryMapper;
import com.ebee.inventory.repository.InventoryLayerRepository;
import com.ebee.inventory.repository.InventoryRepository;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.stock.mapper.StockMapper;
import com.ebee.stock.repository.StockRepository;
import com.ebee.stock.service.StockMovementRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** FIFO cost, weighted average cost, and return costing on an in-memory set of layers. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InventoryFifoCostingTest {

    private static final java.util.UUID MAIN_LOCATION_ID = java.util.UUID.randomUUID();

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

    private final List<InventoryLayer> layers = new ArrayList<>();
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
        Product product = Product.builder().id(productId).name("Widget").isActive(true).build();
        inventory = Inventory.builder().id(UUID.randomUUID()).product(product)
                .quantity(BigDecimal.valueOf(0)).reservedQuantity(BigDecimal.valueOf(0)).build();

        when(inventoryRepository.findByProductIdAndLocationId(any(), any())).thenAnswer(inv ->
                java.util.Optional.ofNullable(productId.equals(inv.getArgument(0)) ? inventory : null));
        when(inventoryRepository.findByProductIdInWithLock(any(), any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return ids.contains(productId) ? List.of(inventory) : List.of();
        });
        when(inventoryLayerRepository.findByInventoryIdAndRemainingQuantityGreaterThanOrderByReceivedAtAsc(any(), org.mockito.ArgumentMatchers.any(BigDecimal.class)))
                .thenAnswer(inv -> layers.stream().filter(l -> l.getRemainingQuantity().signum() > 0).toList());
        when(inventoryLayerRepository.save(any())).thenAnswer(inv -> {
            layers.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
    }

    private void receive(int qty, String unitCost, int minutesAgo) {
        layers.add(new InventoryLayer(inventory, BigDecimal.valueOf(qty), BigDecimal.valueOf(qty), new BigDecimal(unitCost), LocalDateTime.now().minusMinutes(minutesAgo)));
        inventory.setQuantity(inventory.getQuantity().add(BigDecimal.valueOf(qty)));
    }

    @Test
    void deductStock_returnsActualFifoCostAcrossLayers_andRecalculatesAverage() {
        receive(10, "100.00", 20);
        receive(10, "200.00", 10);

        List<BigDecimal> costs = inventoryService.deductStock(List.of(productId), List.of(BigDecimal.valueOf(15)), List.of("order"));

        // 10 × 100 from the oldest layer + 5 × 200 from the next one.
        assertThat(costs).singleElement().satisfies(c -> assertThat(c).isEqualByComparingTo("2000.00"));
        assertThat(inventory.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(5));
        // Only 5 × 200 left on hand → average 200, not the last receipt by accident.
        assertThat(inventory.getAverageCost()).isEqualByComparingTo("200");
    }

    @Test
    void returnToSupplier_takesTheBatchBoughtAtThePurchasePrice_notTheOldest() {
        receive(10, "100.00", 20);
        receive(10, "200.00", 10);

        // Returning 4 units bought at 200: they must leave the 200 batch, not the older 100 one.
        inventoryService.returnToSupplier(null, List.of(productId), List.of(BigDecimal.valueOf(4)),
                List.of(new BigDecimal("200.00")), List.of("PO return"));

        assertThat(layers.get(0).getRemainingQuantity()).isEqualByComparingTo("10");
        assertThat(layers.get(1).getRemainingQuantity()).isEqualByComparingTo("6");
        assertThat(inventory.getQuantity()).isEqualByComparingTo("16");
        // 10 × 100 + 6 × 200 = 2200 over 16 units.
        assertThat(inventory.getAverageCost()).isEqualByComparingTo("137.50");
        verify(stockMovementRecorder).recordWithCost(any(), any(), any(), any(),
                eq(com.ebee.stock.enums.StockMovementType.PURCHASE_RETURN), any(),
                org.mockito.ArgumentMatchers.argThat(cost -> cost.compareTo(BigDecimal.valueOf(800)) == 0));
    }

    @Test
    void returnToSupplier_fallsBackToFifoWhenThePriceBatchIsUsedUp() {
        receive(10, "100.00", 20);
        receive(2, "200.00", 10);

        inventoryService.returnToSupplier(null, List.of(productId), List.of(BigDecimal.valueOf(5)),
                List.of(new BigDecimal("200.00")), List.of("PO return"));

        // 2 from the 200 batch, the remaining 3 from the oldest.
        assertThat(layers.get(1).getRemainingQuantity()).isEqualByComparingTo("0");
        assertThat(layers.get(0).getRemainingQuantity()).isEqualByComparingTo("7");
    }

    @Test
    void decimalQuantities_deductAcrossLayers_atTheRightCost() {
        receive(10, "100.00", 20);
        receive(10, "200.00", 10);

        // 12.5 units: 10 from the oldest layer at 100, 2.5 from the next at 200.
        List<BigDecimal> costs = inventoryService.deductStock(List.of(productId), List.of(new BigDecimal("12.5")), List.of("order"));

        assertThat(costs).singleElement().satisfies(c -> assertThat(c).isEqualByComparingTo("1500.00"));
        assertThat(inventory.getQuantity()).isEqualByComparingTo("7.5");
        // 7.5 left, all at 200.
        assertThat(inventory.getAverageCost()).isEqualByComparingTo("200");
    }

    @Test
    void decimalQuantities_cannotTakeMoreThanIsOnHand() {
        receive(2, "100.00", 5);

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                inventoryService.deductStock(List.of(productId), List.of(new BigDecimal("2.001")), List.of("order")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(inventory.getQuantity()).isEqualByComparingTo("2");
    }

    @Test
    void averageCost_isWeightedAcrossRemainingLayers() {
        receive(10, "100.00", 20);
        receive(10, "200.00", 10);

        inventoryService.deductStock(List.of(productId), List.of(BigDecimal.valueOf(5)), List.of("order"));

        // Left: 5 × 100 + 10 × 200 = 2,500 over 15 units.
        assertThat(inventory.getAverageCost()).isEqualByComparingTo("166.6667");
    }

    @Test
    void sameProductOnTwoLines_isCheckedAgainstCombinedQuantity() {
        receive(10, "100.00", 10);

        assertThatThrownBy(() -> inventoryService.deductStock(
                List.of(productId, productId), List.of(BigDecimal.valueOf(6), BigDecimal.valueOf(6)), List.of("regular", "inside combo")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Insufficient stock");
        // Rejected before anything was consumed.
        assertThat(layers.get(0).getRemainingQuantity()).isEqualByComparingTo(BigDecimal.valueOf(10));
        verify(stockMovementRecorder, never()).recordWithCost(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void returnStock_goesBackAtOriginalCost() {
        receive(10, "100.00", 20);
        inventoryService.deductStock(List.of(productId), List.of(BigDecimal.valueOf(10)), List.of("order"));
        receive(10, "300.00", 5); // prices went up since the sale

        inventoryService.returnStock(List.of(productId), List.of(BigDecimal.valueOf(2)), List.of(new BigDecimal("100.00")), List.of("return"));

        InventoryLayer returned = layers.get(layers.size() - 1);
        assertThat(returned.getUnitCost()).isEqualByComparingTo("100.00");
        assertThat(returned.getRemainingQuantity()).isEqualByComparingTo(BigDecimal.valueOf(2));
        // 10 × 300 + 2 × 100 = 3,200 over 12.
        assertThat(inventory.getAverageCost()).isEqualByComparingTo("266.6667");
    }

    @Test
    void returnStock_unknownCost_usesCurrentAverage() {
        receive(10, "100.00", 20);
        receive(10, "200.00", 10);
        inventoryService.deductStock(List.of(productId), List.of(BigDecimal.valueOf(5)), List.of("order")); // avg now 166.6667

        inventoryService.returnStock(List.of(productId), List.of(BigDecimal.valueOf(1)), Arrays.asList((BigDecimal) null), List.of("combo return"));

        // A batch keeps its unit cost in cents.
        assertThat(layers.get(layers.size() - 1).getUnitCost()).isEqualByComparingTo("166.67");
    }

    @Test
    void stockRowsAreLockedForUpdate() {
        receive(5, "100.00", 10);

        inventoryService.deductStock(List.of(productId), List.of(BigDecimal.valueOf(1)), List.of("order"));

        verify(inventoryRepository).findByProductIdInWithLock(any(), eq(MAIN_LOCATION_ID));
        verify(inventoryRepository, never()).findByProductIdInAndLocationId(any(), any());
    }

    // ── lots & expiry ──────────────────────────────────────────────────

    private InventoryLayer receiveLot(int qty, String unitCost, int minutesAgo, String lot, java.time.LocalDate expiry) {
        InventoryLayer l = new InventoryLayer(inventory, BigDecimal.valueOf(qty), BigDecimal.valueOf(qty), new BigDecimal(unitCost), LocalDateTime.now().minusMinutes(minutesAgo));
        l.setLotNumber(lot);
        l.setExpiryDate(expiry);
        layers.add(l);
        inventory.setQuantity(inventory.getQuantity().add(BigDecimal.valueOf(qty)));
        return l;
    }

    @Test
    void trackedProduct_sellsEarliestExpiryFirst_andNeverSellsExpired() {
        inventory.getProduct().setTracksExpiry(true);
        java.time.LocalDate today = java.time.LocalDate.now();
        InventoryLayer expired = receiveLot(5, "90.00", 30, "OLD", today.minusDays(1));
        InventoryLayer late = receiveLot(5, "100.00", 20, "LATE", today.plusDays(90));   // received first
        InventoryLayer soon = receiveLot(5, "110.00", 10, "SOON", today.plusDays(10));   // received later, expires sooner

        var rows = inventoryService.deductStockWithLots(null, List.of(productId), List.of(BigDecimal.valueOf(7)), List.of("order"));

        // 5 from SOON (expires first), then 2 from LATE; the expired lot is untouched.
        assertThat(rows.get(0)).extracting(a -> a.layer().getLotNumber(), com.ebee.inventory.dto.LotAllocation::quantity)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("SOON", BigDecimal.valueOf(5)), org.assertj.core.groups.Tuple.tuple("LATE", BigDecimal.valueOf(2)));
        assertThat(expired.getRemainingQuantity()).isEqualByComparingTo(BigDecimal.valueOf(5));
        assertThat(soon.getRemainingQuantity()).isZero();
        assertThat(late.getRemainingQuantity()).isEqualByComparingTo(BigDecimal.valueOf(3));
    }

    @Test
    void trackedProduct_onlyExpiredLeft_isRejected() {
        inventory.getProduct().setTracksExpiry(true);
        receiveLot(5, "90.00", 30, "OLD", java.time.LocalDate.now().minusDays(1));

        assertThatThrownBy(() -> inventoryService.deductStock(List.of(productId), List.of(BigDecimal.valueOf(1)), List.of("order")))
                .hasMessageContaining("Not enough unexpired stock");
    }

    @Test
    void untrackedProduct_staysFifo_evenWithExpiryDates() {
        java.time.LocalDate today = java.time.LocalDate.now();
        receiveLot(5, "100.00", 20, "FIRST", today.plusDays(90));
        receiveLot(5, "110.00", 10, "SECOND", today.plusDays(10));

        var rows = inventoryService.deductStockWithLots(null, List.of(productId), List.of(BigDecimal.valueOf(3)), List.of("order"));

        assertThat(rows.get(0)).singleElement().satisfies(a -> assertThat(a.layer().getLotNumber()).isEqualTo("FIRST"));
    }

    @Test
    void trackedProduct_receiptWithoutExpiry_isRejected() {
        inventory.getProduct().setTracksExpiry(true);

        assertThatThrownBy(() -> inventoryService.recordPurchaseStocks(null, List.of(productId), List.of(BigDecimal.valueOf(10)),
                List.of(new BigDecimal("50.00")), List.of(new com.ebee.inventory.dto.LotInfo("L1", null, null)), List.of("PO")))
                .hasMessageContaining("expiry date is required");
    }

    @Test
    void returnWithLot_comesBackAsABatchWithTheSameLotExpiryAndCost() {
        java.time.LocalDate expiry = java.time.LocalDate.now().plusDays(60);

        inventoryService.returnStock(null, List.of(productId), List.of(BigDecimal.valueOf(2)), List.of(new BigDecimal("123.45")),
                List.of(new com.ebee.inventory.dto.LotInfo("LOT-7", expiry, null)), List.of("return"));

        InventoryLayer back = layers.get(layers.size() - 1);
        assertThat(back.getLotNumber()).isEqualTo("LOT-7");
        assertThat(back.getExpiryDate()).isEqualTo(expiry);
        assertThat(back.getUnitCost()).isEqualByComparingTo("123.45");
    }

    @Test
    void writeOff_removesExpiredStock_butKeepsWhatReservationsNeed() {
        java.time.LocalDate today = java.time.LocalDate.now();
        InventoryLayer expired = receiveLot(6, "80.00", 30, "OLD", today.minusDays(2));
        receiveLot(4, "100.00", 10, "GOOD", today.plusDays(30));
        inventory.setReservedQuantity(BigDecimal.valueOf(6)); // 10 on hand, 6 reserved → only 4 can go
        when(inventoryLayerRepository.findExpiringBy(any())).thenReturn(List.of(expired));
        when(inventoryRepository.findByProductIdWithLock(any(), any())).thenReturn(java.util.Optional.of(inventory));
        org.springframework.test.util.ReflectionTestUtils.setField(inventory, "location", new com.ebee.location.entity.Location("MAIN", "Main", com.ebee.location.entity.Location.Type.WAREHOUSE));

        var result = inventoryService.writeOffExpired(null);

        assertThat(result.units()).isEqualByComparingTo(BigDecimal.valueOf(4));
        assertThat(result.value()).isEqualByComparingTo("320.00");
        assertThat(result.unitsKeptForReservations()).isEqualByComparingTo(BigDecimal.valueOf(2));
        assertThat(inventory.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(6));
        assertThat(expired.getRemainingQuantity()).isEqualByComparingTo(BigDecimal.valueOf(2));
        // The write-off carries what the 4 units cost (4 x 80), so it can be charged to profit and loss.
        verify(stockMovementRecorder).recordWithCost(any(), org.mockito.ArgumentMatchers.eq(BigDecimal.valueOf(-4)), org.mockito.ArgumentMatchers.any(BigDecimal.class),
                org.mockito.ArgumentMatchers.any(BigDecimal.class), org.mockito.ArgumentMatchers.eq(com.ebee.stock.enums.StockMovementType.EXPIRED), any(),
                org.mockito.ArgumentMatchers.argThat((BigDecimal c) -> c.compareTo(new BigDecimal("320.00")) == 0));
    }
}
