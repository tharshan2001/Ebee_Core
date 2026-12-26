package com.ebee.order.service;

import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.customer.service.CustomerService;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.Payment;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.mapper.OrderMapper;
import com.ebee.order.repository.OrderRepository;
import com.ebee.order.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderPaymentServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private CustomerRepository customerRepository;
    @Mock private OrderMapper orderMapper;
    @Mock private AuditLogService auditLogService;
    @Mock private SecurityService securityService;
    @Mock private com.ebee.accounting.service.LedgerService ledgerService;

    @org.mockito.Mock private com.ebee.finance.service.MoneyAccountService moneyAccountService;
    @Mock private com.ebee.accounting.service.AccountingPeriodService accountingPeriodService;
    @InjectMocks private OrderPaymentService orderPaymentService;

    @Captor private ArgumentCaptor<Order> orderCaptor;


    private Customer customer;

    private Order unpaidOrder(BigDecimal totalAmount, PaymentMethod paymentMethod) {
        customer = Customer.builder()
                .id(UUID.randomUUID())
                .outstandingBalance(BigDecimal.ZERO)
                .creditLimit(BigDecimal.ZERO)
                .customerCode("CU-123456")
                .build();

        return Order.builder()
                .id(UUID.randomUUID())
                .customer(customer)
                .totalAmount(totalAmount)
                .paymentMethod(paymentMethod)
                .paymentStatus(PaymentStatus.UNPAID)
                .paidAmount(BigDecimal.ZERO)
                .outstandingBalance(totalAmount)
                .build();
    }

    @org.junit.jupiter.api.BeforeEach
    void actAsAdmin() {
        org.mockito.Mockito.lenient().when(securityService.isAdmin()).thenReturn(true);
    }

    @Test
    void collectCashOnDelivery_takesTheOutstandingAmountAsCash_evenForADriver() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.COD);
        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderMapper.toResponse(any())).thenReturn(new OrderResponse());
        when(ledgerService.getCustomerBalance(customer.getId())).thenReturn(BigDecimal.ZERO);
        when(securityService.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(securityService.getCurrentUserEmail()).thenReturn("driver@ebee.lk");

        orderPaymentService.collectCashOnDelivery(order.getId());

        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(order.getPaidAmount()).isEqualByComparingTo("2000.00");
        verify(ledgerService).recordCustomerPayment(eq(customer.getId()), any(), eq(new BigDecimal("2000.00")), anyString(), any());
        verify(moneyAccountService).recordMovement(any(), eq(new BigDecimal("2000.00")), eq("CASH"), any(), any(), eq("PAYMENT"), any(), anyString());
    }

    @Test
    void collectCashOnDelivery_onlyTakesWhatIsStillOwed() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.COD);
        order.setPaidAmount(new BigDecimal("500.00"));
        order.setOutstandingBalance(new BigDecimal("1500.00"));
        order.setPaymentStatus(PaymentStatus.PARTIALLY_PAID);
        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderMapper.toResponse(any())).thenReturn(new OrderResponse());
        when(ledgerService.getCustomerBalance(customer.getId())).thenReturn(BigDecimal.ZERO);
        when(securityService.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(securityService.getCurrentUserEmail()).thenReturn("driver@ebee.lk");

        orderPaymentService.collectCashOnDelivery(order.getId());

        verify(ledgerService).recordCustomerPayment(any(), any(), eq(new BigDecimal("1500.00")), anyString(), any());
        assertThat(order.getPaidAmount()).isEqualByComparingTo("2000.00");
    }

    @Test
    void collectCashOnDelivery_doesNothingWhenAlreadyPaidOrNotCod() {
        Order paid = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.COD);
        paid.setPaymentStatus(PaymentStatus.PAID);
        paid.setOutstandingBalance(BigDecimal.ZERO);
        when(orderRepository.findByIdForUpdateWithDetails(paid.getId())).thenReturn(Optional.of(paid));
        orderPaymentService.collectCashOnDelivery(paid.getId());

        Order bank = unpaidOrder(new BigDecimal("900.00"), PaymentMethod.BANK_TRANSFER);
        when(orderRepository.findByIdForUpdateWithDetails(bank.getId())).thenReturn(Optional.of(bank));
        orderPaymentService.collectCashOnDelivery(bank.getId());

        verifyNoInteractions(ledgerService, moneyAccountService, paymentRepository);
    }

    @Test
    void collectCashOnDelivery_leavesThePaymentForAnAdminWhenTheMonthIsClosed() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.COD);
        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));
        when(accountingPeriodService.isCurrentPeriodBlocked()).thenReturn(true);

        orderPaymentService.collectCashOnDelivery(order.getId());

        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        verifyNoInteractions(ledgerService, moneyAccountService, paymentRepository);
    }

    @Test
    void recordPayment_onUnpaidOrder_marksAsPaid() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.COD);

        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderMapper.toResponse(any())).thenReturn(new OrderResponse());
        when(ledgerService.getCustomerBalance(customer.getId())).thenReturn(BigDecimal.ZERO);
        when(securityService.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(securityService.getCurrentUserEmail()).thenReturn("test@ebee.lk");

        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("2000.00"), PaymentMethod.CASH, null, null);
        orderPaymentService.recordPayment(order.getId(), request);

        verify(orderRepository).save(orderCaptor.capture());
        Order saved = orderCaptor.getValue();

        assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(saved.getPaidAmount()).isEqualByComparingTo(new BigDecimal("2000.00"));
        assertThat(saved.getOutstandingBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        // The order keeps its original method; the payment row records CASH.
        assertThat(saved.getPaymentMethod()).isEqualTo(PaymentMethod.COD);
        assertThat(saved.getPaidAt()).isNotNull();

        verify(auditLogService).record(eq(AuditAction.UPDATE), eq("Order"), eq(order.getId()), anyString());
    }

    @Test
    void recordPayment_partialPaymentOnUnpaidOrder_setsPartiallyPaid() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.COD);

        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderMapper.toResponse(any())).thenReturn(new OrderResponse());
        when(ledgerService.getCustomerBalance(customer.getId())).thenReturn(new BigDecimal("1200.00"));
        when(securityService.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(securityService.getCurrentUserEmail()).thenReturn("test@ebee.lk");

        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("800.00"), PaymentMethod.CASH, null, null);
        orderPaymentService.recordPayment(order.getId(), request);

        verify(orderRepository).save(orderCaptor.capture());
        Order saved = orderCaptor.getValue();

        assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.PARTIALLY_PAID);
        assertThat(saved.getPaidAmount()).isEqualByComparingTo(new BigDecimal("800.00"));
        assertThat(saved.getOutstandingBalance()).isEqualByComparingTo(new BigDecimal("1200.00"));
    }

    @Test
    void recordPayment_onCodOrder_syncsCustomerBalanceFromOrders() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.COD);

        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderMapper.toResponse(any())).thenReturn(new OrderResponse());
        when(ledgerService.getCustomerBalance(customer.getId())).thenReturn(new BigDecimal("1200.00"));
        when(securityService.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(securityService.getCurrentUserEmail()).thenReturn("test@ebee.lk");

        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("800.00"), PaymentMethod.CASH, null, null);
        orderPaymentService.recordPayment(order.getId(), request);

        assertThat(customer.getOutstandingBalance()).isEqualByComparingTo(new BigDecimal("1200.00"));
    }

    @Test
    void recordPayment_partialToFullOnPartiallyPaidCreditOrder_marksAsPaidAndReducesCustomerBalance() {
        customer = Customer.builder()
                .id(UUID.randomUUID())
                .outstandingBalance(new BigDecimal("1200.00"))
                .creditLimit(new BigDecimal("5000.00"))
                .customerCode("CU-654321")
                .build();

        Order order = Order.builder()
                .id(UUID.randomUUID())
                .customer(customer)
                .totalAmount(new BigDecimal("2000.00"))
                .paymentMethod(PaymentMethod.CREDIT)
                .paymentStatus(PaymentStatus.PARTIALLY_PAID)
                .paidAmount(new BigDecimal("800.00"))
                .outstandingBalance(new BigDecimal("1200.00"))
                .build();

        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderMapper.toResponse(any())).thenReturn(new OrderResponse());
        when(ledgerService.getCustomerBalance(customer.getId())).thenReturn(BigDecimal.ZERO);
        when(securityService.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(securityService.getCurrentUserEmail()).thenReturn("test@ebee.lk");

        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("1200.00"), PaymentMethod.CASH, null, null);
        orderPaymentService.recordPayment(order.getId(), request);

        verify(orderRepository).save(orderCaptor.capture());
        Order saved = orderCaptor.getValue();

        assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(saved.getPaidAmount()).isEqualByComparingTo(new BigDecimal("2000.00"));
        assertThat(saved.getOutstandingBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(customer.getOutstandingBalance()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void recordPayment_amountExceedsOutstandingBalance_throws() {
        Order order = unpaidOrder(new BigDecimal("500.00"), PaymentMethod.COD);

        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));

        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("600.00"), PaymentMethod.CASH, null, null);

        assertThatThrownBy(() -> orderPaymentService.recordPayment(order.getId(), request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceed outstanding balance");
    }

    @Test
    void recordPayment_onAlreadyPaidOrder_throws() {
        Order order = Order.builder()
                .id(UUID.randomUUID())
                .totalAmount(new BigDecimal("2000.00"))
                .paymentMethod(PaymentMethod.CASH)
                .paymentStatus(PaymentStatus.PAID)
                .paidAmount(new BigDecimal("2000.00"))
                .outstandingBalance(BigDecimal.ZERO)
                .build();

        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));

        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("500.00"), PaymentMethod.CASH, null, null);

        assertThatThrownBy(() -> orderPaymentService.recordPayment(order.getId(), request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already fully paid");
    }

    @Test
    void recordPayment_orderNotFound_throws() {
        UUID orderId = UUID.randomUUID();
        when(orderRepository.findByIdForUpdateWithDetails(orderId)).thenReturn(Optional.empty());

        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("500.00"), PaymentMethod.CASH, null, null);

        assertThatThrownBy(() -> orderPaymentService.recordPayment(orderId, request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Order not found");
    }

    @Test
    void recordPayment_recordsPaymentInLedger() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.COD);
        order.setOrderNumber("ORD-TEST-001");

        when(orderRepository.findByIdForUpdateWithDetails(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderMapper.toResponse(any())).thenReturn(new OrderResponse());
        when(ledgerService.getCustomerBalance(customer.getId())).thenReturn(BigDecimal.ZERO);
        when(securityService.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(securityService.getCurrentUserEmail()).thenReturn("test@ebee.lk");
        when(paymentRepository.save(any())).thenAnswer(invocation -> {
            Payment p = invocation.getArgument(0);
            if (p.getId() == null) {
                p.setId(UUID.randomUUID());
            }
            return p;
        });

        RecordPaymentRequest request = new RecordPaymentRequest(new BigDecimal("1000.00"), PaymentMethod.CASH, null, null);
        orderPaymentService.recordPayment(order.getId(), request);

        // The cash goes into the default account for CASH.
        verify(moneyAccountService).recordMovement(eq(com.ebee.finance.entity.AccountTransaction.Direction.IN),
                eq(new BigDecimal("1000.00")), eq("CASH"), isNull(),
                eq(com.ebee.finance.entity.AccountTransaction.Type.CUSTOMER_RECEIPT), eq("PAYMENT"), any(), anyString());

        verify(ledgerService).recordCustomerPayment(
                eq(customer.getId()),
                any(UUID.class),
                eq(new BigDecimal("1000.00")),
                contains("Payment for Order"),
                any(UUID.class)
        );
    }


    // ── Guards added with the ledger-rules fix ──────────────────────────

    @Test
    void initPayment_moreThanTotal_isRejected() {
        Order order = unpaidOrder(new BigDecimal("1000.00"), PaymentMethod.CASH);

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        orderPaymentService.initPayment(order, PaymentMethod.CASH, new BigDecimal("1500.00"), null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("more than the order total");
    }

    @Test
    void useAdvanceForOrder_moreThanOutstanding_isRejected() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.CREDIT);
        customer.setAdvanceBalance(new BigDecimal("10000.00"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        orderPaymentService.useAdvanceForOrder(order, new BigDecimal("10000.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceeds the order's outstanding balance");
        org.assertj.core.api.Assertions.assertThat(customer.getAdvanceBalance()).isEqualByComparingTo("10000.00");
    }

    @Test
    void useAdvanceForOrder_usesTheBalanceInTheDatabase_notTheStaleLoadedOne() {
        Order order = unpaidOrder(new BigDecimal("2000.00"), PaymentMethod.CREDIT);
        // Loaded with 1,500, but another order has since spent it: the locked read says 100.
        customer.setAdvanceBalance(new BigDecimal("1500.00"));
        org.mockito.Mockito.when(customerRepository.lockAdvanceBalance(customer.getId())).thenReturn(new BigDecimal("100.00"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        orderPaymentService.useAdvanceForOrder(order, new BigDecimal("1000.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Insufficient advance balance");
        org.assertj.core.api.Assertions.assertThat(customer.getAdvanceBalance()).isEqualByComparingTo("100.00");
    }
}
