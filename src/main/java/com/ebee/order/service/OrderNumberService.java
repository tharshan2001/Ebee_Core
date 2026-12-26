package com.ebee.order.service;

import com.ebee.common.enums.District;
import com.ebee.order.enums.OrderSource;
import com.ebee.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Service
@RequiredArgsConstructor
public class OrderNumberService {

    private final OrderRepository orderRepository;

    /**
     * The next number for the district and day. Orders for the same ones queue here until the order ahead
     * is saved, so two placed at once never get the same number. Must run inside the order's transaction.
     */
    public String generateOrderNumber(District district, OrderSource source) {
        String datePart = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String type = source == OrderSource.DIRECT ? "D" : "A";
        String prefix = district.name() + "-" + type;
        orderRepository.lockNumbering(prefix + "-" + datePart);
        String maxOrderNumber = orderRepository.findMaxOrderNumberByPattern(prefix + "-" + datePart + "-%");
        int nextSeq = 1;
        if (maxOrderNumber != null) {
            String[] parts = maxOrderNumber.split("-");
            nextSeq = Integer.parseInt(parts[parts.length - 1]) + 1;
        }
        return String.format("%s-%s-%03d", prefix, datePart, nextSeq);
    }
}
