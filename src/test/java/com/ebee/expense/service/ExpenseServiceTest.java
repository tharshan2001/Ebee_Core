package com.ebee.expense.service;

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
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExpenseServiceTest {

    @Mock private ExpenseRepository expenseRepository;
    @Mock private ExpenseMapper expenseMapper;
    @Mock private UserRepository userRepository;
    @Mock private DriverRepository driverRepository;
    @Mock private SecurityService securityService;
    @Mock private AuditLogService auditLogService;
    @Mock private StoragePort storagePort;
    @Mock private com.ebee.trip.repository.TripRepository tripRepository;
    @Mock private com.ebee.accounting.service.AccountingPeriodService accountingPeriodService;
    @Mock private com.ebee.accounting.service.ProfitCorrectionService profitCorrections;

    @org.mockito.Mock private com.ebee.finance.service.MoneyAccountService moneyAccountService;
    @Mock private com.ebee.notification.DriverNotifier driverNotifier;
    @InjectMocks private ExpenseService expenseService;

    @Captor private ArgumentCaptor<Expense> expenseCaptor;

    private User admin;
    private User agent;
    private UUID currentUserId;
    private ExpenseRequest request;

    @BeforeEach
    void setUp() {
        currentUserId = UUID.randomUUID();
        org.mockito.Mockito.lenient().when(moneyAccountService.defaultAccountName("EXPENSE")).thenReturn(Optional.of("Cash"));
        admin = User.builder().id(currentUserId).email("admin@ebee.com").role(RoleType.ADMIN).build();
        agent = User.builder().id(UUID.randomUUID()).email("agent@ebee.com").role(RoleType.AGENT).build();

        request = new ExpenseRequest();
        request.setCategory(ExpenseCategory.PETROL);
        request.setAmount(new BigDecimal("5000.00"));
        request.setDescription("Fuel for delivery van");
        request.setDateIncurred(LocalDate.now());
    }

    @Test
    void createExpense_asAdmin_setsApproved() {
        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));

        Expense expense = Expense.builder().id(UUID.randomUUID()).status(ExpenseStatus.APPROVED).build();
        when(expenseRepository.save(any())).thenReturn(expense);

        ExpenseResponse expectedResponse = new ExpenseResponse();
        when(expenseMapper.toResponse(expense)).thenReturn(expectedResponse);

        var result = expenseService.createExpense(request, null);

        assertThat(result).isEqualTo(expectedResponse);
        verify(expenseRepository).save(expenseCaptor.capture());
        assertThat(expenseCaptor.getValue().getStatus()).isEqualTo(ExpenseStatus.APPROVED);
        assertThat(expenseCaptor.getValue().getApprovedBy()).isEqualTo(admin);
        assertThat(expenseCaptor.getValue().getApprovedAt()).isNotNull();
        verify(moneyAccountService).recordMovement(eq(com.ebee.finance.entity.AccountTransaction.Direction.OUT),
                any(), eq("EXPENSE"), isNull(), eq(com.ebee.finance.entity.AccountTransaction.Type.EXPENSE),
                eq("EXPENSE"), eq(expense.getId()), any());
        verify(auditLogService).record(eq(AuditAction.CREATE), eq("Expense"), any(), anyString());
    }

    @Test
    void createExpense_asAgent_setsPending() {
        when(securityService.getCurrentUserId()).thenReturn(agent.getId());
        when(userRepository.findById(agent.getId())).thenReturn(Optional.of(agent));

        Expense expense = Expense.builder().id(UUID.randomUUID()).status(ExpenseStatus.PENDING).build();
        when(expenseRepository.save(any())).thenReturn(expense);
        when(expenseMapper.toResponse(expense)).thenReturn(new ExpenseResponse());

        expenseService.createExpense(request, null);

        verify(expenseRepository).save(expenseCaptor.capture());
        assertThat(expenseCaptor.getValue().getStatus()).isEqualTo(ExpenseStatus.PENDING);
        verifyNoInteractions(moneyAccountService);
    }

    @Test
    void createExpense_withDriver_linksDriver() {
        UUID driverId = UUID.randomUUID();
        request.setDriverId(driverId);
        Driver driver = Driver.builder().id(driverId).build();

        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        Expense expense = Expense.builder().id(UUID.randomUUID()).status(ExpenseStatus.APPROVED).build();
        when(expenseRepository.save(any())).thenReturn(expense);
        when(expenseMapper.toResponse(expense)).thenReturn(new ExpenseResponse());

        expenseService.createExpense(request, null);

        verify(expenseRepository).save(expenseCaptor.capture());
        assertThat(expenseCaptor.getValue().getDriver()).isEqualTo(driver);
    }

    @Test
    void createExpense_withReceipt_uploads() {
        var receipt = mock(org.springframework.web.multipart.MultipartFile.class);
        when(receipt.isEmpty()).thenReturn(false);

        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));
        when(storagePort.uploadFile(receipt, "expenses", "Expense")).thenReturn("https://s3.url/receipt.pdf");

        Expense expense = Expense.builder().id(UUID.randomUUID()).build();
        when(expenseRepository.save(any())).thenReturn(expense);
        when(expenseMapper.toResponse(expense)).thenReturn(new ExpenseResponse());

        expenseService.createExpense(request, receipt);

        // Saved once, then again with the receipt link (the file is uploaded last).
        verify(expenseRepository, org.mockito.Mockito.times(2)).save(expenseCaptor.capture());
        assertThat(expense.getReceiptUrl()).isEqualTo("https://s3.url/receipt.pdf");
    }

    @Test
    void approveExpense_pendingStatus_succeeds() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = Expense.builder()
                .id(expenseId)
                .status(ExpenseStatus.PENDING)
                .category(ExpenseCategory.PETROL)
                .amount(new BigDecimal("5000"))
                .build();

        when(expenseRepository.findByIdForUpdate(expenseId)).thenReturn(Optional.of(expense));
        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));

        Expense saved = Expense.builder().id(expenseId).status(ExpenseStatus.APPROVED).category(ExpenseCategory.PETROL)
                .amount(new BigDecimal("5000")).dateIncurred(LocalDate.now()).approvedBy(admin).approvedAt(LocalDateTime.now()).build();
        when(expenseRepository.save(any())).thenReturn(saved);
        when(expenseMapper.toResponse(saved)).thenReturn(new ExpenseResponse());

        expenseService.approveExpense(expenseId);

        verify(moneyAccountService).recordMovement(eq(com.ebee.finance.entity.AccountTransaction.Direction.OUT),
                any(), eq("EXPENSE"), isNull(), eq(com.ebee.finance.entity.AccountTransaction.Type.EXPENSE),
                eq("EXPENSE"), eq(expenseId), anyString());
        verify(expenseRepository).save(expenseCaptor.capture());
        assertThat(expenseCaptor.getValue().getStatus()).isEqualTo(ExpenseStatus.APPROVED);
        assertThat(expenseCaptor.getValue().getApprovedBy()).isEqualTo(admin);
        verify(auditLogService).record(eq(AuditAction.EXPENSE_APPROVE), eq("Expense"), eq(expenseId), anyString());
    }

    @Test
    void approveExpense_withAccount_paysFromThatAccount() {
        UUID expenseId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Expense expense = Expense.builder().id(expenseId).status(ExpenseStatus.PENDING)
                .category(ExpenseCategory.PARKING).amount(new BigDecimal("300")).dateIncurred(LocalDate.now()).build();
        when(expenseRepository.findByIdForUpdate(expenseId)).thenReturn(Optional.of(expense));
        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));
        when(expenseRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        expenseService.approveExpense(expenseId, accountId);

        verify(moneyAccountService).recordMovement(eq(com.ebee.finance.entity.AccountTransaction.Direction.OUT),
                any(), eq("EXPENSE"), eq(accountId), eq(com.ebee.finance.entity.AccountTransaction.Type.EXPENSE),
                eq("EXPENSE"), eq(expenseId), anyString());
    }

    @Test
    void approveExpense_alreadyApproved_throws() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = Expense.builder().id(expenseId).status(ExpenseStatus.APPROVED).build();
        when(expenseRepository.findByIdForUpdate(expenseId)).thenReturn(Optional.of(expense));

        assertThatThrownBy(() -> expenseService.approveExpense(expenseId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not in PENDING status");
    }

    @Test
    void rejectExpense_pendingStatus_succeeds() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = Expense.builder()
                .id(expenseId)
                .status(ExpenseStatus.PENDING)
                .category(ExpenseCategory.PETROL)
                .amount(new BigDecimal("5000"))
                .build();

        when(expenseRepository.findByIdForUpdate(expenseId)).thenReturn(Optional.of(expense));
        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));

        Expense saved = Expense.builder().id(expenseId).status(ExpenseStatus.REJECTED).build();
        when(expenseRepository.save(any())).thenReturn(saved);
        when(expenseMapper.toResponse(saved)).thenReturn(new ExpenseResponse());

        expenseService.rejectExpense(expenseId, "Invalid receipt");

        verify(expenseRepository).save(expenseCaptor.capture());
        assertThat(expenseCaptor.getValue().getStatus()).isEqualTo(ExpenseStatus.REJECTED);
        assertThat(expenseCaptor.getValue().getRejectionReason()).isEqualTo("Invalid receipt");
        verify(auditLogService).record(eq(AuditAction.EXPENSE_REJECT), eq("Expense"), eq(expenseId), anyString());
    }

    @Test
    void getExpenseById_notFound_throws() {
        UUID id = UUID.randomUUID();
        when(expenseRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> expenseService.getExpenseById(id))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Expense not found");
    }

    @Test
    void isOwner_returnsTrueForOwner() {
        UUID expenseId = UUID.randomUUID();
        User owner = User.builder().id(UUID.randomUUID()).email("owner@ebee.com").build();
        Expense expense = Expense.builder().id(expenseId).createdBy(owner).build();

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));

        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                "owner@ebee.com", null, null);

        assertThat(expenseService.isOwner(expenseId, auth)).isTrue();
    }

    @Test
    void isOwner_returnsFalseForNonOwner() {
        UUID expenseId = UUID.randomUUID();
        User owner = User.builder().id(UUID.randomUUID()).email("owner@ebee.com").build();
        Expense expense = Expense.builder().id(expenseId).createdBy(owner).build();

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));

        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                "other@ebee.com", null, null);

        assertThat(expenseService.isOwner(expenseId, auth)).isFalse();
    }

    private User driverUser() {
        return User.builder().id(UUID.randomUUID()).email("driver@ebee.com").role(RoleType.DRIVER).build();
    }

    @Test
    void createExpense_asDriver_isAlwaysTheirOwn() {
        User du = driverUser();
        Driver own = Driver.builder().id(UUID.randomUUID()).build();
        when(securityService.getCurrentUserId()).thenReturn(du.getId());
        when(userRepository.findById(du.getId())).thenReturn(Optional.of(du));
        when(driverRepository.findByUserId(du.getId())).thenReturn(Optional.of(own));
        Expense saved = Expense.builder().id(UUID.randomUUID()).status(ExpenseStatus.PENDING).build();
        when(expenseRepository.save(any())).thenReturn(saved);
        when(expenseMapper.toResponse(saved)).thenReturn(new ExpenseResponse());

        expenseService.createExpense(request, null);

        verify(expenseRepository).save(expenseCaptor.capture());
        assertThat(expenseCaptor.getValue().getDriver()).isEqualTo(own);
    }

    @Test
    void createExpense_asDriver_cannotNameAnotherDriver() {
        User du = driverUser();
        when(securityService.getCurrentUserId()).thenReturn(du.getId());
        when(userRepository.findById(du.getId())).thenReturn(Optional.of(du));
        when(driverRepository.findByUserId(du.getId())).thenReturn(Optional.of(Driver.builder().id(UUID.randomUUID()).build()));
        request.setDriverId(UUID.randomUUID());

        assertThatThrownBy(() -> expenseService.createExpense(request, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("for yourself");
        verify(expenseRepository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void createExpense_asDriver_cannotClaimSomeoneElsesTrip() {
        User du = driverUser();
        Driver own = Driver.builder().id(UUID.randomUUID()).build();
        UUID tripId = UUID.randomUUID();
        com.ebee.trip.entity.Trip trip = new com.ebee.trip.entity.Trip();
        trip.setDriver(Driver.builder().id(UUID.randomUUID()).build());
        when(securityService.getCurrentUserId()).thenReturn(du.getId());
        when(userRepository.findById(du.getId())).thenReturn(Optional.of(du));
        when(driverRepository.findByUserId(du.getId())).thenReturn(Optional.of(own));
        when(tripRepository.findById(tripId)).thenReturn(Optional.of(trip));
        request.setTripId(tripId);

        assertThatThrownBy(() -> expenseService.createExpense(request, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("your own trips");
    }

    @Test
    void createExpense_asAgent_cannotAttachADriver() {
        when(securityService.getCurrentUserId()).thenReturn(agent.getId());
        when(userRepository.findById(agent.getId())).thenReturn(Optional.of(agent));
        request.setDriverId(UUID.randomUUID());

        assertThatThrownBy(() -> expenseService.createExpense(request, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Only a driver or an admin");
    }

    @Test
    void approveExpense_withNoAccountAnywhere_isRefused_andNothingIsSaved() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = Expense.builder().id(expenseId).status(ExpenseStatus.PENDING)
                .createdBy(agent).category(ExpenseCategory.PARKING).amount(new BigDecimal("300")).dateIncurred(LocalDate.now()).build();
        when(expenseRepository.findByIdForUpdate(expenseId)).thenReturn(Optional.of(expense));
        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));
        when(expenseRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(moneyAccountService.defaultAccountName("EXPENSE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> expenseService.approveExpense(expenseId))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("No account is set");
        verify(moneyAccountService, org.mockito.Mockito.never()).recordMovement(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void approveExpense_cannotApproveYourOwn() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = Expense.builder().id(expenseId).status(ExpenseStatus.PENDING)
                .createdBy(admin).category(ExpenseCategory.PARKING).amount(new BigDecimal("300")).dateIncurred(LocalDate.now()).build();
        when(expenseRepository.findByIdForUpdate(expenseId)).thenReturn(Optional.of(expense));
        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> expenseService.approveExpense(expenseId))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("filed yourself");
    }

    @Test
    void createExpense_dateInTheFuture_orInAClosedMonth_isRefused() {
        request.setDateIncurred(LocalDate.now().plusDays(1));
        assertThatThrownBy(() -> expenseService.createExpense(request, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("future");

        LocalDate past = LocalDate.now().minusMonths(2);
        request.setDateIncurred(past);
        com.ebee.accounting.entity.AccountingPeriod closed = com.ebee.accounting.entity.AccountingPeriod.builder()
                .status(com.ebee.accounting.enums.PeriodStatus.CLOSED).build();
        when(accountingPeriodService.getPeriodByMonthAndYear(past.getMonthValue(), past.getYear()))
                .thenReturn(Optional.of(closed));
        assertThatThrownBy(() -> expenseService.createExpense(request, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("open month");
        verify(expenseRepository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void cancelExpense_returnsTheMoney_andDropsTheExpense() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = Expense.builder().id(expenseId).status(ExpenseStatus.APPROVED)
                .category(ExpenseCategory.PARKING).amount(new BigDecimal("300")).dateIncurred(LocalDate.now()).build();
        when(expenseRepository.findByIdForUpdate(expenseId)).thenReturn(Optional.of(expense));
        when(securityService.getCurrentUserId()).thenReturn(currentUserId);
        when(userRepository.findById(currentUserId)).thenReturn(Optional.of(admin));
        when(expenseRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        expenseService.cancelExpense(expenseId, "  duplicate ");

        verify(moneyAccountService).reverseOutgoing(eq("EXPENSE"), eq(expenseId),
                eq(com.ebee.finance.entity.AccountTransaction.Type.EXPENSE), anyString());
        assertThat(expense.getStatus()).isEqualTo(ExpenseStatus.CANCELLED);
        assertThat(expense.getRejectionReason()).isEqualTo("duplicate");
    }

    @Test
    void cancelExpense_needsAReason_andAnApprovedExpense() {
        UUID expenseId = UUID.randomUUID();
        assertThatThrownBy(() -> expenseService.cancelExpense(expenseId, " "))
                .isInstanceOf(IllegalArgumentException.class);
        Expense pending = Expense.builder().id(expenseId).status(ExpenseStatus.PENDING).build();
        when(expenseRepository.findByIdForUpdate(expenseId)).thenReturn(Optional.of(pending));
        assertThatThrownBy(() -> expenseService.cancelExpense(expenseId, "oops"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Only an approved");
    }
}
