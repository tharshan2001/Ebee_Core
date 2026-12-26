package com.ebee.expense.mapper;

import com.ebee.expense.dto.ExpenseResponse;
import com.ebee.expense.entity.Expense;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

@Mapper(componentModel = "spring")
public interface ExpenseMapper {

    @Mapping(target = "createdById", source = "createdBy.id")
    @Mapping(target = "createdByEmail", source = "createdBy.email")
    @Mapping(target = "createdByName", expression = "java(expense.getCreatedBy().getFirstName() + \" \" + expense.getCreatedBy().getLastName())")
    @Mapping(target = "driverId", source = "driver.id")
    @Mapping(target = "driverName", expression = "java(expense.getDriver() != null ? expense.getDriver().getUser().getFirstName() + \" \" + expense.getDriver().getUser().getLastName() : null)")
    @Mapping(target = "approvedById", source = "approvedBy.id")
    @Mapping(target = "approvedByName", expression = "java(expense.getApprovedBy() != null ? expense.getApprovedBy().getFirstName() + \" \" + expense.getApprovedBy().getLastName() : null)")
    @Mapping(target = "orderId", expression = "java(expense.getOrder() != null ? expense.getOrder().getId() : null)")
    @Mapping(target = "orderNumber", expression = "java(expense.getOrder() != null ? expense.getOrder().getOrderNumber() : null)")
    @Mapping(target = "orderStatus", expression = "java(expense.getOrder() != null ? expense.getOrder().getStatus().name() : null)")
    @Mapping(target = "customerName", expression = "java(customerName(expense))")
    @Mapping(target = "orderTotal", expression = "java(expense.getOrder() != null ? expense.getOrder().getTotalAmount() : null)")
    @Mapping(target = "orderPaid", expression = "java(expense.getOrder() != null ? expense.getOrder().getPaidAmount().subtract(expense.getOrder().getBillDiscount()) : null)")
    @Mapping(target = "orderDiscount", expression = "java(expense.getOrder() != null ? expense.getOrder().getBillDiscount() : null)")
    @Mapping(target = "orderOutstanding", expression = "java(expense.getOrder() != null ? expense.getOrder().getOutstandingBalance() : null)")
    @Mapping(target = "discountNote", expression = "java(discountNote(expense))")
    @Mapping(target = "discountLeft", ignore = true)
    @Mapping(target = "tripId", expression = "java(expense.getTrip() != null ? expense.getTrip().getId() : null)")
    @Mapping(target = "tripName", expression = "java(expense.getTrip() != null ? expense.getTrip().getName() : null)")
    @Mapping(target = "distanceKm", source = "distanceKm")
    ExpenseResponse toResponse(Expense expense);

    List<ExpenseResponse> toResponseList(List<Expense> expenses);

    default String customerName(Expense expense) {
        var customer = expense.getOrder() != null ? expense.getOrder().getCustomer() : null;
        return customer == null ? null
                : java.util.stream.Stream.of(customer.getFirstName(), customer.getLastName())
                        .filter(n -> n != null && !n.isBlank()).collect(java.util.stream.Collectors.joining(" "));
    }

    /** The description without its "Discount on ORDER: " start, which the order number already says. */
    default String discountNote(Expense expense) {
        if (expense.getOrder() == null || expense.getDescription() == null) {
            return null;
        }
        String start = expense.getOrder().getOrderNumber() + ": ";
        int at = expense.getDescription().indexOf(start);
        return at < 0 ? expense.getDescription() : expense.getDescription().substring(at + start.length());
    }
}
