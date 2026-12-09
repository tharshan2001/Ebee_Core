package com.ebee.inventory.service;

import com.ebee.alert.enums.AlertType;
import com.ebee.common.bulk.BulkRun;
import com.ebee.inventory.entity.Inventory;
import com.ebee.notification.NotificationPort;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.ebee.user.enums.RoleType.ADMIN;
import static com.ebee.user.enums.RoleType.SUPER_ADMIN;

@Service
@RequiredArgsConstructor
public class InventoryAlertService {

    private final NotificationPort notificationPort;
    private final UserRepository userRepository;

    public void checkAndNotify(Inventory inventory) {
        if (inventory.getReorderLevel() == null) {
            return;
        }
        if (inventory.getQuantity().compareTo(inventory.getReorderLevel()) > 0) {
            return;
        }
        String productName = inventory.getProduct().getName();
        if (BulkRun.active()) {
            // Told once, with the rest, when the bulk run ends.
            BulkRun.lowStock(inventory.getId(), productName);
            return;
        }
        String subject = "Low Stock Alert – " + productName;
        Map<String, String> p = new HashMap<>();
        p.put("productName", productName);
        p.put("currentQty", plain(inventory.getQuantity()));
        p.put("reorderLevel", plain(inventory.getReorderLevel()));
        List<User> admins = userRepository.findByRoleIn(List.of(ADMIN, SUPER_ADMIN));
        for (User admin : admins) {
            notificationPort.notifyUser(admin, subject, "low-stock-alert", p, Set.of());
            notificationPort.createInternalAlert(admin, subject,
                    "Stock for %s is below reorder level. Current: %s, Reorder Level: %s".formatted(
                            productName, plain(inventory.getQuantity()), plain(inventory.getReorderLevel())),
                    AlertType.LOW_STOCK, inventory.getId(), "inventory");
        }
    }

    /** One message for a whole bulk run, instead of one per product. */
    public void notifyLowStockSummary(Map<UUID, String> products) {
        if (products.isEmpty()) {
            return;
        }
        List<String> names = products.values().stream().sorted().toList();
        String shown = String.join(", ", names.stream().limit(10).toList()) + (names.size() > 10 ? " and " + (names.size() - 10) + " more" : "");
        String subject = "Low Stock Alert \u2013 " + names.size() + (names.size() == 1 ? " product" : " products");
        String message = names.size() + (names.size() == 1 ? " product is" : " products are")
                + " at or below the reorder level after the import: " + shown + ".";
        for (User admin : userRepository.findByRoleIn(List.of(ADMIN, SUPER_ADMIN))) {
            notificationPort.notifyUser(admin, subject, message);
            notificationPort.createInternalAlert(admin, subject, message, AlertType.LOW_STOCK, null, "inventory");
        }
    }

    /** 12.500 shows as 12.5 and 10 as 10, never as 1E+1. */
    private static String plain(java.math.BigDecimal n) {
        return n.signum() == 0 ? "0" : n.stripTrailingZeros().toPlainString();
    }
}
