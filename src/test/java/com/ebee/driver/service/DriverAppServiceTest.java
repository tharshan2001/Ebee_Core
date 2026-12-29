package com.ebee.driver.service;

import com.ebee.alert.service.AlertService;
import com.ebee.audit.service.AuditLogService;
import com.ebee.commission.service.CommissionLifecycleService;
import com.ebee.common.port.StoragePort;
import com.ebee.common.security.SecurityService;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.delivery.event.DeliveryStatusChangedEvent;
import com.ebee.delivery.repository.DeliveryRepository;
import com.ebee.delivery.service.DeliveryService;
import com.ebee.delivery.service.DeliveryStateTransition;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.expense.mapper.ExpenseMapper;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.notification.NotificationPort;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.repository.OrderRepository;
import com.ebee.trip.dto.TripResponse;
import com.ebee.trip.entity.Trip;
import com.ebee.trip.enums.TripStatus;
import com.ebee.trip.event.TripStatusChangedEvent;
import com.ebee.trip.mapper.TripMapper;
import com.ebee.trip.repository.TripRepository;
import com.ebee.trip.service.TripOrderLifecycle;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DriverAppServiceTest {

    @Mock private DriverRepository driverRepository;
    @Mock private DriverService driverService;
    @Mock private UserRepository userRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private DeliveryRepository deliveryRepository;
    @Mock private ExpenseRepository expenseRepository;
    @Mock private ExpenseMapper expenseMapper;
    @Mock private DeliveryService deliveryService;
    @Mock private DeliveryStateTransition deliveryStateTransition;
    @Mock private CommissionLifecycleService commissionLifecycleService;
    @Mock private AlertService alertService;
    @Mock private SecurityService securityService;
    @Mock private AuditLogService auditLogService;
    @Mock private StoragePort storagePort;
    @Mock private NotificationPort notificationPort;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private TripRepository tripRepository;
    @Mock private com.ebee.trip.service.DeliveryArrangedNotice deliveryArranged;
    @Mock private TripMapper tripMapper;
    @Mock private com.ebee.expense.service.ExpenseService expenseService;

    @InjectMocks private DriverAppService driverAppService;
    @InjectMocks private DriverTripService driverTripService;
    @InjectMocks private DriverContext driverContext;
    @InjectMocks private com.ebee.trip.service.TripViews tripViews;

    @org.junit.jupiter.api.BeforeEach
    void wireDriverContext() {
        // Trips live in DriverTripService; the signed-in driver comes from a real DriverContext on the same mocks.
        ReflectionTestUtils.setField(driverTripService, "driverContext", driverContext);
        ReflectionTestUtils.setField(driverTripService, "tripViews", tripViews);
    }

    private UUID userId;
    private UUID driverId;
    private UUID tripId;
    private UUID orderId;
    private User user;
    private Driver driver;
    private Trip trip;
    private Order order;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        driverId = UUID.randomUUID();
        tripId = UUID.randomUUID();
        orderId = UUID.randomUUID();

        user = User.builder()
                .id(userId)
                .firstName("John")
                .lastName("Driver")
                .email("driver@ebee.com")
                .build();

        driver = Driver.builder()
                .id(driverId)
                .user(user)
                .availability(DriverAvailability.ON_TRIP)
                .build();

        trip = Trip.builder()
                .id(tripId)
                .name("Jaffna Morning Route")
                .startDate(LocalDate.of(2026, 7, 29))
                .endDate(LocalDate.of(2026, 7, 30))
                .status(TripStatus.IN_PROGRESS)
                .driver(driver)
                .mileageKm(BigDecimal.ZERO)
                .orders(new ArrayList<>())
                .expenses(new ArrayList<>())
                .build();

        order = Order.builder()
                .id(orderId)
                .orderNumber("JF-A-20250614-001")
                .status(OrderStatus.SHIPPED)
                .totalAmount(new BigDecimal("5000.00"))
                .deliveryStatus(DeliveryStatus.ASSIGNED)
                .build();

        when(securityService.getCurrentUserId()).thenReturn(userId);
        when(driverRepository.findByUserId(userId)).thenReturn(Optional.of(driver));

        ReflectionTestUtils.setField(driverTripService, "tripOrderLifecycle",
                new TripOrderLifecycle(orderRepository));
        ReflectionTestUtils.setField(tripViews, "tripOrderLifecycle", new TripOrderLifecycle(orderRepository));
        lenient().when(tripMapper.toResponse(any(Trip.class))).thenAnswer(call -> new TripResponse());
    }

    @Test
    void getAvailableTrips_plannedTrip_reportsOrderCountAndCashToCollect() {
        trip.setStatus(TripStatus.PLANNED);
        order.setPaidAmount(new BigDecimal("1500.00"));
        Order unpaid = Order.builder()
                .id(UUID.randomUUID())
                .status(OrderStatus.SHIPPED)
                .totalAmount(new BigDecimal("2000.00"))
                .paidAmount(BigDecimal.ZERO)
                .build();
        when(tripRepository.findByDriverIdAndStatusIn(driverId,
                List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.ADMIN_COMPLETED))).thenReturn(List.of(trip));
        when(orderRepository.findByTripId(tripId)).thenReturn(List.of(order, unpaid));

        TripResponse response = driverTripService.getAvailableTrips().get(0);

        assertThat(response.getOrderCount()).isEqualTo(2);
        assertThat(response.getOutstandingAmount()).isEqualByComparingTo("5500.00");
    }

    @Test
    void recordStartMeter_runningTrip_savesOnce() {
        trip.setStatus(TripStatus.IN_PROGRESS);
        trip.setStartMeterKm(null);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        when(tripRepository.save(any(Trip.class))).thenReturn(trip);

        driverTripService.recordStartMeter(tripId, new BigDecimal("42000"));
        assertThat(trip.getStartMeterKm()).isEqualByComparingTo("42000");

        assertThatThrownBy(() -> driverTripService.recordStartMeter(tripId, new BigDecimal("1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already set");
        assertThat(trip.getStartMeterKm()).isEqualByComparingTo("42000");
    }

    @Test
    void finishTrip_beforeOfficeConfirms_throws() {
        trip.setStatus(TripStatus.IN_PROGRESS);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));

        assertThatThrownBy(() -> driverTripService.finishTrip(tripId, new BigDecimal("1200")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("office has not confirmed");

        assertThat(trip.getStatus()).isEqualTo(TripStatus.IN_PROGRESS);
        verify(tripRepository, never()).save(any(Trip.class));
    }

    @Test
    void finishTrip_needsEndMeter() {
        trip.setStatus(TripStatus.ADMIN_COMPLETED);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));

        assertThatThrownBy(() -> driverTripService.finishTrip(tripId, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("End meter reading is required");
    }

    @Test
    void finishTrip_endMeterBelowStart_throws() {
        trip.setStatus(TripStatus.ADMIN_COMPLETED);
        trip.setStartMeterKm(new BigDecimal("5000"));
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));

        assertThatThrownBy(() -> driverTripService.finishTrip(tripId, new BigDecimal("4990")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot be below the start meter");
        assertThat(trip.getStatus()).isEqualTo(TripStatus.ADMIN_COMPLETED);
    }

    @Test
    void finishTrip_confirmedTrip_becomesDoneWithMileage() {
        trip.setStatus(TripStatus.ADMIN_COMPLETED);
        trip.setStartMeterKm(new BigDecimal("5000"));
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        when(tripRepository.save(any(Trip.class))).thenReturn(trip);

        driverTripService.finishTrip(tripId, new BigDecimal("5084.5"));

        assertThat(trip.getStatus()).isEqualTo(TripStatus.DONE);
        assertThat(trip.getEndMeterKm()).isEqualByComparingTo("5084.5");
        assertThat(trip.getMileageKm()).isEqualByComparingTo("84.5");
        verify(eventPublisher).publishEvent(any(TripStatusChangedEvent.class));
    }

    @Test
    void finishTrip_doneIsTerminal() {
        trip.setStatus(TripStatus.DONE);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));

        assertThatThrownBy(() -> driverTripService.finishTrip(tripId, new BigDecimal("9000")))
                .isInstanceOf(IllegalStateException.class);
        verify(tripRepository, never()).save(any(Trip.class));
    }

    @Test
    void createTripExpense_petrolWithoutReceipt_throws() {
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        var request = new com.ebee.expense.dto.ExpenseRequest();
        request.setCategory(com.ebee.expense.enums.ExpenseCategory.PETROL);
        request.setAmount(new BigDecimal("5000"));
        request.setDescription("Fuel");
        request.setDateIncurred(java.time.LocalDate.now());

        assertThatThrownBy(() -> driverTripService.createTripExpense(tripId, request, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("photo of the receipt");
    }

    @Test
    void updateMileage_negative_throws() {
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));

        assertThatThrownBy(() -> driverTripService.updateMileage(tripId, new BigDecimal("-10.0")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Mileage cannot be negative");

        assertThat(trip.getMileageKm()).isEqualByComparingTo(BigDecimal.ZERO);
        verify(tripRepository, never()).save(any(Trip.class));
    }

    @Test
    void startTrip_assignsPendingOrders() {
        trip.setStatus(TripStatus.PLANNED);
        order.setDeliveryStatus(DeliveryStatus.PENDING);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        when(tripRepository.save(any(Trip.class))).thenReturn(trip);
        when(orderRepository.findByTripId(tripId)).thenReturn(List.of(order));
        when(orderRepository.save(any(Order.class))).thenReturn(order);
        when(deliveryStateTransition.transition(order, DeliveryStatus.ASSIGNED, "Trip started", false))
                .thenReturn(new DeliveryStateTransition.TransitionResult(false, false, DeliveryStatus.PENDING));

        driverTripService.startTrip(tripId, new BigDecimal("5000"));

        assertThat(trip.getStatus()).isEqualTo(TripStatus.IN_PROGRESS);
        assertThat(trip.getStartMeterKm()).isEqualByComparingTo("5000");
        verify(deliveryStateTransition).transition(order, DeliveryStatus.ASSIGNED, "Trip started", false);
        verify(deliveryService).recalculateDriverAvailability(userId);
        verify(eventPublisher).publishEvent(any(DeliveryStatusChangedEvent.class));
    }

    @Test
    void addOrdersToTrip_runningTrip_assignsPendingDelivery() {
        trip.setStatus(TripStatus.IN_PROGRESS);
        order.setStatus(OrderStatus.SHIPPED);
        order.setDeliveryStatus(DeliveryStatus.PENDING);
        order.setDeliveryAssignedTo(null);
        order.setTrip(null);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(tripRepository.save(any(Trip.class))).thenReturn(trip);
        when(deliveryStateTransition.transition(order, DeliveryStatus.ASSIGNED, "Added to running trip", false))
                .thenReturn(new DeliveryStateTransition.TransitionResult(false, false, DeliveryStatus.PENDING));

        com.ebee.trip.dto.AddOrdersToTripRequest request = new com.ebee.trip.dto.AddOrdersToTripRequest();
        request.setOrderIdsToAdd(List.of(orderId));

        driverTripService.addOrdersToTrip(tripId, request);

        verify(deliveryStateTransition).transition(order, DeliveryStatus.ASSIGNED, "Added to running trip", false);
        verify(eventPublisher).publishEvent(any(DeliveryStatusChangedEvent.class));
        verify(deliveryService).recalculateDriverAvailability(user.getId());
    }

    @Test
    void removeOrdersFromTrip_fullyDetachesUnresolvedOrder() {
        order.setTrip(trip);
        order.setDeliveryAssignedTo(user);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(tripRepository.save(any(Trip.class))).thenReturn(trip);
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        com.ebee.trip.dto.AddOrdersToTripRequest request = new com.ebee.trip.dto.AddOrdersToTripRequest();
        request.setOrderIdsToRemove(List.of(orderId));

        driverTripService.addOrdersToTrip(tripId, request);

        assertThat(order.getTrip()).isNull();
        assertThat(order.getDeliveryAssignedTo()).isNull();
        assertThat(order.getDeliveryStatus()).isEqualTo(DeliveryStatus.PENDING);
        verify(eventPublisher).publishEvent(any(DeliveryStatusChangedEvent.class));
    }

    @Test
    void removeOrdersFromTrip_deliveredKeepsDelivery() {
        order.setTrip(trip);
        order.setDeliveryAssignedTo(user);
        order.setDeliveryStatus(DeliveryStatus.DELIVERED);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(tripRepository.save(any(Trip.class))).thenReturn(trip);
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        com.ebee.trip.dto.AddOrdersToTripRequest request = new com.ebee.trip.dto.AddOrdersToTripRequest();
        request.setOrderIdsToRemove(List.of(orderId));

        driverTripService.addOrdersToTrip(tripId, request);

        assertThat(order.getTrip()).isNull();
        assertThat(order.getDeliveryStatus()).isEqualTo(DeliveryStatus.DELIVERED);
        assertThat(order.getDeliveryAssignedTo()).isEqualTo(user);
        verify(eventPublisher, never()).publishEvent(any(DeliveryStatusChangedEvent.class));
    }

    @Test
    void changingTripOrders_publishesTheSameMapMarkersAsTheAdminScreens() {
        Order staying = Order.builder().id(UUID.randomUUID()).orderNumber("JF-A-20250614-002")
                .status(OrderStatus.SHIPPED).totalAmount(new BigDecimal("1200.00"))
                .deliveryStatus(DeliveryStatus.ASSIGNED).build();
        order.setTrip(trip);
        order.setDeliveryAssignedTo(user);
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(tripRepository.save(any(Trip.class))).thenReturn(trip);
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));
        com.ebee.trip.dto.AddOrdersToTripRequest request = new com.ebee.trip.dto.AddOrdersToTripRequest();
        request.setOrderIdsToRemove(List.of(orderId));
        when(orderRepository.findByTripId(tripId)).thenReturn(List.of(staying));

        driverTripService.addOrdersToTrip(tripId, request);

        org.mockito.ArgumentCaptor<org.springframework.context.ApplicationEvent> events =
                org.mockito.ArgumentCaptor.forClass(org.springframework.context.ApplicationEvent.class);
        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
        var changed = events.getAllValues().stream()
                .filter(e -> e instanceof com.ebee.trip.event.TripOrdersChangedEvent)
                .map(e -> (com.ebee.trip.event.TripOrdersChangedEvent) e).findFirst().orElseThrow();
        // Built by TripViews, exactly as the admin trip map builds them.
        assertThat(changed.getOrderMarkers()).isEqualTo(tripViews.buildOrderMarkers(trip));
        assertThat(changed.getOrderMarkers()).extracting(com.ebee.trip.dto.TripOrderMarkerDto::orderNumber)
                .contains("JF-A-20250614-002");
    }
}
