package com.ebee.supplier.service;

import org.springframework.data.domain.PageRequest;
import com.ebee.common.util.SearchPatterns;
import com.ebee.common.response.PageResponse;
import com.ebee.accounting.repository.SupplierLedgerRepository;
import com.ebee.accounting.service.LedgerService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.common.util.PhoneUtils;
import com.ebee.purchase.entity.PurchaseOrder;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.purchase.enums.PurchasePaymentStatus;
import com.ebee.purchase.repository.PurchaseOrderRepository;
import com.ebee.supplier.dto.*;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.mapper.SupplierMapper;
import com.ebee.supplier.repository.SupplierRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@Transactional
public class SupplierServiceImpl implements SupplierService {

    private final SupplierRepository supplierRepository;
    private final SupplierMapper supplierMapper;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final SupplierLedgerRepository supplierLedgerRepository;
    private final LedgerService ledgerService;
    private final SecurityService securityService;
    private final com.ebee.finance.service.MoneyAccountService moneyAccountService;
    private final com.ebee.purchase.service.PurchaseOrderPaymentService purchaseOrderPaymentService;

    public SupplierServiceImpl(SupplierRepository supplierRepository,
                               SupplierMapper supplierMapper,
                               PurchaseOrderRepository purchaseOrderRepository,
                               SupplierLedgerRepository supplierLedgerRepository,
                               LedgerService ledgerService,
                               SecurityService securityService,
                               com.ebee.finance.service.MoneyAccountService moneyAccountService,
                               com.ebee.purchase.service.PurchaseOrderPaymentService purchaseOrderPaymentService) {
        this.supplierRepository = supplierRepository;
        this.supplierMapper = supplierMapper;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.supplierLedgerRepository = supplierLedgerRepository;
        this.ledgerService = ledgerService;
        this.securityService = securityService;
        this.moneyAccountService = moneyAccountService;
        this.purchaseOrderPaymentService = purchaseOrderPaymentService;
    }

    @Override
    public SupplierResponse createSupplier(SupplierRequest request) {
        String name = request.name().trim();
        requireUnusedName(name);
        String phone = PhoneUtils.contactPhone(request.phone());
        Supplier supplier = supplierMapper.toEntity(request);
        supplier.setName(name);
        supplier.setPhone(phone);
        Supplier saved = supplierRepository.save(supplier);
        return supplierMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public SupplierResponse getSupplierById(UUID id) {
        Supplier supplier = supplierRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", id));
        return supplierMapper.toResponse(supplier);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<SupplierResponse> getAllSuppliers(String search, Pageable pageable) {
        Page<Supplier> suppliers;
        if (search != null && !search.isBlank()) {
            suppliers = supplierRepository.findByNameContainingIgnoreCase(search, pageable);
        } else {
            suppliers = supplierRepository.findAll(pageable);
        }
        return suppliers.map(supplierMapper::toResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SupplierResponse> searchSuppliers(String search) {
        return supplierRepository.findBySearchTerm(search).stream()
                .map(supplierMapper::toResponse)
                .toList();
    }

    @Override
    public SupplierResponse updateSupplier(UUID id, SupplierRequest request) {
        Supplier supplier = supplierRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", id));
        // Only changed values are checked, so older records stay editable.
        String name = request.name().trim();
        if (!name.equalsIgnoreCase(supplier.getName())) {
            requireUnusedName(name);
        }
        String phone = Objects.equals(request.phone(), supplier.getPhone())
                ? supplier.getPhone() : PhoneUtils.contactPhone(request.phone());
        supplierMapper.updateEntity(request, supplier);
        supplier.setName(name);
        supplier.setPhone(phone);
        Supplier saved = supplierRepository.save(supplier);
        return supplierMapper.toResponse(saved);
    }

    @Override
    public void deactivateSupplier(UUID id) {
        Supplier supplier = supplierRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", id));
        supplier.setActive(false);
        supplierRepository.save(supplier);
    }

    @Override
    public void activateSupplier(UUID id) {
        Supplier supplier = supplierRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", id));
        supplier.setActive(true);
        supplierRepository.save(supplier);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SupplierResponse> getSuppliersWithDues() {
        return supplierRepository.findAll(Sort.by(Sort.Direction.DESC, "outstandingBalance")).stream()
                .filter(s -> s.getOutstandingBalance() != null && s.getOutstandingBalance().compareTo(BigDecimal.ZERO) > 0)
                .map(supplierMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public SupplierOutstandingOrdersResponse getSupplierOutstandingOrders(UUID supplierId) {
        Supplier supplier = supplierRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", supplierId));

        List<PurchaseOrder> unpaidOrders = purchaseOrderRepository.findBySupplierIdAndPaymentStatusInOrderByReceivedAtAsc(
                supplierId, List.of(PurchasePaymentStatus.UNPAID, PurchasePaymentStatus.PARTIALLY_PAID)).stream()
                .filter(po -> po.getStatus() != com.ebee.purchase.enums.PurchaseOrderStatus.CANCELLED)
                .toList();

        List<SupplierOutstandingOrdersResponse.PurchaseOrderOutstanding> orderOutstandings = unpaidOrders.stream()
                .map(po -> new SupplierOutstandingOrdersResponse.PurchaseOrderOutstanding(
                        po.getId(),
                        po.getPoNumber(),
                        po.getReceivedAt(),
                        po.getTotalAmount(),
                        po.getPaidAmount(),
                        po.amountOwedNow()
                ))
                .filter(o -> o.outstandingBalance().signum() > 0)
                .toList();

        BigDecimal totalOutstanding = orderOutstandings.stream()
                .map(o -> o.outstandingBalance())
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new SupplierOutstandingOrdersResponse(
                supplierId,
                supplier.getName(),
                totalOutstanding,
                orderOutstandings
        );
    }

    @Override
    public SupplierPaymentResponse recordSupplierPayment(UUID supplierId, BigDecimal amount, PurchasePaymentMethod paymentMethod, String description) {
        if (paymentMethod == PurchasePaymentMethod.CREDIT) {
            throw new IllegalArgumentException("Credit is not a way of paying. Choose how the money was paid.");
        }
        supplierRepository.lock(supplierId);
        Supplier supplier = supplierRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", supplierId));

        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Payment amount must be positive");
        }
        List<PurchaseOrder> unpaidOrders = purchaseOrderRepository.findBySupplierIdAndPaymentStatusInOrderByReceivedAtAsc(
                supplierId, List.of(PurchasePaymentStatus.UNPAID, PurchasePaymentStatus.PARTIALLY_PAID)).stream()
                .filter(po -> po.getStatus() != com.ebee.purchase.enums.PurchaseOrderStatus.CANCELLED)
                .toList();

        BigDecimal remaining = amount;
        int settledCount = 0;

        for (PurchaseOrder candidate : unpaidOrders) {
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) break;
            // The supplier is locked, so the list is still true: a payment on one of its orders waits too.
            PurchaseOrder order = purchaseOrderRepository.findByIdWithItemsLocked(candidate.getId()).orElse(null);
            if (order == null || order.getPaymentStatus() == PurchasePaymentStatus.PAID
                    || order.getOutstandingBalance().signum() <= 0) {
                continue;
            }
            BigDecimal payAmount = remaining.min(order.getOutstandingBalance());
            purchaseOrderPaymentService.applyToOrder(order, payAmount, paymentMethod,
                    "Payment for PO " + order.getPoNumber() + " via " + paymentMethod);
            remaining = remaining.subtract(payAmount);
            settledCount++;
        }

        // What is left over goes against amounts not tied to an order, such as ones added by hand.
        if (remaining.signum() > 0) {
            BigDecimal owed = ledgerService.getSupplierBalance(supplierId);
            BigDecimal onAccount = remaining.min(owed);
            if (onAccount.signum() > 0) {
                ledgerService.recordSupplierPayment(supplierId, null, onAccount,
                        description != null ? description : "Payment for outstanding via " + paymentMethod,
                        java.time.LocalDate.now(), "Supplier Payment", securityService.getCurrentUserId());
                remaining = remaining.subtract(onAccount);
            }
        }
        if (remaining.signum() > 0) {
            // Rolls the whole payment back: money beyond what is owed would otherwise go unrecorded.
            throw new IllegalArgumentException("Payment is " + remaining + " more than what is owed to this supplier");
        }

        syncSupplierOutstanding(supplier);
        supplier = supplierRepository.save(supplier);
        moneyAccountService.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.OUT, amount,
                paymentMethod.name(), null, com.ebee.finance.entity.AccountTransaction.Type.SUPPLIER_PAYMENT, "SUPPLIER", supplierId,
                "Supplier payment to " + supplier.getName());

        return new SupplierPaymentResponse(
                supplierId,
                supplier.getName(),
                amount,
                settledCount,
                supplier.getOutstandingBalance()
        );
    }

    @Override
    public SupplierAdjustmentResponse manualAdjustOutstanding(UUID supplierId, AdjustOutstandingRequest request) {
        supplierRepository.lock(supplierId);
        Supplier supplier = supplierRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", "id", supplierId));

        if (request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Adjustment amount must be positive");
        }

        ledgerService.recordSupplierOutstandingIncrease(
                supplierId,
                request.amount(),
                request.date(),
                request.description(),
                "Outstanding Adjustment",
                securityService.getCurrentUserId()
        );

        syncSupplierOutstanding(supplier);
        supplier = supplierRepository.save(supplier);

        return new SupplierAdjustmentResponse(
                supplierId,
                supplier.getName(),
                request.amount(),
                request.date(),
                request.description(),
                supplier.getOutstandingBalance()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public SupplierDuesPage getDuesPage(String search, int page, int size) {
        Sort sort = Sort.by(Sort.Direction.DESC, "outstandingBalance").and(Sort.by("id"));
        Page<SupplierResponse> found = supplierRepository
                .findDues(SearchPatterns.contains(search), PageRequest.of(page, size, sort))
                .map(supplierMapper::toResponse);
        Object[] totals = supplierRepository.duesTotals().get(0);
        var largest = supplierRepository.findFirstByOutstandingBalanceGreaterThanOrderByOutstandingBalanceDesc(BigDecimal.ZERO);
        return new SupplierDuesPage(PageResponse.from(found), (Long) totals[0], (BigDecimal) totals[1],
                largest.map(Supplier::getName).orElse(null),
                largest.map(Supplier::getOutstandingBalance).orElse(BigDecimal.ZERO));
    }

    private void requireUnusedName(String name) {
        if (supplierRepository.findFirstByNameIgnoreCase(name).isPresent()) {
            throw new IllegalArgumentException("A supplier named '" + name + "' already exists");
        }
    }

    /** Never negative, like PurchaseOrderPaymentService: a prepaid supplier shows 0 and the ledger holds the rest. */
    public void syncSupplierOutstanding(Supplier supplier) {
        BigDecimal actual = supplierLedgerRepository.calculateBalance(supplier.getId()).max(BigDecimal.ZERO);
        supplier.setOutstandingBalance(actual);
    }
}
