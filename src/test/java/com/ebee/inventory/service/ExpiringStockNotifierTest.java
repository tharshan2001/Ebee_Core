package com.ebee.inventory.service;

import com.ebee.inventory.dto.ExpiringStockResponse;
import com.ebee.notification.NotificationPort;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExpiringStockNotifierTest {

    private final InventoryService inventory = mock(InventoryService.class);
    private final NotificationPort port = mock(NotificationPort.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ExpiringStockNotifier notifier = new ExpiringStockNotifier(inventory, port, users);

    private static ExpiringStockResponse batch(String name, int daysLeft) {
        return new ExpiringStockResponse(UUID.randomUUID(), UUID.randomUUID(), name, "C1", null, null, null,
                LocalDate.of(2026, 12, 24), daysLeft, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE);
    }

    @Test
    void staysQuietWhenNothingExpires() {
        when(inventory.expiringStock(anyInt(), any())).thenReturn(List.of());
        notifier.sendWeeklyNotice();
        verify(port, never()).notifyUser(any(User.class), anyString(), anyString(), any(Map.class), any(Set.class));
    }

    @Test
    void tellsEachAdminOnceWithTheCount() {
        User admin = mock(User.class);
        when(users.findByRoleIn(any())).thenReturn(List.of(admin));
        when(inventory.expiringStock(anyInt(), any())).thenReturn(List.of(batch("Honey", 9), batch("Tea", 12)));
        notifier.sendWeeklyNotice();
        verify(port).notifyUser(eq(admin), eq("2 items expire soon"), eq("expiring-stock"), any(Map.class), eq(Set.of("itemsHtml")));
    }

    @Test
    void escapesProductNamesAndCapsTheList() {
        List<ExpiringStockResponse> many = new java.util.ArrayList<>();
        many.add(batch("<b>Jam</b>", -1));
        for (int i = 0; i < 6; i++) many.add(batch("P" + i, 3));
        String html = ExpiringStockNotifier.itemsHtml(many);
        assertThat(html).contains("&lt;b&gt;Jam").contains("Expired Dec 24").contains("and 2 more").doesNotContain("<b>Jam");
    }
}
