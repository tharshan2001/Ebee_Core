package com.ebee.report.service;

import com.ebee.customer.repository.CustomerRepository;
import com.ebee.order.repository.OrderRepository;
import com.ebee.report.dto.CustomerByDistrictReport;
import com.ebee.report.dto.CustomerSummaryReport;
import com.ebee.report.dto.PeriodRange;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import com.ebee.common.util.DateUtils;
import com.ebee.common.util.NumberUtils;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CustomerReportService {

    private final CustomerRepository customerRepository;
    private final OrderRepository orderRepository;

    public CustomerSummaryReport getSummary(PeriodRange range) {
        LocalDateTime start = DateUtils.toStartDateTime(range.startDate());
        LocalDateTime end = DateUtils.toEndDateTime(range.endDate());

        long totalCustomers = customerRepository.count();
        long newCustomers = customerRepository.countNewCustomersSince(start, end);
        // Everything below is about the chosen period and counts only orders that were really sold.
        long orderingCustomers = orderRepository.countOrderingCustomers(start, end);
        long repeatCustomers = orderRepository.findRepeatCustomerIds(start, end).size();

        double repeatRate = orderingCustomers > 0
                ? (double) repeatCustomers / orderingCustomers * 100
                : 0.0;

        return CustomerSummaryReport.builder()
                .totalCustomers(totalCustomers)
                .newCustomersThisPeriod(newCustomers)
                .activeCustomers(orderingCustomers)
                .repeatOrderCount(repeatCustomers)
                .repeatRate(Math.round(repeatRate * 100.0) / 100.0)
                .period(range)
                .build();
    }

    public List<CustomerByDistrictReport> getByDistrict() {
        List<Object[]> results = customerRepository.findCustomerDistrictDistribution();
        List<CustomerByDistrictReport> list = new ArrayList<>();
        for (Object[] row : results) {
            String district = row[0] instanceof Enum<?> e ? e.name() : (row[0] != null ? row[0].toString() : "Unknown");
            list.add(CustomerByDistrictReport.builder()
                    .district(district)
                    .customerCount(NumberUtils.toLong(row[1]))
                    .build());
        }
        return list;
    }

}
