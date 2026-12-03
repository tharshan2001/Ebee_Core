package com.ebee.assistant.service.live;

import com.ebee.report.dto.SalesSummaryReport;
import com.ebee.report.service.SalesReportService;
import com.ebee.report.util.PeriodUtils;
import org.springframework.stereotype.Component;

@Component
public class SalesAnswer implements LiveAnswer {

    private final SalesReportService salesReportService;

    public SalesAnswer(SalesReportService salesReportService) {
        this.salesReportService = salesReportService;
    }

    @Override
    public String id() {
        return "data-sales";
    }

    @Override
    public Result answer(String question) {
        String period = Identifiers.period(question);
        SalesSummaryReport sales = salesReportService.getSummary(PeriodUtils.resolve(period, null, null));
        long orders = sales.getTotalOrders() == null ? 0 : sales.getTotalOrders();
        return Result.of("Sales " + period.replace('_', ' ') + ": " + Formats.money(sales.getTotalRevenue())
                + " from " + orders + (orders == 1 ? " order" : " orders") + ", averaging "
                + Formats.money(sales.getAverageOrderValue()) + ".");
    }
}
