package com.ebee.finance.service;

import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.finance.dto.AccountStatement;
import com.ebee.finance.dto.PaymentAccountRequest;
import com.ebee.finance.dto.PaymentAccountResponse;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.finance.entity.AccountTransaction.Direction;
import com.ebee.finance.entity.AccountTransaction.Type;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.finance.entity.PaymentAccountDefault;
import com.ebee.finance.repository.AccountTransactionRepository;
import com.ebee.finance.repository.PaymentAccountDefaultRepository;
import com.ebee.finance.repository.PaymentAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bank and cash accounts. Every real movement of money — customer receipts, refunds, supplier
 * payments, expenses, commission payouts — is recorded here against the account it went
 * through, so each account's balance is what is actually in it.
 */
@Service
public class MoneyAccountService {

    private final PaymentAccountRepository accountRepository;
    private final AccountTransactionRepository transactionRepository;
    private final PaymentAccountDefaultRepository defaultRepository;
    private final SecurityService securityService;
    private final AccountingPeriodService accountingPeriodService;

    public MoneyAccountService(PaymentAccountRepository accountRepository,
                               AccountTransactionRepository transactionRepository,
                               PaymentAccountDefaultRepository defaultRepository,
                               SecurityService securityService,
                               AccountingPeriodService accountingPeriodService) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.defaultRepository = defaultRepository;
        this.securityService = securityService;
        this.accountingPeriodService = accountingPeriodService;
    }

    // ── recording business money movements ─────────────────────────────

    /**
     * Record money moving through the account picked by the caller, or else the default account
     * for {@code purpose} (a payment method name like CASH/CHEQUE, or EXPENSE / COMMISSION_PAYOUT /
     * REFUND). Returns null when no money moves (a zero amount, or CREDIT). Refused when there is no
     * account to use, since the ledgers would then show money the accounts never saw.
     */
    @Transactional
    public AccountTransaction recordMovement(Direction direction, BigDecimal amount, String purpose, UUID accountId,
                                             Type type, String referenceType, UUID referenceId, String description) {
        return recordMovement(direction, amount, purpose, accountId, type, referenceType, referenceId, description, LocalDate.now());
    }

    /** As above, for something that happened on an earlier day. */
    @Transactional
    public AccountTransaction recordMovement(Direction direction, BigDecimal amount, String purpose, UUID accountId,
                                             Type type, String referenceType, UUID referenceId, String description,
                                             LocalDate date) {
        if (amount == null || amount.signum() <= 0) {
            return null;
        }
        PaymentAccount account = accountId != null ? requireActive(accountId) : defaultAccount(purpose);
        if (account == null) {
            if ("CREDIT".equals(purpose)) {
                return null;
            }
            throw noAccountFor(purpose);
        }
        return transactionRepository.save(new AccountTransaction(account, date, direction, amount, type,
                referenceType, referenceId, null, description, securityService.getCurrentUserId()));
    }

    /**
     * Puts back, into the account each one left, the money that went OUT for a reference (an expense
     * that is cancelled). Returns the total returned; zero when nothing had been recorded.
     */
    @Transactional
    public BigDecimal reverseOutgoing(String referenceType, UUID referenceId, Type type, String description) {
        BigDecimal total = BigDecimal.ZERO;
        for (AccountTransaction t : transactionRepository
                .findByReferenceTypeAndReferenceIdAndDirection(referenceType, referenceId, Direction.OUT)) {
            transactionRepository.save(new AccountTransaction(t.getAccount(), LocalDate.now(), Direction.IN, t.getAmount(),
                    type, referenceType, referenceId, null, description, securityService.getCurrentUserId()));
            total = total.add(t.getAmount());
        }
        return total;
    }

    /** Money going out where some account must pay it (refunds): falls back to the REFUND default. */
    @Transactional
    public AccountTransaction recordPayout(BigDecimal amount, String purpose, UUID accountId, Type type,
                                           String referenceType, UUID referenceId, String description) {
        PaymentAccount account = accountId != null ? requireActive(accountId) : defaultAccount(purpose);
        UUID chosen = account != null ? account.getId() : null;
        if (chosen == null) {
            PaymentAccount refund = defaultAccount("REFUND");
            chosen = refund != null ? refund.getId() : null;
        }
        if (chosen == null) {
            throw noAccountFor("REFUND");
        }
        return recordMovement(Direction.OUT, amount, purpose, chosen, type, referenceType, referenceId, description);
    }

    /**
     * Refunds a customer from the account(s) their money for this order is in now, newest receipt
     * first: a banked cheque from the bank it went to, however the order was sold. Whatever no receipt
     * covers (paid from an advance, or before receipts were recorded, or into an account since closed)
     * goes out as {@link #recordPayout} would.
     *
     * @param paidBy how the money is handed back, when the office chose: CASH leaves a cash account and
     *               BANK_TRANSFER a bank account, whatever the customer paid with. Null = as it came in.
     */
    @Transactional
    public void recordCustomerRefund(UUID orderId, BigDecimal amount, String fallbackPurpose, String paidBy, String description) {
        PaymentAccount.Type only = "CASH".equals(paidBy) ? PaymentAccount.Type.CASH
                : "BANK_TRANSFER".equals(paidBy) ? PaymentAccount.Type.BANK : null;
        Map<UUID, BigDecimal> held = new java.util.LinkedHashMap<>();
        Map<UUID, PaymentAccount> received = new java.util.HashMap<>();
        for (AccountTransaction receipt : transactionRepository.receiptsForOrder(orderId)) {
            PaymentAccount now = whereNow(receipt, receipt.getAmount());
            held.merge(now.getId(), receipt.getAmount(), BigDecimal::add);
            received.put(now.getId(), now);
        }
        for (AccountTransaction refunded : transactionRepository
                .findByReferenceTypeAndReferenceIdAndDirection("ORDER", orderId, Direction.OUT)) {
            held.computeIfPresent(refunded.getAccount().getId(), (id, sum) -> sum.subtract(refunded.getAmount()));
        }

        BigDecimal remaining = amount;
        boolean chequeGone = false;
        for (Map.Entry<UUID, BigDecimal> entry : held.entrySet()) {
            PaymentAccount account = received.get(entry.getKey());
            BigDecimal part = remaining.min(entry.getValue());
            if (part.signum() <= 0 || !account.isActive() || (only != null && account.getType() != only)) {
                continue;
            }
            // Cheques are banked in bulk: only hand one back while the account still holds enough.
            if (account.getType() == PaymentAccount.Type.CHEQUES_IN_HAND
                    && balance(account.getId(), LocalDate.now()).compareTo(part) < 0) {
                chequeGone = true;
                continue;
            }
            recordMovement(Direction.OUT, part, null, account.getId(), Type.CUSTOMER_REFUND, "ORDER", orderId, description);
            remaining = remaining.subtract(part);
        }
        if (remaining.signum() > 0) {
            String purpose = paidBy != null ? paidBy : fallbackPurpose;
            PaymentAccount usual = defaultAccount(purpose);
            if (chequeGone || (usual != null && usual.getType() == PaymentAccount.Type.CHEQUES_IN_HAND
                    && balance(usual.getId(), LocalDate.now()).compareTo(remaining) < 0)) {
                // The cheque is in the bank already, so its money comes back from there.
                purpose = "BANK_TRANSFER";
            }
            recordPayout(remaining, purpose, null, Type.CUSTOMER_REFUND, "ORDER", orderId, description);
        }
    }

    /**
     * Cheques are banked together, so no deposit names its cheques: this one went with the first deposit
     * since it was received that is big enough to hold it. With none, it is still in hand.
     */
    @Transactional(readOnly = true)
    public PaymentAccount whereNow(AccountTransaction receipt, BigDecimal amount) {
        PaymentAccount account = receipt.getAccount();
        if (account.getType() != PaymentAccount.Type.CHEQUES_IN_HAND) {
            return account;
        }
        return transactionRepository.depositsSince(account.getId(), receipt.getCreatedAt()).stream()
                .filter(d -> d.getAmount().compareTo(amount) >= 0).findFirst()
                .flatMap(d -> transactionRepository.findByTransferGroupAndDirection(
                        d.getTransferGroup(), Direction.IN).stream().findFirst())
                .map(AccountTransaction::getAccount).orElse(account);
    }

    private static IllegalStateException noAccountFor(String purpose) {
        String what = purpose == null ? "this payment" : purpose.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return new IllegalStateException("No active account is set for " + what
                + ", so nothing was saved. Choose an account, or set the default in Bank & Cash.");
    }

    /** The account {@link #recordMovement} would use for {@code purpose} when the caller picks none. */
    @Transactional(readOnly = true)
    public java.util.Optional<String> defaultAccountName(String purpose) {
        return java.util.Optional.ofNullable(defaultAccount(purpose)).map(PaymentAccount::getName);
    }

    private PaymentAccount defaultAccount(String purpose) {
        if (purpose == null) {
            return null;
        }
        return defaultRepository.findById(purpose).map(PaymentAccountDefault::getAccount)
                .filter(PaymentAccount::isActive).orElse(null);
    }

    // ── accounts ───────────────────────────────────────────────────────

    @Transactional
    public PaymentAccountResponse createAccount(PaymentAccountRequest request) {
        if (accountRepository.existsByNameIgnoreCase(request.name().trim())) {
            throw new IllegalArgumentException("An account named '" + request.name() + "' already exists");
        }
        PaymentAccount account = accountRepository.save(new PaymentAccount(request.name().trim(), request.type(),
                request.bankName(), request.accountNumber()));
        if (request.openingBalance() != null && request.openingBalance().signum() != 0) {
            Direction dir = request.openingBalance().signum() > 0 ? Direction.IN : Direction.OUT;
            transactionRepository.save(new AccountTransaction(account,
                    openDate(request.openingDate(), "an opening balance"), dir,
                    request.openingBalance().abs(), Type.OPENING, null, null, null, "Opening balance",
                    securityService.getCurrentUserId()));
        }
        return toResponse(account, balance(account.getId(), LocalDate.now()));
    }

    /**
     * Sets an account's opening balance: replaces its OPENING transaction (zero removes it).
     * Accounts seeded by V126 start at zero and could only get an opening balance when created,
     * so this is how real starting balances are entered before relying on the balance sheet.
     */
    @Transactional
    public PaymentAccountResponse setOpeningBalance(UUID id, BigDecimal amount, LocalDate date) {
        PaymentAccount account = requireAccount(id);
        List<AccountTransaction> previous = transactionRepository.findByAccount_IdAndType(id, Type.OPENING);
        // Removing a balance rewrites its month just as much as adding one does.
        previous.forEach(t -> accountingPeriodService.requireDateAfterClosedPeriods(t.getTxnDate(), "an opening balance"));
        transactionRepository.deleteAll(previous);
        if (amount.signum() != 0) {
            transactionRepository.save(new AccountTransaction(account, openDate(date, "an opening balance"),
                    amount.signum() > 0 ? Direction.IN : Direction.OUT, amount.abs(), Type.OPENING,
                    null, null, null, "Opening balance", securityService.getCurrentUserId()));
        }
        return toResponse(account, balance(id, LocalDate.now()));
    }

    @Transactional
    public PaymentAccountResponse updateAccount(UUID id, PaymentAccountRequest request) {
        PaymentAccount account = requireAccount(id);
        account.setName(request.name().trim());
        account.setType(request.type());
        account.setBankName(request.bankName());
        account.setAccountNumber(request.accountNumber());
        if (Boolean.FALSE.equals(request.active()) && account.isActive()) {
            List<String> uses = defaultRepository.findAll().stream()
                    .filter(d -> d.getAccount().getId().equals(id))
                    .map(d -> d.getPurpose().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')).sorted().toList();
            if (!uses.isEmpty()) {
                throw new IllegalStateException("'" + account.getName() + "' is the default account for "
                        + String.join(", ", uses) + ". Choose another default first.");
            }
        }
        if (request.active() != null) {
            account.setActive(request.active());
        }
        return toResponse(accountRepository.save(account), balance(id, LocalDate.now()));
    }

    @Transactional(readOnly = true)
    public List<PaymentAccountResponse> listAccounts(LocalDate asOf) {
        Map<UUID, BigDecimal> balances = balancesAsOf(asOf);
        return accountRepository.findAllByOrderByNameAsc().stream()
                .map(a -> toResponse(a, balances.getOrDefault(a.getId(), BigDecimal.ZERO)))
                .toList();
    }

    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> balancesAsOf(LocalDate asOf) {
        Map<UUID, BigDecimal> m = new HashMap<>();
        for (Object[] r : transactionRepository.balancesAsOf(asOf)) {
            m.put((UUID) r[0], (BigDecimal) r[1]);
        }
        return m;
    }

    @Transactional(readOnly = true)
    public BigDecimal balance(UUID accountId, LocalDate asOf) {
        return transactionRepository.balanceAsOf(accountId, asOf);
    }

    @Transactional(readOnly = true)
    public AccountStatement statement(UUID accountId, LocalDate from, LocalDate to) {
        PaymentAccount account = requireAccount(accountId);
        BigDecimal running = balance(accountId, from.minusDays(1));
        BigDecimal opening = running;
        List<AccountStatement.Line> lines = new ArrayList<>();
        for (AccountTransaction t : transactionRepository.statement(accountId, from, to)) {
            running = running.add(t.signedAmount());
            lines.add(new AccountStatement.Line(t.getId(), t.getTxnDate(), t.getType(), t.getDirection(), t.getAmount(),
                    running, t.getReferenceType(), t.getReferenceId(), t.getDescription()));
        }
        return new AccountStatement(account.getId(), account.getName(), from, to, opening, running, lines);
    }

    @Transactional(readOnly = true)
    public com.ebee.finance.dto.AccountStatementPage statementPage(UUID accountId, LocalDate from, LocalDate to,
                                                                   org.springframework.data.domain.Pageable pageable) {
        PaymentAccount account = requireAccount(accountId);
        BigDecimal opening = balance(accountId, from.minusDays(1));
        var lines = transactionRepository.statementPage(accountId, from, to, pageable).map(row -> {
            AccountTransaction t = (AccountTransaction) row[0];
            return new AccountStatement.Line(t.getId(), t.getTxnDate(), t.getType(), t.getDirection(), t.getAmount(),
                    opening.add((BigDecimal) row[1]), t.getReferenceType(), t.getReferenceId(), t.getDescription());
        });
        return new com.ebee.finance.dto.AccountStatementPage(account.getId(), account.getName(), from, to, opening,
                to.isBefore(from) ? opening : balance(accountId, to), com.ebee.common.response.PageResponse.from(lines));
    }

    // ── internal moves and owner money ─────────────────────────────────

    /** Move money between your own accounts (e.g. cash banked). Not income or spending. */
    @Transactional
    public UUID transfer(UUID fromId, UUID toId, BigDecimal amount, LocalDate date, String note) {
        return internalMove(fromId, toId, amount, date, note, Type.TRANSFER);
    }

    /** Cheques received are held in a CHEQUES_IN_HAND account until banked. */
    @Transactional
    public UUID depositCheques(UUID chequesAccountId, UUID bankAccountId, BigDecimal amount, LocalDate date, String reference) {
        PaymentAccount from = requireActive(chequesAccountId);
        if (from.getType() != PaymentAccount.Type.CHEQUES_IN_HAND) {
            throw new IllegalArgumentException("'" + from.getName() + "' is not a cheques-in-hand account");
        }
        if (requireActive(bankAccountId).getType() != PaymentAccount.Type.BANK) {
            throw new IllegalArgumentException("Cheques can only be deposited into a bank account");
        }
        return internalMove(chequesAccountId, bankAccountId, amount, date,
                "Cheque deposit" + (reference != null ? ": " + reference : ""), Type.CHEQUE_DEPOSIT);
    }

    /** Owner puts money in (capital) or takes it out (drawings). */
    @Transactional
    public AccountTransaction ownerMovement(UUID accountId, Direction direction, BigDecimal amount, LocalDate date, String note) {
        requirePositive(amount);
        PaymentAccount account = requireActive(accountId);
        Type type = direction == Direction.IN ? Type.OWNER_DEPOSIT : Type.OWNER_WITHDRAWAL;
        return transactionRepository.save(new AccountTransaction(account,
                openDate(date, direction == Direction.IN ? "an owner deposit" : "an owner withdrawal"),
                direction, amount, type, null, null, null, note, securityService.getCurrentUserId()));
    }

    private UUID internalMove(UUID fromId, UUID toId, BigDecimal amount, LocalDate date, String note, Type type) {
        requirePositive(amount);
        if (fromId.equals(toId)) {
            throw new IllegalArgumentException("Choose two different accounts");
        }
        PaymentAccount from = requireActive(fromId);
        PaymentAccount to = requireActive(toId);
        LocalDate d = openDate(date, type == Type.CHEQUE_DEPOSIT ? "a cheque deposit" : "a transfer");
        UUID group = UUID.randomUUID();
        UUID actor = securityService.getCurrentUserId();
        transactionRepository.save(new AccountTransaction(from, d, Direction.OUT, amount, type, null, null, group,
                note != null ? note : "To " + to.getName(), actor));
        transactionRepository.save(new AccountTransaction(to, d, Direction.IN, amount, type, null, null, group,
                note != null ? note : "From " + from.getName(), actor));
        return group;
    }

    // ── defaults ───────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public Map<String, UUID> getDefaults() {
        Map<String, UUID> m = new java.util.TreeMap<>();
        defaultRepository.findAll().forEach(d -> m.put(d.getPurpose(), d.getAccount().getId()));
        return m;
    }

    @Transactional
    public Map<String, UUID> setDefault(String purpose, UUID accountId) {
        String key = purpose.trim().toUpperCase(java.util.Locale.ROOT);
        PaymentAccount account = requireActive(accountId);
        PaymentAccountDefault d = defaultRepository.findById(key).orElseGet(() -> new PaymentAccountDefault(key, account));
        d.setAccount(account);
        defaultRepository.save(d);
        return getDefaults();
    }

    // ── helpers ────────────────────────────────────────────────────────

    private PaymentAccount requireAccount(UUID id) {
        return accountRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("PaymentAccount", "id", id));
    }

    private PaymentAccount requireActive(UUID id) {
        PaymentAccount a = requireAccount(id);
        if (!a.isActive()) {
            throw new IllegalArgumentException("Account '" + a.getName() + "' is inactive");
        }
        return a;
    }

    /** The date to book a hand-entered movement on (today if none), refused when the books are closed for it. */
    private LocalDate openDate(LocalDate date, String what) {
        LocalDate day = date != null ? date : LocalDate.now();
        accountingPeriodService.requireBookableDate(day, what);
        return day;
    }

    private static void requirePositive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
    }

    private static PaymentAccountResponse toResponse(PaymentAccount a, BigDecimal balance) {
        return new PaymentAccountResponse(a.getId(), a.getName(), a.getType(), a.getBankName(), a.getAccountNumber(),
                a.isActive(), balance);
    }
}
