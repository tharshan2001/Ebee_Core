package com.ebee.assistant.service.live;

import com.ebee.assistant.dto.AssistantReply;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.service.OrderService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Component
public class OrderLookupAnswer implements LiveAnswer {

    public static final String ID = "data-order";

    private final OrderService orderService;

    public OrderLookupAnswer(OrderService orderService) {
        this.orderService = orderService;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Result answer(String question) {
        Optional<String> number = Identifiers.orderNumber(question);
        if (number.isEmpty()) {
            return Result.of("Type the full order number, as it appears on the Orders page.");
        }
        OrderResponse order = orderService.getOrderByOrderNumber(number.get());
        String status = String.valueOf(order.getStatus()).toLowerCase(Locale.ROOT).replace('_', ' ');
        return new Result("Order " + order.getOrderNumber() + " is " + status + ". Total "
                + Formats.money(order.getTotalAmount()) + ", still to pay "
                + Formats.money(order.getOutstandingBalance()) + ".",
                List.of(new AssistantReply.Row(order.getOrderNumber(), order.getCustomerName(),
                        Formats.money(order.getTotalAmount()), "/orders/" + order.getId())));
    }
}
