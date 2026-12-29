package com.ebee.delivery.service;

import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.enums.District;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.response.PageResponse;
import com.ebee.common.result.Result;
import com.ebee.common.security.SecurityService;
import com.ebee.alert.enums.AlertType;
import com.ebee.commission.service.CommissionLifecycleService;
import org.springframework.security.access.AccessDeniedException;
import com.ebee.delivery.dto.DeliveryResponse;
import com.ebee.delivery.event.DeliveryStatusChangedEvent;
import com.ebee.notification.NotificationPort;
import com.ebee.notification.DriverNotifier;
import com.ebee.notification.model.PushRequest;
import com.ebee.delivery.dto.DeliveryStatusUpdateRequest;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.delivery.repository.DeliveryRepository;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.event.OrderStatusChangedEvent;
import com.ebee.order.repository.OrderRepository;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.repository.UserRepository;
import com.ebee.order.service.OrderSettlementService;
import com.ebee.customer.event.CustomerDuesChangedEvent;
import com.ebee.customer.enums.DuesChangeType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.web.util.HtmlUtils;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DeliveryService {

    private final DeliveryRepository deliveryRepository;
    private final com.ebee.delivery.repository.DeliveryFailureRepository deliveryFailureRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final DriverRepository driverRepository;
    private final SecurityService securityService;
    private final NotificationPort notificationPort;
    private final DriverNotifier pushNotifier;
    private final CommissionLifecycleService commissionLifecycleService;
    private final AuditLogService auditLogService;
    private final DeliveryStateTransition deliveryStateTransition;
    private final ApplicationEventPublisher eventPublisher;
    private final OrderSettlementService orderSettlementService;
    private final com.ebee.order.service.OrderPaymentService orderPaymentService;

    public static final String PROOF_REQUIRED =
            "Complete the delivery with a photo and the customer's signature";

    @Transactional
    public DeliveryResponse updateDeliveryStatus(UUID orderId, DeliveryStatusUpdateRequest request) {
        // A permanent failure settles the money
        orderRepository.lock(orderId);
        Order order = orderRepository.findByIdWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));

        if (!securityService.isAdmin()) {
            UUID currentUserId = securityService.getCurrentUserId();
            if (order.getDeliveryAssignedTo() == null ||
                    !order.getDeliveryAssignedTo().getId().equals(currentUserId)) {
                throw new AccessDeniedException("You can only update deliveries assigned to you");
            }
            // Drivers can't skip the proof of delivery through this endpoint; admins can still mark delivered.
            if (request.getStatus() == DeliveryStatus.DELIVERED) {
                throw new IllegalArgumentException(PROOF_REQUIRED);
            }
        }

        // Sent again: nothing changes, so nobody is told again.
        if (order.getDeliveryStatus() == request.getStatus()) {
            return toDeliveryResponse(order);
        }

        // An inactive driver can't carry a delivery forward, but failing, resetting or closing it
        // must stay possible, or their orders are stuck.
        boolean movesForward = Set.of(DeliveryStatus.ASSIGNED, DeliveryStatus.PICKED_UP,
                DeliveryStatus.IN_TRANSIT, DeliveryStatus.DELIVERED).contains(request.getStatus());
        if (movesForward && order.getDeliveryAssignedTo() != null) {
            driverRepository.findByUserId(order.getDeliveryAssignedTo().getId())
                    .ifPresent(assignedDriver -> {
                        if (Boolean.FALSE.equals(assignedDriver.getIsActive())
                                || assignedDriver.getAvailability() == DriverAvailability.SUSPENDED) {
                            throw new IllegalStateException("Cannot update delivery — assigned driver is not active");
                        }
                    });
        }

        DeliveryStatus previousStatus = order.getDeliveryStatus();
        DeliveryStatus newStatus = request.getStatus();
        OrderStatus previousOrderStatus = order.getStatus();

        User previousDriver = order.getDeliveryAssignedTo();

        if (newStatus == DeliveryStatus.FAILED_PERMANENT
                && OrderSettlementService.cancelReturnsMoney(order)
                && request.getRefundChoice() == null) {
            throw new IllegalArgumentException("refundChoice (REFUND or CREDIT_ADVANCE) is required: customer has paid "
                    + order.getPaidAmount().subtract(order.getBillDiscount()) + " for order " + order.getOrderNumber());
        }

        DeliveryStateTransition.TransitionResult result = deliveryStateTransition.transition(
                order, newStatus, request.getReason(), securityService.isAdmin());

        if ((newStatus == DeliveryStatus.FAILED || newStatus == DeliveryStatus.FAILED_PERMANENT)
                && previousDriver != null) {
            recalculateDriverAvailability(previousDriver.getId());
        }

        if (result.wasDelivered()) {
            if (previousDriver != null) {
                recalculateDriverAvailability(previousDriver.getId());
            }
            commissionLifecycleService.approveCommissionForOrder(order.getId());
            orderPaymentService.collectCashOnDelivery(order.getId());
        }

        if (result.wasFailedPermanent()) {
            // The order is now CANCELLED: restore stock (combos included) and settle the money
            // exactly like a cancellation.
            commissionLifecycleService.cancelCommissionForOrder(order.getId());
            var customer = order.getCustomer();
            var previousOutstanding = customer.getOutstandingBalance();
            var previousAdvance = customer.getAdvanceBalance();
            OrderSettlementService.Settlement settlement = orderSettlementService.cancel(
                    order, request.getRefundChoice(), true, "Delivery permanently failed");
            eventPublisher.publishEvent(new CustomerDuesChangedEvent(
                    this, customer, previousOutstanding, customer.getOutstandingBalance(),
                    previousAdvance, customer.getAdvanceBalance(),
                    !settlement.moneyReturned() ? DuesChangeType.CANCEL_UNPAID
                            : settlement.toAdvance().signum() > 0 ? DuesChangeType.CANCEL_ADVANCE
                            : DuesChangeType.CANCEL_REFUND));
        }

        Order savedOrder = orderRepository.save(order);

        auditLogService.record(AuditAction.DELIVERY_STATUS_CHANGE, "Order", savedOrder.getId(),
                "Delivery for order " + savedOrder.getOrderNumber() + " changed from "
                        + result.previousStatus() + " to " + newStatus);

        sendDeliveryNotifications(savedOrder, newStatus);

        if (securityService.isAdmin() && previousDriver != null) {
            sendDriverStatusPush(previousDriver.getId(), savedOrder, previousStatus, newStatus);
        }

        eventPublisher.publishEvent(new DeliveryStatusChangedEvent(
                this, savedOrder, previousStatus, request.getReason(), LocalDateTime.now()));

        if (result.wasDelivered() || result.wasFailedPermanent()) {
            eventPublisher.publishEvent(new OrderStatusChangedEvent(
                    this, savedOrder, previousOrderStatus, LocalDateTime.now()));
        }

        return toDeliveryResponse(savedOrder);
    }

    @Transactional(readOnly = true)
    public List<DeliveryResponse> getDeliveries(DeliveryStatus status, String district, UUID tripId) {
        District districtEnum = (district != null && !district.isBlank())
                ? District.fromDisplayName(district)
                : null;

        List<Order> orders;
        if (tripId != null) {
            if (status != null) {
                orders = deliveryRepository.findByTripIdAndDeliveryStatus(tripId, status);
            } else {
                orders = deliveryRepository.findByTripId(tripId);
            }
        } else if (status != null && districtEnum != null) {
            orders = deliveryRepository.findByDeliveryStatusAndDistrict(status, districtEnum);
        } else if (status != null) {
            orders = deliveryRepository.findByDeliveryStatus(status);
        } else if (districtEnum != null) {
            orders = deliveryRepository.findByDeliveryStatusNotNullAndDistrict(districtEnum);
        } else {
            orders = deliveryRepository.findByDeliveryStatusNotNull();
        }
        return orders.stream().map(this::toDeliveryResponse).toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<DeliveryResponse> getDeliveriesPaginated(DeliveryStatus status, String district, UUID tripId,
                                                                Integer closedWithinDays, Pageable pageable) {
        District districtEnum = (district != null && !district.isBlank())
                ? District.fromDisplayName(district)
                : null;

        Page<Order> ordersPage;
        if (tripId != null) {
            if (status != null) {
                ordersPage = deliveryRepository.findByTripIdAndDeliveryStatusPaged(tripId, status, pageable);
            } else {
                ordersPage = deliveryRepository.findByTripIdPaged(tripId, pageable);
            }
        } else if (status != null && districtEnum != null) {
            ordersPage = deliveryRepository.findByDeliveryStatusAndDistrictPaged(status, districtEnum, pageable);
        } else if (status != null) {
            ordersPage = deliveryRepository.findByDeliveryStatusPaged(status, pageable);
        } else if (districtEnum != null) {
            ordersPage = deliveryRepository.findByDeliveryStatusNotNullAndDistrictPaged(districtEnum, pageable);
        } else if (closedWithinDays != null) {
            // Everything still open, plus what was delivered or closed lately, so a board doesn't grow for ever.
            ordersPage = deliveryRepository.findOpenOrRecentlyClosed(
                    List.of(DeliveryStatus.DELIVERED, DeliveryStatus.FAILED_PERMANENT),
                    LocalDateTime.now().minusDays(Math.max(0, closedWithinDays)), pageable);
        } else {
            ordersPage = deliveryRepository.findByDeliveryStatusNotNullPaged(pageable);
        }
        Map<UUID, LocalDateTime> failedAt = latestFailures(ordersPage.getContent());
        return PageResponse.from(ordersPage.map(order -> {
            DeliveryResponse response = toDeliveryResponse(order);
            response.setFailedAt(failedAt.get(order.getId()));
            return response;
        }));
    }

    /** When each order that is failed now last failed, read once for the whole page. */
    private Map<UUID, LocalDateTime> latestFailures(List<Order> orders) {
        List<UUID> failed = orders.stream()
                .filter(o -> o.getDeliveryStatus() == DeliveryStatus.FAILED || o.getDeliveryStatus() == DeliveryStatus.FAILED_PERMANENT)
                .map(Order::getId).toList();
        if (failed.isEmpty()) {
            return Map.of();
        }
        return deliveryFailureRepository.findLatestByOrderIds(failed).stream()
                .collect(Collectors.toMap(row -> (UUID) row[0], row -> (LocalDateTime) row[1]));
    }

    @Transactional(readOnly = true)
    public List<DeliveryResponse> getMyDeliveries() {
        return getMyDeliveries(false);
    }

    @Transactional(readOnly = true)
    public List<DeliveryResponse> getMyDeliveries(boolean includeCompleted) {
        UUID userId = securityService.getCurrentUserId();

        if (!driverRepository.existsByUserId(userId)) {
            throw new AccessDeniedException("Only drivers can access their deliveries");
        }

        List<Order> orders;
        if (includeCompleted) {
            orders = deliveryRepository.findByDeliveryAssignedToId(userId);
        } else {
            List<DeliveryStatus> activeStatuses = List.of(
                    DeliveryStatus.ASSIGNED, DeliveryStatus.PICKED_UP, DeliveryStatus.IN_TRANSIT);
            orders = deliveryRepository.findByDeliveryAssignedToIdAndActiveStatuses(userId, activeStatuses);
        }
        return orders.stream().map(this::toDeliveryResponse).toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<DeliveryResponse> getMyDeliveriesPaginated(boolean includeCompleted, Pageable pageable) {
        UUID userId = securityService.getCurrentUserId();

        if (!driverRepository.existsByUserId(userId)) {
            throw new AccessDeniedException("Only drivers can access their deliveries");
        }

        Page<Order> ordersPage;
        if (includeCompleted) {
            ordersPage = deliveryRepository.findByDeliveryAssignedToIdPaged(userId, pageable);
        } else {
            List<DeliveryStatus> activeStatuses = List.of(
                    DeliveryStatus.ASSIGNED, DeliveryStatus.PICKED_UP, DeliveryStatus.IN_TRANSIT);
            ordersPage = deliveryRepository.findByDeliveryAssignedToIdAndActiveStatusesPaged(userId, activeStatuses, pageable);
        }
        return PageResponse.from(ordersPage.map(this::toDeliveryResponse));
    }

    @Transactional(readOnly = true)
    public Result<DeliveryResponse> getDeliveryDetail(UUID orderId) {
        Order order = orderRepository.findByIdWithDetails(orderId)
                .orElseGet(() -> null);

        if (order == null) {
            return Result.<DeliveryResponse>notFound("Order", "id", orderId);
        }

        if (order.getDeliveryStatus() == null) {
            return Result.<DeliveryResponse>notFound("Delivery", "orderId", orderId);
        }

        // A driver may only open their own deliveries: these carry the customer's address, phone and proof.
        if (!securityService.isAdmin() && (order.getDeliveryAssignedTo() == null
                || !order.getDeliveryAssignedTo().getId().equals(securityService.getCurrentUserId()))) {
            throw new AccessDeniedException("You can only view deliveries assigned to you");
        }

        return Result.ok(toDeliveryResponse(order));
    }

    /**
     * Derive driver availability from actual active delivery count.
     * Must be called within an active transaction.
     * <p>
     * Rules (see DRIVER_ASSIGNMENT.md):
     * AVAILABLE — 0 orders with status ASSIGNED / PICKED_UP / IN_TRANSIT
     * ON_TRIP   — ≥1 orders with status ASSIGNED / PICKED_UP / IN_TRANSIT
     * <p>
     * Public so that trip completion/cancellation can refresh availability
     * after detaching unresolved orders (which never pass through
     * {@link #updateDeliveryStatus}).
     */
    public void recalculateDriverAvailability(UUID driverUserId) {
        List<DeliveryStatus> activeStatuses = List.of(
                DeliveryStatus.ASSIGNED, DeliveryStatus.PICKED_UP, DeliveryStatus.IN_TRANSIT);
        long activeCount = deliveryRepository.countByDeliveryAssignedToIdAndDeliveryStatusIn(
                driverUserId, activeStatuses);
        DriverAvailability newAvailability = activeCount > 0
                ? DriverAvailability.ON_TRIP
                : DriverAvailability.AVAILABLE;
        driverRepository.findByUserId(driverUserId)
                .filter(driver -> driver.getAvailability() != DriverAvailability.SUSPENDED)
                .ifPresent(driver -> {
            driver.setAvailability(newAvailability);
            driverRepository.save(driver);
        });
    }

    private DeliveryResponse toDeliveryResponse(Order order) {
        DeliveryResponse response = new DeliveryResponse();
        response.setOrderId(order.getId());
        response.setOrderNumber(order.getOrderNumber());
        response.setOrderStatus(order.getStatus());
        if (order.getCustomer() != null) {
            response.setCustomerName(order.getCustomer().getFirstName() + " " + order.getCustomer().getLastName());
            response.setCustomerPhone(order.getCustomer().getPhoneNumber());
            if (order.getCustomer().getAddress() != null) {
                var addr = order.getCustomer().getAddress();
                response.setCustomerStreet(addr.getStreet());
                response.setCustomerAddressLine2(addr.getAddressLine2());
                response.setCustomerCity(addr.getCity());
                response.setCustomerPostalCode(addr.getPostalCode());
                response.setCustomerDistrict(addr.getDistrict() != null ? addr.getDistrict().getDisplayName() : null);
                response.setCustomerCountry(addr.getCountry());
            }
        }
        response.setDistrict(order.getDistrict());
        response.setStatus(order.getDeliveryStatus());
        if (order.getDeliveryAssignedTo() != null) {
            response.setDriverId(order.getDeliveryAssignedTo().getId());
            response.setDriverName(order.getDeliveryAssignedTo().getFirstName() + " " + order.getDeliveryAssignedTo().getLastName());
        }
        if (order.getTrip() != null) {
            response.setTripId(order.getTrip().getId());
            response.setTripName(order.getTrip().getName());
        }
        response.setScheduledDate(order.getDeliveryScheduledDate());
        response.setNotes(order.getNotes());
        response.setDeliveryNotes(order.getDeliveryNotes());
        response.setDriverNotes(order.getDriverNotes());
        response.setDeliveredAt(order.getDeliveredAt());
        response.setDeliveryFailureReason(order.getDeliveryFailureReason());
        response.setDeliveryPhotoUrl(order.getDeliveryPhotoUrl());
        response.setDeliverySignatureUrl(order.getDeliverySignatureUrl());
        response.setTotalAmount(order.getTotalAmount());
        // Money only: a bill discount is never given back.
        response.setPaidAmount(order.getPaidAmount().subtract(order.getBillDiscount()));
        response.setOutstandingBalance(order.getOutstandingBalance());
        response.setPaymentStatus(order.getPaymentStatus());
        response.setCreatedAt(order.getCreatedAt());
        return response;
    }

    public void sendDeliveryStatusNotification(Order order, DeliveryStatus newStatus) {
        sendDeliveryNotifications(order, newStatus);
    }

    private void sendDriverStatusPush(UUID driverUserId, Order order,
                                       DeliveryStatus previousStatus, DeliveryStatus newStatus) {
        driverRepository.findByUserId(driverUserId)
                .filter(d -> d.getFcmToken() != null)
                .ifPresent(d -> {
                    String title;
                    String body;
                    String type;

                    if (previousStatus == DeliveryStatus.FAILED && newStatus == DeliveryStatus.PENDING) {
                        title = "Delivery #" + order.getOrderNumber() + " Reopened";
                        body = "Delivery " + order.getOrderNumber() + " has been reopened. You can retry now.";
                        type = "delivery_retry";
                    } else if (newStatus == DeliveryStatus.FAILED || newStatus == DeliveryStatus.FAILED_PERMANENT) {
                        return;
                    } else {
                        String statusLabel = switch (newStatus) {
                            case PICKED_UP -> "Picked Up";
                            case IN_TRANSIT -> "In Transit";
                            case DELIVERED -> "Delivered";
                            case PENDING -> "Pending";
                            default -> null;
                        };
                        if (statusLabel == null) return;
                        title = "Delivery #" + order.getOrderNumber() + " " + statusLabel;
                        body = "Your delivery " + order.getOrderNumber() + " has been updated to " + statusLabel + ".";
                        type = "delivery_status";
                    }

                    notificationPort.sendPush(new PushRequest(
                            d.getFcmToken(), title, body,
                            Map.of("type", type,
                                    "orderId", order.getId().toString(),
                                    "orderNumber", order.getOrderNumber(),
                                    "status", newStatus.name())
                    ));
                });
    }

    private static boolean isAgentsOwnOrder(Order order) {
        return order.getAgent() != null && order.getCreatedBy() != null
                && order.getCreatedBy().getId().equals(order.getAgent().getUser().getId());
    }

    /** The end of a delivery matters to the agent who sold the order: delivered or failed. */
    private void alertAgent(Order order, DeliveryStatus newStatus) {
        var agent = order.getAgent();
        if (agent == null) return;
        String outcome = switch (newStatus) {
            case DELIVERED -> "delivered";
            case FAILED -> "delivery failed";
            case FAILED_PERMANENT -> "delivery cancelled";
            default -> null;
        };
        if (outcome == null) return;

        String customerName = order.getCustomer() != null ? order.getCustomer().getFirstName() : "Walk-in";
        String reason = newStatus == DeliveryStatus.DELIVERED ? null : order.getDeliveryFailureReason();
        String message = order.getOrderNumber() + ", " + customerName;
        if (reason != null && message.length() + reason.length() + 2 <= 40) {
            message += ": " + reason;
        }
        pushNotifier.notify(agent.getUser(), agent.getFcmToken(),
                newStatus == DeliveryStatus.DELIVERED ? AlertType.ORDER_STATUS_CHANGED : AlertType.DELIVERY_FAILED,
                "Order " + outcome, message, order.getId(), "order");
    }

    private void sendDeliveryNotifications(Order order, DeliveryStatus newStatus) {
        alertAgent(order, newStatus);

        if (order.getCustomer() != null) {
            String statusLabel = switch (newStatus) {
                case DELIVERED -> "Delivered";
                case FAILED -> "Failed";
                case FAILED_PERMANENT -> "Failed Permanently";
                default -> null;
            };

            if (statusLabel != null) {
                String reason = order.getDeliveryFailureReason();
                String reasonHtml = reason != null ? HtmlUtils.htmlEscape(reason) : null;
                String messageHtml = switch (newStatus) {
                    case DELIVERED -> "<p style=\"font-size:15px;line-height:23px;\">Order <strong>"
                            + order.getOrderNumber() + "</strong> was delivered. If anything isn’t right, tell us.</p>";
                    case FAILED -> "<p style=\"font-size:15px;line-height:23px;\">We couldn’t deliver order <strong>"
                            + order.getOrderNumber() + "</strong> today."
                            + (reason != null ? " Reason: " + reasonHtml + "." : "") + " We’ll get in touch to arrange another try.</p>";
                    case FAILED_PERMANENT -> "<p style=\"font-size:15px;line-height:23px;\">We couldn’t deliver order <strong>"
                            + order.getOrderNumber() + "</strong>."
                            + (reason != null ? " Reason: " + reasonHtml + "." : "") + " Please get in touch.</p>";
                    default -> "";
                };
                String messageTxt = switch (newStatus) {
                    case DELIVERED -> "Order " + order.getOrderNumber() + " was delivered.";
                    case FAILED -> "We couldn’t deliver " + order.getOrderNumber() + " today.";
                    case FAILED_PERMANENT -> "We couldn’t deliver " + order.getOrderNumber() + ". Please get in touch.";
                    default -> "";
                };

                Map<String, String> p = new HashMap<>();
                p.put("firstName", order.getCustomer().getFirstName());
                p.put("orderNumber", order.getOrderNumber());
                p.put("statusLabel", statusLabel);
                p.put("messageBlock", messageHtml);
                p.put("messageBlockTxt", messageTxt);
                String subject = "Delivery " + statusLabel + " – " + order.getOrderNumber();
                notificationPort.notifyCustomer(order.getCustomer(), subject,
                        "delivery-status-customer", p, Set.of("messageBlock"));
            }
        }

        if (newStatus == DeliveryStatus.FAILED || newStatus == DeliveryStatus.FAILED_PERMANENT) {
            String prefix = newStatus == DeliveryStatus.FAILED_PERMANENT ? "Delivery Permanently Failed" : "Delivery Failed";
            String subject = prefix + " – " + order.getOrderNumber();
            String reason = order.getDeliveryFailureReason();
            String msg = reason != null
                    ? "Delivery of order %s has %sfailed.\nReason: %s"
                    .formatted(order.getOrderNumber(),
                            newStatus == DeliveryStatus.FAILED_PERMANENT ? "permanently " : "", reason)
                    : "Delivery of order %s has %sfailed."
                    .formatted(order.getOrderNumber(),
                            newStatus == DeliveryStatus.FAILED_PERMANENT ? "permanently " : "");
            // The agent who placed it is told below, on their phone too.
            if (order.getCreatedBy() != null && !isAgentsOwnOrder(order)) {
                notificationPort.createInternalAlert(order.getCreatedBy(), subject, msg,
                        AlertType.DELIVERY_FAILED, order.getId(), "order");
            }

            userRepository.findByRoleIn(List.of(RoleType.ADMIN, RoleType.SUPER_ADMIN)).stream()
                    .filter(admin -> order.getCreatedBy() == null || !admin.getId().equals(order.getCreatedBy().getId()))
                    .forEach(admin -> notificationPort.createInternalAlert(admin, subject, msg,
                            AlertType.DELIVERY_FAILED, order.getId(), "order"));

            if (order.getDeliveryAssignedTo() != null) {
                driverRepository.findByUserId(order.getDeliveryAssignedTo().getId())
                        .filter(d -> d.getFcmToken() != null)
                        .ifPresent(d -> {
                            String title;
                            String body;
                            String type;
                            if (newStatus == DeliveryStatus.FAILED_PERMANENT) {
                                title = "Delivery #" + order.getOrderNumber() + " Permanently Failed";
                                body = reason != null
                                        ? "Your delivery has been permanently failed. Reason: " + reason
                                        : "Your delivery has been permanently failed.";
                                type = "delivery_failed_permanent";
                            } else {
                                title = "Delivery #" + order.getOrderNumber() + " Failed";
                                body = reason != null
                                        ? "Your delivery attempt failed. Reason: " + reason
                                        : "Your delivery attempt failed. Tap to retry.";
                                type = "delivery_failed";
                            }
                            notificationPort.sendPush(new PushRequest(
                                    d.getFcmToken(), title, body,
                                    Map.of("type", type,
                                            "orderId", order.getId().toString(),
                                            "orderNumber", order.getOrderNumber())
                            ));
                        });
            }
        }
    }
}
