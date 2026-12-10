package com.ebee.report.service;

import com.ebee.delivery.repository.DeliveryRepository;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.report.dto.DriverPerformanceReport;
import com.ebee.report.dto.DriverSummaryReport;
import com.ebee.report.dto.PeriodRange;
import com.ebee.delivery.service.DriverDeliveryTally;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import com.ebee.common.util.DateUtils;
import com.ebee.common.util.NumberUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DriverReportService {

    private final DriverRepository driverRepository;
    private final DeliveryRepository deliveryRepository;
    private final DriverDeliveryTally driverTally;

    public DriverSummaryReport getSummary() {
        List<Driver> all = driverRepository.findAll();
        long active = all.stream().filter(d -> Boolean.TRUE.equals(d.getIsActive())).count();
        long suspended = all.stream().filter(d -> d.getAvailability() == DriverAvailability.SUSPENDED).count();
        long offline = all.stream().filter(d -> d.getAvailability() == DriverAvailability.OFFLINE).count();
        long onTrip = all.stream().filter(d -> d.getAvailability() == DriverAvailability.ON_TRIP).count();

        return DriverSummaryReport.builder()
                .totalDrivers((long) all.size())
                .activeCount(active)
                .suspendedCount(suspended)
                .offlineCount(offline)
                .onTripCount(onTrip)
                .build();
    }

    public List<DriverPerformanceReport> getPerformance(PeriodRange range) {
        LocalDateTime start = DateUtils.toStartDateTime(range.startDate());
        LocalDateTime end = DateUtils.toEndDateTime(range.endDate());

        return driverTally.byDriver(start, end).stream()
                .map(row -> DriverPerformanceReport.builder()
                        .driverId(row.driverUserId())
                        .driverName(row.name() != null ? row.name() : "")
                        .deliveriesAssigned(row.total())
                        .deliveriesCompleted(row.success())
                        .deliveriesFailed(row.failed())
                        .successRate(row.successRate())
                        .build())
                .toList();
    }

}
