package com.ebee.inventory.service;

import com.ebee.location.dto.LocationRequest;
import com.ebee.location.dto.StockTransferRequest;
import com.ebee.location.entity.Location;
import com.ebee.location.entity.StockTransfer;
import com.ebee.location.repository.StockTransferRepository;
import com.ebee.location.service.LocationService;
import com.ebee.location.service.StockTransferService;
import com.ebee.product.entity.Product;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Stock can only move in ways that keep the quantity, the reservation and the cost layers together. */
@Transactional
class StockIntegrityTest extends RealDatabaseTest {

    @Autowired private InventoryService inventory;
    @Autowired private LocationService locations;
    @Autowired private StockTransferService transfers;
    @Autowired private StockTransferRepository transferRepository;

    private Product soap;
    private Location shop;

    @BeforeEach
    void stockTwoLocations() {
        soap = product("100.00");
        inventory.recordPurchaseStocks(null, List.of(soap.getId()), List.of(BigDecimal.TEN),
                List.of(new BigDecimal("60.00")), List.of("Opening"));
        shop = locations.create(new LocationRequest("S" + suffix, "Shop " + suffix, Location.Type.SHOP,
                null, null, true, false));
        inventory.recordPurchaseStocks(shop.getId(), List.of(soap.getId()), List.of(BigDecimal.valueOf(5)),
                List.of(new BigDecimal("70.00")), List.of("Opening"));
    }

    @Test
    void orderStockOnlyTakesOutAndReturn() {
        for (StockMovementType type : StockMovementType.values()) {
            if (type == StockMovementType.OUT || type == StockMovementType.RETURN) {
                continue;
            }
            assertThatThrownBy(() -> inventory.recordOrderStock(soap.getId(), BigDecimal.ONE, type, null))
                    .as(type.name())
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(inventory.getAvailableStock(soap.getId())).isEqualByComparingTo("10");
    }

    @Test
    void quantitiesMustBePositive() {
        inventory.reserveStock(soap.getId(), BigDecimal.valueOf(3));

        for (BigDecimal bad : List.of(BigDecimal.ZERO, BigDecimal.valueOf(-2))) {
            assertThatThrownBy(() -> inventory.reserveStock(soap.getId(), bad)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> inventory.releaseReservedStock(soap.getId(), bad)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> inventory.confirmOrderStock(soap.getId(), bad)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> inventory.recordOrderStock(soap.getId(), bad, StockMovementType.OUT, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(inventory.getAvailableStock(soap.getId())).isEqualByComparingTo("7");
    }

    @Test
    void reservingAtALocationUsesThatLocationsStock() {
        inventory.reserveStock(soap.getId(), BigDecimal.valueOf(4), shop.getId());
        inventory.confirmOrderStock(soap.getId(), BigDecimal.ONE, shop.getId());
        var left = inventory.releaseReservedStock(soap.getId(), BigDecimal.ONE, shop.getId());

        assertThat(left.getQuantity()).isEqualByComparingTo("4");
        assertThat(left.getReservedQuantity()).isEqualByComparingTo("2");
        assertThat(inventory.getAvailableStock(soap.getId())).isEqualByComparingTo("10");
    }

    @Test
    void historyAndBatchesCanBeReadForALocation() {
        PageRequest page = PageRequest.of(0, 10);

        assertThat(inventory.getLayersByProductId(soap.getId(), shop.getId(), page).getContent())
                .singleElement().satisfies(l -> assertThat(l.unitCost()).isEqualByComparingTo("70.00"));
        assertThat(inventory.getStockHistoryByProductId(soap.getId(), shop.getId(), page).getContent())
                .singleElement().satisfies(s -> assertThat(s.getQuantityChange()).isEqualByComparingTo("5"));
        assertThat(inventory.getLayersByProductId(soap.getId(), null, page).getContent())
                .singleElement().satisfies(l -> assertThat(l.unitCost()).isEqualByComparingTo("60.00"));
    }

    @Test
    void transferNumbersAreNotReusedWhenOneDisappears() {
        StockTransfer first = draft();
        StockTransfer second = draft();
        transferRepository.delete(first);
        transferRepository.flush();

        StockTransfer third = draft();
        transferRepository.flush();

        assertThat(third.getTransferNumber()).isNotEqualTo(second.getTransferNumber()).startsWith("ST-");
    }

    private StockTransfer draft() {
        UUID main = locations.resolve(null, null).getId();
        return transfers.create(new StockTransferRequest(main, shop.getId(),
                List.of(new StockTransferRequest.Item(soap.getId(), BigDecimal.ONE)), null));
    }
}
