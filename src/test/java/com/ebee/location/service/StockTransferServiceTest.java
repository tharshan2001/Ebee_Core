package com.ebee.location.service;

import com.ebee.common.security.SecurityService;
import com.ebee.inventory.service.InventoryService;
import com.ebee.location.dto.StockTransferRequest;
import com.ebee.location.entity.Location;
import com.ebee.location.entity.StockTransfer;
import com.ebee.location.repository.StockTransferRepository;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.stock.enums.StockMovementType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StockTransferServiceTest {

    private final StockTransferRepository repo = mock(StockTransferRepository.class);
    private final LocationService locations = mock(LocationService.class);
    private final InventoryService inventory = mock(InventoryService.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final StockTransferService service =
            new StockTransferService(repo, locations, inventory, products, mock(SecurityService.class));

    private Location main;
    private Location shop;
    private Product widget;
    private StockTransfer stored;

    private static Location location(String code) {
        Location l = new Location(code, code, Location.Type.WAREHOUSE);
        ReflectionTestUtils.setField(l, "id", UUID.randomUUID());
        return l;
    }

    @BeforeEach
    void setUp() {
        main = location("MAIN");
        shop = location("SHOP1");
        widget = Product.builder().id(UUID.randomUUID()).name("Widget").itemCode("W-1").build();
        when(locations.requireActive(main.getId())).thenReturn(main);
        when(locations.requireActive(shop.getId())).thenReturn(shop);
        when(products.findById(widget.getId())).thenReturn(Optional.of(widget));
        when(repo.save(any())).thenAnswer(inv -> {
            stored = inv.getArgument(0);
            return stored;
        });
        when(repo.findByIdForUpdate(any())).thenAnswer(inv -> Optional.ofNullable(stored));
    }

    private StockTransfer draft(int qty) {
        return service.create(new StockTransferRequest(main.getId(), shop.getId(),
                List.of(new StockTransferRequest.Item(widget.getId(), BigDecimal.valueOf(qty))), "Restock shop"));
    }

    @Test
    void sameSourceAndDestination_isRejected() {
        assertThatThrownBy(() -> service.create(new StockTransferRequest(main.getId(), main.getId(),
                List.of(new StockTransferRequest.Item(widget.getId(), BigDecimal.valueOf(1))), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** FIFO took 6 @ 100 from lot L1 (expires 2027-03-01) and 4 @ 150 from an unlabelled batch = 1,200. */
    private List<List<com.ebee.inventory.dto.LotAllocation>> takenFromTwoBatches() {
        com.ebee.inventory.entity.InventoryLayer l1 = new com.ebee.inventory.entity.InventoryLayer();
        l1.setLotNumber("L1");
        l1.setExpiryDate(java.time.LocalDate.of(2027, 3, 1));
        com.ebee.inventory.entity.InventoryLayer l2 = new com.ebee.inventory.entity.InventoryLayer();
        return List.of(List.of(
                new com.ebee.inventory.dto.LotAllocation(widget.getId(), l1, new BigDecimal("6"), new BigDecimal("100")),
                new com.ebee.inventory.dto.LotAllocation(widget.getId(), l2, new BigDecimal("4"), new BigDecimal("150"))));
    }

    @Test
    void dispatch_takesFifoStockFromSource_andRecordsItsCost() {
        draft(10);
        // FIFO: 6 @ 100 + 4 @ 150 = 1,200
        when(inventory.deductStockWithLots(eq(main.getId()), eq(StockMovementType.TRANSFER_OUT), anyList(), anyList(), anyList()))
                .thenReturn(takenFromTwoBatches());

        StockTransfer t = service.dispatch(UUID.randomUUID());

        assertThat(t.getStatus()).isEqualTo(StockTransfer.Status.IN_TRANSIT);
        assertThat(t.getItems().get(0).getTotalCost()).isEqualByComparingTo("1200");
        assertThat(t.getItems().get(0).getUnitCost()).isEqualByComparingTo("120");
        assertThatThrownBy(() -> service.dispatch(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void receive_addsStockAtDestination_atTheSameCost() {
        draft(10);
        when(inventory.deductStockWithLots(any(), any(StockMovementType.class), anyList(), anyList(), anyList()))
                .thenReturn(takenFromTwoBatches());
        service.dispatch(UUID.randomUUID());

        StockTransfer t = service.receive(UUID.randomUUID());

        assertThat(t.getStatus()).isEqualTo(StockTransfer.Status.RECEIVED);
        // Arrives as the same two batches: lot L1 with its expiry at 100, and the unlabelled one at 150.
        verify(inventory).addStockWithLots(eq(shop.getId()), eq(StockMovementType.TRANSFER_IN),
                eq(List.of(widget.getId(), widget.getId())),
                eq(List.of(new BigDecimal("6"), new BigDecimal("4"))),
                eq(List.of(new BigDecimal("100"), new BigDecimal("150"))),
                eq(List.of(new com.ebee.inventory.dto.LotInfo("L1", java.time.LocalDate.of(2027, 3, 1), null),
                        new com.ebee.inventory.dto.LotInfo(null, null, null))),
                anyList());
    }

    @Test
    void cancelInTransit_returnsStockToSource_atItsCost() {
        draft(10);
        when(inventory.deductStockWithLots(any(), any(StockMovementType.class), anyList(), anyList(), anyList()))
                .thenReturn(takenFromTwoBatches());
        service.dispatch(UUID.randomUUID());

        StockTransfer t = service.cancel(UUID.randomUUID());

        assertThat(t.getStatus()).isEqualTo(StockTransfer.Status.CANCELLED);
        verify(inventory).addStockWithLots(eq(main.getId()), eq(StockMovementType.TRANSFER_IN), anyList(), anyList(),
                eq(List.of(new BigDecimal("100"), new BigDecimal("150"))), anyList(), anyList());
    }

    @Test
    void cancelDraft_movesNoStock_andReceivedCantBeCancelled() {
        draft(3);
        service.cancel(UUID.randomUUID());
        verify(inventory, never()).addStockWithLots(any(), any(), anyList(), anyList(), anyList(), anyList(), anyList());

        stored.setStatus(StockTransfer.Status.RECEIVED);
        assertThatThrownBy(() -> service.cancel(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
    }
}
