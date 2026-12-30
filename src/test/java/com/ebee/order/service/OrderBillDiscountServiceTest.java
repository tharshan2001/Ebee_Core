package com.ebee.order.service;

import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.accounting.service.LedgerService;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.security.SecurityService;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.expense.entity.Expense;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.order.dto.GiveDiscountRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.Payment;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.mapper.OrderMapper;
import com.ebee.order.repository.OrderRepository;
import com.ebee.order.repository.PaymentRepository;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderBillDiscountServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private ExpenseRepository expenseRepository;
    @Mock private CustomerRepository customerRepository;
    @Mock private UserRepository userRepository;
    @Mock private LedgerService ledgerService;
    @Mock private AccountingPeriodService accountingPeriodService;
    @Mock private AuditLogService auditLogService;
    @Mock private SecurityService securityService;
    @Mock private OrderMapper orderMapper;
    @Mock private OrderPaymentService orderPaymentService;
    @InjectMocks private OrderDiscountService service;

    private final UUID orderId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private Order order;

    @BeforeEach
    void setUp() {
        Customer customer = new Customer();
        customer.setId(UUID.randomUUID());
        order = Order.builder().id(orderId).orderNumber("ORD-1").customer(customer)
                .totalAmount(new BigDecimal("48500")).paidAmount(new BigDecimal("30000"))
                .outstandingBalance(new BigDecimal("18500")).paymentStatus(PaymentStatus.PARTIALLY_PAID)
                .status(OrderStatus.SHIPPED).build();
        User admin = new User();
        admin.setId(userId);
        admin.setEmail("admin@example.com");
        when(orderRepository.findByIdForUpdateWithDetails(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));
        when(securityService.getCurrentUserId()).thenReturn(userId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(admin));
        when(expenseRepository.save(any(Expense.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void discount_lowersBalance_andBooksAnApprovedExpense() {
        service.giveDiscount(orderId, new GiveDiscountRequest(new BigDecimal("2000"), "Damaged carton"));

        assertThat(order.getOutstandingBalance()).isEqualByComparingTo("16500");
        assertThat(order.getPaidAmount()).isEqualByComparingTo("32000");
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PARTIALLY_PAID);

        ArgumentCaptor<Expense> expense = ArgumentCaptor.forClass(Expense.class);
        verify(expenseRepository).save(expense.capture());
        assertThat(expense.getValue().getCategory()).isEqualTo(ExpenseCategory.DISCOUNT);
        assertThat(expense.getValue().getStatus()).isEqualTo(ExpenseStatus.APPROVED);
        assertThat(expense.getValue().getOrder()).isSameAs(order);

        ArgumentCaptor<Payment> payment = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).saveAndFlush(payment.capture());
        assertThat(payment.getValue().getPaymentMethod()).isEqualTo(PaymentMethod.DISCOUNT);
        verify(ledgerService).recordCustomerPayment(any(), any(), any(), any(), any());
    }

    @Test
    void discount_forWholeBalance_marksPaid() {
        service.giveDiscount(orderId, new GiveDiscountRequest(new BigDecimal("18500"), "Settled"));

        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(order.getOutstandingBalance()).isEqualByComparingTo("0");
    }

    @Test
    void discount_moreThanBalance_isRefused() {
        assertThatThrownBy(() -> service.giveDiscount(orderId, new GiveDiscountRequest(new BigDecimal("18500.01"), "Too much")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("more than the balance");
        verify(expenseRepository, never()).save(any(Expense.class));
        verify(paymentRepository, never()).saveAndFlush(any(Payment.class));
    }

    @Test
    void discount_onPaidOrCancelledOrder_isRefused() {
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setOutstandingBalance(BigDecimal.ZERO);
        assertThatThrownBy(() -> service.giveDiscount(orderId, new GiveDiscountRequest(new BigDecimal("1"), "x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("nothing left to pay");

        order.setStatus(OrderStatus.CANCELLED);
        assertThatThrownBy(() -> service.giveDiscount(orderId, new GiveDiscountRequest(new BigDecimal("1"), "x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cancelled order");
    }
}
