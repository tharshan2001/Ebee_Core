package com.ebee.inventory.service;

import com.ebee.alert.enums.AlertType;
import com.ebee.inventory.entity.Inventory;
import com.ebee.notification.NotificationPort;
import com.ebee.product.entity.Product;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InventoryAlertServiceTest {

    private final NotificationPort notifications = mock(NotificationPort.class);
    private final UserRepository users = mock(UserRepository.class);
    private final InventoryAlertService service = new InventoryAlertService(notifications, users);

    private Inventory inventory(String quantity, String reorderLevel) {
        Product p = new Product();
        p.setName("Basmati rice");
        Inventory inv = Inventory.builder().product(p)
                .quantity(new BigDecimal(quantity))
                .reservedQuantity(BigDecimal.ZERO)
                .reorderLevel(reorderLevel == null ? null : new BigDecimal(reorderLevel))
                .build();
        when(users.findByRoleIn(any())).thenReturn(List.of(new User()));
        return inv;
    }

    @Test
    void decimalQuantitiesFormatReadably() {
        service.checkAndNotify(inventory("2.500", "10"));

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifications).createInternalAlert(any(), any(), message.capture(), eq(AlertType.LOW_STOCK), any(), any());
        assertThat(message.getValue()).contains("Current: 2.5, Reorder Level: 10");
    }

    @Test
    void templateGetsPlainNumbers() {
        service.checkAndNotify(inventory("0.000", "10.000"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(notifications).notifyUser(any(), any(), eq("low-stock-alert"), params.capture(), eq(Set.of()));
        assertThat(params.getValue()).containsEntry("currentQty", "0").containsEntry("reorderLevel", "10");
    }

    @Test
    void aboveTheLevelOrWithoutOneSaysNothing() {
        service.checkAndNotify(inventory("11", "10"));
        service.checkAndNotify(inventory("1", null));
        verify(notifications, never()).createInternalAlert(any(), any(), any(), any(), any(), any());
    }
}
