package com.ebee.inventory.service;

import com.ebee.inventory.dto.ExpiringStockResponse;
import com.ebee.notification.NotificationPort;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.ebee.user.enums.RoleType.ADMIN;
import static com.ebee.user.enums.RoleType.SUPER_ADMIN;

/** Every Monday morning, tells the admins which stock expires in the next two weeks. */
@Service
public class ExpiringStockNotifier {

    static final int DAYS = 14;
    static final int SHOWN = 5;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US);

    private final InventoryService inventoryService;
    private final NotificationPort notificationPort;
    private final UserRepository userRepository;

    public ExpiringStockNotifier(InventoryService inventoryService, NotificationPort notificationPort,
                                 UserRepository userRepository) {
        this.inventoryService = inventoryService;
        this.notificationPort = notificationPort;
        this.userRepository = userRepository;
    }

    @Scheduled(cron = "0 0 8 * * MON")
    @SchedulerLock(name = "expiringStockNotice", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void sendWeeklyNotice() {
        List<ExpiringStockResponse> all = inventoryService.expiringStock(DAYS, null);
        List<ExpiringStockResponse> batches = all.stream().filter(b -> b.daysLeft() >= 0)
                .sorted(Comparator.comparing(ExpiringStockResponse::expiryDate)).toList();
        if (batches.isEmpty()) {
            return;
        }
        long expired = all.size() - batches.size();
        Map<String, String> p = new HashMap<>();
        p.put("count", String.valueOf(batches.size()));
        p.put("days", String.valueOf(DAYS));
        p.put("itemsHtml", itemsHtml(batches));
        p.put("expiredNote", expired == 0 ? "" : expired + (expired == 1 ? " more has" : " more have") + " already expired.");
        String subject = batches.size() == 1 ? "1 item expires soon" : batches.size() + " items expire soon";
        for (User admin : userRepository.findByRoleIn(List.of(ADMIN, SUPER_ADMIN))) {
            notificationPort.notifyUser(admin, subject, "expiring-stock", p, Set.of("itemsHtml"));
        }
    }

    static String itemsHtml(List<ExpiringStockResponse> batches) {
        StringBuilder rows = new StringBuilder();
        for (ExpiringStockResponse b : batches.stream().limit(SHOWN).toList()) {
            rows.append("<tr><td class=\"mut\" style=\"padding:9px 0;border-bottom:1px solid #e6e7eb;font-size:14px;color:#5f5f66;\">")
                    .append(HtmlUtils.htmlEscape(b.productName()))
                    .append("</td><td align=\"right\" class=\"tx\" style=\"padding:9px 0;border-bottom:1px solid #e6e7eb;font-size:14.5px;font-weight:600;\">")
                    .append(b.daysLeft() < 0 ? "Expired " : "").append(DAY.format(b.expiryDate()))
                    .append("</td></tr>");
        }
        if (batches.size() > SHOWN) {
            rows.append("<tr><td colspan=\"2\" class=\"mut\" style=\"padding:9px 0;font-size:14px;color:#5f5f66;\">and ")
                    .append(batches.size() - SHOWN).append(" more</td></tr>");
        }
        return rows.toString();
    }
}
