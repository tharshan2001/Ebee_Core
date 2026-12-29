package com.ebee.driver.service;

import com.ebee.audit.service.AuditLogService;
import com.ebee.commission.service.CommissionLifecycleService;
import com.ebee.common.security.SecurityService;
import com.ebee.delivery.service.DeliveryService;
import com.ebee.delivery.service.DeliveryStateTransition;
import com.ebee.common.dto.GeoPoint;
import com.ebee.customer.entity.LocationSource;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import org.springframework.context.ApplicationEventPublisher;
import com.ebee.common.port.StoragePort;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.driver.dto.DriverDeliveryStatusRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

/** A driver can't mark a delivery delivered without a photo and the customer's signature. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeliveryProofTest {

    @Mock private OrderRepository orderRepository;
    @Mock private DriverContext driverContext;
    @Mock private StoragePort storagePort;
    @Mock private DeliveryStateTransition deliveryStateTransition;
    @Mock private SecurityService securityService;
    @Mock private CommissionLifecycleService commissionLifecycleService;
    @Mock private com.ebee.order.service.OrderPaymentService orderPaymentService;
    @Mock private AuditLogService auditLogService;
    @Mock private DeliveryService deliveryService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @InjectMocks private DriverDeliveryService service;

    private final UUID orderId = UUID.randomUUID();
    private final Order order = Order.builder().id(orderId).deliveryStatus(DeliveryStatus.IN_TRANSIT).build();
    private final MultipartFile file = new MockMultipartFile("f", "f.png", "image/png", new byte[] {1});
    private final MultipartFile empty = new MockMultipartFile("f", "f.png", "image/png", new byte[0]);

    @BeforeEach
    void setUp() {
        when(orderRepository.findByIdWithDetails(orderId)).thenReturn(Optional.of(order));
    }

    @Test
    void completion_withoutBothFiles_isRefused_andNothingIsUploadedOrSaved() {
        for (MultipartFile[] pair : new MultipartFile[][] {{null, null}, {file, null}, {null, file}, {file, empty}, {empty, file}}) {
            assertThatThrownBy(() -> service.completeDelivery(orderId, pair[0], pair[1], "note", null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("photo and the customer's signature");
        }
        verifyNoInteractions(storagePort);
        verify(orderRepository, never()).save(any());
        assertThat(order.getDeliveryStatus()).isEqualTo(DeliveryStatus.IN_TRANSIT);
    }

    @Test
    void statusUpdate_toDelivered_isRefused() {
        DriverDeliveryStatusRequest request = new DriverDeliveryStatusRequest();
        request.setStatus(DeliveryStatus.DELIVERED);

        assertThatThrownBy(() -> service.updateDeliveryStatus(orderId, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("photo and the customer's signature");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void completing_keepsWhereItWasHandedOver_andPinsAnAddressThatHadNoPin() {
        Customer customer = customerAt(null, null);

        service.completeDelivery(orderId, file, file, null, new GeoPoint(8.75, 80.50, 20), null);

        assertThat(order.getDeliveredLatitude()).isEqualTo(8.75);
        assertThat(order.getDeliveredAccuracy()).isEqualTo(20);
        assertThat(customer.getAddress().getLatitude()).isEqualTo(8.75);
        assertThat(customer.getAddress().getLocationAccuracy()).isEqualTo(20);
        assertThat(customer.getAddress().getLocationSource()).isEqualTo(LocationSource.DRIVER);
        assertThat(customer.getAddress().getLocatedAt()).isNotNull();
    }

    @Test
    void completing_leavesAnExistingPin_andARoughReadingPinsNothing() {
        Customer pinned = customerAt(9.66, 80.02);
        service.completeDelivery(orderId, file, file, null, new GeoPoint(8.75, 80.50, 20), null);
        assertThat(pinned.getAddress().getLatitude()).isEqualTo(9.66);

        order.setDeliveryStatus(DeliveryStatus.IN_TRANSIT);
        Customer unpinned = customerAt(null, null);
        service.completeDelivery(orderId, file, file, null, new GeoPoint(8.75, 80.50, 900), null);
        assertThat(order.getDeliveredAccuracy()).isEqualTo(900);
        assertThat(unpinned.getAddress().getLatitude()).isNull();
    }

    private Customer customerAt(Double latitude, Double longitude) {
        Customer customer = Customer.builder().firstName("Meena").lastName("Kumar")
                .address(Address.builder().street("14 Temple Road").latitude(latitude).longitude(longitude).build())
                .build();
        order.setCustomer(customer);
        when(orderRepository.save(order)).thenReturn(order);
        return customer;
    }
}
