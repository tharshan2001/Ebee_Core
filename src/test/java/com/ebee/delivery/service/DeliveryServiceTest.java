package com.ebee.delivery.service;

import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.enums.District;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.commission.service.CommissionLifecycleService;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.delivery.dto.DeliveryResponse;
import com.ebee.delivery.dto.DeliveryStatusUpdateRequest;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.delivery.repository.DeliveryRepository;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.inventory.service.InventoryService;
import com.ebee.notification.NotificationPort;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.OrderItem;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.repository.OrderRepository;
import com.ebee.product.entity.Product;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DeliveryServiceTest {

    @Mock private DeliveryRepository deliveryRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private UserRepository userRepository;
    @Mock private DriverRepository driverRepository;
    @Mock private SecurityService securityService;
    @Mock private NotificationPort notificationPort;
    @Mock private com.ebee.notification.DriverNotifier pushNotifier;
    @Mock private InventoryService inventoryService;
    @Mock private CommissionLifecycleService commissionLifecycleService;
    @Mock private com.ebee.order.service.OrderPaymentService orderPaymentService;
    @Mock private AuditLogService auditLogService;
    @Mock private DeliveryStateTransition deliveryStateTransition;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private com.ebee.accounting.service.LedgerService ledgerService;
    @Mock private com.ebee.customer.service.CustomerService customerService;

    @InjectMocks private DeliveryService deliveryService;

    private UUID orderId;
    private UUID driverUserId;
    private Order order;
    private Customer customer;
    private User driverUser;
    private Driver driverProfile;
    private Product product;

    @BeforeEach
    void setUp() {
        org.springframework.test.util.ReflectionTestUtils.setField(deliveryService, "orderSettlementService",
                new com.ebee.order.service.OrderSettlementService(inventoryService, ledgerService, customerService, securityService, org.mockito.Mockito.mock(com.ebee.tax.service.VatService.class), org.mockito.Mockito.mock(com.ebee.finance.service.MoneyAccountService.class), org.mockito.Mockito.mock(com.ebee.order.repository.OrderItemLotRepository.class), org.mockito.Mockito.mock(com.ebee.order.repository.OrderReturnRepository.class), org.mockito.Mockito.mock(com.ebee.order.service.BillDiscounts.class), org.mockito.Mockito.mock(com.ebee.accounting.service.ProfitCorrectionService.class)));
        orderId = UUID.randomUUID();
        driverUserId = UUID.randomUUID();

        Address address = Address.builder()
                .id(UUID.randomUUID())
                .district(District.JF)
                .build();

        customer = Customer.builder()
                .id(UUID.randomUUID())
                .firstName("John")
                .lastName("Doe")
                .phoneNumber("0771234567")
                .address(address)
                .customerCode("CU-123456")
                .build();

        driverUser = User.builder()
                .id(driverUserId)
                .email("driver@ebee.com")
                .firstName("Driver")
                .lastName("User")
                .role(RoleType.DRIVER)
                .build();

        driverProfile = Driver.builder()
                .id(UUID.randomUUID())
                .user(driverUser)
                .availability(DriverAvailability.AVAILABLE)
                .build();

        product = Product.builder()
                .id(UUID.randomUUID())
                .name("Test Product")
                .itemCode("PROD-001")
                .price(new BigDecimal("1000.00"))
                .isActive(true)
                .build();

        order = Order.builder()
                .id(orderId)
                .orderNumber("JF-A-20250614-001")
                .customer(customer)
                .status(OrderStatus.SHIPPED)
                .deliveryStatus(DeliveryStatus.PENDING)
                .totalAmount(new BigDecimal("1000.00"))
                .items(List.of(
                        OrderItem.builder()
                                .id(UUID.randomUUID())
                                .product(product)
                                .quantity(BigDecimal.valueOf(1))
                                .unitPrice(new BigDecimal("1000.00"))
                                .subtotal(new BigDecimal("1000.00"))
                                .build()
                ))
                .build();
    }

    @Test
    void updateDeliveryStatus_driverCanUpdateOwnDelivery() {
        order.setDeliveryAssignedTo(driverUser);
        order.setDeliveryStatus(DeliveryStatus.ASSIGNED);
        DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
        request.setStatus(DeliveryStatus.PICKED_UP);

        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));
        when(securityService.isAdmin()).thenReturn(false);
        when(securityService.getCurrentUserId()).thenReturn(driverUserId);
        when(deliveryStateTransition.transition(order, DeliveryStatus.PICKED_UP, null, false))
                .thenReturn(new DeliveryStateTransition.TransitionResult(false, false, DeliveryStatus.ASSIGNED));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var result = deliveryService.updateDeliveryStatus(orderId, request);

        assertThat(result).isNotNull();
        verify(auditLogService).record(eq(AuditAction.DELIVERY_STATUS_CHANGE), eq("Order"), eq(orderId), anyString());
    }

    @Test
    void updateDeliveryStatus_driverCannotUpdateOthersDelivery_throws() {
        User otherDriver = User.builder().id(UUID.randomUUID()).role(RoleType.DRIVER).build();
        order.setDeliveryAssignedTo(otherDriver);
        order.setDeliveryStatus(DeliveryStatus.ASSIGNED);
        DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
        request.setStatus(DeliveryStatus.PICKED_UP);

        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));
        when(securityService.isAdmin()).thenReturn(false);
        when(securityService.getCurrentUserId()).thenReturn(driverUserId);

        assertThatThrownBy(() -> deliveryService.updateDeliveryStatus(orderId, request))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("You can only update deliveries assigned to you");
    }

    @Test
    void updateDeliveryStatus_driverCannotMarkOwnDeliveryDelivered_withoutProof() {
        order.setDeliveryAssignedTo(User.builder().id(driverUserId).role(RoleType.DRIVER).build());
        order.setDeliveryStatus(DeliveryStatus.IN_TRANSIT);
        DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
        request.setStatus(DeliveryStatus.DELIVERED);

        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));
        when(securityService.isAdmin()).thenReturn(false);
        when(securityService.getCurrentUserId()).thenReturn(driverUserId);

        assertThatThrownBy(() -> deliveryService.updateDeliveryStatus(orderId, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("photo and the customer's signature");
        assertThat(order.getDeliveryStatus()).isEqualTo(DeliveryStatus.IN_TRANSIT);
    }

    @Test
    void updateDeliveryStatus_delivered_approvesCommission() {
        order.setDeliveryStatus(DeliveryStatus.IN_TRANSIT);
        DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
        request.setStatus(DeliveryStatus.DELIVERED);

        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));
        when(securityService.isAdmin()).thenReturn(true);
        when(deliveryStateTransition.transition(order, DeliveryStatus.DELIVERED, null, true))
                .thenReturn(new DeliveryStateTransition.TransitionResult(true, false, DeliveryStatus.IN_TRANSIT));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        deliveryService.updateDeliveryStatus(orderId, request);

        verify(commissionLifecycleService).approveCommissionForOrder(orderId);
    }

    @Test
    void updateDeliveryStatus_permanentlyFailed_returnsStock() {
        order.setDeliveryStatus(DeliveryStatus.FAILED);
        DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
        request.setStatus(DeliveryStatus.FAILED_PERMANENT);
        request.setReason("Customer unreachable");

        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));
        when(securityService.isAdmin()).thenReturn(true);
        when(deliveryStateTransition.transition(order, DeliveryStatus.FAILED_PERMANENT, "Customer unreachable", true))
                .thenReturn(new DeliveryStateTransition.TransitionResult(false, true, DeliveryStatus.FAILED));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        deliveryService.updateDeliveryStatus(orderId, request);

        verify(inventoryService).returnStock(
                any(), eq(java.util.List.of(product.getId())), eq(java.util.List.of(BigDecimal.valueOf(1))), anyList(), anyList(), anyList());
        verify(commissionLifecycleService).cancelCommissionForOrder(orderId);
        // The cancelled order's invoice is reversed.
        verify(ledgerService).recordCustomerCreditNote(eq(customer.getId()), eq(orderId), any(), anyString(), any());
    }

    @Test
    void updateDeliveryStatus_permanentlyFailed_paidOrder_requiresRefundChoice() {
        order.setDeliveryStatus(DeliveryStatus.FAILED);
        order.setPaidAmount(new java.math.BigDecimal("1000.00"));
        DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
        request.setStatus(DeliveryStatus.FAILED_PERMANENT);

        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));
        when(securityService.isAdmin()).thenReturn(true);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> deliveryService.updateDeliveryStatus(orderId, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("refundChoice");
        verify(deliveryStateTransition, never()).transition(any(), any(), any(), anyBoolean());
    }

    @Test
    void updateDeliveryStatus_permanentlyFailed_paidOrder_refundsPaidAmount() {
        order.setDeliveryStatus(DeliveryStatus.FAILED);
        order.setPaidAmount(new java.math.BigDecimal("1000.00"));
        DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
        request.setStatus(DeliveryStatus.FAILED_PERMANENT);
        request.setRefundChoice(com.ebee.order.enums.RefundChoice.REFUND);

        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));
        when(securityService.isAdmin()).thenReturn(true);
        when(deliveryStateTransition.transition(eq(order), eq(DeliveryStatus.FAILED_PERMANENT), any(), eq(true)))
                .thenReturn(new DeliveryStateTransition.TransitionResult(false, true, DeliveryStatus.FAILED));
        when(orderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        deliveryService.updateDeliveryStatus(orderId, request);

        verify(ledgerService).recordCustomerRefund(eq(customer.getId()), eq(orderId),
                argThat(a -> a.compareTo(new java.math.BigDecimal("1000.00")) == 0), anyString(), any());
        org.assertj.core.api.Assertions.assertThat(order.getPaidAmount()).isZero();
    }

    @Test
    void getDeliveries_filterByStatus() {
        when(deliveryRepository.findByDeliveryStatus(DeliveryStatus.PENDING)).thenReturn(List.of(order));

        var results = deliveryService.getDeliveries(DeliveryStatus.PENDING, null, null);

        assertThat(results).hasSize(1);
        verify(deliveryRepository).findByDeliveryStatus(DeliveryStatus.PENDING);
    }

    @Test
    void getMyDeliveries_success() {
        when(securityService.getCurrentUserId()).thenReturn(driverUserId);
        when(driverRepository.existsByUserId(driverUserId)).thenReturn(true);
        when(deliveryRepository.findByDeliveryAssignedToIdAndActiveStatuses(eq(driverUserId), anyList())).thenReturn(List.of(order));

        var results = deliveryService.getMyDeliveries();

        assertThat(results).hasSize(1);
    }

    @Test
    void getDeliveryDetail_success() {
        when(securityService.isAdmin()).thenReturn(true);
        order.setDeliveryStatus(DeliveryStatus.ASSIGNED);
        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));

        var result = deliveryService.getDeliveryDetail(orderId);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData()).isNotNull();
        assertThat(result.getData().getOrderId()).isEqualTo(orderId);
    }

    @Test
    void getDeliveryDetail_noDelivery_returnsFail() {
        order.setDeliveryStatus(null);
        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));

        var result = deliveryService.getDeliveryDetail(orderId);

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getMessage()).contains("Delivery");
    }
}
