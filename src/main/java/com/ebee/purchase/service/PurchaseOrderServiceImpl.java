package com.ebee.purchase.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.port.StoragePort;
import com.ebee.inventory.entity.Inventory;
import com.ebee.inventory.repository.InventoryRepository;
import com.ebee.inventory.service.InventoryService;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.purchase.dto.AttachmentResponse;
import com.ebee.purchase.dto.PurchaseOrderItemRequest;
import com.ebee.purchase.dto.PurchaseOrderItemResponse;
import com.ebee.purchase.dto.PurchaseOrderRequest;
import com.ebee.purchase.dto.PurchaseOrderItemResponse;
import com.ebee.purchase.dto.PurchaseOrderResponse;
import com.ebee.purchase.dto.PurchaseOrderStatusRequest;
import com.ebee.purchase.dto.PurchaseOrderUpdateRequest;
import com.ebee.purchase.dto.ReceiveOrderRequest;
import com.ebee.purchase.dto.RecordPaymentRequest;
import com.ebee.purchase.dto.ReturnItemsRequest;
import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.entity.PurchaseOrderAttachment;
import com.ebee.purchase.entity.PurchaseOrderItem;
import com.ebee.purchase.enums.PurchaseOrderStatus;
import com.ebee.purchase.enums.PurchasePaymentStatus;
import com.ebee.purchase.mapper.PurchaseOrderMapper;
import com.ebee.purchase.repository.PurchaseOrderAttachmentRepository;
import com.ebee.purchase.repository.PurchaseOrderRepository;
import com.ebee.supplier.entity.Supplier;
import com.ebee.purchase.exception.DuplicatePoNumberException;
import com.ebee.supplier.repository.SupplierRepository;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Recover;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static java.math.BigDecimal.ZERO;

@Service
@Transactional
public class PurchaseOrderServiceImpl implements PurchaseOrderService {

    private static final Logger log = LoggerFactory.getLogger(PurchaseOrderServiceImpl.class);
    private static final String PO_PREFIX = "PO";

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderAttachmentRepository attachmentRepository;
    private final SupplierRepository supplierRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final PurchaseOrderMapper purchaseOrderMapper;
    private final InventoryService inventoryService;
    private final InventoryRepository inventoryRepository;
    private final StoragePort storagePort;
    private final PurchaseOrderPaymentService purchaseOrderPaymentService;
    private final com.ebee.tax.service.TaxService taxService;
    private final com.ebee.tax.service.VatService vatService;
    private final com.ebee.location.service.LocationService locationService;
    private final com.ebee.accounting.service.ProfitCorrectionService profitCorrections;

    public PurchaseOrderServiceImpl(PurchaseOrderRepository purchaseOrderRepository,
                                    PurchaseOrderAttachmentRepository attachmentRepository,
                                    SupplierRepository supplierRepository,
                                    ProductRepository productRepository,
                                    UserRepository userRepository,
                                    PurchaseOrderMapper purchaseOrderMapper,
                                    InventoryService inventoryService,
                                    InventoryRepository inventoryRepository,
                                    StoragePort storagePort,
                                    PurchaseOrderPaymentService purchaseOrderPaymentService,
                                    com.ebee.tax.service.TaxService taxService,
                                    com.ebee.tax.service.VatService vatService,
                                    com.ebee.location.service.LocationService locationService,
                                    com.ebee.accounting.service.ProfitCorrectionService profitCorrections) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.attachmentRepository = attachmentRepository;
        this.supplierRepository = supplierRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.purchaseOrderMapper = purchaseOrderMapper;
        this.inventoryService = inventoryService;
        this.inventoryRepository = inventoryRepository;
        this.storagePort = storagePort;
        this.purchaseOrderPaymentService = purchaseOrderPaymentService;
        this.taxService = taxService;
        this.vatService = vatService;
        this.locationService = locationService;
        this.profitCorrections = profitCorrections;
    }

    @Retryable(retryFor = DuplicatePoNumberException.class, maxAttempts = 5, backoff = @Backoff(delay = 50, multiplier = 2))
    @Override
    public PurchaseOrderResponse createOrder(PurchaseOrderRequest request, UUID createdByUserId) {
        Supplier supplier = supplierRepository.findById(request.supplierId())
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", request.supplierId()));

        List<UUID> productIds = request.items().stream()
                .map(PurchaseOrderItemRequest::productId)
                .toList();
        Map<UUID, Product> productMap = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));

        for (UUID pid : productIds) {
            if (!productMap.containsKey(pid)) {
                throw new ResourceNotFoundException("Product", "id", pid);
            }
        }
        for (PurchaseOrderItemRequest itemRequest : request.items()) {
            if (itemRequest.receiveNow() != null && itemRequest.receiveNow().compareTo(itemRequest.quantity()) > 0) {
                throw new IllegalArgumentException("Cannot receive " + itemRequest.receiveNow() + " of "
                        + productMap.get(itemRequest.productId()).getName() + ": only " + itemRequest.quantity() + " ordered");
            }
        }

        User currentUser = userRepository.findById(createdByUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", createdByUserId));

        String poNumber = generatePoNumber();

        PurchaseOrder order = new PurchaseOrder();
        order.setPoNumber(poNumber);
        order.setSupplier(supplier);
        order.setStatus(PurchaseOrderStatus.ORDERED);
        order.setNotes(request.notes());
        order.setCreatedBy(currentUser);
        order.setLocation(locationService.resolve(request.locationId(), null));

        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal taxTotal = BigDecimal.ZERO;
        Map<UUID, BigDecimal> taxRates = inputTaxRates(productMap.values());
        List<PurchaseOrderItem> items = new ArrayList<>();

        for (PurchaseOrderItemRequest itemRequest : request.items()) {
            Product product = productMap.get(itemRequest.productId());
            if (product != null && product.isVariableHeader()) {
                throw new IllegalArgumentException("'" + product.getName() + "' has variations. Choose one of them.");
            }
            BigDecimal subtotal = money(itemRequest.unitPrice().multiply(itemRequest.quantity()));

            PurchaseOrderItem item = new PurchaseOrderItem();
            item.setPurchaseOrder(order);
            item.setProduct(product);
            item.setQuantity(itemRequest.quantity());
            item.setUnitPrice(itemRequest.unitPrice());
            item.setSellingPrice(itemRequest.sellingPrice());
            item.setSubtotal(subtotal);
            // Supplier prices are net; input VAT goes on top (stock is still costed at the net price).
            BigDecimal rate = product.getTaxRateId() != null ? taxRates.get(product.getTaxRateId()) : null;
            BigDecimal unitTax = com.ebee.tax.service.TaxCalculator.taxOnNet(itemRequest.unitPrice(), rate);
            item.setTaxRate(unitTax.signum() > 0 ? rate : null);
            item.setUnitTax(unitTax);
            BigDecimal lineTax = money(unitTax.multiply(itemRequest.quantity()));
            taxTotal = taxTotal.add(lineTax);
            totalAmount = totalAmount.add(lineTax);

            items.add(item);
            totalAmount = totalAmount.add(subtotal);
        }

        order.setItems(items);
        order.setTotalAmount(totalAmount);
        order.setTaxTotal(taxTotal);

        PurchaseOrder saved;
        try {
            saved = purchaseOrderRepository.save(order);
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicatePoNumber(ex)) {
                throw new DuplicatePoNumberException("Duplicate PO number: " + poNumber, ex);
            }
            throw ex;
        }

        // After saving, so the upfront payment's ledger entry and money movement carry the PO id.
        if (request.paymentMethod() != null) {
            purchaseOrderPaymentService.initPayment(saved, request.paymentMethod(), request.paidAmount(), request.paidMethod());
        }

        // Anything that has already arrived is received now, through the same path as a later receipt.
        List<ReceiveOrderRequest.ItemReceipt> arrived = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            PurchaseOrderItemRequest itemRequest = request.items().get(i);
            if (itemRequest.receiveNow() != null && itemRequest.receiveNow().signum() > 0) {
                arrived.add(new ReceiveOrderRequest.ItemReceipt(items.get(i).getId(), itemRequest.receiveNow(),
                        itemRequest.lotNumber(), itemRequest.expiryDate(), itemRequest.manufacturedDate(),
                        itemRequest.newCostPrice()));
            }
        }
        if (!arrived.isEmpty()) {
            return receiveOrder(saved.getId(), new ReceiveOrderRequest(arrived));
        }

        return purchaseOrderMapper.toFullResponse(saved);
    }

    @Override
    public PurchaseOrderResponse updateOrder(UUID id, PurchaseOrderUpdateRequest request) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(id)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", id));

        if (order.getStatus() != PurchaseOrderStatus.ORDERED) {
            throw new IllegalStateException("Cannot edit purchase order in status: " + order.getStatus());
        }

        Supplier supplier = supplierRepository.findById(request.supplierId())
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", request.supplierId()));

        if (order.getPaidAmount() != null && order.getPaidAmount().signum() > 0
                && !supplier.getId().equals(order.getSupplier().getId())) {
            throw new IllegalArgumentException(order.getPaidAmount() + " is already paid to " + order.getSupplier().getName()
                    + " on this order. Cancel it and make a new order for " + supplier.getName());
        }

        List<UUID> productIds = request.items().stream()
                .map(PurchaseOrderItemRequest::productId)
                .toList();
        Map<UUID, Product> productMap = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));

        for (UUID pid : productIds) {
            if (!productMap.containsKey(pid)) {
                throw new ResourceNotFoundException("Product", "id", pid);
            }
        }

        order.getItems().clear();

        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal taxTotal = BigDecimal.ZERO;
        Map<UUID, BigDecimal> taxRates = inputTaxRates(productMap.values());
        List<PurchaseOrderItem> newItems = new ArrayList<>();

        for (PurchaseOrderItemRequest itemRequest : request.items()) {
            Product product = productMap.get(itemRequest.productId());
            if (product != null && product.isVariableHeader()) {
                throw new IllegalArgumentException("'" + product.getName() + "' has variations. Choose one of them.");
            }
            BigDecimal subtotal = money(itemRequest.unitPrice().multiply(itemRequest.quantity()));

            PurchaseOrderItem item = new PurchaseOrderItem();
            item.setPurchaseOrder(order);
            item.setProduct(product);
            item.setQuantity(itemRequest.quantity());
            item.setUnitPrice(itemRequest.unitPrice());
            item.setSellingPrice(itemRequest.sellingPrice());
            item.setSubtotal(subtotal);
            // Supplier prices are net; input VAT goes on top (stock is still costed at the net price).
            BigDecimal rate = product.getTaxRateId() != null ? taxRates.get(product.getTaxRateId()) : null;
            BigDecimal unitTax = com.ebee.tax.service.TaxCalculator.taxOnNet(itemRequest.unitPrice(), rate);
            item.setTaxRate(unitTax.signum() > 0 ? rate : null);
            item.setUnitTax(unitTax);
            BigDecimal lineTax = money(unitTax.multiply(itemRequest.quantity()));
            taxTotal = taxTotal.add(lineTax);
            totalAmount = totalAmount.add(lineTax);

            newItems.add(item);
            totalAmount = totalAmount.add(subtotal);
        }

        order.setSupplier(supplier);
        order.setNotes(request.notes());
        order.getItems().addAll(newItems);
        order.setTotalAmount(totalAmount);
        order.setTaxTotal(taxTotal);
        if (order.getPaymentMethod() != null) {
            // The order already carries payment state (placed with a payment method): keep it true to the new total.
            purchaseOrderPaymentService.refreshPaymentState(order);
        }

        PurchaseOrder saved = purchaseOrderRepository.save(order);
        return purchaseOrderMapper.toFullResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public PurchaseOrderResponse getOrder(UUID id) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItems(id)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", id));
        return purchaseOrderMapper.toFullResponse(order);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<PurchaseOrderResponse> listOrders(String search, Pageable pageable) {
        Page<PurchaseOrder> orders;
        if (search != null && !search.isBlank()) {
            orders = purchaseOrderRepository.search(search.trim(), pageable);
        } else {
            orders = purchaseOrderRepository.findAllWithDetails(pageable);
        }
        return orders.map(purchaseOrderMapper::toFullResponse);
    }

    @Override
    public PurchaseOrderResponse updateStatus(UUID id, PurchaseOrderStatusRequest request) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(id)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", id));

        PurchaseOrderStatus current = order.getStatus();
        PurchaseOrderStatus target = request.status();

        validateTransition(current, target);

        order.setStatus(target);
        if (target == PurchaseOrderStatus.CANCELLED) {
            // Nothing is owed on a cancelled order. Anything already paid stays as paid and can be
            // taken back with a supplier refund (see recordRefund).
            purchaseOrderPaymentService.refreshPaymentState(order);
        }
        PurchaseOrder saved = purchaseOrderRepository.save(order);
        return purchaseOrderMapper.toFullResponse(saved);
    }

    @Override
    public PurchaseOrderResponse receiveOrder(UUID id, ReceiveOrderRequest request) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(id)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", id));

        PurchaseOrderStatus status = order.getStatus();
        if (status != PurchaseOrderStatus.ORDERED && status != PurchaseOrderStatus.PARTIALLY_RECEIVED) {
            throw new IllegalArgumentException("Cannot receive order in status: " + status);
        }

        boolean firstReceipt = order.getReceivedAt() == null;
        Map<UUID, PurchaseOrderItem> itemMap = order.getItems().stream()
                .collect(Collectors.toMap(PurchaseOrderItem::getId, Function.identity()));

        List<UUID> productIds = new ArrayList<>();
        List<BigDecimal> quantities = new ArrayList<>();
        List<BigDecimal> unitCosts = new ArrayList<>();
        List<com.ebee.inventory.dto.LotInfo> lots = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Map<UUID, BigDecimal> approvedCosts = new java.util.HashMap<>();
        BigDecimal receivedTotal = BigDecimal.ZERO;
        BigDecimal receivedTax = BigDecimal.ZERO;

        for (ReceiveOrderRequest.ItemReceipt receipt : request.items()) {
            PurchaseOrderItem item = itemMap.get(receipt.itemId());
            if (item == null) {
                throw new ResourceNotFoundException("PurchaseOrderItem", "id", receipt.itemId());
            }

            BigDecimal alreadyReceived = item.getReceivedQuantity() != null ? item.getReceivedQuantity() : BigDecimal.ZERO;
            // What was sent back did arrive, so it doesn't lower what the supplier can still deliver.
            BigDecimal availableToReceive = stillToCome(item);

            if (receipt.receivedQuantity().compareTo(availableToReceive) > 0) {
                throw new IllegalArgumentException(
                        "Cannot receive " + receipt.receivedQuantity() + " of item " + item.getProduct().getName()
                                + " — only " + availableToReceive + " remaining to receive");
            }

            BigDecimal newReceived = alreadyReceived.add(receipt.receivedQuantity());
            item.setReceivedQuantity(newReceived);

            productIds.add(item.getProduct().getId());
            quantities.add(receipt.receivedQuantity());
            BigDecimal uc = item.getUnitPrice() != null ? item.getUnitPrice() : ZERO;
            unitCosts.add(uc);
            if (receipt.newCostPrice() != null) {
                approvedCosts.put(item.getProduct().getId(), receipt.newCostPrice());
            }
            lots.add(new com.ebee.inventory.dto.LotInfo(receipt.lotNumber(), receipt.expiryDate(), receipt.manufacturedDate()));
            notes.add("PO " + order.getPoNumber() + " - " + item.getProduct().getName());

            BigDecimal receiptTax = item.getUnitTax().multiply(receipt.receivedQuantity());
            receivedTax = receivedTax.add(money(receiptTax));
            // Owed to the supplier = net cost + input VAT.
            receivedTotal = receivedTotal.add(money(uc.multiply(receipt.receivedQuantity()))).add(money(receiptTax));
        }

        recordStockReceipt(poLocationId(order), productIds, quantities, unitCosts, lots, notes, approvedCosts);
        vatService.post(com.ebee.tax.entity.VatEntry.Direction.INPUT,
                com.ebee.tax.entity.VatEntry.SourceType.PURCHASE_RECEIPT, order.getId(), order.getPoNumber(),
                receivedTotal.subtract(receivedTax), receivedTax);

        if (order.getReceivedAt() == null) {
            order.setReceivedAt(LocalDateTime.now());
        }

        // The PO's outstanding balance is already "total − paid" from when it was placed, so receiving
        // doesn't change it (it used to add the received value again: a 1,000 PO showed 2,000 owed).
        // Orders placed without a payment method start their balance at the first receipt.
        purchaseOrderPaymentService.initPaymentOnReceipt(order);
        // The supplier ledger gets the received value as an invoice; payments (upfront or later) are
        // already on it as payments, so the ledger balance is what we really owe.
        purchaseOrderPaymentService.addSupplierOutstandingWithLedger(
                order.getSupplier(), receivedTotal, order.getId(), order.getPoNumber(),
                "PO " + order.getPoNumber() + (firstReceipt ? " - Stock received" : " - Additional stock received"));

        // Every line counts, also the ones left out of this receipt.
        boolean allArrived = order.getItems().stream().allMatch(i -> stillToCome(i).signum() <= 0);
        order.setStatus(allArrived ? PurchaseOrderStatus.RECEIVED : PurchaseOrderStatus.PARTIALLY_RECEIVED);

        PurchaseOrder saved = purchaseOrderRepository.save(order);
        return purchaseOrderMapper.toFullResponse(saved);
    }

    /**
     * The supplier won't deliver the rest: keep what arrived, stop expecting the remainder.
     * The PO total becomes the value actually received; the supplier is only owed for that. Money paid
     * beyond it stays on the order as a refund the supplier owes us (see recordRefund).
     */
    @Override
    public PurchaseOrderResponse closeShort(UUID id, String reason) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(id)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", id));
        if (order.getStatus() != PurchaseOrderStatus.PARTIALLY_RECEIVED) {
            throw new IllegalArgumentException("Only PARTIALLY_RECEIVED purchase orders can be closed short (current: "
                    + order.getStatus() + ")");
        }
        BigDecimal receivedTotal = BigDecimal.ZERO;
        BigDecimal receivedTax = BigDecimal.ZERO;
        for (PurchaseOrderItem item : order.getItems()) {
            BigDecimal received = item.getReceivedQuantity() != null ? item.getReceivedQuantity() : BigDecimal.ZERO;
            BigDecimal unit = item.getUnitPrice() != null ? item.getUnitPrice() : ZERO;
            BigDecimal tax = item.getUnitTax().multiply(received);
            receivedTax = receivedTax.add(money(tax));
            receivedTotal = receivedTotal.add(money(unit.multiply(received))).add(money(tax));
        }
        order.setTotalAmount(receivedTotal);
        order.setTaxTotal(receivedTax);
        // We only owe for what arrived (the balance still reflected the original total).
        purchaseOrderPaymentService.refreshPaymentState(order);
        if (order.getItems().stream().allMatch(PurchaseOrderServiceImpl::isFullyReturned)) {
            order.setStatus(PurchaseOrderStatus.RETURNED);
            order.setReturnedAt(LocalDateTime.now());
        } else {
            order.setStatus(PurchaseOrderStatus.RECEIVED);
        }
        String note = "Closed short" + (reason != null && !reason.isBlank() ? ": " + reason.trim() : "");
        order.setNotes(order.getNotes() == null || order.getNotes().isBlank() ? note : order.getNotes() + "\n" + note);
        return purchaseOrderMapper.toFullResponse(purchaseOrderRepository.save(order));
    }

    @Override
    public PurchaseOrderResponse returnItems(UUID id, ReturnItemsRequest request) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(id)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", id));

        PurchaseOrderStatus status = order.getStatus();
        if (status != PurchaseOrderStatus.RECEIVED && status != PurchaseOrderStatus.PARTIALLY_RECEIVED) {
            throw new IllegalArgumentException("Cannot return items from order in status: " + status);
        }

        Map<UUID, PurchaseOrderItem> itemMap = order.getItems().stream()
                .collect(Collectors.toMap(PurchaseOrderItem::getId, Function.identity()));

        List<UUID> productIds = new ArrayList<>();
        List<BigDecimal> quantities = new ArrayList<>();
        List<BigDecimal> unitCosts = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BigDecimal returnTotal = BigDecimal.ZERO;
        BigDecimal returnTax = BigDecimal.ZERO;

        for (ReturnItemsRequest.ItemReturn ret : request.items()) {
            PurchaseOrderItem item = itemMap.get(ret.itemId());
            if (item == null) {
                throw new ResourceNotFoundException("PurchaseOrderItem", "id", ret.itemId());
            }

            BigDecimal received = item.getReceivedQuantity() != null ? item.getReceivedQuantity() : BigDecimal.ZERO;
            BigDecimal alreadyReturned = item.getReturnedQuantity() != null ? item.getReturnedQuantity() : BigDecimal.ZERO;
            BigDecimal availableToReturn = received.subtract(alreadyReturned);

            if (ret.returnQuantity().compareTo(availableToReturn) > 0) {
                throw new IllegalArgumentException(
                        "Cannot return " + ret.returnQuantity() + " of item " + item.getProduct().getName()
                                + " — only " + availableToReturn + " available to return");
            }

            item.setReturnedQuantity(alreadyReturned.add(ret.returnQuantity()));

            productIds.add(item.getProduct().getId());
            quantities.add(ret.returnQuantity());
            unitCosts.add(item.getUnitPrice());
            String reason = request.reason() != null ? request.reason() : "Return to supplier";
            notes.add("PO " + order.getPoNumber() + " return - " + item.getProduct().getName() + " - " + reason);

            BigDecimal uc = item.getUnitPrice() != null ? item.getUnitPrice() : ZERO;
            BigDecimal lineReturnTax = item.getUnitTax().multiply(ret.returnQuantity());
            returnTax = returnTax.add(money(lineReturnTax));
            returnTotal = returnTotal.add(money(uc.multiply(ret.returnQuantity()))).add(money(lineReturnTax));

        }

        // Judge every line of the order, not only the ones in this request: lines left out may still hold stock.
        boolean allFullyReturned = order.getItems().stream().allMatch(PurchaseOrderServiceImpl::isFullyReturned);

        BigDecimal stockCost = inventoryService.returnToSupplier(poLocationId(order), productIds, quantities, unitCosts, notes)
                .stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        // When the batch bought here is used up, other stock goes back in its place at its own cost. The supplier
        // still credits this order's price, so the difference belongs to the goods that were sold.
        profitCorrections.costOfSoldGoodsChanged(order.getId(), stockCost.subtract(returnTotal.subtract(returnTax)));
        vatService.post(com.ebee.tax.entity.VatEntry.Direction.INPUT,
                com.ebee.tax.entity.VatEntry.SourceType.PURCHASE_RETURN, order.getId(), order.getPoNumber(),
                returnTotal.subtract(returnTax).negate(), returnTax.negate());

        order.setReturnedAmount(order.getReturnedAmount().add(returnTotal));
        purchaseOrderPaymentService.subtractSupplierOutstandingForReturn(
                order.getSupplier(), returnTotal, order.getId(),
                order.getPoNumber(), "Return for PO " + order.getPoNumber());

        // What we owe is the order net of returns, less what we've paid. Paid is never wound back:
        // if we'd already paid more than that, the supplier owes us a refund (returnedAmount shows it).
        BigDecimal net = order.getTotalAmount().subtract(order.getReturnedAmount());
        order.setOutstandingBalance(net.subtract(order.getPaidAmount()).max(BigDecimal.ZERO));
        if (order.getOutstandingBalance().signum() == 0 && order.getPaidAmount().signum() > 0) {
            order.setPaymentStatus(PurchasePaymentStatus.PAID);
        }

        // A part-received order stays open: the rest can still come, or it can be closed short.
        boolean moreToCome = status == PurchaseOrderStatus.PARTIALLY_RECEIVED
                && order.getItems().stream().anyMatch(i -> stillToCome(i).signum() > 0);
        if (allFullyReturned && !moreToCome) {
            order.setStatus(PurchaseOrderStatus.RETURNED);
            order.setReturnedAt(LocalDateTime.now());
        }

        PurchaseOrder saved = purchaseOrderRepository.save(order);
        return purchaseOrderMapper.toFullResponse(saved);
    }

    @Override
    public PurchaseOrderResponse addAttachment(UUID orderId, MultipartFile file) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithAttachments(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", orderId));

        String folder = "purchases/" + orderId;
        String fileUrl = storagePort.uploadFile(file, folder, "Attachment");

        PurchaseOrderAttachment attachment = new PurchaseOrderAttachment();
        attachment.setPurchaseOrder(order);
        attachment.setFileUrl(fileUrl);
        attachment.setFileName(file.getOriginalFilename());
        attachment.setFileType(file.getContentType());
        attachment.setFileSize(file.getSize());

        order.getAttachments().add(attachment);
        PurchaseOrder saved = purchaseOrderRepository.save(order);
        return purchaseOrderMapper.toFullResponse(saved);
    }

    @Override
    public void deleteAttachment(UUID orderId, UUID attachmentId) {
        PurchaseOrder order = purchaseOrderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", orderId));

        PurchaseOrderAttachment attachment = attachmentRepository.findByIdAndPurchaseOrderId(attachmentId, orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Attachment", "id", attachmentId));

        storagePort.deleteFile(attachment.getFileUrl());
        order.getAttachments().remove(attachment);
        attachmentRepository.delete(attachment);
    }

    @Override
    public PurchaseOrderResponse recordPayment(UUID id, RecordPaymentRequest request) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(id)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", id));

        purchaseOrderPaymentService.recordPayment(order.getId(), request);
        return purchaseOrderMapper.toFullResponse(order);
    }

    @Override
    public PurchaseOrderResponse recordRefund(UUID id, com.ebee.purchase.dto.RecordRefundRequest request) {
        PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(id)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", "id", id));

        purchaseOrderPaymentService.recordRefund(order.getId(), request);
        return purchaseOrderMapper.toFullResponse(order);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PurchaseOrderResponse> findBySupplier(UUID supplierId) {
        return purchaseOrderRepository.findBySupplierId(supplierId, Pageable.unpaged())
                .stream()
                .map(purchaseOrderMapper::toFullResponse)
                .toList();
    }

    private synchronized String generatePoNumber() {
        String datePart = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String prefix = PO_PREFIX + "-" + datePart + "-";
        long count = purchaseOrderRepository.countByPoNumberStartingWith(prefix);
        return String.format("%s%03d", prefix, count + 1);
    }

    /** What the supplier has not delivered yet. */
    private static BigDecimal stillToCome(PurchaseOrderItem item) {
        return item.getQuantity().subtract(item.getReceivedQuantity() != null ? item.getReceivedQuantity() : BigDecimal.ZERO);
    }

    /** A line counts as fully returned when everything received has gone back (a line never received has nothing to return). */
    private static boolean isFullyReturned(PurchaseOrderItem item) {
        BigDecimal received = item.getReceivedQuantity() != null ? item.getReceivedQuantity() : BigDecimal.ZERO;
        BigDecimal returned = item.getReturnedQuantity() != null ? item.getReturnedQuantity() : BigDecimal.ZERO;
        return returned.compareTo(received) >= 0;
    }

    /**
     * Adds the stock. A product without a cost price gets the average cost of its stock; one that already has
     * a cost price keeps it unless the admin approved a new one.
     */
    private void recordStockReceipt(UUID locationId, List<UUID> productIds, List<BigDecimal> quantities,
                                     List<BigDecimal> unitCosts, List<com.ebee.inventory.dto.LotInfo> lots,
                                     List<String> notes, Map<UUID, BigDecimal> approvedCosts) {
        inventoryService.recordPurchaseStocks(locationId, productIds, quantities, unitCosts, lots, notes);

        List<Inventory> inventories = inventoryRepository.findByProductIdInAndLocationId(productIds, locationId);
        List<Product> productsToUpdate = new ArrayList<>();
        for (Inventory inv : inventories) {
            Product product = inv.getProduct();
            BigDecimal cost = approvedCosts.get(product.getId());
            if (cost == null && (product.getCostPrice() == null || product.getCostPrice().signum() == 0)) {
                cost = money(inv.getAverageCost());
            }
            if (cost != null) {
                product.setCostPrice(cost);
                productsToUpdate.add(product);
            }
        }
        productRepository.saveAll(productsToUpdate);
    }

    /** Where the PO's stock is received (pre-V127 rows were backfilled to the default location). */
    private UUID poLocationId(PurchaseOrder order) {
        return order.getLocation() != null ? order.getLocation().getId() : locationService.defaultLocation().getId();
    }

    /** Input VAT rates by tax_rate id for these products (empty when VAT is off). */
    private Map<UUID, BigDecimal> inputTaxRates(java.util.Collection<Product> products) {
        return taxService.effectiveRates(products.stream().map(Product::getTaxRateId).toList());
    }

    private void validateTransition(PurchaseOrderStatus current, PurchaseOrderStatus target) {
        if (current == target) {
            throw new IllegalArgumentException("Order is already in status: " + current);
        }

        // Stock has arrived once a PO is (partly) received: cancelling would leave that stock and
        // what's owed for it in place. Use return-items (stock back to supplier) or close-short instead.
        if (target == PurchaseOrderStatus.CANCELLED) {
            if (current == PurchaseOrderStatus.ORDERED) {
                return;
            }
            throw new IllegalArgumentException("Cannot cancel a " + current + " purchase order: stock has already "
                    + "been received. Return the items to the supplier, or close the order short.");
        }

        // RECEIVED/RETURNED/PARTIALLY_RECEIVED are only reached through receive, return-items and close-short,
        // which also move the stock and the supplier balance.
        boolean valid = switch (current) {
            case ORDERED, PARTIALLY_RECEIVED, RECEIVED, RETURNED, CANCELLED -> false;
        };

        if (!valid) {
            throw new IllegalArgumentException("Cannot transition from " + current + " to " + target);
        }
    }

    private static boolean isDuplicatePoNumber(DataIntegrityViolationException ex) {
        Throwable cause = ex.getMostSpecificCause();
        if (cause == null) return false;
        String msg = cause.getMessage();
        return msg != null && (msg.contains("uk_purchase_orders_po_number") || msg.contains("purchase_orders_po_number_key"));
    }

    @Recover
    public PurchaseOrderResponse recoverDuplicatePoNumber(DuplicatePoNumberException ex, PurchaseOrderRequest request, UUID createdByUserId) {
        log.error("Failed to create purchase order after retries: {}", ex.getMessage());
        throw new IllegalStateException("Unable to generate unique PO number. Please try again.", ex);
    }

    /**
     * Every other failure in createOrder (unknown supplier, a product with variations, receiving more
     * than ordered…) is passed through unchanged. Without this, Spring Retry finds no matching @Recover
     * method and wraps it in ExhaustedRetryException, so the API answered 500 instead of the real 400.
     */
    @Recover
    public PurchaseOrderResponse rethrowCreateFailure(RuntimeException ex, PurchaseOrderRequest request, UUID createdByUserId) {
        throw ex;
    }


    /** Money is kept to 2 decimals (what the database stores), rounded per line so every total adds up. */
    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, java.math.RoundingMode.HALF_UP);
    }
}
