package com.ebee.driver.service;

import com.ebee.alert.enums.AlertType;
import com.ebee.alert.service.AlertService;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.commission.service.CommissionLifecycleService;
import com.ebee.common.security.SecurityService;
import com.ebee.common.port.StoragePort;
import com.ebee.common.util.DateUtils;
import com.ebee.common.util.PhoneUtils;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.delivery.event.DeliveryStatusChangedEvent;
import com.ebee.delivery.repository.DeliveryRepository;
import com.ebee.delivery.service.DeliveryService;
import com.ebee.delivery.service.DeliveryStateTransition;
import com.ebee.driver.dto.*;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.dto.ExpenseResponse;
import com.ebee.expense.entity.Expense;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.mapper.ExpenseMapper;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.notification.NotificationPort;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.OrderItem;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.repository.OrderRepository;
import com.ebee.trip.dto.AddOrdersToTripRequest;
import com.ebee.trip.dto.TripOrderMarkerDto;
import com.ebee.trip.dto.TripResponse;
import com.ebee.trip.entity.Trip;
import com.ebee.trip.enums.TripStatus;
import com.ebee.trip.event.TripOrdersChangedEvent;
import com.ebee.trip.event.TripStatusChangedEvent;
import com.ebee.trip.mapper.TripMapper;
import com.ebee.trip.repository.TripRepository;
import com.ebee.trip.service.TripMeters;
import com.ebee.trip.service.TripOrderLifecycle;
import com.ebee.expense.service.ReceiptRules;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

/** Driver app: trips (available / in progress, start, add orders, mileage, complete, trip expenses). */
@Slf4j
@Service
@RequiredArgsConstructor
public class DriverTripService {

    private final OrderRepository orderRepository;
    private final ExpenseRepository expenseRepository;
    private final ExpenseMapper expenseMapper;
    private final DeliveryService deliveryService;
    private final DeliveryStateTransition deliveryStateTransition;
    private final AuditLogService auditLogService;
    private final StoragePort storagePort;
    private final ApplicationEventPublisher eventPublisher;
    private final TripRepository tripRepository;
    private final com.ebee.trip.service.DeliveryArrangedNotice deliveryArranged;
    private final TripMapper tripMapper;
    private final TripOrderLifecycle tripOrderLifecycle;
    private final DriverContext driverContext;
    /** Map markers come from the same place as the admin trip screens. */
    private final com.ebee.trip.service.TripViews tripViews;
    private final com.ebee.expense.service.ExpenseService expenseService;

    @Transactional(readOnly = true)
    public List<TripResponse> getAvailableTrips() {
        Driver driver = driverContext.getCurrentDriver();
        List<Trip> trips = tripRepository.findByDriverIdAndStatusIn(
                driver.getId(),
                List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.ADMIN_COMPLETED));
        return trips.stream().map(tripViews::toTripResponse).toList();
    }

    @Transactional(readOnly = true)
    public TripResponse getMyInProgressTrip() {
        Driver driver = driverContext.getCurrentDriver();
        return driverContext.currentTrip(driver.getId())
                .map(tripViews::toTripResponse)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public TripResponse getTripById(UUID tripId) {
        Driver driver = driverContext.getCurrentDriver();
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip", "id", tripId));

        if (trip.getDriver() == null || !trip.getDriver().getId().equals(driver.getId())) {
            throw new AccessDeniedException("This trip is not assigned to you");
        }

        return tripViews.toTripResponse(trip);
    }

    @Transactional
    public TripResponse startTrip(UUID tripId, BigDecimal startMeterKm) {
        Driver driver = driverContext.getCurrentDriver();
        tripRepository.lock(tripId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip", "id", tripId));

        if (trip.getDriver() == null || !trip.getDriver().getId().equals(driver.getId())) {
            throw new AccessDeniedException("This trip is not assigned to you");
        }
        if (trip.getStatus() != TripStatus.PLANNED) {
            throw new IllegalStateException("This trip has already been started or is over");
        }

        driverContext.lockDriver(driver);
        tripRepository.findByDriverIdAndStatusIn(driver.getId(),
                        List.of(TripStatus.IN_PROGRESS, TripStatus.ADMIN_COMPLETED)).stream().findFirst()
                .ifPresent(existing -> {
                    throw new IllegalStateException("You already have an active trip: " + existing.getName());
                });

        trip.setStartMeterKm(TripMeters.reading(startMeterKm, "Start meter"));
        trip.setStatus(TripStatus.IN_PROGRESS);
        trip = tripRepository.save(trip);

        auditLogService.record(AuditAction.UPDATE, "Trip", trip.getId(),
                "Driver started trip '" + trip.getName() + "'");

        List<Order> orders = tripOrderLifecycle.getTripOrders(trip.getId());
        for (Order order : orders) {
            if (tripOrderLifecycle.isPendingForAssignment(order)) {
                DeliveryStateTransition.TransitionResult result =
                        deliveryStateTransition.transition(order, DeliveryStatus.ASSIGNED, "Trip started", false);
                orderRepository.save(order);
                eventPublisher.publishEvent(new DeliveryStatusChangedEvent(
                        this, order, result.previousStatus(), "Trip started", LocalDateTime.now()));
            }
        }

        deliveryService.recalculateDriverAvailability(driver.getUser().getId());

        eventPublisher.publishEvent(new TripStatusChangedEvent(this, trip, TripStatus.PLANNED, orders.size()));

        return tripViews.toTripResponse(trip);
    }

    /** The office starts the trip; the driver then records the odometer before the first stop. */
    @Transactional
    public TripResponse recordStartMeter(UUID tripId, BigDecimal startMeterKm) {
        Driver driver = driverContext.getCurrentDriver();
        tripRepository.lock(tripId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip", "id", tripId));

        if (trip.getDriver() == null || !trip.getDriver().getId().equals(driver.getId())) {
            throw new AccessDeniedException("This trip is not assigned to you");
        }
        if (trip.getStatus() != TripStatus.IN_PROGRESS) {
            throw new IllegalStateException("The start meter can only be set on a running trip");
        }
        if (trip.getStartMeterKm() != null) {
            throw new IllegalStateException("The start meter is already set");
        }
        trip.setStartMeterKm(TripMeters.reading(startMeterKm, "Start meter"));
        trip = tripRepository.save(trip);

        auditLogService.record(AuditAction.UPDATE, "Trip", trip.getId(),
                "Start meter " + startMeterKm + " km on trip '" + trip.getName() + "'");
        return tripViews.toTripResponse(trip);
    }

    @Transactional
    public TripResponse addOrdersToTrip(UUID tripId, AddOrdersToTripRequest request) {
        Driver driver = driverContext.getCurrentDriver();
        tripRepository.lock(tripId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip", "id", tripId));

        if (trip.getDriver() == null || !trip.getDriver().getId().equals(driver.getId())) {
            throw new AccessDeniedException("This trip is not assigned to you");
        }
        if (trip.getStatus() == TripStatus.ADMIN_COMPLETED || trip.getStatus().isTerminal()) {
            throw new IllegalStateException("Cannot modify orders on a " + trip.getStatus() + " trip");
        }

        if (request.getOrderIdsToAdd() != null && !request.getOrderIdsToAdd().isEmpty()) {
            for (UUID orderId : request.getOrderIdsToAdd()) {
                Order order = orderRepository.findById(orderId)
                        .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));

                if (order.getTrip() != null && order.getTrip().getId().equals(tripId)) {
                    continue;
                }
                if (order.getDeliveryAssignedTo() != null
                        && !order.getDeliveryAssignedTo().getId().equals(driver.getUser().getId())) {
                    throw new IllegalStateException("Order " + order.getOrderNumber() + " is assigned to a different driver");
                }
                if (order.getTrip() != null) {
                    throw new IllegalStateException("Order " + order.getOrderNumber() + " is already on trip '" + order.getTrip().getName() + "'");
                }

                if (order.getStatus() != OrderStatus.SHIPPED) {
                    throw new IllegalStateException("Order " + order.getOrderNumber() + " must be in SHIPPED status to add to a trip");
                }

                order.setTrip(trip);
                order.setDeliveryAssignedTo(driver.getUser());
                orderRepository.save(order);
                if (trip.getStatus() == TripStatus.IN_PROGRESS) {
                    assignOnRunningTrip(order);
                }
            }
        }

        if (request.getOrderIdsToRemove() != null && !request.getOrderIdsToRemove().isEmpty()) {
            for (UUID orderId : request.getOrderIdsToRemove()) {
                Order order = orderRepository.findById(orderId)
                        .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));

                if (order.getTrip() == null || !order.getTrip().getId().equals(tripId)) {
                    throw new IllegalStateException("Order " + order.getOrderNumber() + " is not on this trip");
                }
                tripOrderLifecycle.requireNotDelivered(order);

                if (tripOrderLifecycle.isUnresolved(order)) {
                    DeliveryStatus previousDeliveryStatus = order.getDeliveryStatus();
                    tripOrderLifecycle.detachAndReset(order);
                    eventPublisher.publishEvent(new DeliveryStatusChangedEvent(
                            this, order, previousDeliveryStatus, "Order removed from trip", LocalDateTime.now()));
                } else {
                    order.setTrip(null);
                    orderRepository.save(order);
                }
            }
        }

        trip = tripRepository.save(trip);

        if (trip.getStatus() == TripStatus.IN_PROGRESS) {
            deliveryService.recalculateDriverAvailability(driver.getUser().getId());
        }

        auditLogService.record(AuditAction.UPDATE, "Trip", trip.getId(),
                "Orders updated on trip '" + trip.getName() + "'");

        eventPublisher.publishEvent(new TripOrdersChangedEvent(this, trip, tripViews.buildOrderMarkers(trip)));

        return tripViews.toTripResponse(trip);
    }

    /** startTrip has already run, so an order joining now must be assigned here or it never moves. */
    private void assignOnRunningTrip(Order order) {
        if (!tripOrderLifecycle.isPendingForAssignment(order)) {
            return;
        }
        DeliveryStateTransition.TransitionResult result = deliveryStateTransition.transition(
                order, DeliveryStatus.ASSIGNED, "Added to running trip", false);
        orderRepository.save(order);
        eventPublisher.publishEvent(new DeliveryStatusChangedEvent(
                this, order, result.previousStatus(), "Added to running trip", LocalDateTime.now()));
        deliveryArranged.send(order);
    }

    @Transactional
    public TripResponse updateMileage(UUID tripId, BigDecimal mileageKm) {
        Driver driver = driverContext.getCurrentDriver();
        tripRepository.lock(tripId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip", "id", tripId));

        if (trip.getDriver() == null || !trip.getDriver().getId().equals(driver.getId())) {
            throw new AccessDeniedException("This trip is not assigned to you");
        }
        if (mileageKm == null || mileageKm.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Mileage cannot be negative");
        }
        TripMeters.requireOpen(trip);

        trip.setMileageKm(mileageKm);
        trip = tripRepository.save(trip);

        auditLogService.record(AuditAction.UPDATE, "Trip", trip.getId(),
                "Mileage updated to " + mileageKm + " km on trip '" + trip.getName() + "'");

        return tripViews.toTripResponse(trip);
    }

    /**
     * The driver closes a trip the office has already confirmed (ADMIN_COMPLETED). The end meter reading
     * is what gives the trip its mileage. DONE is final.
     */
    @Transactional
    public TripResponse finishTrip(UUID tripId, BigDecimal endMeterKm) {
        Driver driver = driverContext.getCurrentDriver();
        tripRepository.lock(tripId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip", "id", tripId));

        if (trip.getDriver() == null || !trip.getDriver().getId().equals(driver.getId())) {
            throw new AccessDeniedException("This trip is not assigned to you");
        }
        if (trip.getStatus() != TripStatus.ADMIN_COMPLETED) {
            throw new IllegalStateException(trip.getStatus() == TripStatus.IN_PROGRESS
                    ? "The office has not confirmed this trip yet"
                    : "Only a trip the office has confirmed can be finished");
        }
        TripMeters.close(trip, endMeterKm);

        TripStatus previousStatus = trip.getStatus();
        trip.setStatus(TripStatus.DONE);
        trip = tripRepository.save(trip);

        auditLogService.record(AuditAction.UPDATE, "Trip", trip.getId(),
                "Trip '" + trip.getName() + "' finished by driver, end meter " + endMeterKm + " km");

        eventPublisher.publishEvent(new TripStatusChangedEvent(this, trip, previousStatus,
                tripOrderLifecycle.getTripOrders(trip.getId()).size()));

        return tripViews.toTripResponse(trip);
    }

    @Transactional
    public ExpenseResponse createTripExpense(UUID tripId, ExpenseRequest request, MultipartFile receipt) {
        Driver driver = driverContext.getCurrentDriver();
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip", "id", tripId));

        if (trip.getDriver() == null || !trip.getDriver().getId().equals(driver.getId())) {
            throw new AccessDeniedException("This trip is not assigned to you");
        }
        if (trip.getStatus().isTerminal()) {
            throw new IllegalStateException("Cannot add expenses to a " + trip.getStatus() + " trip");
        }

        expenseService.requireBookable(request);
        if (ReceiptRules.requiresReceipt(request.getCategory()) && (receipt == null || receipt.isEmpty())) {
            throw new IllegalStateException("Add a photo of the receipt");
        }
        ReceiptRules.checkImage(receipt);

        User currentUser = driverContext.getCurrentUser();

        Expense.ExpenseBuilder builder = Expense.builder()
                .category(request.getCategory())
                .amount(request.getAmount())
                .description(request.getDescription())
                .litres(request.getCategory() == com.ebee.expense.enums.ExpenseCategory.PETROL ? request.getLitres() : null)
                .dateIncurred(request.getDateIncurred())
                .createdBy(currentUser)
                .driver(driver)
                .trip(trip)
                .status(ExpenseStatus.PENDING);

        Expense expense = builder.build();

        if (receipt != null && !receipt.isEmpty()) {
            expense.setReceiptUrl(storagePort.uploadFile(receipt, "expenses", "Expense"));
        }

        expense = expenseRepository.save(expense);

        auditLogService.record(AuditAction.CREATE, "Expense", expense.getId(),
                "Driver expense " + expense.getCategory() + " LKR " + expense.getAmount() + " created on trip '" + trip.getName() + "'");

        return expenseMapper.toResponse(expense);
    }

}
