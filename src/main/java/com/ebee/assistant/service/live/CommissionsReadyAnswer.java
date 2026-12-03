package com.ebee.assistant.service.live;

import com.ebee.assistant.dto.AssistantReply;
import com.ebee.commission.dto.CommissionResponse;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.service.CommissionQueryService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Component
public class CommissionsReadyAnswer implements LiveAnswer {

    private final CommissionQueryService commissionQueryService;

    public CommissionsReadyAnswer(CommissionQueryService commissionQueryService) {
        this.commissionQueryService = commissionQueryService;
    }

    @Override
    public String id() {
        return "data-commissions-ready";
    }

    @Override
    public Result answer(String question) {
        List<CommissionResponse> ready = commissionQueryService.getCommissionsByStatus(CommissionStatus.PROCESSING);
        if (ready.isEmpty()) {
            return Result.of("No commission is ready to pay.");
        }
        Map<String, BigDecimal> byAgent = ready.stream().collect(Collectors.groupingBy(
                c -> Objects.toString(c.getAgentName(), c.getAgentCode()), LinkedHashMap::new,
                Collectors.reducing(BigDecimal.ZERO, CommissionResponse::getCommissionAmount, BigDecimal::add)));
        BigDecimal total = byAgent.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        List<AssistantReply.Row> rows = byAgent.entrySet().stream()
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed())
                .limit(Formats.MAX_ROWS)
                .map(e -> new AssistantReply.Row(e.getKey(), null, Formats.money(e.getValue()), null))
                .toList();
        return new Result(Formats.money(total) + " is ready to pay to "
                + Formats.count(byAgent.size(), "agent", "agents") + "."
                + Formats.showing(List.copyOf(byAgent.keySet())), rows);
    }
}
