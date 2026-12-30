package com.ebee.order.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.agent.entity.Agent;
import com.ebee.agent.repository.AgentRepository;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.combo.entity.Combo;
import com.ebee.combo.entity.ComboItem;
import com.ebee.combo.entity.ComboRule;
import com.ebee.combo.enums.ComboRuleType;
import com.ebee.combo.repository.ComboRepository;
import com.ebee.commission.service.CommissionCalculationService;
import com.ebee.commission.service.CommissionLifecycleService;
import com.ebee.common.enums.District;
import com.ebee.common.response.PageResponse;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.enums.DuesChangeType;
import com.ebee.customer.event.CustomerDuesChangedEvent;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.customer.service.CustomerService;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.inventory.service.InventoryService;
import com.ebee.commission.entity.Commission;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import com.ebee.order.dto.GiveDiscountRequest;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderPreviewRequest;
import com.ebee.order.dto.OnlineQuote;
import com.ebee.order.dto.OrderPreviewResponse;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.dto.PaymentResponse;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.dto.ReturnItemRequest;
import com.ebee.order.dto.ReturnOrderItemRequest;
import com.ebee.order.dto.UseAdvanceRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.OrderItem;
import com.ebee.order.entity.Payment;
import com.ebee.order.enums.OrderSource;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.event.OrderStatusChangedEvent;
import com.ebee.order.exception.DuplicateOrderNumberException;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.order.mapper.OrderMapper;
import com.ebee.order.repository.OrderRepository;
import com.ebee.order.repository.PaymentRepository;
import com.ebee.order.util.OrderItemSummaryBuilder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Recover;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final AgentRepository agentRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final OrderMapper orderMapper;
    private final SecurityService securityService;
    private final InventoryService inventoryService;
    private final OrderNumberService orderNumberService;
    private final CommissionCalculationService commissionCalculationService;
    private final CustomerRepository customerRepository;
    private final CustomerService customerService;
    private final OrderNotificationService orderNotificationService;
    private final AuditLogService auditLogService;
    private final OrderPaymentService orderPaymentService;
    private final OrderPdfService orderPdfService;
    private final LedgerService ledgerService;
    private final com.ebee.tax.service.TaxService taxService;
    private final com.ebee.tax.service.VatService vatService;
    private final com.ebee.finance.service.MoneyAccountService moneyAccountService;
    private final com.ebee.location.service.LocationService locationService;
    private final com.ebee.order.repository.OrderItemLotRepository orderItemLotRepository;
    private final com.ebee.pricing.service.PricingService pricingService;
    private final ComboRepository comboRepository;
    private final PaymentRepository paymentRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final OrderQueryService orderQueryService;
    private final OrderLifecycleService orderLifecycleService;
    private final OnlineCharges onlineCharges;
    private final OrderDiscountService orderDiscountService;

    @Retryable(retryFor = DuplicateOrderNumberException.class, maxAttempts = 5, backoff = @Backoff(delay = 50, multiplier = 2))
    @Transactional
    @Override
    public OrderResponse createOrder(OrderRequest request) {
        return place(request, resolveAgent(request.getAgentCode()), resolveCurrentUser(), null);
    }

    @Retryable(retryFor = DuplicateOrderNumberException.class, maxAttempts = 5, backoff = @Backoff(delay = 50, multiplier = 2))
    @Transactional
    @Override
    public OrderResponse createOnlineOrder(OrderRequest request, String voucherCode) {
        return place(request, null, null, new Online(voucherCode));
    }

    /** Present only for orders the customer placed themselves. */
    private record Online(String voucherCode) {}

    @Transactional
    @Override
    public OnlineQuote quoteOnlineOrder(List<OrderItemRequest> items, District district, String voucherCode, String phone) {
        CreationContext ctx = new CreationContext();
        ctx.preview = true;
        var taxSettings = taxService.getSettings();
        ctx.vatOn = taxSettings.isVatRegistered();
        ctx.pricesIncludeTax = taxSettings.isPricesIncludeTax();
        ctx.location = locationService.resolve(null, null);
        ctx.order = Order.builder().items(new ArrayList<>()).build();
        processRegularItems(items, ctx);
        onlineCharges.apply(ctx.order, district, voucherCode, phone, false);

        List<OnlineQuote.Line> lines = ctx.order.getItems().stream()
                .map(item -> new OnlineQuote.Line(item.getProduct().getItemCode(), item.getUnitPrice(), item.getSubtotal()))
                .toList();
        BigDecimal itemsTotal = ctx.order.getTotalAmount().subtract(ctx.order.getDeliveryFee())
                .add(ctx.order.getVoucherDiscount());
        return new OnlineQuote(lines, itemsTotal, ctx.order.getVoucherDiscount(), ctx.order.getDeliveryFee(),
                ctx.order.getTotalAmount());
    }

    private OrderResponse place(OrderRequest request, Agent agent, User createdBy, Online online) {
        requireBillDiscountAllowed(request);
        CreationContext ctx = new CreationContext();
        var taxSettings = taxService.getSettings();
        ctx.vatOn = taxSettings.isVatRegistered();
        ctx.pricesIncludeTax = taxSettings.isPricesIncludeTax();

        ctx.agent = agent;
        ctx.currentUser = createdBy;
        ctx.customer = customerService.findByPhone(request.getCustomerPhoneNumber());
        // Ship from: chosen location, else the agent's home location, else the default (L1).
        ctx.location = locationService.resolve(request.getLocationId(),
                ctx.agent != null && ctx.agent.getLocation() != null ? ctx.agent.getLocation().getId() : null);

        District district = resolveDistrict(ctx.customer);
        OrderSource orderSource = ctx.agent != null ? OrderSource.AGENT : OrderSource.DIRECT;
        ctx.orderNumber = orderNumberService.generateOrderNumber(district, orderSource);

        ctx.order = Order.builder()
                .agent(ctx.agent)
                .customer(ctx.customer)
                .createdBy(ctx.currentUser)
                .orderNumber(ctx.orderNumber)
                .notes(request.getNotes())
                .status(OrderStatus.PENDING)
                .orderSource(orderSource)
                .location(ctx.location)
                .paymentMethod(request.getPaymentMethod())
                .items(new ArrayList<>())
                .build();

        ItemProcessing split = splitItems(request.getItems());
        processRegularItems(split.regularItems(), ctx);
        processComboItems(split.comboItems(), ctx);

        ctx.rowLots = inventoryService.deductStockWithLots(ctx.location.getId(),
                ctx.stockProductIds, ctx.stockQuantities, ctx.stockNotes);
        applyLineCosts(ctx, ctx.rowLots.stream().map(row -> row.stream()
                .map(com.ebee.inventory.dto.LotAllocation::cost).reduce(BigDecimal.ZERO, BigDecimal::add)).toList());

        ctx.order.setTotalAmount(ctx.totalAmount);
        ctx.order.setTaxTotal(ctx.taxTotal);
        if (online != null) {
            onlineCharges.apply(ctx.order, district, online.voucherCode(), request.getCustomerPhoneNumber(), true);
        }
        orderPaymentService.initPayment(ctx.order, request.getPaymentMethod(),
                request.getPaidAmount(), request.getChequeNumber(), request.getProofFileUrl());

        Order savedOrder;
        try {
            savedOrder = orderRepository.save(ctx.order);
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateOrderNumber(ex)) {
                throw new DuplicateOrderNumberException("Duplicate order number: " + ctx.order.getOrderNumber(), ex);
            }
            throw ex;
        }

        recordPostSaveOperations(savedOrder, ctx, request);

        return orderMapper.toResponse(savedOrder);
    }

    @Transactional(readOnly = true)
    @Override
    public OrderPreviewResponse previewOrder(OrderPreviewRequest request) {
        CreationContext ctx = new CreationContext();
        ctx.preview = true;
        var taxSettings = taxService.getSettings();
        ctx.vatOn = taxSettings.isVatRegistered();
        ctx.pricesIncludeTax = taxSettings.isPricesIncludeTax();
        ctx.agent = resolveAgent(request.getAgentCode());
        String phone = request.getCustomerPhoneNumber();
        ctx.customer = phone == null || phone.isBlank() ? null : customerService.findByPhone(phone);
        ctx.location = locationService.resolve(request.getLocationId(),
                ctx.agent != null && ctx.agent.getLocation() != null ? ctx.agent.getLocation().getId() : null);
        ctx.order = Order.builder().items(new ArrayList<>()).build();

        // One item at a time, so each priced line matches its place in the request.
        List<OrderPreviewResponse.Line> lines = new ArrayList<>();
        for (OrderItemRequest item : request.getItems()) {
            int next = ctx.order.getItems().size();
            if (item.getComboId() != null) {
                processComboItems(List.of(item), ctx);
            } else {
                processRegularItems(List.of(item), ctx);
            }
            OrderItem priced = ctx.order.getItems().get(next);
            lines.add(new OrderPreviewResponse.Line(
                    priced.getUnitPrice(), priced.getOriginalUnitPrice(),
                    ctx.productPrices.getOrDefault(priced, priced.getUnitPrice()), priced.getSubtotal()));
        }
        return new OrderPreviewResponse(lines, ctx.totalAmount, ctx.taxTotal, findShortages(ctx));
    }

    private List<OrderPreviewResponse.Shortage> findShortages(CreationContext ctx) {
        Map<UUID, BigDecimal> needed = new LinkedHashMap<>();
        for (int i = 0; i < ctx.stockProductIds.size(); i++) {
            needed.merge(ctx.stockProductIds.get(i), ctx.stockQuantities.get(i), BigDecimal::add);
        }
        Map<UUID, BigDecimal> available = inventoryService.availableAt(ctx.location.getId(), needed.keySet());
        Map<UUID, String> names = productRepository.findAllById(needed.keySet()).stream()
                .collect(Collectors.toMap(Product::getId, Product::getName));
        return needed.entrySet().stream()
                .filter(e -> e.getValue().compareTo(available.getOrDefault(e.getKey(), BigDecimal.ZERO)) > 0)
                .map(e -> new OrderPreviewResponse.Shortage(names.get(e.getKey()), e.getValue(),
                        available.getOrDefault(e.getKey(), BigDecimal.ZERO)))
                .toList();
    }

    private static class CreationContext {
        Agent agent;
        User currentUser;
        Customer customer;
        Order order;
        String orderNumber;
        List<UUID> stockProductIds = new ArrayList<>();
        List<BigDecimal> stockQuantities = new ArrayList<>();
        List<String> stockNotes = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;
        com.ebee.location.entity.Location location;
        /** Batches each stock row came from (same order as stockProductIds). */
        List<List<com.ebee.inventory.dto.LotAllocation>> rowLots = List.of();
        boolean vatOn;
        boolean pricesIncludeTax = true;
        BigDecimal taxTotal = BigDecimal.ZERO;
        Map<UUID, BigDecimal> rateCache = new java.util.HashMap<>();
        /** Which stock rows (indexes into stockProductIds) belong to each order line. */
        Map<OrderItem, List<Integer>> lineRows = new java.util.IdentityHashMap<>();
        /** Each line's price after the product's own discount, before any extra one given on this order. */
        Map<OrderItem, BigDecimal> productPrices = new java.util.IdentityHashMap<>();
        /** A preview reports shortages for the whole order instead of failing on the first. */
        boolean preview;
    }

    /** Which batches each saved order line took (recalls, and returns back to the same lot). */
    private void recordSoldLots(CreationContext ctx) {
        List<com.ebee.order.entity.OrderItemLot> lots = new ArrayList<>();
        ctx.lineRows.forEach((item, rows) -> {
            for (int row : rows) {
                if (row >= ctx.rowLots.size()) {
                    continue;
                }
                for (var a : ctx.rowLots.get(row)) {
                    lots.add(new com.ebee.order.entity.OrderItemLot(item, a.productId(),
                            a.layer() != null ? a.layer().getId() : null,
                            a.layer() != null ? a.layer().getLotNumber() : null,
                            a.layer() != null ? a.layer().getExpiryDate() : null,
                            a.quantity(), a.unitCost()));
                }
            }
        });
        if (!lots.isEmpty()) {
            orderItemLotRepository.saveAll(lots);
        }
    }

    /** costPrice = actual FIFO cost of the stock this line consumed, per unit of the line. */
    private static void applyLineCosts(CreationContext ctx, List<BigDecimal> rowCosts) {
        ctx.lineRows.forEach((item, rows) -> {
            BigDecimal total = BigDecimal.ZERO;
            for (int row : rows) {
                total = total.add(rowCosts.get(row));
            }
            item.setCostPrice(total.divide(item.getQuantity(), 4, RoundingMode.HALF_UP));
        });
    }

    private record ItemProcessing(List<OrderItemRequest> regularItems, List<OrderItemRequest> comboItems) {}

    private ItemProcessing splitItems(List<OrderItemRequest> items) {
        List<OrderItemRequest> regularItems = new ArrayList<>();
        List<OrderItemRequest> comboItems = new ArrayList<>();
        for (OrderItemRequest item : items) {
            if (item.getComboId() != null) {
                comboItems.add(item);
            } else {
                regularItems.add(item);
            }
        }
        return new ItemProcessing(regularItems, comboItems);
    }

    private Agent resolveAgent(String agentCode) {
        if (securityService.isAdmin()) {
            if (agentCode != null) {
                Agent agent = agentRepository.findByAgentCode(agentCode)
                        .orElseThrow(() -> new ResourceNotFoundException("Agent", "agentCode", agentCode));
                if (!Boolean.TRUE.equals(agent.getIsActive())) {
                    throw new IllegalArgumentException("Agent is not active");
                }
                return agent;
            }
            return null;
        }
        UUID userId = securityService.getCurrentUserId();
        Agent agent = agentRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Agent", "userId", userId));
        if (!Boolean.TRUE.equals(agent.getIsActive())) {
            throw new IllegalArgumentException("Agent is not active");
        }
        return agent;
    }

    private User resolveCurrentUser() {
        return userRepository.findById(securityService.getCurrentUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", securityService.getCurrentUserId()));
    }

    private District resolveDistrict(Customer customer) {
        District district = (customer.getAddress() != null) ? customer.getAddress().getDistrict() : null;
        if (district == null) {
            throw new IllegalArgumentException("Customer has no district. Update their address first.");
        }
        return district;
    }

    private void processRegularItems(List<OrderItemRequest> regularItems, CreationContext ctx) {
        if (regularItems.isEmpty()) return;

        List<String> itemCodes = regularItems.stream()
                .map(OrderItemRequest::getProductItemCode)
                .toList();
        Map<String, Product> productMap = productRepository.findByItemCodeIn(itemCodes).stream()
                .collect(Collectors.toMap(Product::getItemCode, Function.identity()));

        for (String itemCode : itemCodes) {
            Product product = productMap.get(itemCode);
            if (product == null) throw new ResourceNotFoundException("Product", "itemCode", itemCode);
            if (!Boolean.TRUE.equals(product.getIsActive())) {
                throw new IllegalArgumentException("Product is not active: " + product.getName());
            }
            if (product.isVariableHeader()) {
                throw new IllegalArgumentException("'" + product.getName() + "' has variations. Choose one of them.");
            }
            if (Boolean.TRUE.equals(product.getNotForSelling())) {
                throw new IllegalArgumentException("'" + product.getName() + "' is not for selling.");
            }
        }

        for (int i = 0; i < regularItems.size(); i++) {
            OrderItemRequest itemRequest = regularItems.get(i);
            Product product = productMap.get(itemRequest.getProductItemCode());

            if ((itemRequest.getDiscountType() == null) != (itemRequest.getDiscountValue() == null)) {
                throw new IllegalArgumentException(
                        "discountType and discountValue must both be provided together for item '"
                                + itemRequest.getProductItemCode() + "'");
            }

            String discountType = itemRequest.getDiscountType() != null ? itemRequest.getDiscountType().name() : null;
            BigDecimal rate = taxRateFor(ctx, product);
            // List price: the customer's group price (else normal price), × pack size unless the pack has its own price.
            var quote = pricingService.quote(product, ctx.customer != null ? ctx.customer.getPriceGroupId() : null,
                    itemRequest.getUnitId());
            // Discounts apply to the list price first; VAT is worked out on the result.
            var tax = com.ebee.tax.service.TaxCalculator.forUnit(
                    product.getPriceWithDiscount(quote.listPrice(), quote.unitsPerSalesUnit(), discountType,
                            itemRequest.getDiscountValue()), rate, ctx.pricesIncludeTax);
            BigDecimal originalUnitPrice = com.ebee.tax.service.TaxCalculator.forUnit(
                    quote.listPrice(), rate, ctx.pricesIncludeTax).grossUnitPrice();
            BigDecimal unitPrice = tax.grossUnitPrice();
            BigDecimal productUnitPrice = com.ebee.tax.service.TaxCalculator.forUnit(
                    product.getEffectivePrice(quote.listPrice(), quote.unitsPerSalesUnit()), rate, ctx.pricesIncludeTax).grossUnitPrice();
            BigDecimal subtotal = unitPrice.multiply(itemRequest.getQuantity()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTax = tax.unitTax().multiply(itemRequest.getQuantity()).setScale(2, RoundingMode.HALF_UP);

            OrderItem item = OrderItem.builder()
                    .order(ctx.order)
                    .product(product)
                    .quantity(itemRequest.getQuantity())
                    .unitPrice(unitPrice)
                    .originalUnitPrice(originalUnitPrice)
                    .subtotal(subtotal)
                    .discountType(discountType)
                    .discountValue(itemRequest.getDiscountValue())
                    .taxRate(tax.unitTax().signum() > 0 ? rate : null)
                    .unitTax(tax.unitTax())
                    .taxAmount(lineTax)
                    .salesUnitId(quote.productUnit() != null ? quote.productUnit().getId() : null)
                    .salesUnitName(quote.salesUnitName())
                    .unitsPerSalesUnit(quote.unitsPerSalesUnit())
                    .build();

            ctx.order.getItems().add(item);
            ctx.productPrices.put(item, productUnitPrice);
            ctx.totalAmount = ctx.totalAmount.add(subtotal);
            ctx.taxTotal = ctx.taxTotal.add(lineTax);

            ctx.lineRows.put(item, List.of(ctx.stockProductIds.size()));
            ctx.stockProductIds.add(product.getId());
            ctx.stockQuantities.add(item.toStockUnits(itemRequest.getQuantity()));
            ctx.stockNotes.add("Order " + ctx.orderNumber + " - Item " + (i + 1)
                    + (quote.productUnit() != null ? " (" + itemRequest.getQuantity() + " × " + quote.salesUnitName() + ")" : ""));
        }
    }

    private void processComboItems(List<OrderItemRequest> comboItems, CreationContext ctx) {
        for (OrderItemRequest itemRequest : comboItems) {
            Combo combo = comboRepository.findByIdWithDetails(itemRequest.getComboId())
                    .orElseThrow(() -> new ResourceNotFoundException("Combo", "id", itemRequest.getComboId()));
            validateCombo(combo);

            ComboRule rule = combo.getRule();
            BigDecimal qty = itemRequest.getQuantity();
            List<UUID> comboStockProductIds = new ArrayList<>();
            List<BigDecimal> comboStockQuantities = new ArrayList<>();
            List<String> comboStockNotes = new ArrayList<>();

            for (ComboItem ci : combo.getItems()) {
                comboStockProductIds.add(ci.getProduct().getId());
                comboStockQuantities.add(ci.getQuantity().multiply(qty));
                comboStockNotes.add("Order " + ctx.orderNumber + " - Combo " + combo.getName()
                        + " - " + ci.getProduct().getName());
            }

            if (rule != null && rule.getRuleType() == ComboRuleType.FREE_PRODUCT
                    && !Boolean.TRUE.equals(itemRequest.getApplyFreeProductAsDiscount())) {
                comboStockProductIds.add(rule.getFreeProduct().getId());
                comboStockQuantities.add(qty);
                comboStockNotes.add("Order " + ctx.orderNumber + " - Combo " + combo.getName()
                        + " - FREE " + rule.getFreeProduct().getName());
            }

            if (!ctx.preview) {
                inventoryService.checkStockAvailability(ctx.location.getId(), comboStockProductIds, comboStockQuantities);
            }
            int firstRow = ctx.stockProductIds.size();
            int componentRows = combo.getItems().size();
            ctx.stockProductIds.addAll(comboStockProductIds);
            ctx.stockQuantities.addAll(comboStockQuantities);
            ctx.stockNotes.addAll(comboStockNotes);

            BigDecimal comboPrice = combo.calculateComboPrice();
            // VAT: split the combo price across its products by list price; each part at its own rate.
            List<com.ebee.tax.service.TaxCalculator.Share> shares = new ArrayList<>();
            for (ComboItem ci : combo.getItems()) {
                shares.add(new com.ebee.tax.service.TaxCalculator.Share(
                        ci.getProduct().getPrice().multiply(ci.getQuantity()),
                        taxRateFor(ctx, ci.getProduct())));
            }
            var comboTax = com.ebee.tax.service.TaxCalculator.forBundle(
                    calculateComboUnitPrice(combo, rule, itemRequest, comboPrice), shares, ctx.pricesIncludeTax);
            BigDecimal unitPrice = comboTax.grossUnitPrice();
            BigDecimal comboListGross = com.ebee.tax.service.TaxCalculator.forBundle(
                    comboPrice, shares, ctx.pricesIncludeTax).grossUnitPrice();

            BigDecimal lineSubtotal = unitPrice.multiply(qty).setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTax = comboTax.unitTax().multiply(qty).setScale(2, RoundingMode.HALF_UP);

            OrderItem comboItem = OrderItem.builder()
                    .order(ctx.order)
                    .product(null)
                    .combo(combo)
                    .quantity(qty)
                    .unitPrice(unitPrice)
                    .originalUnitPrice(comboListGross)
                    .subtotal(lineSubtotal)
                    .taxRate(comboTax.unitTax().signum() > 0 ? com.ebee.tax.service.TaxCalculator.commonRate(shares) : null)
                    .unitTax(comboTax.unitTax())
                    .taxAmount(lineTax)
                    .build();
            ctx.order.getItems().add(comboItem);
            List<Integer> comboRows = new ArrayList<>();
            for (int r = 0; r < componentRows; r++) {
                comboRows.add(firstRow + r);
            }
            ctx.lineRows.put(comboItem, comboRows);
            ctx.totalAmount = ctx.totalAmount.add(lineSubtotal);
            ctx.taxTotal = ctx.taxTotal.add(lineTax);

            if (rule != null && rule.getRuleType() == ComboRuleType.FREE_PRODUCT
                    && !Boolean.TRUE.equals(itemRequest.getApplyFreeProductAsDiscount())) {
                OrderItem freeItem = OrderItem.builder()
                        .order(ctx.order)
                        .product(rule.getFreeProduct())
                        .quantity(qty)
                        .unitPrice(BigDecimal.ZERO)
                        .originalUnitPrice(rule.getFreeProduct().getPrice())
                        .subtotal(BigDecimal.ZERO)
                        .isFreeProduct(true)
                        .build();
                ctx.order.getItems().add(freeItem);
                ctx.lineRows.put(freeItem, List.of(firstRow + componentRows));
            }
        }
    }

    /** Product's VAT rate when VAT is on, else null. Cached per order. */
    private BigDecimal taxRateFor(CreationContext ctx, Product product) {
        if (!ctx.vatOn || product.getTaxRateId() == null) {
            return null;
        }
        return ctx.rateCache.computeIfAbsent(product.getTaxRateId(),
                id -> taxService.effectiveRates(List.of(id)).get(id));
    }

    private void validateCombo(Combo combo) {
        if (!Boolean.TRUE.equals(combo.getIsActive())) {
            throw new IllegalArgumentException("Combo '" + combo.getName() + "' is not active");
        }
        for (ComboItem ci : combo.getItems()) {
            if (!Boolean.TRUE.equals(ci.getProduct().getIsActive())) {
                throw new IllegalArgumentException("Combo '" + combo.getName() + "' contains inactive product: "
                        + ci.getProduct().getName() + ". Remove or replace it before ordering.");
            }
        }
        ComboRule rule = combo.getRule();
        if (rule != null && rule.getRuleType() == ComboRuleType.FREE_PRODUCT) {
            if (!Boolean.TRUE.equals(rule.getFreeProduct().getIsActive())) {
                throw new IllegalArgumentException("Combo '" + combo.getName() + "' free product '"
                        + rule.getFreeProduct().getName() + "' is no longer available.");
            }
        }
    }

    private BigDecimal calculateComboUnitPrice(Combo combo, ComboRule rule,
            OrderItemRequest itemRequest, BigDecimal comboPrice) {
        if (rule == null) return comboPrice;
        if (rule.getRuleType() == ComboRuleType.FREE_PRODUCT) {
            if (Boolean.TRUE.equals(itemRequest.getApplyFreeProductAsDiscount())) {
                return comboPrice.subtract(rule.getFreeProduct().getPrice()).max(BigDecimal.ZERO);
            }
            return comboPrice;
        }
        if (rule.getRuleType() == ComboRuleType.DISCOUNT) {
            return switch (rule.getDiscountType()) {
                case "FIXED" -> comboPrice.subtract(rule.getDiscountValue()).max(BigDecimal.ZERO);
                case "PERCENTAGE" -> comboPrice.multiply(
                        BigDecimal.ONE.subtract(rule.getDiscountValue()
                                .divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP)))
                        .max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
                default -> comboPrice;
            };
        }
        return comboPrice;
    }

    private void requireBillDiscountAllowed(OrderRequest request) {
        if (request.getBillDiscount() == null) {
            return;
        }
        if (!securityService.isAdmin()) {
            throw new org.springframework.security.access.AccessDeniedException("Only the office can give a bill discount");
        }
        if (request.getBillDiscountReason() == null || request.getBillDiscountReason().isBlank()) {
            throw new IllegalArgumentException("A reason is required for the bill discount");
        }
    }

    private void recordPostSaveOperations(Order savedOrder, CreationContext ctx, OrderRequest request) {
        recordSoldLots(ctx);
        if (ctx.customer != null) {
            ledgerService.recordCustomerInvoice(
                    ctx.customer.getId(), savedOrder.getId(), savedOrder.getTotalAmount(),
                    "Order " + savedOrder.getOrderNumber(), ctx.currentUser != null ? ctx.currentUser.getId() : null);
        }

        if (ctx.customer != null && savedOrder.getPaidAmount() != null
                && savedOrder.getPaidAmount().compareTo(BigDecimal.ZERO) > 0) {
            Payment initialPayment = new Payment();
            initialPayment.setOrderId(savedOrder.getId());
            initialPayment.setAmount(savedOrder.getPaidAmount());
            PaymentMethod paidBy = orderPaymentService.upfrontMethod(request);
            initialPayment.setPaymentMethod(paidBy);
            initialPayment.setChequeNumber(request.getChequeNumber());
            initialPayment.setProofFileUrl(request.getProofFileUrl());
            initialPayment.setRecordedBy(securityService.getCurrentUserId());
            initialPayment.setRecordedByName(securityService.getCurrentUserEmail());
            paymentRepository.saveAndFlush(initialPayment);  // the ledger row references it; batched inserts would reorder

            // Upfront money must reach the receivable ledger, otherwise a fully paid order
            // still shows as owed once outstanding is re-synced from the ledger.
            ledgerService.recordCustomerPayment(
                    ctx.customer.getId(), initialPayment.getId(), savedOrder.getPaidAmount(),
                    "Upfront payment for Order " + savedOrder.getOrderNumber() + " via " + paidBy,
                    ctx.currentUser.getId());
            moneyAccountService.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.IN, savedOrder.getPaidAmount(),
                    paidBy != null ? paidBy.name() : null,
                    request.getAccountId(), com.ebee.finance.entity.AccountTransaction.Type.CUSTOMER_RECEIPT,
                    "PAYMENT", initialPayment.getId(), "Upfront payment for Order " + savedOrder.getOrderNumber());
        }

        if (ctx.customer != null) {
            BigDecimal previousOutstanding = ctx.customer.getOutstandingBalance();
            BigDecimal previousAdvance = ctx.customer.getAdvanceBalance();
            if (request.getBillDiscount() != null) {
                // Same save as the order: a discount that is refused takes the order back with it.
                orderDiscountService.giveDiscount(savedOrder.getId(),
                        new GiveDiscountRequest(request.getBillDiscount(), request.getBillDiscountReason()));
            }
            orderPaymentService.syncCustomerOutstanding(ctx.customer);
            customerRepository.save(ctx.customer);
            eventPublisher.publishEvent(new CustomerDuesChangedEvent(
                    this, ctx.customer,
                    previousOutstanding, ctx.customer.getOutstandingBalance(),
                    previousAdvance, ctx.customer.getAdvanceBalance(),
                    DuesChangeType.ORDER_CREATED));
        }

        vatService.post(com.ebee.tax.entity.VatEntry.Direction.OUTPUT, com.ebee.tax.entity.VatEntry.SourceType.ORDER,
                savedOrder.getId(), savedOrder.getOrderNumber(),
                savedOrder.getTotalAmount().subtract(savedOrder.getTaxTotal()), savedOrder.getTaxTotal());

        Commission commission = null;
        if (ctx.agent != null) {
            commission = commissionCalculationService.calculateCommissionForOrder(savedOrder);
        }

        auditLogService.record(AuditAction.CREATE, "Order", savedOrder.getId(),
                "Order " + savedOrder.getOrderNumber() + " created for "
                + (ctx.customer != null ? OrderItemSummaryBuilder.customerDisplayName(ctx.customer) : "walk-in")
                + " via " + savedOrder.getOrderSource());

        if (ctx.customer != null) {
            customerService.incrementTotalOrders(ctx.customer.getId());
        }

        orderNotificationService.sendOrderCreated(savedOrder, commission);
        eventPublisher.publishEvent(new OrderStatusChangedEvent(this, savedOrder, null, LocalDateTime.now()));
    }

    @Override
    public OrderResponse getOrderById(UUID id) {
        return orderQueryService.getOrderById(id);
    }

    @Override
    public OrderResponse getOrderByOrderNumber(String orderNumber) {
        return orderQueryService.getOrderByOrderNumber(orderNumber);
    }

    @Override
    public List<OrderResponse> getOrdersByAgentId(UUID agentId) {
        return orderQueryService.getOrdersByAgentId(agentId);
    }

    @Override
    public List<OrderResponse> getMyOrders() {
        return orderQueryService.getMyOrders();
    }

    @Override
    public Page<OrderResponse> getMyOrdersPaginated(OrderStatus status, java.time.LocalDate from, String search, Pageable pageable) {
        return orderQueryService.getMyOrdersPaginated(status, from, search, pageable);
    }

    @Override
    public List<OrderResponse> getOrdersByCustomerId(UUID customerId) {
        return orderQueryService.getOrdersByCustomerId(customerId);
    }

    @Override
    public List<OrderResponse> getOrdersByCustomerId(UUID customerId, List<PaymentStatus> paymentStatuses) {
        return orderQueryService.getOrdersByCustomerId(customerId, paymentStatuses);
    }

    @Override
    public List<OrderResponse> getAllOrders() {
        return orderQueryService.getAllOrders();
    }

    @Override
    public List<OrderResponse> getUnassignedOrders() {
        return orderQueryService.getUnassignedOrders();
    }

    @Override
    public List<OrderResponse> getUnassignedOrdersByStatus(OrderStatus status) {
        return orderQueryService.getUnassignedOrdersByStatus(status);
    }

    @Override
    public List<OrderResponse> getUnassignedOrdersIncludingFailed() {
        return orderQueryService.getUnassignedOrdersIncludingFailed();
    }

    @Override
    public PageResponse<OrderResponse> getUnassignedOrdersPaginated(Pageable pageable) {
        return orderQueryService.getUnassignedOrdersPaginated(pageable);
    }

    @Override
    public Page<OrderResponse> getAllOrdersPaginated(Pageable pageable) {
        return orderQueryService.getAllOrdersPaginated(pageable);
    }

    @Override
    public Page<OrderResponse> getOrdersByStatusPaginated(OrderStatus status, Pageable pageable) {
        return orderQueryService.getOrdersByStatusPaginated(status, pageable);
    }

    @Override
    public Page<OrderResponse> searchOrders(OrderStatus status, java.time.LocalDate from, String search, Pageable pageable) {
        return orderQueryService.searchOrders(status, from, search, pageable);
    }

    @Override
    public Page<OrderResponse> getCustomerOrdersPaginated(UUID customerId, OrderStatus status, String search, Pageable pageable) {
        return orderQueryService.getCustomerOrdersPaginated(customerId, status, search, pageable);
    }


    @Override
    public OrderResponse updateOrderStatus(UUID id, OrderStatus status) {
        return orderLifecycleService.updateOrderStatus(id, status);
    }

    @Override
    public OrderResponse cancelOrder(UUID id, OrderSettlementRequest request) {
        return orderLifecycleService.cancelOrder(id, request);
    }

    @Override
    public OrderResponse returnOrder(UUID id, ReturnOrderItemRequest request) {
        return orderLifecycleService.returnOrder(id, request);
    }


    @Transactional(readOnly = true)
    @Override
    public byte[] generateInvoicePdf(UUID id) {
        return orderPdfService.generateInvoicePdf(id);
    }

    @Transactional(readOnly = true)
    @Override
    public byte[] generateReceiptPdf(UUID id) {
        return orderPdfService.generateReceiptPdf(id);
    }

    @Transactional(readOnly = true)
    @Override
    public byte[] generateShippingLabelPdf(UUID id) {
        return orderPdfService.generateShippingLabelPdf(id);
    }

    @Transactional
    @Override
    public OrderResponse recordPayment(UUID id, RecordPaymentRequest request) {
        return orderPaymentService.recordPayment(id, request);
    }

    @Override
    public List<PaymentResponse> getPaymentHistory(UUID orderId) {
        return orderPaymentService.getPaymentHistory(orderId);
    }

    @Transactional
    @Override
    public OrderResponse useAdvance(UUID orderId, UseAdvanceRequest request) {
        // Locked: two parallel use-advance calls must not both spend the same advance.
        Order order = orderRepository.findByIdForUpdateWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));

        Customer customer = order.getCustomer();
        if (customer == null) {
            throw new IllegalArgumentException("Order has no customer assigned");
        }
        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.RETURNED) {
            throw new IllegalArgumentException("Cannot use advance on a " + order.getStatus().name().toLowerCase() + " order");
        }

        BigDecimal previousOutstanding = customer.getOutstandingBalance();
        BigDecimal previousAdvance = customer.getAdvanceBalance();

        orderPaymentService.useAdvanceForOrder(order, request.amount());

        Order updatedOrder = orderRepository.save(order);
        customerRepository.save(customer);

        eventPublisher.publishEvent(new CustomerDuesChangedEvent(
                this, customer,
                previousOutstanding, customer.getOutstandingBalance(),
                previousAdvance, customer.getAdvanceBalance(),
                DuesChangeType.ADVANCE_USED
        ));

        auditLogService.record(AuditAction.UPDATE, "Order", order.getId(),
                "Used advance " + request.amount() + " for order " + order.getOrderNumber());

        return orderMapper.toResponse(updatedOrder);
    }

    @Recover
    public OrderResponse recoverDuplicateOrderNumber(DuplicateOrderNumberException ex, OrderRequest request) {
        log.error("Failed to create order after retries: {}", ex.getMessage());
        throw new IllegalStateException("Couldn't generate order number. Try again.", ex);
    }

    /**
     * Every other failure in createOrder (out of stock, credit limit, missing district…) is passed
     * through unchanged. Without this, Spring Retry looks for a matching @Recover method, finds
     * none, and wraps the error in ExhaustedRetryException("Cannot locate recovery method"), so the
     * API answered 500 instead of the real 400 message.
     */
    @Recover
    public OrderResponse rethrowOrderFailure(RuntimeException ex, OrderRequest request) {
        throw ex;
    }

    private static boolean isDuplicateOrderNumber(DataIntegrityViolationException ex) {
        Throwable cause = ex.getMostSpecificCause();
        if (cause == null) return false;
        String msg = cause.getMessage();
        return msg != null && (msg.contains("uk_orders_order_number") || msg.contains("orders_order_number_key"));
    }
}
