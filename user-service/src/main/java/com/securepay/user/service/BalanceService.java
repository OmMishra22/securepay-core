package com.securepay.user.service;

import com.securepay.user.exception.ServiceUnavailableException;
import com.securepay.user.exception.ValidationException;
import com.securepay.user.model.CreateUserRequest;
import com.securepay.user.model.User;
import com.securepay.user.model.UserResponse;
import com.securepay.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Balances and deposits. The ledger is the only source of truth: nothing here stores or caches a balance,
 * and a ledger failure is surfaced as an error, never as a zero balance.
 */
@Service
public class BalanceService {
    private static final Logger logger = LoggerFactory.getLogger(BalanceService.class);
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9._:-]{1,80}");

    private final LedgerClient ledger;
    private final UserRepository userRepository;

    public BalanceService(LedgerClient ledger, UserRepository userRepository) {
        this.ledger = ledger;
        this.userRepository = userRepository;
    }

    /** Creates the user, then (if requested) posts the initial deposit as one atomic, idempotent journal. */
    public UserResponse createUser(CreateUserRequest request) {
        User user = new User(request.name(), request.email(), request.phone());
        long now = System.currentTimeMillis();
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        User saved = userRepository.save(user);

        BigDecimal initial = request.balance();
        if (initial != null && initial.compareTo(BigDecimal.ZERO) > 0) {
            try {
                performDeposit(saved.getId(), initial, "Initial balance on account creation", "INITIAL-" + saved.getId());
            } catch (RuntimeException e) {
                logger.error("Initial deposit not confirmed for new user {}: {}", saved.getId(), e.getMessage());
                throw new ServiceUnavailableException("User " + saved.getId() + " was created, but the initial deposit "
                        + "is not confirmed. Retry POST /users/" + saved.getId() + "/deposit with Idempotency-Key "
                        + "INITIAL-" + saved.getId() + " (safe to repeat). Cause: " + e.getMessage());
            }
        }
        return UserResponse.of(saved, balanceOrNull(saved.getId()));
    }

    /**
     * Deposit = one balanced journal (debit SYSTEM:EXTERNAL, credit the user). The reference makes it
     * exactly-once: retrying with the same idempotency key can never credit twice.
     */
    public void performDeposit(Long userId, BigDecimal amount, String description, String idempotencyKey) {
        requireUser(userId);
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ValidationException("Deposit amount must be greater than 0");
        }
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? UUID.randomUUID().toString() : idempotencyKey;
        if (!IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw new ValidationException("Idempotency-Key must be 1-80 characters of letters, digits, '.', '_', ':' or '-'");
        }
        var system = ledger.openAccount(LedgerClient.SYSTEM_EXTERNAL, true);
        var customer = ledger.openAccount(LedgerClient.ownerRef(userId), false);
        ledger.transfer("DEPOSIT:" + key, "DEPOSIT", description, system.id(), customer.id(), amount);
        logger.info("Deposit posted: user={} amount={} key={}", userId, amount, key);
    }

    /** Every posted ledger entry on the customer's account, newest first: deposits, payments sent and received, reversals. */
    public java.util.List<LedgerClient.StatementLine> statement(Long userId, int size) {
        requireUser(userId);
        var account = ledger.openAccount(LedgerClient.ownerRef(userId), false);
        return ledger.statement(account.id(), Math.min(Math.max(size, 1), 100));
    }

    public BigDecimal calculateBalance(Long userId) {
        requireUser(userId);
        return ledger.openAccount(LedgerClient.ownerRef(userId), false).balance();
    }

    /** For responses where the primary operation already succeeded: null means "unknown", never 0. */
    public BigDecimal balanceOrNull(Long userId) {
        try {
            return calculateBalance(userId);
        } catch (RuntimeException e) {
            logger.warn("Balance unavailable for user {}: {}", userId, e.getMessage());
            return null;
        }
    }

    public BigDecimal getSystemAccountBalance() {
        return ledger.openAccount(LedgerClient.SYSTEM_EXTERNAL, true).balance();
    }

    private static void requireUser(Long userId) {
        if (userId == null || userId <= 0) {
            throw new ValidationException("UserId must be greater than 0");
        }
    }
}
