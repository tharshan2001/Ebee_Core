package com.ebee.shop.service;

import com.ebee.alert.enums.AlertType;
import com.ebee.common.dto.GeoPoint;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.entity.LocationSource;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.customer.service.CustomerService;
import com.ebee.notification.NotificationPort;
import com.ebee.order.dto.OnlineQuote;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.repository.OrderRepository;
import com.ebee.order.service.OrderService;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.shop.dto.ShopExtras;
import com.ebee.shop.dto.ShopRequests;
import com.ebee.shop.dto.ShopResponses;
import com.ebee.user.enums.RoleType;
import com.ebee.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** What a signed-in customer can do. Everything is scoped by the phone their session proved. */
@Service
public class ShopService {

    /** Orders not yet confirmed by the office: more than this and the phone has to talk to us. */
    static final int UNCONFIRMED_LIMIT = 3;

    private final CustomerRepository customers;
    private final CustomerService customerService;
    private final OrderRepository orders;
    private final OrderService orderService;
    private final ProductRepository products;
    private final UserRepository users;
    private final NotificationPort notifications;

    public ShopService(CustomerRepository customers, CustomerService customerService, OrderRepository orders,
                       OrderService orderService, ProductRepository products, UserRepository users,
                       NotificationPort notifications) {
        this.customers = customers;
        this.customerService = customerService;
        this.orders = orders;
        this.orderService = orderService;
        this.products = products;
        this.users = users;
        this.notifications = notifications;
    }

    @Transactional(readOnly = true)
    public ShopResponses.Me me(String phone) {
        Customer customer = customers.findByPhoneNumber(phone).orElse(null);
        if (customer == null) {
            return new ShopResponses.Me(phone, null, null, null, false);
        }
        Address address = customer.getAddress();
        return new ShopResponses.Me(phone,
                (customer.getFirstName() + " " + customer.getLastName()).trim(),
                address != null && address.getDistrict() != null ? address.getDistrict().getDisplayName() : null,
                address != null ? address.getStreet() : null,
                address != null && address.pinned());
    }

    @Transactional
    public ShopResponses.Me saveDetails(String phone, ShopRequests.Details details) {
        District district = District.fromDisplayName(details.district());
        customerService.saveOnlineDetails(phone, details.name(), district, details.address().trim());
        pin(phone, details.location());
        return me(phone);
    }

    @Transactional
    public ShopResponses.Me removeLocation(String phone) {
        customers.findByPhoneNumber(phone).map(Customer::getAddress).ifPresent(Address::clearPin);
        return me(phone);
    }

    private void pin(String phone, GeoPoint location) {
        if (location != null && location.precise()) {
            customers.findByPhoneNumber(phone).map(Customer::getAddress)
                    .ifPresent(address -> address.pin(location, LocationSource.CUSTOMER));
        }
    }

    /** The order keeps its own copy, so a later change of address does not move it. */
    private void pinOrder(UUID orderId, String phone, GeoPoint location) {
        Order order = orders.findById(orderId).orElseThrow();
        if (location != null && location.precise()) {
            order.setDeliveryLatitude(location.latitude());
            order.setDeliveryLongitude(location.longitude());
            order.setDeliveryAccuracy(location.accuracy());
            order.setDeliveryLocationSource(LocationSource.CUSTOMER);
            order.setDeliveryLocatedAt(LocalDateTime.now());
            return;
        }
        customers.findByPhoneNumber(phone).map(Customer::getAddress).filter(Address::pinned).ifPresent(address -> {
            order.setDeliveryLatitude(address.getLatitude());
            order.setDeliveryLongitude(address.getLongitude());
            order.setDeliveryAccuracy(address.getLocationAccuracy());
            order.setDeliveryLocationSource(address.getLocationSource());
            order.setDeliveryLocatedAt(address.getLocatedAt());
        });
    }

    private boolean hasAddress(String phone) {
        Address address = customers.findByPhoneNumber(phone).map(Customer::getAddress).orElse(null);
        return address != null && address.getDistrict() != null
                && address.getStreet() != null && !address.getStreet().isBlank();
    }

    @Transactional
    public ShopResponses.ShopOrder placeOrder(String phone, ShopRequests.PlaceOrder request) {
        // One order at a time per phone, or two at the same moment both pass the limit below.
        orders.lockNumbering("shop-order:" + phone);
        customers.findByPhoneNumber(phone).ifPresent(customer -> {
            long waiting = orders.findByCustomerIdWithDetails(customer.getId()).stream()
                    .filter(order -> order.getCreatedBy() == null && order.getStatus() == OrderStatus.PENDING)
                    .map(Order::getId).distinct().count();
            if (waiting >= UNCONFIRMED_LIMIT) {
                throw new IllegalStateException(
                        "You have " + waiting + " orders waiting for our call. We will ring you before you add more.");
            }
        });

        requireSellable(request.items());

        // An address already on record is where it goes. Only the customer's account pages change it.
        if (!hasAddress(phone)) {
            saveDetails(phone, request.details());
        } else {
            pin(phone, request.details().location());
        }

        OrderRequest order = new OrderRequest();
        order.setCustomerPhoneNumber(phone);
        order.setPaymentMethod(PaymentMethod.COD);
        order.setNotes("Online order: call " + phone + " to confirm");
        order.setItems(request.items().stream().map(ShopService::toItem).toList());
        OrderResponse placed = orderService.createOnlineOrder(order, request.voucherCode());

        pinOrder(placed.getId(), phone, request.details().location());

        String message = "Call " + phone + " to confirm before packing.";
        users.findByRoleIn(List.of(RoleType.ADMIN, RoleType.SUPER_ADMIN)).forEach(admin ->
                notifications.createInternalAlert(admin, "Online order: " + placed.getOrderNumber(), message,
                        AlertType.ORDER_CREATED, placed.getId(), "order"));

        return order(phone, placed.getId());
    }

    /** What the cart would cost delivered to a district, without ordering. */
    @Transactional
    public OnlineQuote quote(String phone, ShopExtras.Quote request) {
        requireSellable(request.items());
        return orderService.quoteOnlineOrder(request.items().stream().map(ShopService::toItem).toList(),
                District.fromDisplayName(request.district()), request.voucherCode(), phone);
    }

    private void requireSellable(List<ShopRequests.Line> lines) {
        var byCode = products.findByItemCodeIn(lines.stream().map(ShopRequests.Line::itemCode).toList())
                .stream().collect(Collectors.toMap(Product::getItemCode, Function.identity()));
        for (ShopRequests.Line line : lines) {
            Product product = byCode.get(line.itemCode());
            if (product == null || Boolean.TRUE.equals(product.getNotForSelling())) {
                throw new IllegalArgumentException("Something in your cart is no longer sold");
            }
        }
    }

    private static OrderItemRequest toItem(ShopRequests.Line line) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(line.itemCode());
        item.setQuantity(java.math.BigDecimal.valueOf(line.quantity()));
        return item;
    }

    @Transactional(readOnly = true)
    public List<ShopResponses.ShopOrder> orders(String phone) {
        return customers.findByPhoneNumber(phone)
                .map(customer -> orders.findByCustomerIdWithDetails(customer.getId()).stream()
                        .distinct()
                        .sorted(Comparator.comparing(Order::getCreatedAt).reversed())
                        .map(ShopService::toShopOrder)
                        .toList())
                .orElseGet(List::of);
    }

    /** Someone else's order is "not found", the same as one that does not exist. */
    @Transactional(readOnly = true)
    public ShopResponses.ShopOrder order(String phone, UUID id) {
        UUID customerId = customers.findByPhoneNumber(phone).map(Customer::getId).orElse(null);
        return orders.findById(id)
                .filter(order -> order.getCustomer() != null && order.getCustomer().getId().equals(customerId))
                .map(ShopService::toShopOrder)
                .orElseThrow(() -> new com.ebee.common.exception.ResourceNotFoundException("Order", "id", id));
    }

    private static ShopResponses.ShopOrder toShopOrder(Order order) {
        return new ShopResponses.ShopOrder(order.getId(), order.getOrderNumber(), order.getStatus().name(),
                order.getDeliveryStatus() != null ? order.getDeliveryStatus().name() : null,
                order.getTotalAmount(), order.getDeliveryFee(), order.getVoucherDiscount(), order.getCreatedAt(),
                order.getItems().stream().map(item -> new ShopResponses.Item(
                        item.getProduct() != null ? item.getProduct().getId() : null,
                        item.getProduct() != null ? item.getProduct().getName() : "Item",
                        item.getQuantity(), item.getUnitPrice(), item.getSubtotal())).toList());
    }
}
