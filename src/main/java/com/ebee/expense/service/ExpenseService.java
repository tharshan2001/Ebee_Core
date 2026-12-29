package com.ebee.expense.service;

import java.time.LocalDate;
import org.springframework.data.domain.Sort;
import com.ebee.expense.dto.ExpenseSummary;
import com.ebee.common.util.SearchPatterns;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.common.port.StoragePort;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.dto.ExpenseResponse;
import com.ebee.expense.entity.Expense;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.mapper.ExpenseMapper;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.trip.entity.Trip;
import com.ebee.trip.repository.TripRepository;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExpenseService {

    private final ExpenseRepository expenseRepository;
    private final ExpenseMapper expenseMapper;
    private final UserRepository userRepository;
    private final DriverRepository driverRepository;
    private final SecurityService securityService;
    private final AuditLogService auditLogService;
    private final StoragePort storagePort;
    private final TripRepository tripRepository;
    private final com.ebee.finance.service.MoneyAccountService moneyAccountService;
    private final com.ebee.notification.DriverNotifier driverNotifier;
    private final com.ebee.accounting.service.AccountingPeriodService accountingPeriodService;
    private final com.ebee.accounting.service.ProfitCorrectionService profitCorrections;

    @Transactional
    public ExpenseResponse createExpense(ExpenseRequest request, MultipartFile receipt) {
        requireBookable(request);
        User currentUser = userRepository.findById(securityService.getCurrentUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", securityService.getCurrentUserId()));

        Expense.ExpenseBuilder builder = Expense.builder()
                .category(request.getCategory())
                .description(request.getDescription())
                .dateIncurred(request.getDateIncurred())
                .createdBy(currentUser);

        BigDecimal amount = request.getAmount() == null ? null
                : request.getAmount().setScale(2, java.math.RoundingMode.HALF_UP);
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException("Amount must be positive for " + request.getCategory() + " category");
        }
        builder.amount(amount);

        // There is no per-km rate, so a mileage claim carries the amount entered, with the distance alongside it.
        if (request.getCategory() == ExpenseCategory.MILEAGE) {
            if (request.getDistanceKm() == null || request.getDistanceKm().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalStateException("Distance km is required for MILEAGE category and must be positive");
            }
            builder.distanceKm(request.getDistanceKm());
        } else if (request.getDistanceKm() != null) {
            throw new IllegalStateException("Distance km should only be set for MILEAGE category");
        }

        Driver driver = resolveDriver(request, currentUser);
        if (driver != null) {
            builder.driver(driver);
        }

        if (request.getTripId() != null) {
            Trip trip = tripRepository.findById(request.getTripId())
                    .orElseThrow(() -> new ResourceNotFoundException("Trip", "id", request.getTripId()));
            if (!isStaff(currentUser) && (trip.getDriver() == null || driver == null
                    || !trip.getDriver().getId().equals(driver.getId()))) {
                throw new IllegalStateException("You can only claim expenses for your own trips");
            }
            if (trip.getDriver() != null && driver != null && !trip.getDriver().getId().equals(driver.getId())) {
                throw new IllegalStateException("Expense driver must match trip driver");
            }
            builder.trip(trip);
        }

        if (isStaff(currentUser)) {
            builder.status(ExpenseStatus.APPROVED);
            builder.approvedBy(currentUser);
            builder.approvedAt(LocalDateTime.now());
        }

        Expense expense = builder.build();

        expense = expenseRepository.save(expense);
        if (expense.getStatus() == ExpenseStatus.APPROVED) {
            payOut(expense, request.getAccountId());
        }
        // Last, so a failure above can't leave an uploaded file nobody points to.
        if (receipt != null && !receipt.isEmpty()) {
            expense.setReceiptUrl(storagePort.uploadFile(receipt, "expenses", "Expense"));
            expense = expenseRepository.save(expense);
        }

        auditLogService.record(AuditAction.CREATE, "Expense", expense.getId(),
                "Expense " + expense.getCategory() + " LKR " + expense.getAmount() + " created by " + currentUser.getEmail());

        log.info("Expense {} created with status {} by user {}", expense.getId(), expense.getStatus(), currentUser.getEmail());
        return expenseMapper.toResponse(expense);
    }

    private static boolean isStaff(User user) {
        return user.getRole() == RoleType.ADMIN || user.getRole() == RoleType.SUPER_ADMIN;
    }

    /**
     * Whose expense it is. Admins may name any driver. A driver's claim is always their own, and a
     * different driver id is refused; anyone else (agents) cannot attach a driver at all.
     */
    private Driver resolveDriver(ExpenseRequest request, User currentUser) {
        if (isStaff(currentUser)) {
            return request.getDriverId() == null ? null : driverRepository.findById(request.getDriverId())
                    .orElseThrow(() -> new ResourceNotFoundException("Driver", "id", request.getDriverId()));
        }
        if (currentUser.getRole() != RoleType.DRIVER) {
            if (request.getDriverId() != null) {
                throw new IllegalStateException("Only a driver or an admin can attach a driver to an expense");
            }
            return null;
        }
        Driver own = driverRepository.findByUserId(currentUser.getId())
                .orElseThrow(() -> new IllegalStateException("Your account has no driver profile"));
        if (request.getDriverId() != null && !request.getDriverId().equals(own.getId())) {
            throw new IllegalStateException("You can only file expenses for yourself");
        }
        return own;
    }

    @Transactional(readOnly = true)
    public ExpenseResponse getExpenseById(UUID id) {
        // Not findExpense: Postgres refuses a row lock in a read-only transaction.
        Expense expense = expenseRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Expense", "id", id));
        return withDiscountLeft(List.of(expense)).get(0);
    }

    @Transactional(readOnly = true)
    public Page<ExpenseResponse> getAllExpenses(int page, int size) {
        return getAllExpenses(page, size, null);
    }

    /** All expenses, newest first; with {@code status}, only those (e.g. PENDING for the approval queue). */
    @Transactional(readOnly = true)
    public Page<ExpenseResponse> getAllExpenses(int page, int size, ExpenseStatus status) {
        PageRequest pageable = PageRequest.of(page, Math.min(size, 200));
        return (status == null
                ? expenseRepository.findAllByOrderByCreatedAtDesc(pageable)
                : expenseRepository.findByStatusOrderByCreatedAtDesc(status, pageable))
                .map(expenseMapper::toResponse);
    }

    /**
     * @param mine         only the signed-in user's own expenses
     * @param oldestFirst  by date incurred (the approval queue); otherwise newest entry first
     */
    @Transactional(readOnly = true)
    public Page<ExpenseResponse> searchExpenses(ExpenseStatus status, ExpenseCategory category, String search,
                                                boolean mine, boolean oldestFirst, int page, int size) {
        Sort sort = oldestFirst
                ? Sort.by("dateIncurred", "createdAt", "id")
                : Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"));
        UUID creator = mine ? securityService.getCurrentUserId() : new UUID(0, 0);
        Page<Expense> found = expenseRepository.search(status == null, status != null ? status : ExpenseStatus.PENDING,
                        category == null, category != null ? category : ExpenseCategory.OTHER,
                        !mine, creator, SearchPatterns.contains(search), PageRequest.of(page, size, sort));
        return new org.springframework.data.domain.PageImpl<>(withDiscountLeft(found.getContent()), found.getPageable(), found.getTotalElements());
    }

    /** Responses with {@code discountLeft} filled in, reading every discount's corrections at once. */
    public List<ExpenseResponse> withDiscountLeft(List<Expense> expenses) {
        List<UUID> discounts = expenses.stream()
                .filter(e -> e.getCategory() == ExpenseCategory.DISCOUNT && e.getCorrectsId() == null)
                .map(Expense::getId).toList();
        java.util.Map<UUID, java.math.BigDecimal> corrections = new java.util.HashMap<>();
        if (!discounts.isEmpty()) {
            expenseRepository.sumCorrectionsByDiscount(discounts)
                    .forEach(row -> corrections.put((UUID) row[0], (java.math.BigDecimal) row[1]));
        }
        return expenses.stream().map(e -> {
            ExpenseResponse response = expenseMapper.toResponse(e);
            if (discounts.contains(e.getId())) {
                response.setDiscountLeft(e.getAmount().add(corrections.getOrDefault(e.getId(), java.math.BigDecimal.ZERO)));
            }
            return response;
        }).toList();
    }

    @Transactional(readOnly = true)
    public ExpenseSummary getSummary() {
        LocalDate month = LocalDate.now().withDayOfMonth(1);
        return new ExpenseSummary(expenseRepository.countByStatus(ExpenseStatus.PENDING), expenseRepository.sumPending(),
                expenseRepository.sumApprovedByDateRange(month, month.plusMonths(1).minusDays(1)),
                expenseRepository.sumApprovedByDateRange(month.minusMonths(1), month.minusDays(1)));
    }

    @Transactional(readOnly = true)
    public List<ExpenseResponse> getMyExpenses() {
        UUID userId = securityService.getCurrentUserId();
        return expenseMapper.toResponseList(expenseRepository.findByCreatedByIdOrderByCreatedAtDesc(userId));
    }

    @Transactional(readOnly = true)
    public boolean isOwner(UUID expenseId, org.springframework.security.core.Authentication authentication) {
        if (authentication == null || authentication.getName() == null) {
            return false;
        }
        return expenseRepository.findById(expenseId)
                .map(expense -> expense.getCreatedBy().getEmail().equals(authentication.getName()))
                .orElse(false);
    }

    @Transactional
    public ExpenseResponse approveExpense(UUID id) {
        return approveExpense(id, null);
    }

    /**
     * Approves a pending expense and records the money going out of {@code accountId}, or of the
     * default account for expenses when none is given (Bank & Cash settings).
     */
    @Transactional
    public ExpenseResponse approveExpense(UUID id, UUID accountId) {
        Expense expense = findExpense(id);

        if (expense.getStatus() != ExpenseStatus.PENDING) {
            throw new IllegalStateException("Expense " + id + " is not in PENDING status (current: " + expense.getStatus() + ")");
        }

        User admin = userRepository.findById(securityService.getCurrentUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", securityService.getCurrentUserId()));

        if (expense.getCreatedBy() != null && admin.getId().equals(expense.getCreatedBy().getId())) {
            throw new IllegalStateException("You cannot approve an expense you filed yourself");
        }
        expense.setStatus(ExpenseStatus.APPROVED);
        expense.setApprovedBy(admin);
        expense.setApprovedAt(LocalDateTime.now());
        expense = expenseRepository.save(expense);
        payOut(expense, accountId);
        // Its month may have been closed while it waited: then it counts today, when it is paid.
        profitCorrections.expenseDropped(expense.getId(), expense.getCategory().name(),
                expense.getDateIncurred().atStartOfDay(), expense.getAmount().negate());

        auditLogService.record(AuditAction.EXPENSE_APPROVE, "Expense", expense.getId(),
                "Expense " + expense.getCategory() + " LKR " + expense.getAmount() + " approved by " + admin.getEmail());

        log.info("Expense {} approved by {}", expense.getId(), admin.getEmail());
        tellDriver(expense, com.ebee.alert.enums.AlertType.EXPENSE_APPROVED, "Expense approved",
                "Your expense of LKR " + expense.getAmount() + " was approved.");
        return expenseMapper.toResponse(expense);
    }

    @Transactional
    public ExpenseResponse rejectExpense(UUID id, String reason) {
        Expense expense = findExpense(id);

        if (expense.getStatus() != ExpenseStatus.PENDING) {
            throw new IllegalStateException("Expense " + id + " is not in PENDING status (current: " + expense.getStatus() + ")");
        }

        User admin = userRepository.findById(securityService.getCurrentUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", securityService.getCurrentUserId()));

        expense.setStatus(ExpenseStatus.REJECTED);
        expense.setRejectionReason(reason);
        expense = expenseRepository.save(expense);

        auditLogService.record(AuditAction.EXPENSE_REJECT, "Expense", expense.getId(),
                "Expense " + expense.getCategory() + " LKR " + expense.getAmount() + " rejected by " + admin.getEmail()
                        + (reason != null ? " reason: " + reason : ""));

        log.info("Expense {} rejected by {}", expense.getId(), admin.getEmail());
        tellDriver(expense, com.ebee.alert.enums.AlertType.EXPENSE_REJECTED, "Expense rejected",
                "Your expense of LKR " + expense.getAmount() + " was rejected"
                        + (reason == null || reason.isBlank() ? "." : ": " + reason));
        return expenseMapper.toResponse(expense);
    }

    /** Approved spending leaves {@code accountId}, or the default account for expenses when none is given. */
    private void payOut(Expense expense, UUID accountId) {
        // Cash goes out of the books now: not into a closed month, and not into thin air.
        accountingPeriodService.requireOpenCurrentPeriod("an expense");
        if (accountId == null && moneyAccountService.defaultAccountName("EXPENSE").isEmpty()) {
            throw new IllegalStateException(
                    "No account is set to pay expenses from. Choose an account, or set a default EXPENSE account in Finance.");
        }
        moneyAccountService.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.OUT, expense.getAmount(), "EXPENSE", accountId,
                com.ebee.finance.entity.AccountTransaction.Type.EXPENSE, "EXPENSE", expense.getId(), "Expense " + expense.getCategory());
    }

    /**
     * Takes back an approved expense (a duplicate or a wrong amount): the money returns to the
     * account it left, and the expense drops out of the reports.
     */
    @Transactional
    public ExpenseResponse cancelExpense(UUID id, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A reason is required to cancel an expense");
        }
        Expense expense = findExpense(id);
        if (expense.getStatus() != ExpenseStatus.APPROVED) {
            throw new IllegalStateException("Only an approved expense can be cancelled (current: " + expense.getStatus() + ")");
        }
        if (expense.getCategory() == ExpenseCategory.DISCOUNT) {
            throw new IllegalStateException("A discount is undone on its order, not cancelled.");
        }
        User admin = userRepository.findById(securityService.getCurrentUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", securityService.getCurrentUserId()));
        accountingPeriodService.requireOpenCurrentPeriod("a cancelled expense");
        moneyAccountService.reverseOutgoing("EXPENSE", expense.getId(),
                com.ebee.finance.entity.AccountTransaction.Type.EXPENSE, "Expense cancelled: " + reason.trim());
        expense.setStatus(ExpenseStatus.CANCELLED);
        profitCorrections.expenseDropped(expense.getId(), expense.getCategory().name(),
                expense.getDateIncurred().atStartOfDay(), expense.getAmount());
        expense.setRejectionReason(reason.trim());
        expense = expenseRepository.save(expense);
        auditLogService.record(AuditAction.UPDATE, "Expense", expense.getId(),
                "Expense " + expense.getCategory() + " LKR " + expense.getAmount() + " cancelled by "
                        + admin.getEmail() + ": " + reason.trim());
        return expenseMapper.toResponse(expense);
    }

    private void tellDriver(Expense expense, com.ebee.alert.enums.AlertType type, String title, String message) {
        Driver driver = expense.getDriver();
        if (driver != null) {
            driverNotifier.notify(driver.getUser(), driver.getFcmToken(), type, title, message,
                    expense.getId(), "EXPENSE");
        }
    }

    /** The rules every new expense follows, whoever sends it. */
    @Transactional(readOnly = true)
    public void requireBookable(ExpenseRequest request) {
        if (request.getCategory() == ExpenseCategory.DISCOUNT) {
            throw new IllegalStateException("A discount is given on an order, not added as an expense");
        }
        if (request.getLitres() != null && request.getLitres().signum() <= 0) {
            throw new IllegalArgumentException("Litres must be more than zero");
        }
        requireUsableDate(request.getDateIncurred());
    }

    /** Not in the future, not before the books began, and not in a month that has been closed. */
    private void requireUsableDate(LocalDate date) {
        if (date == null) {
            return;
        }
        if (date.isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("The expense date cannot be in the future");
        }
        LocalDate began = accountingPeriodService.booksBeganOn();
        if (began != null && date.isBefore(began)) {
            throw new IllegalArgumentException("The books begin on " + began + ", so an expense cannot be dated " + date);
        }
        accountingPeriodService.getPeriodByMonthAndYear(date.getMonthValue(), date.getYear())
                .filter(p -> p.getStatus() != com.ebee.accounting.enums.PeriodStatus.OPEN)
                .ifPresent(p -> {
                    throw new IllegalArgumentException("The accounting period for " + date.getYear() + "-"
                            + String.format("%02d", date.getMonthValue()) + " is " + p.getStatus()
                            + "; use a date in an open month");
                });
    }

    /** Row-locked: approve and reject check the status and then pay out, so two requests must queue. */
    private Expense findExpense(UUID id) {
        return expenseRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Expense", "id", id));
    }
}
