package com.ebee.delivery.service;

import com.ebee.delivery.repository.DeliveryFailureRepository;
import com.ebee.delivery.repository.DeliveryRepository;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Deliveries per driver for the reports: successes and work in hand come from the orders the
 * driver holds, failures from the recorded attempts, which survive a retry or cancellation.
 */
@Component
public class DriverDeliveryTally {

    public record Row(UUID driverUserId, String name, long total, long success, long failed) {
        public double successRate() {
            return DriverDeliveryTally.successRate(success, failed);
        }
    }

    private final DeliveryRepository deliveryRepository;
    private final DeliveryFailureRepository failureRepository;

    public DriverDeliveryTally(DeliveryRepository deliveryRepository, DeliveryFailureRepository failureRepository) {
        this.deliveryRepository = deliveryRepository;
        this.failureRepository = failureRepository;
    }

    public List<Row> byDriver(LocalDateTime start, LocalDateTime end) {
        Map<UUID, Row> rows = new LinkedHashMap<>();
        for (Object[] r : deliveryRepository.findDeliveryStatsByDriver(start, end)) {
            rows.put((UUID) r[0], new Row((UUID) r[0], (String) r[1], number(r[2]), number(r[3]), 0));
        }
        for (Object[] r : failureRepository.countByDriver(start, end)) {
            long failed = number(r[2]);
            rows.merge((UUID) r[0], new Row((UUID) r[0], (String) r[1], failed, 0, failed),
                    (held, added) -> new Row(held.driverUserId(), held.name(), held.total() + failed,
                            held.success(), failed));
        }
        return List.copyOf(rows.values());
    }

    /** Delivered out of what is finished. A parcel still out has neither succeeded nor failed. */
    public static double successRate(long success, long failed) {
        long finished = success + failed;
        return finished > 0 ? Math.round((double) success / finished * 10000) / 100.0 : 0.0;
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0;
    }
}
